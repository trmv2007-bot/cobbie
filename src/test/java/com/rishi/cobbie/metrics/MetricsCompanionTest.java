package com.rishi.cobbie.metrics;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import com.rishi.cobbie.opportunity.Shortlist;
import com.rishi.cobbie.task.TaskPlan;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The per-companion view's arithmetic: the counters that used to live in {@code AutonomyMetrics}.
 *
 * <p>Same cases, same numbers, one owner. The view is now {@link Metrics.Companion}; what used to be a
 * second recorder is a second view of the instrument whose session counters {@code MetricsTest} covers.
 */
class MetricsCompanionTest {

    private static ActionIntent step(String action, int x) {
        return new ActionIntent(action, "", x, 64, 0, "");
    }

    private static Opportunity opportunity(Opportunity.Kind kind, String request, String action, int x) {
        return new Opportunity(null, kind, "a reason", "a benefit", List.of(), 20,
                Opportunity.Risk.LOW, 0, List.of(), request, List.of(step(action, x)));
    }

    private static Opportunity gather() {
        return opportunity(Opportunity.Kind.MINE, "gathering the oak log nearby", ActionVocabulary.MINE, 1);
    }

    private static Opportunity tidy() {
        return opportunity(Opportunity.Kind.MINE, "clearing the rubble around me", ActionVocabulary.MINE, 2);
    }

    private static Opportunity hunt() {
        return opportunity(Opportunity.Kind.REPLENISH, "hunting the Cow for food", ActionVocabulary.ATTACK, 3);
    }

    private static Opportunity collect() {
        return opportunity(Opportunity.Kind.REPLENISH, "picking up the iron ingot", ActionVocabulary.COLLECT, 4);
    }

    @Test
    void classifiesHuntSeparatelyFromCollectAndTidySeparatelyFromGather() {
        assertEquals(Metrics.Companion.Activity.HUNT, Metrics.Companion.classify(hunt()));
        assertEquals(Metrics.Companion.Activity.COLLECT, Metrics.Companion.classify(collect()));
        assertEquals(Metrics.Companion.Activity.TIDY, Metrics.Companion.classify(tidy()));
        assertEquals(Metrics.Companion.Activity.GATHER, Metrics.Companion.classify(gather()));
        assertEquals(Metrics.Companion.Activity.RETURN,
                Metrics.Companion.classify(opportunity(Opportunity.Kind.RETURN, "coming back",
                        ActionVocabulary.FOLLOW, 5)));
        assertEquals(Metrics.Companion.Activity.OTHER, Metrics.Companion.classify(null));
    }

    @Test
    void countsOffersChoicesWaitsRefusalsAndNothingOffered() {
        Metrics.Companion metrics = new Metrics.Companion(1_000L);
        Shortlist list = Shortlist.assemble(List.of(gather(), hunt(), collect()));
        metrics.offered(list, 1_100L);
        metrics.chosen(list.items().get(0), 1_200L);
        metrics.waited(OpportunitySelector.Origin.MODEL_REJECTED, 1_300L);
        metrics.waited(OpportunitySelector.Origin.FALLBACK_REJECTED, 1_400L);
        metrics.refusedStart(1_500L);
        metrics.nothingOffered(1_600L);

        Metrics.Companion.Snapshot snapshot = metrics.snapshot(1_700L);
        assertEquals(1, snapshot.offerCycles());
        assertEquals(1, snapshot.choices());
        assertEquals(1, snapshot.waits());
        assertEquals(1, snapshot.rejected());
        assertEquals(1, snapshot.refusedStarts());
        assertEquals(1, snapshot.nothingOffered());
        assertEquals(1, snapshot.activities().get(Metrics.Companion.Activity.GATHER).offered());
        assertEquals(1, snapshot.activities().get(Metrics.Companion.Activity.GATHER).chosen());
        assertEquals(1, snapshot.activities().get(Metrics.Companion.Activity.HUNT).offered());
        assertEquals(0, snapshot.activities().get(Metrics.Companion.Activity.HUNT).chosen());
    }

