package com.rishi.cobbie.presence;

import com.rishi.cobbie.presence.SeparationReturn.Step;
import com.rishi.cobbie.presence.SeparationReturn.Work;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The separation limit as a rule: one line, one episode, and a return with an end.
 *
 * <p>Each case pins one half of the boundary the entity relies on: the line is said once and never per
 * tick, the three things that outrank coming back (a fight, fire, a retreat) suspend it without opening
 * an episode, an owner's plan is finished first, an unloaded owner chunk withholds the words, the
 * comparison is the recorder's strict {@code >}, and a return that reaches the owner ends the episode
 * silently so the next drift may speak once more.
 */
class SeparationReturnTest {

	private static final int LIMIT = 24;

	private static Step tick(SeparationReturn state, double distance, long tick) {
		return state.onTick(distance, LIMIT, true, null, Work.NONE, tick);
	}

	@Test
	void insideTheLimitNothingIsOwed() {
		SeparationReturn state = new SeparationReturn();
		for (long t = 0; t < 200; t++) {
			assertEquals(Step.NEAR, tick(state, 12.0, t), "tick " + t);
			assertFalse(state.open());
			assertFalse(state.dueAttempt(t), "an aim is never due when no return is owed");
		}
	}

	@Test
	void theLineIsSaidOnceForOneEpisode() {
		SeparationReturn state = new SeparationReturn();
		assertEquals(Step.SPEAK, tick(state, 30.0, 100));
		assertTrue(state.open());
		for (long t = 101; t < 400; t++) {
			assertEquals(Step.RETURN, tick(state, 30.0, t), "tick " + t);
		}
	}

	@Test
	void comingBackEndsTheEpisodeAndALaterDriftMaySpeakAgain() {
		SeparationReturn state = new SeparationReturn();
		assertEquals(Step.SPEAK, tick(state, 30.0, 0));
		assertEquals(Step.RETURN, tick(state, 30.0, 10));

		assertEquals(Step.NEAR, tick(state, 20.0, 20), "inside the limit the return is over");
		assertFalse(state.open());

		assertEquals(Step.SPEAK, tick(state, 31.0, 30), "a new drift is a new episode and gets its one line");
		assertEquals(Step.RETURN, tick(state, 31.0, 31));
	}

	@Test
	void anUrgentThingSuspendsTheReturnWithoutSpeaking() {
		SeparationReturn state = new SeparationReturn();
		assertEquals(Step.SUSPENDED,
				state.onTick(40.0, LIMIT, true, "a threat", Work.OWN_CHOICE, 0),
				"a fight, fire or retreat outranks coming back, and a plan he chose is not dropped for it");
		assertFalse(state.open(), "a suspended tick does not open an episode, so he may still say why later");

		assertEquals(Step.SPEAK, tick(state, 40.0, 5), "the threat cleared and he is still far: now he says it");

		assertEquals(Step.SUSPENDED,
				state.onTick(40.0, LIMIT, true, "on fire", Work.NONE, 6), "the line is not repeated behind it");
		assertEquals(Step.RETURN, tick(state, 40.0, 7), "and the episode is still the same one");
	}

	@Test
	void anOwnerOrderIsFinishedBeforeHeComesBack() {
		SeparationReturn state = new SeparationReturn();
		assertEquals(Step.HOLDING,
				state.onTick(35.0, LIMIT, true, null, Work.OWNER_ORDER, 0),
				"a plan the owner gave is not interrupted by distance");
		assertFalse(state.open(), "and he does not tell them he is coming back while he is still doing it");

		assertEquals(Step.SPEAK, tick(state, 35.0, 10), "the order is done and he is still far: now it is a return");
	}

	@Test
	void noLoadedOwnerChunkWithholdsTheLine() {
		SeparationReturn state = new SeparationReturn();
		assertEquals(Step.BLIND,
				state.onTick(80.0, LIMIT, false, null, Work.NONE, 0),
				"nothing is said when there is no world to walk into");
		assertFalse(state.open());

		assertEquals(Step.SPEAK, tick(state, 80.0, 1), "the chunk loaded: the return is possible and owes its line");

		assertEquals(Step.BLIND,
				state.onTick(80.0, LIMIT, false, null, Work.NONE, 2),
				"the episode that already spoke is not reopened by an unloaded chunk");
		assertEquals(Step.RETURN, tick(state, 80.0, 3), "and the line is not said a second time");
	}

	@Test
	void theComparisonIsTheRecordersStrictGreaterThan() {
		SeparationReturn state = new SeparationReturn();
		assertEquals(Step.NEAR, tick(state, LIMIT, 0), "exactly at the limit is not past it");
		assertEquals(Step.NEAR, tick(state, LIMIT - 0.001, 1));
		assertEquals(Step.SPEAK, tick(state, LIMIT + 0.001, 2));
	}

	@Test
	void aFreshAimIsDueOnTheSpeakTickAndThenEveryQuietRetry() {
		SeparationReturn state = new SeparationReturn();
		assertEquals(Step.SPEAK, tick(state, 40.0, 1_000));
		assertTrue(state.dueAttempt(1_000), "the line is the start of the walk, so the first aim is due with it");
		assertFalse(state.dueAttempt(1_001));
		assertFalse(state.dueAttempt(1_000 + SeparationReturn.QUIET_RETRY_TICKS - 1));
		assertTrue(state.dueAttempt(1_000 + SeparationReturn.QUIET_RETRY_TICKS));
		assertFalse(state.dueAttempt(1_001 + SeparationReturn.QUIET_RETRY_TICKS));
		assertTrue(state.dueAttempt(1_000 + 2 * SeparationReturn.QUIET_RETRY_TICKS));
	}

	@Test
	void aLimitChangeAppliesOnTheNextTick() {
		SeparationReturn state = new SeparationReturn();
		assertEquals(Step.NEAR, state.onTick(30.0, 40, true, null, Work.NONE, 0),
				"a wider configured limit means he is not separated");
		assertEquals(Step.SPEAK, state.onTick(30.0, 24, true, null, Work.NONE, 1),
				"the limit was narrowed and the recorder would call this a separation, so he does too");
	}
}
