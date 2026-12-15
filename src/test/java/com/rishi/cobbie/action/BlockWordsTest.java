package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Owner words for a block kind, matched against the game's own block ids without a table. */
class BlockWordsTest {

	@Test
	void logsAndWoodMeanAnyLog() {
		assertTrue(BlockWords.isLogKind("logs"));
		assertTrue(BlockWords.isLogKind("wood"));
		assertTrue(BlockWords.matches("logs", "oak_log", true));
		assertTrue(BlockWords.matches("wood", "oak_log", true));
		assertTrue(BlockWords.matches("oak logs", "oak_log", true));
		assertFalse(BlockWords.matches("wood", "oak_planks", false));
	}

	@Test
	void namedBlocksMatchTheirOwnIds() {
		assertTrue(BlockWords.matches("stone", "stone", false));
		assertTrue(BlockWords.matches("oak log", "oak_log", false));
		assertTrue(BlockWords.matches("iron ore", "iron_ore", false));
		assertTrue(BlockWords.matches("iron ore", "deepslate_iron_ore", false));
		assertFalse(BlockWords.matches("oak log", "oak_planks", false));
		assertFalse(BlockWords.matches("diamond", "stone", false));
	}

	@Test
	void anUnknownKindMatchesNothing() {
		assertFalse(BlockWords.matches("hole", "stone", false));
		assertFalse(BlockWords.matches("unobtainium", "oak_log", true));
		assertFalse(BlockWords.matches("", "oak_log", true));
		assertFalse(BlockWords.matches("logs", "oak_log", false));
	}
}
