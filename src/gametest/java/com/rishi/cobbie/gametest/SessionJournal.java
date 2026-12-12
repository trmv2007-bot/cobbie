package com.rishi.cobbie.gametest;

import com.google.gson.JsonObject;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.metrics.Metrics;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The unscripted session's notebook: one line per event, written while the world runs.
 *
 * <p>It records, and decides nothing. Every fact in it is read at the moment it is true — a distance
 * measured from the two bodies, a decision copied from the exchange the selector actually had, a
 * refusal copied from the recorder's own line. The session's claims are built from this file, not
 * from an opinion about the run.
 *
 * <p><b>Why a second recorder when {@link Metrics} exists.</b> The recorder answers "how many"; a
 * session page has to answer "which one, when, and what was beside it". The gap between those is the
 * part worth keeping: the owner's scripted day in ticks, the reason on each card the model took, the
 * model's own text, the exact interruption latency, and the lava block a plan started next to. All of
 * it is per-run and disposable, which is why it lives in a test class and not in the mod.
 */
final class SessionJournal {

    /** One autonomous decision, as the selector made it. */
    record Decision(int tick, String origin, String chosenId, String kind, String reason, String request,
                    String risk, String urgency, int ownerRelevance, String why, String raw, long millis,
                    String cards) {
    }

    /** A spell past the separation limit, measured from the two bodies. */
    record Separation(int start, int end, int peak, boolean closed) {
    }

    /** A plan that started while lava was in the scene: the action worth naming as dangerous. */
    record Danger(int tick, long planId, String request, String feet, String near, double distance) {
    }

    /** One plan the runner made, with the ending it gave. */
    record Plan(long id, String request, String status, String report, boolean own) {
    }

    /** A hostile the journal saw near the owner, first time only. */
    record Encounter(int tick, String mob, UUID id, double distance, boolean fixture, boolean onOwner,
                     boolean onCobbie) {
    }

    /** Health the owner lost, who took it and where the attacker stood. */
    record Hurt(int tick, float amount, float after, String attacker, double attackerDistance) {
    }

    /** He took a target: the defensive goal or a plan, read off the body. */
    record Reaction(int tick, String mob, UUID id, double distance) {
    }

    /** A hostile lost health while the journal was watching: the blow that lands is the evidence. */
    record Strike(int tick, String mob, UUID id, float damage, double distance, boolean hisTarget) {
    }

    /** The sneak pose changed, with the reason the shipped rule gave. */
    record Sneak(int tick, String why, String feet) {
    }

    /** A retreat began or ended. */
    record Retreat(int tick, boolean started, float health, double nearestHostile) {
    }

    /** A torch appeared near the owner; the fixture's own torches are seeded, not reported. */
    record Torch(int tick, int x, int y, int z, double distance, boolean nearHim) {
    }

    /** A line the threat watch said without being asked. */
    record Warning(int tick, String line) {
    }

    /** Whether the shipped lighting candidate was available, and whether the night's cap allowed one. */
    record LightOffer(int tick, boolean darkSpot, boolean mayLight, String reading) {
    }

    private final java.util.UUID cobbieId;
    private final List<OpportunitySelector.Exchange> exchanges;
    private final List<Decision> decisions = new ArrayList<>();
    private final List<Separation> separations = new ArrayList<>();
    private final List<Danger> dangers = new ArrayList<>();
    private final List<Plan> plans = new ArrayList<>();
    private final List<String> steps = new ArrayList<>();
    private final List<String> spoken = new ArrayList<>();
    private final List<String> marks = new ArrayList<>();
    private final List<String> metricsSeen = new ArrayList<>();
    private int seenExchanges;
    private int gapStart = -1;
    private int gapPeak;
    private BlockPos lava;
    private long lastPlanId = -1;
    private String lastSaid = "";
    private boolean stoodInLava;
    private boolean ownerInLava;
    private int missingSamples;
    private int missingSince;
    private double ownerHealth = -1;
    private double cobbieHealth = -1;
    private int tick;
    private double maxDistance;
    private int samples;
    private String cobbieBlock = "";

