package com.rishi.cobbie.presence;

import com.rishi.cobbie.presence.FollowSight.Sight;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The out-of-reach boundary: one line, a deadline, and an end.
 *
 * <p>The shape this replaces was a bare {@code return} in the follow loop — nothing asked for, nothing said,
 * retried on a timer forever — for either reason he cannot get to the owner: the chunk is not loaded, or the
 * pathfinder keeps refusing. These pin the four things that shape got wrong, each separately: the line is said
 * once per episode, the wait is bounded, giving up is a state and not a silence, and coming back resumes on the
 * same tick with the right to speak again next time.
 */
class FollowSightTest {

	@Test
	void theLineIsSaidOnceForOneEpisode() {
		FollowSight sight = new FollowSight(200);
		assertEquals(FollowSight.Step.SPEAK, sight.onTick(Sight.UNLOADED, 100));
		// Never SPEAK again inside the same episode, whichever side of the deadline the tick falls on.
		for (long tick = 101; tick < 300; tick++) {
			assertEquals(FollowSight.Step.WAITING, sight.onTick(Sight.UNLOADED, tick), "tick " + tick);
		}
		for (long tick = 300; tick < 500; tick++) {
			assertEquals(FollowSight.Step.GAVE_UP, sight.onTick(Sight.UNLOADED, tick), "tick " + tick);
		}
	}

	@Test
	void theWaitIsBounded() {
		FollowSight sight = new FollowSight(50);
		assertEquals(FollowSight.Step.SPEAK, sight.onTick(Sight.UNLOADED, 0));
		assertEquals(FollowSight.Step.WAITING, sight.onTick(Sight.UNLOADED, 49));
		assertEquals(FollowSight.Step.GAVE_UP, sight.onTick(Sight.UNLOADED, 50));
		assertTrue(sight.gaveUp(), "past the deadline he has stopped trying so hard, and it shows");
	}

	@Test
	void aLoadedChunkResumesFollowingAndClearsTheEpisode() {
		FollowSight sight = new FollowSight(50);
		sight.onTick(Sight.UNLOADED, 0);
		sight.onTick(Sight.UNLOADED, 80);
		assertTrue(sight.gaveUp());

		assertEquals(FollowSight.Step.VISIBLE, sight.onTick(Sight.VISIBLE, 81));
		assertFalse(sight.gaveUp(), "back in reach, he is following again, not given up");
		// Same tick, still following: no lingering wait between the chunk loading and the walk.
		assertEquals(FollowSight.Step.VISIBLE, sight.onTick(Sight.VISIBLE, 82));
	}

	@Test
	void aSecondDisappearanceIsANewEpisodeAndMaySpeakOnceMore() {
		FollowSight sight = new FollowSight(50);
		assertEquals(FollowSight.Step.SPEAK, sight.onTick(Sight.UNLOADED, 0));
		sight.onTick(Sight.VISIBLE, 10);
		assertEquals(FollowSight.Step.SPEAK, sight.onTick(Sight.UNLOADED, 20), "a new episode gets its one line");
		assertEquals(FollowSight.Step.WAITING, sight.onTick(Sight.UNLOADED, 21));
	}

	@Test
	void whileTheOwnerIsVisibleNothingIsSaidAtAll() {
		FollowSight sight = new FollowSight(50);
		for (long tick = 0; tick < 100; tick++) {
			assertEquals(FollowSight.Step.VISIBLE, sight.onTick(Sight.VISIBLE, tick));
		}
		assertFalse(sight.gaveUp());
	}

	/**
	 * The reach half: an owner whose chunk is loaded and a pathfinder that keeps refusing is the same silence,
	 * and gets the same one line and deadline.
	 */
	@Test
	void aRefusedPathIsTheSameEpisodeShape() {
		FollowSight sight = new FollowSight(50);
		assertEquals(FollowSight.Step.SPEAK, sight.onTick(Sight.UNREACHABLE, 0), "one line for a way that is not there");
		for (long tick = 1; tick < 50; tick++) {
			assertEquals(FollowSight.Step.WAITING, sight.onTick(Sight.UNREACHABLE, tick), "tick " + tick);
		}
		assertEquals(FollowSight.Step.GAVE_UP, sight.onTick(Sight.UNREACHABLE, 50));
		// A path found is the end of the episode, the same as a chunk that loaded.
		assertEquals(FollowSight.Step.VISIBLE, sight.onTick(Sight.VISIBLE, 51));
		assertEquals(FollowSight.Step.SPEAK, sight.onTick(Sight.UNREACHABLE, 52), "and a new refusal may speak once");
	}

	/** One episode, one line: a reason that changes mid-episode does not buy a second line. */
	@Test
	void aChangedReasonInsideOneEpisodeStaysSilent() {
		FollowSight sight = new FollowSight(200);
		assertEquals(FollowSight.Step.SPEAK, sight.onTick(Sight.UNLOADED, 0));
		assertEquals(FollowSight.Step.WAITING, sight.onTick(Sight.UNREACHABLE, 1));
		assertEquals(FollowSight.Step.WAITING, sight.onTick(Sight.UNLOADED, 2));
		assertEquals(FollowSight.Step.WAITING, sight.onTick(Sight.UNREACHABLE, 3));
	}
}
