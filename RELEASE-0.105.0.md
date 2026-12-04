# Cobbie 0.105.0 — the thirteen station verbs stop dying on their first tick

Artifact: `cobbie-0.105.0.jar`.

0.104.0 refused an impossible instruction where it was read, for fifteen of the twenty-eight verbs, and
named what was left: the thirteen bag and station verbs still became plans and died on their first tick.
This release asks each of the thirteen one question before the plan exists — **is the thing this verb
needs actually there?** — and refuses with one sentence when it is not.

The question is asked of the same finder the run itself uses, so the gate cannot refuse work the verb
would have done, and the verb cannot accept work the gate called impossible. That is the whole safety
argument, and it is why no new distance was invented.

## What the owner hears now

Each row is the reply a model writes when it has understood the request and not the world, driven through
the shipped chat → prompt → parse → gate path by `CobbieBornFailingTest` case 6. Every row produced no
plan id, the sentence in the fourth column, and exactly one model call.

| verb | the reply | what it must be able to see | what the owner hears | plan |
| --- | --- | --- | --- | --- |
| `repair` | `repair` `diamond_sword` | two damaged copies of the same thing in his bag — this verb has no station | `i need two damaged diamond_sword to mend one` | none |
| `dye` | `dye` `red` on `leather_boots` | a red dye and something for it to colour — no station | `i have no red dye` | none |
| `enchant` | `enchant` `diamond_sword` `low` | an enchanting table | `i need an enchanting table and there is none near me` | none |
| `anvil` | `anvil` `iron_sword` | an anvil — any of the three `AnvilBlock` states | `i need an anvil and there is none near me` | none |
| `grind` | `grind` `diamond_pickaxe` | a grindstone | `i need a grindstone and there is none near me` | none |
| `smith` | `smith` `diamond_pickaxe` `netherite_ingot` | a smithing table | `i need a smithing table and there is none near me` | none |
| `weave` | `weave` `creeper_banner_pattern` `red` | a loom | `i need a loom and there is none near me` | none |
| `map` | `map` `filled_map` `paper` | a cartography table | `i need a cartography table and there is none near me` | none |
| `brew` | `brew` `nether_wart` | a brewing stand: the square he named, or one within the search | `i need a brewing stand and there is none near me` | none |
| `farm` | `farm` `wheat` | a crop the game says is ripe | `there are no crops near me to harvest` | none |
| `breed` | `breed` `cow` | two grown animals of that kind | `i cannot see any cow to breed` | none |
| `trade` | `trade` `bread` | a villager | `there is no villager near me to trade with` | none |
| `board` | `board` `boat` | an empty boat or minecart | `there is no boat or minecart near me to get into` | none |

`board` was **not** a chat row before this release: `ActionVocabulary.isWorldChanging` did not list it, so
a reply whose only action was boarding was read as talk and never reached the plan gate. The vocabulary's
own `NO_WORLD_CLAIM` note already said being carried is a fact about his body in the world; the set now
agrees, which is what makes the thirteenth row possible at all. `walk-to` is still outside that set, for
the reason 0.104.0 gave: its refusal is proven where a walk really is offered (`AlreadyDone`, `Terrain`),
never as a chat row.

## The same thirteen with their station standing

A refusal that fires while the station is present would be worse than the original bug, so each allowed
row places the thing the refusal row was missing, asks again through `offerPlan`, and requires a plan that
exists and finishes `COMPLETED`. The assertion is the plan, not the verb's world effect; the world effect
is asserted by the verb's own class, which is also run and named under Evidence.

| verb | what is placed or given | result |
| --- | --- | --- |
| `repair` | two damaged diamond swords | plan, `COMPLETED`, one mended sword |
| `dye` | white dye and leather boots | plan, `COMPLETED`, dyed boots |
| `enchant` | enchanting table, sword, lapis, levels | plan, `COMPLETED`, sword enchanted |
| `anvil` | **`minecraft:damaged_anvil`**, sword, sharpness book, levels | plan, `COMPLETED`, book applied |
| `grind` | grindstone and an enchanted pickaxe | plan, `COMPLETED`, enchantment removed |
| `smith` | smithing table, pickaxe, template, ingot | plan, `COMPLETED`, pickaxe upgraded |
| `weave` | loom, banner, red dye, creeper pattern | plan, `COMPLETED`, patterned banner |
| `map` | cartography table, filled map, paper | plan, `COMPLETED`, map zoomed |
| `brew` | a brewing stand **14 blocks away, named by square** — outside the ordinary 12-block search | plan, `COMPLETED`, awkward potions |
| `farm` | ripe wheat and seeds | plan, `COMPLETED`, wheat harvested and resown |
| `breed` | two grown cows and wheat | plan, `COMPLETED`, a calf |
| `trade` | a farmer with an emerald-priced offer and 16 emeralds | plan, `COMPLETED`, the purchase |
| `board` | an empty boat | plan, `COMPLETED`, he is a passenger |

