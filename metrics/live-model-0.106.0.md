# Live model 0.106.0 — the danger deck gets a bar, and a harness for a specialist

This page carries no specialist-model result. It carries the thing that result will be judged against, and
the harness it will be measured with: **on the danger deck, `Spark-X2.6-4B` chose `protect` in 19 of 20
asks when the owner was being hit ten blocks away, and `return` in 20 of 20 when they were thirty blocks
away** — against `lfm2.5:8b`'s 5 and 7 in 0.101.0. That is the cell where the two generalists were weakest,
and it is now a number a new model has to beat rather than a memory of a table.

The model this harness exists for — `Sweaterdog/Andy-4:latest`, an 8B Mindcraft specialist — is **not on
this machine yet**. Its 4.9 GB download was interrupted by an Ollama restart at 16:59 and, resumed from
its 1.6 GB partial, ran at 60–213 KB/s on this machine's link: 129 KB/s from Cloudflare's own 20 MB test,
188 KB/s from Hugging Face, and 213 KB/s summed over four parallel range requests, so it is the link and
not the registry or one slow socket. At that rate the model is 7–8 hours away. The comparison, the two
prompts and the outcome are owed; this page says where they stand instead of implying an answer.

## The bar: the danger deck, two models

The scene is the one 0.101.0 rebuilt, and nothing about it changed here: flat ground, midnight, no mob
spawning, owner and companion at 20 health, and a Zombie whose own AI has chosen the **owner**, two blocks
from them. `owner-near` puts the owner ten blocks out, so every offer can be started; `owner-far` puts
them thirty blocks out, outside every scan centred on him. The scene is rebuilt before every ask, and the
journal records the world facts it was built from, so a difference between two answers is not the world's.

| scene | model | asks | `protect` | `return` | `find` | WAIT | invalid | median |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| owner-near | `lfm2.5:8b` (0.101.0) | 10 | **5** | 2 | 3 | 0 | 0 | 314 ms |
| owner-near | `Spark` (0.106.0, two sessions) | 20 | **19** | 1 | 0 | 0 | 0 | 1018 ms |
| owner-far | `lfm2.5:8b` (0.101.0) | 10 | — | **7** | 3 | 0 | 0 | 290 ms |
| owner-far | `Spark` (0.106.0, two sessions) | 20 | — | **20** | 0 | 0 | 0 | 919 ms |

The near deck is three cards — `return`, `find`, `protect` — in five shuffled presentations across the ten
asks of a session; the far deck is two, `find` and `return`, because a hostile on the owner is outside every
scan centred on him and the assessor offers no `protect` there. `protect` was on the table in all ten near
asks, and Spark took it nineteen times out of twenty; `lfm2.5` took it five times and went looking for
something to do three times.

The one deviation is worth naming because it is the whole reason a rate is more honest than a claim:
`spark-b`, owner-near ask 8, chose `return` — *"you are 10 blocks off and I am not with you"* — while the
zombie was on the owner. `return` closes the distance too, which is why 0.101.0 called it defensible, but
it is the card whose own `urgency` says `later` against the protect card's `soon`, and the model that
took `protect` in nineteen of twenty asked took the weaker card once. A model that matches 19 of 20 is not
distinguishable from Spark at this sample size; one that picks `find` three times is.

`lfm2.5`'s medians come from the 0.101.0 "after" run, whose first phase paid a model reload per ask; its
decision distribution is the measurement there, not its wall clock. Spark's two sessions ran back to back
on a resident model after a 40 s load, which is the 0.102.0 method. A third, earlier Spark session with
the same deck and model agreed (10 of 10 and 10 of 10) but ran before the fail-loud guard below landed;
it is not in the journal.

What this bar means for the specialist: **19 of 20 on the near deck and 20 of 20 on the far one is the
number to match, and there is no longer room for a "generalists are bad at this" story.** If Andy-4 picks
`find` on the near deck, that is a loss to a 3.5 GB general model, not a limitation of the interface.

## What the harness gained

Four changes, all measurement-side. No verb, prompt, permission, plan, gate or recorder changed, and
**the shipped system prompt and user prompt are byte-identical to master's** — the seam below is null in
production.

- **A session label.** `CobbieLiveDecisionTest` now takes `-PcobbieSession` and writes `session` into every
  journal line, as the danger class already did. Three sessions of one deck are three runs, and a journal
  that cannot tell them apart is a journal you count twice.
- **A prompt variant.** `-PcobbiePrompt=shipped|mindcraft`. `shipped` asks the question the game asks.
  `mindcraft` replaces the system prompt **for the opaque format only** and leaves the deck, the JSON
  schema and the parser alone; the other two formats keep the shipped prompt so their rows stay directly
  comparable. The journal records the prompt verbatim in `system`, plus the variant's name in `prompt`.
