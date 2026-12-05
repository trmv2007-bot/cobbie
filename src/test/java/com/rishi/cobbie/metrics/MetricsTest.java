package com.rishi.cobbie.metrics;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The recorder's arithmetic, without a game.
 *
 * <p>Every number here is one a person will read in {@code /cobbie metrics} or in
 * {@code metrics/README.md}'s thresholds, so the interesting cases are the ones where a plausible
 * reading of an event would be the wrong one: a WAIT counted as a choice, a rejection counted as a
 * model answer, a gap past the limit that never closes, an instruction answered twice.
 */
class MetricsTest {

    /** The published limit, pinned so the recorder's arithmetic does not read a config file. */
    private static final int LIMIT = 24;

    @BeforeEach
    void fresh() {
        Metrics.reset();
        Metrics.pinSeparationLimit(LIMIT);
    }

    @AfterEach
    void quiet() {
        Metrics.reset();
        Metrics.setFileForTesting(null);
    }

    @Test
    void aWaitIsNotAChoice() {
        Metrics.noteOpportunity("op-1(mine) op-2(build)", null, "model_rejected", "nothing worth it");
        Metrics.noteOpportunity("op-1(mine)", "op-1", "model", "");
        assertEquals(1, Metrics.chosen());
        assertEquals(1, Metrics.fromModel());
        assertTrue(Metrics.report().stream().anyMatch(l -> l.contains("1 taken and 1 waited")),
                Metrics.report().toString());
    }

    @Test
    void aFailedRequestIsCountedApartFromTheModel() {
        Metrics.noteOpportunity("op-1(mine)", null, "fallback_rejected", "the choice request failed");
        Metrics.noteOpportunity("op-1(mine)", null, "model_rejected", "not worth it");
        Metrics.noteOpportunity("op-1(mine)", "op-1", "model", "");
        assertEquals(1, Metrics.fromFallback(), "only the failed request is unanswered");
        assertEquals(1, Metrics.fromRejection(), "a deliberate WAIT is an answer, not a missing one");
        assertEquals(1, Metrics.fromModel());
        assertEquals(1, Metrics.chosen());
    }

    @Test
    void anInstructionIsAnsweredOnceAndTheFirstOneCounts() {
        Metrics.intervention("order: get me wood", 100);
        Metrics.answered(104, "started walk-to");
        Metrics.answered(140, "started mine");
        assertEquals(1, Metrics.answers());
        assertEquals(4, Metrics.worstAnswerTicks());
    }

    @Test
    void anAnswerPastTheBudgetIsMarkedLate() {
        Metrics.intervention("stay", 0);
        Metrics.answered(Metrics.ANSWER_BUDGET_TICKS + 5, "started stay");
        assertEquals(Metrics.ANSWER_BUDGET_TICKS + 5, Metrics.worstAnswerTicks());
        assertTrue(Metrics.report().stream().anyMatch(l -> l.contains("1 late")),
                "a late answer has to be visible in the totals: " + Metrics.report());
    }

    @Test
    void anAnswerWithNothingWaitingIsNotCounted() {
        Metrics.answered(50, "started mine");
        assertEquals(0, Metrics.answers());
    }

    @Test
    void aGapPastTheLimitIsOneEventWithADuration() {
        // Sampled every SAMPLE_TICKS ticks: five samples past the limit then back inside it.
        for (int i = 0; i <= 5; i++) {
            Metrics.distance(1000 + i * Metrics.SAMPLE_TICKS, LIMIT + 10);
        }
        assertEquals(0, Metrics.gapsPastLimit(), "the gap is still open, so it is not finished");
        Metrics.distance(1000 + 6 * Metrics.SAMPLE_TICKS, 3);
        assertEquals(1, Metrics.gapsPastLimit());
        assertEquals(6 * Metrics.SAMPLE_TICKS, longestGapInReport(),
                "the gap runs from the first sample past the limit to the first one back inside it");
        assertEquals(LIMIT + 10, Metrics.maxDistance(), 0.001);
    }

    @Test
    void aGapStillOpenWhenTheSessionEndsIsNotCountedAsClosed() {
        Metrics.distance(500, LIMIT + 4);
        Metrics.distance(520, LIMIT + 4);
        assertEquals(0, Metrics.gapsPastLimit());
        assertTrue(Metrics.summary().contains("gaps=0"), Metrics.summary());
    }

