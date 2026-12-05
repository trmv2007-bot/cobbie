package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.presence.FollowSight;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;

/**
 * The follow freeze, made on purpose: a path that cannot exist, and what he says about it.
 *
 * <p>The one defect nobody could reproduce was a companion standing <b>bit-identical for thirty seconds</b>
 * with the owner fourteen blocks away in hilly terrain. Every branch of the follow loop that can produce that
 * fingerprint shares one shape: he asks the world for a way to the owner, the world says no, and nothing tells
 * the owner. This class builds the "no" deliberately instead of waiting for terrain to do it — a sealed room
 * around him, the owner twelve blocks out in the open, the owner's chunk loaded the whole time — so the cause
 * is a fact and not a hypothesis.
 *
 * <p>What it pins, in the order a player would notice them:
 * <ol>
 *   <li>he says one line (<i>i can't see where you are from here</i>) instead of standing mute;</li>
 *   <li>he says it <b>once</b> — twelve more seconds of the same impossibility produces no second line;</li>
 *   <li>the wait ends: past the deadline the state is GAVE_UP rather than WAITING forever;</li>
 *   <li>the owner coming back inside reach ends the episode and returns him to VISIBLE without a word;</li>
 *   <li>with the room opened and the owner still twelve blocks out, he walks — the give-up was a pause, not
 *       a resignation.</li>
 * </ol>
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Unseen}.
 */
public final class CobbieUnseenTest implements FabricClientGameTest {

    /** Room half-width: a 3×3 interior, so the owner can be teleported in beside him. */
    private static final int ROOM = 1;

    /** Long enough for three refused paths (one every FOLLOW_REPATH_INTERVAL) plus the line itself. */
    private static final int SPEAK_BUDGET = 240;

    /** Twelve seconds of the same impossibility, after the line: how a repeat would show up. */
    private static final int QUIET_WINDOW = 240;

    /** One deadline after the line, with room for the tick he speaks on. */
    private static final int DEADLINE_BUDGET = 320;

    private static final int RECOVERY_BUDGET = 400;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches switchesBefore = CobbieTestSupport.Switches.now();
                TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context, Difficulty.PEACEFUL,
                WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            // His own projects must not be what his feet are busy with: this is about following.
            CobbieTestSupport.permit(server, "explore", false);

