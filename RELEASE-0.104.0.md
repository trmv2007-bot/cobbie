# Cobbie 0.104.0 — an order he cannot carry out is never born as a plan

Artifact: `cobbie-0.104.0.jar`.

0.103.0's sessions were full of plans that existed for one tick and died. The owner asked for a torch,
read a promise, then read a failure about a square with nowhere to stand, then read the same failure
counted back at them — and the failure asked the model for another attempt, which failed the same way.
Nothing in that sequence was wrong about the *world*: the square really had no room. What was wrong is
that the work was filed at all. A job nobody could begin is not a job that failed.

This release makes the refusal happen where the instruction is read, in his voice, once, with no plan id
behind it, and asks the owner a question when the words named no place at all.

## What the owner heard, before

The recorded 0.103.0 transcript (`CobbieBornFailingTest`, scripted brain, the reply a live model actually
wrote when it had understood the request and not the world):

```
cobbie put a torch down here
  [Cobbie] putting a torch down for you
  [Cobbie] partly done — 1 I couldn't manage — nowhere to stand to build
  [Cobbie] nothing else to do
  [Cobbie] couldn't put that down — nowhere to stand to build
  plan 1  light torch [failed) x2 — nowhere to stand to build at 0 0 0   FAILED
```

Four lines for one impossibility, a plan id for work that never had a chance, and a position in the
report — `0 0 0` — that no owner ever named. The TNT order beside it produced the guard's refusal, then a
*follow-up* plan attempt of the same doomed torch, and three model calls in total.

## The two causes

**The shape taught the placeholder.** `CobbiePrompt` rule 3 printed the reply shape with
`"x":0,"y":0,"z":0` in it, and `ActionParser` accepted all three zeroes for a position verb, noting only
that something was odd. A model with no position to give copied the template, and the mod took the origin
seriously.

**Nothing asked whether the work could begin.** `TaskRunner.start()` accepted any intent the parser kept
and created a plan; the world answered on the first `begin`, one tick later. By then the plan existed, the
record counted it, the narrator had a failure to report, and the report fed the model another turn.

## What changed

- **The parser drops a placeholder position.** All three coordinates zero is the shape's stand-in, not a
  place: the action is dropped for the eight verbs that need a position (`walk-to`, `mine`, `place`,
  `light`, `take`, `put`, `smelt`, `write`), and the plan carries `askedWhere()` so the brain asks instead
  of guessing. A real position may contain a zero; only all three at once, in a reply nobody gave
  coordinates for, is the template.
- **The prompt no longer shows the origin.** Rule 3's shape has no coordinates, rule 5 lists all eight
  position verbs and says in words that `0,0,0` is not a place: "that action is dropped and the owner is
  asked where".
- **One pre-flight question, asked once.** `TaskRunner.Executor.cannotStart(intent)` returns the sentence
  that stops a first step, or null. `TaskRunner` asks it in `start()` *and* in `append()` (the follow-up
  path the TNT order took), before the plan is created, counted or recorded. A refusal is one line, no
  plan id, and no report for the model to answer.
- **Only the first world-touching step.** Talk cannot fail, so a leading `answer`/`chat` is skipped and the
  first step that `provesWorld` is the one judged. The scan stops there deliberately: a later step may
  depend on an earlier one having done its work ("put a torch on the wall I am about to build"), and a gate
  that refuses *that* is worse than a plan that fails at step two with a report. The default is null, so
  every executor that cannot answer the question behaves exactly as before.