    @Test
    void theSeparationLimitIsTheConfiguredOneNotAConstant() {
        Metrics.pinSeparationLimit(40);
        Metrics.distance(100, 39);
        Metrics.distance(200, 41);
        Metrics.distance(220, 5);
        assertEquals(1, Metrics.gapsPastLimit(), "41 blocks is past a 40-block limit");
        assertEquals(41, Metrics.maxDistance(), 0.001);
        assertTrue(Metrics.report().stream().anyMatch(l -> l.contains("(limit 40)")),
                "the report must name the limit in force: " + Metrics.report());
    }

    @Test
    void distanceIsSampledRatherThanReadEveryTick() {
        for (int i = 0; i < Metrics.SAMPLE_TICKS; i++) {
            Metrics.distance(i, 1);
        }
        Metrics.distance(Metrics.SAMPLE_TICKS, 2);
        // Tick 0 samples, ticks 1..19 do not, tick 20 samples again: two readings for twenty calls.
        assertTrue(Metrics.report().stream().anyMatch(l -> l.contains("2 sample(s)")),
                "twenty ticks of readings should be two samples: " + Metrics.report());
    }

    @Test
    void plansAreCountedByTheirEnding() {
        Metrics.planStarted("mine", 3);
        Metrics.planEnded("mine", "COMPLETED", "completed - mine: 3/3 steps done");
        Metrics.planEnded("mine", "FAILED", "failed - mine: 0/3");
        Metrics.planEnded("mine", "CANCELLED", "cancelled - mine");
        Metrics.planEnded("mine", "EXPIRED", "expired - mine");
        Metrics.planRefused("sell my diamonds", "I do not know how");
        assertEquals(1, Metrics.plansCompleted());
        assertEquals(1, Metrics.plansRefused());
        assertTrue(Metrics.report().stream().anyMatch(l -> l.contains("1 started, 1 completed, 1 failed,"
                + " 2 abandoned, 1 refused")), Metrics.report().toString());
    }

    @Test
    void aStartedPlanThatNeverEndedIsTheUnfinishedNumber() {
        Metrics.planStarted(7, "mine", 3);
        Metrics.ownInitiative(7);
        Metrics.planStarted(8, "build", 2);
        Metrics.planEnded(7, "mine", "COMPLETED", "done");
        assertEquals(1, Metrics.plansUnfinished(), "plan 8 started and never ended");
        assertEquals(1, Metrics.ownStarted());
        assertEquals(1, Metrics.ownCompleted());
        assertTrue(Metrics.report().stream().anyMatch(l -> l.contains("unfinished 1 of 2")),
                Metrics.report().toString());
        Metrics.planEnded(8, "build", "CANCELLED", "dropped it");
        assertEquals(0, Metrics.plansUnfinished());
    }

    @Test
    void anOwnersPlanIsNotHisOwnUnfinishedWork() {
        Metrics.planStarted(11, "get me wood", 2);
        Metrics.planEnded(11, "get me wood", "CANCELLED", "stop");
        assertEquals(0, Metrics.ownStarted(), "the owner asked for it, so its ending is not charged to him");
        assertEquals(0, Metrics.ownCompleted());
    }

    @Test
    void oneLinePerEvent() {
        Metrics.setFileForTesting(null);
        int before = Metrics.lines().size();
        Metrics.intervention("follow", 10);
        Metrics.hazard("FIRE", "I will not set that alight 3 blocks from you");
        Metrics.veto("mine (never mine oak_log)");
        assertEquals(before + 3, Metrics.lines().size());
        List<String> lines = Metrics.lines();
        assertTrue(lines.get(lines.size() - 1).startsWith("[metrics] t="), lines.toString());
    }

    @Test
    void theTotalsNameEveryCountTheBriefAsksFor() {
        Metrics.reset();
        Metrics.noteOpportunity("op-1(mine)", "op-1", "model", "");
        Metrics.planStarted("mine", 3);
        Metrics.planEnded("mine", "COMPLETED", "done");
        Metrics.intervention("order: wood", 10);
        Metrics.answered(11, "started mine");
        Metrics.hazard("TNT", "I will not prime that TNT 3 blocks from you");
        Metrics.distance(100, 5);
        Metrics.preference("never mine oak_log");
        Metrics.veto("mine (never mine oak_log)");
        String all = String.join(" | ", Metrics.report());
        for (String needed : List.of("decision", "Plans", "Owner", "Hazards", "Separation", "Preferences")) {
            assertTrue(all.contains(needed), "the totals are missing " + needed + ": " + all);
        }
    }

    private static int longestGapInReport() {
        for (String line : Metrics.lines()) {
            int at = line.indexOf("gap end length=");
            if (at < 0) continue;
            String rest = line.substring(at + "gap end length=".length());
            int space = rest.indexOf(' ');
            return Integer.parseInt(space < 0 ? rest : rest.substring(0, space));
        }
        return -1;
    }
}
