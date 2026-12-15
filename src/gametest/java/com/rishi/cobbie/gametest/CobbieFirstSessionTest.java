package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.CobbieMemory;
import com.rishi.cobbie.presence.ActionTiming;
import com.rishi.cobbie.task.StepCheck;
import com.rishi.cobbie.task.TaskPlan;
import com.rishi.cobbie.task.TaskStep;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Rishi's first live session with Spark, replayed line for line.
 *
 * <p>The four lines he typed were {@code what do u have?}, {@code mine some logs for me},
 * {@code mine wood for me} and {@code scan the location and tell me if u find any caves}. The
 * session log on 2026-12-15 shows four defects in the replies: questions were rewritten into
 * "i couldn't turn that into a step"; the two mine orders depended on model coordinates (one queued
 * no step, the other sent him to a grass block for an oak log and died at adoption); a failed plan
 * made a follow-up model call whose answer arrived late, and a pending intervention was never
 * closed; and one order produced two or more chat lines.
 *
 * <p>By default the brain is a scripted HTTP server on localhost answering in the mod's own wire
 * format, with the reply shapes Spark produced in that session. With {@code COBBIE_MODEL} set (for
 * example {@code -Pcobbie.session.brain=ollama,http://127.0.0.1:11434,SparkLLM/Spark-X2.6-4B:q4_k_m})
 * the same four lines are sent to the configured live brain instead, and the outcome is proven the
 * same way: one line per utterance, no failed order for a question, a real log mined for both mine
 * orders.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=FirstSession}.
 */
public final class CobbieFirstSessionTest implements FabricClientGameTest {

    private static final String QUESTION_BAG = "what do u have?";
    private static final String ORDER_LOGS = "mine some logs for me";
    private static final String ORDER_WOOD = "mine wood for me";
    private static final String QUESTION_CAVES = "scan the location and tell me if u find any caves";

    private static final List<String> HEARD = Collections.synchronizedList(new ArrayList<>());
    private static final Deque<String> REPLIES = new ConcurrentLinkedDeque<>();

    static {
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register(
                (message, overlay) -> HEARD.add(message.getString()));
    }

    private static HttpServer brain;

    @Override
    public void runTest(ClientGameTestContext context) {
        boolean live = liveMode();
        String baseBefore = CobbieConfig.getBaseUrl();
        String modelBefore = CobbieConfig.getModel();
        String providerBefore = CobbieConfig.getProvider();
        int maxTokens = CobbieConfig.getMaxTokens();
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
                TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);
            CobbieTestSupport.permit(server, "mining", true);
            CobbieTestSupport.permit(server, "building", false);
            CobbieTestSupport.permit(server, "containers", false);
            CobbieTestSupport.permit(server, "combat", false);
            CobbieTestSupport.permit(server, "player_combat", false);
            CobbieTestSupport.permit(server, "exploration", false);
            CobbieTestSupport.permit(server, "collection", false);
            CobbieTestSupport.permit(server, "crafting", false);
            CobbieTestSupport.permit(server, "ender_chest", false);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            // The live session listened to every line without a "cobbie" prefix; the default mode is
            // MENTION, so the replay sets the same mode the session ran in and Switches restores it.
            if (!CobbieConfig.setChatMode("ALWAYS_LISTEN")
                    || CobbieConfig.getChatMode() != CobbieConfig.ChatMode.ALWAYS_LISTEN) {
                throw new AssertionError("could not put chat mode into ALWAYS_LISTEN for the replay");
            }

            UUIDHolder ownerId = new UUIDHolder(server.computeOnServer(s -> CobbieTestSupport.owner(s).getUUID()));
            server.computeOnServer(s -> {
                CobbieMemory.clear(ownerId.value);
                return null;
            });

            BlockPos home = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            BlockPos ownerPos = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            BlockPos grass = home.below();
            BlockState ground = server.computeOnServer(s -> s.overworld().getBlockState(grass));
            if (!ground.is(Blocks.GRASS_BLOCK)) {
                throw new AssertionError("fixture: the ground under him is " + ground
                        + ", not grass_block, so the model's wrong-coordinate reply cannot be staged");
            }
            List<BlockPos> grove = server.computeOnServer(s -> {
                List<BlockPos> placed = new ArrayList<>();
                int[][] offsets = {{2, 0, 1}, {-2, 0, 1}, {0, 0, -2}, {2, 0, -2}, {-2, 0, -1}, {1, 0, 2}};
                for (int[] offset : offsets) {
                    BlockPos base = home.offset(offset[0], offset[1], offset[2]);
                    if (base.equals(home) || base.closerThan(ownerPos, 1.5)) continue;
                    if (!s.overworld().getBlockState(base).isAir()
                            || !s.overworld().getBlockState(base.above()).isAir()) continue;
                    s.overworld().setBlockAndUpdate(base, Blocks.OAK_LOG.defaultBlockState());
                    s.overworld().setBlockAndUpdate(base.above(), Blocks.OAK_LOG.defaultBlockState());
                    placed.add(base.immutable());
                    placed.add(base.above().immutable());
                    if (placed.size() >= 6) break;
                }
                if (placed.size() < 4) {
                    throw new AssertionError("fixture: could place only " + placed.size()
                            + " oak logs around " + home + " for the grove");
                }
                for (BlockPos log : placed) {
                    if (!s.overworld().getBlockState(log).is(Blocks.OAK_LOG)) {
                        throw new AssertionError("fixture: " + log + " is not an oak log after placement");
                    }
                }
                return List.copyOf(placed);
            });
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(new ItemStack(Items.STONE_PICKAXE, 1));
                body.addItem(new ItemStack(Items.OAK_LOG, 12));
                return null;
            });
            final List<BlockPos> grovePositions = grove;
            int logsBefore = countLogs(server, grovePositions);

            if (live) {
                CobbieTestSupport.awaitBrain(server);
                CobbieLiveDecisionTest.warmModel();
                System.out.println("[first-session] live brain: provider=" + CobbieConfig.getProvider()
                        + " model=" + CobbieConfig.getModel() + " at " + CobbieConfig.getBaseUrl());
            } else {
                startBrain(server, maxTokens);
                script("{\"answer\":\"You have 12 oak logs and a stone pickaxe in your bag — nothing else.\","
                        + "\"doing\":false,\"actions\":[]}");
                script("{\"answer\":\"I'll mine some logs for you.\",\"doing\":true,\"actions\":[]}");
                script("{\"answer\":\"On it — mining that oak log now.\",\"doing\":true,\"actions\":["
                        + "{\"action\":\"mine\",\"target\":\"oak_log\","
                        + "\"x\":" + grass.getX() + ",\"y\":" + grass.getY() + ",\"z\":" + grass.getZ()
                        + "}]}");
                script("{\"answer\":\"I'm scanning the area around you and don't see any caves nearby.\","
                        + "\"doing\":false,\"actions\":[]}");
                System.out.println("[first-session] scripted brain at http://127.0.0.1:"
                        + brain.getAddress().getPort() + " (provider ollama)");
            }
            System.out.println("[first-session] scene: home=" + home.toShortString() + " owner="
                    + ownerPos.toShortString() + " grass=" + grass.toShortString() + " grove="
                    + grovePositions + " logs=" + logsBefore + " chat=" + CobbieConfig.getChatMode());

            // The code, not the model, locates logs: the nearest one the mine verb's gate accepts.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                CobbieEntity.MineTarget target = body.nearestMineTarget("logs");
                require(target != null, "nearestMineTarget(\"logs\") found nothing in the grove "
                        + grovePositions + " around " + home);
                BlockPos at = new BlockPos(target.x(), target.y(), target.z());
                require(grovePositions.contains(at), "the code found " + at + ", outside the grove");
                require(s.overworld().getBlockState(at).is(Blocks.OAK_LOG),
                        "the code's target " + at + " is " + s.overworld().getBlockState(at)
                                + ", not an oak log");
                ActionIntent intent = new ActionIntent(ActionVocabulary.MINE, target.target(),
                        target.x(), target.y(), target.z(), "");
                String refusal = body.cannotStart(intent);
                require(refusal == null, "cannotStart refused the code-found log " + at + ": " + refusal);
                StepCheck check = body.checkStep(intent);
                require(check.isReady(), "checkStep is " + check + " for the code-found log " + at);
                System.out.println("[first-session] code mine lookup: target=" + target.target()
                        + " at " + at.toShortString() + " block=minecraft:oak_log cannotStart=null checkStep=READY");
                return null;
            });

            // ---- 1. what do u have? ----
            long planBefore = latestPlan(server);
            List<String> heard = ask(server, context, QUESTION_BAG, live);
            requireOneLine(heard, QUESTION_BAG, live);
            requirePlanNotBorn(server, planBefore, QUESTION_BAG);
            require(instructionCalls() == 1, "\"" + QUESTION_BAG + "\" cost " + instructionCalls()
                    + " model call(s), not one");
            requireNoRepairLine(heard, QUESTION_BAG);
            if (!live) {
                requireExact(heard, "You have 12 oak logs and a stone pickaxe in your bag — nothing else.",
                        QUESTION_BAG);
            }
            System.out.println("[first-session] 1. \"" + QUESTION_BAG + "\" -> " + quoted(heard)
                    + " | plans=no | model calls=" + instructionCalls());

            // ---- 2. mine some logs for me: the model queued no step; the code finds a log ----
            long planBeforeLogs = latestPlan(server);
            heard = ask(server, context, ORDER_LOGS, live);
            requireOneLine(heard, ORDER_LOGS, live);
            requireNoRepairLine(heard, ORDER_LOGS);
            require(instructionCalls() == 1, "\"" + ORDER_LOGS + "\" cost " + instructionCalls()
                    + " model call(s), not one");
            PlanView mineLogs = lastPlanView(server);
            requireMineCompleted(mineLogs, planBeforeLogs, ORDER_LOGS, grovePositions, grass, heard);
            int logsAfterLogs = countLogs(server, grovePositions);
            require(logsAfterLogs == logsBefore - 1, "\"" + ORDER_LOGS + "\" left " + logsAfterLogs
                    + " oak logs in the grove, expected " + (logsBefore - 1));
            System.out.println("[first-session] 2. \"" + ORDER_LOGS + "\" -> " + quoted(heard)
                    + " | plan=" + mineLogs + " | logs " + logsBefore + "->" + logsAfterLogs);

            // ---- 3. mine wood for me: the model pointed at grass_block; the code pointed at a log ----
            long planBeforeWood = latestPlan(server);
            heard = ask(server, context, ORDER_WOOD, live);
            requireOneLine(heard, ORDER_WOOD, live);
            requireNoRepairLine(heard, ORDER_WOOD);
            require(instructionCalls() == 1, "\"" + ORDER_WOOD + "\" cost " + instructionCalls()
                    + " model call(s), not one");
            PlanView mineWood = lastPlanView(server);
            requireMineCompleted(mineWood, planBeforeWood, ORDER_WOOD, grovePositions, grass, heard);
            require(mineWood.x() != grass.getX() || mineWood.y() != grass.getY()
                            || mineWood.z() != grass.getZ(),
                    "the wood order used the model's grass_block coordinate " + mineWood);
            int logsAfterWood = countLogs(server, grovePositions);
            require(logsAfterWood == logsAfterLogs - 1, "\"" + ORDER_WOOD + "\" left " + logsAfterWood
                    + " oak logs in the grove, expected " + (logsAfterLogs - 1));
            BlockState grassAfter = blockAt(server, grass);
            require(grassAfter.is(Blocks.GRASS_BLOCK), "the model's grass_block coordinate " + grass
                    + " became " + grassAfter + " during \"" + ORDER_WOOD + "\"");
            System.out.println("[first-session] 3. \"" + ORDER_WOOD + "\" -> " + quoted(heard)
                    + " | plan=" + mineWood + " | model's grass coord still grass_block at "
                    + grass.toShortString() + " | logs " + logsAfterLogs + "->" + logsAfterWood);

            // ---- 4. the cave question ----
            planBefore = latestPlan(server);
            heard = ask(server, context, QUESTION_CAVES, live);
            requireOneLine(heard, QUESTION_CAVES, live);
            requirePlanNotBorn(server, planBefore, QUESTION_CAVES);
            require(instructionCalls() == 1, "\"" + QUESTION_CAVES + "\" cost " + instructionCalls()
                    + " model call(s), not one");
            requireNoRepairLine(heard, QUESTION_CAVES);
            if (!live) {
                requireExact(heard,
                        "I'm scanning the area around you and don't see any caves nearby.",
                        QUESTION_CAVES);
            }
            System.out.println("[first-session] 4. \"" + QUESTION_CAVES + "\" -> " + quoted(heard)
                    + " | plans=no | model calls=" + instructionCalls());

            System.out.println("[first-session] summary: 4 of 4 utterances answered with one line each;"
                    + " both mine orders completed on real oak logs (logs " + logsBefore + "->"
                    + logsAfterWood + "); questions queued no plan; grass at " + grass.toShortString()
                    + " untouched");
        } finally {
            stopBrain();
            if (!live) {
                CobbieBrain.configure(baseBefore, modelBefore, "", providerBefore, 0.4, maxTokens, 5, 120, 1);
            }
        }
    }

    private record UUIDHolder(java.util.UUID value) {}

    private record PlanView(long id, String request, String status, int steps, String action,
                            String target, int x, int y, int z, String stepStatus, String report) {}

    private static PlanView lastPlanView(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
            TaskPlan plan = body.lastPlan();
            if (plan == null) return null;
            TaskStep step = plan.steps().isEmpty() ? null : plan.steps().get(0);
            ActionIntent intent = step == null ? null : step.intent();
            return new PlanView(plan.id(), plan.request(), plan.status().name(), plan.steps().size(),
                    intent == null ? "" : intent.action(),
                    intent == null ? "" : intent.target(),
                    intent == null ? 0 : intent.x(),
                    intent == null ? 0 : intent.y(),
                    intent == null ? 0 : intent.z(),
                    step == null ? "" : step.status().name(),
                    plan.report());
        });
    }

    private static boolean liveMode() {
        String model = System.getenv("COBBIE_MODEL");
        return model != null && !model.isBlank();
    }

    private static void requireMineCompleted(PlanView plan, long before, String utterance,
                                             List<BlockPos> grove, BlockPos grass, List<String> heard) {
        require(plan != null, "\"" + utterance + "\" minted no plan; heard " + heard);
        require(plan.id() > before, "\"" + utterance + "\" did not mint a new plan: " + plan);
        require(plan.request().equals(utterance), "the plan for \"" + utterance + "\" carries request \""
                + plan.request() + "\"");
        require("COMPLETED".equals(plan.status()), "\"" + utterance + "\" plan is " + plan.status()
                + ", not COMPLETED: " + plan.report() + " | heard " + heard);
        require(plan.steps() == 1, "\"" + utterance + "\" planned " + plan.steps() + " steps, expected 1");
        require(ActionVocabulary.MINE.equals(plan.action()), "\"" + utterance + "\" planned action \""
                + plan.action() + "\", not mine");
        require("oak_log".equals(plan.target()), "\"" + utterance + "\" planned target \""
                + plan.target() + "\", not oak_log");
        require("DONE".equals(plan.stepStatus()), "\"" + utterance + "\" step is " + plan.stepStatus());
        BlockPos at = new BlockPos(plan.x(), plan.y(), plan.z());
        require(grove.contains(at), "\"" + utterance + "\" mined " + at + ", not a grove log in " + grove);
        require(!at.equals(grass), "\"" + utterance + "\" mined the grass coordinate " + grass);
    }

    private static void requireOneLine(List<String> heard, String utterance, boolean live) {
        if (heard.size() != 1) {
            throw new AssertionError("\"" + utterance + "\" produced " + heard.size()
                    + " chat line(s), expected 1: " + heard);
        }
        require(!heard.get(0).isBlank(), "\"" + utterance + "\" produced a blank line");
        if (!live) {
            require(heard.get(0).length() > 2, "\"" + utterance + "\" produced a stub line: " + heard);
        }
    }

    private static void requireNoRepairLine(List<String> heard, String utterance) {
        requireNotSaid(heard, "couldn't turn that into a step",
                "\"" + utterance + "\" was still rewritten as a failed order");
        requireNotSaid(heard, "different words",
                "\"" + utterance + "\" still told the owner to rephrase");
        requireNotSaid(heard, "i couldn't understand",
                "\"" + utterance + "\" still used the unresolved-order fallback");
        requireNotSaid(heard, "i couldn't manage",
                "\"" + utterance + "\" reported a failed job");
        requireNotSaid(heard, "not the oak log",
                "\"" + utterance + "\" reported the grass_block adoption failure");
    }

    private static void requireExact(List<String> heard, String expected, String utterance) {
        if (!heard.get(0).equals(expected)) {
            throw new AssertionError("\"" + utterance + "\" parsed the wrong line: heard "
                    + quoted(heard) + ", expected \"" + expected + "\"");
        }
    }

    private static String quoted(List<String> heard) {
        return heard.stream().map(line -> "\"" + line + "\"")
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private static int instructionCalls() {
        return ActionTiming.last().modelCalls();
    }

    private static long latestPlan(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).map(CobbieEntity::latestPlanId)
                .orElse(-1L));
    }

    private static void requirePlanNotBorn(TestServerContext server, long before, String utterance) {
        long after = latestPlan(server);
        int made = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().plansSince(before));
        if (after != before || made != 0) {
            throw new AssertionError("\"" + utterance + "\" was born as a plan: " + made + " plan(s), id "
                    + before + " -> " + after);
        }
    }

    private static int countLogs(TestServerContext server, List<BlockPos> grove) {
        return server.computeOnServer(s -> {
            int count = 0;
            for (BlockPos pos : grove) {
                if (s.overworld().getBlockState(pos).is(Blocks.OAK_LOG)) count++;
            }
            return count;
        });
    }

    private static BlockState blockAt(TestServerContext server, BlockPos pos) {
        return server.computeOnServer(s -> s.overworld().getBlockState(pos));
    }

    private static void requireSaid(List<String> heard, String fragment, String why) {
        if (heard.stream().noneMatch(line -> line.toLowerCase(Locale.ROOT)
                .contains(fragment.toLowerCase(Locale.ROOT)))) {
            throw new AssertionError(why + " — the owner heard " + heard);
        }
    }

    private static void requireNotSaid(List<String> heard, String fragment, String why) {
        if (heard.stream().anyMatch(line -> line.toLowerCase(Locale.ROOT)
                .contains(fragment.toLowerCase(Locale.ROOT)))) {
            throw new AssertionError(why + " — the owner heard " + heard);
        }
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }

    /** Send one line the way a player does, and return the chat lines he said in reply. */
    private static List<String> ask(TestServerContext server, ClientGameTestContext context, String words,
                                    boolean live) {
        CobbieTestSupport.elapsed(server, 40);
        synchronized (HEARD) {
            HEARD.clear();
        }
        context.runOnClient(mc -> mc.getConnection().sendChat(words));
        try {
            server.waitFor(s -> CobbieBrain.inFlightCount() == 0 && !lines().isEmpty(), live ? 2600 : 400);
        } catch (Throwable ignored) {
            // The assertion below reports what was actually heard.
        }
        // A closing line or a late follow-up can land a tick or two after the reply that started it.
        CobbieTestSupport.elapsed(server, 40);
        return lines();
    }

    private static List<String> lines() {
        synchronized (HEARD) {
            return HEARD.stream()
                    .filter(line -> line.contains("[Cobbie]"))
                    .map(line -> line.replaceAll("§.", "").replace("[Cobbie]", "").trim())
                    .filter(line -> !line.isEmpty())
                    .toList();
        }
    }

    // ------------------------------------------------------------------
    // A real HTTP brain on localhost, answering with the shipped wire format
    // ------------------------------------------------------------------

    private static void startBrain(TestServerContext server, int maxTokens) {
        try {
            brain = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            brain.createContext("/", CobbieFirstSessionTest::handle);
            brain.setExecutor(null);
            brain.start();
        } catch (IOException e) {
            throw new AssertionError("could not start the scripted brain on localhost", e);
        }
        final String base = "http://127.0.0.1:" + brain.getAddress().getPort();
        server.computeOnServer(s -> {
            CobbieBrain.configure(base, "scripted", "", "ollama", 0.4, maxTokens, 5, 120, 0);
            return null;
        });
    }

    private static void stopBrain() {
        if (brain != null) {
            brain.stop(0);
            brain = null;
        }
    }

    private static void script(String replyJson) {
        REPLIES.addLast(replyJson);
    }

    private static void handle(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        String reply = REPLIES.pollFirst();
        if (reply == null) reply = "{\"answer\":\"nothing else to do\",\"doing\":false,\"actions\":[]}";
        String response = "{\"message\":{\"content\":" + quote(reply) + "},\"done\":true}";
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String quote(String raw) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : raw.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
}
