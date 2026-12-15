package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a scan asks for, in the owner's words: the groups, and the one creature a name resolves to. */
class EntityWordsTest {

	@Test
	void anyCreatureIsAnyCreature() {
		assertTrue(EntityWords.any("mobs"));
		assertTrue(EntityWords.any("any mob"));
		assertTrue(EntityWords.any("creatures"));
		assertTrue(EntityWords.any("the animals"));
		assertFalse(EntityWords.any("cows"));
		assertFalse(EntityWords.any(""));
	}

	@Test
	void theOnesThatWouldHurtMeAreTheHostileOnes() {
		assertTrue(EntityWords.hostile("hostile"));
		assertTrue(EntityWords.hostile("the hostile ones"));
		assertTrue(EntityWords.hostile("monsters"));
		assertTrue(EntityWords.hostile("hostile mobs"));
		assertFalse(EntityWords.hostile("cows"));
		assertFalse(EntityWords.hostile("mobs"));
	}

	@Test
	void anamedCreatureResolvesThroughTheSameRulesAsItems() {
		List<String> ids = List.of("cow", "mooshroom", "zombie", "zombie_villager", "husk");
		assertEquals("cow", EntityWords.named("cow", ids));
		assertEquals("cow", EntityWords.named("cows", ids));
		assertEquals("husk", EntityWords.named("the husk", ids));
		assertEquals("zombie_villager", EntityWords.named("zombie villager", ids));
		// A group word is not a name, even when a mob is called something like it.
		assertNull(EntityWords.named("mobs", ids));
		assertNull(EntityWords.named("unobtainium", ids));
	}
}
