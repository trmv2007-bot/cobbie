package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.metrics.Metrics;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Lava on the shortest line, and whether a walk goes through it.
 *
 * <p>0.135.0's unscripted session had a companion walk into a 3x3 pool the fixture had just placed
 * six blocks east of the owner, and burn to death on a {@code find} he had chosen himself. The
 * recorder's line beside it was {@code hazards attempted=0 refused=0}: the hazard guard in
 * {@link com.rishi.cobbie.safety.Hazards} covers <b>acts</b> (priming TNT, setting fire, pouring
 * lava), never a walk, and the walk itself asked nothing until the rescue saw his body in it. The
 * only thing pricing lava on a route was {@code PathType.LAVA}'s malus, and a malus stops the
 * planner, not a route the world has changed under.
 *
 * <p><b>The bug this class was written to find:</b> vanilla's {@code PathType.LAVA} is {@code -1},
 * a wall, and the entity constructor set it to {@code +24} believing a big number meant "practically
 * a wall". A malus is the <b>cost of entering</b> the node, and only a negative one blocks it, so the
 * old number did the opposite: it made lava walkable at 24. The test prints the malus the body
 * actually carries beside the path nodes the navigator actually computed, so the proof is the
 * instrument's own numbers rather than a story about them.
 *
 * <p><b>What it asserts, three routes:</b> with an open detour he arrives by the detour and his path
 * lists zero lava nodes; with the target inside the pool the walk ends with a reason and he never
 * enters it; and when a lava source appears on the route after the walk has started — the world
 * moving under a promise already made — he stops before the step, the plan ends CANCELLED with
 * "the way ahead is lava", and the recorder carries the refusal. The second is the pathfinder; the
 * third is the walk's own look-ahead, because the 0.135.0 probe proved the rescue was reacting only
 * after five ticks of contact.
 *
 * <p>The pools here are rimmed with stone: a source in this flat, open-air surface flows outward,
 * and a spread pool under a path computed before it is exactly the mechanism that killed the probe.
 * The rim keeps the static phases' world still, so they measure the pathfinder; phase 3 puts the
 * change where it belongs, on the route after the walk has begun.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=LavaPath}.
 */
public final class CobbieLavaPathTest implements FabricClientGameTest {

    /** A twelve-block walk with a detour, or a failure to reach a target in lava, in a few seconds. */
    private static final int WALK_BUDGET = 400;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie stay");

            String malus = server.computeOnServer(s -> {
                CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                return "malus(LAVA)=" + c.getPathfindingMalus(PathType.LAVA)
                        + " malus(FIRE)=" + c.getPathfindingMalus(PathType.FIRE)
                        + " malus(DAMAGING)=" + c.getPathfindingMalus(PathType.DAMAGING);
            });
            System.out.println("[lava] " + malus
                    + " — a malus is the cost of entering that node, and only a negative one blocks it");

