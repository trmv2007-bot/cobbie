package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.OperationalMemory;
import com.rishi.cobbie.memory.OperationalMemory.Entry;
import com.rishi.cobbie.memory.OperationalMemory.Kind;
import com.rishi.cobbie.task.TaskPlan;
import com.rishi.cobbie.task.TaskStep;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The same impossible step, started three times, and the stop that ends it.
 *
 * <p>This is the loop the shipped guard could not see: the retry budget re-offers an identical step,
 * and a model re-planning after a report re-issues the same one, while every individual attempt is
 * legal. The plan here is built the way the parser builds one — a first step that really works, then
 * repeated copies of a step that cannot, at a place with nothing in it.
 *
 * <p>What the class proves, in the order the owner experiences it:
 * <ol>
 *   <li>it stops: the plan ends FAILED on the third start rather than retrying to the end of the plan;</li>
 *   <li>it stops <b>before</b> spending the third attempt: the tripped step failed with zero attempts
 *       recorded, because the refusal is the stop;</li>
 *   <li>he says one line naming what he is stuck on — the verb and the noun, no coordinates;</li>
 *   <li>the stop is in memory as an outcome, so the next decision can see it.</li>
 * </ol>
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Stuck}.
 */
public final class CobbieStuckTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE);
             CobbieTestSupport.Switches permits = CobbieTestSupport.Switches.now()) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy off");
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.command(server, "cobbie permit mining on");
            CobbieTestSupport.command(server, "cobbie permit building on");

            BlockPos first = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition().offset(1, 0, 0));
            BlockPos under = first.below();
            // Bedrock, which the executor refuses before it swings — a failure that is immediate and
            // repeatable, so three starts land inside one plan. Air would not do: a mine at an empty
            // square reads as "already done" to the step check and never becomes a failure at all.
            BlockPos refused = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition().offset(0, 0, 2));
            UUID ownerId = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.addItem(new ItemStack(Items.DIRT, 8));
                CobbieTestSupport.command(s, "setblock " + under.getX() + " " + under.getY() + " " + under.getZ()
                        + " minecraft:stone");
                CobbieTestSupport.command(s, "setblock " + first.getX() + " " + first.getY() + " " + first.getZ()
                        + " minecraft:air");
                CobbieTestSupport.command(s, "setblock " + refused.getX() + " " + refused.getY() + " " + refused.getZ()
                        + " minecraft:bedrock");
                OperationalMemory.clear(cobbie.getOwner());
                return cobbie.getOwner();
            });

            ActionIntent put = new ActionIntent(ActionVocabulary.PLACE, "minecraft:dirt",
                    first.getX(), first.getY(), first.getZ(), "");
            ActionIntent stuck = new ActionIntent(ActionVocabulary.MINE, "minecraft:bedrock",
                    refused.getX(), refused.getY(), refused.getZ(), "");

            String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .offerPlan("clear that stone out", List.of(put, stuck, stuck, stuck, stuck)));
            if (refusal != null) {
                throw new AssertionError("the plan was refused before it started: " + refusal);
            }

            CobbieTestSupport.awaitPlanSettled(server, 600);

            TaskPlan plan = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().lastPlan());
            if (plan == null || !plan.isFinished()) {
                throw new AssertionError("The plan never settled, which is the loop this exists to stop");
            }
            if (plan.status() != TaskPlan.Status.FAILED) {
                throw new AssertionError("A plan repeating one impossible step ended " + plan.status()
                        + ": " + plan.report());
            }
            String abort = plan.abortReason().toLowerCase(Locale.ROOT);
            if (!abort.contains("stuck") || !abort.contains("mine")) {
                throw new AssertionError("The stop does not name what he is stuck on: \"" + plan.abortReason()
                        + "\" | " + plan.report());
            }
            if (!abort.contains("times running")) {
                throw new AssertionError("The stop does not say it kept happening: " + plan.abortReason());
            }

            TaskStep tripped = null;
            for (TaskStep step : plan.steps()) {
                if (step.result() != null && step.result().toLowerCase(Locale.ROOT).contains("stuck")) {
                    tripped = step;
                    break;
                }
            }
            if (tripped == null) {
                throw new AssertionError("No step recorded the stop: " + plan.report());
            }
            if (tripped.attempts() != 0) {
                throw new AssertionError("The refused third start was spent anyway (" + tripped.attempts()
                        + " attempts on the tripped step)");
            }
            if (plan.doneCount() != 1) {
                throw new AssertionError("The first, working step did not complete: " + plan.report());
            }

            boolean said = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                    .map(c -> c.saidRecently("stuck")).orElse(false));
            if (!said) {
                throw new AssertionError("He stopped without saying he was stuck; he said "
                        + server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                        .map(c -> String.join(" | ", c.recentLines())).orElse("nothing")));
            }

            boolean remembered = server.computeOnServer(s -> {
                for (Entry entry : OperationalMemory.entries(ownerId)) {
                    if (entry.kind() != Kind.OUTCOME) continue;
                    if (!entry.subject().toLowerCase(Locale.ROOT).contains("mine")) continue;
                    if (entry.fact() != null && entry.fact().toLowerCase(Locale.ROOT).contains("failed 3 times")) {
                        return true;
                    }
                }
                return false;
            });
            if (!remembered) {
                throw new AssertionError("The loop is not in memory; the next decision cannot see it: "
                        + server.computeOnServer(s -> OperationalMemory.listing(ownerId)));
            }

            System.out.println("[gametest] stopped on the third start: \"" + plan.abortReason() + "\" | "
                    + plan.status() + ", " + plan.doneCount() + " step done, tripped step attempts="
                    + tripped.attempts());
        }
    }
}
