package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The owner's word for a thing, matched against the game's names without a table in between.
 *
 * <p>Every case here is a sentence a person actually says — "bring me iron", "the planks", "some coal" —
 * against the ids the game really has. The point of the file is the two directions of failure: a word that
 * names nothing must not invent an item, and a word that could name two things must ask rather than pick.
 */
class ItemWordsTest {

	@Test
	void aNameIsItsOwnStrongestMatch() {
		assertEquals("minecraft:stone",
				ItemWords.resolve("stone", List.of("minecraft:stone", "minecraft:cobblestone", "minecraft:stone_bricks"))
						.id());
		assertEquals("minecraft:iron_ingot", ItemWords.resolve("iron_ingot", List.of("minecraft:iron_ingot")).id());
		assertEquals("minecraft:iron_ingot",
				ItemWords.resolve("minecraft:iron_ingot", List.of("minecraft:iron_ingot")).id());
		assertEquals("minecraft:oak_planks",
				ItemWords.resolve("oak planks", List.of("minecraft:oak_planks")).id());
	}

	@Test
	void aPluralIsTheSameThing() {
		assertEquals("minecraft:iron_ingot",
				ItemWords.resolve("iron ingots", List.of("minecraft:iron_ingot")).id());
		assertEquals("minecraft:oak_log", ItemWords.resolve("oak logs", List.of("minecraft:oak_log")).id());
		assertEquals("minecraft:oak_planks", ItemWords.resolve("planks", List.of("minecraft:oak_planks")).id());
	}

	@Test
	void oneKnownIronThingMakesIronUnambiguous() {
		// "iron" is not an id. It is a word inside several ids, and it is an answer only when one of
		// them is in front of him — which is what the chest, the bag and the notes decide.
		assertEquals("minecraft:iron_ingot",
				ItemWords.resolve("iron", List.of("minecraft:iron_ingot")).id());
		assertEquals("minecraft:diamond",
				ItemWords.resolve("diamonds", List.of("minecraft:diamond", "minecraft:cobblestone")).id());
	}

	@Test
	void twoEquallyGoodAnswersAreAQuestionNotAPick() {
		ItemWords.Result iron = ItemWords.resolve("iron",
				List.of("minecraft:iron_ingot", "minecraft:raw_iron"));
		assertFalse(iron.ok());
		assertTrue(iron.ambiguous());
		assertEquals(List.of("minecraft:iron_ingot", "minecraft:raw_iron"), iron.candidates());

		ItemWords.Result planks = ItemWords.resolve("planks",
				List.of("minecraft:oak_planks", "minecraft:spruce_planks"));
		assertTrue(planks.ambiguous(), "two kinds of planks is a question");
	}

	@Test
	void aWordInsideANameStillFindsItWhenItIsTheOnlyOne() {
		assertEquals("minecraft:cobblestone", ItemWords.resolve("cobble", List.of("minecraft:cobblestone")).id());
	}

	@Test
	void nothingMatchesNothing() {
		ItemWords.Result none = ItemWords.resolve("unobtainium", List.of("minecraft:stone"));
		assertFalse(none.ok());
		assertFalse(none.ambiguous());
		assertTrue(none.candidates().isEmpty());
		assertFalse(ItemWords.resolve("", List.of("minecraft:stone")).ok());
		assertFalse(ItemWords.resolve("stone", List.of()).ok());
	}

	@Test
	void theStrongestRuleWins() {
		// "stone" is also inside "cobblestone" and "stone_bricks"; the exact id still wins, and no
		// ambiguity is reported for the weaker matches underneath it.
		ItemWords.Result stone = ItemWords.resolve("stone",
				List.of("minecraft:stone", "minecraft:cobblestone", "minecraft:stone_bricks"));
		assertEquals("minecraft:stone", stone.id());
		assertFalse(stone.ambiguous());
	}

	@Test
	void aRememberedFactNamesTheThingsInIt() {
		List<String> known = List.of("minecraft:iron_ingot", "minecraft:cobblestone", "minecraft:torch");
		assertEquals(List.of("minecraft:iron_ingot", "minecraft:cobblestone"),
				ItemWords.idsNamedIn("holds 30 iron_ingot, 5 cobblestone and 2 more", known));
		assertEquals(List.of("minecraft:iron_ingot"), ItemWords.idsNamedIn("holds 30 iron_ingot", known));
		assertTrue(ItemWords.idsNamedIn("holds nothing", known).isEmpty());
		assertTrue(ItemWords.idsNamedIn(null, known).isEmpty());
	}

	@Test
	void theWordIsWrittenTheWayAPersonWroteIt() {
		assertEquals("iron_ingot", ItemWords.normalise("  Iron Ingot! "));
		assertEquals("oak_planks", ItemWords.normalise("oak planks"));
		assertEquals("iron_ingot", ItemWords.normalise("minecraft:iron_ingot"));
		assertEquals("", ItemWords.normalise(null));
	}

	@Test
	void aNameCanBeSaidWithTheGamesWords() {
		assertEquals("iron_ingot", ItemWords.path("minecraft:iron_ingot"));
		assertEquals("iron_ingot", ItemWords.path("IRON_INGOT"));
		assertEquals("ingot", ItemWords.singular("ingots"));
		assertEquals("glass", ItemWords.singular("glass"), "a word ending in ss keeps it");
	}
}
