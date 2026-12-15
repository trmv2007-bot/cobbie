package com.rishi.cobbie.gametest;

import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.brain.Facts;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.metrics.Metrics;
import com.rishi.cobbie.presence.ActionTiming;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The answers that need no model.
 *
 * <p>A real session asked "what do u have?" and got "i couldn't turn that into a step". His bag is a
 * list in a container and his position is a vector; paying a 4B model to guess at either is how a
 * companion sounds stupid about facts he already holds. This class asks the questions a person
 * actually types, through the real chat channel, and checks three things about every answer:
 *
 * <ul>
 *   <li><b>it names a number the class reads from the world itself</b> — the item count in his
 *       container, his own block position, the distance the game computes; not a number the answer
 *       invented and the test then believed;</li>
 *   <li><b>nothing else happened</b> — no plan started, no model request went out, no failure line.
 *       Read from the recorders that already exist ({@link Metrics}, {@link ActionTiming},
 *       {@link CobbieBrain#inFlightCount()}), per answer, not argued in prose;</li>
 *   <li><b>it lands inside a tick</b> — the whole set of nine shapes is answered in one measured
 *       server-thread pass with a stopwatch on it, and every individual answer arrives long before a
 *       model round trip could have finished.</li>
 * </ul>
 *
 * <p>The window matters: a model round trip on this machine is measured in seconds and every answer
 * below must arrive within three. Anything that quietly fell through to the brain fails on the wait,
 * not on the wording.
 *
 * <p>The fixture holds him still on purpose. A body walking toward the owner while the test reads its
 * position would turn every number into a race, and a race that the answer wins by luck is not
 * evidence.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=CobbieFactsTest}.
 */
public final class CobbieFactsTest implements FabricClientGameTest {

    /** How long an answer is allowed to take. A model round trip is seconds; this is three of them. */
    private static final int ANSWER_TICKS = 60;

    /** One tick at twenty a second. The whole set has to compute inside one of these. */
    private static final long ONE_TICK_NANOS = 50_000_000L;

    /** How far out he is allowed to have been when he answered, in blocks. He is standing still. */
    private static final int DRIFT = 1;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);

            // ---- a known body: a known bag, a known stance, a known distance ----
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.cancelTask("facts test: stand still");
                cobbie.stopFollowing();
                cobbie.interrupt();
                cobbie.addItem(new ItemStack(Items.OAK_LOG, 12));
                cobbie.addItem(new ItemStack(Items.COBBLESTONE, 11));
                cobbie.addItem(new ItemStack(Items.STONE_PICKAXE, 1));
                return null;
            });
            CobbieTestSupport.teleportOwner(server, 10, 0, 6);
            context.waitTicks(5);

            int total = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().inventoryTotal());
            if (total != 24) {
                throw new AssertionError("the fixture did not put 24 items in his bag, it put " + total
                        + " there; every count below would be measuring the fixture");
            }

            // ---- the four questions from the log, verbatim ----
            String bag = ask(context, server, "what do u have?", line -> line.contains("oak_log x12"));
            expectNumber(bag, total, "the item count in his container");
            require(!bag.contains("minecraft:"), "an item id was read out with its namespace: " + bag);
            System.out.println("[gametest] facts bag: \"" + bag + "\"");

            BlockPos at = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            String where = ask(context, server, "where are you?", line -> line.contains(coords(at)));
            BlockPos after = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            if (!after.equals(at)) {
                throw new AssertionError("he moved from " + coords(at) + " to " + coords(after) + " while the"
                        + " position question was asked, so the answer is not checkable");
            }
            System.out.println("[gametest] facts position: \"" + where + "\" (body at " + coords(at) + ")");

            long blocks = server.computeOnServer(s -> Math.round(Math.sqrt(
                    CobbieTestSupport.cobbie(s).orElseThrow().distanceToSqr(CobbieTestSupport.owner(s)))));
            String howFar = ask(context, server, "how far are you?", line -> namesNumber(line, blocks, DRIFT));
            long stillBlocks = server.computeOnServer(s -> Math.round(Math.sqrt(
                    CobbieTestSupport.cobbie(s).orElseThrow().distanceToSqr(CobbieTestSupport.owner(s)))));
            if (Math.abs(stillBlocks - blocks) > DRIFT) {
                throw new AssertionError("the distance moved from " + blocks + " to " + stillBlocks
                        + " blocks while the question was asked");
            }
            System.out.println("[gametest] facts distance: \"" + howFar + "\" (world says " + blocks + " blocks)");

            // ---- what he is doing, idle, and then with a real plan behind the number ----
            String idle = ask(context, server, "what are you doing?", line -> line.contains("(0 steps)"));
            String idleTruth = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .currentTaskDescription());
            if (!"none".equals(idleTruth)) {
                throw new AssertionError("the idle answer said 0 steps but the runner says \"" + idleTruth
                        + "\": the fixture is not idle, so the number proves nothing");
            }
            System.out.println("[gametest] facts idle: \"" + idle + "\"");

            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().moveTo(at.offset(16, 0, 0));
                return null;
            });
            context.waitTicks(2);
            String working = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .currentTaskDescription());
            String progress = progressNumbers(working);
            if (progress == null) {
                throw new AssertionError("the walk never became a plan: the runner says \"" + working
                        + "\", so the busy answer has no number to be right about");
            }
            String doing = ask(context, server, "what are you doing?", line -> line.contains(progress));
            System.out.println("[gametest] facts doing: \"" + doing + "\" (runner says \"" + working + "\")");
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.cancelTask("facts test: done walking");
                cobbie.stopFollowing();
                return null;
            });
            context.waitTicks(5);

            // ---- the rest of the shipped vocabulary, through the same channel ----
            expectAnswered(context, server, "what do you have", "carrying");
            expectAnswered(context, server, "where r u", "i am at ");
            expectAnswered(context, server, "what are u doing", "i am ");
            expectAnswered(context, server, "how far r u", "from you");
            expectAnswered(context, server, "how are you feeling", "my health is");
            expectAnswered(context, server, "what can you see", null);

            // ---- the world questions, against blocks this class placed ----
            server.computeOnServer(s -> {
                BlockPos feet = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition();
                s.overworld().setBlockAndUpdate(feet.offset(3, -2, 0), Blocks.IRON_ORE.defaultBlockState());
                s.overworld().setBlockAndUpdate(feet.offset(2, -2, 2), Blocks.IRON_ORE.defaultBlockState());
                s.overworld().setBlockAndUpdate(feet.offset(-2, -3, 1), Blocks.IRON_ORE.defaultBlockState());
                s.overworld().setBlockAndUpdate(feet.offset(4, -1, -3), Blocks.COAL_ORE.defaultBlockState());
                // Sealed in the dirt two layers down, so a source block cannot spread to his feet.
                s.overworld().setBlockAndUpdate(feet.offset(5, -2, 0), Blocks.WATER.defaultBlockState());
                return null;
            });
            String ore = ask(context, server, "is there any ore nearby", line -> line.contains("iron ore"));
            require(ore.contains("3 iron ore"), "three iron ore were placed and the answer says \"" + ore + "\"");
            require(ore.contains("1 coal ore"), "one coal ore was placed and the answer says \"" + ore + "\"");
            System.out.println("[gametest] facts ore: \"" + ore + "\"");

            String water = ask(context, server, "any water around", line -> line.contains("water"));
            System.out.println("[gametest] facts water: \"" + water + "\"");

            String caveOpen = ask(context, server, "is there a cave nearby", line -> line.contains("sky"));
            require(caveOpen.contains("in the open"),
                    "the flat world has open sky and the answer says \"" + caveOpen + "\"");
            // A roof over his own square is the game's own answer to "is there sky above me".
            server.computeOnServer(s -> {
                BlockPos feet = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        s.overworld().setBlockAndUpdate(feet.offset(dx, 3, dz), Blocks.STONE.defaultBlockState());
                    }
                }
                return null;
            });
            context.waitTicks(2);
            String caveCovered = ask(context, server, "any caves nearby", line -> line.contains("under cover"));
            System.out.println("[gametest] facts cave: \"" + caveOpen + "\" then \"" + caveCovered + "\"");

            // ---- nothing else happened ----
            int fastAnswers = Metrics.fastAnswers();
            int fastPasses = Metrics.fastPasses();
            if (fastPasses != 0) {
                throw new AssertionError(fastPasses + " line(s) were recorded as going to the brain; every"
                        + " line this class typed is a fact question");
            }
            if (fastAnswers < 15) {
                throw new AssertionError("only " + fastAnswers + " answers were recorded; every question above"
                        + " should have been one");
            }
            ActionTiming.Timings last = ActionTiming.last();
            if (last.modelCalls() != 0) {
                throw new AssertionError("an answer carried " + last.modelCalls() + " model call(s): " + last);
            }
            if (CobbieBrain.inFlightCount() != 0) {
                throw new AssertionError("a model request was in flight after the answers: "
                        + CobbieBrain.inFlightCount());
            }
            System.out.println("[gametest] facts metrics: " + fastAnswers + " answered from the game, "
                    + fastPasses + " passed to the brain, last timing " + last);

            // ---- the whole set, timed on the server thread ----
            long nanos = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                Facts.Kind[] kinds = Facts.Kind.values();
                long started = System.nanoTime();
                int answered = 0;
                StringBuilder said = new StringBuilder();
                for (Facts.Kind kind : kinds) {
                    Facts.Answer answer = Facts.answer(cobbie, CobbieTestSupport.owner(s), kind);
                    if (answer == null) continue;
                    answered++;
                    if (said.length() > 0) said.append(" | ");
                    said.append(answer.line());
                }
                long took = System.nanoTime() - started;
                System.out.println("[gametest] facts set: " + answered + " of " + kinds.length
                        + " shapes answered in " + (took / 1000)
                        + " us, one tick is " + (ONE_TICK_NANOS / 1000) + " us: " + said);
                if (answered != kinds.length) {
                    throw new AssertionError("only " + answered + " of " + kinds.length
                            + " shapes could be answered from the world");
                }
                return took;
            });
            if (nanos >= ONE_TICK_NANOS) {
                throw new AssertionError("the whole set took " + (nanos / 1000) + " us, which is more than"
                        + " the " + (ONE_TICK_NANOS / 1000) + " us in one tick");
            }
            System.out.println("[gametest] facts ok: " + fastAnswers + " answers from the game, no plan, "
                    + "no model call, whole set in " + (nanos / 1000) + " us");
        }
    }

    /**
     * Ask one question through the real chat channel and answer the line that came back.
     *
     * <p>A line that merely matches is not an answer to this question: an earlier answer can match the
     * same words, and reading it back would credit the fast path with a reply it never gave. So the
     * wait needs a line that is both new and right, and the no-plan and no-model-call checks happen
     * here, once per answer, rather than in a summary at the end.
     */
    private static String ask(ClientGameTestContext context, TestServerContext server, String words,
            Predicate<String> expected) {
        long planBefore = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        int sentAt = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().tickCount);
        String before = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().lastSpokenLine());
        context.runOnClient(mc -> mc.getConnection().sendChat("cobbie " + words));
        try {
            server.waitFor(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                String said = cobbie.lastSpokenLine();
                return !said.equals(before) && expected.test(said);
            }, ANSWER_TICKS);
        } catch (Throwable t) {
            String said = server.computeOnServer(s -> String.valueOf(
                    CobbieTestSupport.cobbie(s).orElseThrow().recentLines()));
            throw new AssertionError("no answer to \"" + words + "\" within " + ANSWER_TICKS
                    + " ticks. He said " + said + "; brain state " + CobbieBrain.lastState()
                    + " (" + CobbieBrain.lastStateDetail() + "), in flight "
                    + CobbieBrain.inFlightCount(), t);
        }
        int answeredAt = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().tickCount);
        String line = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().lastSpokenLine());
        long planAfter = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        if (planAfter != planBefore) {
            throw new AssertionError("answering \"" + words + "\" created plan " + planAfter
                    + " (was " + planBefore + "): a fact answer must not queue work");
        }
        if (ActionTiming.last().modelCalls() != 0) {
            throw new AssertionError("answering \"" + words + "\" made a model call: " + ActionTiming.last());
        }
        System.out.println("[gametest] facts asked \"" + words + "\" -> " + (answeredAt - sentAt)
                + " tick(s): \"" + line + "\"");
        return line;
    }

    /** The same, for a line whose only requirement is that it is an answer rather than a failure. */
    private static void expectAnswered(ClientGameTestContext context, TestServerContext server, String words,
            String contains) {
        String line = ask(context, server, words, said -> !said.isBlank()
                && !said.contains("couldn't turn that into a step")
                && !said.contains("my brain is not configured")
                && (contains == null || said.contains(contains)));
    }

    private static void expectNumber(String line, int number, String what) {
        if (!line.contains(String.valueOf(number))) {
            throw new AssertionError("the answer \"" + line + "\" does not name " + number + ", which is "
                    + what);
        }
    }

    /** Some number in the line agrees with the world's own reading, to within {@code tolerance}. */
    private static boolean namesNumber(String line, long truth, int tolerance) {
        Matcher matcher = Pattern.compile("-?\\d+").matcher(line);
        while (matcher.find()) {
            try {
                if (Math.abs(Long.parseLong(matcher.group()) - truth) <= tolerance) return true;
            } catch (NumberFormatException tooLong) {
                return false;
            }
        }
        return false;
    }

    /** "x y z" the way the answer prints a block position. */
    private static String coords(BlockPos at) {
        return at.getX() + " " + at.getY() + " " + at.getZ();
    }

    /** The "n/m done" out of the runner's own progress line, or null when no plan is running. */
    private static String progressNumbers(String description) {
        if (description == null) return null;
        Matcher matcher = Pattern.compile("\\((\\d+)/(\\d+) done").matcher(description);
        return matcher.find() ? matcher.group(1) + "/" + matcher.group(2) : null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
