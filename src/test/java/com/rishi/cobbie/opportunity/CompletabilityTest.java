package com.rishi.cobbie.opportunity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The second question the assessor asks: not "can this start" but "can this finish".
 *
 * <p>RIS-247 was a `find` card that started beside the owner and was cancelled by the companion's own
 * 24-block return rule 120-140 ticks later, eight times in one measured day. The numbers below are the
 * ones that made it impossible: with the shipped {@code exploration_radius} of 48, the nearest square
 * the old wander could pick was 26.4 blocks from the owner, past the 24-block line every time.
 *
 * <p>Each case pins one boundary: the walk budget shrinks as the owner gets further away, the
 * separation guard refuses a step exactly on the line, and the two rules that outrank the return are
 * exempt because their own rule suspends it.
 */
class CompletabilityTest {

	private static final int SEPARATION = 24;
	private static final int NAVIGATION = 24;
	private static final int EXPLORATION = 48;
	private static final int STEPS = 6;
	private static final int TIMEOUT_TICKS = 180 * 20;

	@Test
	void aWanderBesideTheOwnerStaysInsideTheLimit() {
		assertEquals(23, Completability.findRadius(SEPARATION, NAVIGATION, EXPLORATION, 0.0),
				"the separation guard leaves 23, not 24, so the strict > never fires");
	}

	@Test
	void theWalkBudgetShrinksAsTheOwnerGetsFurtherAway() {
		assertEquals(23, Completability.findRadius(SEPARATION, NAVIGATION, EXPLORATION, 10.0),
				"the separation line is still the smaller budget at ten blocks");
		assertEquals(22, Completability.findRadius(SEPARATION, NAVIGATION, EXPLORATION, 26.0),
				"the wander range wins once the owner is far: 48 - 26 = 22");
		assertEquals(8, Completability.findRadius(SEPARATION, NAVIGATION, EXPLORATION, 40.0),
				"eight blocks is the floor a wander can still use");
		assertEquals(-1, Completability.findRadius(SEPARATION, NAVIGATION, EXPLORATION, 41.0),
				"under eight blocks of room is no errand at all");
	}

	@Test
	void navigationAndExplorationAreReadTheWayTheWalkVerbReadsThem() {
		assertEquals(23, Completability.findRadius(24, 8, 24, 0.0),
				"the wider of navigation and exploration is 24, less the guard");
	}

	@Test
	void aLimitTooSmallForAnErrandOffersNoWander() {
		assertEquals(-1, Completability.findRadius(4, NAVIGATION, EXPLORATION, 0.0),
				"a 4-block limit leaves 3 blocks: nowhere the verb will go");
	}

	@Test
	void theRunnerAndTheOwnerAreBothInTheSameAnswer() {
		assertTrue(Completability.fits(Opportunity.Kind.MINE, 3, 75, 22.0, STEPS, TIMEOUT_TICKS, SEPARATION));
		assertFalse(Completability.fits(Opportunity.Kind.MINE, 3, 75, 24.0, STEPS, TIMEOUT_TICKS, SEPARATION),
				"a step at exactly the limit is one tick from the strict >");
		assertFalse(Completability.fits(Opportunity.Kind.FIND, 3, 75, 23.5, STEPS, TIMEOUT_TICKS, SEPARATION),
				"the body's half-block offset is why the guard exists");
	}

	@Test
	void moreStepsThanTheRunnerAcceptsIsNotAJobThatCanFinish() {
		assertFalse(Completability.fits(Opportunity.Kind.BUILD, 7, 100, 2.0, 6, TIMEOUT_TICKS, SEPARATION),
				"the runner drops the seventh step, so the card as offered cannot complete");
		assertTrue(Completability.fits(Opportunity.Kind.BUILD, 6, 100, 2.0, 6, TIMEOUT_TICKS, SEPARATION));
	}

	@Test
	void aPlanThatOutlivesItsOwnDeadlineIsNotOffered() {
		assertFalse(Completability.fits(Opportunity.Kind.FIND, 2, 400, 20.0, STEPS, 399, SEPARATION));
		assertTrue(Completability.fits(Opportunity.Kind.FIND, 2, 400, 20.0, STEPS, 400, SEPARATION));
	}

	@Test
	void theThreeCardsWhoseOwnRuleOutranksSeparationAreExempt() {
		for (Opportunity.Kind kind : new Opportunity.Kind[] {
				Opportunity.Kind.RETURN, Opportunity.Kind.PROTECT, Opportunity.Kind.FIGHT}) {
			assertTrue(Completability.fits(kind, 2, 100, 40.0, STEPS, TIMEOUT_TICKS, SEPARATION),
					kind.label() + " is governed by its own rule, not by the return");
		}
	}

	@Test
	void noOwnerInTheLevelLeavesNothingToMeasure() {
		assertTrue(Completability.fits(Opportunity.Kind.FIND, 2, 400, -1.0, STEPS, TIMEOUT_TICKS, SEPARATION),
				"a negative reach means there was no owner to compare against, not that it failed");
	}

	@Test
	void everyFamilyButTheExemptThreeObeysTheLine() {
		for (Opportunity.Kind kind : new Opportunity.Kind[] {
				Opportunity.Kind.FIND, Opportunity.Kind.MINE, Opportunity.Kind.BUILD,
				Opportunity.Kind.REPLENISH, Opportunity.Kind.FARM, Opportunity.Kind.HELP}) {
			assertFalse(Completability.fits(kind, 2, 100, SEPARATION, STEPS, TIMEOUT_TICKS, SEPARATION),
					kind.label() + " must be refused at the line");
		}
	}
}
