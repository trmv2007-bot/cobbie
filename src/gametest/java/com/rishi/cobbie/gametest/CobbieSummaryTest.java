package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.brain.ConversationSummary;
import com.rishi.cobbie.brain.CobbiePrompt;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.CobbieMemory;
import com.rishi.cobbie.skill.SkillRegistry;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.Difficulty;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The conversation outgrows the prompt window and what left it is condensed, not lost.
 *
 * <p>The window is the real one — {@code max_chat_history}, the number the prompt replays — and the
 * overflow is driven the way the game drives it: turns are added through {@link CobbieMemory}, and the
 * refresh is asked for through {@link ConversationSummary}. What the class deliberately does <b>not</b>
 * do is call the model: the summariser is a lambda, so the run is deterministic and does not depend on
 * the owner's gateway being up. The prose the model actually writes is covered by the unit tests; what
 * this class proves is the part only a running game can show — that the stored turn is gone from the
 * prompt, that a summary is in the prompt in its own section, that the recent turns are still replayed
 * beside it, and that all of it came back off disk.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Summary}.
 */
public final class CobbieSummaryTest implements FabricClientGameTest {

    /** What the stand-in summariser says. Nothing imperative in it, on purpose. */
    private static final String MEMORY = "They talked about a mine north of the house and agreed to dig "
            + "it out before dark. The owner wanted the iron kept in the chest by the door.";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy off");
            CobbieTestSupport.command(server, "cobbie stay");

            // A different window than the shipped 12 is allowed by config; the test stays inside the
            // store's own 40-message cap so the overflow is the mechanism being tested, not the trim.
            int window = Math.max(4, Math.min(20, CobbieConfig.getMaxChatHistory()));
            int turns = (window + ConversationSummary.CHUNK_MESSAGES) / 2 + 2;

            ConversationSummary.resetForTesting();
            UUID ownerId = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                CobbieMemory.clear(cobbie.getOwner());
                for (int i = 1; i <= turns; i++) {
                    CobbieMemory.addTurn(cobbie.getOwner(),
                            "turn " + i + " — put the iron in the chest by the door",
                            "turn " + i + " — done, the iron is in the chest");
                }
                return cobbie.getOwner();
            });

            int due = server.computeOnServer(s -> ConversationSummary.due(ownerId, window));
            if (due <= 0) {
                throw new AssertionError("The window of " + window + " did not overflow after "
                        + turns + " turns; the trigger is not seeing what the prompt sees");
            }

            int folded = server.computeOnServer(s -> ConversationSummary.refresh(ownerId, window,
                    (system, ask) -> CompletableFuture.completedFuture(MEMORY)));
            if (folded != due) {
                throw new AssertionError("The refresh folded " + folded + " of the " + due
                        + " messages that had left the window");
            }

            // --- what is stored now ---
            String summary = server.computeOnServer(s -> CobbieMemory.summary(ownerId));
            if (!MEMORY.equals(summary)) {
                throw new AssertionError("The summary was not stored as it came back: \"" + summary + "\"");
            }
            String oldestFolded = "turn 1 — put the iron in the chest by the door";
            String newestQuestion = "turn " + turns + " — put the iron in the chest by the door";
            String newestAnswer = "turn " + turns + " — done, the iron is in the chest";
            List<CobbieMemory.Message> recent = server.computeOnServer(
                    s -> CobbieMemory.history(ownerId, window));
            if (recent.size() != window) {
                throw new AssertionError("The window holds " + recent.size() + " messages after a fold, not "
                        + window);
            }
            if (!CobbieMemory.ROLE_USER.equals(recent.get(0).role())) {
                throw new AssertionError("The replayed window starts on an answer: " + recent.get(0));
            }
            if (!recent.get(recent.size() - 1).content().equals(newestAnswer)) {
                throw new AssertionError("The newest answer is not at the end of the window: "
                        + recent.get(recent.size() - 1).content());
            }
            boolean newestQuestionKept = recent.stream().anyMatch(m -> m.content().equals(newestQuestion));
            if (!newestQuestionKept) {
                throw new AssertionError("The newest question fell out of the window it should fit in");
            }
            for (CobbieMemory.Message m : recent) {
                if (m.content().equals(oldestFolded)) {
                    throw new AssertionError("A message the summary now stands for is still replayed: " + m);
                }
            }

            // --- and what the prompt carries ---
            String system = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                return CobbiePrompt.systemPrompt(cobbie.companionName(), cobbie.perceive(),
                        CobbieMemory.longTermSummary(ownerId), CobbieMemory.summary(ownerId),
                        com.rishi.cobbie.memory.WorldMemory.promptBlock(cobbie, ownerId, "where is the iron"),
                        "", SkillRegistry.describeForPrompt(4), "");
            });
            int section = system.indexOf("WHAT HAPPENED EARLIER IN THIS CONVERSATION");
            if (section < 0) {
                throw new AssertionError("The prompt has no conversation-memory section: " + system);
            }
            if (!system.contains(MEMORY)) {
                throw new AssertionError("The summary is not in the prompt in front of the model");
            }
            if (system.contains(oldestFolded)) {
                throw new AssertionError("The prompt still carries a turn the summary replaced");
            }
            if (system.indexOf("PERMITTED ACTIONS RIGHT NOW") < section) {
                throw new AssertionError("The summary section sits above the rules");
            }
            System.out.println("[gametest] prompt carries " + recent.size()
                    + " recent turns and this summary: "
                    + system.substring(section, Math.min(system.length(), section + 260)).replace('\n', ' '));

            // --- off disk ---
            CobbieMemory.setFileForTesting(null);   // point back at config/cobbie_memory.json and re-read
            String reloaded = server.computeOnServer(s -> CobbieMemory.summary(ownerId));
            if (!MEMORY.equals(reloaded)) {
                throw new AssertionError("The summary did not survive a reload of the memory file: \""
                        + reloaded + "\"");
            }
            String inspected = server.computeOnServer(s -> CobbieMemory.inspect(ownerId));
            if (!inspected.contains("iron kept in the chest")) {
                throw new AssertionError("/cobbie memory does not show the summary: " + inspected);
            }
            System.out.println("[gametest] summary survived the reload and " + folded
                    + " messages left the window");
        }
    }
}
