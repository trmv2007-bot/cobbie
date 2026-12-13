package com.rishi.cobbie.opportunity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mark a rule-cancelled card leaves, exactly in ticks.
 *
 * <p>RIS-247's other half: the same `find` card was offered eight times and cancelled by the return rule
 * eight times. Bounding the card closes the trap; this memory is what stops any other family repeating
 * the same recall. The cases pin the four things the release note promises: five minutes, one family,
 * the same place within the separation limit, and expiry that does not need a world.
 */
class RuleCooldownsTest {

	private static final int SEPARATION = 24;

	@Test
	void aCancelledFamilyIsWithheldHereForFiveMinutes() {
		RuleCooldowns marks = new RuleCooldowns();
		marks.cancelled(Opportunity.Kind.FIND, 10, -4, 100);
		assertTrue(marks.holds(Opportunity.Kind.FIND, 10, -4, 100, SEPARATION));
		assertTrue(marks.holds(Opportunity.Kind.FIND, 34, -4, 100 + RuleCooldowns.COOLDOWN_TICKS - 1,
				SEPARATION), "the owner may move to the edge of the remembered area and it is still here");
		assertFalse(marks.holds(Opportunity.Kind.FIND, 10, -4, 100 + RuleCooldowns.COOLDOWN_TICKS,
				SEPARATION), "at the cooldown tick the mark is gone");
	}

	@Test
	void aDifferentFamilyIsNotPunishedForTheSameRecall() {
		RuleCooldowns marks = new RuleCooldowns();
		marks.cancelled(Opportunity.Kind.FIND, 0, 0, 0);
		assertFalse(marks.holds(Opportunity.Kind.MINE, 0, 0, 1, SEPARATION));
		assertFalse(marks.holds(Opportunity.Kind.BUILD, 0, 0, 1, SEPARATION));
	}

	@Test
	void anOwnerWhoWalksToANewPlaceMakesItANewSituation() {
		RuleCooldowns marks = new RuleCooldowns();
		marks.cancelled(Opportunity.Kind.FIND, 0, 0, 0);
		assertTrue(marks.holds(Opportunity.Kind.FIND, 24, 0, 10, SEPARATION),
				"exactly on the remembered separation is still the same place");
		assertFalse(marks.holds(Opportunity.Kind.FIND, 25, 0, 10, SEPARATION),
				"one block past it is a new situation, and the card may return");
	}

	@Test
	void aSecondCancellationExtendsTheSameMark() {
		RuleCooldowns marks = new RuleCooldowns();
		marks.cancelled(Opportunity.Kind.FIND, 0, 0, 0);
		marks.cancelled(Opportunity.Kind.FIND, 12, 12, 3000);
		assertEquals(1, marks.size(), "one family, one mark: the map does not grow with recalls");
		assertTrue(marks.holds(Opportunity.Kind.FIND, 12, 12, 3000 + RuleCooldowns.COOLDOWN_TICKS - 1,
				SEPARATION));
	}

	@Test
	void theMemoryIsBoundedByTheFamiliesItKnows() {
		RuleCooldowns marks = new RuleCooldowns();
		for (Opportunity.Kind kind : Opportunity.Kind.values()) {
			marks.cancelled(kind, 1, 2, 10);
		}
		assertEquals(RuleCooldowns.MAX_MARKS, marks.size());
		assertTrue(marks.size() <= Opportunity.Kind.values().length,
				"the families are the whole key space, not a trim loop");
	}

	@Test
	void anExpiredMarkIsDroppedOnRead() {
		RuleCooldowns marks = new RuleCooldowns();
		marks.cancelled(Opportunity.Kind.MINE, 0, 0, 0);
		assertNotNull(marks.mark(Opportunity.Kind.MINE, 10));
		assertNull(marks.mark(Opportunity.Kind.MINE, RuleCooldowns.COOLDOWN_TICKS));
		assertEquals(0, marks.size());
	}

	@Test
	void cancellationWithNoKindIsIgnored() {
		RuleCooldowns marks = new RuleCooldowns();
		marks.cancelled(null, 0, 0, 0);
		assertEquals(0, marks.size());
		assertNull(marks.mark(null, 0));
	}
}
