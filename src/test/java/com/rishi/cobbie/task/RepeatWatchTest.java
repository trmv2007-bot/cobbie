package com.rishi.cobbie.task;

import com.rishi.cobbie.action.ActionEvidence;
import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionOutcome;
import com.rishi.cobbie.action.ActionVocabulary;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The repeat detector: what it counts, what the window means, and what ends a streak.
 *
 * <p>Every case here is arithmetic over a clock the test owns, because the whole point of the guard is
 * that three identical failing attempts are a loop and two are not — a property that cannot be seen by
 * waiting, only by placing the timestamps.
 */
class RepeatWatchTest {

	/**
	 * Epoch milliseconds, not a small counter: the first build of the guard left its window start at 0,
	 * which a clock in the hundreds cannot tell from a real start and a wall clock can.
	 */
	private static final long BASE = 1_700_000_000_000L;

	private static ActionIntent at(String verb, String target, int x, int y, int z) {
		return new ActionIntent(verb, target, x, y, z, "");
	}

	@Test
	void theThirdStartOfAFailingStepIsTheOneThatStops() {
		RepeatWatch watch = new RepeatWatch();
		String key = RepeatWatch.key(at(ActionVocabulary.MINE, "minecraft:stone", 5, 64, 5));

		assertNull(watch.start(key, 1_000), "the first attempt is not a repeat");
		watch.settled(key, false, 1_100);
		assertNull(watch.start(key, 2_000), "the second attempt is a retry, not yet a loop");
		watch.settled(key, false, 2_100);
		RepeatWatch.Streak streak = watch.start(key, 3_000);

		assertNotNull(streak, "the third start of the same failing step must be refused");
		assertEquals(3, streak.attempts());
		assertEquals(0, watch.starts(key), "a trip ends the streak, so the owner's next order gets a fresh count");
	}

	@Test
	void twoFailuresNeverStop() {
		RepeatWatch watch = new RepeatWatch();
		String key = RepeatWatch.key(at(ActionVocabulary.WALK_TO, "", 9, 64, 9));
		watch.start(key, BASE + 0);
		watch.settled(key, false, BASE + 10);
		assertNull(watch.start(key, BASE + 20));
		watch.settled(key, false, BASE + 30);
		assertEquals(2, watch.starts(key));
	}

	@Test
	void aStartOutsideTheWindowBeginsAFreshCount() {
		RepeatWatch watch = new RepeatWatch();
		String key = RepeatWatch.key(at(ActionVocabulary.MINE, "stone", 1, 64, 1));
		watch.start(key, BASE + 0);
		watch.settled(key, false, BASE + 10);
		// Two starts more than the window apart from the first: neither is part of that run.
		assertNull(watch.start(key, BASE + RepeatWatch.WINDOW_MILLIS + 1));
		watch.settled(key, false, BASE + RepeatWatch.WINDOW_MILLIS + 2);
		assertNull(watch.start(key, BASE + RepeatWatch.WINDOW_MILLIS + 3));
		watch.settled(key, false, BASE + RepeatWatch.WINDOW_MILLIS + 4);
		assertNull(watch.start(key, BASE + 2 * RepeatWatch.WINDOW_MILLIS + 5),
				"each start is its own run once the window has passed");
	}

	@Test
	void theWindowIsMeasuredFromTheFirstStartOfTheRun() {
		RepeatWatch watch = new RepeatWatch();
		String key = RepeatWatch.key(at(ActionVocabulary.PLACE, "dirt", 2, 64, 2));
		watch.start(key, BASE + 0);
		watch.settled(key, false, BASE + 1);
		watch.start(key, BASE + RepeatWatch.WINDOW_MILLIS - 1);
		watch.settled(key, false, BASE + RepeatWatch.WINDOW_MILLIS);
		// The third start is inside the window measured from the first, so it trips.
		assertNotNull(watch.start(key, BASE + RepeatWatch.WINDOW_MILLIS - 1));
	}

	@Test
	void aDifferentTargetStartsItsOwnCount() {
		RepeatWatch watch = new RepeatWatch();
		String a = RepeatWatch.key(at(ActionVocabulary.MINE, "stone", 1, 64, 1));
		String b = RepeatWatch.key(at(ActionVocabulary.MINE, "stone", 2, 64, 1));

		watch.start(a, BASE + 0);
		watch.settled(a, false, BASE + 10);
		watch.start(a, BASE + 20);
		watch.settled(a, false, BASE + 30);

		assertNull(watch.start(b, BASE + 40), "another block is another target, not a repeat of the first");
		watch.settled(b, false, BASE + 50);
		assertEquals(1, watch.starts(b));
		assertEquals(2, watch.starts(a), "the other target's failure did not advance this one's count");
		assertNull(watch.start(b, BASE + 60));
		watch.settled(b, false, BASE + 70);
		assertNotNull(watch.start(a, BASE + 80), "three failures at the same block still stop him");
		assertEquals(0, watch.starts(a), "and the trip clears the count for the owner's next order");
	}

