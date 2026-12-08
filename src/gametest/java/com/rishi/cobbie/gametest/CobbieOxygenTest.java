package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.phys.Vec3;

/**
 * Oxygen, read off the world: the game's own ceiling, its own drain, its own refill, and its own drown
 * damage on a mob body — plus the one line he says when it starts.
 *
 * <p>This is the half of the slice that is <b>not</b> implemented here. {@code LivingEntity.baseTick}
 * already charges a {@code PathfinderMob} one air a tick with its eye in water, refills four a tick with
 * its eye out to a ceiling of 300, and applies two points of drown damage every twenty ticks once the
 * supply passes -20. The class proves that rather than assuming it, because the rest of the water rule
 * is a budget priced in these exact numbers: if the game charged something else, every threshold in
 * {@code Breath} would be wrong.
 *
 * <p>Two shapes of water, because the two halves need different ones. The cistern is roofed flush on the
 * water line, so he cannot get his eyes into air under it; the puddle is one block deep, so his feet are
 * wet and his eyes are not. The measurements park him on a fixed square, so what is read is the game's
 * air tick and not his own buoyancy.
 *
 * Run with {@code ./gradlew runClientGameTest -PcobbieTests=Oxygen}.
 */
public final class CobbieOxygenTest implements FabricClientGameTest {

    private static final int WINDOW = 20;
    private static final int DEPTH = 5;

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

            // The cistern: five by five, five deep, with stone laid flush at the water line. The top
            // water block has a full block above it, so the column he is in ends in stone and not in
            // air — the one shape where a mob that cannot climb out drowns rather than breathes.
            int top = CobbieTestSupport.waterTank(server, x, z, ground, 5, 5, DEPTH);
            server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "fill " + (x - 1) + " " + (top + 1) + " " + (z - 1) + " "
                        + (x + 5) + " " + (top + 1) + " " + (z + 5) + " minecraft:stone");
                return null;
            });
            boolean roofed = server.computeOnServer(s -> !s.overworld().getBlockState(
                    new BlockPos(x + 1, top + 1, z + 1)).isAir()
                    && s.overworld().getFluidState(new BlockPos(x + 1, top, z + 1)).isSource());
            if (!roofed) throw new AssertionError("Setup failed: the cistern is not roofed water at its top");

            // (1) The ceiling the game charges against.
            int ceiling = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getMaxAirSupply());
            if (ceiling != 300) {
                throw new AssertionError("The game's air ceiling is " + ceiling + " ticks, not the 300 every "
                        + "threshold in Breath is priced against");
            }

            // (2) Refill: one block of water, eyes in the air above it, four a tick to the ceiling.
            int puddle = x + 8;
            server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "fill " + (puddle - 1) + " " + (ground - 1) + " " + (z - 1) + " "
                        + (puddle + 1) + " " + (ground - 1) + " " + (z + 1) + " minecraft:water");
                return null;
            });
            park(server, puddle + 0.5, ground - 1, z + 0.5);
            context.waitTicks(2);
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().setAirSupply(100);
                return null;
            });
            int riseFrom = air(server);
            context.waitTicks(WINDOW);
            int riseTo = air(server);
            if (riseTo - riseFrom != 4 * WINDOW) {
                throw new AssertionError("With his eyes out of water his air went " + riseFrom + " -> "
                        + riseTo + " over " + WINDOW + " ticks; the game's own refill is four a tick, so this "
                        + "should have been +" + (4 * WINDOW) + " (eye y=" + eyes(server) + ", "
                        + describe(server) + ")");
            }

            // (3) Drain: under the lid, eyes in water, one a tick.
            park(server, x + 1.5, ground, z + 1.5);
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().setAirSupply(200);
                return null;
            });
            int fallFrom = air(server);
            for (int i = 0; i < WINDOW; i++) {
                park(server, x + 1.5, ground, z + 1.5);
                context.waitTicks(1);
            }
            int fallTo = air(server);
            if (fallFrom - fallTo != WINDOW) {
                throw new AssertionError("Under the lid his air went " + fallFrom + " -> " + fallTo
                        + " over " + WINDOW + " ticks; the game's own drain is one a tick, so this should have "
                        + "been -" + WINDOW + " (" + describe(server) + ")");
            }

            // (4) Drown damage: two points, and the line he says when it lands. Held at the bottom of
            // the cistern with a fixed hunger so no regen can blur the number.
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.setHealth(cobbie.getMaxHealth());
                cobbie.setHunger(6, 0.0F);
                cobbie.setAirSupply(20);
                return null;
            });
            float healthBefore = health(server);
            int waited = 0;
            while (waited < 200 && health(server) >= healthBefore) {
                park(server, x + 1.5, ground, z + 1.5);
                context.waitTicks(1);
                waited++;
            }
            float healthAfter = health(server);
            float drop = healthBefore - healthAfter;
            if (Math.abs(drop - 2.0F) > 0.001F) {
                throw new AssertionError("The first drown damage took " + drop + " health after " + waited
                        + " ticks, not the game's 2.0 (" + describe(server) + ")");
            }
            if (!said(server, "i am drowning")) {
                throw new AssertionError("He was drowned for 2.0 and never said so; he said " + lines(server));
            }

            System.out.println("[gametest] oxygen ok: ceiling " + ceiling + ", refill +" + (4 * WINDOW)
                    + " per " + WINDOW + " ticks, drain -" + WINDOW + " per " + WINDOW
                    + " ticks, drown damage 2.0 after " + waited + " ticks, line said");
        }
    }

    /** Put him on a square and stop him there, so a measurement reads the game and not his swimming. */
    private static void park(TestServerContext server, double x, double y, double z) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.teleportTo(s.overworld(), x, y, z, java.util.Set.of(), 0.0F, 0.0F, true);
            cobbie.setDeltaMovement(Vec3.ZERO);
            return null;
        });
    }

    private static int air(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getAirSupply());
    }

    private static double eyes(TestServerContext server) {
        return server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s).orElseThrow().getEyeY());
    }

    private static float health(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getHealth());
    }

    private static boolean said(TestServerContext server, String fragment) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(c -> c.saidRecently(fragment)).orElse(false));
    }

    private static java.util.List<String> lines(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::recentLines).orElse(java.util.List.of()));
    }

    /** What the game says his air and eyes are doing, for a failure message. */
    private static String describe(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(com.rishi.cobbie.survival.Breath::describe).orElse("no cobbie"));
    }
}
