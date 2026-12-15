package com.rishi.cobbie.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The one line an order gets when no step could be made from it names what he could not understand. */
class OwnerReplyLineTest {

	@Test
	void theFailureLineNamesTheWordsItCouldNotUnderstandAndNotARephraseDemand() {
		String line = CobbieBrain.unresolvedOrderLine("mine some logs for me");
		assertTrue(line.contains("mine some logs for me"), line);
		assertTrue(line.contains("couldn't understand"), line);
		assertFalse(line.contains("different words"), line);
		assertFalse(line.contains("turn that into a step"), line);
	}

	@Test
	void anEmptyOrderStillGetsOneHonestSentence() {
		String line = CobbieBrain.unresolvedOrderLine("  ");
		assertTrue(line.contains("couldn't understand"), line);
		assertFalse(line.contains("different words"), line);
	}
}
