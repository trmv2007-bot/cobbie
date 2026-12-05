# Cobbie 0.103.0 — the model swap, decided on sessions

0.102.0 changed the local default from `lfm2.5:8b` to `SparkLLM/Spark-X2.6-4B:q4_k_m` on pick evidence,
and said plainly what it had not measured: whether those picks produce better *sessions*. A model that
always chooses `protect` or `fight` could be trigger-happy — chasing mobs and abandoning useful work — and
pick quality is not outcome quality. This release answers that with four five-minute sessions and one new
number, and keeps the default because the sessions agree with the picks.

## The result in one paragraph

Spark finished **6 of 6** of its own projects across two sessions and completed **three distinct
behaviours in each**; `lfm2.5:8b` finished **2 of 4** and completed **one behaviour per session**. Both of
`lfm2.5`'s unfinished projects were the same `find` plan, and both died at the world. Spark's two `fight`
picks — the exact behaviour the swap was suspected of overdoing — were one-hit kills costing twenty ticks
each, after which he went back to work. Nothing was abandoned for a fight. Full tables, the scene, the
wall clock and the caveats are in `metrics/model-outcomes-0.103.0.md`.

## What changed

- **The live mode on the metrics gate.** `CobbieMetricsGateTest` now runs two ways: the scripted session it
  always was (the pipeline check), and `-PcobbieGate=live`, where the script is not installed and the
  shipped cadence asks the configured brain. Same flat world, same 6000-tick clock, the same four owner
  events — the owner walking off, TNT beside them, `cobbie stay`, and a `remember never` correction — plus
  two frozen one-health zombies at tick 2100 so `fight` and `protect` are real candidates. Without a
  hostile in the scene those two cards never exist, and a model that always takes them would measure the
  same as one that never does.
- **The number the gate did not have: started and not finished.** Every plan start now carries its id into
  the recorder and every ending closes it, so `Plans:` reports `unfinished K of N` — a plan still running
  when the clock stops counts, where the ending buckets alone called it nothing. `his own` counts only the
  plans he chose through the opportunity cycle; an owner instruction the owner then cancels is not charged
  to the model as an abandoned project.
- **A deliberate WAIT is no longer "unanswered".** `Session:` separates `rejected` (the model answered
  WAIT) from `unanswered` (no answer arrived). They shared one counter, which made a decisive model look
  like a dead socket — and this comparison is exactly where that would have lied.

No behaviour, verb, permission, prompt, shortlist rule or default changed. The local default stays
`SparkLLM/Spark-X2.6-4B:q4_k_m`; the scripted gate, the unit tier and the shipped deck are as they were.

## Evidence

On this PC, one client at a time under `.gametest.lock`, models preloaded so the first ask was not a cold
load, harness config naming the model, `--no-build-cache --rerun-tasks`:

| run | result |
| --- | --- |
| unit | **463 tests / 53 classes / 0 failed / 6 skipped** (the opt-in live checks) |
| scripted gate | **1 passed of 1**, 5980 of 6000 ticks, all five checks, `unfinished=0 own=4/4` |
| live gate, Spark ×2 | **1 of 1, 1 of 1** — 3 and 3 decisions, 6 of 6 own plans completed, 3 behaviours each, 387–920 ms per answer |
| live gate, `lfm2.5:8b` ×2 | **1 of 1, 1 of 1** — 2 and 2 decisions, 2 of 4 own plans completed, 1 behaviour each |

The latency column is **not** the basis of this decision. Another project on the same PC kept loading
`qwen3.5:2b` and evicting the model under test; a sampler caught it in the gaps. Two of `lfm2.5`'s four
answers were reloads (65.5 s, 28.7 s) and one was 512 ms in the same condition. The outcome columns are
robust to that — a reload delays a decision, it does not change the pick or the plan's ending — and the
journals beside the page show every event.

## Found, deliberately not fixed here

After the guard refuses the TNT plan, the chat pipeline turns the model's reply into a follow-up plan.
Both models produced them and nearly all failed at once with no usable coordinates ("nowhere to stand to
build at 0 0 0", "I have no minecraft:torch with me"). `lfm2.5` produced four across its sessions, Spark
one. They are owner-side plans, not initiative, which is why they are counted apart — but a follow-up
that is born failing is its own defect and gets its own slice.

## Reproducing it

```
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=MetricsGate --no-build-cache --rerun-tasks
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=MetricsGate -PcobbieGate=live \
    -PskipGametestPreflight --no-build-cache --rerun-tasks
```
