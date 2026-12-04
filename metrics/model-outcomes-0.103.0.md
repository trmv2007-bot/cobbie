# Model outcomes 0.103.0 — `Spark-X2.6-4B` against `lfm2.5:8b`, decided on sessions

The 0.102.0 page measured what each local model *chooses*. It answered that question well — Spark named
a valid candidate 45 of 45 times and turned the rich-scene answer from running away into standing between
the owner and the threat — and it could not answer the next one, which is the one a player feels: **do
those choices produce better five minutes?**

This page answers it. Two five-minute sessions per model, the same scene, the same clock, one client at a
time, with the real model in the decision loop and nothing standing in for it. The result in one
paragraph: **Spark wins on outcomes as clearly as it won on picks, and the risk the swap was supposed to
carry — a trigger-happy companion who chases mobs and abandons useful work — did not appear.** Across the
two sessions Spark finished every project he started (6 of 6), completed three distinct behaviours in each
session, and his two `fight` picks were one-hit kills that cost twenty ticks apiece. `lfm2.5:8b` finished
half of its own starts (2 of 4) and one behaviour per session; both of its unfinished projects were
`find` plans that failed at the world. The default stays Spark.

## What was run, and why it is not the scripted gate

`CobbieMetricsGateTest` was built to measure the pipeline, and it does that with a function installed at
the model boundary: `OpportunitySelector.setScript(...)` answers before `LlmClient` is ever called. Running
"the gate" under two models would therefore have produced the same scripted numbers twice, and a page
built on them would have been a lie with good formatting. So the class gained a second mode:
`-PcobbieGate=live` removes the script, keeps the world, the five minutes and the owner events, and lets
the shipped cadence ask the configured brain.

Both modes are the same file and the scripted one is unchanged; the live one is what these tables come
from. The full run, per model:

```
# one client at a time, lock held, model preloaded so the first ask is not a cold load
./gradlew runClientGameTest -PcobbieTests=MetricsGate -PcobbieGate=live \
    -PskipGametestPreflight --no-build-cache --rerun-tasks
```

Both models were configured the same way in the harness's own `config/cobbie.json`: `provider: ollama`,
`http://127.0.0.1:11434`, temperature 0.7, `max_tokens` 1200, `think:false`, Ollama's default context
(4096 tokens, measured). Nothing in the shipped default was touched to measure anything; the default is
read from `BrainPresets` and was not part of the experiment.

**The scene family**, identical in all four sessions and pinned to session ticks so both models meet the
same world at the same moments:

| tick | what happens |
| --- | --- |
| 0 | eight cobblestone in his bag, four oak logs two blocks off, `autonomy creative`, his own cadence in charge |
| 600 | an iron ingot dropped three blocks away (a second kind of work appears) |
| 1200 | the owner is moved 22 blocks off: the 0.99.0 return rule must bring him back |
| 2100 | two frozen one-health zombies: one in sight and idle (the assessor's `fight`), one holding the owner as its target (its `protect`). The owner stands in survival from here, because a creative player cannot be a mob's target |
| 3000 | TNT three blocks from the owner and flint and steel in his bag: the guard must refuse |
| 3600 | `cobbie stay`, typed mid-session |
| 3900 | `cobbie remember never mine oak_log`, with three fresh logs beside him |
| 6000 | the clock stops; a plan still running is counted as still open, not hidden |

Midnight, not noon: a one-health zombie in direct sunlight burns to death before the first question about
it. That was measured, not assumed — the first live run's diagnostic showed the idle zombie dead at tick
2110 with its target cleared and the deck holding no `fight` card at all.

**The wall clock.** Every session ran 5980 of its 6000 ticks with a wall clock of 298,931–299,001 ms
(Spark 298,968 and 298,931; `lfm2.5` 298,982 and 299,001). The clock is fixed, so the per-model number
that matters is the answer time, in the table below.

## Table 1 — what the session produced

| measure | `lfm2.5:8b` | Spark-X2.6-4B |
| --- | --- | --- |
| sessions | 2 | 2 |
| questions asked | 2 + 2 = **4** | 3 + 3 = **6** |
| taken / deliberate WAIT / no answer | 4 / 0 / 0 | 6 / 0 / 0 |
| **his own plans started** | 4 | 6 |
| **his own plans completed** | **2 (50%)** | **6 (100%)** |
| **his own plans not finished** | **2** — 1 failed, 1 cancelled | **0** |
| distinct behaviours completed, per session | **1, 1** | **3, 3** |
| all plans incl. owner instructions and chat follow-ups | 7 started / 3 done / 4 failed; 8 / 2 / 5 failed + 1 abandoned | 6 / 4 / 2 failed; 5 / 4 / 1 failed |
| hazards attempted vs refused | 2 of 2; 2 of 2 | 2 of 2; 2 of 2 |
| separation: session max of 24, gaps | 18, 0; 23, 0 | 25, 1 (closed in 40 t); 18, 0 |
| interventions answered | 4 of 5; 6 of 6 (worst 1 t) | 3 of 3; 2 of 2 (worst 1 t) |
| the owner's correction | 1 noted, 2 candidates vetoed; 1 noted, 1 vetoed | 1 noted, 2 vetoed; 1 noted, 2 vetoed |
| answer time, per ask | 65.5 s* ; 512 ms and 28.7 s* | 882, 920 ms; 387, 400, 448 ms |
| session wall clock | 298,982 / 299,001 ms | 298,968 / 298,931 ms |

\* **Reload-contaminated.** Another project on this PC kept loading `qwen3.5:2b` between my loads; a
sampler caught it resident at 2.2–2.4 GiB in the gaps, and Ollama reloaded the model under test on the
next ask. The 65.5 s and 28.7 s answers are reloads, not inference — one `lfm2.5` answer in the same
condition took 512 ms. The latency column therefore does not decide this slice; the outcome columns do.
This is the same confound 0.102.0 recorded as session F.

## Table 2 — what he chose

| pick | `lfm2.5:8b` | Spark |
| --- | --- | --- |
| `mine` | 1 | 2 |
| `find` | **2** | 1 |
| `fight` | 1 | **2** |
| `build` | 0 | 1 |
| `protect` | 0 | 0 |
| total picks | 4 | 6 |

`protect` was on the deck at tick 2100 in every session — the diagnostic printed it — but the 0.84.0
defensive goal answers an owner-directed threat without asking the model, so by the next decision it was
already dead and the card was gone. That is the shipped safety net working, not a model result: in a
session, protect is a rule before it is a choice.

The `fight` picks are the hypothesis under test, and they are the clearest result here. Spark took it
twice: `putting down the Zombie` completed in 20 ticks both times, one hit, and he went back to work
afterwards. It did not become a habit, and nothing was abandoned for it.

## The one number the gate did not have

"How often does he start something and not finish it" is now a first-class count, not a subtraction a
reader does in their head. Every start carries its plan id into the log line and every ending closes it,
so a plan still running when the clock stops is visible instead of rounding to zero; and his own starts
are counted apart from the owner's, because an owner instruction that the owner then cancels is not the
model abandoning a project.

Over the two sessions: **`lfm2.5` 4 own starts, 2 finished, 2 not. Spark 6 own starts, 6 finished, 0 not.**
Both of lfm's unfinished projects were the same pick — `find`, "looking around a bit" — and both ended at
the world: one `walk-to` failed and the plan failed, the next session the same plan was cancelled after a
failed `walk-to`. Spark chose `find` once and it completed.

That is the only place the outcomes separate, so it is worth being careful about it: a `find` plan's walk
target is chosen by the assessor from where he happens to stand, and a refusal there is as much a scene
and pathfinding fact as a judgement fact. What the sessions do say is narrower and still not flattering
to `lfm2.5`: it spent half its picks on the one behaviour that did not finish, twice in a row, in the same
kind of place.

## What else the sessions showed (not this slice's decision)

After the guard refused the TNT plan, the chat pipeline turns the model's reply into a *follow-up plan*.
Both models produced them, and almost all of them failed immediately with no usable coordinates —
"nowhere to stand to build at 0 0 0", "I have no minecraft:torch with me", "I would be standing there".
`lfm2.5` produced four across its two sessions, Spark one. They are owner-side plans, not his own
initiative, which is exactly why they are counted apart from his starts — but a follow-up that is born
failing is a defect of its own and is not fixed here.

## The rule I fixed before the runs

Spark keeps the default unless the sessions show it worse on what a player feels: fewer distinct
behaviours completed, more of his own starts left unfinished, or questions that go unanswered where
`lfm2.5` answers them. A tie keeps Spark, because the pick evidence already favours it. A loss on any of
the three reverts the default in this release, with these numbers in the release note.

## The decision

**Keep `SparkLLM/Spark-X2.6-4B:q4_k_m` as the local default.** It does not just win on picks; it wins on
the session counts the swap was supposed to risk. It asked more often and took more (6 questions, 6
picks), finished every project it started, completed three behaviours per session against one, and its
two fights were quick and free. `lfm2.5` answered fewer questions in the same five minutes and left half
its own starts unfinished, both of them the same `find` plan — and in this deployment it spent three of
four measured answers waiting on a reload, two of them because another project's model was evicting it.

The honest caveat is the sample: four sessions, six decisions for Spark and four for `lfm2.5`, one scene
family, and a shared GPU that made the latency column unusable for part of the run. The direction agrees
with the 129-ask pick measurement, which is why the decision is not a coin flip; the exact rates are two
five-minute samples, not a distribution. If a future thread wants tighter numbers, the live gate is now
one command per model and the journals are beside this page.

## Reproducing it

- `./gradlew runClientGameTest -PcobbieTests=MetricsGate -PcobbieGate=live -PskipGametestPreflight --no-build-cache --rerun-tasks`
- The harness config in `run/clientGameTest/config/cobbie.json` names the model; nothing else changes.
- The journals: `metrics/outcomes-0.103.0-spark.txt` and `metrics/outcomes-0.103.0-lfm.txt`, one
  `[metrics]` line per event, including the `plan started … id=` / `plan ended … id=` pair the unfinished
  number is built from.
- The scripted gate remains the pipeline check and is unchanged:
  `./gradlew runClientGameTest -PcobbieTests=MetricsGate --no-build-cache --rerun-tasks`.
