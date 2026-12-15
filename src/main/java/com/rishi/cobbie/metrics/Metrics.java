package com.rishi.cobbie.metrics;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import com.rishi.cobbie.opportunity.Shortlist;
import com.rishi.cobbie.task.TaskPlan;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
 *
 * <p><b>One recorder, two views.</b> {@link Companion} is the per-companion half: the counters that
 * belong to one body, including the plan-id accounting that keeps a foreign report from closing a
 * project, and the activity breakdown {@code /cobbie metrics autonomy} prints. It used to be a second
 * class ({@code AutonomyMetrics}) in the opportunity package, so the same cancellation was written to
 * two recorders and the two could disagree about what a session was. The fields moved here unchanged;
 * only their owner did. The session totals answer "was this session useful", the companion view answers
 * "how is this companion doing right now", and both now read from one instrument.
 */
public final class Metrics {

    /**
     * A test's separation limit, so the recorder's arithmetic does not depend on a config file.
     * Zero means the configured limit is in force. Set through {@link #pinSeparationLimit(int)} and
     * cleared by {@link #reset()}, exactly like {@link #setFileForTesting(Path)}.
     */
    private static int pinnedSeparationLimit;

    /**
     * How far he may be from the owner before it counts as a separation. The default and the config
     * key live in {@link CobbieConfig}; this class only asks. A test may pin a number instead.
     */
    private static int separationLimit() {
        return pinnedSeparationLimit > 0 ? pinnedSeparationLimit : CobbieConfig.getSeparationLimitBlocks();
    }

    /** Pin the separation limit for this test. Package-private: production reads the config. */
    static void pinSeparationLimit(int blocks) {
        synchronized (LOCK) {
            pinnedSeparationLimit = Math.max(1, blocks);
        }
    }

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
    /** A model that answered WAIT. It is an answer, and must not read as a brain that did not reply. */
    private static int fromRejection;
    private static int plansStarted;
    private static int plansCompleted;
    private static int plansFailed;
    private static int plansAbandoned;
    private static int plansRefused;

