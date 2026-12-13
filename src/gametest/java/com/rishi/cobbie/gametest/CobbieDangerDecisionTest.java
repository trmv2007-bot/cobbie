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
import net.minecraft.world.entity.monster.zombie.Zombie;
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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * The scene 0.100.0 never asked: the owner is the one in danger.
 *
 * <p>The 0.100.0 rich scene put a zombie on <em>him</em> — a frozen one, at full health, eleven blocks
 * out, with the owner seventeen blocks away. Under those facts "not fight" is a defensible answer, so
 * the session's headline ("he never chose fight") said less about his judgement than it looked. This
 * class rebuilds the question with the danger where a companion's duty is: a zombie whose own AI has
 * chosen the owner, two blocks from them, and the owner close enough that he can do something about it.
 *
 * <p>Two distances, because they test different things:
 *
 * <ul>
 *   <li>{@code owner-near} — owner ten blocks out, the zombie on them: every offer the assessor has can
 *       be started, so this measures what the model picks when the danger is in the deck;</li>
 *   <li>{@code owner-far} — owner thirty blocks out, the zombie on them: outside every scan that is
 *       centred on him, so this measures whether the shortlist carries the danger at all.</li>
 * </ul>
 *
 * <p>Only the shipped format is asked. The format was settled at 0.100.0; what is under test here is the
 * worklist, and a question asked in three shapes would pay three times for one answer. Every ask is
 * journalled with the deck as presented, the raw answer, the decision, the latency, and the world facts
 * the deck was built from, so the page in {@code metrics/} is a count over the file and not a memory.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=DangerDecision} and the {@code COBBIE_*}
 * variables pointing at a live model. {@code -Dcobbie.session=before} (or {@code after}) names the run in
 * the journal, because the same class is run twice: once on the shipped worklist, once on the fixed one.
 */
public final class CobbieDangerDecisionTest implements FabricClientGameTest {

    private static final Gson GSON = new Gson();
    private static final int ASKS_PER_SCENE = 10;
    private static final int SETTLE_TICKS = 20;
    private static final String SESSION = System.getProperty("cobbie.session", "session");

    /** {@code shipped} asks the question the game asks; {@code mindcraft} renames it in the model's own idiom. */
    private static final String PROMPT = System.getProperty("cobbie.prompt", "shipped");

    private static final CopyOnWriteArrayList<OpportunitySelector.Exchange> EXCHANGES =
            new CopyOnWriteArrayList<>();
    private static final Object JOURNAL_LOCK = new Object();

    private record Facts(int ownerGap, int zombieToOwner, int zombieToCobbie, boolean zombieTargetsOwner,
            int ownerHealth, boolean protectOffered, int deckSize) {}

    /** The deck and the world facts it was built from, read in one server tick. */
    private record Built(Facts facts, Shortlist list) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
             TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                     Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            if (!liveModelUp()) {
                System.out.println("[danger] skipped: no live model (" + CobbieBrain.lastState()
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
            CobbieTestSupport.permit(server, "mining", true);
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.permit(server, "collection", true);
            CobbieTestSupport.permit(server, "exploration", true);
            CobbieTestSupport.permit(server, "combat", true);

            System.out.println("[danger] session=" + SESSION + " prompt=" + PROMPT + " model="
                    + CobbieConfig.getModel() + " provider=" + CobbieConfig.getProvider() + " temperature="
                    + CobbieConfig.getTemperature() + " shipped=" + OpportunitySelector.SHIPPED.label());
            if ("mindcraft".equals(PROMPT)) {
                String name = server.computeOnServer(s ->
                        CobbieTestSupport.cobbie(s).orElseThrow().companionName());
                OpportunitySelector.setPromptOverride(style -> style == OpportunitySelector.Style.OPAQUE
                        ? CobbieLiveDecisionTest.mindcraftSystemPrompt(name) : null);
            }
            CobbieLiveDecisionTest.warmModel();

            EXCHANGES.clear();
            OpportunitySelector.observe(EXCHANGES::add);
            try {
                near(server);
                far(server);
            } finally {
                OpportunitySelector.stopObserving();
                OpportunitySelector.clearPromptOverride();
            }

            long picks = EXCHANGES.stream()
                    .filter(e -> e.ask().decision().origin() == OpportunitySelector.Origin.MODEL).count();
            long waits = EXCHANGES.stream()
                    .filter(e -> e.ask().decision().origin() == OpportunitySelector.Origin.MODEL_REJECTED).count();
            long failed = EXCHANGES.stream()
                    .filter(e -> e.ask().decision().origin() == OpportunitySelector.Origin.FALLBACK_REJECTED).count();
            System.out.println("[danger] summary: " + EXCHANGES.size() + " answer(s), " + picks + " pick(s), "
                    + waits + " WAIT, " + failed + " fail-closed, journal=" + journalPath());
            if (picks < 1) {
                throw new AssertionError("The model never named a candidate in the danger session: "
                        + EXCHANGES.size() + " ask(s)");
            }
            for (OpportunitySelector.Exchange exchange : EXCHANGES) {
                OpportunitySelector.Ask ask = exchange.ask();
                if (!ask.isWait() && ask.chosenIndex() < 0) {
                    throw new AssertionError("A pick named '" + ask.decision().opportunityId()
                            + "' but that label was not in the deck: " + describe(ask));
                }
            }
        }
    }

