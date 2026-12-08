package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.survival.Breath;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Difficulty;

import java.util.List;

/**
 * Water entry is deliberate: a dive one breath pays for is taken, and one it does not is refused at the
 * surface with a sentence.
 *
 * <p>Two tanks and the same order in both — you are on the floor, come to me. Five blocks is inside
 * {@link Breath#MAX_DIVE} and he comes; twelve is not and he does not leave the surface. That pair is the
 * whole rule, and it is the pair a companion needs: following an owner who dives is ordinary travel, and
 * following one into a flooded cave with no way back in one lung is how a companion drowns.
 *
 * <p>The goal is the owner rather than a walk order on purpose: following is the path that actually
 * matters, and it goes through the follow loop and the navigator rather than through a task step whose
 * own arrival check can end the test early.
 *
 * <p>The refusal names the number it was priced against: "the bottom is deeper than one breath will take
 * me". The test reads the line once, reads that his body never left the top of the deep tank for it, and
 * reads that the shallow dive really did end on the floor rather than being waved through.
 *
 * Run with {@code ./gradlew runClientGameTest -PcobbieTests=Entry}.
 */
public final class CobbieWaterEntryTest implements FabricClientGameTest {

    private static final int SHALLOW = 5;
    private static final int DEEP = 12;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);

            BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            int ground = start.getY();
            int x = start.getX() + 8;
            int z = start.getZ() + 8;

            // ---- the dive one breath pays for -------------------------------------------
            int shallowTop = CobbieTestSupport.waterTank(server, x, z, ground, 5, 5, SHALLOW);
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).teleportTo(s.overworld(), x + 2.5, ground, z + 2.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.teleportTo(s.overworld(), x + 1.5, shallowTop - 1, z + 1.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                cobbie.startFollowing();
                cobbie.setAirSupply(300);
                return null;
            });
            try {
                server.waitFor(s -> {
                    CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElse(null);
                    return cobbie != null && cobbie.isEyeInFluid(FluidTags.WATER) && cobbie.getY() < ground + 2;
                }, 500);
            } catch (Throwable t) {
                throw new AssertionError("He would not dive into the shallow tank, which is inside one breath; "
                        + "he is at " + where(server) + " (" + describe(server) + ", goal "
                        + goal(server) + ")", t);
            }
            double divedTo = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s)
                    .orElseThrow().getY());
            if (saidCount(server) != 0) {
                throw new AssertionError("He refused a five-block dive that Breath.MAX_DIVE allows; he said "
                        + lines(server));
            }

            // ---- the dive it does not ---------------------------------------------------
            int deepX = x + 8;
            int deepTop = CobbieTestSupport.waterTank(server, deepX, z, ground, 5, 5, DEEP);
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).teleportTo(s.overworld(), deepX + 2.5, ground, z + 2.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.getNavigation().stop();
                cobbie.teleportTo(s.overworld(), deepX + 1.5, deepTop - 1, z + 1.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                cobbie.setAirSupply(300);
                return null;
            });

            double lowest = Double.MAX_VALUE;
            for (int i = 0; i < 200; i++) {
                double y = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s)
                        .orElseThrow().getY());
                lowest = Math.min(lowest, y);
                context.waitTicks(1);
            }
            if (lowest < deepTop - 2.5) {
                throw new AssertionError("He went down to y=" + String.format("%.1f", lowest) + " in a tank whose "
                        + "floor is " + (deepTop - DEEP + 1) + " — twelve blocks is further than one lung pays for "
                        + "(" + describe(server) + ")");
            }
            int said = saidCount(server);
            if (said != 1) {
                throw new AssertionError("The refusal of a twelve-block dive was said " + said + " times, not "
                        + "once; he said " + lines(server));
            }

            System.out.println("[gametest] entry ok: dived to y=" + String.format("%.1f", divedTo)
                    + " in the five-block tank, stayed above y=" + String.format("%.1f", lowest)
                    + " in the twelve-block one, one refusal line; MAX_DIVE=" + Breath.MAX_DIVE
                    + " blocks at " + Breath.TICKS_PER_BLOCK + " ticks/block");
        }
    }

    private static int saidCount(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElse(null);
            if (cobbie == null) return 0;
            return (int) cobbie.recentLines().stream()
                    .filter(l -> l.contains("deeper than one breath")).count();
        });
    }

    private static String goal(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElse(null);
            if (cobbie == null) return "no cobbie";
            BlockPos nav = cobbie.getNavigation().getTargetPos();
            return nav == null ? "no navigator target" : nav.toShortString();
        });
    }

    private static String describe(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(com.rishi.cobbie.survival.Breath::describe).orElse("no cobbie"));
    }

    private static List<String> lines(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::recentLines).orElse(List.of()));
    }

    private static String where(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(c -> c.blockPosition().toShortString() + " inWater=" + c.isInWater())
                .orElse("nowhere near the owner"));
    }
}