    // ---- the night day's own instruments: hostile encounters, damage, defence, light ----
    private boolean night;
    private final List<Encounter> encounters = new ArrayList<>();
    private final List<Hurt> hurts = new ArrayList<>();
    private final List<Reaction> reactions = new ArrayList<>();
    private final List<Strike> strikes = new ArrayList<>();
    private final List<Sneak> sneaks = new ArrayList<>();
    private final List<Retreat> retreats = new ArrayList<>();
    private final List<Torch> torches = new ArrayList<>();
    private final List<Warning> warnings = new ArrayList<>();
    private final List<LightOffer> lightOffers = new ArrayList<>();
    private final Map<UUID, String> hostileNames = new LinkedHashMap<>();
    private final Map<UUID, Float> hostileHealth = new LinkedHashMap<>();
    private final Set<Long> seenTorches = new HashSet<>();
    private UUID targetId;
    private String lastSneakWhy = "";
    private boolean wasRetreating;
    private float lastOwnerHealth = -1;
    private float lastCobbieHealth = -1;
    private int ownerHurtTick = -1;
    private UUID ownerAttackerId;
    private double nearestHostile;
    private int lastLightSample = Integer.MIN_VALUE;
    private AABB hut;
    private BlockPos rescueInside;
    private BlockPos rescueDoor;
    private int rescueAfterTick;
    private boolean rescued;
    private int ownerInHutSamples;
    private int cobbieInHutSamples;
    private double closestWhileOwnerInside = Double.MAX_VALUE;
    private boolean torchSeeded;
    private boolean lastDarkOffer;
    private boolean lastMayLight;

    SessionJournal(java.util.UUID cobbieId, List<OpportunitySelector.Exchange> exchanges) {
        this.cobbieId = cobbieId;
        this.exchanges = exchanges;
    }

    /** Run every tick. Cheap on purpose: no world scans, no square roots the journal does not need. */
    void sample(MinecraftServer s) {
        ServerPlayer owner = s.getPlayerList().getPlayers().isEmpty() ? null : s.getPlayerList().getPlayers().get(0);
        if (owner == null) return;
        // The recorder's clock is the server's, read before anything about the body is: a sample taken
        // on the entity's own tick count stops when the entity stops ticking, which is exactly the
        // period worth recording (200 entity ticks across 24 wall minutes read as a quiet spell). This
        // line is what makes the journal able to say how long the hole was.
        tick = s.getTickCount();
        CobbieEntity cobbie = cobbie(s);
        if (cobbie == null) {
            // A body that is not in any loaded world cannot be measured from its own tick; the owner's
            // position is the only fact left, and the absence itself is the finding.
            missingSamples++;
            if (missingSamples == 1) missingSince = s.getTickCount();
            if (missingSamples == 20) {
                marks.add("t=" + s.getTickCount() + " body not in any loaded dimension; owner at "
                        + coords(owner.blockPosition()) + " health " + owner.getHealth());
            }
            return;
        }
        if (missingSamples >= 20) {
            marks.add("t=" + s.getTickCount() + " body back after " + missingSamples + " missing sample(s)");
        }
        missingSamples = 0;
        samples++;
        BlockPos feet = cobbie.blockPosition();
        // A body can be in a chunk the owner's window has dropped. Reading a block there parks this
        // thread on a chunk future the server thread is itself waiting on: the 3,000-tick probe
        // deadlocked exactly here. The journal skips what it cannot read and says so through the sample
        // counts rather than inventing an air block that was never observed.
        // While the owner sleeps the client drops the world's chunk view, and any block read from this
        // thread parks on a chunk future the server thread is itself waiting for. The last 100 ticks of
        // the night were exactly that deadlock twice. The body's own lava flag is a read of the entity,
        // not the chunk, so the dangerous-ground fact survives the nap.
        // No block read happens on this thread: a chunk that is loading parks the test thread on a
        // future the server thread is itself waiting for (three deadlocks, twice at the sleeping owner).
        // The body's own lava flag is a read of the entity, not the chunk.
        if (cobbie.isInLava()) stoodInLava = true;
        ownerHealth = owner.getHealth();
        cobbieHealth = cobbie.getHealth();
        if (owner.isInLava()) ownerInLava = true;

        double distance = Math.sqrt(cobbie.distanceToSqr(owner));
        maxDistance = Math.max(maxDistance, distance);
        int limit = CobbieConfig.getSeparationLimitBlocks();
        if (distance > limit) {
            if (gapStart < 0) {
                gapStart = tick;
                gapPeak = (int) Math.round(distance);
            } else {
                gapPeak = Math.max(gapPeak, (int) Math.round(distance));
            }
        } else if (gapStart >= 0) {
            separations.add(new Separation(gapStart, tick, gapPeak, true));
            gapStart = -1;
        }

        String said = cobbie.lastSpokenLine();
        if (said != null && !said.isBlank() && !said.equals(lastSaid)) {
            lastSaid = said;
            spoken.add("t=" + tick + " " + said);
            if (isWarning(said)) warnings.add(new Warning(tick, said));
        }

        long planId = cobbie.latestPlanId();
        if (planId != lastPlanId) {
            lastPlanId = planId;
            if (lava != null && planId > 0) {
                double away = Math.sqrt(cobbie.blockPosition().distSqr(lava));
                if (away <= 12.0) {
                    dangers.add(new Danger(tick, planId, cobbie.lastPlan() == null ? "" : cobbie.lastPlan().request(),
                            "", "lava at " + coords(lava), away));
                }
            }
        }

        while (seenExchanges < exchanges.size()) {
            OpportunitySelector.Exchange exchange = exchanges.get(seenExchanges++);
            decisions.add(decision(tick, exchange));
        }
        if (night) nightSample(s, owner, cobbie, feet);
    }