            BlockPos room = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.startFollowing();
                cobbie.getNavigation().stop();
                return cobbie.blockPosition();
            });
            server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                buildRoom(level, room, true);
                // The owner, plain ground, twelve blocks out, well inside every range the follow loop
                // uses — the only thing missing is a way to walk there.
                CobbieTestSupport.owner(s).teleportTo(level, room.getX() + 12.5, room.getY(),
                        room.getZ() + 0.5, Set.of(), 0.0F, 8.0F, true);
                return null;
            });
            try {
                server.waitFor(s -> s.overworld().isLoaded(CobbieTestSupport.owner(s).blockPosition()), 200);
            } catch (Throwable t) {
                throw new AssertionError("The owner's chunk never loaded after the teleport, so this class"
                        + " would be measuring the wrong thing", t);
            }
            context.waitTicks(20);

            System.out.println("[unseen] before: " + state(server));

            // 1. The line, or the freeze as it was.
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s)
                        .map(c -> c.saidRecently(FollowSight.UNSEEN_LINE)).orElse(false), SPEAK_BUDGET);
            } catch (Throwable t) {
                throw new AssertionError("He never said \"" + FollowSight.UNSEEN_LINE + "\" while a sealed room"
                        + " made the path to his owner impossible: " + state(server), t);
            }
            int saidAt = server.computeOnServer(MinecraftServer::getTickCount);
            System.out.println("[unseen] said the line at tick " + saidAt + "; " + state(server));

            // 2. Not every tick.
            context.waitTicks(QUIET_WINDOW);
            int repeats = server.computeOnServer(CobbieUnseenTest::countUnseenLines);
            if (repeats != 1) {
                throw new AssertionError("He said the line " + repeats + " times inside one episode; it is said"
                        + " once per episode and never again: " + state(server));
            }

            // 3. The wait ends at the deadline.
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s)
                        .map(c -> c.followSight() == FollowSight.Step.GAVE_UP).orElse(false), DEADLINE_BUDGET);
            } catch (Throwable t) {
                throw new AssertionError("The wait never ended: no deadline was reached after the line"
                        + " (expecting GAVE_UP within " + DEADLINE_BUDGET + " ticks of it): " + state(server), t);
            }
            System.out.println("[unseen] gave up at tick "
                    + server.computeOnServer(MinecraftServer::getTickCount) + "; " + state(server));

            // 4. The owner comes back into reach: the episode ends, and he does not need to say so.
            server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                CobbieTestSupport.owner(s).teleportTo(level, room.getX() + 0.5 + 2.0, room.getY(),
                        room.getZ() + 0.5, Set.of(), 0.0F, 8.0F, true);
                return null;
            });
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s)
                        .map(c -> c.followSight() == FollowSight.Step.VISIBLE && c.getNavigation().isDone())
                        .orElse(false), 120);
            } catch (Throwable t) {
                throw new AssertionError("He did not return to VISIBLE when his owner stood two blocks away"
                        + " inside the room: " + state(server), t);
            }
            if (server.computeOnServer(CobbieUnseenTest::countUnseenLines) != 1) {
                throw new AssertionError("Coming back costs a second line: " + state(server));
            }
            System.out.println("[unseen] back in reach at tick "
                    + server.computeOnServer(MinecraftServer::getTickCount) + "; " + state(server));

            // 5. The room opened and the owner twelve blocks out again: the give-up was a pause.
            final Vec3 restart = server.computeOnServer(s -> {
                buildRoom(s.overworld(), room, false);
                CobbieTestSupport.owner(s).teleportTo(s.overworld(), room.getX() + 12.5, room.getY(),
                        room.getZ() + 0.5, Set.of(), 0.0F, 8.0F, true);
                return CobbieTestSupport.cobbie(s).orElseThrow().position();
            });
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s)
                        .map(c -> c.position().distanceTo(restart) > 3.0).orElse(false), RECOVERY_BUDGET);
            } catch (Throwable t) {
                throw new AssertionError("The room was opened and the owner was twelve blocks away on flat"
                        + " ground, and he did not walk: " + state(server), t);
            }
            if (server.computeOnServer(CobbieUnseenTest::countUnseenLines) != 1) {
                throw new AssertionError("Walking to an owner he can reach costs another line: " + state(server));
            }
            double travelled = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .position().distanceTo(restart));
            System.out.println("[unseen] ok: one line, one deadline, and he walked "
                    + String.format(java.util.Locale.ROOT, "%.2f", travelled)
                    + " blocks after the room came down");
        }
    }

    /** The room, or the air that replaces it: walls and roof around a 3-wide interior, floor under his feet. */
    private static void buildRoom(ServerLevel level, BlockPos centre, boolean solid) {
        var air = Blocks.AIR.defaultBlockState();
        var obsidian = Blocks.OBSIDIAN.defaultBlockState();
        var block = solid ? obsidian : air;
        int extent = ROOM + 1;
        for (int dx = -extent; dx <= extent; dx++) {
            for (int dz = -extent; dz <= extent; dz++) {
                boolean shell = Math.abs(dx) == extent || Math.abs(dz) == extent;
                for (int dy = -1; dy <= 3; dy++) {
                    // The floor and the shell are the room; everything inside it goes back to air.
                    boolean place = dy == -1 || (shell && dy < 3) || dy == 3;
                    if (!place) continue;
                    level.setBlockAndUpdate(centre.offset(dx, dy, dz), block);
                }
            }
        }
    }

    private static int countUnseenLines(MinecraftServer server) {
        return CobbieTestSupport.cobbie(server).map(c -> {
            int found = 0;
            for (String line : c.recentLines()) {
                if (line.contains(FollowSight.UNSEEN_LINE)) found++;
            }
            return found;
        }).orElse(-1);
    }

    private static String state(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).map(c -> {
            List<String> lines = c.recentLines();
            return "t=" + s.getTickCount()
                    + " pos=" + c.position()
                    + " dist=" + String.format(java.util.Locale.ROOT, "%.2f",
                            Math.sqrt(c.distanceToSqr(CobbieTestSupport.owner(s))))
                    + " following=" + c.isFollowing()
                    + " sight=" + c.followSight()
                    + " navDone=" + c.getNavigation().isDone()
                    + " navTarget=" + (c.getNavigation().getTargetPos() == null
                            ? "none" : c.getNavigation().getTargetPos().toShortString())
                    + " ownerChunkLoaded=" + s.overworld().isLoaded(CobbieTestSupport.owner(s).blockPosition())
                    + " lines=" + lines;
        }).orElse("no companion in the world at t=" + s.getTickCount()));
    }
}
