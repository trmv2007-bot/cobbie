package com.rishi.cobbie.movement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AutoJump — the truth table behind "he jumps a step".
 *
 * <p>The conditions are the game's own from {@code LocalPlayer.canAutoJump}, plus the two a body that is
 * not a player's needs: the step has to be one a jump can take, and he has to be blocked by it. Each row
 * below is one of those conditions failing on its own, which is what makes the rule readable rather than
 * a pile of {@code &&}.
 */
class AutoJumpTest {

	/** Every condition holding: switched on, walking, on the ground, a one-block step ahead. */
	private static AutoJump.State ready() {
		return new AutoJump.State(true, false, true, false, false, true, true);
	}

	private static boolean wanted(AutoJump.State state) {
		return AutoJump.wanted(state);
	}

	@Test
	void aBlockedOneBlockStepWhileWalkingJumps() {
		assertTrue(wanted(ready()));
	}

	@Test
	void switchedOffNeverJumps() {
		AutoJump.State state = new AutoJump.State(false, false, true, false, false, true, true);
		assertFalse(wanted(state));
	}

	@Test
	void aSneakOutranksIt() {
		// The game's own gate: canAutoJump refuses while the body is staying on the ground surface.
		AutoJump.State state = new AutoJump.State(true, true, true, false, false, true, true);
		assertFalse(wanted(state));
	}

	@Test
	void nothingJumpsInTheAir() {
		AutoJump.State state = new AutoJump.State(true, false, false, false, false, true, true);
		assertFalse(wanted(state));
	}

	@Test
	void nothingJumpsWhileRiding() {
		AutoJump.State state = new AutoJump.State(true, false, true, true, false, true, true);
		assertFalse(wanted(state));
	}

	@Test
	void nothingJumpsInWater() {
		AutoJump.State state = new AutoJump.State(true, false, true, false, true, true, true);
		assertFalse(wanted(state));
	}

	@Test
	void standingStillDoesNotJump() {
		AutoJump.State state = new AutoJump.State(true, false, true, false, false, false, true);
		assertFalse(wanted(state));
	}

	@Test
	void aWallIsNotAStep() {
		AutoJump.State state = new AutoJump.State(true, false, true, false, false, true, false);
		assertFalse(wanted(state));
	}
}