    @Test
    void settlementIsExactlyOnceAndActiveTimeStopsAtTheFirstTerminalReport() {
        Metrics.Companion metrics = new Metrics.Companion(1_000L);
        metrics.started(7L, Metrics.Companion.Activity.GATHER, 2_000L);

        Metrics.Companion.Snapshot running = metrics.snapshot(2_500L);
        assertEquals(1_500L, running.elapsedMillis());
        assertEquals(500L, running.activeMillis());
        assertEquals(1.0 / 3.0, running.activePresenceRate(), 0.000001);

        metrics.settled(7L, TaskPlan.Status.COMPLETED, 3_000L);
        metrics.settled(7L, TaskPlan.Status.COMPLETED, 4_000L);
        Metrics.Companion.Snapshot done = metrics.snapshot(4_000L);
        assertEquals(1, done.started());
        assertEquals(1, done.completed());
        assertEquals(1_000L, done.activeMillis());
        assertEquals(1, done.activities().get(Metrics.Companion.Activity.GATHER).completed());
    }

    @Test
    void ownerInterruptionIsCountedOnceAndLaterSettlementIsIgnored() {
        Metrics.Companion metrics = new Metrics.Companion(0L);
        metrics.started(9L, Metrics.Companion.Activity.HUNT, 100L);
        metrics.ownerInterrupted(9L, 600L);
        metrics.ownerInterrupted(9L, 700L);
        metrics.settled(9L, TaskPlan.Status.CANCELLED, 800L);

        Metrics.Companion.Snapshot snapshot = metrics.snapshot(900L);
        assertEquals(1, snapshot.cancelled());
        assertEquals(1, snapshot.ownerInterruptions());
        assertEquals(500L, snapshot.activeMillis());
        assertEquals(1, snapshot.activities().get(Metrics.Companion.Activity.HUNT).cancelled());
    }

    @Test
    void everyTerminalStatusUpdatesTheMatchingActivityCounter() {
        Metrics.Companion metrics = new Metrics.Companion(0L);
        long id = 1L;
        long now = 100L;
        for (TaskPlan.Status status : List.of(TaskPlan.Status.COMPLETED, TaskPlan.Status.FAILED,
                TaskPlan.Status.CANCELLED, TaskPlan.Status.EXPIRED)) {
            metrics.started(id, Metrics.Companion.Activity.TIDY, now);
            metrics.settled(id, status, now + 10L);
            id++;
            now += 20L;
        }

        Metrics.Companion.Snapshot snapshot = metrics.snapshot(now);
        assertEquals(4, snapshot.started());
        assertEquals(1, snapshot.completed());
        assertEquals(1, snapshot.failed());
        assertEquals(1, snapshot.cancelled());
        assertEquals(1, snapshot.expired());
        Metrics.Companion.ActivityCounts counts = snapshot.activities().get(Metrics.Companion.Activity.TIDY);
        assertEquals(4, counts.started());
        assertEquals(1, counts.completed());
        assertEquals(1, counts.failed());
        assertEquals(1, counts.cancelled());
        assertEquals(1, counts.expired());
    }

    @Test
    void ratesUseDecisionsAndStartsAsTheirDenominators() {
        Metrics.Companion metrics = new Metrics.Companion(0L);
        Shortlist list = Shortlist.assemble(List.of(gather()));
        metrics.offered(list, 10L);
        metrics.chosen(list.items().get(0), 20L);
        metrics.started(1L, Metrics.Companion.Activity.GATHER, 30L);
        metrics.settled(1L, TaskPlan.Status.COMPLETED, 40L);
        metrics.offered(list, 50L);
        metrics.waited(OpportunitySelector.Origin.MODEL_REJECTED, 60L);

        Metrics.Companion.Snapshot snapshot = metrics.snapshot(70L);
        assertEquals(1.0, snapshot.completionRate(), 0.000001);
        assertEquals(0.5, snapshot.waitRate(), 0.000001);
        assertEquals(0.0, snapshot.ownerInterruptionRate(), 0.000001);
    }

    @Test
    void emptySessionRatesAreZeroAndSnapshotActivitiesAreImmutable() {
        Metrics.Companion metrics = new Metrics.Companion(0L);
        Metrics.Companion.Snapshot snapshot = metrics.snapshot(0L);
        assertEquals(0.0, snapshot.completionRate(), 0.000001);
        assertEquals(0.0, snapshot.waitRate(), 0.000001);
        assertEquals(0.0, snapshot.ownerInterruptionRate(), 0.000001);
        assertEquals(0.0, snapshot.activePresenceRate(), 0.000001);
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.activities().put(Metrics.Companion.Activity.HUNT,
                        new Metrics.Companion.ActivityCounts(0, 0, 0, 0, 0, 0, 0)));
    }
}
