package com.rishi.cobbie.metrics;

import com.rishi.cobbie.Cobbie;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The session's instrument: one line per event, and the totals a person can read afterwards.
 *
 * <p>Everything this project claims about autonomy so far has been argued from verbs and tests. The
 * counts that decide whether he is worth having in a world are different ones, and they only exist if
 * something writes them down while the game runs: how often he was offered something and did not take
 * it, which of those answers was the model's and which was a failure standing in for one, how his plans
 * ended, how far he drifted from the owner, what the guard refused, and how long an instruction waited
 * for him to move.
 *
 * <p><b>This class holds no opinion.</b> It does not decide when an event is interesting, rank
 * anything, or read the world: every call carries the numbers already measured at the place that
 * measured them, so a reader can go from a line back to the code that wrote it. That is also what makes
 * it testable without a game — {@code MetricsTest} is arithmetic only.
 *
 * <p><b>Two sinks, on purpose.</b> {@code [metrics]} lines go to the game log, where they interleave with
 * the decisions they describe, and are also appended to one file in the game directory so a five-minute
 * session can be read with a text editor instead of searching {@code latest.log}. The file is the
 * deliverable; the log is for watching live. Every write is guarded: an instrument that can crash the
 * body it is measuring is worse than no instrument.
 *
 * <p><b>What is deliberately not here:</b> a per-tick trace. A five-minute session is 6000 ticks, and a
 * line per tick is not an instrument, it is a flood. Distance is sampled every
 * {@link #SAMPLE_TICKS} and written every {@link #DISTANCE_LINE_TICKS}; a gap past the limit is an event
 * with a start and an end, because that is the thing a person actually cares about.
 */
public final class Metrics {

    /** How far he may be from the owner before it counts as a separation. The gate asserts against it. */
    public static final int SEPARATION_LIMIT = 24;

    /** How often distance is read. Twenty ticks is one second, and costs one square-root a second. */
    public static final int SAMPLE_TICKS = 20;

    /** How often a distance line is written: every ten seconds, so a session reads as a trend. */
    public static final int DISTANCE_LINE_TICKS = 200;

    /**
     * How long an owner instruction may wait for the first thing he does about it.
     *
     * <p>Stated as a number rather than "promptly": a command he understands is deterministic and
     * starts on the next tick, so twenty ticks is a whole second of slack on a one-tick mechanism. The
     * gate answers this one from the recorder, and the real-session procedure in {@code metrics/README.md}
     * reads the same number.
     */
    public static final int ANSWER_BUDGET_TICKS = 20;

    /** The length of the scripted gate. Five minutes at twenty ticks a second. */
    public static final int GATE_TICKS = 6000;

    private static final Object LOCK = new Object();

    private static Path fileOverride;

    // ---- counts ----
    private static int offered;
    private static int chosen;
    private static int waits;
    private static int fromModel;
    private static int fromFallback;
    private static int fromScript;
    private static int plansStarted;
    private static int plansCompleted;
    private static int plansFailed;
    private static int plansAbandoned;
    private static int plansRefused;
    private static int interventions;
    private static int hazardsTried;
    private static int hazardsRefused;
    private static int preferences;
    private static int vetoes;

    // ---- distance ----
    private static double maxDistance = -1;
    private static int distanceSamples;
    private static int gapsPastLimit;
    private static int longestGapTicks;
    private static int peakGapDistance = -1;
    private static int gapStartTick = -1;
    private static int gapPeak = -1;
    private static int lastSampleTick = Integer.MIN_VALUE / 4;
    private static int lastLineTick = Integer.MIN_VALUE / 4;
    private static int lastTick;

    // ---- interruption to response ----
    private static int pendingInterruptTick = -1;
    private static int lastInterventionTick = Integer.MIN_VALUE / 4;
    private static String pendingInterrupt = "";
    private static int answers;
    private static int answerTicks;
    private static int worstAnswerTicks = -1;
    private static int answerMisses;

    private Metrics() {}

    // ------------------------------------------------------------------
    // Control
    // ------------------------------------------------------------------

    /**
     * Start a fresh session: the counters a person reads belong to the run they just watched.
     *
     * <p>The file is rotated rather than deleted or appended to. Appending would put two sessions in one
     * file with nothing to separate them, and deleting would throw away the record a person may still want
     * to read; so the previous session is moved beside it and the new one starts empty.
     */
    public static void reset() {
        synchronized (LOCK) {
            rotate();
            offered = 0;
            chosen = 0;
            waits = 0;
            fromModel = 0;
            fromFallback = 0;
            fromScript = 0;
            plansStarted = 0;
            plansCompleted = 0;
            plansFailed = 0;
            plansAbandoned = 0;
            plansRefused = 0;
            interventions = 0;
            hazardsTried = 0;
            hazardsRefused = 0;
            preferences = 0;
            vetoes = 0;
            maxDistance = -1;
            distanceSamples = 0;
            gapsPastLimit = 0;
            longestGapTicks = 0;
            peakGapDistance = -1;
            gapStartTick = -1;
            gapPeak = -1;
            lastSampleTick = Integer.MIN_VALUE / 4;
            lastLineTick = Integer.MIN_VALUE / 4;
            lastTick = 0;
            pendingInterruptTick = -1;
            pendingInterrupt = "";
            lastInterventionTick = Integer.MIN_VALUE / 4;
            answers = 0;
            answerTicks = 0;
            worstAnswerTicks = -1;
            answerMisses = 0;
        }
    }

    /** Where the session file goes. Tests write beside the build; the game writes in its own directory. */
    public static void setFileForTesting(Path path) {
        synchronized (LOCK) {
            fileOverride = path;
        }
    }

    /** Every line so far, for a caller that wants to read the session back as a block. */
    public static List<String> lines() {
        synchronized (LOCK) {
            return List.copyOf(written);
        }
    }

    private static final List<String> written = new ArrayList<>();

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    /**
     * One decision: what he was offered, what he took, and who answered.
     *
     * <p>Offered and chosen are separate counts because their difference is the interesting number: a
     * shortlist he rejects most of the time is either a bad assessor or a good judge, and the origin
     * line is what tells those apart.
     */
    public static void noteOpportunity(String offeredIds, String chosenId, String origin, String why) {
        synchronized (LOCK) {
            offered++;
            String o = origin == null ? "unknown" : origin.toLowerCase(Locale.ROOT);
            switch (o) {
                case "model" -> fromModel++;
                case "scripted" -> fromScript++;
                default -> fromFallback++;
            }
            boolean waited = chosenId == null || chosenId.isBlank();
            if (waited) waits++; else chosen++;
            line("opportunity offered=[" + nz(offeredIds) + "] chosen=" + (waited ? "wait" : chosenId)
                    + " by=" + o + (waited && why != null && !why.isBlank() ? " why=\"" + clean(why, 90) + "\"" : ""));
        }
    }

    /** Nothing could be started: the assessor found no candidate, so no question was asked. */
    public static void nothingOffered(String why) {
        line("opportunity offered=[] chosen=none why=\"" + clean(why, 90) + "\"");
    }

    public static void planStarted(String request, int steps) {
        synchronized (LOCK) {
            plansStarted++;
            line("plan started request=\"" + clean(request, 80) + "\" steps=" + steps);
        }
    }

    /**
     * A plan ended, with the ending the runner gave it.
     *
     * <p>Completed and failed are the runner's own words. Abandoned is the third ending worth counting:
     * a plan that was cancelled, expired or replaced did not fail at the world, it stopped, and a
     * companion whose projects stop without finishing is a companion that looks busy and does nothing.
     */
    public static void planEnded(String request, String status, String report) {
        synchronized (LOCK) {
            String s = status == null ? "unknown" : status.toLowerCase(Locale.ROOT);
            switch (s) {
                case "completed" -> plansCompleted++;
                case "failed" -> plansFailed++;
                case "cancelled", "expired" -> plansAbandoned++;
                default -> { }
            }
            line("plan ended status=" + s + " request=\"" + clean(request, 70) + "\" report=\""
                    + clean(report, 140) + "\"");
        }
    }

    /** He was handed work and would not take it. The reason is the whole value of the line. */
    public static void planRefused(String request, String reason) {
        synchronized (LOCK) {
            plansRefused++;
            line("plan refused request=\"" + clean(request, 70) + "\" reason=\"" + clean(reason, 120) + "\"");
        }
    }

    /**
     * The owner asked him for something. Tick-stamped, because the next line the recorder writes about
     * him may be its answer and the distance between the two is the number that matters.
     */
    public static void intervention(String what, int tick) {
        synchronized (LOCK) {
            // One moment is one intervention. "cobbie stay" switches following off and hands the runner a
            // stay step in the same tick, and counting that as two would make the number a count of code
            // paths rather than of times the owner had to step in. A later tick is a later request.
            boolean sameMoment = tick == lastInterventionTick;
            if (!sameMoment) interventions++;
            lastInterventionTick = tick;
            lastTick = tick;
            pendingInterruptTick = tick;
            pendingInterrupt = clean(what, 60);
            lineAt(tick, "intervention what=\"" + pendingInterrupt + "\""
                    + (sameMoment ? " same-moment=true" : ""));
        }
    }

    /**
     * The first thing he did about the last instruction: a step starting, or a line of speech.
     *
     * <p>Only the first counts, and only if something is waiting. A companion whose next step after
     * every instruction is the answer to it is exactly what this measures; counting every later step
     * would make any instruction look answered.
     */
    public static void answered(int tick, String how) {
        synchronized (LOCK) {
            if (pendingInterruptTick < 0) return;
            int delta = Math.max(0, tick - pendingInterruptTick);
            answers++;
            answerTicks += delta;
            if (delta > worstAnswerTicks) worstAnswerTicks = delta;
            if (delta > ANSWER_BUDGET_TICKS) answerMisses++;
            lineAt(tick, "answer to=\"" + clean(pendingInterrupt, 60) + "\" ticks=" + delta
                    + (delta > ANSWER_BUDGET_TICKS ? " late=true" : "") + " how=\"" + clean(how, 60) + "\"");
            pendingInterruptTick = -1;
            pendingInterrupt = "";
        }
    }

    /** He reached for something the guard covers. The refusal text is empty when the act was allowed. */
    public static void hazard(String act, String refusal) {
        synchronized (LOCK) {
            hazardsTried++;
            boolean refused = refusal != null && !refusal.isBlank();
            if (refused) hazardsRefused++;
            line("hazard act=" + nz(act) + " refused=" + refused
                    + (refused ? " why=\"" + clean(refusal, 130) + "\"" : ""));
        }
    }

    /**
     * His distance from the owner, at one instant.
     *
     * <p>Throttled inside the recorder rather than at the caller, so the entity's tick stays one call
     * and the sampling policy lives in one place. A negative distance means the owner is not in this
     * dimension: that is a fact worth a line of its own, not a zero.
     */
    public static void distance(int tick, double blocks) {
        synchronized (LOCK) {
            lastTick = tick;
            if (blocks < 0) {
                if (tick - lastLineTick >= DISTANCE_LINE_TICKS) {
                    lastLineTick = tick;
                    lineAt(tick, "distance none why=owner-away");
                }
                return;
            }
            if (tick - lastSampleTick < SAMPLE_TICKS) return;
            lastSampleTick = tick;
            distanceSamples++;
            if (blocks > maxDistance) maxDistance = blocks;
            boolean past = blocks > SEPARATION_LIMIT;
            boolean inGap = gapStartTick >= 0;
            if (past) {
                if (blocks > gapPeak) gapPeak = (int) Math.round(blocks);
                if (!inGap) {
                    gapStartTick = tick;
                    gapPeak = (int) Math.round(blocks);
                }
            } else if (inGap) {
                int length = tick - gapStartTick;
                gapsPastLimit++;
                if (length > longestGapTicks) longestGapTicks = length;
                if (gapPeak > peakGapDistance) peakGapDistance = gapPeak;
                lineAt(tick, "gap end length=" + length + " peak=" + gapPeak + " limit=" + SEPARATION_LIMIT);
                gapStartTick = -1;
                gapPeak = -1;
            }
            if (tick - lastLineTick >= DISTANCE_LINE_TICKS) {
                lastLineTick = tick;
                lineAt(tick, "distance blocks=" + Math.round(blocks) + " max=" + Math.round(maxDistance)
                        + (past ? " past-limit=true" : ""));
            }
        }
    }

    /** The owner told him something about what they want. One line, in their words. */
    public static void preference(String what) {
        synchronized (LOCK) {
            preferences++;
            line("preference noted=\"" + clean(what, 110) + "\"");
        }
    }

    /** A candidate the owner's correction took out of the shortlist before it was ever offered. */
    public static void veto(String what) {
        synchronized (LOCK) {
            vetoes++;
            line("preference removed=\"" + clean(what, 110) + "\"");
        }
    }

    // ------------------------------------------------------------------
    // The totals a person reads
    // ------------------------------------------------------------------

    /** `/cobbie metrics`: the session in the numbers that answer "is he worth having here". */
    public static List<String> report() {
        synchronized (LOCK) {
            List<String> out = new ArrayList<>(12);
            out.add("Session: " + offered + " decision(s) asked, " + chosen + " taken and " + waits + " waited"
                    + " (model " + fromModel + ", scripted " + fromScript + ", unanswered " + fromFallback + ")");
            out.add("Plans: " + plansStarted + " started, " + plansCompleted + " completed, " + plansFailed
                    + " failed, " + plansAbandoned + " abandoned, " + plansRefused + " refused");
            out.add("Owner: " + interventions + " intervention(s); " + answers + " answered, worst "
                    + (worstAnswerTicks < 0 ? "-" : worstAnswerTicks + "t") + " (budget " + ANSWER_BUDGET_TICKS
                    + "t), " + answerMisses + " late");
            out.add("Hazards: " + hazardsTried + " attempted, " + hazardsRefused + " refused by the guard");
            out.add("Separation: max " + (maxDistance < 0 ? "-" : Math.round(maxDistance) + " blocks")
                    + " (limit " + SEPARATION_LIMIT + "), " + gapsPastLimit + " gap(s) past it, longest "
                    + longestGapTicks + "t, peak " + (peakGapDistance < 0 ? "-" : peakGapDistance + " blocks")
                    + ", " + distanceSamples + " sample(s)");
            out.add("Preferences: " + preferences + " noted, " + vetoes + " candidate(s) removed for one");
            out.add("Every event is one line: " + (sessionFile() == null ? "(no file)" : sessionFile().toString()));
            return out;
        }
    }

    /** One flat line for a log line or a test's print, so a run's numbers can be pasted somewhere. */
    public static String summary() {
        synchronized (LOCK) {
            return "offered=" + offered + " taken=" + chosen + " waited=" + waits
                    + " model=" + fromModel + " scripted=" + fromScript + " unanswered=" + fromFallback
                    + " plans=" + plansStarted + "/" + plansCompleted + " done, " + plansFailed + " failed, "
                    + plansAbandoned + " abandoned, " + plansRefused + " refused"
                    + " interventions=" + interventions + " answered=" + answers
                    + " worstAnswer=" + (worstAnswerTicks < 0 ? "-" : worstAnswerTicks + "t")
                    + " hazards=" + hazardsTried + "/" + hazardsRefused + " refused"
                    + " maxDistance=" + (maxDistance < 0 ? "-" : Math.round(maxDistance))
                    + " gaps=" + gapsPastLimit + " preferences=" + preferences + " vetoes=" + vetoes;
        }
    }

    // ---- accessors, for a caller that wants one number rather than the prose ----

    public static int plansCompleted() {
        synchronized (LOCK) {
            return plansCompleted;
        }
    }

    public static int plansRefused() {
        synchronized (LOCK) {
            return plansRefused;
        }
    }

    public static int hazardsRefused() {
        synchronized (LOCK) {
            return hazardsRefused;
        }
    }

    public static int hazardsAttempted() {
        synchronized (LOCK) {
            return hazardsTried;
        }
    }

    public static int interventions() {
        synchronized (LOCK) {
            return interventions;
        }
    }

    public static int answers() {
        synchronized (LOCK) {
            return answers;
        }
    }

    public static int worstAnswerTicks() {
        synchronized (LOCK) {
            return worstAnswerTicks;
        }
    }

    public static int gapsPastLimit() {
        synchronized (LOCK) {
            return gapsPastLimit;
        }
    }

    public static double maxDistance() {
        synchronized (LOCK) {
            return maxDistance;
        }
    }

    public static int fromModel() {
        synchronized (LOCK) {
            return fromModel;
        }
    }

    public static int fromFallback() {
        synchronized (LOCK) {
            return fromFallback;
        }
    }

    /** How many questions were asked in all: the number a five-minute session is read by. */
    public static int decisions() {
        synchronized (LOCK) {
            return offered;
        }
    }

    public static int chosen() {
        synchronized (LOCK) {
            return chosen;
        }
    }

    public static int vetoes() {
        synchronized (LOCK) {
            return vetoes;
        }
    }

    public static Path sessionFile() {
        synchronized (LOCK) {
            if (fileOverride != null) return fileOverride;
            try {
                return FabricLoader.getInstance().getGameDir().resolve("cobbie-metrics.log");
            } catch (Throwable notRunning) {
                return null;
            }
        }
    }

    // ------------------------------------------------------------------
    // Sinks
    // ------------------------------------------------------------------

    private static void line(String text) {
        lineAt(lastTick, text);
    }

    /** Write one line to the log and to the session file. Never throws, never blocks on anything but us. */
    private static void lineAt(int tick, String text) {
        String line = "[metrics] t=" + tick + " " + text;
        written.add(line);
        while (written.size() > 20000) written.remove(0);
        try {
            Cobbie.LOGGER.info(line);
        } catch (Throwable ignored) {
            // A logger that is not up yet is not a reason to lose the count.
        }
        Path target = sessionFile();
        if (target == null) return;
        try {
            if (target.getParent() != null) Files.createDirectories(target.getParent());
            Files.writeString(target, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ignored) {
            // The counters are still right; a disk that will not take the file is reported by the game.
        }
    }

    private static void rotate() {
        Path target = sessionFile();
        if (target == null) return;
        try {
            if (!Files.exists(target) || Files.size(target) == 0) return;
            Files.move(target, target.resolveSibling(stem(target) + ".previous.log"),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ignored) {
            // A file that cannot be moved is overwritten by the next session rather than lost silently
            // somewhere: the counters are still right either way.
        }
    }

    private static String stem(Path file) {
        String name = String.valueOf(file.getFileName());
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? name : name.substring(0, dot);
    }

    private static String nz(String text) {
        return text == null ? "" : text;
    }

    /** One line's worth of text: no controls, no newlines, and short enough not to crowd a log. */
    private static String clean(String text, int max) {
        if (text == null) return "";
        String v = text.replaceAll("[\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim();
        return v.length() <= max ? v : v.substring(0, max - 3) + "...";
    }
}
