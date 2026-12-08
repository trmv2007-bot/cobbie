package com.rishi.cobbie.movement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sneaking — when the body goes low, and which reason it says.
 *
 * <p>No world here: the three conditions are read off the world by the entity and handed in, so the
 * truth table is pinned without a running game. The safety of the pose is not in this class at all — it
 * is the game's edge rule, proved in {@code CobbieSneakTest} in a real world with a real drop.
 */
class SneakingTest {

	private static Sneaking.Situation situation(boolean owner, boolean drop, boolean hazard) {
		return new Sneaking.Situation(owner, drop, hazard);
	}

	@Test
	void nothingHoldsAndHeWalksNormally() {
		Sneaking.Decision decision = Sneaking.decide(situation(false, false, false));

		assertFalse(decision.sneak());
		assertNull(decision.why());
		assertEquals(Sneaking.Decision.NO, decision);
	}

	@Test
	void aLethalDropAheadIsEnough() {
		Sneaking.Decision decision = Sneaking.decide(situation(false, true, false));

		assertTrue(decision.sneak());
		assertEquals(Sneaking.Why.DROP, decision.why());
	}

	@Test
	void aHazardBesideIsEnough() {
		Sneaking.Decision decision = Sneaking.decide(situation(false, false, true));

		assertTrue(decision.sneak());
		assertEquals(Sneaking.Why.HAZARD, decision.why());
	}

	@Test
	void theOwnersWordIsEnough() {
		Sneaking.Decision decision = Sneaking.decide(situation(true, false, false));

		assertTrue(decision.sneak());
		assertEquals(Sneaking.Why.OWNER, decision.why());
	}

	@Test
	void theReasonReportedIsTheStrongestOneHolding() {
		// All three at once: the instruction is what a person would say, and it is what he says.
		assertEquals(Sneaking.Why.OWNER, Sneaking.decide(situation(true, true, true)).why());
		// Without the instruction the hazard outranks the drop: it is the square he would land in.
		assertEquals(Sneaking.Why.HAZARD, Sneaking.decide(situation(false, true, true)).why());
	}
}
