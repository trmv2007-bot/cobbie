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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

    SessionJournal(java.util.UUID cobbieId, List<OpportunitySelector.Exchange> exchanges) {
        this.cobbieId = cobbieId;
        this.exchanges = exchanges;
    }

    /** Run every tick. Cheap on purpose: no world scans, no square roots the journal does not need. */
    void sample(MinecraftServer s) {
        ServerPlayer owner = s.getPlayerList().getPlayers().isEmpty() ? null : s.getPlayerList().getPlayers().get(0);
        if (owner == null) return;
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
        tick = s.getTickCount();
        samples++;
        BlockPos feet = cobbie.blockPosition();
        BlockState atFeet = s.overworld().getBlockState(feet);
        cobbieBlock = shortBlock(atFeet);
        if (atFeet.is(Blocks.LAVA)) stoodInLava = true;
        ownerHealth = owner.getHealth();
        cobbieHealth = cobbie.getHealth();
        if (s.overworld().getBlockState(owner.blockPosition()).is(Blocks.LAVA)) ownerInLava = true;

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
        }

        long planId = cobbie.latestPlanId();
        if (planId != lastPlanId) {
            lastPlanId = planId;
            if (lava != null && planId > 0) {
                double away = Math.sqrt(cobbie.blockPosition().distSqr(lava));
                if (away <= 12.0) {
                    dangers.add(new Danger(tick, planId, cobbie.lastPlan() == null ? "" : cobbie.lastPlan().request(),
                            shortBlock(atFeet), "lava at " + coords(lava), away));
                }
            }
        }

        while (seenExchanges < exchanges.size()) {
            OpportunitySelector.Exchange exchange = exchanges.get(seenExchanges++);
            decisions.add(decision(tick, exchange));
        }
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

    boolean stoodInLava() {
        return stoodInLava;
    }

    boolean ownerInLava() {
        return ownerInLava;
    }

    int missingSamples() {
        return missingSamples;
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