- **The refusal speaks in his voice.** `Narrator.spokenRefusal` runs the same scrub every spoken line gets,
  lower-cased, with the registry namespace stripped: the owner hears "i have no netherite_ingot to give
  you", never "I have no minecraft:netherite_ingot with me". The first cut of that scrub kept the wrong
  half of the id and turned `minecraft:dirt` into "minecraft"; `CobbieEndingsTest` caught it in one run
  (its failure cause is the item's name) and `NarratorTest` now pins the sentence. `deliver` also offers
  the work before it speaks, so the promise is replaced by the refusal rather than followed by one.
- **`ask()` stops after a refusal.** It speaks the sentence and starts no follow-up plan, which is what
  turned one refusal into three model calls.
- **The counter counts it once.** `Metrics.answered(tick, "refused: …")` and `Metrics.planRefused` record a
  refusal as an answer and a plan that was never born, so a refusal is neither an unanswered intervention
  nor a failed plan.

## The verb family, one row each

Each row is the reply shape a model writes when it has understood the request and not the world, driven
through the shipped chat → prompt → parse → gate path by `CobbieBornFailingTest` case 5. Every row must
produce: no plan id, the sentence in the third column, exactly one model call.

| verb | the reply | what the owner hears | plan |
| --- | --- | --- | --- |
| `mine` | dig `minecraft:stone` at a square that is air | `there's nothing there to dig` | none |
| `take` | take `minecraft:coal` from a square with no container | `there's nothing to take from there` | none |
| `put` | put `minecraft:cobblestone` into the same square | `there's nothing to put things in there` | none |
| `smelt` | cook `minecraft:iron_ore` with no furnace there | `there's no furnace there` | none |
| `write` | write `hello` on a square that is not a sign | `there's no sign there` | none |
| `fetch` | find `unobtainium` | `there is nothing i know of called unobtainium` | none |
| `give` | hand over `netherite_ingot`, not in the bag | `i have no netherite_ingot to give you` | none |
| `collect` | pick up coal with nothing on the ground | `there's nothing to pick up around here` | none |
| `attack` | fight `minecraft:zombie` with nothing allowed nearby | `nothing i am allowed to fight is nearby` | none |
| `equip` | wear `netherite_sword`, not in the bag | `i have no netherite_sword with me` | none |
| `place` / `light` | put a torch at a sealed square | `there's nowhere for me to stand and build that` | none |
| `walk-to` | walk into stone | `i cannot stand there` | none |

`walk-to` is not a chat row and cannot be made one: `ActionVocabulary.isWorldChanging` does not list
walking, so the brain classifies a reply whose only action is `walk-to` as talk, asks once more, and
answers "i couldn't turn that into a step — tell me again in different words". That is a pre-existing
classification, unchanged here, and it leaves the gate's `walk-to` refusal to be proven where a `walk-to`
really is offered — `CobbieAlreadyDoneTest` ("walk into that stone") and `CobbieTerrainTest` ("a
destination inside stone"), both driven through `offerPlan` and both green in this slice.

## What this deliberately does not gate

The gate covers fifteen verbs: `place`, `light`, `mine`, `walk-to`, `take`, `put`, `smelt`, `write`,
`collect`, `attack`, `use`, `fetch`, `give`, `equip`, `drop`. It does **not** cover the bag and station
verbs — `repair`, `dye`, `enchant`, `anvil`, `grind`, `smith`, `weave`, `map`, `brew`, `farm`, `breed`,
`trade`, `board`. Those still become plans and fail on their first tick with a report, which is the old
behaviour. They were left out on purpose: each needs its own question about a station's contents or an
item's shape, and a gate that guesses at a station it has not read is the same class of bug it exists to
prevent. `cannotStart` returns null for them, which is the honest answer — "I have not asked".

## Evidence

**Unit tier** — `cleanTest test` on this tree: **54 classes, 472 tests, 0 failed, 0 errors, 6 skipped**
(the six opt-in live checks). 472 was 463 before the slice: `StartGateTest` adds 5, `ActionParserTest`
adds 3, and `NarratorTest` adds the namespace sentence.

**In-game tier** — one client, `-PcobbieTests=Terrain,Container,Describe,AlreadyDone,Endings,Permission,BornFailing,MetricsGate`,
`--no-build-cache --rerun-tasks`: **8 passed, 0 failed of 8**. The class count is asserted because a green
summary over zero classes is the trap this project already fell into twice.

**The gate still passes its scripted session** — `CobbieMetricsGateTest`, 5980 ticks of the shipped
cadence with a scripted brain, reports "three behaviours completed: [MINE, BUILD, REPLENISH]", a separation
return inside the budget (max 22 of 24 blocks, no gaps), and the hazard guard's refusal counted once:
`Plans: 5 started, 5 completed, 0 failed, 0 abandoned, 1 refused; unfinished 0 of 5` and
`Hazards: 1 attempted, 1 refused by the guard`. The refusal is in the refused column, not the failed one,
which is the whole claim of this release measured by the instrument rather than asserted by it.

**Fixtures that had to change, and why.** Four in-game classes asserted the old ending, and each change was
made for the reason named here, not to make a green:

- `CobbieDescribeTest` read `lastPlan()` after an impossible ask; now there is no plan to read, so it reads
  the refusal and asserts that no plan appeared.
- `CobbiePermissionTest` cases 3 and 5 asserted a plan whose *step* carried the guard's refusal; the guard
  now refuses before the plan, so they assert the plan-free refusal. Its case 4 also failed for a reason
  that had nothing to do with this slice — a relative owner teleport left the owner 15 blocks from the TNT
  square instead of 24, inside the 16-block radius, so the "allowed" case was refused by geometry. The
  fixture now places the owner 30 blocks from the square and asserts the measured distance.
- `CobbieEndingsTest`'s retry-budget case drove the budget with a `place` of material he did not have —
  which is now refused before the plan exists, so it can no longer demonstrate a loop. The fixture now
  makes the ask while the dirt is in his bag and empties the bag before the first attempt: the plan
  starts, every attempt fails on the same missing dirt, and the budget is spent exactly as before.
  Occupying the square cannot be used for this: `replan` moves a place one square over — the rule it
  exists for — so the plan would simply succeed next door.
- `CobbieAlreadyDoneTest` and `CobbieTerrainTest` now assert the pre-plan refusal and that he did not move.

`CobbieEndingsTest` also gained a door-refusal arm in its refusal table: a refusal that names no cause is
still a shrug, and the table now says so.

## What is still unproven

1. **A real model's words on the new prompt.** Every row above is scripted: the reply shapes are the ones
   live sessions produced, but no live model has been asked with the rewritten rule 3 and rule 5. Whether
   a model with no position to give now says "where?" instead of copying a shape that no longer has a
   placeholder is a session question, not a harness one.
2. **The bag and station verbs.** Thirteen verbs are still capable of being born failing (the list above).
   The audit entry names them; closing them is the next slice.
3. **A person playing it.** No owner has run this build. Everything here is a harness, a scripted scene, or
   a journal written by a test.
