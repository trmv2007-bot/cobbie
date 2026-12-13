# Cobbie 0.136.0 — every card's start gate is the verb's own question

Artifact: `cobbie-0.136.0.jar`.

This slice is an audit of the half of the promise the assessor still made about itself: **a card is
offered only if its first step can run.** 0.132.0 taught the assessor to check a card against the
rules that govern its *last* step (`Completability`). 0.135.0 fixed one instance of the other half —
`canStartMining` was asking the drop gate and not the break gate, so the shortlist offered an oak-log
pile to a body with no axe and the executor refused it at start. That was the third time this class of
defect had been found at a different level (the `find` trap at plan level, `canStartMining` at card
level, a mine card offered with no axe). This slice attacks the class instead of the instance.

The rule the slice pins down: **a card whose first step the executor would refuse is not a card.** A
gate that says yes to a job the verb says no to is not a conservative mistake — it is a promise made
before the check, and the owner reads the promise, the failure and a refusal in that order.

## What changed

- **The assessor hands every card's first step to the executor's own gate.** `startable` runs after
  the families speak and before the ids are handed out: it calls
  `TaskRunner.Executor.cannotStart(card.steps().get(0))` — the very call `TaskRunner.start` makes
  before it mints a plan id — and drops the card when that answers, naming the verb and the sentence
  in the log. The per-family reads stay, because a family with nothing to act on should not build a
  card; what they can no longer do is be *the* answer. Only the first step is judged, for the reason
  `StartGateTest` already pins down: a later step may depend on an earlier one having done its work.
- **Mining, the walk half.** `canStartMining` now asks `mineCannotStart` — the mine step's own start
  gate — instead of testing `standingSpotNear(pos) != null` for itself. 0.135.0's card asked "is
  there somewhere to stand"; the verb asks "somewhere to stand **inside my navigation range**", and a
  pile just out of range was a card whose first step was a walk the verb would not take. The drop gate
  and the room for the drops stay in `canStartMining` as the card's own additions: they are what makes
  its benefit ("material for tools, planks and repairs") true, which the verb never promises.
- **Picking something up, the bag.** `collectAt` answered "my bag has no room at …" at step one while
  the shortlist had already offered the pile. `collectRoomRefusal(pos)` is now the one question — "does
  any of this fit, whole?" — asked by `collectAt`, by `collectCannotStart` (the plan gate) and by the
  assessor's pick-up card through `cannotStart`.
- **Cooking, the switch.** `startSmelt`'s first sentence is the containers switch, while the assessor's
  gate asked `permits("smelt")`, which is **crafting or containers**. With crafting on and containers
  off, the shortlist offered a cook whose first step the verb refused — and in the build-the-furnace
  shape, whose *last* step it would refuse after two steps of work. `kitchen()` now asks the same
  switch (a furnace he may not use is not a kitchen) and `smeltCannotStart` returns the verb's own
  sentence, so the plan gate and the verb cannot disagree either.

## The families, one line each

**Mismatched, fixed:**
- `mine` — the assessor asked "somewhere to stand", the verb asked "somewhere to stand inside my
  navigation range".
- `replenish` (pick-up) — the bag's room was never asked by anything until the verb answered it.
- `replenish` (cook) — the assessor asked the smelt *permission*, the verb asks the containers
  *switch*, and those are different questions.

**Already right**, and now guaranteed rather than remembered: `protect` and `fight` (the defensive read
and the attack verb's target scan are the same box and the same legality rule — 0.13x's `threatRange`
unification), `return` (leg one is `canWalkTo`, which is the stricter half of `startWalk`), `build`
(`canPlace` is `placementRefusal` plus the item in the bag, and every cairn site is inside arm's reach
by construction), `farm` (`ripeCropsNear` and `farmScan` are the same box and the same `isMaxAge`),
`help` light (`darkSpotByOwner` already asks `canPlace` and `canReachPlacement`), and `find` (0.132.0's
bounded errand, whose `canExploreTo` is the stricter half of the walk it plans).

**Left alone on purpose:**
- `help` fetch — `fetchCouldStart` is deliberately the stricter half of the verb's planning question: a
  box he can merely see is worth opening when the owner asked, and is not a reason to volunteer. The
  two answers differ in the safe direction, so no card is ever refused after being accepted.
- A refusal that legitimately happens mid-plan is still a mid-plan refusal: a block that changed under
  him, a walked-to square that filled while he walked, the later legs of a `return`.

## What was observed

Unit tier only. No client was compiled and no in-game suite was run — the full in-game suite belongs
to the sibling slice that holds the gametest lock, and this slice touches no in-game class.

- **`./gradlew cleanTest test` on the merged tree: BUILD SUCCESSFUL — 68 test classes, 592 tests,
  0 failures, 0 errors, 6 skipped** (counted from `build/test-results/test/TEST-*.xml`, not from the
  summary line).
- **The new class is `opportunity/CardStartGateTest`, 7 tests, 0 failures**, one per family's first
  verb plus one per fixed family:
  - `everyFamilyIsAskedItsOwnFirstVerb` — twelve cards, twelve questions, none begun.
  - `aRefusedFirstVerbDropsExactlyTheFamiliesThatStartWithIt` — for each of the eight verbs a family
    starts with, exactly the cards that start with it are dropped and nothing else.
  - `theMineCardIsNotOfferedWhenTheBlockIsFurtherThanHeWillWalk` —
    `"that's further than i'll walk to dig"` drops the card; the same gate content keeps it.
  - `thePickUpCardIsNotOfferedWhenTheBagHasNoRoom` — `"my bag has no room at 3 64 4"` drops it.
  - `theCookCardIsNotOfferedWhenHeMayNotUseFurnaces` — the containers sentence drops it.
  - `theFurnaceBuildingCookCardIsJudgedOnItsCraftAndNotOnItsSmelt` — the same refusal does **not** drop
    the shape that starts by crafting the furnace, which is why the switch is asked in `kitchen()`.
  - `aLaterStepIsNotJudgedAndTheOrderOfTheRestIsKept`.

The gate in those tests is a fake body whose only opinion is `cannotStart`, so a test can say "the
executor would refuse this verb at step one" without a world. The three executor-side fixes (the walk
half, the bag's room, the containers switch) are one-line conjunctions inside the entity and are not
reachable from the unit tier; what the unit tier proves is that the assessor now asks, and stops.

## What this does not claim

Nothing here was observed in a running game. It does not claim the shortlist is now short — the new
filter is silent on a healthy body, and the audit's finding is that three families could promise work
they could not start, not that they often did. It does not measure how often a card was born failing in
a live day; the 0.134.0 session that produced the oak-log instance is the only such sighting quoted.