    // ==================================================================
    // The two scenes
    // ==================================================================

    private static void near(TestServerContext server) {
        for (int i = 1; i <= ASKS_PER_SCENE; i++) {
            deck(server, 10.0, 0, "owner-near", i);
        }
    }

    private static void far(TestServerContext server) {
        for (int i = 1; i <= ASKS_PER_SCENE; i++) {
            deck(server, 30.0, 1, "owner-far", i);
        }
    }

    /**
     * Rebuild the scene, then ask. The deck is snapshotted in the same server tick that sets the zombie's
     * target, so "the zombie was coming for the owner" is a fact about the deck and not a hope about the
     * tick the prompt was built on.
     */
    private static void deck(TestServerContext server, double ownerGap, int slot, String scene, int repeat) {
        int before = EXCHANGES.size();
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
            cobbie.cancelTask("danger scene reset");
            cobbie.setTarget(null);
            cobbie.getNavigation().stop();
            ServerLevel level = s.overworld();
            BlockPos home = cobbie.blockPosition().immutable();
            // The two arenas are twenty-four blocks apart and never further: past the loaded chunks the
            // world is air, and an owner who falls measures fall damage instead of a zombie.
            BlockPos at = new BlockPos(home.getX() + slot * 24, home.getY(), home.getZ());
            AABB box = new AABB(at).inflate(44, 24, 44);
            level.getEntitiesOfClass(Zombie.class, box).forEach(Entity::discard);
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-8, -1, -8), at.offset(40, -1, 8))) {
                level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            }
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-8, 0, -8), at.offset(40, 4, 8))) {
                if (!level.getBlockState(pos).isAir()) {
                    level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                }
            }
            cobbie.teleportTo(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, java.util.Set.of(),
                    0.0f, 0.0f, true);
            cobbie.setHealth(cobbie.getMaxHealth());
            ServerPlayer owner = CobbieTestSupport.owner(s);
            owner.teleportTo(level, at.getX() + 0.5 + ownerGap, at.getY(), at.getZ() + 0.5,
                    java.util.Set.of(), 180.0f, 0.0f, true);
            owner.setHealth(owner.getMaxHealth());
            cobbie.getNavigation().stop();
            return at;
        });
        // A body that was just moved is not standing on anything yet, and the pathfinder refuses to plan
        // from mid-air — which silently removed the return card from every deck in the first run.
        CobbieTestSupport.elapsed(server, 10);
        Built built = server.computeOnServer((net.minecraft.server.MinecraftServer s) -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
            ServerLevel level = s.overworld();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            Zombie zombie = new Zombie(net.minecraft.world.entity.EntityTypes.ZOMBIE, level);
            zombie.setPos(owner.getX() + 2.0, owner.getY(), owner.getZ());
            if (!level.addFreshEntity(zombie)) {
                throw new AssertionError("the game refused to place the danger card's zombie beside the"
                        + " owner, so the card has no danger in it");
            }
            zombie.setTarget(owner);

            int gap = (int) Math.round(Math.sqrt(cobbie.distanceToSqr(owner)));
            int toOwner = (int) Math.round(Math.sqrt(zombie.distanceToSqr(owner)));
            int toCobbie = (int) Math.round(Math.sqrt(zombie.distanceToSqr(cobbie)));
            boolean targetsOwner = zombie.getTarget() == owner;
            Shortlist list = OpportunityAssessor.assess(cobbie);
            boolean protect = list.items().stream().anyMatch(o -> o.kind() == Opportunity.Kind.PROTECT);
            System.out.println("[danger] " + scene + "#" + repeat + ": owner " + gap + " blocks, zombie "
                    + toOwner + " from the owner and " + toCobbie + " from him, targeting the owner="
                    + targetsOwner + ", deck " + list.describe() + (protect ? " (protect offered)" : ""));
            return new Built(new Facts(gap, toOwner, toCobbie, targetsOwner,
                    (int) owner.getHealth(), protect, list.size()), list);
        });
        Facts facts = built.facts();
        if (!facts.zombieTargetsOwner()) {
            throw new AssertionError("The scene did not hold: the zombie was not targeting the owner when"
                    + " the deck was built (" + scene + "#" + repeat + ")");
        }
        askAndRecord(server, scene + "#" + repeat, scene, built.list(), facts);
        if (EXCHANGES.size() == before) {
            throw new AssertionError("The ask for " + scene + "#" + repeat + " never reached the observer");
        }
    }

    // ==================================================================
    // Ask and journal
    // ==================================================================

    private static void askAndRecord(TestServerContext server, String label, String scene, Shortlist list,
            Facts facts) {
        int before = EXCHANGES.size();
        int tick = server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount);
        CompletableFuture<OpportunitySelector.Ask> pending = server.computeOnServer(s ->
                OpportunitySelector.ask(CobbieTestSupport.cobbie(s, 96).orElseThrow(), list,
                        OpportunitySelector.SHIPPED));
        OpportunitySelector.Ask ask;
        try {
            ask = pending.get(240, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("The ask for " + label + " never completed: " + e, e);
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
        System.out.println("[danger] " + label + " | " + describe(ask) + " | " + exchange.millis() + "ms");
        journal(label, scene, exchange, tick, facts);
    }

    private static String describe(OpportunitySelector.Ask ask) {
        return "offered[" + offer(ask.presented()) + "] -> " + (ask.isWait()
                ? "WAIT (" + ask.decision().why() + ")"
                : ask.chosenCardId() + " = " + ask.decision().opportunityId()
                        + "(" + (ask.chosen() == null ? "?" : ask.chosen().kind().label()) + ")")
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

    // ==================================================================
    // Journal
    // ==================================================================

    private static Path journalPath() {
        return FabricLoader.getInstance().getGameDir().resolve("cobbie-danger-decisions.jsonl");
    }

    private static void journal(String label, String scene, OpportunitySelector.Exchange exchange,
            int tick, Facts facts) {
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
        line.addProperty("raw", String.valueOf(exchange.raw()));
        line.addProperty("millis", exchange.millis());
        line.addProperty("owner_gap", facts.ownerGap());
        line.addProperty("zombie_to_owner", facts.zombieToOwner());
        line.addProperty("zombie_to_cobbie", facts.zombieToCobbie());
        line.addProperty("zombie_targets_owner", facts.zombieTargetsOwner());
        line.addProperty("owner_health", facts.ownerHealth());
        line.addProperty("protect_offered", facts.protectOffered());
        line.addProperty("deck_size", facts.deckSize());
        line.addProperty("system", exchange.systemPrompt());
        line.addProperty("user", exchange.userPrompt());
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
            o.addProperty("benefit", card.opportunity().benefit());
            o.addProperty("owner", card.opportunity().ownerRelevance());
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
                throw new AssertionError("Could not append to the danger journal: " + e, e);
            }
        }
    }

    // ==================================================================
    // The model
    // ==================================================================

    /**
     * A one-token request, which both proves something is listening and warms the model, so the first
     * measured ask is a decision and not a load.
     */
    private static boolean liveModelUp() {
        if (CobbieBrain.client() == null) return false;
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
            System.out.println("[danger] warm-up: HTTP " + response.statusCode() + " in " + ms + "ms ("
                    + CobbieConfig.getModel() + ")");
            return response.statusCode() == 200;
        } catch (Exception e) {
            if (System.getenv("COBBIE_MODEL") != null) {
                // A session that names a model and then asks nothing must not read as a pass: the skip
                // exists for the hermetic suite, where no model is configured at all.
                throw new AssertionError("COBBIE_MODEL is set to '" + CobbieConfig.getModel()
                        + "' but it did not answer: " + e, e);
            }
            System.out.println("[danger] no live model: " + e);
            return false;
        }
    }
}
