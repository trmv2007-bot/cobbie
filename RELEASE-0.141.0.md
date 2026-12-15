# Cobbie 0.141.0 — the answers that need no model

Artifact: `cobbie-0.141.0.jar`.

Rishi played for seven minutes on his own hardware and model, and his verdict was "it is too stupid for
me to play". Some of that is the model. This release is the part that is not: questions about facts he
already holds. From `logs/latest.log`, 2026-12-15:

```
[10:06:49] <TRMV123> hello
[10:06:55] [CHAT] [Cobbie] i couldn't turn that into a step — tell me again in different words
[10:07:08] <TRMV123> what do u have?
[10:07:12] [CHAT] [Cobbie] i couldn't turn that into a step — tell me again in different words
[10:08:56] <TRMV123> scan the location and tell me if u find any caves
[10:09:00] [CHAT] [Cobbie] i couldn't turn that into a step — tell me again in different words
```

His bag is a list in a container, his position is a vector, his health is a number and his hunger is a
bar. None of that is a judgement, and none of it needs a 4B model — which got all three wrong. A
companion who answers "you're carrying 12 oak logs, 11 cobblestone and a stone pickaxe" instantly, in one
line, with no model call, sounds competent even when the model behind him is small.

## What is fast now

A question is answered from the game in the tick it arrives: no prompt, no plan, no batch window, no
throttle, and **no provider at all** — the fast path runs before the "my brain is not configured" check,
so it answers with the gateway and Ollama both down.

| shape (`q=`) | what a person types | the number, and where it is read from | what he says |
| --- | --- | --- | --- |
| `inventory` | "what do u have?", "what do you have", "what have you got", "what are you carrying", "what are you holding", "whats in your bag", "show me your inventory", "inventory", "bag", "do you have any food" | `CobbieEntity.inventoryTotal()` — the container and the hand counted once each | `i am carrying 24 items: oak_log x12, cobblestone x11, stone_pickaxe x1` |
| `position` | "where are you?", "where r u", "where you at", "what are your coords", "coords", "what is your position", "where do you stand" | `blockPosition()` and the dimension the body is in | `i am at 2 -60 2 in overworld` |
| `distance` | "how far are you?", "how far r u", "how far away are you", "how many blocks away", "what is the distance", "distance?" | the game's own `distanceToSqr` between the two bodies | `i am 9 blocks from you` |
| `doing` | "what are you doing?", "what r u doing", "what you doing", "what are you up to", "what are you working on", "what did you do" | `statusWord()` plus the runner's own `progress()` line | `i am walking - walk-to (0/1 done)` / `i am idle - nothing in hand (0 steps)` |
| `health` | "how are you feeling", "how is your health", "how much health do u have", "how many hearts do you have", "are you hungry", "are you hurt", "hp" | `getHealth()`, `getMaxHealth()`, `foodLevel()` | `my health is 20/20 and my food bar is 20/20` |
| `surroundings` | "what can you see", "what do you see", "whats around", "look around", "what is nearby" | the shipped `Sight.observe()` over the same snapshot the prompt uses | `open plains, sun is out` |
| `ore` | "is there any ore nearby", "any diamonds nearby", "do you see any iron", "ore" | `Nearby.scan`, 8 blocks, blocks whose registry id ends `_ore` or ancient debris | `there is 3 iron ore, 1 coal ore within 8 blocks, nearest 3 blocks out` |
| `water` | "is there water near you", "any water around", "how far is the water" | the game's water fluid tag, 8 blocks | `water 5 blocks out` |
| `cave` | "is there a cave nearby", "any caves around", "scan the location and tell me if u find any caves" | the game's own heightmap: `canSeeSky` on his square, and air blocks that cannot see the sky | `i am in the open, sky above me - 0 covered spaces within 8 blocks` then, under a roof, `i am under cover, no sky above me - 27 covered spaces within 8 blocks` |

Matching is on what a person types, not on one phrasing: shorthand (`u`, `ur`, `r`, `whats`, `im`), the
address word wherever it falls, apostrophes, and singulars and plurals. `what do u have?` — the exact line
from the log, with the `u` — is the inventory question.

Every answer states the number it read. `Nearby` states its own radius in the sentence, so "no ore within
8 blocks that i can see" is a claim with a boundary rather than a guess about the world.

## What falls through to the brain, on purpose

The fast path is deliberately narrow, and one line with an **action verb** in it never enters it:

| line | why it is not a fact |
| --- | --- |
| "cobbie mine that ore", "bring me 16 iron", "get me out of here" | an order, not a question. `mine`/`bring`/`get`/`go`/`fetch`/`drop`/`craft` … all disqualify the line |
| "where are you going", "how far can you go" | about what he is about to do, which is the runner's and the model's business |
| "look up obsidian", "search for how to make a pickaxe" | the wiki path already owns these |
| "how far is the village" | a distance to somewhere else is not a fact about the two of them |
| "hello there, say something friendly", "how are you", "are you ok", "do you want to play a game" | conversation, and a check-in deserves an answer rather than a health bar |
| anything longer than twelve words once the address words come out | a paragraph is not a question |

