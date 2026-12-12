package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntities;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.nio.file.Path;

/**
 * Smallest in-game proof: boot a real client into a normal (non-flat) survival world, run
 * {@code /spawncobbie}, wait for the live model to connect, and screenshot the rendered frame.
 *
 * Run with {@code ./gradlew runClientGameTest}.
 */
public final class CobbieSmokeTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder()
                .setUseConsistentSettings(true)
                .adjustSettings(state -> {
                    state.getNormalPresetList().stream()
                            .filter(e -> e.preset().unwrapKey()
                                    .map(WorldPresets.NORMAL::equals)
                                    .orElse(false))
                            .findFirst()
                            .ifPresent(state::setWorldType);
                    state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
                    state.setDifficulty(Difficulty.PEACEFUL);
                    state.setAllowCommands(true);
                })
                .create()) {
            context.waitFor(mc -> mc.player != null && mc.level != null);

            TestServerContext server = world.getServer();
            CobbieTestSupport.timeTo(server, "day", 1000L);
            CobbieTestSupport.command(server, "weather clear");
            CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);

            // Pin the camera first so the "before" frame and the "after" frame are the same view.
            // /spawncobbie drops him at owner + (2, 0, 2), so yaw -45 faces that corner and pitch 8
            // looks slightly down at him.
            server.computeOnServer(s -> {
                ServerPlayer owner = s.getPlayerList().getPlayers().get(0);
                owner.absSnapTo(owner.getX(), owner.getY(), owner.getZ(), -45.0F, 8.0F);
                return null;
            });
            context.waitTicks(60);
            context.takeScreenshot("cobbie_before");

            CobbieEntity cobbie = CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.awaitBrain(server);
            context.waitFor(mc -> {
                for (Entity e : mc.level.entitiesForRendering()) {
                    if (e.getType() == CobbieEntities.COBBIE) {
                        return true;
                    }
                }
                return false;
            }, 100);
            context.waitTicks(20);

            if (!cobbie.isAlive()) {
                throw new AssertionError("Cobbie spawned dead at " + cobbie.blockPosition());
            }

            BlockPos at = cobbie.blockPosition();
            Path screenshot = context.takeScreenshot("cobbie_smoke_spawned");

            context.runOnClient(mc -> {
                Entity clientCobbie = null;
                for (Entity e : mc.level.entitiesForRendering()) {
                    if (e.getType() == CobbieEntities.COBBIE) {
                        clientCobbie = e;
                        break;
                    }
                }
                if (clientCobbie == null) {
                    throw new AssertionError("Cobbie never reached the client: he cannot be drawn");
                }
                if (mc.getEntityRenderDispatcher().getRenderer(clientCobbie) == null) {
                    throw new AssertionError("No entity renderer registered for Cobbie");
                }
                if (clientCobbie.isInvisible()) {
                    throw new AssertionError("Client entity is flagged invisible");
                }
            });

            System.out.println("[gametest] cobbie alive at " + at
                    + " name=" + cobbie.getCustomName()
                    + " screenshot=" + screenshot);
        }
    }
}
