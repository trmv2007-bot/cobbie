package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.util.Set;

/**
 * Follow behaviour: spawn Cobbie, move the owner ~12 blocks away, wait, assert Cobbie is
 * genuinely closing distance toward the owner (not just standing still).
 *
 * Run with {@code ./gradlew runClientGameTest}.
 */
public final class CobbieFollowTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder()
                .setUseConsistentSettings(true)
                .adjustSettings(state -> {
                    state.getNormalPresetList().stream()
                            .filter(e -> e.preset().unwrapKey().map(WorldPresets.NORMAL::equals).orElse(false))
                            .findFirst()
                            .ifPresent(state::setWorldType);
                    state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
                    state.setDifficulty(Difficulty.PEACEFUL);
                    state.setAllowCommands(true);
                })
                .create()) {

            context.waitFor(mc -> mc.player != null && mc.level != null, 200);

            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);

            // Move the owner ~12 blocks away with a real teleport: absSnapTo on a ServerPlayer only
            // moves him server-side, and the client's next position packet snaps him straight back.
            server.computeOnServer(s -> {
                ServerPlayer owner = s.getPlayerList().getPlayers().get(0);
                owner.teleportTo(s.overworld(), owner.getX() + 12, owner.getY(), owner.getZ() + 12,
                        Set.of(), 0.0F, 8.0F, true);
                return null;
            });
            // Following only repaths where the owner's chunk is loaded, so wait for the world to
            // catch up before measuring anything. Without this the test fails on a slow chunk
            // stream and blames the dog.
            try {
                server.waitFor(s -> s.overworld().isLoaded(CobbieTestSupport.owner(s).blockPosition()), 200);
            } catch (Throwable t) {
                throw new AssertionError("Owner's chunk never loaded after the teleport", t);
            }
            context.waitTicks(10);
            double before = server.computeOnServer(CobbieFollowTest::distance);

            // Give him a generous window to close the gap; assert on evidence, not a fixed sleep.
            try {
                server.waitFor(s -> distance(s) < before - 2.0, 600);
            } catch (Throwable t) {
                throw new AssertionError("Cobbie did not close distance: before=" + before
                        + " after=" + server.computeOnServer(CobbieFollowTest::distance), t);
            }
            double after = server.computeOnServer(CobbieFollowTest::distance);

            CobbieEntity cobbie = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                    .orElseThrow(() -> new AssertionError("Cobbie gone after follow test")));
            if (!cobbie.isAlive()) {
                throw new AssertionError("Cobbie died during follow test");
            }

            // Distance should be closing (Cobbie walking toward owner), not static or growing
            if (after >= before - 1.0) {
                throw new AssertionError("Cobbie did not close distance: before=" + before
                        + " after=" + after);
            }

            System.out.println("[gametest] follow ok: distance before=" + before
                    + " after=" + after);
        }
    }

    /** The distance to the body that is his, by owner — not to whichever body the box came back with. */
    private static double distance(MinecraftServer server) {
        var found = CobbieTestSupport.cobbie(server);
        return found.isEmpty() ? -1 : CobbieTestSupport.owner(server).distanceTo(found.get());
    }
}