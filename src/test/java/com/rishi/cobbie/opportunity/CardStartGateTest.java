package com.rishi.cobbie.opportunity;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionOutcome;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.task.TaskRunner;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every card family's first step is the executor's own question, asked before the card is offered.
 *
 * <p>The defect this class exists for has now been found three times at three levels: the {@code find}
 * trap (a card that could start and could not finish), a {@code canStartMining} that asked the break and
 * drop gates but not the walk to the block, and a mine card offered with no axe. Each fix closed one
 * instance. This one closes the class: the assessor builds its candidate the way its family knows how,
 * then hands the card's first step to {@link TaskRunner.Executor#cannotStart} — the very call the runner
 * makes before it mints a plan id — and drops the card when that answers.
 *
 * <p>The gate here is a fake body whose only opinion is that answer, so a test can say "the executor
 * would refuse this verb at step one" without a world, and the assertion is the one that matters: the
 * card is not on the shortlist. The cases below are one per family, plus the three families the audit
 * found broken (mine, collect, cook) named one at a time with the sentence their verb now gives.
 */
class CardStartGateTest {

	/** A body whose only opinion is its first-step gate, keyed by verb. */
	private static final class FirstStep implements TaskRunner.Executor {
		private final Map<String, String> refusals = new HashMap<>();
		final List<ActionIntent> asked = new ArrayList<>();

		FirstStep refusing(String verb, String why) {
			refusals.put(verb, why);
			return this;
		}

		@Override
		public String cannotStart(ActionIntent intent) {
			asked.add(intent);
			return refusals.get(intent.action());
		}

		@Override
		public ActionOutcome begin(ActionIntent intent) {
			throw new AssertionError("the gate was handed a step: only a question may be asked of it");
		}

		@Override
		public ActionOutcome poll() {
			return null;
		}

		@Override
		public void interrupt() {
		}
	}

	/**
	 * One card per family, in the shape the assessor builds it: the family, and the verb its first step
	 * carries. Attack and walk-to appear more than once because three families really do start with a
	 * swing and two really do start with a walk.
	 */
	private record Family(Opportunity.Kind kind, String verb) {}

	private static final List<Family> FAMILIES = List.of(
			new Family(Opportunity.Kind.PROTECT, ActionVocabulary.ATTACK),
			new Family(Opportunity.Kind.RETURN, ActionVocabulary.WALK_TO),
			new Family(Opportunity.Kind.MINE, ActionVocabulary.MINE),
			new Family(Opportunity.Kind.BUILD, ActionVocabulary.PLACE),
			new Family(Opportunity.Kind.REPLENISH, ActionVocabulary.COLLECT),
			new Family(Opportunity.Kind.REPLENISH, ActionVocabulary.ATTACK),
			new Family(Opportunity.Kind.REPLENISH, ActionVocabulary.SMELT),
			new Family(Opportunity.Kind.FARM, ActionVocabulary.FARM),
			new Family(Opportunity.Kind.FIGHT, ActionVocabulary.ATTACK),
			new Family(Opportunity.Kind.HELP, ActionVocabulary.LIGHT),
			new Family(Opportunity.Kind.FIND, ActionVocabulary.WALK_TO),
			new Family(Opportunity.Kind.HELP, ActionVocabulary.FETCH));

	private static ActionIntent step(String verb) {
		return new ActionIntent(verb, "", 3, 64, 4, "");
	}

	private static Opportunity card(Opportunity.Kind kind, String verb) {
		return card(kind, verb, step(verb));
	}

	private static Opportunity card(Opportunity.Kind kind, String verb, ActionIntent... steps) {
		return new Opportunity(null, kind,
				"a " + kind.label() + " could start here",
				"something worth doing",
				List.of(),
				60,
				Opportunity.Risk.LOW,
				1,
				List.of("you speak"),
				"doing the " + kind.label(),
				List.of(steps));
	}

	private static List<Opportunity> oneCardPerFamily() {
		List<Opportunity> cards = new ArrayList<>(FAMILIES.size());
		for (Family family : FAMILIES) cards.add(card(family.kind(), family.verb()));
		return cards;
	}

	@Test
	void everyFamilyIsAskedItsOwnFirstVerb() {
		FirstStep gate = new FirstStep();
		List<Opportunity> cards = oneCardPerFamily();

		List<Opportunity> kept = OpportunityAssessor.startable(gate, cards);

		assertEquals(cards.size(), gate.asked.size(), "each card's first step must be asked exactly once");
		for (int i = 0; i < cards.size(); i++) {
			assertSame(cards.get(i).steps().get(0), gate.asked.get(i), "the questions must be the cards' steps");
		}
		assertEquals(cards.size(), kept.size(), "a gate with no opinion must keep every card");
	}