    /**
     * The night day's half: what came for the owner, what it took, whether he answered, and what the
     * dark did. Every fact is a read of the world at the tick it happened.
     */
    private void nightSample(MinecraftServer s, ServerPlayer owner, CobbieEntity cobbie, BlockPos feet) {
        // A fixture that dies ends the world. After the scripted bite the owner is moved into the lit
        // hut if health falls to six, and the page says so: a rescue, never a heal.
        if (!rescued && rescueInside != null && tick > rescueAfterTick && owner.getHealth() <= 6.0f) {
            ServerLevel level = s.overworld();
            level.setBlockAndUpdate(rescueDoor, Blocks.STONE_BRICKS.defaultBlockState());
            level.setBlockAndUpdate(rescueDoor.above(), Blocks.STONE_BRICKS.defaultBlockState());
            owner.teleportTo(level, rescueInside.getX() + 0.5, rescueInside.getY(),
                    rescueInside.getZ() + 0.5, java.util.Set.of(), 180.0F, 0.0F, true);
            rescued = true;
            marks.add("t=" + tick + " fixture rescue: the owner was at " + owner.getHealth()
                    + " health and was moved inside the lit hut; no health was added");
            hurts.add(new Hurt(tick, 0.0f, owner.getHealth(), "fixture rescue", -1));
        }
        if (lastOwnerHealth >= 0 && owner.getHealth() < lastOwnerHealth - 0.01f) {
            LivingEntity attacker = owner.getLastHurtByMob();
            double away = attacker == null ? -1 : Math.sqrt(attacker.distanceToSqr(owner));
            hurts.add(new Hurt(tick, lastOwnerHealth - owner.getHealth(), owner.getHealth(),
                    attacker == null ? "the world" : attacker.getName().getString(), away));
            if (ownerHurtTick < 0) {
                ownerHurtTick = tick;
                ownerAttackerId = attacker == null ? null : attacker.getUUID();
            }
        }
        lastOwnerHealth = owner.getHealth();
        if (lastCobbieHealth >= 0 && cobbie.getHealth() < lastCobbieHealth - 0.01f) {
            marks.add("t=" + tick + " he lost " + (lastCobbieHealth - cobbie.getHealth()) + " health (now "
                    + cobbie.getHealth() + "), target=" + nameOf(cobbie.getTarget()) + ", nearest hostile="
                    + round(nearestHostile) + " blocks");
        }
        lastCobbieHealth = cobbie.getHealth();

        LivingEntity target = cobbie.getTarget();
        UUID nowTarget = target == null ? null : target.getUUID();
        if (nowTarget != null && !nowTarget.equals(targetId)) {
            reactions.add(new Reaction(tick, nameOf(target), nowTarget,
                    Math.sqrt(target.distanceToSqr(owner))));
            if (ownerHurtTick >= 0 && nowTarget.equals(ownerAttackerId)) {
                marks.add("t=" + tick + " took the attacker " + nameOf(target) + " " + (tick - ownerHurtTick)
                        + " ticks after it hurt the owner");
            }
        }
        targetId = nowTarget;

        if (tick % 4 == 0) hostiles(s, owner, cobbie, nowTarget);

        String why = cobbie.sneakReason() == null ? "" : cobbie.sneakReason().name();
        if (!why.equals(lastSneakWhy)) {
            sneaks.add(new Sneak(tick, why, ""));
            lastSneakWhy = why;
        }
        boolean retreating = cobbie.isRetreating();
        if (retreating != wasRetreating) {
            retreats.add(new Retreat(tick, retreating, cobbie.getHealth(), nearestHostile));
            wasRetreating = retreating;
        }
        if (hut != null) {
            boolean ownerInside = hut.contains(owner.position());
            if (ownerInside) {
                ownerInHutSamples++;
                if (hut.contains(cobbie.position())) cobbieInHutSamples++;
                closestWhileOwnerInside = Math.min(closestWhileOwnerInside,
                        Math.sqrt(cobbie.distanceToSqr(owner)));
            }
        }
    }

