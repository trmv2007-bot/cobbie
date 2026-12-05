# Cobbie 0.108.0 — he eats what you name, and his mending repairs

Artifact: `cobbie-0.108.0.jar`.

Two things 0.107.0 still could not do, both taken from Rishi's survival track of 2026-11-29 and
reconciled onto today's master. The cooking half of that branch is deliberately absent: 0.93.0 already
shipped it, including the lit-furnace fix, and running a second cooking stack would have been two
answers to one question.

## `eat` — a meal he is told to have

`eat cooked_beef` is a verb now, alongside the autonomous eating he already had. The target is required
and parsed before a plan exists; the hand is searched before the bag, so the steak he is holding counts;
and the mouth is the game's own — `ItemStack.use` and `finishUsingItem` on the actor, so nutrition,
effects, saturation and the bowl or bucket that comes back are vanilla's, not a table here.

The receipt is a world fact: the named stack's count must fall by exactly one and the food bar must move
(or the item must be a food the game lets him eat anyway, such as a golden apple at a full bar). No
receipt, no success — `ActionOutcome` gets `ActionEvidence.world` or it gets a failure.

## Mending — the orb repairs before it banks

`GearMaintenance.mend` mirrors 26.3's `ExperienceOrb.repairPlayerItems`: it asks the game for a damaged
worn or held stack carrying `REPAIR_WITH_XP`, applies the enchantment's own durability-per-point, and
returns the unspent remainder, which `absorbExperience` then banks as levels. The custom bag is
deliberately not a mending slot — vanilla repairs the equipped and held set, and so does he.

`CobbieExperienceTest` gains three cases: a worn chestplate takes the repair before the XP is banked, a
held tool repairs and banks the remainder, and unenchanted gear never mends.

## Evidence

- Unit: **54 classes, 475 tests, 0 failed, 6 skipped**.
- One client over the two classes this change can affect, `--no-build-cache --rerun-tasks`:
  **2 passed, 0 failed of 2** — `CobbieExperienceTest` and `CobbieHungerTest`, class count asserted.

## Meeting points with master, and who won

| collision | winner | why |
| --- | --- | --- |
| `FoodPreparation` and its smelt planning | master 0.93.0 | the shipped cooking stack already closes hunt → cook → eat and carries the lit-furnace fix; the branch's parallel implementation and its tests were dropped |
| `Hunger.worstFoodSlot` policy | master 0.93.0 | cooked-before-raw and `carriesOnlyRawFood` are shipped; only the branch's explicit-eat path is kept |
| `AutonomyMetrics` | master 0.97.0 | the class moved into `Metrics.Companion`; the branch copy and its test are gone |
| mining fidelity | master 0.95.1 | already reconciled, including the double-advance tick assertion |
| anvil repair rework | not landed | it belongs to the repair path master already ships; the branch's own tests were its only users |
