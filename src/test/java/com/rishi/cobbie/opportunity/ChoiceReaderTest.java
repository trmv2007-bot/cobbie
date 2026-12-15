package com.rishi.cobbie.opportunity;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The choice reader's tolerance, measured against the shape a live 550B model actually returned.
 *
 * <p>A strict {@code choice} key turned {@code {"card":"op-1","action":"find","target":"cave
 * resources"}} into a failed decision. That is the mod's parser calling a correct answer wrong. This
 * file pins the shapes it now accepts, and — just as important — the shapes it still refuses, because
 * tolerance about a key name must never become tolerance about which id was offered.
 */
class ChoiceReaderTest {

	private static Opportunity mine(String request, int x) {
		return new Opportunity(null, Opportunity.Kind.MINE, "three logs within reach", "wood", List.of(), 60,
				Opportunity.Risk.LOW, Opportunity.Urgency.LATER, 1, List.of("you speak"), request,
				List.of(new ActionIntent(ActionVocabulary.MINE, "", x, 64, 0, "")));
	}

	private static Opportunity build(int x) {
		return new Opportunity(null, Opportunity.Kind.BUILD, "flat ground beside me", "a marker",
				List.of("cobblestone x3"), 45, Opportunity.Risk.LOW, Opportunity.Urgency.LATER, 1,
				List.of("you speak"), "building a cairn of cobblestone here",
				List.of(new ActionIntent(ActionVocabulary.PLACE, "minecraft:cobblestone", x, 64, 2, "")));
	}

	private static Shortlist two() {
		return Shortlist.assemble(List.of(mine("gathering the oak log nearby", 3), build(6)));
	}

	private static OpportunitySelector.Card card(String id, Opportunity opportunity) {
		return new OpportunitySelector.Card(id, opportunity);
	}

	// ---- the measured shape ----

	@Test
	void theCardKeyIsTheChoice() {
		// The exact reply measured against the live KeyPool gateway on 2026-12-15.
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(),
				"{\"card\": \"op-1\", \"action\": \"find\", \"target\": \"cave resources\"}");

		assertEquals(OpportunitySelector.Origin.MODEL, d.origin(), d.why());
		assertEquals("op-1", d.opportunityId());
	}

	@Test
	void everyMeasuredKeyNamesTheSameCard() {
		for (String key : List.of("choice", "card", "id", "pick", "option")) {
			OpportunitySelector.Decision d = OpportunitySelector.parse(two(),
					"{\"" + key + "\":\"op-2\"}");
			assertEquals("op-2", d.opportunityId(), key + " was not read as the choice: " + d.why());
		}
	}

	@Test
	void anIdEmbeddedInWordsUnderAKeyIsStillThatId() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(),
				"{\"card\":\"I pick op-2\"}");
		assertEquals("op-2", d.opportunityId(), d.why());
	}

	@Test
	void aBareIdInAShortReplyIsAnAnswer() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), "op-2");
		assertEquals("op-2", d.opportunityId(), d.why());
	}

	@Test
	void waitUnderAnyKeyIsARealRejection() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(),
				"{\"choice\":\"WAIT\",\"why\":\"not worth stopping for\"}");
		assertEquals(OpportunitySelector.Origin.MODEL_REJECTED, d.origin());
		assertTrue(d.isWait());
		assertEquals("not worth stopping for", d.why());
	}

	@Test
	void noneIsWaitToo() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), "{\"card\":\"none\"}");
		assertEquals(OpportunitySelector.Origin.MODEL_REJECTED, d.origin());
		assertTrue(d.isWait());
	}

	// ---- the shapes that stay rejected ----

	@Test
	void anIdNobodyOfferedIsAFailure() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), "{\"card\":\"op-9\"}");
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
		assertTrue(d.why().contains("not on the list"), d.why());
	}

	@Test
	void twoIdsInOneShortReplyIsAmbiguousNotAPick() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), "op-1 or op-2, either");
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
		assertTrue(d.why().contains("more than one"), d.why());
	}

	@Test
	void aLongParagraphDoesNotGiveUpAnId() {
		String prose = "I have been thinking about the logs beside us and the cairn I could build, and "
				+ "on balance op-1 seems like the thing to do, though the decision is not obvious to me.";
		assertTrue(prose.length() > 160, "the fixture must be past the short-reply bound");
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), prose);
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
	}

	@Test
	void anArrayIsStillTheWrongShape() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), "[\"op-1\"]");
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
		assertTrue(d.why().contains("array"), d.why());
	}

	@Test
	void aNonStringChoiceIsNotGuessedAt() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), "{\"choice\":[\"op-1\"]}");
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
		assertTrue(d.why().contains("not text"), d.why());
	}

	@Test
	void aBooleanIsNotAnId() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), "{\"choice\":true}");
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
	}

	@Test
	void anAnswerWithNoRecognisedKeyFailsWithTheRawReplyNamed() {
		OpportunitySelector.Decision d = OpportunitySelector.parse(two(), "{\"thought\":\"maybe later\"}");
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
		assertTrue(d.why().contains("no choice"), d.why());
	}

	// ---- the opaque deck ----

	@Test
	void theOpaqueDeckReadsTheCardKey() {
		Shortlist list = two();
		List<OpportunitySelector.Card> cards = List.of(card("c4f2", list.items().get(0)),
				card("h7kq", list.items().get(1)));
		OpportunitySelector.Decision d = OpportunitySelector.parseCards(cards, "{\"card\":\"h7kq\"}");
		assertEquals(OpportunitySelector.Origin.MODEL, d.origin(), d.why());
		assertEquals("op-2", d.opportunityId(), "the label must map to the opportunity it stood for");
	}

	@Test
	void anOpaqueLabelNobodyOfferedFailsClosed() {
		Shortlist list = two();
		List<OpportunitySelector.Card> cards = List.of(card("c4f2", list.items().get(0)));
		OpportunitySelector.Decision d = OpportunitySelector.parseCards(cards, "{\"card\":\"zzzz\"}");
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
		assertTrue(d.why().contains("not on the list"), d.why());
	}

	@Test
	void anOpaqueDeckDoesNotInventAPositionalPick() {
		Shortlist list = two();
		List<OpportunitySelector.Card> cards = List.of(card("c4f2", list.items().get(0)),
				card("h7kq", list.items().get(1)));
		OpportunitySelector.Decision d = OpportunitySelector.parseCards(cards, "{\"choice\":\"the first one\"}");
		assertEquals(OpportunitySelector.Origin.FALLBACK_REJECTED, d.origin());
		assertNotEquals("op-1", d.opportunityId(), "a phrase is not a label");
	}
}