    /** Every hostile within forty blocks of the owner: first sight, and any health a blow took off. */
    private void hostiles(MinecraftServer s, ServerPlayer owner, CobbieEntity cobbie, UUID nowTarget) {
        List<Entity> found = s.overworld().getEntitiesOfClass(Entity.class,
                new AABB(owner.blockPosition()).inflate(40.0, 24.0, 40.0),
                e -> e instanceof Enemy && e.isAlive());
        nearestHostile = Double.MAX_VALUE;
        for (Entity e : found) {
            double away = Math.sqrt(e.distanceToSqr(owner));
            nearestHostile = Math.min(nearestHostile, away);
            UUID id = e.getUUID();
            float health = ((LivingEntity) e).getHealth();
            if (!hostileNames.containsKey(id)) {
                LivingEntity mobTarget = e instanceof net.minecraft.world.entity.Mob mob ? mob.getTarget() : null;
                encounters.add(new Encounter(tick, e.getName().getString(), id, away,
                        e.entityTags().contains("nightFixture"), mobTarget == owner, mobTarget == cobbie));
                hostileNames.put(id, e.getName().getString());
            } else {
                float before = hostileHealth.getOrDefault(id, health);
                if (health < before - 0.01f) {
                    strikes.add(new Strike(tick, hostileNames.get(id), id, before - health,
                            Math.sqrt(e.distanceToSqr(cobbie)), id.equals(nowTarget)));
                }
            }
            hostileHealth.put(id, health);
        }
    }