	@Test
	void aDifferentVerbOnTheSamePlaceIsADifferentAction() {
		RepeatWatch watch = new RepeatWatch();
		String mine = RepeatWatch.key(at(ActionVocabulary.MINE, "", 3, 64, 3));
		String place = RepeatWatch.key(at(ActionVocabulary.PLACE, "dirt", 3, 64, 3));
		assertTrue(!mine.equals(place));
	}

	@Test
	void aSuccessEndsTheStreak() {
		RepeatWatch watch = new RepeatWatch();
		String key = RepeatWatch.key(at(ActionVocabulary.MINE, "stone", 4, 64, 4));
		watch.start(key, BASE + 0);
		watch.settled(key, false, BASE + 10);
		watch.start(key, BASE + 20);
		watch.settled(key, true, BASE + 30);      // it worked this time
		assertEquals(0, watch.starts(key));
		assertNull(watch.start(key, BASE + 40));
		watch.settled(key, false, BASE + 50);
		assertNull(watch.start(key, BASE + 60), "a streak counts from the first attempt after the success");
	}

	@Test
	void theSameStepIsTheSameStepWhateverTheCase() {
		RepeatWatch watch = new RepeatWatch();
		String loud = RepeatWatch.key(at("MINE", " Stone ", 5, 64, 5));
		String quiet = RepeatWatch.key(at("mine", "stone", 5, 64, 5));
		assertEquals(quiet, loud);
		watch.start(loud, BASE + 0);
		watch.settled(loud, false, BASE + 10);
		watch.start(quiet, BASE + 20);
		watch.settled(quiet, false, BASE + 30);
		assertNotNull(watch.start(loud, BASE + 40));
	}

	// ================= through the runner =================

	/** A world where the named verb always fails and everything else works. */
	private static final class Broken implements TaskRunner.Executor {
		final List<ActionIntent> begun = new ArrayList<>();
		final Deque<ActionOutcome> script = new ArrayDeque<>();

		@Override
		public ActionOutcome begin(ActionIntent intent) {
			begun.add(intent);
			return script.isEmpty() ? ActionOutcome.fail(intent.action(), "there is nothing there to " + intent.action())
					: script.poll();
		}

		@Override
		public ActionOutcome poll() {
			return script.isEmpty() ? null : script.poll();
		}

		@Override
		public void interrupt() {
		}
	}

	@Test
	void theRunnerStopsAPlanThatKeepsStartingTheSameFailingStep() {
		Broken exec = new Broken();
		long[] now = {BASE};
		TaskRunner runner = new TaskRunner(exec, 6, 1, 60_000, () -> now[0]);
		List<ActionIntent> stuck = new ArrayList<>();
		runner.setListener(new TaskRunner.Listener() {
			@Override
			public void onStuck(ActionIntent intent, int attempts) {
				stuck.add(intent);
			}
		});

		ActionIntent mine = at(ActionVocabulary.MINE, "minecraft:stone", 7, 64, 7);
		assertNull(runner.start("dig that stone out", List.of(mine, mine, mine)));

		// Each attempt advances the test clock a little, so all three starts are inside the window.
		runner.tick(now[0]++);
		while (runner.hasActiveTask()) runner.tick(now[0]++);

		assertEquals(TaskPlan.Status.FAILED, runner.plan().status());
		assertTrue(runner.plan().abortReason().contains("i'm stuck"),
				"the abort reason is the line the body says: " + runner.plan().abortReason());
		assertTrue(runner.plan().abortReason().contains("minecraft:stone"));
		assertEquals(1, stuck.size(), "the listener hears it once per stop");
		assertEquals(2, exec.begun.size(),
				"the third start is refused rather than spent: attempted " + exec.begun.size());
	}

	@Test
	void aPlanThatStopsOnRepeatStillFinishesNormallyWhenTheStepWorks() {
		// The same step three times, all succeeding: no stop, because a repeat that works is progress.
		Broken exec = new Broken();
		exec.script.add(ActionOutcome.ok(ActionVocabulary.MINE, "broken it",
				ActionEvidence.world("the block at 7 64 7 is now air")));
		exec.script.add(ActionOutcome.ok(ActionVocabulary.MINE, "broken it",
				ActionEvidence.world("the block at 7 64 7 is now air")));
		exec.script.add(ActionOutcome.ok(ActionVocabulary.MINE, "broken it",
				ActionEvidence.world("the block at 7 64 7 is now air")));
		long[] now = {BASE};
		TaskRunner runner = new TaskRunner(exec, 6, 1, 60_000, () -> now[0]);
		ActionIntent mine = at(ActionVocabulary.MINE, "minecraft:stone", 7, 64, 7);
		assertNull(runner.start("dig that stone out", List.of(mine, mine, mine)));
		runner.tick(now[0]++);
		while (runner.hasActiveTask() && now[0] < 100) runner.tick(now[0]++);
		assertEquals(TaskPlan.Status.COMPLETED, runner.plan().status(),
				"a guard that stopped working repeats would stop every job: " + runner.plan().report());
	}
}
