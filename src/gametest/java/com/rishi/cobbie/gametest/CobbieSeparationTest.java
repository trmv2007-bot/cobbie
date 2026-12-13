package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunityAssessor;
import com.rishi.cobbie.opportunity.Shortlist;
import com.rishi.cobbie.presence.SeparationReturn;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The separation limit as a behaviour, measured in a live world.
 *
 * <p>0.97.0 made the limit a number the recorder reads. This class is the evidence that it is now a rule
 * the body obeys, and it is built so that each half of the rule fails on its own:
 *
 * <ol>
 *   <li><b>past the limit with nothing running, he says why and comes back</b> — the owner is moved out
 *       past {@link CobbieConfig#getSeparationLimitBlocks()}, he says
 *       {@link SeparationReturn#DRIFT_LINE} once and closes the distance;</li>
 *   <li><b>a project he chose is dropped</b> — an opportunity's own walk is started through
 *       {@code startOpportunity}, the shipped path the model chooses through. It takes him past the
 *       limit, the line is said, the plan ends CANCELLED, and he returns. That is the ending the brief
 *       calls correct: his own work must not keep him away;</li>
 *   <li><b>a plan the owner gave is finished first</b> — three legal walk legs that end out past the
 *       limit run to COMPLETED and only then does he say the line and come back. The state past the
 *       limit is HOLDING while the order runs, and the line is only ever said on SPEAK;</li>
 *   <li><b>a threat outranks the return</b> — the same own-choice walk, held past the limit with a
 *       zombie that has taken the owner as its target beside him. The state is SUSPENDED for the whole
 *       window, no line is said, and his walk is not cancelled either; when the zombie is removed the
 *       line appears and he returns. The zombie is {@code NoAI} so the case measures the ordering and
 *       not combat, and the target is read back because the game drops a target on a creative player —
 *       the trap that made the presence class measure nothing once;</li>
 *   <li><b>the real self-chosen wander is now bounded</b> — the assessor's own FIND card carries both
 *       walks itself, inside the separation limit, and runs to COMPLETED without the rule firing. This is
 *       the case RIS-247 fixed: the card the model chose eight times used to cross the line by
 *       construction. The rule that still drops an unbounded own choice is measured by case 2.</li>
 * </ol>
 *
 * <p>What the harness does not drive: the model. The opportunity in case 2 is one the test builds, but
 * it goes in through {@code startOpportunity}, the same door {@code OpportunityCycle} uses, so the plan
 * runner, the return and its speech are the shipped ones. Whether a live model would choose that walk is
 * a different question and is not claimed here.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Separation}.
 */
public final class CobbieSeparationTest implements FabricClientGameTest {

    /** The limit this class measures against: the configured one, never a copy of 24 in the test. */
    private static int limit() {
        return CobbieConfig.getSeparationLimitBlocks();
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            // Assistive: every plan in this class is one the test started, so a plan in flight is the
            // class's and not his own cycle's. Combat off: the threat case measures the ordering, and a
            // companion that killed the zombie would end the window it is measuring.
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "combat", false);
            // The wander case drives the assessor's FIND door, which is only offered while exploration is
            // permitted. Six other classes switch it off and the harness keeps one config for the run, so
            // it is set here rather than inherited from whatever ran last.
            CobbieTestSupport.permit(server, "exploration", true);
            CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);
            CobbieTestSupport.command(server, "time set noon");

            // First, before any rule cancellation in this class can leave a FIND mark behind it.
            theWanderHeChoseIsBounded(server);
            theOwnerLeavingIsASeparationToo(server);
            hisOwnWalkIsDroppedAtTheLimit(server);
            theOwnersWalkIsFinishedFirst(server);
            aThreatOutranksTheReturn(server);
        }
    }

    // ------------------------------------------------------------------
    // 1: nothing else running, and the owner is the one who moved
    // ------------------------------------------------------------------

    private static void theOwnerLeavingIsASeparationToo(TestServerContext server) {
        CobbieTestSupport.teleportOwner(server, 32.0, 0.0, 0.0);
        awaitOwnerChunk(server);
        double away = distance(server);
        if (away <= limit()) {
            throw new AssertionError("the setup did not separate them: he is " + Math.round(away)
                    + " blocks out against a " + limit() + "-block limit");
        }
        awaitLine(server, 200);
        double atLine = distance(server);
        awaitBack(server, 900);
        int lines = driftLines(server);
        if (lines != 1) {
            throw new AssertionError("the line was said " + lines + " times for one separation: "
                    + lines(server));
        }
        System.out.println("[separation] idle: owner moved to " + Math.round(away) + " blocks, line at "
                + Math.round(atLine) + ", back to " + Math.round(distance(server)) + " of the "
                + limit() + "-block limit, one line");

        // A second episode may speak once more: the right to say it belongs to the episode, not the session.
        CobbieTestSupport.teleportOwner(server, 30.0, 0.0, 0.0);
        awaitOwnerChunk(server);
        awaitLine(server, 200);
        awaitBack(server, 900);
        System.out.println("[separation] idle: a second separation said the line again; "
                + driftLines(server) + " of the two are still in the window");
    }

    // ------------------------------------------------------------------
    // 2: his own project is what took him out, and it yields
    // ------------------------------------------------------------------

    private static void hisOwnWalkIsDroppedAtTheLimit(TestServerContext server) {
        long id = startOwnWalk(server, 40);
        awaitDistancePast(server, 400);
        awaitLine(server, 120);
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s, 160)
                    .map(c -> {
                        String record = c.planRecord(id);
                        return record != null && record.contains("CANCELLED");
                    }).orElse(false), 120);
        } catch (Throwable t) {
            throw new AssertionError("the walk he chose was not dropped at the limit: "
                    + plan(server, id) + " — " + state(server), t);
        }
        awaitBack(server, 900);
        // The once-per-episode count is measured in case 1, on a fresh window; here the ring may have
        // evicted an old line by the time he is home, so the evidence is the line, the ending and the
        // return rather than a count from a window that no longer holds the episode.
        System.out.println("[separation] own choice: said the line, dropped the walk at the " + limit()
                + "-block limit and returned; " + plan(server, id));
    }

    // ------------------------------------------------------------------
    // 3: the owner's plan is finished before the return
    // ------------------------------------------------------------------

    private static void theOwnersWalkIsFinishedFirst(TestServerContext server) {
        // Three legs a walk verb accepts (each inside its navigation range of the last), ending out
        // past the limit: one long instruction, not one impossible target.
        BlockPos leg1 = groundEastOfOwner(server, 12);
        BlockPos leg2 = groundEastOfOwner(server, 24);
        BlockPos leg3 = groundEastOfOwner(server, 36);
        long planBefore = server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160).orElseThrow()
                .latestPlanId());
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160).orElseThrow()
                .offerPlan("walk out to the marker and then to the cairn",
                        List.of(walk(leg1), walk(leg2), walk(leg3))));
        if (refusal != null) {
            throw new AssertionError("the owner's walk was refused before it started: " + refusal);
        }
        long id = server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160).orElseThrow().latestPlanId());
        if (id == planBefore) {
            throw new AssertionError("the owner's walk produced no plan");
        }

        awaitDistancePast(server, 500);
        // The line is only said on SPEAK, so the state at the crossing is the proof that the owner's
        // order was not interrupted: HOLDING means the return is waiting for the plan, not speaking over it.
        SeparationReturn.Step crossing = stepOf(server);
        if (crossing != SeparationReturn.Step.HOLDING) {
            throw new AssertionError("past the limit inside the owner's walk, the return was " + crossing
                    + " instead of HOLDING: " + state(server));
        }
        // Forty ticks inside the order: long enough for two follow ticks and two aims to have happened.
        CobbieTestSupport.elapsed(server, 40);
        if (!plan(server, id).contains("COMPLETED") && stepOf(server) != SeparationReturn.Step.HOLDING) {
            throw new AssertionError("the owner's walk was still running and the return was no longer"
                    + " waiting for it: " + state(server));
        }
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s, 160)
                    .map(c -> {
                        String record = c.planRecord(id);
                        return record != null && record.contains("COMPLETED");
                    }).orElse(false), 1200);
        } catch (Throwable t) {
            throw new AssertionError("the owner's walk did not complete; it was "
                    + plan(server, id) + " — " + state(server), t);
        }
        if (plan(server, id).contains("CANCELLED")) {
            throw new AssertionError("the owner's walk was dropped instead of finished: " + plan(server, id));
        }
        double atFinish = distance(server);
        awaitLine(server, 200);
        awaitBack(server, 900);
        System.out.println("[separation] owner's order: finished out at " + Math.round(atFinish)
                + " blocks of a " + limit() + "-block limit, then the line and the return; "
                + plan(server, id));
    }

    // ------------------------------------------------------------------
    // 4: a threat outranks the return
    // ------------------------------------------------------------------

    private static void theWanderHeChoseIsBounded(TestServerContext server) {
        // The shipped door: the assessor's own FIND card. Since RIS-247 it carries both walks itself,
        // both inside the separation limit, so the card the model chose eight times can now finish. The
        // rule that still drops an unbounded own choice is measured by case 2, which starts one by hand.
        //
        // The other kinds are switched off so the shortlist cannot push FIND out of its ten slots.
        String[] quiet = {"mining", "building", "collection", "crafting", "containers"};
        boolean[] wasOn = new boolean[quiet.length];
        for (int i = 0; i < quiet.length; i++) {
            wasOn[i] = permitIsOn(quiet[i]);
            CobbieTestSupport.permit(server, quiet[i], false);
        }
        try {
            // The world is one tick old here and the pathfinder is not ready on that tick; every other
            // class settles the body before asking it anything. Without this the first assessment is a
            // false negative from the fixture, not from the card.
            CobbieTestSupport.elapsed(server, 20);
            BlockPos ownerAt = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            long id = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 160).orElseThrow();
                Shortlist offered = OpportunityAssessor.assess(cobbie);
                Opportunity find = null;
                for (Opportunity o : offered.items()) {
                    if (o.kind() == Opportunity.Kind.FIND) {
                        find = o;
                        break;
                    }
                }
                if (find == null) {
                    throw new AssertionError("the assessor offered no FIND while exploration is"
                            + " permitted=" + CobbieConfig.permits(ActionVocabulary.EXPLORE)
                            + "; it offered " + offered.describe()
                            + " — step=" + cobbie.separationStep() + " following=" + cobbie.isFollowing()
                            + " — assessor: " + OpportunityAssessor.lastFindDecision());
                }
                double furthest = 0;
                for (ActionIntent step : find.steps()) {
                    furthest = Math.max(furthest, Math.sqrt(new BlockPos(step.x(), step.y(), step.z())
                            .distSqr(ownerAt)));
                }
                if (furthest > limit() - 1) {
                    throw new AssertionError("the assessor's own wander reaches " + Math.round(furthest)
                            + " blocks from the owner, at the " + limit() + "-block limit");
                }
                String refusal = cobbie.startOpportunity(find);
                if (refusal != null) {
                    throw new AssertionError("the assessor's own wander was refused: " + refusal
                            + " (offered " + offered.describe() + ")");
                }
                return cobbie.latestPlanId();
            });
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s, 160)
                        .map(c -> {
                            String record = c.planRecord(id);
                            return record != null && record.contains("COMPLETED");
                        }).orElse(false), 900);
            } catch (Throwable t) {
                throw new AssertionError("the assessor's bounded wander did not complete: "
                        + plan(server, id) + " — " + state(server), t);
            }
            if (plan(server, id).contains("CANCELLED")) {
                throw new AssertionError("the assessor's bounded wander was cancelled instead of finished: "
                        + plan(server, id));
            }
            awaitBack(server, 900);
            System.out.println("[separation] assessor's own wander: " + OpportunityAssessor.lastFindDecision()
                    + "; plan " + plan(server, id));
        } finally {
            // Back exactly as found, never to a guess: most of these are off by default and a case that
            // leaves one on changes the next class's world as surely as one that leaves it off.
            for (int i = 0; i < quiet.length; i++) {
                if (wasOn[i]) CobbieTestSupport.permit(server, quiet[i], true);
            }
        }
    }

    /** The switch {@code /cobbie permit} names, read back so a case can put it where it found it. */
    private static boolean permitIsOn(String switchName) {
        return switch (switchName) {
            case "mining" -> CobbieConfig.isMiningAllowed();
            case "building" -> CobbieConfig.isBuildingAllowed();
            case "collection" -> CobbieConfig.isCollectionAllowed();
            case "crafting" -> CobbieConfig.isCraftingAllowed();
            case "containers" -> CobbieConfig.isContainersAllowed();
            default -> throw new IllegalArgumentException("no such permit switch: " + switchName);
        };
    }

    private static void aThreatOutranksTheReturn(TestServerContext server) {
        List<String> before = lines(server);
        long id = startOwnWalk(server, 40);
        UUID zombie = zombieTargetingTheOwnerBeside(server);
        // Hold the threat beside him until he is past the limit and has been there a while, which is the
        // window in which the return would otherwise be owed and said.
        int guard = 0;
        while (distance(server) <= limit() && guard++ < 60) {
            CobbieTestSupport.elapsed(server, 10);
            holdZombieBesideCobbie(server, zombie);
        }
        for (int i = 0; i < 10; i++) {
            CobbieTestSupport.elapsed(server, 10);
            holdZombieBesideCobbie(server, zombie);
        }
        if (distance(server) <= limit()) {
            throw new AssertionError("the threat case never got him past the " + limit() + "-block limit: "
                    + state(server) + " — " + plan(server, id));
        }
        // The line is only ever said on SPEAK, so the state is the proof: a return that is owed and
        // suspended says nothing. The plan not being CANCELLED is the other half — a threat outranks the
        // return and does not drop his own walk either. The line count is a second signal, never the only
        // one, because the eight-line window can evict an old line while a new one arrives.
        SeparationReturn.Step step = stepOf(server);
        if (step != SeparationReturn.Step.SUSPENDED) {
            throw new AssertionError("past the limit with a threat engaging him, the return was " + step
                    + " instead of SUSPENDED: " + state(server));
        }
        if (plan(server, id).contains("CANCELLED")) {
            throw new AssertionError("a threat made him drop his own walk as well as hold the return: "
                    + plan(server, id));
        }
        int saidWithThreat = freshDriftLines(before, lines(server));
        CobbieTestSupport.command(server, "kill @e[type=minecraft:zombie]");
        if (saidWithThreat != 0) {
            throw new AssertionError("he said the drift line with a threat engaging him: " + lines(server));
        }
        awaitLine(server, 200);
        awaitBack(server, 900);
        System.out.println("[separation] threat: no line in 100 ticks beside a zombie hunting the owner, then"
                + " the line when it was gone, then the return; " + plan(server, id));
    }

    // ------------------------------------------------------------------
    // Driving the shipped paths
    // ------------------------------------------------------------------

    /** An opportunity he could have chosen: a walk out to look around, started through the cycle's own door. */
    private static long startOwnWalk(TestServerContext server, int blocks) {
        BlockPos far = groundEastOfOwner(server, blocks);
        Opportunity walk = new Opportunity("op-separation-walk", Opportunity.Kind.FIND,
                "walking out to look around", "seeing what is further out",
                List.of(), 400, Opportunity.Risk.LOW, 0, List.of(),
                "walking out to look around", List.of(exploreWalk(far)));
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 160).orElseThrow();
            String refusal = cobbie.startOpportunity(walk);
            if (refusal != null) {
                throw new AssertionError("the own-choice walk was refused: " + refusal);
            }
            return cobbie.latestPlanId();
        });
    }

    private static ActionIntent walk(BlockPos pos) {
        return new ActionIntent(ActionVocabulary.WALK_TO, "", pos.getX(), pos.getY(), pos.getZ(), "");
    }

    /**
     * The far leg of a wander. The walk verb caps an ordinary target at the navigation range and allows
     * a wider one only for a step carrying its own "explore" mark — the same shape {@code
     * exploreSomewhereNearby} builds — so an own-choice walk past the limit is a legal one.
     */
    private static ActionIntent exploreWalk(BlockPos pos) {
        return new ActionIntent(ActionVocabulary.WALK_TO, "", pos.getX(), pos.getY(), pos.getZ(), "explore");
    }

    /** A flat-world square this many blocks east of the owner, at the surface. */
    private static BlockPos groundEastOfOwner(TestServerContext server, int blocks) {
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            BlockPos owner = CobbieTestSupport.owner(s).blockPosition();
            int x = owner.getX() + blocks;
            int z = owner.getZ();
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            return new BlockPos(x, y, z);
        });
    }

    /**
     * A zombie that has taken the owner as its target, standing beside the companion.
     *
     * <p>{@code NoAI} keeps it a threat and not a fight: it neither moves nor swings, so what the class
     * measures is the rule's ordering, not combat. The target is read back because the game silently
     * drops one against a creative player — the survival world is what makes this setup real, and the
     * read-back is what makes the case fail loudly instead of proving nothing.
     */
    private static UUID zombieTargetingTheOwnerBeside(TestServerContext server) {
        BlockPos at = server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160).orElseThrow()
                .blockPosition().offset(3, 0, 0));
        UUID id = CobbieTestSupport.summon(server, "zombie", at, "{NoAI:1b,PersistenceRequired:1b}");
        boolean armed = server.computeOnServer(s -> {
            Entity found = s.overworld().getEntityInAnyDimension(id);
            if (!(found instanceof Zombie zombie)) return false;
            ServerPlayer owner = CobbieTestSupport.owner(s);
            zombie.setTarget(owner);
            return zombie.getTarget() == owner;
        });
        if (!armed) {
            throw new AssertionError("a zombie beside him did not take the owner as its target — the game"
                    + " allows this only against a survival player, so a creative world would produce this"
                    + " and prove nothing");
        }
        return id;
    }

    /** Keep the threat inside the twelve blocks the rule reads, without letting it act. */
    private static void holdZombieBesideCobbie(TestServerContext server, UUID zombieId) {
        server.computeOnServer(s -> {
            Entity zombie = s.overworld().getEntity(zombieId);
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 160).orElse(null);
            if (zombie == null || cobbie == null) return null;
            BlockPos at = cobbie.blockPosition();
            zombie.teleportTo(s.overworld(), at.getX() + 0.5, at.getY(), at.getZ() + 2.5,
                    Set.of(), zombie.getYRot(), zombie.getXRot(), true);
            return null;
        });
    }

    // ------------------------------------------------------------------
    // Reads
    // ------------------------------------------------------------------

    private static void awaitOwnerChunk(TestServerContext server) {
        try {
            server.waitFor(s -> s.overworld().isLoaded(CobbieTestSupport.owner(s).blockPosition()), 300);
        } catch (Throwable t) {
            throw new AssertionError("the owner's chunk never loaded after the teleport, so the return"
                    + " would be measured against nothing", t);
        }
    }

    private static void awaitLine(TestServerContext server, int budget) {
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s, 160)
                    .map(c -> c.saidRecently(SeparationReturn.DRIFT_LINE)).orElse(false), budget);
        } catch (Throwable t) {
            throw new AssertionError("he never said \"" + SeparationReturn.DRIFT_LINE + "\" while past the "
                    + limit() + "-block limit: " + state(server), t);
        }
    }

    private static void awaitDistancePast(TestServerContext server, int budget) {
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s, 160).isPresent() && distance(s) > limit(), budget);
        } catch (Throwable t) {
            throw new AssertionError("the walk never took him past the " + limit() + "-block limit: "
                    + state(server), t);
        }
    }

    private static void awaitBack(TestServerContext server, int budget) {
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s, 160).isPresent() && distance(s) <= 6.0, budget);
        } catch (Throwable t) {
            throw new AssertionError("he never came back inside six blocks: " + state(server), t);
        }
    }

    private static double distance(MinecraftServer server) {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(server, 160).orElse(null);
        return cobbie == null ? -1 : Math.sqrt(cobbie.distanceToSqr(CobbieTestSupport.owner(server)));
    }

    private static double distance(TestServerContext server) {
        return server.computeOnServer(CobbieSeparationTest::distance);
    }

    private static int driftLines(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160).map(c -> {
            int found = 0;
            for (String line : c.recentLines()) {
                if (line.contains(SeparationReturn.DRIFT_LINE)) found++;
            }
            return found;
        }).orElse(-1));
    }

    /** The drift lines said after {@code before}, immune to the eight-line window evicting an old one. */
    private static int freshDriftLines(List<String> before, List<String> after) {
        List<String> remaining = new ArrayList<>(before);
        int found = 0;
        for (String line : after) {
            int at = remaining.indexOf(line);
            if (at >= 0) {
                remaining.remove(at);
                continue;
            }
            if (line.contains(SeparationReturn.DRIFT_LINE)) found++;
        }
        return found;
    }

    private static SeparationReturn.Step stepOf(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160)
                .map(CobbieEntity::separationStep).orElse(null));
    }

    private static List<String> lines(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160)
                .map(CobbieEntity::recentLines).orElse(List.of()));
    }

    private static String plan(TestServerContext server, long id) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160)
                .map(c -> String.valueOf(c.planRecord(id))).orElse("no plan " + id));
    }

    private static String state(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 160).map(c -> {
            List<String> lines = new ArrayList<>(c.recentLines());
            return "t=" + s.getTickCount()
                    + " pos=" + c.position()
                    + " dist=" + String.format(java.util.Locale.ROOT, "%.2f", distance(s))
                    + " limit=" + limit()
                    + " step=" + c.separationStep()
                    + " following=" + c.isFollowing()
                    + " navDone=" + c.getNavigation().isDone()
                    + " lines=" + lines;
        }).orElse("no companion in the world at t=" + s.getTickCount()));
    }
}
