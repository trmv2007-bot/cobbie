package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Difficulty;

import java.util.List;

/**
 * The ascent: air outranks the place he was going, his eyes end up above the water, he says why once,
 * and then he goes back down to finish what he was doing.
 *
 * <p>The tank is six deep and open at the top, which is inside the seven blocks one breath is allowed to
 * buy. He starts at the bottom with most of a lung spent and <b>you at the bottom with him</b>: the goal
 * points down, so an assist that only follows its goal would keep him under until the game drowned him.
 * That is the whole discrimination — the old swim tick floated him to the surface unconditionally, so the
 * only way to tell a water rule from a constant buoyancy is a destination that is down.
 *
 * <p>Three reads off the world: his air stops falling and starts rising (the game only refills with the
 * eye out of water), the line "my air is running out" appears exactly once, and once the lung has
 * refilled he is under water again at your side, because the goal never changed. The climb it prints is
 * the measured figure {@code Breath.TICKS_PER_BLOCK} is priced against.
 *
 * Run with {@code ./gradlew runClientGameTest -PcobbieTests=Ascent}.
 */
public final class CobbieAscentTest implements FabricClientGameTest {

    private static final int DEPTH = 6;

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
            int top = CobbieTestSupport.waterTank(server, x, z, ground, 5, 5, DEPTH);
            boolean wet = server.computeOnServer(s -> s.overworld().getFluidState(
                    new BlockPos(x, ground, z)).isSource()
                    && s.overworld().getBlockState(new BlockPos(x, top + 1, z)).isAir());
            if (!wet) throw new AssertionError("Setup failed: no water at the bottom of the tank, or its top "
                    + "is not open to air");

            // You, on the tank floor. The goal is down; the rule is the only reason he comes up.
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).teleportTo(s.overworld(), x + 1.5, ground, z + 1.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.teleportTo(s.overworld(), x + 2.5, ground, z + 2.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                cobbie.startFollowing();
                cobbie.setAirSupply(60);
                return null;
            });
            BlockPos goal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                    .map(c -> c.getNavigation().getTargetPos()).orElse(null));
            double startY = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s)
                    .orElseThrow().getY());
            long startTick = server.computeOnServer(MinecraftServer::getTickCount);

            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s)
                        .map(c -> !c.isEyeInFluid(FluidTags.WATER) && c.getY() > startY + 1.0)
                        .orElse(false), 500);
            } catch (Throwable t) {
                throw new AssertionError("His air was down to a fifth and he never got his eyes out of the "
                        + "water; he is at " + where(server) + ", the goal was " + goal + " (" + describe(server)
                        + ")", t);
            }
            long surfacedTick = server.computeOnServer(MinecraftServer::getTickCount);
            double surfacedY = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s)
                    .orElseThrow().getY());

            // The line, once. A line repeated every tick would fill the whole window he keeps.
            int said = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElse(null);
                if (cobbie == null) return 0;
                return (int) cobbie.recentLines().stream()
                        .filter(l -> l.contains("my air is running out")).count();
            });
            if (said != 1) {
                throw new AssertionError("The low-air line was said " + said + " times, not once; he said "
                        + lines(server));
            }

            // The game only refills with the eye out of water, so air rising is the world's own proof
            // that the ascent completed and not merely that he stopped moving.
            int airAtSurface = air(server);
            context.waitTicks(10);
            int airTenLater = air(server);
            if (airTenLater - airAtSurface < 30) {
                throw new AssertionError("He was at the surface with " + airAtSurface + " air and it went to "
                        + airTenLater + " in ten ticks; that is not the game's own refill, so his eyes are not "
                        + "above water (" + describe(server) + ")");
            }

            // And then back down: the goal never changed, and the lung now pays for the dive.
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s)
                        .map(c -> c.isEyeInFluid(FluidTags.WATER) && c.getY() < ground + 2)
                        .orElse(false), 800);
            } catch (Throwable t) {
                throw new AssertionError("He surfaced for air but never resumed the thing he was doing; he is at "
                        + where(server) + " with " + describe(server), t);
            }

            double climbed = surfacedY - startY;
            long ticks = Math.max(1L, surfacedTick - startTick);
            double perTick = climbed / ticks;
            if (perTick < 0.02) {
                throw new AssertionError("The climb measured " + String.format("%.3f", perTick)
                        + " blocks a tick, which is not a swim");
            }
            System.out.println("[gametest] ascent ok: " + String.format("%.1f", climbed) + " blocks up in "
                    + ticks + " ticks (" + String.format("%.3f", perTick) + " blocks/tick, "
                    + String.format("%.1f", 1 / perTick) + " ticks/block); air refilled "
                    + airAtSurface + " -> " + airTenLater + " with the eyes out; then back down to the goal ("
                    + describe(server) + ")");
        }
    }

    private static int air(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getAirSupply());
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
