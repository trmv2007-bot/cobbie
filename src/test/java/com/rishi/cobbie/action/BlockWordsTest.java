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

	@Test
	void aTagTheGameHasIsTheCollectiveNameForAKind() {
		// "iron ore" is #minecraft:iron_ores and "flowers" is #minecraft:flowers: the scan does not keep
		// a list of what a word covers, it asks the registry which tag the owner named.
		assertTrue(BlockWords.Ask.of("iron ore").namesTag("iron_ores"));
		assertTrue(BlockWords.Ask.of("ores").namesTag("ores"));
		assertTrue(BlockWords.Ask.of("logs").namesTag("logs"));
		assertTrue(BlockWords.Ask.of("flowers").namesTag("flowers"));
		// A named kind is not the group, and a word does not claim a tag it only resembles.
		assertFalse(BlockWords.Ask.of("oak log").namesTag("logs"));
		assertFalse(BlockWords.Ask.of("stone").namesTag("stone_bricks"));
		assertFalse(BlockWords.Ask.of("").namesTag("logs"));
	}

	@Test
	void aBlockInTheNamedTagIsTheThingAskedFor() {
		// The tag is what makes "flowers" mean dandelions: no registry path contains the word.
		BlockWords.Ask flowers = BlockWords.Ask.of("flowers");
		assertTrue(flowers.matches("dandelion", false, true));
		assertFalse(flowers.matches("dandelion", false, false));
		// Without a tag the words still match the block's own name, fillers and plurals taken out.
		BlockWords.Ask iron = BlockWords.Ask.of("the iron ores");
		assertTrue(iron.matches("deepslate_iron_ore", false, false));
		assertFalse(iron.matches("iron_block", false, false));
		// "logs" is the log rule first: any log, whichever kind of tree.
		assertTrue(BlockWords.Ask.of("wood").matches("birch_log", true, false));
		assertFalse(BlockWords.Ask.of("wood").matches("birch_planks", false, false));
	}

}