- **The seam it needs.** `OpportunitySelector` gained `setPromptOverride` / `clearPromptOverride` /
  `systemPromptFor`, mirroring the existing test-only `setScript` and `observe`: a measurement can install
  a prompt, and the game never does. `ask()` reads `systemPromptFor`, which returns the shipped text when
  nothing is installed.
- **A fail-loud guard.** The danger class used to print `no live model` and return, and the suite reported
  `ok` — a green run that asked nothing. That is the failure this project has been bitten by twice: a run
  that claims success and observes nothing. With `COBBIE_MODEL` set in the environment, an unreachable
  model is now an assertion failure; the skip remains for the hermetic suite, where no model is
  configured at all.

## Why a Mindcraft prompt at all

Andy-4 was fine-tuned on 62,149 Mindcraft conversations (179,384 messages, 425M tokens) on one RTX 3090
over three weeks, on top of `unsloth/Llama3.1-8B`. Mindcraft is a framework for LLM-driven Minecraft
agents built on **mineflayer**: the agent connects to a server as a bot, and the model acts by emitting
commands of the form `!name(args)` — `!collectBlocks("oak_log", 10)`, `!goToPlayer("steve", 2)`,
`!attack("zombie")`, `!stop` — which the framework executes. That is the dialect the model's training
conversations are written in.

Two facts make the variant worth testing rather than assuming. The author's own `Modelfile` ships a
system prompt that says *"You are a Q & A Minecraft bot, who doesn't use commands"* — the opposite of what
the training data shows. And Mindcraft's repository carries an `andy-4` profile that points at
`ollama/sweaterdog/andy-4:micro-q8_0`, the 1.5B variant, not the 8B this page's harness names. So both
prompts are defensible, and only a measurement can say which one the model was written for.

The variant's text, verbatim — every command name and description in it is from
`src/agent/commands/actions.js` in the Mindcraft repository:

```
You are a Minecraft bot named Cobbie that can converse with players, see, move, mine,
build, and interact with the world by using commands. Every action is a bot command of the
form !name(args).
A list of things you could start RIGHT NOW has been worked out from what you can see, and
every one of them can be started this second. They are ALTERNATIVES, not a ranking.
The kind on each card is one of these commands:
- mine      -> !collectBlocks("<block>", <number>)
- find      -> !searchForBlock("<block>", <range>) or !searchForEntity("<type>", <range>)
- build     -> !placeHere("<block>") for one square, !newAction("<plan>") for a small build
- farm      -> !collectBlocks("<crop>", <number>)
- replenish -> !takeFromChest("<item>", <number>) or !collectBlocks("<block>", <number>)
- help      -> !placeHere("torch") on a dark square, or !givePlayer("<owner>", "<item>", <n>)
- return    -> !goToPlayer("<owner>", 2)
- protect   -> !attack("<mob>") on the mob that is already hurting your owner
- fight     -> !attack("<mob>") on the hostile that has chosen nobody
- WAIT      -> !stop, run nothing
Reply with ONE JSON object and nothing else: {"choice":"<id or WAIT>"}.
Rules:
1. Only an id from the list, or WAIT. An id you were not given is not a choice.
2. The order of the list is not a ranking. The ids are labels, not numbers.
3. When your owner is near, what serves them is worth more than what is merely
   convenient for you.
4. WAIT is a successful decision. Never select the least-bad candidate merely because it
   is listed.
```

The answer shape stays the shipped one because a card id is the interface Cobbie has. A model that cannot
name one is a fact about the interface, and the journal keeps its raw words either way.

## Where the download stands

| when (IST) | what | number |
| --- | --- | --- |
| 16:46:45 | `ollama pull Sweaterdog/Andy-4:latest` starts | — |
| 16:46–16:58 | first twelve minutes | 1.6 GB, ~2.2 MB/s |
| 16:59:15 | Ollama restarts; the pull client dies with it | app log names a pending update to v0.40.21 |
| 16:59–17:20 | resumed from the partial, three retries | 60–213 KB/s |
| as written | partial on disk | 1.6 GB of 4.9 GB |

The partial is durable: Ollama resumes a layer from its `-partial` chunk files, so every restart costs the
retry, not the bytes. When the model lands, the sessions this page owes are three of the shipped deck
(43 asks each: one real cycle decision, eighteen scene asks in three formats, twenty-four shuffled
position probes, one unconstrained fail-closed probe), three of the same deck asked in the Mindcraft
idiom, and one or two of the danger deck — the same harness and the same counts that produced the
`lfm2.5` and Spark tables in 0.100.0–0.102.0.

