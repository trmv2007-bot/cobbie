# Cobbie 0.142.0 — the rest of the facts

Artifact: `cobbie-0.142.0.jar`.

0.141.0 answered nine question shapes from the game and named, in its own release note, every question
that still fell through to the model: the world clock, the world's knowledge, a question with no "you"
in it, creatures, lava, and the location of a named thing. This release takes the seven of those the
game can answer from where he stands, and leaves the world's knowledge to the brain with the reason
written down.

The rule is unchanged: a question recognised here is answered in the tick it arrives — no prompt, no
plan, no batch window, no throttle, and **no provider at all**. A fact question must never cost a model
call, and it must never be answered with an intention.

## What is fast now

| shape (`q=`) | what a person types | the number, and where it is read from | what he says |
| --- | --- | --- | --- |
| `time` | "what time is it", "what's the time", "what time of day is it", "is it night", "is it night time", "is it day", "are we at night", "time" | `Level.getOverworldClockTime()` mod 24000 — the clock `/time set` changes and F3 reads, not game time — plus the shipped `WorldSnapshot.phase` bands | `it is 6000 on the world clock - day` / `yes, it is night - 18000 on the world clock (night)` |
| `biome` | "what biome is this", "what's this biome", "which biome is this", "what biome are we in", "what biome am i in", "what biome are you in", "biome" | `WorldPerception.biome(level, pos)` — the level's own biome at his square, the same read the prompt uses | `i am standing in plains (overworld)` |
| `mobs` | "are there mobs near", "any mobs nearby", "what mobs are around", "do you see any monsters", "is anything hostile nearby", "is it dangerous around here" | `Creatures.scan`, 16 blocks: the nearest `Mob` of any kind by the game's `distanceToSqr`, and every `Enemy` inside the radius | `the nearest is a husk, 6 blocks out - 1 hostile within 16 blocks, closest 6 out` |
| `that` | "what is that", "what's that", "what is this", "what is that thing", "what is that over there" | the nearest body the game can see, from the same scan; nothing alive in range is answered with nothing, and the question goes to the brain | `a husk, 6 blocks from me, and it is hostile` |
| `lava` | "is there lava near", "any lava around", "where is the lava", "lava", "how far is the lava" | `Nearby` now reads the game's lava fluid tag as well as water, 8 blocks | `lava 5 blocks out` |
| `stored` | "where is my chest", "where are my chests", "where is my furnace", "where did you put the wood", "where did you leave my iron", "where have you put my iron" | the memory entry is the index (`OperationalMemory`: a container he has used, a place the owner named, a station he worked at); the block is re-read at answer time, so the contents are the world's now, not the memory's then | `the chest at 6 -60 6 in overworld holds 7 oak_wood, 3 torch` |
| `whereami` | "where am i", "where am i at", "what are my coords", "my position" | the asker's own `blockPosition()` and dimension — the person's square, not his | `you are at 10 -60 6 in overworld` |
| `myhealth` | "how many hearts", "how many hearts do i have", "how much health do i have", "my health", "am i hurt" | `asker.getHealth()` and `getMaxHealth()`, printed as health and as hearts | `you are on 14/20 health - 7 of 10 hearts` |

Two of these are new reads, not new wording. `Nearby` gained a lava field in the same bounded scan it
already runs for ore, water and caves. `Creatures` is a new class: one entity query over a box around
him, the game's own `Mob` type for "a creature" and `Enemy` for "hostile", a straight-line distance
from the two bodies, and the radius stated in the sentence so "nothing hostile within 16 blocks" is a
claim with a boundary. "What is that" points at something only the asker can see, so the answer names
the nearest body without claiming it is the thing being looked at; with nothing alive in range there
is no answer, and the line goes to the brain rather than guessing at a hill.

## The matcher, and what it refuses

Every new shape has a refusal half, and the table in `FactsTest` lists 40 lines with 21 taken and 19
refused:

| line | why it is not a fact |
| --- | --- |
| "where is the closest village", "where is the village" | world knowledge. Finding a village is a search the mod does not perform, so the shape requires a possessive or a placement verb and these never enter the fast path |
| "what time do you go to bed", "is it time to go", "how much time do we have" | an intention or a duration, not the clock he can read |
| "what is the best biome", "which biome should we build in", "what biome did we pass" | a ranking, advice, or a past place — not the biome under his feet |
| "are there mobs", "are there mobs in the nether" | no radius: one names the world, the other names another dimension |
| "kill that zombie", "what mobs can you kill" | an order, caught by the same action-verb guard as before |
| "what is that noise", "what is this place" | not a body |
| "is lava dangerous" | a judgement |
| "put the wood in the chest" | an order. The question form "where did you put the wood" is the one exemption from the verb guard, and it is read before the guard because the words in front make it a question |
| "where is my stuff", "where did you put the stuff" | a noun that names nothing. The shape is not taken at all when no noun survives, so the line keeps going to the brain |
| "my health is low" | a statement, not a question about the bar |
| "where am i going", "where are you going" | about what he is about to do, which is the runner's and the model's business |

One matching bug went with this: an apostrophe used to become a space, so "what's the time" normalised
to "what s the time" and missed every shape. It is removed instead, so "what's" is "whats" is "what
is" — the contraction and the spelled-out question are the same question.

## What still falls through, and why

- **The world's knowledge.** "where is the closest village" is a question about somewhere else. He does
  not scan for structures, and this release does not pretend he does. It stays with the model.
- **The weather.** The level owns `isRaining()` and `isThundering()`, so "what is the weather" is a
  one-line read — but it is not one of the shapes this slice took, so it stays with the model for now.
  A later release can answer it from the same level state without a new instrument.
