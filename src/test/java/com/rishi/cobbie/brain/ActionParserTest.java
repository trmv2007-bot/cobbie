package com.rishi.cobbie.brain;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.brain.ActionParser.ActionPlan;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The parser is the hostile-input boundary, so this is the most important test file in the mod:
 * a 4B local model really does answer with prose, fences, quoted numbers and invented verbs.
 */
class ActionParserTest {

	@Test
	void parsesCleanMultiStepPlanInOrder() {
		String json = "{\"answer\":\"On it.\",\"actions\":["
				+ "{\"action\":\"walk-to\",\"target\":\"\",\"x\":10,\"y\":64,\"z\":-3},"
				+ "{\"action\":\"mine\",\"target\":\"\",\"x\":10,\"y\":63,\"z\":-3}]}";
		ActionPlan plan = ActionParser.parse(json);

		assertEquals("On it.", plan.answer());
		assertEquals(2, plan.actions().size());
		assertEquals(ActionVocabulary.WALK_TO, plan.actions().get(0).action());
		assertEquals(ActionVocabulary.MINE, plan.actions().get(1).action());
		assertEquals(63, plan.actions().get(1).y());
		assertTrue(plan.problems().isEmpty(), "clean reply must not report problems");
		assertTrue(plan.hasWorldAction());
	}

	@Test
	void pullsJsonOutOfSurroundingProse() {
		String reply = "Sure thing!\n```json\n{\"answer\":\"Doing it\",\"actions\":"
				+ "[{\"action\":\"wave\",\"target\":\"\",\"x\":0,\"y\":0,\"z\":0}]}\n```\nHope that helps.";
		ActionPlan plan = ActionParser.parse(reply);

		assertEquals("Doing it", plan.answer());
		assertEquals(1, plan.actions().size());
		assertEquals(ActionVocabulary.WAVE, plan.actions().get(0).action());
	}

	@Test
	void bracesInsideStringsDoNotTruncateThePayload() {
		String reply = "{\"answer\":\"I like {curly} braces\",\"actions\":[{\"action\":\"follow\","
				+ "\"target\":\"\",\"x\":0,\"y\":0,\"z\":0}]}";
		ActionPlan plan = ActionParser.parse(reply);

		assertEquals("I like {curly} braces", plan.answer());
		assertEquals(1, plan.actions().size());
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
	}

	@Test
	void theShapesAllZeroPlaceholderIsNotAPlace() {
		// 0.103.0's live sessions: after the TNT refusal the reply was "putting a torch down for you" with
		// light at 0,0,0 — the reply shape's placeholder copied whole. It started a plan that died on its
		// first tick with "nowhere to stand to build at 0 0 0", and the failure asked the model for another.
		ActionPlan plan = ActionParser.parse("{\"answer\":\"putting a torch down for you\",\"doing\":true,"
				+ "\"actions\":[{\"action\":\"light\",\"target\":\"torch\",\"x\":0,\"y\":0,\"z\":0}]}");

		assertFalse(plan.hasWorldAction(), "a place of 0,0,0 must never reach the world");
		assertTrue(plan.askedWhere(), "the owner is the one who can say where, so the plan must ask");
		assertTrue(plan.problems().stream().anyMatch(p -> p.contains("placeholder")),
				"the problem must name the placeholder rather than call it a wrong target: " + plan.problems());
	}

	@Test
	void aRealPositionMayHoldZeros() {
		// 0,64,0 is a legal place. Only all three at once, copied from the shape, is no position at all.
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":[{\"action\":\"mine\","
				+ "\"target\":\"\",\"x\":0,\"y\":64,\"z\":0}]}");