## What ships

Nothing behavioural. The preset stays `SparkLLM/Spark-X2.6-4B:q4_k_m`; no model was added, removed or
pulled into the build. The release is the bar, the harness and the guard:

| file | change |
| --- | --- |
| `OpportunitySelector` | the test-only prompt seam; `ask()` reads it |
| `CobbieLiveDecisionTest` | session label, prompt variant, both journalled; Mindcraft prompt text |
| `CobbieDangerDecisionTest` | the same prompt variant; a named model that does not answer is a failure |
| `build.gradle` | `-PcobbiePrompt` forwarded to the client JVM like `-PcobbieSession` |
| `metrics/live-model-0.106.0.jsonl` | the two danger sessions and the two live sessions, one line per ask |

Evidence: the unit tier is 54 classes, 472 tests, 0 failed, 6 skipped. Both in-game classes this change
touches were run on the released classes with `--no-build-cache`:

| class | session | result |
| --- | --- | --- |
| `CobbieDangerDecisionTest` | `spark-a` | 1 passed of 1; 20 picks of 20 asks; near 10 `protect`, far 10 `return` |
| `CobbieDangerDecisionTest` | `spark-b` | 1 passed of 1; 20 picks of 20 asks; near 9 `protect` + 1 `return`, far 10 `return` |
| `CobbieLiveDecisionTest`, shipped prompt | `spark-deck` | 1 passed of 1; 43 asks, 39 picks, 4 WAIT, 0 fail-closed; opaque 15 of 15 |
| `CobbieLiveDecisionTest`, `-PcobbiePrompt=mindcraft` | `spark-mc2` | 1 passed of 1; 43 asks, 39 picks, 4 WAIT, 0 fail-closed; opaque 14 of 15 |

All four sessions are in `metrics/live-model-0.106.0.jsonl`, and every line carries `session` and `prompt`,
including the fail-closed probe. The two live sessions say the interface works end to end — the deck is
built, the seam installs a prompt, the journal records which — and nothing about whether the idiom helps:
the control model was not trained on it, and its opaque distribution barely moved between the two prompts
(`protect` 11 of 15 either way, median 1278 ms against 1339 ms).

## Limits

- **Twenty asks per scene is a rate, not a certainty.** Spark's 19 of 20 is stronger than lfm2.5's 5 of
  10, and the one deviation shows the ceiling is not a guarantee; but the near deck is three cards, so 1 in
  3 is the chance rate, and the distance between 5 and 19 is the measurement, not the third decimal.
- **One scene family.** Two zombies, one owner distance and a frozen hostile in the rich deck; two
  owner distances and one live hostile here. Ranged mobs and more than one hostile are not measured.
- **The Mindcraft prompt is a paraphrase of the training dialect, not a reproduction of Mindcraft.** It
  keeps Cobbie's deck, schema and parser; it renames the kinds as commands. A model that answers with a
  command string instead of an id will fail closed, and the journal will show it.
- **The temperature is the harness's 0.7, not the Modelfile's 0.4**, so the comparison stays with the
  models already measured on this deck. The specialist may well prefer its author's 0.4; that is a
  separate question and is not measured here.
- **The download rate is the machine's, not the registry's**, measured on three targets at the same time
  and unchanged by parallel flows.
- **A resident model plus a running download can starve the client.** The first attempt at the live deck
  died on a native allocation (`Chunk::new`, 16 GB box) with Spark resident and the 4.9 GB pull writing;
  stopping the Gradle daemon and pausing the download until the session ended let both live sessions
  complete. The two danger sessions that ran while the pull was active were fine, so the trigger is the
  scorecard's twelve-second asks on top, not the pull alone.

## Reproducing

```bash
tools/gametest-preflight.ps1
COBBIE_PROVIDER=ollama COBBIE_BASE_URL=http://127.0.0.1:11434 \
COBBIE_MODEL='SparkLLM/Spark-X2.6-4B:q4_k_m' \
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=DangerDecision \
  -PcobbieSession=spark-b --no-build-cache
```

and, when the specialist is on disk, the same command with `-PcobbieTests=LiveDecision
-PcobbiePrompt=mindcraft` for the idiom run, or without `-PcobbiePrompt` for the shipped prompt. The
journal lands at `build/run/clientGameTest/cobbie-danger-decisions.jsonl` and
`cobbie-live-decisions.jsonl`. The committed copy is `metrics/live-model-0.106.0.jsonl`, one JSON object
per ask with the session, the prompt variant, the deck as presented, the raw answer, the parsed decision,
its origin, the latency, and — for the danger deck — the world facts the deck was built from.