The damaged anvil is the point of the state question: the game treats all three anvil blocks as anvils,
so a chipped or damaged one is **present**, not missing. The gate asks `instanceof AnvilBlock` and lets it
through, and the allowed row uses the most damaged state the game has.

## The reach: four numbers, not one — and the one verb that had two

The family has never had one notion of "near", and inventing one here would have refused work the running
verbs accept. Each gate asks the verb's own finder, so each keeps the verb's own reach:

- **a station**: `BlockPos.betweenClosed(base.offset(-12, -6, -12), base.offset(12, 6, 12))` — inclusive
  block coordinates, 12 horizontally and 6 vertically around his feet.
- **a vehicle**: entity bounding boxes intersecting `new AABB(blockPosition()).inflate(10)`, nearest first.
- **an animal or a villager**: entity bounding boxes intersecting `getBoundingBox().inflate(8)`.
- **a crop**: inclusive block coordinates, 4 horizontally and 2 vertically.

The finding this slice records: **brewing was the only verb whose reach was not a single constant.** It
used the square the owner named when a stand stood there, and otherwise a 12-block search. Both paths now
go through one `brewingStandFor(intent)`, used by the run and by the gate, and the allowed row proves the
named-square path still works 14 blocks out — a square the ordinary search would **not** have found. The
ordinary search is proven by `CobbieBrewTest`, which asks with `0,0,0` at an adjacent stand. No second
number was added anywhere.

Four radii for four kinds of thing is not the same defect: a station is a block, a boat is an entity, an
animal is an entity with a different question, and a field is a block area measured tighter. Collapsing
them would have widened three verbs' behaviour for no proven benefit, and a gate that outweighs its verb
is the failure this slice exists to prevent.

## A damaged station is not a missing one — one line per verb

| verb | what the game says about state |
| --- | --- |
| `repair` | damage is the **requirement**, not a defect: `isDamageableItem`, damage > 0, not broken. A pristine pair is refused by the same sentence, because there is nothing to mend. |
| `dye` | no state. |
| `enchant` | no damage state. Bookshelves change what the table offers, not whether it works. |
| `anvil` | `anvil`, `chipped_anvil` and `damaged_anvil` are all `AnvilBlock` and all work. The allowed row uses `damaged_anvil`. A "Too Expensive!" refusal is the menu's price, not the block's state, and remains the run's answer. |
| `grind` | no damage state. |
| `smith` | no damage state. |
| `weave` | no damage state. |
| `map` | no damage state. |
| `brew` | no damage state; the stand's bottle-slot blockstate properties are cosmetic, and an empty stand is a station. |
| `farm` | `CropBlock.isMaxAge`. A field of seedlings is present and not ready: `nothing is ripe yet — N crop(s) are still growing`, never `no crops`. |
| `breed` | `isBaby` false for grown. A cooldown is deliberately left to the run: in this version `canFallInLove` still answers true after a birth (documented in `CobbieBreedTest`), so a gate that guessed "cooldown" would invent a diagnosis the game does not give. |
| `trade` | no damage state. An exhausted offer book is the run's first-tick answer, not the villager's absence. |
| `board` | no damage state. A boat already carrying someone is not chosen, because the finder's empty-passenger filter is the same query both paths use. |

## What this deliberately does not gate

The gate's contract is narrow and worth saying plainly: **it stops a plan when the target or station the
verb must work on is not there.** It does not predict whether the whole task can succeed. What is in his
bag or his levels is still answered by the executor on its first tick, with the sentence it already had:

- no lapis or levels at the enchanting table, no level cost at the anvil, no book that fits the sword;
- no wheat or the wrong food for the animals, a cow that declines it, a baby pair;
- no banner, pattern or dye, no paper or map, no bottle or blaze powder;
- a villager that does not sell the item, has sold out of it, or a price he cannot pay;
- a boat that refuses him, a stand that refuses the reagent.

Those are one tick and one sentence, not a promise followed by a failure — but they are still a plan that
fails, and this release does not claim otherwise. `repair` and `dye` are the two exceptions on the other
side: they have no station at all, so the pair of damaged things and the dye are their target, and those
are gated. The taxonomy is operation target (gated) versus consumable resource (not gated), and it is the
same taxonomy 0.104.0 used when it left this family out.

## Evidence