## The exact phrasing that does not work yet

Measured, not guessed: every line below returns `null` from `Facts.kind` today, so it goes to the model
and gets whatever the model gives it.

- **The world clock.** "what time is it", "is it night" — the world knows (`timeOfDay` is already in the
  snapshot) and nothing reads it.
- **The world's knowledge, as opposed to his body.** "where is the closest village", "what biome is this",
  "what is the weather".
- **A question with no "you" in it.** "how many hearts" alone, "where am i" (that is the asker's
  position, not his).
- **Creatures and hazards.** "any mobs nearby", "is there lava nearby" — `Sight` already recognises a
  zombie and calls lava out, but the fast path has no shape for asking.
- **A named thing's location.** "where is my stuff", "where did you put the iron" — the bag is the wrong
  answer and a search is the right one, so it stays with the brain.
- **"what's the distance to the village"** answers his distance from the asker: the word `distance` on its
  own is taken to mean between the two of them.
- **Anything typed without the trigger word** is unchanged: with the default `chat_mode=MENTION` a bare
  "what do u have?" never reaches the brain at all. Rishi's own config is `ALWAYS_LISTEN`, which is why
  the log has it without "cobbie" in front.

## Evidence

`./gradlew cleanTest test --no-build-cache --rerun-tasks`, merged tree (`origin/master` = 0.140.0):

```
73 classes, 613 tests, 0 failed, 6 skipped
```

`FactsTest` is 7 of those tests and none of them touch a game: they are the shapes, the shorthand, and —
the larger half — the lines that must **not** match.

`./gradlew runClientGameTest -PcobbieTests=CobbieFactsTest --no-build-cache --rerun-tasks`:

```
[gametest] summary: 1 passed, 0 failed of 1 — {CobbieFactsTest=ok}
[gametest] facts ok: 15 answers from the game, no plan, no model call, whole set in 4156 us
```

The class asks the four questions from the log through the real chat channel, with the provider
**unreachable** — brain state in the failure path prints `DISCONNECTED`. Every answer arrived one tick
after the client sent it, and each printed line is checked against a number the class read from the world:

```
facts asked "what do u have?" -> 1 tick(s): "i am carrying 24 items: oak_log x12, cobblestone x11, stone_pickaxe x1"
facts position: "i am at 2 -60 2 in overworld" (body at 2 -60 2)
facts distance: "i am 9 blocks from you" (world says 9 blocks)
facts idle: "i am idle - nothing in hand (0 steps)"
facts doing: "i am walking - walk-to (0/1 done)" (runner says "walk-to (0/1 done)")
facts ore: "there is 3 iron ore, 1 coal ore within 8 blocks, nearest 3 blocks out"
facts water: "water 5 blocks out"
facts cave: "i am in the open, sky above me - 0 covered spaces within 8 blocks" then "i am under cover, no sky above me - 27 covered spaces within 8 blocks"
```

Four ore blocks were placed by the class and counted in the answer; the water is a source block sealed in
the dirt two layers down; the roof is three-by-three stone over his own square, and the answer flips from
"in the open" to "under cover" because the game's heightmap says so. The idle answer's `0 steps` is
checked against the runner saying `none` first, so the number cannot be right by accident.

**No plan and no model call, per answer.** `ask` records `latestPlanId()` before and after each question
and fails if it moved; it reads `ActionTiming.last().modelCalls()` and fails if it is not zero. The log
per answer:

```
[metrics] t=6 fast answer q=inventory line="i am carrying 24 items: oak_log x12, cobblestone x11, stone_pickaxe x1"
[timing] chat->dispatch=0ms dispatch->reply=0ms reply->first step=0ms first step->settled=0ms settled->result=0ms steps=0 model calls=0
```

**The whole set inside one tick.** All nine shapes answered in one server-thread pass, stopwatch around it:
`4156 us` against a `50000 us` tick. The five body facts (bag, position, distance, doing, health) do not
touch the world at all; the four world questions each run one bounded 17×17×8 block scan.

**The split is auditable.** A hit writes `[metrics] fast answer q=<shape> line="<the words>"`; a line
that reaches the model writes `[metrics] fast pass words="…"`. The class asserts that all fifteen
questions it typed landed in the first bucket and **zero** in the second, so a matcher that grew too
greedy cannot look like an improvement. `/cobbie metrics` adds `Questions: N answered from the game with
no model, M line(s) went to the brain`.

## Where this sits against 0.140.0

0.140.0 stopped the narration repair from rewriting a question into "i couldn't turn that into a step";
a question was still answered by the model, with a prompt, a round trip and whatever it felt like saying.
This release answers the fact questions before the model is asked at all. The two are complementary: the
`OwnerIntent` gate still governs every line that does reach the brain.

## What this does not do

- No new verbs, no prompt change, no orders path, no coordinate fixes (HOME-415), no multiplayer, no voice.
- A fact answer is not stored as a conversation turn, so the next model call does not know he already said
  it. What he said is recorded on the body (`lastSpokenLine`), which is what a "did you tell me?" check reads.
- Nothing here was measured in a live session with Rishi in the chair. Everything above is a scripted
  owner in a gametest.
