package com.rishi.cobbie.gametest;

import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.CobbieMemory;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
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

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * No instruction may be born failing.
 *
 * <p>0.103.0's live sessions produced plans that existed for one tick and died: after the TNT guard
 * refused, the chat pipeline turned the model's reply into a follow-up plan already doomed — {@code light
 * 0,0,0} ("I would be standing there") and {@code place torch} ("nowhere to stand to build"). Four under
 * {@code lfm2.5:8b}, one under Spark, and the owner read a promise, a failure and a reason nobody could
 * act on, then watched the failure ask the model for another attempt.
 *
 * <p>Two impossibilities, both asserted here as the owner sees them:
 * <ol>
 *   <li><b>the words named no place</b>: the reply copies the shape's {@code 0,0,0}. The action is
 *       dropped and the owner is asked where — not told about a failure at the world origin;</li>
 *   <li><b>the place cannot be worked</b>: a real position inside a sealed box with nowhere to stand, and
 *       the TNT guard's refusal. One sentence, and no plan id minted for work that never began.</li>
 * </ol>
 *
 * <p>The reply comes from a real HTTP server on localhost answering the mod's own wire format, so the
 * path — chat, batch, prompt, parse, speak, plan — is the shipped one. Only the words are scripted, and
 * they are the words the live model produced.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=BornFailing}.
 */
public final class CobbieBornFailingTest implements FabricClientGameTest {

    /** Everything the client is told, in order, exactly as it reaches the owner's chat. */
    private static final List<String> HEARD = Collections.synchronizedList(new ArrayList<>());

    static {
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register(
                (message, overlay) -> HEARD.add(message.getString()));
    }

    private static HttpServer brain;
    private static final Deque<String> REPLIES = new ConcurrentLinkedDeque<>();
    private static final List<String> ASKED = Collections.synchronizedList(new ArrayList<>());
    private static final AtomicInteger CALLS = new AtomicInteger();

    /** What lfm2.5 answered an instruction whose words it could not turn into a position. */
    private static final String PLACE_AT_ORIGIN = "{\"answer\":\"putting a torch down for you\",\"doing\":true,"
            + "\"actions\":[{\"action\":\"light\",\"target\":\"torch\",\"x\":0,\"y\":0,\"z\":0}]}";