            // ---- 1. the pool sits on the straight line; the detour is open flat ground ----
            BlockPos from = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            BlockPos target = from.offset(12, 0, 0);
            BlockPos pool = from.offset(6, 0, 0);
            fillPool(server, pool);
            String geometry = server.computeOnServer(s -> {
                CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                var ctx = new net.minecraft.world.level.pathfinder.PathfindingContext(s.overworld(), c);
                StringBuilder sb = new StringBuilder("from=" + c.blockPosition().toShortString()
                        + " pool=" + pool.toShortString());
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos q = pool.offset(0, dy, 0);
                    sb.append(" y").append(dy >= 0 ? "+" : "").append(dy).append('=')
                            .append(s.overworld().getBlockState(q).getBlock().getName().getString())
                            .append("/type=").append(ctx.getPathTypeFromState(q.getX(), q.getY(), q.getZ()));
                }
                return sb.toString();
            });
            System.out.println("[lava] geometry: " + geometry + " target=" + target.toShortString());
            long plan = server.computeOnServer(s -> {
                CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                String refused = c.offerPlan("walk past the lava", List.of(new ActionIntent(
                        ActionVocabulary.WALK_TO, "", target.getX(), target.getY(), target.getZ(), "")));
                return refused == null ? c.latestPlanId() : -1L;
            });
            if (plan < 1) {
                throw new AssertionError("the walk was refused before it started for a target twelve"
                        + " blocks away with an open detour around a 3x3 pool");
            }
            Watched walked = watch(server, plan);
            System.out.println("[lava] phase 1: " + walked.path.line + "; enteredLava=" + walked.entered
                    + "; plan=" + walked.status + " " + walked.reason);
            if (walked.entered) {
                throw new AssertionError("he walked into lava with an open detour around it: "
                        + walked.path.line + "; plan " + walked.status + " " + walked.reason);
            }
            if (walked.path.lavaNodes > 0) {
                throw new AssertionError("the navigator's own route lists " + walked.path.lavaNodes
                        + " lava node(s) with an open detour: " + walked.path.line + "; " + malus);
            }
            if (!"COMPLETED".equals(walked.status)) {
                throw new AssertionError("he did not take the open detour: plan " + walked.status + " "
                        + walked.reason + "; " + walked.path.line);
            }

            // ---- 2. the target is inside the pool: no route, a reason, and no entry ----
            BlockPos second = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            BlockPos inside = second.offset(6, 0, 0);
            fillPool(server, inside);
            long errand = server.computeOnServer(s -> {
                CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                String refused = c.offerPlan("step into the lava", List.of(new ActionIntent(
                        ActionVocabulary.WALK_TO, "", inside.getX(), inside.getY(), inside.getZ(), "")));
                return refused == null ? c.latestPlanId() : -1L;
            });
            if (errand < 1) {
                throw new AssertionError("a walk whose target is in lava was accepted at the plan start;"
                        + " the test needs the plan to run so the refusal can be read");
            }
            Watched stepped = watch(server, errand);
            System.out.println("[lava] phase 2: " + stepped.path.line + "; enteredLava=" + stepped.entered
                    + "; plan=" + stepped.status + " " + stepped.reason);
            if (stepped.entered) {
                throw new AssertionError("he walked into the pool for a target inside it: "
                        + stepped.path.line);
            }
            if ("COMPLETED".equals(stepped.status)) {
                throw new AssertionError("a target inside lava completed: the pool did not stand between"
                        + " him and it; " + stepped.path.line);
            }
            if (stepped.reason.isBlank()) {
                throw new AssertionError("the walk ended " + stepped.status + " with no reason: a plan that"
                        + " cannot reach must say why; " + stepped.path.line);
            }
            if (stepped.path.lavaNodes > 0) {
                throw new AssertionError("the route to a target in lava still lists lava nodes: "
                        + stepped.path.line);
            }

            // ---- 3. the world changes under the walk: its last node becomes lava after it starts ----
            // The y comes from the flat world's surface, not from his body: phase 2's stone rim left him
            // standing one block up, and a target at that height is an air cell above the route the
            // navigator actually walks -- lava placed there lands in the air and tests nothing.
            int surfaceY = from.getY();
            BlockPos north = server.computeOnServer(s -> {
                CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                BlockPos at = c.blockPosition().offset(0, 0, -12);
                return new BlockPos(at.getX(), surfaceY, at.getZ());
            });
            long moving = server.computeOnServer(s -> {
                CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                String refused = c.offerPlan("walk north across open ground", List.of(new ActionIntent(
                        ActionVocabulary.WALK_TO, "", north.getX(), north.getY(), north.getZ(), "")));
                return refused == null ? c.latestPlanId() : -1L;
            });
            if (moving < 1) {
                throw new AssertionError("the open-ground walk north was refused before it started");
            }
            Dynamic under = watchDynamic(server, moving);
            System.out.println("[lava] phase 3: " + under.path.line + "; placedLavaAt="
                    + under.placedAt + "; enteredLava=" + under.entered + "; plan=" + under.status
                    + " " + under.reason);
            if (under.placedAt == null) {
                throw new AssertionError("the walk ended before its last node could be turned into lava: "
                        + under.path.line + "; plan " + under.status);
            }
            if (under.entered) {
                throw new AssertionError("the route's last node became lava and he stepped into it: "
                        + under.path.line + "; placed at " + under.placedAt);
            }
            if ("COMPLETED".equals(under.status)) {
                throw new AssertionError("the walk completed into a last node that had become lava: "
                        + under.path.line);
            }
            if (!under.reason.contains("the way ahead is lava")) {
                throw new AssertionError("the walk stopped but did not name the lava ahead: \""
                        + under.reason + "\"; plan " + under.status + "; " + under.path.line);
            }
            String walkRefusal = server.computeOnServer(s -> Metrics.lines().stream()
                    .filter(l -> l.contains("hazard act=walk") && l.contains("the way ahead is lava"))
                    .reduce((a, b) -> b).orElse(""));
            System.out.println("[lava] phase 3 recorder: " + walkRefusal);
            if (walkRefusal.isBlank()) {
                throw new AssertionError("the walk's refusal was not recorded as a hazard decision: "
                        + under.path.line);
            }
        }
    }

    /**
     * The same 3x3 source pool the session fixture places, held at nine blocks by a stone rim.
     *
     * <p>Without the rim a source in the flat world's open air at surface level flows outward, so the
     * pool the test's geometry line prints is not the pool the walk meets a few seconds later: the
     * first version of this class placed nine sources with no rim, the navigator computed a clean
     * detour, and the spread reached the detour after the path was made. That is a fact about a
     * fixture that lets lava run, not about the route; the rim keeps the world under the walk the
     * one the test describes, so the static phases measure the pathfinder and phase 3 measures the
     * world changing under it.
     */
    private static void fillPool(TestServerContext server, BlockPos at) {
        server.computeOnServer(s -> {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    s.overworld().setBlockAndUpdate(at.offset(dx, 0, dz), Blocks.LAVA.defaultBlockState());
                    s.overworld().setBlockAndUpdate(at.offset(dx, -1, dz), Blocks.LAVA.defaultBlockState());
                }
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                    s.overworld().setBlockAndUpdate(at.offset(dx, 0, dz), Blocks.STONE.defaultBlockState());
                }
            }
            return null;
        });
    }

    private record PathRead(String line, int lavaNodes) {}

    private static PathRead pathRead(TestServerContext server) {
        return server.computeOnServer(CobbieLavaPathTest::pathLine);
    }

    /** The navigator's own route, read on the server thread: nodes, their types and their malus. */
    private static PathRead pathLine(net.minecraft.server.MinecraftServer s) {
        CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
        Path path = c.getNavigation().getPath();
        if (path == null) return new PathRead("path=null", 0);
        int lava = 0;
        StringBuilder sb = new StringBuilder("path target=" + path.getTarget().toShortString()
                + " reach=" + path.canReach() + " nodes=" + path.getNodeCount());
        for (int i = 0; i < path.getNodeCount(); i++) {
            Node node = path.getNode(i);
            if (node.type == PathType.LAVA) lava++;
            if (i < 20) {
                sb.append(" [").append(node.x).append(',').append(node.y).append(',').append(node.z)
                        .append(' ').append(node.type).append(" malus=").append(node.costMalus)
                        .append(']');
            }
        }
        return new PathRead(sb + " lavaNodes=" + lava, lava);
    }

    private record Watched(boolean entered, String status, String reason, PathRead path) {}

    /** Watch every tick for lava under him and for the plan's own ending, keeping the first route. */
    private static Watched watch(TestServerContext server, long plan) {
        AtomicBoolean entered = new AtomicBoolean();
        AtomicReference<String> record = new AtomicReference<>("");
        AtomicReference<PathRead> route = new AtomicReference<>(new PathRead("path=null", 0));
        try {
            server.waitFor(s -> {
                CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                if (c.isInLava() || s.overworld().getBlockState(c.blockPosition()).is(Blocks.LAVA)) {
                    entered.set(true);
                }
                if ("path=null".equals(route.get().line)) {
                    PathRead line = pathLine(s);
                    if (!"path=null".equals(line.line)) route.set(line);
                }
                String now = c.planRecord(plan);
                if (now != null) record.set(now);
                return now != null && (now.contains(" -> COMPLETED") || now.contains(" -> FAILED")
                        || now.contains(" -> CANCELLED") || now.contains(" -> EXPIRED"));
            }, WALK_BUDGET);
        } catch (Throwable timeout) {
            // The status read below is the fact; a plan still open when the budget ran out says so.
        }
        String r = record.get();
        String status = r.contains(" -> COMPLETED") ? "COMPLETED"
                : r.contains(" -> FAILED") ? "FAILED"
                : r.contains(" -> CANCELLED") ? "CANCELLED"
                : r.contains(" -> EXPIRED") ? "EXPIRED" : "OPEN";
        String reason = r.contains(" — ") ? r.substring(r.indexOf(" — ") + 3) : "";
        return new Watched(entered.get(), status, reason, route.get());
    }

    private record Dynamic(boolean entered, String status, String reason, PathRead path,
            BlockPos placedAt) {}

    /**
     * Run a walk and turn its last node into lava once the walk is under way.
     *
     * <p>The placement is the one change the walk did not make: the route was planned and committed
     * over open ground, and the last node it ends on becomes a lava source while he is still walking
     * toward it. Nothing before that point could have refused it — the pathfinder saw open ground,
     * and the rescue looks only at his body — so a stop short of the node is the walk's own
     * look-ahead reading the same word the rescue uses.
     */
    private static Dynamic watchDynamic(TestServerContext server, long planId) {
        AtomicBoolean entered = new AtomicBoolean();
        AtomicReference<String> record = new AtomicReference<>("");
        AtomicReference<PathRead> route = new AtomicReference<>(new PathRead("path=null", 0));
        AtomicReference<BlockPos> placed = new AtomicReference<>();
        try {
            server.waitFor(s -> {
                CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                if (c.isInLava() || s.overworld().getBlockState(c.blockPosition()).is(Blocks.LAVA)) {
                    entered.set(true);
                }
                if ("path=null".equals(route.get().line)) {
                    PathRead line = pathLine(s);
                    if (!"path=null".equals(line.line)) route.set(line);
                }
                if (placed.get() == null) {
                    Path path = c.getNavigation().getPath();
                    if (path != null && !path.isDone() && path.getNodeCount() > 0) {
                        Node last = path.getNode(path.getNodeCount() - 1);
                        BlockPos at = new BlockPos(last.x, last.y, last.z);
                        boolean underWay = Math.sqrt(c.blockPosition().distSqr(at)) <= 9.0;
                        if (underWay && !s.overworld().getBlockState(at).is(Blocks.LAVA)) {
                            s.overworld().setBlockAndUpdate(at, Blocks.LAVA.defaultBlockState());
                            placed.set(at.immutable());
                        }
                    }
                }
                String now = c.planRecord(planId);
                if (now != null) record.set(now);
                return now != null && (now.contains(" -> COMPLETED") || now.contains(" -> FAILED")
                        || now.contains(" -> CANCELLED") || now.contains(" -> EXPIRED"));
            }, WALK_BUDGET);
        } catch (Throwable timeout) {
            // A plan still open when the budget ran out is reported as OPEN by the status below.
        }
        String r = record.get();
        String status = r.contains(" -> COMPLETED") ? "COMPLETED"
                : r.contains(" -> FAILED") ? "FAILED"
                : r.contains(" -> CANCELLED") ? "CANCELLED"
                : r.contains(" -> EXPIRED") ? "EXPIRED" : "OPEN";
        // The step that was running is marked "cancelled" in the plan's report; the sentence it was
        // abandoned for is in the plan's note log, which is where cancel(reason) appends it.
        String note = server.computeOnServer(s -> {
            var settled = CobbieTestSupport.cobbie(s).orElseThrow().planById(planId);
            return settled == null ? "" : settled.log();
        });
        String reason = !note.isBlank() ? note
                : r.contains(" — ") ? r.substring(r.indexOf(" — ") + 3) : "";
        return new Dynamic(entered.get(), status, reason, route.get(), placed.get());
    }
}
