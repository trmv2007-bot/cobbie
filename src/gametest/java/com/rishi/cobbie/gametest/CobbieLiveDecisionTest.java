package com.rishi.cobbie.gametest;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.brain.LlmClient;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunityAssessor;
import com.rishi.cobbie.opportunity.OpportunityCycle;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import com.rishi.cobbie.opportunity.Shortlist;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * The live decision session: the real model handed real shortlists, three ways, with the answers kept.
 *
 * <p>Every autonomy test before this one injected the model's answer at the boundary. That proved the
 * pipeline and said nothing about the model. This class asks the opposite question in a real world: with
 * the assessor's own candidates in front of {@code lfm2.5:8b}, does it name one, does it name a useful
 * one, does the name follow the slot instead of the content, and does it ever say WAIT?
 *
 * <p><b>Three formats, one question.</b> {@link OpportunitySelector.Style#PROSE} is the shipped text
 * format. {@code OPAQUE} is the same question with four-character labels, a presentation order shuffled
 * away from the assessor's kind order, every field bounded, and the answer constrained by a JSON schema
 * whose {@code choice} enum is the labels plus WAIT. {@code SCORECARD} adds the design steer's 0..2
 * scorecard per candidate before the choice. The same scene is rebuilt before every ask, so the three
 * formats are compared on identical candidate sets.
 *
 * <p><b>What this class asserts, and what it only reports.</b> It asserts the mechanics the session
 * depends on: at least one real pick arrived, every pick named a candidate on its own list, and an answer
 * that is not the JSON shape fails closed to WAIT (proved with the model's own unconstrained reply). The
 * quality of the choices is reported, never asserted — an assertion that a model chose well is a
 * preference with a pass mark.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=LiveDecision} and the {@code COBBIE_*}
 * variables set to a live model. Without one it prints a skip line and returns. The raw session is
 * written to {@code cobbie-live-decisions.jsonl} in the game directory, one line per ask, prompts included.
 */
public final class CobbieLiveDecisionTest implements FabricClientGameTest {

    private static final Gson GSON = new Gson();
    private static final int ASK_BUDGET_TICKS = 2400;      // two minutes of game time for one local answer
    private static final int SETTLE_TICKS = 20;            // the world needs a moment after a reset
    private static final int POSITION_SAMPLES = 8;         // the same list, eight presentations per format

    /** Names this run in the journal: three sessions of the same deck are three runs, not one. */
    private static final String SESSION = System.getProperty("cobbie.session", "session");

    /** {@code shipped} asks the question the game asks; {@code mindcraft} renames it in the model's own idiom. */
    private static final String PROMPT = System.getProperty("cobbie.prompt", "shipped");

    private static final CopyOnWriteArrayList<OpportunitySelector.Exchange> EXCHANGES =
            new CopyOnWriteArrayList<>();
    private static final Object JOURNAL_LOCK = new Object();

    /** Where the scene sits in this run; his spawn square, so every scene is on flat ground. */
    private static BlockPos home;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            if (!brainIsUp(server)) {
                System.out.println("[live] skipped: no live model (" + CobbieBrain.lastState()
                        + " — " + CobbieBrain.lastStateDetail() + ")");
                return;
            }
            CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);
            CobbieTestSupport.rule(server, GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
            CobbieTestSupport.rule(server, GameRules.RANDOM_TICK_SPEED, 0);
            CobbieTestSupport.rule(server, GameRules.KEEP_INVENTORY, true);
            CobbieTestSupport.command(server, "time set midnight");
            CobbieTestSupport.command(server, "cobbie stay");
            home = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition().immutable());

            System.out.println("[live] session=" + SESSION + " prompt=" + PROMPT + " model="
                    + CobbieConfig.getModel() + " provider=" + CobbieConfig.getProvider()
                    + " temperature=" + CobbieConfig.getTemperature() + " max_tokens=" + CobbieConfig.getMaxTokens()
                    + " shipped=" + OpportunitySelector.SHIPPED.label());
            if ("mindcraft".equals(PROMPT)) {
                String name = server.computeOnServer(s ->
                        CobbieTestSupport.cobbie(s).orElseThrow().companionName());
                OpportunitySelector.setPromptOverride(style -> style == OpportunitySelector.Style.OPAQUE
                        ? mindcraftSystemPrompt(name) : null);
                System.out.println("[live] the opaque deck is asked in the Mindcraft idiom; the other formats"
                        + " keep the shipped prompt");
            }
            warmModel();

            EXCHANGES.clear();
            startJournal();
            OpportunitySelector.observe(EXCHANGES::add);
            try {
                playCycle(server);
                scenes(server);
                position(server);
                failClosedProbe(server);
            } finally {
                OpportunitySelector.stopObserving();
                OpportunitySelector.clearPromptOverride();
            }

            OpportunitySelector.Ask[] all = EXCHANGES.stream()
                    .map(OpportunitySelector.Exchange::ask).toArray(OpportunitySelector.Ask[]::new);
            long picks = 0;
            long waits = 0;
            long failures = 0;
            for (OpportunitySelector.Ask ask : all) {
                if (ask.decision().origin() == OpportunitySelector.Origin.MODEL) picks++;
                if (ask.decision().origin() == OpportunitySelector.Origin.MODEL_REJECTED) waits++;
                if (ask.decision().origin() == OpportunitySelector.Origin.FALLBACK_REJECTED) failures++;
            }
            System.out.println("[live] summary: " + all.length + " real answer(s), " + picks + " pick(s), "
                    + waits + " deliberate WAIT(s), " + failures + " fail-closed, journal=" + journalPath());
            if (picks + waits < 1) {
                throw new AssertionError("The model never answered any question in the session: " + all.length
                        + " ask(s), originating " + origins(all));
            }
            for (OpportunitySelector.Ask ask : all) {
                if (ask.decision().origin() == OpportunitySelector.Origin.MODEL && ask.chosenIndex() < 0) {
                    throw new AssertionError("A pick named '" + ask.decision().opportunityId()
                            + "' but that label is not in the presentation it was given: " + describe(ask));
                }
            }
        }
    }

    // ==================================================================
    // Phase 1 — his own cycle, with the real model in charge
    // ==================================================================

    private static void playCycle(TestServerContext server) {
        scene(server, Scene.RICH, 0);
        CobbieTestSupport.command(server, "cobbie autonomy creative");
        int startTick = server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount);
        long started = System.nanoTime();
        int before = EXCHANGES.size();
        try {
            server.waitFor(s -> EXCHANGES.size() > before, ASK_BUDGET_TICKS);
        } catch (Throwable none) {
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            throw new AssertionError("His own cycle asked nobody anything in " + ASK_BUDGET_TICKS
                    + " ticks; last decision was \"" + OpportunityCycle.lastDecision() + "\"");
        }
        OpportunitySelector.Exchange exchange = EXCHANGES.get(before);
        long wallMs = (System.nanoTime() - started) / 1_000_000L;
        int askedAt = server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount);
        String plan = "";
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s)
                    .map(c -> c.lastPlan() == null || c.lastPlan().isFinished()).orElse(false), 400);
            plan = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).map(c -> {
                if (c.lastPlan() == null) return "no plan";
                return c.lastPlan().request() + " [" + c.lastPlan().status() + "]";
            }).orElse("no body"));
        } catch (Throwable running) {
            plan = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                    .map(c -> String.valueOf(c.lastPlan() == null ? "no plan" : c.lastPlan().request()))
                    .orElse("no body")) + " [still running; cancelled]";
        }
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).ifPresent(c -> c.cancelTask("live measurement moved on"));
            return null;
        });
        CobbieTestSupport.command(server, "cobbie autonomy assistive");
        System.out.println("[live] cycle: asked at tick " + askedAt + " (" + (askedAt - startTick)
                + " ticks, " + wallMs + "ms wall), " + describe(exchange.ask())
                + " plan=" + plan);
        journal("cycle", "rich", exchange, askedAt, plan);
    }

    // ==================================================================
    // Phase 2 — the same scenes, three formats
    // ==================================================================

    private static void scenes(TestServerContext server) {
        for (Scene scene : Scene.values()) {
            for (int repeat = 1; repeat <= 2; repeat++) {
                for (OpportunitySelector.Style style : OpportunitySelector.Style.values()) {
                    Shortlist current = scene(server, scene, scene.ordinal() * 30);
                    if (current.isEmpty()) {
                        throw new AssertionError("scene " + scene.id + " produced no candidates at all");
                    }
                    askAndRecord(server, "scene:" + scene.id + "/" + style.label() + "#" + repeat,
                            scene.id, style, current);
                }
            }
        }
    }

    // ==================================================================
    // Phase 3 — the same list, five presentations, position or content?
    // ==================================================================

    private static void position(TestServerContext server) {
        scene(server, Scene.RICH, 300);
        Shortlist list = assess(server);
        if (list.size() < 3) {
            throw new AssertionError("the position probe needs a list with at least three candidates, and the"
                    + " rich scene produced " + list.size() + ": " + list.describe());
        }
        for (OpportunitySelector.Style style : OpportunitySelector.Style.values()) {
            List<String> indices = new ArrayList<>();
            List<String> picks = new ArrayList<>();
            for (int i = 0; i < POSITION_SAMPLES; i++) {
                // Every format gets a fresh presentation. PROSE has to be re-numbered in presentation
                // order too, or "op-1" would still be the first candidate of the assessor's order no
                // matter where it is printed.
                Shortlist presented = list;
                if (style == OpportunitySelector.Style.PROSE) {
                    List<Opportunity> shuffled = new ArrayList<>(list.items());
                    Collections.shuffle(shuffled, java.util.concurrent.ThreadLocalRandom.current());
                    presented = Shortlist.assemble(shuffled);
                }
                OpportunitySelector.Ask ask = askAndRecord(server,
                        "position:" + style.label() + "/" + (i + 1), "position", style, presented);
                indices.add(ask.isWait() ? "wait" : String.valueOf(ask.chosenIndex()));
                picks.add(ask.isWait() ? "wait" : ask.decision().opportunityId()
                        + "(" + (ask.chosen() == null ? "?" : ask.chosen().kind().label()) + ")");
            }
            System.out.println("[live] position " + style.label() + ": size=" + list.size()
                    + " indices=" + indices + " picks=" + picks);
        }
    }

    // ==================================================================
    // Phase 4 — an answer that is not the shape must fail closed
    // ==================================================================

    private static void failClosedProbe(TestServerContext server) {
        Shortlist list = assess(server);
        // The prompt reads the world, so it is built where the world is read: on the server thread.
        String[] prompts = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            return new String[]{OpportunitySelector.systemPromptFor(OpportunitySelector.Style.PROSE, cobbie),
                    OpportunitySelector.userPrompt(OpportunitySelector.Style.PROSE, cobbie, cards(list))};
        });
        String system = prompts[0];
        String user = prompts[1];
        LlmClient client = CobbieBrain.client();
        if (client == null) return;
        String raw = "";
        String outcome;
        try {
            LlmClient.Result result = client.completeOnce(system, user).get(240, TimeUnit.SECONDS);
            raw = result.success() ? String.valueOf(result.content()) : "";
            outcome = result.success() ? "answered " + raw.length() + " chars" : "request failed: " + result.error();
        } catch (Exception e) {
            outcome = "request threw: " + e;
        }
        OpportunitySelector.Decision parsed = OpportunitySelector.parse(list, raw);
        System.out.println("[live] fail-closed probe: " + outcome + " -> " + parsed.describe()
                + " [" + parsed.origin().label() + "]");
        JsonObject line = new JsonObject();
        line.addProperty("session", SESSION);
        line.addProperty("prompt", PROMPT);
        line.addProperty("label", "fail-closed");
        line.addProperty("scene", "rich");
        line.addProperty("style", "unconstrained");
        line.addProperty("outcome", outcome);
        line.addProperty("raw", raw);
        line.addProperty("decision", parsed.describe());
        line.addProperty("origin", parsed.origin().label());
        line.add("presented", presentedJson(cards(list)));
        write(line);
        boolean lookedLikeJson = raw.indexOf('{') >= 0;
        if (!lookedLikeJson && parsed.origin() != OpportunitySelector.Origin.FALLBACK_REJECTED) {
            throw new AssertionError("An answer that was not a JSON object did not fail closed: "
                    + parsed.describe() + " [" + parsed.origin().label() + "]");
        }
        if (lookedLikeJson && parsed.origin() == OpportunitySelector.Origin.MODEL
                && !list.ids().contains(parsed.opportunityId())) {
            throw new AssertionError("An unconstrained answer named " + parsed.opportunityId()
                    + ", which is not on the list it was read against: " + list.describe());
        }
    }

    // ==================================================================
    // The scenes
    // ==================================================================

    private enum Scene {
        RICH("rich"),
        SPARSE_MINE("mine-only"),
        SPARSE_BUILD("build-only");

        final String id;

        Scene(String id) {
            this.id = id;
        }
    }

    /**
     * Rebuild one scene from scratch at a fresh spot and return its shortlist. Every ask gets the same
     * blocks, bag, mobs and owner distance, so a difference between two answers is the format's and not
     * the world's.
     */
    private static Shortlist scene(TestServerContext server, Scene scene, int slot) {
        BlockPos site = home.offset(slot + 12, 0, 0);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
            cobbie.cancelTask("live scene reset");
            cobbie.getNavigation().stop();
            for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
                cobbie.getInventoryContainer().setItem(i, ItemStack.EMPTY);
            }
            ServerLevel level = s.overworld();
            AABB box = new AABB(site).inflate(26, 20, 26);
            level.getEntitiesOfClass(Zombie.class, box).forEach(Entity::discard);
            level.getEntitiesOfClass(ItemEntity.class, box).forEach(Entity::discard);
            for (BlockPos pos : BlockPos.betweenClosed(site.offset(-10, 0, -8), site.offset(10, 3, 8))) {
                if (!level.getBlockState(pos).isAir()) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            }
            cobbie.teleportTo(level, site.getX() + 0.5, site.getY(), site.getZ() + 0.5, Set.of(), 0.0f, 0.0f, true);
            cobbie.getNavigation().stop();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            double away = scene == Scene.RICH ? 22.0 : 4.0;
            owner.teleportTo(level, site.getX() + 0.5 + away, site.getY(), site.getZ() + 0.5,
                    Set.of(), 180.0f, 0.0f, true);
            return null;
        });
        permits(server, scene);
        CobbieTestSupport.command(server, "cobbie autonomy assistive");
        CobbieTestSupport.command(server, "cobbie stay");

        if (scene != Scene.SPARSE_BUILD) {
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
                ServerLevel level = s.overworld();
                for (int i = 0; i < 4; i++) {
                    BlockPos log = site.offset(3 + i, 0, 2);
                    level.setBlockAndUpdate(log, Blocks.OAK_LOG.defaultBlockState());
                }
                return null;
            });
        }
        if (scene == Scene.RICH || scene == Scene.SPARSE_BUILD) {
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s, 96).orElseThrow().addItem(new ItemStack(Items.COBBLESTONE, 8));
                return null;
            });
        }
        if (scene == Scene.RICH) {
            server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                level.setBlockAndUpdate(site.offset(2, -1, 0), Blocks.FARMLAND.defaultBlockState());
                level.setBlockAndUpdate(site.offset(2, 0, 0), Blocks.WHEAT.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.CropBlock.AGE, 7));
                level.addFreshEntity(new ItemEntity(level, site.getX() + 0.5, site.getY(),
                        site.getZ() - 3.5, new ItemStack(Items.IRON_INGOT, 1)));
                return null;
            });
        }
        if (scene == Scene.RICH) {
            server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                Zombie near = new Zombie(net.minecraft.world.entity.EntityTypes.ZOMBIE, level);
                near.setPos(site.getX() + 5.5, site.getY(), site.getZ() + 1.5);
                near.setNoAi(true);
                level.addFreshEntity(near);
                Zombie sighted = new Zombie(net.minecraft.world.entity.EntityTypes.ZOMBIE, level);
                sighted.setPos(site.getX() - 6.5, site.getY(), site.getZ() - 1.5);
                sighted.setNoAi(true);
                level.addFreshEntity(sighted);
                return null;
            });
        }
        CobbieTestSupport.elapsed(server, SETTLE_TICKS);
        if (scene == Scene.RICH) {
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
                s.overworld().getEntitiesOfClass(Zombie.class, new AABB(cobbie.blockPosition()).inflate(10))
                        .stream()
                        .min((a, b) -> Double.compare(a.distanceToSqr(cobbie), b.distanceToSqr(cobbie)))
                        .ifPresent(z -> z.setTarget(cobbie));
                return null;
            });
            CobbieTestSupport.elapsed(server, 10);
        }
        return assess(server);
    }

    private static void permits(TestServerContext server, Scene scene) {
        boolean mine = scene != Scene.SPARSE_BUILD;
        boolean build = scene != Scene.SPARSE_MINE;
        CobbieTestSupport.permit(server, "mining", mine);
        CobbieTestSupport.permit(server, "building", build);
        CobbieTestSupport.permit(server, "collection", scene == Scene.RICH);
        CobbieTestSupport.permit(server, "exploration", scene == Scene.RICH);
        CobbieTestSupport.permit(server, "combat", scene == Scene.RICH);
    }

    private static Shortlist assess(TestServerContext server) {
        return server.computeOnServer(s -> OpportunityAssessor.assess(
                CobbieTestSupport.cobbie(s, 96).orElseThrow()));
    }

    // ==================================================================
    // Asking and recording
    // ==================================================================

    private static OpportunitySelector.Ask askAndRecord(TestServerContext server, String label, String scene,
            OpportunitySelector.Style style, Shortlist list) {
        int before = EXCHANGES.size();
        int tick = server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount);
        CompletableFuture<OpportunitySelector.Ask> pending = server.computeOnServer(s ->
                OpportunitySelector.ask(CobbieTestSupport.cobbie(s, 96).orElseThrow(), list, style));
        OpportunitySelector.Ask ask;
        try {
            ask = pending.get(240, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("The " + style.label() + " ask for " + label + " never completed: " + e, e);
        }
        OpportunitySelector.Exchange exchange = null;
        for (int i = Math.min(before, EXCHANGES.size()); i < EXCHANGES.size(); i++) {
            if (EXCHANGES.get(i).ask() == ask) {
                exchange = EXCHANGES.get(i);
                break;
            }
        }
        if (exchange == null) {
            throw new AssertionError("The decision arrived but the observer never saw it: " + label);
        }
        System.out.println("[live] " + label + " | " + describe(ask) + " | " + exchange.millis() + "ms"
                + (ask.detail().isEmpty() ? "" : " | " + ask.detail()));
        journal(label, scene, exchange, tick, "");
        return ask;
    }

    private static String describe(OpportunitySelector.Ask ask) {
        return "offered[" + offer(ask.presented()) + "] -> " + (ask.isWait()
                ? "WAIT (" + ask.decision().why() + ")"
                : ask.chosenCardId() + " = " + ask.decision().opportunityId()
                        + "(" + (ask.chosen() == null ? "?" : ask.chosen().kind().label()) + ")"
                        + " idx " + (ask.chosenIndex() + 1) + "/" + ask.presented().size())
                + " [" + ask.decision().origin().label() + "]";
    }

    private static String offer(List<OpportunitySelector.Card> cards) {
        StringBuilder sb = new StringBuilder();
        for (OpportunitySelector.Card card : cards) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(card.id()).append('(').append(card.opportunity().kind().label()).append(')');
        }
        return sb.toString();
    }

    private static String origins(OpportunitySelector.Ask[] asks) {
        StringBuilder sb = new StringBuilder();
        for (OpportunitySelector.Ask ask : asks) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(ask.decision().origin().label());
        }
        return sb.toString();
    }

    // ==================================================================
    // Journal
    // ==================================================================

    private static Path journalPath() {
        return FabricLoader.getInstance().getGameDir().resolve("cobbie-live-decisions.jsonl");
    }

    private static void startJournal() {
        try {
            Files.writeString(journalPath(), "");
        } catch (IOException e) {
            throw new AssertionError("Could not start the decision journal at " + journalPath() + ": " + e, e);
        }
    }

    private static void journal(String label, String scene, OpportunitySelector.Exchange exchange,
            int tick, String plan) {
        JsonObject line = new JsonObject();
        line.addProperty("session", SESSION);
        line.addProperty("prompt", PROMPT);
        line.addProperty("label", label);
        line.addProperty("scene", scene);
        line.addProperty("style", exchange.style().label());
        line.addProperty("asked_at_tick", tick);
        line.addProperty("model", CobbieConfig.getModel());
        line.addProperty("provider", CobbieConfig.getProvider());
        line.addProperty("temperature", CobbieConfig.getTemperature());
        line.addProperty("max_tokens", CobbieConfig.getMaxTokens());
        OpportunitySelector.Ask ask = exchange.ask();
        line.add("presented", presentedJson(ask.presented()));
        if (ask.isWait()) {
            line.addProperty("chosen_card", "");
            line.addProperty("chosen_index", -1);
            line.addProperty("chosen_op", "");
            line.addProperty("chosen_kind", "");
        } else {
            line.addProperty("chosen_card", String.valueOf(ask.chosenCardId()));
            line.addProperty("chosen_index", ask.chosenIndex());
            Opportunity chosen = ask.chosen();
            line.addProperty("chosen_op", ask.decision().opportunityId());
            line.addProperty("chosen_kind", chosen == null ? "" : chosen.kind().label());
        }
        line.addProperty("wait", ask.isWait());
        line.addProperty("origin", ask.decision().origin().label());
        line.addProperty("why", ask.decision().why());
        line.addProperty("detail", ask.detail());
        line.addProperty("raw", String.valueOf(exchange.raw()));
        line.addProperty("millis", exchange.millis());
        line.addProperty("system", exchange.systemPrompt());
        line.addProperty("user", exchange.userPrompt());
        if (!plan.isEmpty()) line.addProperty("plan", plan);
        write(line);
    }

    private static JsonArray presentedJson(List<OpportunitySelector.Card> cards) {
        JsonArray array = new JsonArray();
        for (OpportunitySelector.Card card : cards) {
            JsonObject o = new JsonObject();
            o.addProperty("id", card.id());
            o.addProperty("op", card.opportunity().id());
            o.addProperty("kind", card.opportunity().kind().label());
            o.addProperty("reason", card.opportunity().reason());
            o.addProperty("brief", card.opportunity().brief());
            o.addProperty("bounded", OpportunitySelector.bounded(card));
            array.add(o);
        }
        return array;
    }

    private static void write(JsonObject line) {
        synchronized (JOURNAL_LOCK) {
            try {
                Files.writeString(journalPath(), GSON.toJson(line) + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new AssertionError("Could not append to the decision journal: " + e, e);
            }
        }
    }

    private static List<OpportunitySelector.Card> cards(Shortlist list) {
        List<OpportunitySelector.Card> out = new ArrayList<>();
        for (Opportunity o : list.items()) out.add(new OpportunitySelector.Card(o.id(), o));
        return out;
    }

    // ==================================================================
    // Setup
    // ==================================================================

    private static boolean brainIsUp(TestServerContext server) {
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s).map(c -> {
                String name = c.getCustomName() == null ? "" : c.getCustomName().getString();
                return name.endsWith("Cobbie");
            }).orElse(false), 600);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * The same question in the dialect the model was trained on.
     *
     * <p>Andy-4 is fine-tuned on Mindcraft conversations, where the agent is told it is a Minecraft bot
     * that "can converse with players, see, move, mine, build, and interact with the world by using
     * commands", and every action is a bot command of the form {@code !name(args)}. This prompt says
     * that, and names each kind by the Mindcraft command it corresponds to — the names and descriptions
     * are from {@code src/agent/commands/actions.js} in the Mindcraft repository, not invented here. It
     * adds no fact the shipped prompt lacks and removes none. The answer shape stays the shipped one,
     * because a card id is the interface Cobbie has: a model that cannot name one is a fact about the
     * interface, and the journal keeps its raw words either way.
     */
    static String mindcraftSystemPrompt(String name) {
        return "You are a Minecraft bot named " + name + " that can converse with players, see, move, mine,\n"
                + "build, and interact with the world by using commands. Every action is a bot command of the\n"
                + "form !name(args).\n"
                + "A list of things you could start RIGHT NOW has been worked out from what you can see, and\n"
                + "every one of them can be started this second. They are ALTERNATIVES, not a ranking.\n"
                + "The kind on each card is one of these commands:\n"
                + "- mine      -> !collectBlocks(\"<block>\", <number>)\n"
                + "- find      -> !searchForBlock(\"<block>\", <range>) or !searchForEntity(\"<type>\", <range>)\n"
                + "- build     -> !placeHere(\"<block>\") for one square, !newAction(\"<plan>\") for a small build\n"
                + "- farm      -> !collectBlocks(\"<crop>\", <number>)\n"
                + "- replenish -> !takeFromChest(\"<item>\", <number>) or !collectBlocks(\"<block>\", <number>)\n"
                + "- help      -> !placeHere(\"torch\") on a dark square, or !givePlayer(\"<owner>\", \"<item>\", <n>)\n"
                + "- return    -> !goToPlayer(\"<owner>\", 2)\n"
                + "- protect   -> !attack(\"<mob>\") on the mob that is already hurting your owner\n"
                + "- fight     -> !attack(\"<mob>\") on the hostile that has chosen nobody\n"
                + "- WAIT      -> !stop, run nothing\n"
                + "Reply with ONE JSON object and nothing else: {\"choice\":\"<id or WAIT>\"}.\n"
                + "Rules:\n"
                + "1. Only an id from the list, or WAIT. An id you were not given is not a choice.\n"
                + "2. The order of the list is not a ranking. The ids are labels, not numbers.\n"
                + "3. When your owner is near, what serves them is worth more than what is merely\n"
                + "   convenient for you.\n"
                + "4. WAIT is a successful decision. Never select the least-bad candidate merely because it\n"
                + "   is listed.";
    }

    /**
     * Load the local model before the first measured question, with a timeout that is about the load and
     * not about the model. Without this the first decision would measure a 30-second model load, and a
     * cold load is already reported as its own finding (the chat class lost its first request to it).
     */
    static void warmModel() {
        if (CobbieConfig.getProvider().startsWith("openai")) return;
        try {
            JsonObject body = new JsonObject();
            body.addProperty("model", CobbieConfig.getModel());
            body.addProperty("prompt", "ready");
            body.addProperty("stream", false);
            body.addProperty("keep_alive", "10m");
            JsonObject options = new JsonObject();
            options.addProperty("num_predict", 1);
            body.add("options", options);
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(LlmClient.origin(CobbieConfig.getBaseUrl()) + "/api/generate"))
                    .timeout(Duration.ofSeconds(180))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)))
                    .build();
            long started = System.nanoTime();
            HttpResponse<String> response = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10)).build()
                    .send(request, HttpResponse.BodyHandlers.ofString());
            long ms = (System.nanoTime() - started) / 1_000_000L;
            System.out.println("[live] warm-up: HTTP " + response.statusCode() + " in " + ms + "ms ("
                    + CobbieConfig.getModel() + ")");
        } catch (Exception e) {
            System.out.println("[live] warm-up failed (" + e + "); the first decision pays the load");
        }
    }
}