		assertTrue(plan.hasWorldAction());
		assertFalse(plan.askedWhere());
		assertEquals(64, plan.actions().get(0).y());
	}

	@Test
	void aPlaceTheOwnerNeverGaveIsNotGuessedForAVerbsOwnOrigin() {
		// Every position verb that reaches the world carries a place or does not run; the ones whose zero
		// has a documented meaning are not position verbs at all and keep working.
		for (String verb : List.of("walk-to", "mine", "place", "light", "take", "put", "smelt", "write")) {
			String target = verb.equals("place") || verb.equals("smelt") || verb.equals("take")
					|| verb.equals("put") || verb.equals("write") ? "\"target\":\"stone\"," : "\"target\":\"\",";
			ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":[{\"action\":\"" + verb
					+ "\"," + target + "\"x\":0,\"y\":0,\"z\":0}]}");
			assertFalse(plan.hasWorldAction(), verb + " ran at 0,0,0: " + plan.problems());
			assertTrue(plan.askedWhere(), verb + " did not ask where");
		}
		ActionPlan useInTheAir = ActionParser.parse("{\"answer\":\"ok\",\"actions\":[{\"action\":\"use\","
				+ "\"target\":\"bone_meal\",\"x\":0,\"y\":0,\"z\":0}]}");
		assertTrue(useInTheAir.hasWorldAction(), "use at 0,0,0 means 'in the air' and is documented");
		assertFalse(useInTheAir.askedWhere());
	}

	@Test
	void missingCoordinatesAreRejectedNotDefaulted() {
		// 0.4.0 turned a coordinate-less "mine" into mining 0,0,0 — bedrock at world origin.
		ActionPlan plan = ActionParser.parse("{\"answer\":\"hm\",\"actions\":[{\"action\":\"mine\"}]}");

		assertTrue(plan.problems().stream().anyMatch(p -> p.contains("missing coordinate")),
				"expected a missing-coordinate problem, got " + plan.problems());
		assertFalse(plan.actions().stream().anyMatch(a -> a.action().equals("mine")),
				"a mine with no coordinates must never reach the world");
	}

	@Test
	void nonNumericCoordinateIsRejected() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"x\",\"actions\":[{\"action\":\"walk-to\","
				+ "\"target\":\"\",\"x\":\"ten\",\"y\":64,\"z\":5}]}");
		assertTrue(plan.problems().stream().anyMatch(p -> p.contains("non-numeric")), plan.problems().toString());
	}

	@Test
	void quotedNumbersAreAccepted() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":[{\"action\":\"mine\","
				+ "\"target\":\"\",\"x\":\"12\",\"y\":\"64\",\"z\":\"-7\"}]}");
		assertEquals(1, plan.actions().size());
		assertEquals(12, plan.actions().get(0).x());
		assertEquals(-7, plan.actions().get(0).z());
	}

	@Test
	void coordinateBelowTheWorldIsRejected() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":[{\"action\":\"place\","
				+ "\"target\":\"stone\",\"x\":1,\"y\":-99999,\"z\":2}]}");
		assertFalse(plan.actions().stream().anyMatch(a -> a.action().equals("place")));
		assertTrue(plan.problems().stream().anyMatch(p -> p.contains("outside the world")), plan.problems().toString());
	}

	@Test
	void unknownVerbIsReportedNotSilentlyIgnored() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"look\",\"actions\":"
				+ "[{\"action\":\"teleport\",\"target\":\"x\",\"x\":1,\"y\":1,\"z\":1}]}");

		assertTrue(plan.problems().stream().anyMatch(p -> p.contains("unknown verb")), plan.problems().toString());
		assertTrue(plan.actions().size() == 1 && plan.actions().get(0).action().equals(ActionVocabulary.ANSWER),
				"fallback must be a harmless answer, not the invented verb");
	}

	@Test
	void malformedJsonStillSpeaksInsteadOfQuotingItself() {
		// Seen live on Spark: the model closed its action list with }] instead of ]}, leaving the
		// payload unparseable. The words are still there, so say them.
		String broken = "{\"answer\":\"Hello there, friend!\",\"actions\":[}]}";
		ActionPlan plan = ActionParser.parse(broken);

		assertEquals("Hello there, friend!", plan.answer());
		assertFalse(plan.answer().contains("{"), "raw JSON must never reach the player: " + plan.answer());
		assertFalse(plan.answer().contains("actions"), plan.answer());
	}

	@Test
	void payloadWithNoAnswerFieldNeverShowsThePayload() {
		ActionPlan plan = ActionParser.parse("{\"actions\":[\"oops\"]}");

		assertFalse(plan.answer().contains("{"), plan.answer());
		assertFalse(plan.answer().contains("\""), plan.answer());
	}

	@Test
	void verbAliasesAreNormalised() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"dig\",\"target\":\"\",\"x\":1,\"y\":2,\"z\":3},"
				+ "{\"action\":\"pick up\",\"target\":\"\",\"x\":0,\"y\":0,\"z\":0}]}");
		List<String> verbs = plan.actions().stream().map(ActionIntent::action).toList();
		assertTrue(verbs.contains(ActionVocabulary.MINE), verbs.toString());
		assertTrue(verbs.contains(ActionVocabulary.COLLECT), verbs.toString());
	}

	@Test
	void actionListIsCapped() {
		StringBuilder sb = new StringBuilder("{\"answer\":\"busy\",\"actions\":[");
		for (int i = 0; i < ActionVocabulary.MAX_ACTIONS + 5; i++) {
			if (i > 0) sb.append(',');
			sb.append("{\"action\":\"wave\",\"target\":\"\",\"x\":0,\"y\":0,\"z\":0}");
		}
		sb.append("]}");
		ActionPlan plan = ActionParser.parse(sb.toString());

		assertEquals(ActionVocabulary.MAX_ACTIONS, plan.actions().size());
		assertTrue(plan.problems().stream().anyMatch(p -> p.contains("capped")), plan.problems().toString());
	}

	@Test
	void parsesNamedEatTarget() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"I will eat it.\",\"actions\":["
				+ "{\"action\":\"eat\",\"target\":\"cooked_beef\"}]}");
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
		assertEquals(1, plan.actions().size());
		assertEquals("eat", plan.actions().get(0).action());
		assertEquals("cooked_beef", plan.actions().get(0).target());
	}

	@Test
	void eatWithoutFoodTargetIsRejected() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"eat\",\"target\":\"\"}]}");
		assertTrue(plan.problems().stream().anyMatch(p -> p.contains("needs a non-empty")),
				plan.problems().toString());
		assertFalse(plan.actions().stream().anyMatch(a -> a.action().equals("eat")));
	}

	@Test
	void placeAndAttackNeedTargets() {
		ActionPlan place = ActionParser.parse("{\"answer\":\"a\",\"actions\":[{\"action\":\"place\","
				+ "\"target\":\"\",\"x\":1,\"y\":2,\"z\":3}]}");
		assertTrue(place.problems().stream().anyMatch(p -> p.contains("non-empty")), place.problems().toString());

		ActionPlan attack = ActionParser.parse("{\"answer\":\"a\",\"actions\":[{\"action\":\"attack\"}]}");
		assertTrue(attack.problems().stream().anyMatch(p -> p.contains("non-empty")), attack.problems().toString());
	}

	@Test
	void plainChatterStaysChatterAndNeverThrows() {
		ActionPlan plan = ActionParser.parse("I am just thinking out loud, no JSON here.");
		assertEquals("I am just thinking out loud, no JSON here.", plan.answer());
		assertEquals(1, plan.actions().size());
		assertEquals(ActionVocabulary.ANSWER, plan.actions().get(0).action());
		assertTrue(plan.problems().isEmpty());
	}

	@Test
	void nullBlankAndTruncatedJsonAllDegradeSafely() {
		assertEquals(ActionVocabulary.ANSWER, ActionParser.parse(null).actions().get(0).action());
		assertEquals("...", ActionParser.parse("   ").answer());
		ActionPlan cut = ActionParser.parse("{\"answer\":\"half a sentence\",\"actions\":[{\"action\":\"wave\"");
		assertEquals(1, cut.actions().size());
		assertEquals(ActionVocabulary.ANSWER, cut.actions().get(0).action());
	}

	@Test
	void answerIsNeverBlank() {
		ActionPlan plan = ActionParser.parse("{\"actions\":[{\"action\":\"wave\",\"target\":\"\","
				+ "\"x\":0,\"y\":0,\"z\":0}]}");
		assertFalse(plan.answer().isBlank());
	}

	@Test
	void stageDirectionsAreStrippedFromSpeech() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"Hello there! *waves* Good to see you.\",\"actions\":[]}");

		assertEquals("Hello there! Good to see you.", plan.answer());
		assertFalse(plan.answer().contains("*"), plan.answer());
	}

	@Test
	void anAnswerThatIsItselfJsonIsUnwrappedInsteadOfShown() {
		// Seen live: the model answered a follow-up with {"answer":"{\"answer\":\"The armor didn't…\"}"}
		// and the player got the payload in chat.
		String nested = "{\"answer\":\"{\\\"answer\\\":\\\"The armour did not equip\\\"}\"}";
		ActionPlan plan = ActionParser.parse(nested);

		assertEquals("The armour did not equip", plan.answer());
		assertFalse(plan.answer().contains("{"), plan.answer());
	}

	@Test
	void aTwentyStepPlanIsAcceptedRatherThanCappedAtEight() {
		StringBuilder sb = new StringBuilder("{\"answer\":\"big job\",\"actions\":[");
		for (int i = 0; i < 20; i++) {
			if (i > 0) sb.append(',');
			sb.append("{\"action\":\"walk-to\",\"target\":\"\",\"x\":").append(i)
					.append(",\"y\":64,\"z\":0}");
		}
		sb.append("]}");
		ActionPlan plan = ActionParser.parse(sb.toString());

		assertEquals(20, plan.actions().size(), "the action ceiling is 32 now, so 20 must survive");
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
	}

	@Test
	void overlongAnswerIsTruncatedRatherThanSentWhole() {
		String huge = "x".repeat(9000);
		ActionPlan plan = ActionParser.parse("{\"answer\":\"" + huge + "\",\"actions\":[{\"action\":\"answer\","
				+ "\"target\":\"\",\"x\":0,\"y\":0,\"z\":0}]}");
		assertTrue(plan.answer().length() <= 4100, "answer should be capped, was " + plan.answer().length());
	}

	@Test
	void driveNeedsAVehicleKindAndDestination() {
		ActionPlan missingKind = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"drive\",\"target\":\"\",\"x\":10,\"y\":64,\"z\":12}]}");

		assertTrue(missingKind.problems().stream().anyMatch(p -> p.contains("non-empty")),
				missingKind.problems().toString());
		assertFalse(missingKind.actions().stream()
				.anyMatch(a -> a.action().equals(ActionVocabulary.DRIVE)));

		ActionPlan missingPlace = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"drive\",\"target\":\"boat\"}]}");

		assertTrue(missingPlace.problems().stream().anyMatch(p -> p.contains("missing coordinate")),
				missingPlace.problems().toString());
		assertFalse(missingPlace.actions().stream()
				.anyMatch(a -> a.action().equals(ActionVocabulary.DRIVE)));
	}

	@Test
	void driveAliasesReachTheVehicleControllerContract() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"pilot\",\"target\":\"minecart\",\"x\":10,\"y\":64,\"z\":12}]}");

		assertEquals(1, plan.actions().size());
		assertEquals(ActionVocabulary.DRIVE, plan.actions().get(0).action());
		assertEquals("minecart", plan.actions().get(0).target());
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
	}

	@Test
	void driveAcceptsOakBoatDescription() {
		assertDriveAccepted("oak boat");
	}

	@Test
	void driveAcceptsRaftDescription() {
		assertDriveAccepted("raft");
	}

	@Test
	void driveAcceptsCartDescription() {
		assertDriveAccepted("cart");
	}

	@Test
	void driveAcceptsMinecartWithProximityHint() {
		assertDriveAccepted("minecart nearby");
	}

	private static void assertDriveAccepted(String target) {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"drive\",\"target\":\"" + target + "\",\"x\":10,\"y\":64,\"z\":12}]}");

		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
		assertEquals(1, plan.actions().size());
		assertEquals(ActionVocabulary.DRIVE, plan.actions().get(0).action());
		assertEquals(target, plan.actions().get(0).target());
		assertEquals(10, plan.actions().get(0).x());
		assertEquals(64, plan.actions().get(0).y());
		assertEquals(12, plan.actions().get(0).z());
	}

	@Test
	void aPlanWrappedInAnExtraKeyIsStillAPlan() {
		// Measured against the live KeyPool gateway on 2026-12-15: asked for the flat shape, a 550B
		// model answered {"plan":{...}}. The actions are the plan; the wrapper is not a failure.
		ActionPlan plan = ActionParser.parse("{\"plan\":{\"answer\":\"digging that iron\","
				+ "\"actions\":[{\"action\":\"mine\",\"target\":\"\",\"x\":3,\"y\":62,\"z\":1}],"
				+ "\"confidence\":\"high\"}}");

		assertEquals("digging that iron", plan.answer());
		assertEquals(1, plan.actions().size());
		assertEquals(ActionVocabulary.MINE, plan.actions().get(0).action());
		assertEquals(62, plan.actions().get(0).y());
		assertTrue(plan.hasWorldAction());
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
	}

	@Test
	void theWrapperMayCarryTheAnswerWhileTheRootDoesNot() {
		ActionPlan plan = ActionParser.parse("{\"plan\":{\"answer\":\"building it now\","
				+ "\"actions\":[{\"action\":\"place\",\"target\":\"stone\",\"x\":4,\"y\":64,\"z\":4}]}}");

		assertEquals("building it now", plan.answer());
		assertEquals(ActionVocabulary.PLACE, plan.actions().get(0).action());
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
	}

	@Test
	void wrongExtraFieldsBesideRightActionsDoNotDropThem() {
		// `answer` is an object and `doing` is a word here; neither is the plan. The actions are.
		ActionPlan plan = ActionParser.parse("{\"answer\":{\"text\":\"hm\"},\"doing\":\"yes\","
				+ "\"note\":[1,2,3],\"actions\":[{\"action\":\"mine\",\"target\":\"\","
				+ "\"x\":3,\"y\":62,\"z\":1}]}");

		assertEquals(1, plan.actions().size(), plan.problems().toString());
		assertEquals(ActionVocabulary.MINE, plan.actions().get(0).action());
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
		assertNotNull(plan.answer());
	}

	@Test
	void aNestedPlanWhoseActionsAreStillWrongStillReportsIt() {
		// Tolerance about the wrapper must not swallow a real parse failure inside it.
		ActionPlan plan = ActionParser.parse("{\"plan\":{\"actions\":[{\"action\":\"mine\"}]}}");
		assertTrue(plan.problems().stream().anyMatch(p -> p.contains("missing coordinate")),
				"the nested action was not parsed and rejected for the right reason: " + plan.problems());
		assertFalse(plan.actions().stream().anyMatch(a -> a.action().equals(ActionVocabulary.MINE)));
	}

	@Test
	void driveRejectsTargetsThatAreNotVehicles() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"drive\",\"target\":\"horse\",\"x\":10,\"y\":64,\"z\":12}]}");

		assertAll(
				() -> assertTrue(plan.problems().stream()
						.anyMatch(p -> p.contains("boat") && p.contains("minecart")),
						plan.problems().toString()),
				() -> assertFalse(plan.actions().stream()
						.anyMatch(a -> a.action().equals(ActionVocabulary.DRIVE))));
	}
}