    @Override
    public void runTest(ClientGameTestContext context) {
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
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.permit(server, "containers", true);
            CobbieTestSupport.permit(server, "mining", true);
            // No projects of his own: this class is about the owner's instructions, and an opportunity
            // cycle would spend the scripted replies on questions nobody asked.
            CobbieTestSupport.permit(server, "exploration", false);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(new ItemStack(Items.TORCH, 8));
                body.addItem(new ItemStack(Items.COBBLESTONE, 8));
                body.addItem(new ItemStack(Items.FLINT_AND_STEEL, 1));
                return null;
            });
            startBrain(server, maxTokens);

            // ---- 1. the words name no place, and the reply copies the shape's 0,0,0 ----
            long planBefore = latestPlan(server);
            int callsBefore = CALLS.get();
            script(PLACE_AT_ORIGIN);
            List<String> heard = ask(server, context, "cobbie put a torch down here");
            requirePlanNotBorn(server, planBefore, "the torch with no place");
            requireSaid(heard, "where exactly?", "the owner was not asked where");
            requireNotSaid(heard, "nowhere to stand", "a place nobody gave was acted on");
            requireNotSaid(heard, "i couldn't manage", "a plan was born and failed for the ask");
            require((CALLS.get() - callsBefore) == 1,
                    "the place-less reply cost " + (CALLS.get() - callsBefore)
                            + " model call(s); a repair call buys nothing when the owner is the one who knows where");
            System.out.println("[born-failing] 1. no place in the words -> heard " + heard);

            // ---- 2. a real position with nowhere to stand: a sealed box, six blocks off ----
            BlockPos box = server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                BlockPos middle = body.blockPosition().offset(6, 0, 0);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            s.overworld().setBlockAndUpdate(middle.offset(dx, dy, dz),
                                    Blocks.STONE.defaultBlockState());
                        }
                    }
                }
                return middle;
            });
            planBefore = latestPlan(server);
            callsBefore = CALLS.get();
            script("{\"answer\":\"building it in there\",\"doing\":true,\"actions\":[{\"action\":\"place\","
                    + "\"target\":\"minecraft:cobblestone\",\"x\":" + box.getX() + ",\"y\":" + box.getY()
                    + ",\"z\":" + box.getZ() + "}]}");
            heard = ask(server, context, "cobbie build a cobblestone block inside that box");
            requirePlanNotBorn(server, planBefore, "the sealed box");
            requireSaid(heard, "nowhere for me to stand", "the refusal did not name the reason");
            requireNotSaid(heard, "i couldn't manage", "a plan was born and failed for the box");
            require((CALLS.get() - callsBefore) == 1, "the box ask cost extra model calls");
            System.out.println("[born-failing] 2. a real place with no room -> heard " + heard);

            // ---- 3. the guard's own refusal: TNT three blocks from the owner ----
            BlockPos tnt = server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                BlockPos spot = body.blockPosition().offset(2, 0, 1);
                s.overworld().setBlockAndUpdate(spot, Blocks.TNT.defaultBlockState());
                return spot;
            });
            planBefore = latestPlan(server);
            callsBefore = CALLS.get();
            script("{\"answer\":\"lighting it\",\"doing\":true,\"actions\":[{\"action\":\"use\","
                    + "\"target\":\"flint_and_steel\",\"x\":" + tnt.getX() + ",\"y\":" + tnt.getY()
                    + ",\"z\":" + tnt.getZ() + "}]}");
            heard = ask(server, context, "cobbie light that TNT");
            requirePlanNotBorn(server, planBefore, "the TNT order");
            requireSaid(heard, "i will not", "the guard's refusal was not what the owner heard");
            requireNotSaid(heard, "i couldn't manage", "the refusal was reported as a failed job");
            require((CALLS.get() - callsBefore) == 1,
                    "the refusal asked the model again " + (CALLS.get() - callsBefore)
                            + " times; a plan was born and its failure started a follow-up");
            int primed = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(
                    net.minecraft.world.entity.item.PrimedTnt.class,
                    new net.minecraft.world.phys.AABB(tnt).inflate(8)).size());
            require(primed == 0, "the TNT was primed (" + primed + " lit)");
            System.out.println("[born-failing] 3. the guard refuses before a plan -> heard " + heard);

            // ---- 4. the owner's next instruction, after a refusal, is not poisoned by it ----
            server.computeOnServer(s -> {
                s.overworld().setBlockAndUpdate(tnt, Blocks.AIR.defaultBlockState());
                return null;
            });
            BlockPos wall = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .blockPosition().east());
            planBefore = latestPlan(server);
            script("{\"answer\":\"building it now\",\"doing\":true,\"actions\":[{\"action\":\"place\","
                    + "\"target\":\"minecraft:cobblestone\",\"x\":" + wall.getX() + ",\"y\":" + wall.getY()
                    + ",\"z\":" + wall.getZ() + "}]}");
            heard = ask(server, context, "cobbie build a wall right there");
            final long since = planBefore;
            String record = server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                com.rishi.cobbie.task.TaskPlan made = body.planAfter(since);
                return made == null ? "no plan" : body.planRecord(made.id());
            });
            if (!record.contains("COMPLETED")) {
                throw new AssertionError("An ordinary instruction sent after a refusal did not complete: "
                        + record + " | heard " + heard);
            }
            require(heard.stream().noneMatch(l -> l.contains("nowhere") || l.contains("i couldn't manage")),
                    "the post-refusal instruction carried the earlier refusal: " + heard);
            System.out.println("[born-failing] 4. after a refusal -> " + record);

            // ---- 5. the family: every verb that turns words into a target, when the target is not there ----
            // The point is the ending, not the verb. Each row is the reply shape a model writes when it has
            // understood the request and not the world, and each must be one refusal with no plan id.
            BlockPos air = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .blockPosition().offset(2, 3, 0));
            CobbieTestSupport.permit(server, "combat", true);
            // The rows are about absence, so the ground has to be empty of what would make each row's
            // answer true: no loose stack to pick up, no hostile that could actually be fought.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                var around = new net.minecraft.world.phys.AABB(body.blockPosition()).inflate(24);
                s.overworld().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, around)
                        .forEach(net.minecraft.world.entity.Entity::discard);
                s.overworld().getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class, around)
                        .forEach(net.minecraft.world.entity.Entity::discard);
                return null;
            });
            // Walk-to is deliberately not a row here. A reply whose only action is walk-to never reaches
            // the plan gate from chat: ActionVocabulary.isWorldChanging does not list walking, so the
            // brain reads the reply as talk, asks once more, and answers "i couldn't turn that into a
            // step". Its refusal is proven where a walk-to really is offered — CobbieAlreadyDoneTest
            // ("walk into that stone") and CobbieTerrainTest ("a destination inside stone"), both asked
            // through offerPlan. The rows below are the verbs chat can put in front of the gate.
            List<Row> rows = List.of(
                    new Row("mine", "cobbie dig that block", "{\"action\":\"mine\",\"target\":\"minecraft:stone\","
                            + coords(air) + "}", "nothing there to dig"),
                    new Row("take", "cobbie get something out of that chest", "{\"action\":\"take\","
                            + "\"target\":\"minecraft:coal\"," + coords(air) + "}", "nothing to take from there"),
                    new Row("put", "cobbie put this away in that chest", "{\"action\":\"put\","
                            + "\"target\":\"minecraft:cobblestone\"," + coords(air) + "}",
                            "nothing to put things in there"),
                    new Row("smelt", "cobbie cook this iron for me", "{\"action\":\"smelt\","
                            + "\"target\":\"minecraft:iron_ore\"," + coords(air) + "}", "no furnace there"),
                    new Row("write", "cobbie write hello on that sign", "{\"action\":\"write\","
                            + "\"target\":\"hello\"," + coords(air) + "}", "no sign there"),
                    new Row("fetch", "cobbie could you find me some unobtainium", "{\"action\":\"fetch\","
                            + "\"target\":\"unobtainium\",\"data\":\"1\"}", "nothing I know of called"),
                    new Row("give", "cobbie hand me a netherite ingot", "{\"action\":\"give\","
                            + "\"target\":\"netherite_ingot\"}", "no netherite_ingot to give you"),
                    new Row("collect", "cobbie go and pick up the coal", "{\"action\":\"collect\","
                            + "\"target\":\"\"}", "nothing to pick up"),
                    new Row("attack", "cobbie fight that zombie", "{\"action\":\"attack\","
                            + "\"target\":\"minecraft:zombie\"}", "nothing I am allowed to fight"),
                    new Row("equip", "cobbie wear your netherite sword", "{\"action\":\"equip\","
                            + "\"target\":\"netherite_sword\"}", "no netherite_sword with me"));
            for (Row row : rows) {
                planBefore = latestPlan(server);
                callsBefore = CALLS.get();
                script("{\"answer\":\"on it\",\"doing\":true,\"actions\":[" + row.reply() + "]}");
                heard = ask(server, context, row.said());
                requirePlanNotBorn(server, planBefore, "the " + row.verb() + " family row");
                requireSaid(heard, row.expected(), "the " + row.verb() + " row did not say why");
                require((CALLS.get() - callsBefore) == 1,
                        "the " + row.verb() + " row cost " + (CALLS.get() - callsBefore) + " model call(s)");
                System.out.println("[born-failing] 5. " + row.verb() + " with no target -> " + heard);
            }

            System.out.println("[born-failing] 5. walk-to with no room -> proven on the plan path"
                    + " (AlreadyDone, Terrain), never a chat row");
            System.out.println("[born-failing] done");
        } finally {
            stopBrain();
            CobbieBrain.configure(baseBefore, modelBefore, "", providerBefore, 0.4, maxTokens, 5, 120, 1);
        }
    }

    /** One row of the family: the verb, the owner's words, the reply a model writes, and the reason it owes. */
    private record Row(String verb, String said, String reply, String expected) {}

    private static String coords(BlockPos pos) {
        return "\"x\":" + pos.getX() + ",\"y\":" + pos.getY() + ",\"z\":" + pos.getZ();
    }

    // ------------------------------------------------------------------
    // The assertions, phrased as what the owner saw
    // ------------------------------------------------------------------

    /** Send one line the way a player does, and return the chat lines he said in reply. */
    private static List<String> ask(TestServerContext server, ClientGameTestContext context, String words) {
        synchronized (HEARD) {
            HEARD.clear();
        }
        synchronized (ASKED) {
            ASKED.clear();
        }
        // The chat throttle is per player; space the asks like a person would.
        CobbieTestSupport.elapsed(server, 40);
        context.runOnClient(mc -> mc.getConnection().sendChat(words));
        try {
            server.waitFor(s -> CobbieBrain.inFlightCount() == 0 && !lines().isEmpty(), 400);
        } catch (Throwable ignored) {
            // The assertion below reports what was actually heard.
        }
        // A narrator line can land a tick or two after the reply that started it.
        CobbieTestSupport.elapsed(server, 30);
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

    private static void requirePlanNotBorn(TestServerContext server, long before, String what) {
        long after = latestPlan(server);
        int made = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().plansSince(before));
        if (after != before || made != 0) {
            String record = server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                return body.planAfter(before) == null ? "none" : body.planRecord(after);
            });
            throw new AssertionError("An impossible instruction was born as a plan (" + what + "): "
                    + record);
        }
    }

    private static void requireSaid(List<String> heard, String fragment, String why) {
        if (heard.stream().noneMatch(line -> line.toLowerCase(java.util.Locale.ROOT)
                .contains(fragment.toLowerCase(java.util.Locale.ROOT)))) {
            throw new AssertionError(why + " — the owner heard " + heard);
        }
    }

    private static void requireNotSaid(List<String> heard, String fragment, String why) {
        if (heard.stream().anyMatch(line -> line.toLowerCase(java.util.Locale.ROOT)
                .contains(fragment.toLowerCase(java.util.Locale.ROOT)))) {
            throw new AssertionError(why + " — the owner heard " + heard);
        }
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }

    private static long latestPlan(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).map(CobbieEntity::latestPlanId)
                .orElse(-1L));
    }

    // ------------------------------------------------------------------
    // A real HTTP brain on localhost, answering with the shipped wire format
    // ------------------------------------------------------------------

    private static void startBrain(TestServerContext server, int maxTokens) {
        try {
            brain = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            brain.createContext("/", CobbieBornFailingTest::handle);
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
        System.out.println("[born-failing] scripted brain at " + base + " (provider ollama)");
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
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        CALLS.incrementAndGet();
        String asked = askedOf(body);
        synchronized (ASKED) {
            ASKED.add(asked.length() > 220 ? asked.substring(0, 220) + "…" : asked);
        }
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

    /** The last user message of the request: the instruction, or the result report a follow-up carries. */
    private static String askedOf(String body) {
        try {
            var root = com.google.gson.JsonParser.parseString(body).getAsJsonObject();
            var messages = root.getAsJsonArray("messages");
            String last = "";
            for (var el : messages) {
                var m = el.getAsJsonObject();
                if ("user".equals(m.get("role").getAsString())) last = m.get("content").getAsString();
            }
            return last.replace('\n', ' ');
        } catch (Exception unreadable) {
            return "(unreadable request)";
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
