# Cobbie 0.93.0 — he cooks what he hunts

Artifact: `cobbie-0.93.0.jar`.

0.89.0 opened the hunting loop and left it open at the last step. He could take an animal when he was
hungry and carrying nothing to eat, and then he stood over the kill holding raw beef while he starved:
his own eating policy spent the meat for three points, the furnace would have made eight, and nothing
carried it to the furnace. This slice closes that step, and it closed a real bug in the furnace on the
way — one that had been hiding behind two coals.

## The rule

> **While he is hungry and the only food he carries is raw, he cooks it in a furnace he can see, or
> builds one at home out of the recipe's own materials, and eats what comes out.**

It is the hunting rule's mirror image, and the two cannot both be true — raw food is still food, so he
is offered one route to a meal at a time. `mayCook()` is `mayHunt()` read the other way round:
containers allowed, the bar at or below the number his eating policy already uses, and *nothing he
carries is ready to eat*.

## Three parts, and where the game decides

**What is cookable is the recipe table's answer, not a list of meats.** `station/Cooking` asks the
smelting table what a stack becomes (`AbstractCookingRecipe.assemble`), how many ticks the recipe gives
it (`cookingTime()`), and whether the stack is raw food at all — has a `FOOD` component and smelts into
a *different* item that is also food. That one predicate is why bread is not raw, why a steak is not raw,
and why a potato is: nothing in this mod knows the name of a single cooked thing.

**The eating policy defers to the furnace.** `Hunger.worstFoodSlot` picks anything already cooked before
anything raw, worst first among the cooked — so bread still goes before steak — and a raw stack is a meal
only when it is the only food and `CobbieEntity.kitchen()` cannot find a fire or the stone for one, or
when the bar has reached zero and waiting is no longer affordable. Without this the policy ate the beef in
the same second the furnace was found, which is exactly why the loop never closed.

**The shortlist offers it, gated like a hunt.** `OpportunityAssessor.cooking` emits a `replenish` whose
steps are the cook itself: `smelt` at an existing furnace, or — when there is none — `craft` a furnace,
`place` it, then `smelt`. `CobbieEntity.kitchen()` returns null for "no furnace and no stone", so the
assessor cannot offer a cook that cannot start.

**A furnace he builds goes at home.** The site must be inside `Hazards.RADIUS` — the same sixteen blocks
the hazard guard already protects, around the owner, their respawn point and the places they named — must
pass the placement check the `place` step will run, and must have somewhere to stand. The materials are
the furnace recipe's own, asked of the planner that would run it, so the count in the shortlist is eight
cobblestone because the game says eight, and not because this file says eight.

## The bug this slice found

`furnaceStepTick` inserted fuel whenever the fuel slot was empty, and aborted with "I have no fuel for
the furnace" when his bag had none. But the game consumes a coal into burn time **the moment the furnace
lights** — the slot empties before the first piece is done. With two coals in the bag the second one
papered over it; with one, the furnace lit, took the beef, and the very next tick looked like a furnace
with no fire in it, so the cook was abandoned and the steak was left sitting in the result slot for
nobody. `Containers.isLit` now asks the blockstate the block entity sets, and a lit furnace is never
refuelled. `CobbieStationTest`'s two smelts and `CobbieContainerTest`'s ore-to-pickaxe chain still pass.

## Evidence

`CobbieCookTest`, in a flat world, hungry at food 6, holding one raw beef and one coal, with a furnace
three blocks away. Every figure is read from the game in the same run:

| What | Measured |
| --- | --- |
| The policy defers | 40 ticks at food 6 beside a furnace and he does **not** eat the raw beef |
| The shortlist | `op-1 · replenish · nothing ready to eat, only Raw Beef, and a furnace 3 blocks off · gives: Steak … · needs: 1 Coal` |
| The game's clock | at 100 of the recipe's own 200 ticks: input = 1× Raw Beef, result empty, fuel slot empty (the coal is burning), the furnace's own `lit` state true, no steak |
| The steak | appears at tick **201** of the recipe's 200 — after it, not before |
| Eating it | eaten at tick 220, food **6 → 14**, which is cooked beef's own 8 points |
| The plan | `COMPLETED — 1/1 steps done — smelt minecraft:beef — crafted 1 minecraft:cooked_beef` |
| No furnace, no stone | `mayCook()` true, `kitchen()` null, no cook in the shortlist, and he eats the raw beef rather than starve |

Run: `./gradlew cleanTest test` (380 unit tests, 0 failures) and
`./gradlew runClientGameTest -PcobbieTests=Cook,Hunger,Container,Station,Endings,Opportunity,Initiative,Craft --no-build-cache --rerun-tasks`
(8 classes, all green). `CobbieHungerTest`'s "bread (5) eaten before beef (8)" is unchanged, which is the
worst-first rule still doing its job among cooked food.

## What it does not do

No smoker, campfire or blast furnace — a furnace is the station this slice is about. He does not make
fuel, and he has no opinion about which foods are *worth* cooking: the recipe table answers that too, and
where it has no recipe there is nothing to cook. A furnace he builds needs free ground within sixteen
blocks of his owner, and nothing in the game records who built a pen, so the radius the hazard guard
already uses is the honest stand-in for "home".