**Unit tier** — `cleanTest test` on this tree: **54 classes, 472 tests, 0 failed, 0 errors, 6 skipped**
(the six opt-in live checks). No unit class was added: every question in this slice needs a world.

**In-game tier** — one client, `-PcobbieTests=BornFailing,Endings,CraftTest,BreedTest,FarmTest,EnchantTest,AnvilTest,AnvilEnd,GrindTest,SmithTest,LoomTest,CartographyTest,BrewTest,TradeTest,RideTest,EvidenceTest,MemoryWorldTest,StationTest`,
`--no-build-cache --rerun-tasks`: **18 passed, 0 failed of 18** (the class count is asserted, because a
green summary over zero classes is the trap this project already fell into twice).

The eighteen are the classes this change can affect, by name: `BornFailing` (cases 6–7), `Endings` (its
refusal table already covered all thirteen and now takes the pre-plan branch), `CraftTest` and
`EvidenceTest` (repair and dye allowed cases), `EnchantTest`, `AnvilTest`, `AnvilEnd`, `GrindTest`,
`SmithTest`, `LoomTest`, `CartographyTest`, `BrewTest`, `TradeTest`, `BreedTest`, `FarmTest`, `RideTest`,
`MemoryWorldTest`, and `StationTest`. Each station verb's own class asserts the world effect the allowed
row only reaches: the enchanted sword, the applied book, the stripped pickaxe, the upgraded pickaxe, the
patterned banner, the zoomed map, the awkward potions, the calf and the spent wheat, the villager's use
counter, and the passenger list. The allowed rows' own reports show the effect in the same run:
`harvested 1 ripe wheat and replanted them all`, `fed a pair of cow and a young one was born`,
`bought 4 minecraft:pumpkin_pie for 1 emerald`, and `in the Oak Boat`.

**Fixtures that had to change, and why.**

- `CobbieBreedTest` arm 2 (one grown cow) and `CobbieFarmTest` arm 2 (a field of seedlings) asserted a plan
  whose first tick failed. One grown cow is the pair not being there, and a field of seedlings is a station
  that is present and not ready, so both are now refused before the plan, with the same sentences. Neither
  arm lost its substance: the refusal still has to name the second cow / the unripe field, and nothing is
  spent.
- `CobbieMemoryWorldTest` case 4 expected a `put` at a chest the world no longer holds to become a plan
  whose report said "nothing to put things in". That refusal moved in front of the plan in 0.104.0
  (`takeCannotStart`), in a class that slice did not run; this slice runs it and fixes the stale fixture.
  The claim is unchanged: the memory is a hint, the verb refuses, and the iron does not move.
- `CobbieEndingsTest`'s farm arm expected `settledPlan` for a field with nothing ripe; it now reads the
  refusal itself, which is the same claim one step earlier.
- `ActionVocabulary.WORLD_CHANGING` now contains `board`. No behaviour other than chat classification
  changed: a reply whose only action is boarding now reaches the plan gate instead of being answered as
  conversation.

**The second opinion.** The design was audited by ChatGPT (Think) before the code was written. Three of
its findings changed the slice: (1) the release claim had to be narrowed to the target/station contract or
the bag checks had to move in too — the contract above is the answer, and the "does not gate" list is the
honest half; (2) brewing's named-square path must survive the unification, which is why the allowed brew
row is a named stand 14 blocks out rather than the adjacent one; (3) `board`'s chat classification was a
real routing defect, so it is fixed rather than documented around. Two of its demands were not taken, with
reasons: boundary/diagonal/loaded-chunk fixtures for every finder would test the finder, not gate/run
parity, because both call the same finder and the same constants — the four pre-existing searches are
already exercised by the verbs' own classes; and `canMate` pair proximity is not the executor's question,
because the run pairs the first two grown animals in its own radius and calls `spawnChildFromBreeding`
after feeding, so `canMate` is a post-feeding check, not a pre-plan one. Its "station found is not
operation can start" objection is accepted and is the reason the contract is stated instead of a broader
claim.

## What is still unproven

1. **A real model's words on these thirteen.** Every rejection row is scripted with the reply shape a
   model writes. No live model has been asked for a station verb in an empty yard.
2. **A person playing it.** No owner has run this build; everything is a harness, a scripted scene, or a
   journal written by a test.
3. **The bag's own first-tick refusals**, by design: the list above is still plans that fail once. Closing
   those means moving consumable-resource questions into the gate, which is a different slice with a
   different failure mode (a resource can be acquired later, a station cannot).
4. **A breeding cooldown.** `canFallInLove` is not a reliable cooldown in this version, and the gate does
   not pretend it is.