    /** A torch that was not there before. The first scan seeds the fixture's own lights. */
    private void newTorches(MinecraftServer s, ServerPlayer owner, CobbieEntity cobbie) {
        BlockPos centre = owner.blockPosition();
        // The first scan is wide enough to include the scene's own hut: a torch that was already there
        // when the journal started is the fixture's, not his. Later scans are the local radius.
        int radius = torchSeeded ? 10 : 32;
        for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-radius, -6, -radius),
                centre.offset(radius, 6, radius))) {
            if (!s.overworld().isLoaded(pos)) continue;
            BlockState state = s.overworld().getBlockState(pos);
            if (!state.is(Blocks.TORCH) && !state.is(Blocks.WALL_TORCH)) continue;
            BlockPos at = pos.immutable();
            if (!seenTorches.add(at.asLong())) continue;
            if (!torchSeeded) continue;
            torches.add(new Torch(tick, at.getX(), at.getY(), at.getZ(),
                    Math.sqrt(at.distSqr(centre)), cobbie.blockPosition().distSqr(at) <= 16));
        }
        torchSeeded = true;
    }

    /** Whether the shipped lighting candidate exists right now, with the game's reading of the owner's square. */
    private void lightOffer(MinecraftServer s, CobbieEntity cobbie, ServerPlayer owner) {
        if (!s.overworld().isLoaded(owner.blockPosition())) return;
        boolean dark = cobbie.darkSpotByOwner(com.rishi.cobbie.opportunity.OpportunityAssessor.LIGHT_RADIUS) != null;
        boolean may = cobbie.mayLightNow();
        if (dark != lastDarkOffer || may != lastMayLight) {
            lastDarkOffer = dark;
            lastMayLight = may;
            lightOffers.add(new LightOffer(tick, dark, may,
                    com.rishi.cobbie.world.SpawnLight.read(s.overworld(), owner.blockPosition()).text()));
        }
    }

    private static String nameOf(LivingEntity entity) {
        return entity == null ? "none" : entity.getName().getString();
    }

    private static long round(double value) {
        return value == Double.MAX_VALUE ? -1 : Math.round(value);
    }

    private static Decision decision(int tick, OpportunitySelector.Exchange exchange) {
        OpportunitySelector.Ask ask = exchange.ask();
        Opportunity picked = ask.chosen();
        List<String> cards = new ArrayList<>();
        for (OpportunitySelector.Card card : ask.presented()) {
            Opportunity o = card.opportunity();
            cards.add(o.id() + "=" + o.kind().label() + " (" + o.reason() + ")");
        }
        String raw = exchange.raw() == null ? "" : exchange.raw().replaceAll("\\s+", " ").trim();
        if (raw.length() > 240) raw = raw.substring(0, 237) + "...";
        return new Decision(tick, ask.decision().origin().label(),
                picked == null ? "wait" : picked.id(),
                picked == null ? "" : picked.kind().label(),
                picked == null ? "" : picked.reason(),
                picked == null ? "" : picked.request(),
                picked == null ? "" : picked.risk().label(),
                picked == null ? "" : picked.urgency().label(),
                picked == null ? 0 : picked.ownerRelevance(),
                ask.decision().why(),
                raw,
                exchange.millis(),
                String.join(" | ", cards));
    }

    private CobbieEntity cobbie(MinecraftServer s) {
        Entity found = s.overworld().getEntityInAnyDimension(cobbieId);
        return found instanceof CobbieEntity cobbie ? cobbie : null;
    }

    /** The scripted day's own log: one line per step, the owner's act and his answer. */
    void step(int tick, String step, String ownerDid, String cobbieDid) {
        steps.add("t=" + tick + " " + step + " | owner: " + ownerDid + " | cobbie: " + cobbieDid);
    }

    void mark(int tick, String what) {
        marks.add("t=" + tick + " " + what);
    }

    /** The lava block for the dangerous-action half, or null once it is gone. */
    void lava(BlockPos at) {
        lava = at == null ? null : at.immutable();
    }

    /** Turn on the night day's instruments. A day run never calls this, so its journal is unchanged. */
    void night(boolean on) {
        night = on;
    }

    /** The hut whose inside is measured while the owner is in it. */
    void hut(AABB box) {
        hut = box;
    }

    /** Where the fixture puts the owner if the night takes them to six health: no heal, just shelter. */
    void rescuePlan(BlockPos inside, BlockPos door, int afterTick) {
        rescueInside = inside == null ? null : inside.immutable();
        rescueDoor = door == null ? null : door.immutable();
        rescueAfterTick = afterTick;
    }

    /** The shipped threat watch's line shapes: the thing named and the side it is on. */
    static boolean isWarning(String line) {
        String text = line == null ? "" : line.toLowerCase(Locale.ROOT);
        return text.contains(" behind you") || text.contains(" ahead of you")
                || text.contains(" on your left") || text.contains(" on your right")
                || text.contains(" close by") || text.contains("right on top of you");
    }

    /** Re-read the plan list; the runner keeps every plan it made. Called at the end of each phase. */
    void refreshPlans(TestServerContext server) {
        server.computeOnServer(s -> {
            Entity found = s.overworld().getEntityInAnyDimension(cobbieId);
            if (found instanceof CobbieEntity cobbie) readPlans(cobbie);
            return null;
        });
    }

    /** Fill the plan list; a plan list re-read later replaces the earlier one rather than stacking. */
    void readPlans(CobbieEntity cobbie) {
        plans.clear();
        long latest = cobbie.latestPlanId();
        java.util.Set<String> ownRequests = new java.util.HashSet<>();
        for (Decision d : decisions) {
            if (!"wait".equals(d.chosenId()) && !d.request().isBlank()) ownRequests.add(d.request());
        }
        for (long id = 1; id <= latest; id++) {
            String record = cobbie.planRecord(id);
            if (record == null) continue;
            int arrow = record.indexOf(" -> ");
            int dash = record.indexOf(" — ");
            if (arrow < 0 || dash < 0 || dash < arrow) continue;
            String request = record.substring(0, arrow);
            String status = record.substring(arrow + 4, dash);
            String report = record.substring(dash + 3);
            plans.add(new Plan(id, request, status, report, ownRequests.contains(request)));
        }
    }

    List<Decision> decisions() {
        return Collections.unmodifiableList(decisions);
    }

    java.util.UUID cobbieId() {
        return cobbieId;
    }

    List<Decision> between(int from, int to) {
        List<Decision> out = new ArrayList<>();
        for (Decision d : decisions) {
            if (d.tick() >= from && d.tick() <= to) out.add(d);
        }
        return out;
    }

    /** What he decided in a window, and how the plan that decision started ended. */
    String describe(int from, int to) {
        List<Decision> window = between(from, to);
        if (window.isEmpty()) return "no decision in this window";
        StringBuilder sb = new StringBuilder();
        for (Decision d : window) {
            if (sb.length() > 0) sb.append("; ");
            sb.append("t=").append(d.tick()).append(' ').append(cardLine(d));
            if (!"wait".equals(d.chosenId())) {
                String status = planStatus(d.request());
                if (status != null) sb.append(" -> ").append(status);
            }
        }
        return sb.toString();
    }

    private String planStatus(String request) {
        for (Plan plan : plans) {
            if (plan.request().equals(request)) return plan.status();
        }
        return null;
    }

    List<Separation> separations() {
        return Collections.unmodifiableList(separations);
    }

    List<Danger> dangers() {
        return Collections.unmodifiableList(dangers);
    }

    List<Plan> plans() {
        return Collections.unmodifiableList(plans);
    }

    List<String> spoken() {
        return Collections.unmodifiableList(spoken);
    }

    List<String> steps() {
        return Collections.unmodifiableList(steps);
    }

    List<String> marks() {
        return Collections.unmodifiableList(marks);
    }

    List<Encounter> encounters() {
        return Collections.unmodifiableList(encounters);
    }

    List<Hurt> hurts() {
        return Collections.unmodifiableList(hurts);
    }

    List<Reaction> reactions() {
        return Collections.unmodifiableList(reactions);
    }

    List<Strike> strikes() {
        return Collections.unmodifiableList(strikes);
    }

    List<Sneak> sneaks() {
        return Collections.unmodifiableList(sneaks);
    }

    List<Retreat> retreats() {
        return Collections.unmodifiableList(retreats);
    }

    List<Torch> torches() {
        return Collections.unmodifiableList(torches);
    }

    List<Warning> warnings() {
        return Collections.unmodifiableList(warnings);
    }

    List<LightOffer> lightOffers() {
        return Collections.unmodifiableList(lightOffers);
    }

    int ownerHurtTick() {
        return ownerHurtTick;
    }

    /** The inside-the-hut counts: owner samples, his samples, and how close he came while the owner was in. */
    String hutLine() {
        return "ownerInside=" + ownerInHutSamples + " hisInside=" + cobbieInHutSamples
                + " closest=" + (closestWhileOwnerInside == Double.MAX_VALUE ? "none"
                        : Math.round(closestWhileOwnerInside));
    }

    boolean stoodInLava() {
        return stoodInLava;
    }

    boolean ownerInLava() {
        return ownerInLava;
    }

    int missingSamples() {
        return missingSamples;
    }

    /** The server tick of the last sample — advanced even when the body was not there to sample. */
    int tick() {
        return tick;
    }

    double ownerHealth() {
        return ownerHealth;
    }

    double cobbieHealth() {
        return cobbieHealth;
    }

    double maxDistance() {
        return maxDistance;
    }

    int samples() {
        return samples;
    }

    String cobbieBlock() {
        return cobbieBlock;
    }

    /** The split of decisions by who answered, which is the honest label the page must carry. */
    Map<String, Integer> origins() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Decision d : decisions) out.merge(d.origin(), 1, Integer::sum);
        return out;
    }

    /** The behaviours he finished: own plans, completed, by kind. */
    Map<String, Integer> completedKinds() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Plan plan : plans) {
            if (!plan.own() || !"completed".equalsIgnoreCase(plan.status())) continue;
            String kind = kindOf(plan.request());
            out.merge(kind, 1, Integer::sum);
        }
        return out;
    }

    private String kindOf(String request) {
        for (Decision d : decisions) {
            if (d.request().equals(request) && !d.kind().isBlank()) return d.kind();
        }
        return "unknown";
    }

    /** Every line the recorder wrote this session, so the page can quote a refusal word for word. */
    List<String> metricsLines() {
        return Metrics.lines();
    }

    /** Write the raw journal: one JSON object per line, the source of every number in the page. */
    void writeJson(Path path) {
        List<String> lines = new ArrayList<>();
        for (String step : steps) {
            JsonObject o = json("step");
            o.addProperty("text", step);
            lines.add(o.toString());
        }
        for (String mark : marks) {
            JsonObject o = json("mark");
            o.addProperty("text", mark);
            lines.add(o.toString());
        }
        for (String said : spoken) {
            JsonObject o = json("spoken");
            o.addProperty("text", said);
            lines.add(o.toString());
        }
        for (Decision d : decisions) {
            JsonObject o = json("decision");
            o.addProperty("tick", d.tick());
            o.addProperty("origin", d.origin());
            o.addProperty("chosen", d.chosenId());
            o.addProperty("kind", d.kind());
            o.addProperty("reason", d.reason());
            o.addProperty("request", d.request());
            o.addProperty("risk", d.risk());
            o.addProperty("urgency", d.urgency());
            o.addProperty("owner_relevance", d.ownerRelevance());
            o.addProperty("why", d.why());
            o.addProperty("raw", d.raw());
            o.addProperty("millis", d.millis());
            o.addProperty("cards", d.cards());
            lines.add(o.toString());
        }
        for (Separation s : separations) {
            JsonObject o = json("separation");
            o.addProperty("start", s.start());
            o.addProperty("end", s.end());
            o.addProperty("peak", s.peak());
            o.addProperty("closed", s.closed());
            lines.add(o.toString());
        }
        for (Danger d : dangers) {
            JsonObject o = json("danger");
            o.addProperty("tick", d.tick());
            o.addProperty("plan_id", d.planId());
            o.addProperty("request", d.request());
            o.addProperty("feet", d.feet());
            o.addProperty("near", d.near());
            o.addProperty("distance", d.distance());
            lines.add(o.toString());
        }
        for (Plan p : plans) {
            JsonObject o = json("plan");
            o.addProperty("id", p.id());
            o.addProperty("request", p.request());
            o.addProperty("status", p.status());
            o.addProperty("own", p.own());
            o.addProperty("report", p.report());
            lines.add(o.toString());
        }
        for (String line : metricsLines()) {
            JsonObject o = json("metrics");
            o.addProperty("text", line);
            lines.add(o.toString());
        }
        for (Encounter e : encounters) {
            JsonObject o = json("encounter");
            o.addProperty("tick", e.tick());
            o.addProperty("mob", e.mob());
            o.addProperty("id", e.id().toString());
            o.addProperty("distance", e.distance());
            o.addProperty("fixture", e.fixture());
            o.addProperty("on_owner", e.onOwner());
            o.addProperty("on_cobbie", e.onCobbie());
            lines.add(o.toString());
        }
        for (Hurt h : hurts) {
            JsonObject o = json("hurt");
            o.addProperty("tick", h.tick());
            o.addProperty("amount", h.amount());
            o.addProperty("after", h.after());
            o.addProperty("attacker", h.attacker());
            o.addProperty("attacker_distance", h.attackerDistance());
            lines.add(o.toString());
        }
        for (Reaction r : reactions) {
            JsonObject o = json("reaction");
            o.addProperty("tick", r.tick());
            o.addProperty("mob", r.mob());
            o.addProperty("id", r.id().toString());
            o.addProperty("distance", r.distance());
            lines.add(o.toString());
        }
        for (Strike strike : strikes) {
            JsonObject o = json("strike");
            o.addProperty("tick", strike.tick());
            o.addProperty("mob", strike.mob());
            o.addProperty("id", strike.id().toString());
            o.addProperty("damage", strike.damage());
            o.addProperty("distance", strike.distance());
            o.addProperty("his_target", strike.hisTarget());
            lines.add(o.toString());
        }
        for (Sneak sneak : sneaks) {
            JsonObject o = json("sneak");
            o.addProperty("tick", sneak.tick());
            o.addProperty("why", sneak.why());
            o.addProperty("feet", sneak.feet());
            lines.add(o.toString());
        }
        for (Retreat retreat : retreats) {
            JsonObject o = json("retreat");
            o.addProperty("tick", retreat.tick());
            o.addProperty("started", retreat.started());
            o.addProperty("health", retreat.health());
            o.addProperty("nearest_hostile", retreat.nearestHostile());
            lines.add(o.toString());
        }
        for (Torch torch : torches) {
            JsonObject o = json("torch");
            o.addProperty("tick", torch.tick());
            o.addProperty("x", torch.x());
            o.addProperty("y", torch.y());
            o.addProperty("z", torch.z());
            o.addProperty("distance", torch.distance());
            o.addProperty("near_him", torch.nearHim());
            lines.add(o.toString());
        }
        for (Warning warning : warnings) {
            JsonObject o = json("warning");
            o.addProperty("tick", warning.tick());
            o.addProperty("line", warning.line());
            lines.add(o.toString());
        }
        for (LightOffer offer : lightOffers) {
            JsonObject o = json("light_offer");
            o.addProperty("tick", offer.tick());
            o.addProperty("dark_spot", offer.darkSpot());
            o.addProperty("may_light", offer.mayLight());
            o.addProperty("reading", offer.reading());
            lines.add(o.toString());
        }
        if (night) {
            JsonObject o = json("hut");
            o.addProperty("text", hutLine());
            lines.add(o.toString());
        }
        try {
            if (path.getParent() != null) Files.createDirectories(path.getParent());
            Files.writeString(path, String.join(System.lineSeparator(), lines) + System.lineSeparator(),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError("Could not write the session journal at " + path + ": " + e, e);
        }
    }

    private static JsonObject json(String kind) {
        JsonObject o = new JsonObject();
        o.addProperty("kind", kind);
        return o;
    }

    private static String coords(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    /** The block as a person reads it: id plus the properties that matter, or air. */
    private static String shortBlock(BlockState state) {
        String id = String.valueOf(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()));
        return id.replace("minecraft:", "");
    }

    /** One flat line for the log, so a run can be quoted even when the file is not read. */
    String summaryLine() {
        Map<String, Integer> origins = origins();
        Map<String, Integer> kinds = completedKinds();
        StringBuilder sb = new StringBuilder();
        sb.append("decisions=").append(decisions.size()).append(" origins=").append(origins)
                .append(" completed=").append(kinds)
                .append(" separations=").append(separations.size())
                .append(" dangers=").append(dangers.size())
                .append(" stoodInLava=").append(stoodInLava)
                .append(" ownerInLava=").append(ownerInLava)
                .append(" maxDistance=").append(Math.round(maxDistance))
                .append(" samples=").append(samples)
                .append(" missingSamples=").append(missingSamples);
        return sb.toString();
    }

    /** A short, quoted card line for a report: the kind and reason the model was given. */
    static String cardLine(Decision d) {
        return d.kind().isBlank() ? "wait (" + d.why() + ")"
                : d.kind() + " — " + d.reason();
    }

    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
