package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunityAssessor;
import com.rishi.cobbie.opportunity.OpportunityCycle;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import com.rishi.cobbie.opportunity.Shortlist;
import com.rishi.cobbie.task.TaskPlan;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.List;
import java.util.Set;

/**
 * RIS-247, forced: the card that was born failing is bounded and completes, and a rule cancellation
 * leaves a mark.
 *
 * <p>The measured day offered {@code find} ten times and the model took it eight times; all eight plans
 * were cancelled by the companion's own 24-block return rule 120-140 ticks after starting. The card
 * could start and could not finish, because its wander aimed at {@code exploration_radius} (48) around
 * the owner while the rule cancels past 24. This class makes the chooser pick {@code find} every time,
 * which is the worst case the model produced, and asks the two questions the fix must answer:
 *
 * <ol>
 *   <li><b>the worst case completes</b> — the chooser is forced to the FIND card at the owner's side,
 *       the card carries both walks with targets the assessor checked, and the plan reaches COMPLETED
 *       with the walk evidence. The furthest step is quoted against the rule and against 26.4, the
 *       nearest square the old card could pick;</li>
 *   <li><b>the card is not offered at a distance where it cannot finish</b> — the owner is moved past
 *       the limit, and the assessor's own line says why it withheld the card;</li>
 *   <li><b>a rule cancellation is remembered</b> — a deliberately old-shaped unbounded wander of the
 *       same family goes through {@code startOpportunity}, the return rule cancels it, and the assessor
 *       withholds {@code find} for the stated five minutes while the owner stays at the spot. When the
 *       owner walks more than the separation limit away from where the rule cancelled it, the same card
 *       returns: the memory is a situation, not a ban.</li>
 * </ol>
 *
 * <p><b>The forced chooser is the shipped socket.</b> {@link OpportunitySelector#setScript} replaces
 * only the model's answer; the assessment, the decision log, {@code OpportunityCycle}'s dispatch and the
 * shipped plan runner are the ones a player gets. Every decision is labelled {@code scripted} in the
 * recorder, so this run cannot be read as a measurement of the model.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=FindBound}.
 */