	@Test
	void aRefusedFirstVerbDropsExactlyTheFamiliesThatStartWithIt() {
		List<Opportunity> cards = oneCardPerFamily();
		for (Family family : FAMILIES) {
			FirstStep gate = new FirstStep().refusing(family.verb(), "not that, because this");
			List<Opportunity> kept = OpportunityAssessor.startable(gate, cards);

			long expected = FAMILIES.stream().filter(f -> !f.verb().equals(family.verb())).count();
			assertEquals(expected, kept.size(), "refusing " + family.verb() + " must drop every card that starts with it");
			for (Opportunity card : kept) {
				assertNotEquals(family.verb(), card.steps().get(0).action(),
						"a " + card.kind().label() + " card survived a refused " + family.verb());
			}
		}
	}

	@Test
	void theMineCardIsNotOfferedWhenTheBlockIsFurtherThanHeWillWalk() {
		// 0.135.0's canStartMining asked "is there somewhere to stand" while startMine asked "somewhere
		// to stand inside my navigation range" — a pile just out of range was a card whose own first
		// step was a walk the verb would not take.
		Opportunity mine = card(Opportunity.Kind.MINE, ActionVocabulary.MINE);
		FirstStep refusing = new FirstStep().refusing(ActionVocabulary.MINE, "that's further than i'll walk to dig");
		assertTrue(OpportunityAssessor.startable(refusing, List.of(mine)).isEmpty(),
				"a mine card must not be offered when the walk to the block is refused");

		assertEquals(List.of(mine), OpportunityAssessor.startable(new FirstStep(), List.of(mine)),
				"and it must be offered when the same gate is content");
	}

	@Test
	void thePickUpCardIsNotOfferedWhenTheBagHasNoRoom() {
		// collectAt answered "my bag has no room at ..." at step one while the shortlist had already
		// offered the pile. The gate now asks the same room question the run spends.
		Opportunity pickUp = card(Opportunity.Kind.REPLENISH, ActionVocabulary.COLLECT);
		FirstStep refusing = new FirstStep().refusing(ActionVocabulary.COLLECT, "my bag has no room at 3 64 4");
		assertTrue(OpportunityAssessor.startable(refusing, List.of(pickUp)).isEmpty(),
				"a pick-up must not be offered when the bag cannot take it");

		assertEquals(List.of(pickUp), OpportunityAssessor.startable(new FirstStep(), List.of(pickUp)));
	}

	@Test
	void theCookCardIsNotOfferedWhenHeMayNotUseFurnaces() {
		// startSmelt's first sentence is the containers switch. The assessor's cooking gate asked the
		// smelt permission, which is "crafting or containers" — so with crafting on and containers off
		// it offered a cook whose first step the verb refused.
		Opportunity cook = card(Opportunity.Kind.REPLENISH, ActionVocabulary.SMELT);
		FirstStep refusing = new FirstStep().refusing(ActionVocabulary.SMELT,
				"I am not allowed to use furnaces — /cobbie permit containers on");
		assertTrue(OpportunityAssessor.startable(refusing, List.of(cook)).isEmpty(),
				"a cook must not be offered when the furnace step is refused");

		assertEquals(List.of(cook), OpportunityAssessor.startable(new FirstStep(), List.of(cook)),
				"and it must be offered when the furnace step would start");
	}

	@Test
	void theFurnaceBuildingCookCardIsJudgedOnItsCraftAndNotOnItsSmelt() {
		// The other shape of the same card starts by making the furnace, so a refused smelt is step
		// three's problem and not this gate's. The containers hole is closed in kitchen() instead.
		Opportunity build = card(Opportunity.Kind.REPLENISH, ActionVocabulary.CRAFT,
				step(ActionVocabulary.CRAFT), step(ActionVocabulary.PLACE), step(ActionVocabulary.SMELT));
		FirstStep refusing = new FirstStep().refusing(ActionVocabulary.SMELT, "there's no furnace there");

		assertEquals(List.of(build), OpportunityAssessor.startable(refusing, List.of(build)),
				"only the first step may be judged: the furnace it would stand on is not there yet");
	}

	@Test
	void aLaterStepIsNotJudgedAndTheOrderOfTheRestIsKept() {
		List<Opportunity> cards = new ArrayList<>(oneCardPerFamily());
		Opportunity mine = cards.get(2);          // the only family that starts with a mine step
		FirstStep gate = new FirstStep().refusing(ActionVocabulary.MINE, "there's nothing there to dig");

		List<Opportunity> kept = OpportunityAssessor.startable(gate, cards);

		assertEquals(cards.size() - 1, kept.size());
		assertSame(cards.get(0), kept.get(0), "the survivors keep the order the families spoke in");
		assertSame(cards.get(1), kept.get(1));
		assertSame(cards.get(3), kept.get(2), "the dropped card leaves no gap in the rest");
		assertTrue(kept.stream().noneMatch(card -> card == mine), "the refused card must not come back");
		assertEquals(FAMILIES.size(), cards.size(), "the gate must not remove anything from the list it was given");
	}
}
