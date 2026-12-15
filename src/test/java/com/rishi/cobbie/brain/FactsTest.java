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

		// World knowledge the game cannot answer from where he stands: a village is somewhere else, and
		// finding one is a search the mod does not perform. The possessive is what keeps it out.
		assertNull(Facts.kind("where is the closest village"));
		assertNull(Facts.kind("where is the village"));
		// A duration is a different question from the clock he can read.
		assertNull(Facts.kind("how much time do we have"));
		assertNull(Facts.kind("what time do you go to bed"));
		assertNull(Facts.kind("is it time to go"));
		// A ranking or an opinion about biomes is the model's; the one he stands in is his.
		assertNull(Facts.kind("what is the best biome"));
		assertNull(Facts.kind("which biome should we build in"));
		assertNull(Facts.kind("what biome did we pass"));
		// Nothing alive named, so "what is that" is about something only the asker can see.
		assertNull(Facts.kind("what is that noise"));
		assertNull(Facts.kind("what is this place"));
		assertNull(Facts.kind("do you like mobs"));
		assertNull(Facts.kind("are there mobs"));
		assertNull(Facts.kind("kill that zombie"));
		assertNull(Facts.kind("what mobs can you kill"));
		assertNull(Facts.kind("is lava dangerous"));
		// An order about a container is still an order.
		assertNull(Facts.kind("put the wood in the chest"));
		// A statement about himself is not a question about the bar.
		assertNull(Facts.kind("my health is low"));
		assertNull(Facts.kind("what do you see up there, go grab it"));
		// The asker's business is not his to read out as his own.
		assertNull(Facts.kind("where am i going"));

		// The wiki was already deterministic and stays where it is.
		assertNull(Facts.kind("look up obsidian"));
		assertNull(Facts.kind("search for how to make a pickaxe"));
	}

	@Test
	void theWorldClockAndTheSkyAreAnsweredFromTheWorld() {
		assertEquals(Facts.Kind.TIME, Facts.kind("what time is it"));
		assertEquals(Facts.Kind.TIME, Facts.kind("what time is it now"));
		assertEquals(Facts.Kind.TIME, Facts.kind("what time of day is it"));
		assertEquals(Facts.Kind.TIME, Facts.kind("whats the time"));
		assertEquals(Facts.Kind.TIME, Facts.kind("time"));
		assertEquals(Facts.Kind.TIME, Facts.kind("is it night"));
		assertEquals(Facts.Kind.TIME, Facts.kind("is it night time"));
		assertEquals(Facts.Kind.TIME, Facts.kind("is it day"));
		assertEquals(Facts.Kind.TIME, Facts.kind("are we at night"));
	}

	@Test
	void theBiomeHeIsStandingInIsAQuestionAboutThisPlace() {
		assertEquals(Facts.Kind.BIOME, Facts.kind("what biome is this"));
		assertEquals(Facts.Kind.BIOME, Facts.kind("whats this biome"));
		assertEquals(Facts.Kind.BIOME, Facts.kind("what is this biome"));
		assertEquals(Facts.Kind.BIOME, Facts.kind("which biome is this"));
		assertEquals(Facts.Kind.BIOME, Facts.kind("what biome are we in"));
		assertEquals(Facts.Kind.BIOME, Facts.kind("what biome am i in"));
		assertEquals(Facts.Kind.BIOME, Facts.kind("what biome are you in"));
		assertEquals(Facts.Kind.BIOME, Facts.kind("biome"));
	}

	@Test
	void creaturesAndLavaAreReadFromTheWorldAroundHim() {
		assertEquals(Facts.Kind.MOBS, Facts.kind("are there mobs near"));
		assertEquals(Facts.Kind.MOBS, Facts.kind("any mobs nearby"));
		assertEquals(Facts.Kind.MOBS, Facts.kind("what mobs are around"));
		assertEquals(Facts.Kind.MOBS, Facts.kind("do you see any monsters"));
		assertEquals(Facts.Kind.MOBS, Facts.kind("is anything hostile nearby"));
		assertEquals(Facts.Kind.MOBS, Facts.kind("is it dangerous around here"));

		assertEquals(Facts.Kind.THAT, Facts.kind("what is that"));
		assertEquals(Facts.Kind.THAT, Facts.kind("whats that"));
		assertEquals(Facts.Kind.THAT, Facts.kind("what is this"));
		assertEquals(Facts.Kind.THAT, Facts.kind("what is that thing"));
		assertEquals(Facts.Kind.THAT, Facts.kind("what is that over there"));

		assertEquals(Facts.Kind.LAVA, Facts.kind("is there lava near"));
		assertEquals(Facts.Kind.LAVA, Facts.kind("any lava around here"));
		assertEquals(Facts.Kind.LAVA, Facts.kind("lava"));
		assertEquals(Facts.Kind.LAVA, Facts.kind("how far is the lava"));
	}

	@Test
	void theLocationOfANamedThingIsAQuestionTheMemoryCanAnswer() {
		assertEquals(Facts.Kind.STORED, Facts.kind("where is my chest"));
		assertEquals(Facts.Kind.STORED, Facts.kind("where are my chests"));
		assertEquals(Facts.Kind.STORED, Facts.kind("where is my furnace"));
		assertEquals(Facts.Kind.STORED, Facts.kind("where did you put the wood"));
		assertEquals(Facts.Kind.STORED, Facts.kind("where have you put my iron"));
		assertEquals(Facts.Kind.STORED, Facts.kind("where did you leave the coal"));

		// The noun is the thing, not the sentence: "where did you put the wood" names the wood.
		assertEquals(java.util.List.of("wood"), Facts.storedNouns("where did you put the wood"));
		assertEquals(java.util.List.of("chest"), Facts.storedNouns("where is my chest"));
		assertEquals(java.util.List.of("iron"), Facts.storedNouns("where did you leave my iron"));
		assertEquals(java.util.List.of(), Facts.storedNouns("where are you"));
	}

	@Test
	void theAskersOwnSquareAndBarAreAnsweredAboutTheAsker() {
		assertEquals(Facts.Kind.WHEREAMI, Facts.kind("where am i"));
		assertEquals(Facts.Kind.WHEREAMI, Facts.kind("where am i at"));
		assertEquals(Facts.Kind.WHEREAMI, Facts.kind("what are my coords"));
		assertEquals(Facts.Kind.WHEREAMI, Facts.kind("my position"));

		assertEquals(Facts.Kind.MYHEALTH, Facts.kind("how many hearts"));
		assertEquals(Facts.Kind.MYHEALTH, Facts.kind("how many hearts do i have"));
		assertEquals(Facts.Kind.MYHEALTH, Facts.kind("how much health do i have"));
		assertEquals(Facts.Kind.MYHEALTH, Facts.kind("my health"));
		assertEquals(Facts.Kind.MYHEALTH, Facts.kind("am i hurt"));

		// The same words with "you" in them stay his, not the asker's.
		assertEquals(Facts.Kind.HEALTH, Facts.kind("how many hearts do you have"));
		assertEquals(Facts.Kind.HEALTH, Facts.kind("how is your health"));
		assertEquals(Facts.Kind.POSITION, Facts.kind("where are you"));
	}

	/**
	 * The 0.142.0 phrasing probe, as a table: every line the release note lists in either half, with
	 * the count asserted so a shape cannot be quietly dropped from it.
	 */
	@Test
	void thePhrasingTable() {
		Object[][] takes = {
				{"what time is it", Facts.Kind.TIME},
				{"what's the time", Facts.Kind.TIME},
				{"is it night", Facts.Kind.TIME},
				{"is it day", Facts.Kind.TIME},
				{"what biome is this", Facts.Kind.BIOME},
				{"what biome are we in", Facts.Kind.BIOME},
				{"are there mobs near", Facts.Kind.MOBS},
				{"any mobs nearby", Facts.Kind.MOBS},
				{"is anything hostile nearby", Facts.Kind.MOBS},
				{"what is that", Facts.Kind.THAT},
				{"what is this", Facts.Kind.THAT},
				{"is there lava near", Facts.Kind.LAVA},
				{"any lava around", Facts.Kind.LAVA},
				{"where is the lava", Facts.Kind.LAVA},
				{"where is my chest", Facts.Kind.STORED},
				{"where did you put the wood", Facts.Kind.STORED},
				{"where did you leave my iron", Facts.Kind.STORED},
				{"where am i", Facts.Kind.WHEREAMI},
				{"what are my coords", Facts.Kind.WHEREAMI},
				{"how many hearts", Facts.Kind.MYHEALTH},
				{"how much health do i have", Facts.Kind.MYHEALTH},
		};
		Object[] leaves = {
				"where is the closest village",
				"where is the village",
				"what time do you go to bed",
				"how much time do we have",
				"is it time to go",
				"what is the best biome",
				"which biome should we build in",
				"what biome did we pass",
				"are there mobs",
				"are there mobs in the nether",
				"do you like mobs",
				"kill that zombie",
				"what is that noise",
				"what is this place",
				"is lava dangerous",
				"put the wood in the chest",
				"where is my stuff",
				"my health is low",
				"where am i going",
		};
		assertEquals(40, takes.length + leaves.length, "the table is 40 phrasings");
		for (Object[] take : takes) {
			assertEquals(take[1], Facts.kind((String) take[0]), "the table says this is a fact: " + take[0]);
		}
		for (Object leave : leaves) {
			assertNull(Facts.kind((String) leave), "the table says this goes to the brain: " + leave);
		}
	}

	@Test
	void aParagraphIsNotAFactQuestion() {
		assertNull(Facts.kind("so i was thinking about what we should do next and i reckon we "
				+ "should probably head over to the village before it gets dark tonight"));
		assertNull(Facts.kind(""));
		assertNull(Facts.kind("   "));
		assertNull(Facts.kind(null));
	}

	@Test
	void aShortLookIsAnOrderAndALongSentenceIsAQuestion() {
		// "scan for lava" is the scan verb's: it runs as one step of a plan whose evidence is the
		// scan's own count. The bound is the imperatives' own few-word one.
		assertNull(Facts.kind("scan around for lava"));
		assertNull(Facts.kind("scan for caves"));
		assertNull(Facts.kind("survey the ground"));
		// A sentence that happens to open with the word is still a question — and this is the sentence
		// the whole cave answer was built for.
		assertEquals(Facts.Kind.CAVE, Facts.kind("scan the location and tell me if u find any caves"));
		// The questions the scan now answers keep their shapes.
		assertEquals(Facts.Kind.ORE, Facts.kind("is there any iron ore near"));
		assertEquals(Facts.Kind.CAVE, Facts.kind("are there caves here"));
	}

	@Test
	void anOreQuestionAsksAboutTheOreItNamed() {
		assertNull(Facts.kind("scan for iron ore"));
		assertEquals("ore", Facts.oreWords("is there any ore nearby"));
		assertEquals("diamond ore", Facts.oreWords("any diamonds around"));
		assertEquals("iron ore", Facts.oreWords("is there any iron near"));
		assertEquals("coal ore", Facts.oreWords("is there coal here"));
		assertEquals("ancient debris", Facts.oreWords("any netherite here"));
	}

}
