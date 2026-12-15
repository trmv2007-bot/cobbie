package com.rishi.cobbie.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Which questions the fast path takes, and — more of the test than the rest of it — which it refuses.
 *
 * <p>The four questions here are the ones a real session actually typed, verbatim, including "what do
 * u have?" with the "u". They cost a model call, a prompt and a plan, and came back as "i couldn't turn
 * that into a step".
 *
 * <p>The refusals are the load-bearing half. A matcher that grew by one loose phrase would answer a
 * conversation with a health bar, and nothing in the log would look wrong: every line answered, nothing
 * waiting on a model. So every case in {@link #generalConversationIsLeftToTheBrain()} is a line a player
 * says to a friend, and every one of them must come back null.
 */
class FactsTest {

	@Test
	void theFourQuestionsFromTheLogAreAnsweredFromTheGame() {
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("what do u have?"));
		assertEquals(Facts.Kind.POSITION, Facts.kind("where are you?"));
		assertEquals(Facts.Kind.DOING, Facts.kind("what are you doing?"));
		assertEquals(Facts.Kind.DISTANCE, Facts.kind("how far are you?"));
	}

	@Test
	void theShippedVocabularyIsTheSameQuestion() {
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("what do you have"));
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("what have you got"));
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("what have u got"));
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("inventory"));
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("bag"));
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("what are you carrying"));
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("whats in your bag"));
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("what are you holding"));

		assertEquals(Facts.Kind.POSITION, Facts.kind("where r u"));
		assertEquals(Facts.Kind.POSITION, Facts.kind("where you at"));
		assertEquals(Facts.Kind.POSITION, Facts.kind("what are your coords"));
		assertEquals(Facts.Kind.POSITION, Facts.kind("coords"));
		assertEquals(Facts.Kind.POSITION, Facts.kind("where do you stand"));

		assertEquals(Facts.Kind.DISTANCE, Facts.kind("how far r u"));
		assertEquals(Facts.Kind.DISTANCE, Facts.kind("how far away are you"));
		assertEquals(Facts.Kind.DISTANCE, Facts.kind("how many blocks away"));
		assertEquals(Facts.Kind.DISTANCE, Facts.kind("distance?"));
		assertEquals(Facts.Kind.DISTANCE, Facts.kind("what is the distance"));

		assertEquals(Facts.Kind.DOING, Facts.kind("what are u doing"));
		assertEquals(Facts.Kind.DOING, Facts.kind("what you doing"));
		assertEquals(Facts.Kind.DOING, Facts.kind("what are you up to"));
		assertEquals(Facts.Kind.DOING, Facts.kind("what are you working on"));
		assertEquals(Facts.Kind.DOING, Facts.kind("what did you do"));

		assertEquals(Facts.Kind.HEALTH, Facts.kind("how are you feeling"));
		assertEquals(Facts.Kind.HEALTH, Facts.kind("how is your health"));
		assertEquals(Facts.Kind.HEALTH, Facts.kind("are you hungry"));
		assertEquals(Facts.Kind.HEALTH, Facts.kind("hp"));
		assertEquals(Facts.Kind.HEALTH, Facts.kind("how many hearts do you have"));
		// The bag shape is inside this one; health wins because the question names health.
		assertEquals(Facts.Kind.HEALTH, Facts.kind("how much health do u have"));
	}

	@Test
	void theAddressWordAndTheCountBothSurvive() {
		assertEquals(Facts.Kind.INVENTORY, Facts.kind("cobbie what do u have"));
		assertEquals(Facts.Kind.POSITION, Facts.kind("hey cobbie, where are you"));
		assertEquals(Facts.Kind.DISTANCE, Facts.kind("cobbie how far are you, buddy"));
	}

	@Test
	void whatIsAroundHimIsAQuestionAboutTheWorld() {
		assertEquals(Facts.Kind.SURROUNDINGS, Facts.kind("what do you see"));
		assertEquals(Facts.Kind.SURROUNDINGS, Facts.kind("what can you see"));
		assertEquals(Facts.Kind.SURROUNDINGS, Facts.kind("whats around you"));
		assertEquals(Facts.Kind.SURROUNDINGS, Facts.kind("look around"));
		assertEquals(Facts.Kind.SURROUNDINGS, Facts.kind("whats around"));

		assertEquals(Facts.Kind.ORE, Facts.kind("is there any ore nearby"));
		assertEquals(Facts.Kind.ORE, Facts.kind("any diamonds nearby"));
		assertEquals(Facts.Kind.ORE, Facts.kind("do you see any iron"));
		assertEquals(Facts.Kind.ORE, Facts.kind("ore"));

		assertEquals(Facts.Kind.WATER, Facts.kind("is there water near you"));
		assertEquals(Facts.Kind.WATER, Facts.kind("any water around here"));

		assertEquals(Facts.Kind.CAVE, Facts.kind("is there a cave nearby"));
		assertEquals(Facts.Kind.CAVE, Facts.kind("any caves around"));
		// The cave question from the real session, verbatim.
		assertEquals(Facts.Kind.CAVE, Facts.kind("scan the location and tell me if u find any caves"));
	}

	@Test
	void aNounQuestionKeepsTheNounEvenWhenItAlsoAsksHowFar() {
		// "how far is that water" wants the water's distance, not his own.
		assertEquals(Facts.Kind.WATER, Facts.kind("how far is the water"));
		assertEquals(Facts.Kind.ORE, Facts.kind("how far is the ore"));
	}

	@Test
	void generalConversationIsLeftToTheBrain() {
		// Every one of these is something a person says to a friend. None of them is a fact he holds.
		assertNull(Facts.kind("hello there, say something friendly"));
		assertNull(Facts.kind("do you want to play a game"));
		assertNull(Facts.kind("how are you"));
		assertNull(Facts.kind("what is your name"));
		assertNull(Facts.kind("tell me a story about a cave"));
		assertNull(Facts.kind("what is the best way to find diamonds"));

		// An order is not a question, even when it contains the noun a fact answer would use.
		assertNull(Facts.kind("cobbie mine that ore"));
		assertNull(Facts.kind("cobbie go find me some water"));
		assertNull(Facts.kind("bring me 16 iron"));
		assertNull(Facts.kind("get me out of here"));
		assertNull(Facts.kind("come here"));
		assertNull(Facts.kind("wave bruh"));
		assertNull(Facts.kind("drop your stone"));

		// A question about what he is about to do belongs to him, not to a readout.
		assertNull(Facts.kind("where are you going"));
		assertNull(Facts.kind("how far can you go"));
		// A distance is a fact about the two of them; a distance to somewhere else is not his to know.
		assertNull(Facts.kind("how far is the village"));

		// Deliberate gaps, named in RELEASE-0.141.0.md: the world clock, the world's knowledge, and a
		// question with no "you" in it.
		assertNull(Facts.kind("what time is it"));
		assertNull(Facts.kind("is it night"));
		assertNull(Facts.kind("where is the closest village"));
		assertNull(Facts.kind("what biome is this"));
		assertNull(Facts.kind("where am i"));
		assertNull(Facts.kind("how many hearts"));
		assertNull(Facts.kind("any mobs nearby"));
		assertNull(Facts.kind("what do you see up there, go grab it"));

		// The wiki was already deterministic and stays where it is.
		assertNull(Facts.kind("look up obsidian"));
		assertNull(Facts.kind("search for how to make a pickaxe"));
	}

	@Test
	void aParagraphIsNotAFactQuestion() {
		assertNull(Facts.kind("so i was thinking about what we should do next and i reckon we "
				+ "should probably head over to the village before it gets dark tonight"));
		assertNull(Facts.kind(""));
		assertNull(Facts.kind("   "));
		assertNull(Facts.kind(null));
	}
}
