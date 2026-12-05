package com.rishi.cobbie.task;

import com.rishi.cobbie.action.ActionEvidence;
import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionOutcome;
import com.rishi.cobbie.action.ActionVocabulary;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A plan nobody could have begun must not be born.
 *
 * <p>0.103.0's live sessions produced plans that existed for one tick and died — the owner was told
 * "putting a torch down for you" and then "nowhere to stand to build", and the failure reported back to
 * the model, which answered with another plan that failed the same way. The rule this class pins down:
 * <b>the first step that asks anything of the world decides whether the plan exists at all</b>. A refusal
 * is one sentence, no plan id, and no report for the follow-up machinery to answer.
 *
 * <p>The gate is deliberately narrow: leading talk is skipped because it costs nothing, a later step is
 * not judged because it may depend on an earlier one, and an executor with no opinion behaves exactly as
 * it did before.
 */
class StartGateTest {

	/** An executor whose world can answer "not that, because this", per verb. */
	private static final class Gated implements TaskRunner.Executor {
		final List<ActionIntent> asked = new ArrayList<>();
		final List<ActionIntent> begun = new ArrayList<>();
		final java.util.Map<String, String> blocked = new java.util.HashMap<>();
		int plansRefusedBefore;

		Gated blocking(String verb, String why) {
			blocked.put(verb, why);
			return this;
		}

		@Override
		public String cannotStart(ActionIntent intent) {
			asked.add(intent);
			return blocked.get(intent.action());
		}

		@Override
		public ActionOutcome begin(ActionIntent intent) {
			begun.add(intent);
			return ActionOutcome.ok(intent.action(), "fine", ActionEvidence.world("the world agreed"));
		}

		@Override
		public ActionOutcome poll() {
			return null;
		}

		@Override
		public void interrupt() {
		}
	}

	private static ActionIntent at(String verb) {
		return new ActionIntent(verb, "", 4, 60, -2, "");
	}

	@Test
	void aFirstStepTheWorldRefusesLeavesNoPlanAndNoStep() {
		Gated exec = new Gated().blocking(ActionVocabulary.PLACE, "there's nowhere for me to stand and build that");
		TaskRunner runner = new TaskRunner(exec, 6, 1, 60_000);

		String refusal = runner.start("put a torch down here", List.of(at(ActionVocabulary.PLACE)));

		assertEquals("there's nowhere for me to stand and build that", refusal);
		assertEquals(-1, runner.latestPlanId(), "a refused instruction must not mint a plan id");
		assertEquals(0, runner.plansCreated());
		assertTrue(exec.begun.isEmpty(), "the step was handed to the world after the gate refused it");
	}

	@Test
	void theFirstStepThatAsksTheWorldIsTheOneJudged() {
		Gated exec = new Gated().blocking(ActionVocabulary.MINE, "there's nothing there to dig");
		TaskRunner runner = new TaskRunner(exec, 6, 1, 60_000);

		String refusal = runner.start("first say something, then dig",
				List.of(new ActionIntent(ActionVocabulary.CHAT, "on it", 0, 0, 0, ""),
						at(ActionVocabulary.MINE)));

		assertNotNull(refusal, "a blocked step behind a line of talk must still refuse the plan");
		assertEquals(1, exec.asked.size(), "the gate must judge the first step that touches the world");
		assertEquals(ActionVocabulary.MINE, exec.asked.get(0).action());
		assertEquals(0, runner.plansCreated());
	}

	@Test
	void aLaterStepIsNotJudgedBecauseItMayNeedAnEarlierOne() {
		// The shape this protects: "put a torch on the wall I am about to build" — the torch's support is
		// the previous step's work, so judging it before the plan runs would refuse work that can happen.
		Gated exec = new Gated().blocking(ActionVocabulary.PLACE, "nothing to support that yet");
		TaskRunner runner = new TaskRunner(exec, 6, 1, 60_000);

		assertNull(runner.start("build a wall then a torch on it",
				List.of(at(ActionVocabulary.MINE), at(ActionVocabulary.PLACE))));
		assertEquals(ActionVocabulary.MINE, exec.asked.get(0).action());
		assertEquals(1, exec.asked.size(), "only the first world step may be pre-judged");
	}

	@Test
	void anAdditionIsGatedTheSameWay() {
		Gated exec = new Gated();
		TaskRunner runner = new TaskRunner(exec, 6, 1, 60_000);
		assertNull(runner.start("walk over there", List.of(at(ActionVocabulary.WALK_TO))));

		exec.blocking(ActionVocabulary.MINE, "there's nothing there to dig");
		String refusal = runner.append("and dig that", List.of(at(ActionVocabulary.MINE)));

		assertEquals("there's nothing there to dig", refusal);
		assertEquals(1, runner.plan().steps().size(), "a refused addition must not join the running plan");
	}

	@Test
	void anExecutorWithNoOpinionBehavesExactlyAsBefore() {
		TaskRunner.Executor plain = new TaskRunner.Executor() {
			@Override
			public ActionOutcome begin(ActionIntent intent) {
				return ActionOutcome.ok(intent.action(), "fine", ActionEvidence.world("the world agreed"));
			}

			@Override
			public ActionOutcome poll() {
				return null;
			}

			@Override
			public void interrupt() {
			}
		};
		TaskRunner runner = new TaskRunner(plain, 6, 1, 60_000);
		assertNull(runner.start("dig", List.of(at(ActionVocabulary.MINE))));
		assertFalse(runner.plansCreated() == 0, "a plan with no gate opinion must still be created");
	}
}