    /**
     * The plan ids that have started and not yet ended, and the subset that was his own idea.
     *
     * <p>Started and finished are different questions from "how many of each ending", and the
     * difference is the one a player feels: a companion who begins six things and finishes two has done
     * four things that looked like work and were not. Counting the endings alone cannot say which start
     * never ended, and a plan still running when the clock stops is invisible to the buckets — it is
     * neither completed, failed nor abandoned, and it is exactly the case a five-minute measurement
     * would otherwise round to zero.
     *
     * <p>{@link #ownPlans} holds the ids he chose himself (the opportunity cycle's starts); an owner's
     * instruction is <b>not</b> in it, so an owner cancelling their own errand can never be charged to
     * the model as an abandoned project.
     */
    private static final java.util.LinkedHashSet<Long> openPlans = new java.util.LinkedHashSet<>();
    private static final java.util.LinkedHashSet<Long> ownPlans = new java.util.LinkedHashSet<>();
    /** His plans that ended at all, and the subset the runner completed: the second is the number. */
    private static int ownEnded;
    private static int ownCompleted;
    private static int interventions;
    private static int hazardsTried;
    private static int hazardsRefused;
    private static int preferences;
    private static int vetoes;
    /**
     * Questions answered from the game without the model, and lines that went on to it.
     *
     * <p>The whole point of a fast path is that it is narrow, and the only way to see that from outside
     * is the split: a session where every line is a fast answer means general conversation is being
     * swallowed, which would be a worse bug than the one this fixes. Both halves are counted and both
     * write a line, so the ratio is auditable after the fact.
     */
    private static int fastAnswers;
    private static int fastPasses;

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
            written.clear();
            offered = 0;
            chosen = 0;
            waits = 0;
            fromModel = 0;
            fromFallback = 0;
            fromScript = 0;
            fromRejection = 0;
            plansStarted = 0;
            plansCompleted = 0;
            plansFailed = 0;
            plansAbandoned = 0;
            plansRefused = 0;
            openPlans.clear();
            ownPlans.clear();
            ownEnded = 0;
            ownCompleted = 0;
            interventions = 0;
            hazardsTried = 0;
            hazardsRefused = 0;
            preferences = 0;
            vetoes = 0;
            fastAnswers = 0;
            fastPasses = 0;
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
            pinnedSeparationLimit = 0;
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
                case "model_rejected" -> fromRejection++;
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
        planStarted(0L, request, steps);
    }

    /**
     * A plan left the queue and began. The id is what makes the start pair with its ending: without it a
     * session can say six things started and five ended, and cannot say which one is still owed.
     */
    public static void planStarted(long planId, String request, int steps) {
        synchronized (LOCK) {
            plansStarted++;
            if (planId > 0) openPlans.add(planId);
            line("plan started request=\"" + clean(request, 80) + "\" steps=" + steps
                    + (planId > 0 ? " id=" + planId : ""));
        }
    }

    /**
     * He chose this plan himself, through the opportunity cycle rather than because the owner asked.
     *
     * <p>Called in the same tick the plan starts, by the one path that starts a plan of his own; a mark
     * for an id that is not open is ignored rather than remembered, so a stale call cannot invent an
     * unfinished project that no plan was ever started for.
     */
    public static void ownInitiative(long planId) {
        synchronized (LOCK) {
            if (planId > 0 && openPlans.contains(planId)) ownPlans.add(planId);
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
        planEnded(0L, request, status, report);
    }

    /** The same ending, against the start it closes. An id no start named closes the counters only. */
    public static void planEnded(long planId, String request, String status, String report) {
        synchronized (LOCK) {
            String s = status == null ? "unknown" : status.toLowerCase(Locale.ROOT);
            switch (s) {
                case "completed" -> plansCompleted++;
                case "failed" -> plansFailed++;
                case "cancelled", "expired" -> plansAbandoned++;
                default -> { }
            }
            if (planId > 0) {
                openPlans.remove(planId);
                if (ownPlans.remove(planId)) {
                    ownEnded++;
                    if (s.equals("completed")) ownCompleted++;
                }
            }
            line("plan ended status=" + s + " request=\"" + clean(request, 70) + "\" report=\""
                    + clean(report, 140) + "\"" + (planId > 0 ? " id=" + planId : ""));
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
            int limit = separationLimit();
            boolean past = blocks > limit;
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
                lineAt(tick, "gap end length=" + length + " peak=" + gapPeak + " limit=" + limit);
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

    /**
     * A question answered from the game instead of the model.
     *
     * <p>One line per answer, with the shape and the exact words he said: the shape totals the split,
     * and the sentence is what makes a wrong answer visible without a debugger. {@code q=none} is never
     * written — a line either names the question that was answered or it goes out as a
     * {@link #fastPass}.
     */
    public static void fastAnswer(int tick, String question, String line) {
        synchronized (LOCK) {
            lastTick = tick;
            fastAnswers++;
            line("fast answer q=" + clean(question, 24) + " line=\"" + clean(line, 120) + "\"");
        }
    }

    /**
     * A line that was not a fact question and went to the brain.
     *
     * <p>This is the half that keeps the fast path honest. Without it, a matcher that grew too greedy
     * would look like an improvement: every line answered, nothing waiting on a model, and no way to
     * see the conversation that stopped happening.
     */
    public static void fastPass(int tick, String words) {
        synchronized (LOCK) {
            lastTick = tick;
            fastPasses++;
            line("fast pass words=\"" + clean(words, 100) + "\"");
        }
    }

    /** How many questions this session was answered from the game, without a model. */
    public static int fastAnswers() {
        synchronized (LOCK) {
            return fastAnswers;
        }
    }

    /** How many lines this session were not facts and went on to the brain. */
    public static int fastPasses() {
        synchronized (LOCK) {
            return fastPasses;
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
                    + " (model " + fromModel + ", scripted " + fromScript + ", rejected " + fromRejection
                    + ", unanswered " + fromFallback + ")");
            out.add("Plans: " + plansStarted + " started, " + plansCompleted + " completed, " + plansFailed
                    + " failed, " + plansAbandoned + " abandoned, " + plansRefused + " refused; unfinished "
                    + openPlans.size() + " of " + plansStarted + " (his own " + ownStarted() + " started, "
                    + ownCompleted + " completed, " + ownPlans.size() + " still open)");
            out.add("Owner: " + interventions + " intervention(s); " + answers + " answered, worst "
                    + (worstAnswerTicks < 0 ? "-" : worstAnswerTicks + "t") + " (budget " + ANSWER_BUDGET_TICKS
                    + "t), " + answerMisses + " late");
            out.add("Hazards: " + hazardsTried + " attempted, " + hazardsRefused + " refused by the guard");
            out.add("Separation: max " + (maxDistance < 0 ? "-" : Math.round(maxDistance) + " blocks")
                    + " (limit " + separationLimit() + "), " + gapsPastLimit + " gap(s) past it, longest "
                    + longestGapTicks + "t, peak " + (peakGapDistance < 0 ? "-" : peakGapDistance + " blocks")
                    + ", " + distanceSamples + " sample(s)");
            out.add("Preferences: " + preferences + " noted, " + vetoes + " candidate(s) removed for one");
            out.add("Questions: " + fastAnswers + " answered from the game with no model, "
                    + fastPasses + " line(s) went to the brain");
            out.add("Every event is one line: " + (sessionFile() == null ? "(no file)" : sessionFile().toString()));
            return out;
        }
    }

    /** One flat line for a log line or a test's print, so a run's numbers can be pasted somewhere. */
    public static String summary() {
        synchronized (LOCK) {
            return "offered=" + offered + " taken=" + chosen + " waited=" + waits
                    + " model=" + fromModel + " scripted=" + fromScript + " rejected=" + fromRejection
                    + " unanswered=" + fromFallback
                    + " plans=" + plansStarted + "/" + plansCompleted + " done, " + plansFailed + " failed, "
                    + plansAbandoned + " abandoned, " + plansRefused + " refused"
                    + " unfinished=" + openPlans.size() + " own=" + ownStarted() + "/" + ownCompleted
                    + " interventions=" + interventions + " answered=" + answers
                    + " worstAnswer=" + (worstAnswerTicks < 0 ? "-" : worstAnswerTicks + "t")
                    + " hazards=" + hazardsTried + "/" + hazardsRefused + " refused"
                    + " maxDistance=" + (maxDistance < 0 ? "-" : Math.round(maxDistance))
                    + " gaps=" + gapsPastLimit + " preferences=" + preferences + " vetoes=" + vetoes
                    + " fast=" + fastAnswers + " passed=" + fastPasses;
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

    /** Plans that started and have no terminal ending yet: the still-running tail at session end. */
    public static int plansUnfinished() {
        synchronized (LOCK) {
            return openPlans.size();
        }
    }

    /** Plans he started on his own initiative, whether or not they have ended. */
    public static int ownStarted() {
        synchronized (LOCK) {
            return ownPlans.size() + ownEnded;
        }
    }

    /** Of his own starts, the ones the runner completed: the numerator of "does he finish what he begins". */
    public static int ownCompleted() {
        synchronized (LOCK) {
            return ownCompleted;
        }
    }

    /** A model that answered WAIT on purpose, as opposed to one that did not answer at all. */
    public static int fromRejection() {
        synchronized (LOCK) {
            return fromRejection;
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

    /** How many distance samples the recorder took: zero means his tick was not running to take one. */
    public static int distanceSamples() {
        synchronized (LOCK) {
            return distanceSamples;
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

    /** How many corrections the owner typed this session. */
    public static int notes() {
        synchronized (LOCK) {
            return preferences;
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
    // The per-companion view
    // ------------------------------------------------------------------

    /**
     * One companion's own session: what it was offered, what it started, and how that plan ended.
     *
     * <p>This is the second view of the same instrument, not a second instrument. It lives on the body
     * it measures, so a reload starts it at zero — the answer to "how is he doing right now" must not
     * carry numbers from a body that no longer exists. A plan settles only by its own id: a report from
     * a plan that was never the active one here cannot close this companion's project, which is the
     * property {@code AutonomyMetrics} existed for and the reason this view is kept separate from the
     * session counters rather than folded into them.
     *
     * <p>Nothing here writes a {@code [metrics]} line. The session recorder writes one line per event;
     * the companion view is arithmetic over the same events, kept in memory for
     * {@code /cobbie metrics autonomy}. Adding a line per activity counter would turn a five-minute
     * session into a flood without adding a fact the session already records.
     */
    public static final class Companion {

        public enum Activity {
            HUNT, COLLECT, TIDY, GATHER, RETURN, PROTECT, FIGHT, FARM, BUILD, HELP, FIND, INTERACT, TRADE, OTHER;

            public String label() {
                return name().toLowerCase(Locale.ROOT);
            }
        }

        public record ActivityCounts(int offered, int chosen, int started, int completed,
                int failed, int cancelled, int expired) {
            ActivityCounts offer() {
                return new ActivityCounts(offered + 1, chosen, started, completed, failed, cancelled, expired);
            }

            ActivityCounts choose() {
                return new ActivityCounts(offered, chosen + 1, started, completed, failed, cancelled, expired);
            }

            ActivityCounts start() {
                return new ActivityCounts(offered, chosen, started + 1, completed, failed, cancelled, expired);
            }

            ActivityCounts finish(TaskPlan.Status status) {
                return switch (status) {
                    case COMPLETED -> new ActivityCounts(offered, chosen, started, completed + 1, failed, cancelled, expired);
                    case FAILED -> new ActivityCounts(offered, chosen, started, completed, failed + 1, cancelled, expired);
                    case CANCELLED -> new ActivityCounts(offered, chosen, started, completed, failed, cancelled + 1, expired);
                    case EXPIRED -> new ActivityCounts(offered, chosen, started, completed, failed, cancelled, expired + 1);
                    default -> this;
                };
            }
        }

        public record Snapshot(long startedAtMillis, long elapsedMillis, int offerCycles, int nothingOffered,
                int choices, int waits, int rejected, int refusedStarts, int started, int completed, int failed,
                int cancelled, int expired, int ownerInterruptions, long activeMillis,
                Map<Activity, ActivityCounts> activities) {
            public Snapshot {
                EnumMap<Activity, ActivityCounts> copy = new EnumMap<>(Activity.class);
                for (Activity activity : Activity.values()) {
                    copy.put(activity, activities == null ? new ActivityCounts(0, 0, 0, 0, 0, 0, 0)
                            : activities.getOrDefault(activity, new ActivityCounts(0, 0, 0, 0, 0, 0, 0)));
                }
                activities = Collections.unmodifiableMap(copy);
            }

            public double completionRate() {
                return started == 0 ? 0.0 : completed / (double) started;
            }

            public double waitRate() {
                int decisions = choices + waits + rejected;
                return decisions == 0 ? 0.0 : (waits + rejected) / (double) decisions;
            }

            public double ownerInterruptionRate() {
                return started == 0 ? 0.0 : ownerInterruptions / (double) started;
            }

            public double activePresenceRate() {
                return elapsedMillis <= 0 ? 0.0 : activeMillis / (double) elapsedMillis;
            }
        }

        private final long startedAtMillis;
        private final EnumMap<Activity, ActivityCounts> activities = new EnumMap<>(Activity.class);
        private int offerCycles;
        private int nothingOffered;
        private int choices;
        private int waits;
        private int rejected;
        private int refusedStarts;
        private int started;
        private int completed;
        private int failed;
        private int cancelled;
        private int expired;
        private int ownerInterruptions;
        private long activeMillis;
        private long activePlanId;
        private Activity activeActivity;
        private long activeStartedAtMillis;

        public Companion() {
            this(System.currentTimeMillis());
        }

        public Companion(long startedAtMillis) {
            this.startedAtMillis = startedAtMillis;
            for (Activity activity : Activity.values()) {
                activities.put(activity, new ActivityCounts(0, 0, 0, 0, 0, 0, 0));
            }
        }

        public static Activity classify(Opportunity opportunity) {
            if (opportunity == null) return Activity.OTHER;
            return switch (opportunity.kind()) {
                case RETURN -> Activity.RETURN;
                case PROTECT -> Activity.PROTECT;
                case FIGHT -> Activity.FIGHT;
                case FARM -> Activity.FARM;
                case BUILD -> Activity.BUILD;
                case HELP -> Activity.HELP;
                case FIND -> Activity.FIND;
                case INTERACT -> Activity.INTERACT;
                case TRADE -> Activity.TRADE;
                case MINE -> opportunity.request().startsWith("clearing the rubble") ? Activity.TIDY : Activity.GATHER;
                case REPLENISH -> opportunity.steps().stream()
                        .anyMatch(step -> ActionVocabulary.ATTACK.equals(step.action())) ? Activity.HUNT : Activity.COLLECT;
                default -> Activity.OTHER;
            };
        }

        public void offered(Shortlist shortlist, long nowMillis) {
            if (shortlist == null || shortlist.isEmpty()) return;
            offerCycles++;
            for (Opportunity opportunity : shortlist.items()) {
                Activity activity = classify(opportunity);
                activities.put(activity, activities.get(activity).offer());
            }
        }

        public void nothingOffered(long nowMillis) {
            nothingOffered++;
        }

        public void chosen(Opportunity opportunity, long nowMillis) {
            choices++;
            Activity activity = classify(opportunity);
            activities.put(activity, activities.get(activity).choose());
        }

        public void waited(OpportunitySelector.Origin origin, long nowMillis) {
            if (origin == OpportunitySelector.Origin.MODEL_REJECTED) waits++;
            else rejected++;
        }

        public void refusedStart(long nowMillis) {
            refusedStarts++;
        }

        public void started(long planId, Activity activity, long nowMillis) {
            if (planId <= 0 || activePlanId != 0) return;
            activePlanId = planId;
            activeActivity = activity == null ? Activity.OTHER : activity;
            activeStartedAtMillis = nowMillis;
            started++;
            activities.put(activeActivity, activities.get(activeActivity).start());
        }

        public void settled(long planId, TaskPlan.Status status, long nowMillis) {
            finish(planId, status, nowMillis, false);
        }

        public void ownerInterrupted(long planId, long nowMillis) {
            finish(planId, TaskPlan.Status.CANCELLED, nowMillis, true);
        }

        public Snapshot snapshot(long nowMillis) {
            long inFlight = activePlanId == 0 ? 0L : Math.max(0L, nowMillis - activeStartedAtMillis);
            return new Snapshot(startedAtMillis, Math.max(0L, nowMillis - startedAtMillis), offerCycles,
                    nothingOffered, choices, waits, rejected, refusedStarts, started, completed, failed, cancelled,
                    expired, ownerInterruptions, activeMillis + inFlight, activities);
        }

        private void finish(long planId, TaskPlan.Status status, long nowMillis, boolean ownerInterrupted) {
            if (planId <= 0 || planId != activePlanId || status == null) return;
            if (status != TaskPlan.Status.COMPLETED && status != TaskPlan.Status.FAILED
                    && status != TaskPlan.Status.CANCELLED && status != TaskPlan.Status.EXPIRED) return;
            activeMillis += Math.max(0L, nowMillis - activeStartedAtMillis);
            Activity activity = activeActivity;
            activePlanId = 0;
            activeActivity = null;
            activeStartedAtMillis = 0L;
            activities.put(activity, activities.get(activity).finish(status));
            switch (status) {
                case COMPLETED -> completed++;
                case FAILED -> failed++;
                case CANCELLED -> cancelled++;
                case EXPIRED -> expired++;
                default -> {
                }
            }
            if (ownerInterrupted) ownerInterruptions++;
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