public final class CobbieFindBoundTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
             TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                     Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieEntity cobbie = CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "exploration", true);
            // The deck is kept to the one family this class is about: an unrelated card winning would
            // make the forced chooser measure the deck instead of the find card.
            for (String off : List.of("mining", "building", "collection", "crafting", "containers", "combat")) {
                CobbieTestSupport.permit(server, off, false);
            }
            CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);
            CobbieTestSupport.command(server, "time set noon");

            // The trap scene: the owner stands beside him, which is where the old card's nearest target
            // (26.4 blocks from the owner) still crossed the 24-block line.
            server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                BlockPos at = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition().offset(2, 0, 0);
                owner.teleportTo(s.overworld(), at.getX() + 0.5, at.getY(), at.getZ() + 0.5,
                        Set.of(), owner.getYRot(), owner.getXRot(), true);
                return null;
            });
            CobbieTestSupport.elapsed(server, 20);

            OpportunitySelector.setScript(cards -> {
                for (OpportunitySelector.Card card : cards) {
                    if (card.opportunity().kind() == Opportunity.Kind.FIND) {
                        System.out.println("[find-bound] the chooser is offered " + card.id() + " · "
                                + card.opportunity().brief());
                        return "{\"choice\":\"" + card.id() + "\"}";
                    }
                }
                System.out.println("[find-bound] the deck has no FIND: " + cards.stream()
                        .map(c -> c.id() + "(" + c.opportunity().kind().label() + ")").toList());
                return "{\"choice\":\"wait\",\"why\":\"no find card on the deck\"}";
            });
            try {
                int limit = CobbieConfig.getSeparationLimitBlocks();
                int exploration = Math.max(8, CobbieConfig.getExplorationRadius());
                double oldNearest = 0.55 * exploration;
                long planBefore = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                        .orElseThrow().latestPlanId());

                // ---- 1. The forced worst case: FIND, at the owner's side, must complete. ----
                CobbieTestSupport.command(server, "cobbie autonomy creative");
                try {
                    server.waitFor(s -> {
                        CobbieEntity c = CobbieTestSupport.cobbie(s).orElse(null);
                        if (c == null) return false;
                        TaskPlan plan = c.lastPlan();
                        return plan != null && plan.id() > planBefore
                                && "looking around a bit".equals(plan.request());
                    }, 1200);
                } catch (Throwable t) {
                    throw new AssertionError("The forced chooser never started a find plan; the assessor's"
                            + " last line was \"" + OpportunityAssessor.lastFindDecision() + "\" and the"
                            + " last decision was \"" + OpportunityCycle.lastDecision() + "\"", t);
                }

                long findPlan = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                        .orElseThrow().lastPlan().id());
                BlockPos ownerAt = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
                BlockPos home = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                        .orElseThrow().blockPosition());
                server.waitFor(s -> {
                    String record = CobbieTestSupport.cobbie(s)
                            .map(c -> c.planRecord(findPlan)).orElse(null);
                    return record != null && (record.contains("COMPLETED") || record.contains("CANCELLED")
                            || record.contains("FAILED") || record.contains("EXPIRED"));
                }, 1600);

                TaskPlan plan = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                        .orElseThrow().lastPlan());
                if (plan.id() != findPlan) {
                    throw new AssertionError("The find plan " + findPlan + " was not the last plan when it"
                            + " settled; plan " + plan.id() + " ran over it: " + plan.report());
                }
                if (plan.status() != TaskPlan.Status.COMPLETED) {
                    throw new AssertionError("The forced find plan did not complete: " + plan.status()
                            + " — " + plan.report());
                }
                double furthest = 0.0;
                for (int i = 0; i < plan.steps().size(); i++) {
                    ActionIntent step = plan.steps().get(i).intent();
                    if (!ActionVocabulary.WALK_TO.equals(step.action())) {
                        throw new AssertionError("The bounded find carried a step that is not one of its"
                                + " own walks: " + step.action());
                    }
                    furthest = Math.max(furthest, Math.sqrt(
                            new BlockPos(step.x(), step.y(), step.z()).distSqr(ownerAt)));
                }
                if (furthest > limit - 1) {
                    throw new AssertionError("The find card reached " + String.format("%.1f", furthest)
                            + " blocks from the owner, at the " + limit + "-block rule: the trap is not"
                            + " closed — " + plan.report());
                }
                if (furthest >= oldNearest) {
                    throw new AssertionError("The card reached " + String.format("%.1f", furthest)
                            + " blocks, which is still inside the old card's nearest possible target ("
                            + String.format("%.1f", oldNearest) + "): the card was not bounded");
                }
                if (!plan.report().contains("walk-to [done)")) {
                    throw new AssertionError("The find plan has no walk evidence: " + plan.report());
                }
                ActionIntent outbound = plan.steps().get(0).intent();
                double went = Math.sqrt(new BlockPos(outbound.x(), outbound.y(), outbound.z())
                        .distSqr(home));
                if (went < 8.0) {
                    throw new AssertionError("The bounded find aimed less than eight blocks from home ("
                            + String.format("%.1f", went) + "), so the errand was not a wander: "
                            + plan.report());
                }
                double back = server.computeOnServer(s -> {
                    CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
                    return Math.sqrt(c.distanceToSqr(CobbieTestSupport.owner(s)));
                });
                if (back > 6.0) {
                    throw new AssertionError("The find plan completed but he is not back with the owner: "
                            + String.format("%.1f", back) + " blocks — " + plan.report());
                }
                String decision = OpportunityCycle.lastDecision();
                String assessor = OpportunityAssessor.lastFindDecision();
                System.out.println("[find-bound] worst case: the chooser was forced to FIND");
                System.out.println("[find-bound] assessor: \"" + assessor + "\"");
                System.out.println("[find-bound] decision: " + decision);
                System.out.println("[find-bound] plan: COMPLETED — " + plan.report());
                System.out.println("[find-bound] furthest step " + String.format("%.1f", furthest)
                        + " blocks from the owner, inside the " + limit + "-block rule; the old card's"
                        + " nearest possible target was " + String.format("%.1f", oldNearest));

                // ---- 2. The card is not offered when the distance itself makes it impossible. ----
                CobbieTestSupport.command(server, "cobbie autonomy assistive");
                CobbieTestSupport.teleportOwner(server, 30.0, 0.0, 0.0);
                CobbieTestSupport.elapsed(server, 20);
                Shortlist separated = assess(server);
                if (findOf(separated) != null) {
                    throw new AssertionError("The owner is past the " + limit + "-block line and the"
                            + " assessor still offered FIND: " + separated.describe() + " — "
                            + OpportunityAssessor.lastFindDecision());
                }
                System.out.println("[find-bound] owner moved past the line: the assessor says \""
                        + OpportunityAssessor.lastFindDecision() + "\" and the deck is "
                        + separated.describe());

                // ---- 3. A rule cancellation leaves a mark, in the same situation only. ----
                CobbieTestSupport.teleportOwner(server, -30.0, 0.0, 0.0);
                awaitHome(server);
                BlockPos ownerHere = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
                BlockPos far = groundEastOf(server, 40);
                Opportunity oldShape = new Opportunity("forced-find", Opportunity.Kind.FIND,
                        "the old unbounded wander, forced so the rule cancels it", "a recall to measure",
                        List.of(), 400, Opportunity.Risk.LOW, 0, List.of(), "the old unbounded wander",
                        List.of(new ActionIntent(ActionVocabulary.WALK_TO, "", far.getX(), far.getY(),
                                far.getZ(), CobbieEntity.EXPLORE_WALK)));
                long beforeCancel = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                        .orElseThrow().latestPlanId());
                String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                        .orElseThrow().startOpportunity(oldShape));
                if (refusal != null) {
                    throw new AssertionError("The forced old-shaped wander was refused before it started: "
                            + refusal);
                }
                long cancelled = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                        .orElseThrow().latestPlanId());
                if (cancelled == beforeCancel) {
                    throw new AssertionError("The forced wander produced no plan");
                }
                try {
                    server.waitFor(s -> {
                        String record = CobbieTestSupport.cobbie(s)
                                .map(c -> c.planRecord(cancelled)).orElse(null);
                        return record != null && record.contains("CANCELLED");
                    }, 900);
                } catch (Throwable t) {
                    throw new AssertionError("The forced wander was not cancelled by the return rule: "
                            + server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                            .map(c -> c.planRecord(cancelled)).orElse("no plan")), t);
                }
                Shortlist cooling = assess(server);
                if (findOf(cooling) != null) {
                    throw new AssertionError("A find plan was just cancelled by the rule and the assessor"
                            + " offered FIND again at the same spot: " + cooling.describe());
                }
                String cooled = OpportunityAssessor.lastFindDecision();
                if (!cooled.contains("cooldown")) {
                    throw new AssertionError("The assessor withheld FIND for another reason than the"
                            + " cooldown, so the mark was not read: \"" + cooled + "\"");
                }
                System.out.println("[find-bound] cancelled: " + server.computeOnServer(s ->
                        CobbieTestSupport.cobbie(s).map(c -> c.planRecord(cancelled)).orElse("no plan")));
                System.out.println("[find-bound] same spot, same card: \"" + cooled + "\"");

                awaitHome(server);
                Shortlist stillCooling = assess(server);
                if (findOf(stillCooling) != null) {
                    throw new AssertionError("He is back at the owner's side and the assessor offered the"
                            + " cancelled find again inside the cooldown: " + stillCooling.describe());
                }
                System.out.println("[find-bound] back at the owner's side inside the cooldown: \""
                        + OpportunityAssessor.lastFindDecision() + "\"");

                // The same card, a new situation: the owner is more than the separation limit from the
                // square the rule cancelled at, so the memory must not withhold it forever.
                CobbieTestSupport.teleportOwner(server, 26.0, 0.0, 0.0);
                CobbieTestSupport.elapsed(server, 20);
                awaitHome(server);
                Shortlist moved = assess(server);
                Opportunity found = findOf(moved);
                BlockPos ownerNow = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
                if (found == null) {
                    throw new AssertionError("The owner moved " + Math.round(Math.sqrt(
                            ownerHere.distSqr(ownerNow))) + " blocks from the cancellation spot and the"
                            + " assessor still withheld FIND: " + moved.describe() + " — "
                            + OpportunityAssessor.lastFindDecision());
                }
                System.out.println("[find-bound] a new situation: \"" + OpportunityAssessor.lastFindDecision()
                        + "\" — the card is back on the deck (" + found.brief() + ")");
                if (ownerHere.distSqr(ownerNow) <= (long) limit * limit) {
                    throw new AssertionError("The test's own premise failed: the owner is still inside the"
                            + " remembered area, so the mark should still hold");
                }
            } finally {
                OpportunitySelector.clearScript();
            }
        }
    }

    // ---- helpers ----

    private static Shortlist assess(TestServerContext server) {
        return server.computeOnServer(s -> OpportunityAssessor.assess(
                CobbieTestSupport.cobbie(s).orElseThrow()));
    }

    private static Opportunity findOf(Shortlist list) {
        for (Opportunity o : list.items()) {
            if (o.kind() == Opportunity.Kind.FIND) return o;
        }
        return null;
    }

    private static void awaitHome(TestServerContext server) {
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s)
                    .map(c -> Math.sqrt(c.distanceToSqr(CobbieTestSupport.owner(s))) <= 6.0)
                    .orElse(false), 900);
        } catch (Throwable t) {
            throw new AssertionError("He never came back inside six blocks of the owner: "
                    + server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                    .map(c -> String.format("%.1f blocks, return=%s", Math.sqrt(c.distanceToSqr(
                            CobbieTestSupport.owner(s))), c.separationStep()))
                    .orElse("no companion")), t);
        }
    }

    /** A flat-world square this many blocks east of the owner, at the surface. */
    private static BlockPos groundEastOf(TestServerContext server, int blocks) {
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            BlockPos owner = CobbieTestSupport.owner(s).blockPosition();
            int x = owner.getX() + blocks;
            int z = owner.getZ();
            return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        });
    }
}