- **A ranking, a duration, advice.** "which biome is best", "how long until night", "where should I
  build" are judgements or arithmetic on a forecast, not facts he holds.
- **A container he has never used.** The stored shape answers from the memory, and the memory only
  knows containers he has opened or worked in (the take/put path writes it) and places the owner named.
  A chest the owner placed and he has never touched has no entry, so the question goes to the brain
  rather than to a search.
- **A memory from another dimension.** The location is still an answer and the line names the
  dimension, but the block cannot be re-read from where he stands, so that fact is the memory's.
- **"what is that" with nothing alive in 16 blocks.** The asker can see a mountain; he can only point
  at a body.
- **Anything typed without the trigger word.** Unchanged: with the default `chat_mode=MENTION` a bare
  question never reaches the brain at all.

## Evidence

`./gradlew cleanTest test`, merged tree (`origin/master` = 0.141.0):

```
73 classes, 619 tests, 0 failed, 6 skipped
```

`FactsTest` is 13 of those and none of them touch a game: the shapes, the shorthand, the table above,
and the larger half — the lines that must **not** match. The table's size is asserted, so a shape
cannot be quietly dropped from it.

`./gradlew runClientGameTest -PcobbieTests=CobbieFactsTest --no-build-cache --rerun-tasks`:

```
[gametest] summary: 1 passed, 0 failed of 1 — {CobbieFactsTest=ok}
[gametest] facts ok: 25 answers from the game, no plan, no model call, whole set in 6351 us
```

The run's own config carries no provider key, so every line above was answered with no brain at all.
The class asks 25 questions through the real chat channel, checks each answer against a number it read
from the world itself, and fails if a plan started or a model request went out:

```
facts night: "yes, it is night - 18000 on the world clock (night)" (clock 18000..18000, isDarkOutside=true)
facts time: "it is 6000 on the world clock - day" (clock 6000..6000)
facts biome: "i am standing in plains (overworld)" (level says plains)
facts mobs: "the nearest is a husk, 6 blocks out - 1 hostile within 16 blocks, closest 6 out" (husk at 6 blocks, type husk)
facts that: "a husk, 6 blocks from me, and it is hostile"
facts lava: "lava 5 blocks out" (lava at 5 blocks)
facts stored: "the chest at 6 -60 6 in overworld holds 7 oak_wood" then "the chest at 6 -60 6 in overworld holds 7 oak_wood, 3 torch"
facts whereami: "you are at 10 -60 6 in overworld" (owner at 10 -60 6)
facts hearts: "you are on 14/20 health - 7 of 10 hearts" (owner on 14.0)
```

How each number is checked, so it cannot be right by accident:

- **The clock.** `/time set midnight` and `/time set noon`, then the test reads
  `level.getOverworldClockTime()` on the server thread either side of the question and requires the
  answer's number to lie in that window; it also asserts the game's own `isDarkOutside()` at midnight.
  The clock in the answer is the game's, not the test's.
- **The biome.** The test reads the biome from the level at his square with `level.getBiome(...)` and
  requires the answer to name it — the answer does not go through the test's own path to get there.
- **The mob.** A husk and a cow are summoned with `NoAI`, so nothing moves. The test reads the husk's
  type off the body and its distance from the two bodies, then requires the answer to name both. A
  husk and not a zombie because a husk does not burn in daylight, and nothing in this fixture should
  die between the summon and the question.
- **The lava.** A source block sealed in the dirt, five across and two down; the test computes the same
  block-square distance `Nearby` states and requires the answer to round to it.
- **The container.** A chest the test places, fills from its own slots and writes the memory for
  through the production path (`WorldMemory.observeContainer`, what a take or a put does). The answer
  must name the chest's coordinates and the count in its slots; a second stack is added so the next
  answer is a different sentence about the same chest.
- **The asker.** The owner is moved to 14 health for the hearts question and their square is read
  either side of the position question; the answers name `14/20 health - 7 of 10 hearts` and the
  owner's own coordinates, not his.

**No plan and no model call, per answer.** `ask` records `latestPlanId()` before and after each
question and fails if it moved, and reads `ActionTiming.last().modelCalls()`. The whole class asserts
`fastPasses == 0` (no line went to the brain) and `fastAnswers >= 25`:

```
[gametest] facts metrics: 25 answered from the game, 0 passed to the brain, last timing chat->dispatch=0ms dispatch->reply=0ms reply->first step=0ms first step->settled=0ms settled->result=0ms steps=0 model calls=0
```

**The whole set inside one tick.** All 17 shapes answered in one server-thread pass, stopwatch around
it: **6351 us** against a 50000 us tick. That is one more block scan than 0.141.0 (lava) and two
entity scans (mobs and "what is that") on top of the four block scans the ore/water/cave/lava shapes
already run; a single question in production pays for one of those, not the set.

## Where this sits against 0.141.0

0.141.0 answered the questions about his body and his immediate surroundings. This release answers the
questions about the world in front of him — the clock, the ground he is standing on, what is alive
around him, what is burning, and where the thing he put away is — and the two questions about the
person talking to him. Together they are 17 shapes, and the split stays auditable: a hit writes
`[metrics] fast answer q=<shape> line="<the words>"`, a line that reaches the model writes
`[metrics] fast pass words="…"`.

## What this does not do

- No new verbs, no prompt change, no orders path, no brain change, no multiplayer, no voice.
- No model call was added to any fact answer, and none of these answers touches the conversation.
- A fact answer is still not stored as a conversation turn, so the next model call does not know he
  already said it. What he said is recorded on the body (`lastSpokenLine`).
- No weather, no village, no structure search.
- Nothing here was measured in a live session with Rishi in the chair. Everything above is a scripted
  owner in a gametest.
