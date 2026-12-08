package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;

/**
 * A river is travel: the route he is given goes through the water rather than round it, and he swims it.
 *
 * <p>The channel is sixty blocks long and seven wide, four deep, with you on the far bank. Going round
 * costs at least thirty blocks in one direction; crossing costs seven through water the ground navigator
 * prices at four times a dry block. The first read is the navigator's own answer — the path it hands him
 * has to contain a water node, or the crossing is a detour that happened to end well and the claim
 * "water is a path" is false. The second is the walk itself: he arrives, and his x barely moves, because
 * a route round the end would move it thirty.
 *
 * <p>This is the class that answers, with a path rather than an opinion, whether the ground navigator
 * plans across water or only alongside it. If it ever stops planning across, this goes red before a
 * swimmer has to discover it in a lake.
 *
 * Run with {@code ./gradlew runClientGameTest -PcobbieTests=River}.
 */
public final class CobbieRiverPathTest implements FabricClientGameTest {

    private static final int HALF_LENGTH = 30;
    private static final int WIDTH = 7;
    private static final int DEPTH = 3;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);

            BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            int ground = start.getY();
            int x = start.getX();
            int zRiver = start.getZ() + 6;

            server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "fill " + (x - HALF_LENGTH) + " " + (ground - DEPTH) + " " + zRiver
                        + " " + (x + HALF_LENGTH) + " " + (ground - 1) + " " + (zRiver + WIDTH - 1)
                        + " minecraft:water");
                return null;
            });
            boolean wet = server.computeOnServer(s -> s.overworld().getFluidState(
                    new BlockPos(x, ground - 1, zRiver + 3)).isSource()
                    && s.overworld().getFluidState(
                            new BlockPos(x, ground - DEPTH, zRiver + 3)).isSource());
            if (!wet) throw new AssertionError("Setup failed: the channel is not water top to bottom");

            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.teleportTo(s.overworld(), x + 0.5, ground, zRiver - 3.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                cobbie.startFollowing();
                return null;
            });
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).teleportTo(s.overworld(), x + 0.5, ground, zRiver + WIDTH + 3.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                return null;
            });

            // The navigator's own answer, caught while he is being given it. A path that goes round the
            // end of the channel is a path with no water in it, and that is the failure this asserts on.
            int[] waterNodes = {0};
            int[] dryNodes = {0};
            int[] pathLength = {0};
            for (int i = 0; i < 200 && waterNodes[0] == 0; i++) {
                int[] read = server.computeOnServer(s -> {
                    CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElse(null);
                    Path path = cobbie == null ? null : cobbie.getNavigation().getPath();
                    if (path == null) return new int[]{-1, 0, 0};
                    int water = 0;
                    for (int n = 0; n < path.getNodeCount(); n++) {
                        if (path.getNode(n).type == PathType.WATER) water++;
                    }
                    return new int[]{water, path.getNodeCount() - water, path.getNodeCount()};
                });
                if (read[0] >= 0) {
                    waterNodes[0] = read[0];
                    dryNodes[0] = read[1];
                    pathLength[0] = read[2];
                }
                context.waitTicks(1);
            }
            if (waterNodes[0] == 0) {
                throw new AssertionError("The navigator never planned him a path with a water node in it; "
                        + "the last path had " + dryNodes[0] + " dry nodes, so the river is a detour and not "
                        + "a way across (he is at " + where(server) + ")");
            }

            long started = server.computeOnServer(MinecraftServer::getTickCount);
            try {
                server.waitFor(s -> {
                    CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElse(null);
                    return cobbie != null && cobbie.distanceTo(CobbieTestSupport.owner(s)) < 4.0;
                }, 900);
            } catch (Throwable t) {
                throw new AssertionError("He was given a route through the river and did not cross it; he is at "
                        + where(server), t);
            }
            long ticks = server.computeOnServer(MinecraftServer::getTickCount) - started;
            double drift = server.computeOnServer(s -> Math.abs(
                    CobbieTestSupport.cobbie(s).orElseThrow().getX() - (x + 0.5)));

            if (drift > 8.0) {
                throw new AssertionError("He arrived, but " + String.format("%.1f", drift)
                        + " blocks sideways from where he went in — that is the long way round the end of the "
                        + "channel, not a crossing");
            }

            System.out.println("[gametest] river ok: the path carried " + waterNodes[0] + " water nodes of "
                    + pathLength[0] + ", crossed " + WIDTH + " blocks of water in " + ticks
                    + " ticks, drifted " + String.format("%.1f", drift) + " blocks sideways");
        }
    }

    private static String where(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(c -> c.blockPosition().toShortString() + " inWater=" + c.isInWater()
                        + ", owner " + Math.round(c.distanceTo(CobbieTestSupport.owner(s))) + " blocks away")
                .orElse("nowhere near the owner"));
    }
}
