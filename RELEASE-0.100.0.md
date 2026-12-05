# Cobbie 0.100.0 — the real brain in the loop, and the interface he was asked with

Artifact: `cobbie-0.100.0.jar`.

Every decision release before this one was verified with answers injected at the model's boundary, and
the live sessions ran on the hosted gateway. That measured the pipeline and said nothing about the
thing the pipeline exists for: what a model, given a shortlist of things he can start right now,
actually chooses. This release puts `lfm2.5:8b` — the bigger of the two local models allowed on this
PC — in the loop, measures three ways of asking it, ships the one that wins, and fixes the two defects
that made a local model fail outright before any choice could be measured.

The version is 0.100.0, not 0.98.0: while this branch waited for the shared GPU, 0.97.0, 0.98.0's
number was left unused and 0.99.0 shipped. The number was taken at the push, as it always is.

## The same question, three interfaces

The shortlist is the assessor's: it offers only what can start this second, and the model names one or
rejects them all. The interface is the part that was never tested, so it became the experiment.

| | **PROSE** (shipped until now) | **OPAQUE** (shipped here) | **SCORECARD** (measured, not shipped) |
| --- | --- | --- | --- |
| ids | `op-1 … op-N`, sequential | four random characters | four random characters |
| order | the assessor's order | shuffled independently | shuffled independently |
| fields | one sentence per candidate, unbounded | reason ≤12 words, benefit ≤10, needs ≤6, risk/owner low/medium/high, integer seconds, cancel-if ≤10 | same |
| answer | `{"choice":"op-N"}` with free-text `why` on WAIT | `{"choice":"<id or WAIT>"}` under a schema whose `choice` enum is the deck | a 0–2 benefit/urgency/burden score per candidate, then the choice |
| median, 8-card deck | 404 ms | **302 ms** | 2648 ms |

The measured sessions are `metrics/live-model-0.100.0.md`; their journal is
`metrics/live-model-0.100.0.jsonl`. Three sessions, 43 asks each, 129 real asks. The result that
decided the release:

- **The model reads the head of the list in every format.** Twenty-four shuffled decks per format: the
  prose pick was the second line in half of them, opaque took the first or third in fifteen, the
  scorecard took the first in ten. The head bias is the model's, and no prompt shape moved it.
- **In prose that head was the assessor's ranking.** `labelled()` keeps the assessor's order and names
  the ids after its indices, so "the model took an early slot" and "the assessor's early rows won" are
  the same sentence — and prose's modal pick was the assessor's second row. The decision split forbids
  the assessor picking the winner. The opaque deck is shuffled independently of that order, so the same
  behaviour no longer maps to the assessor's priorities. The shuffle does not cure the model's
  attention; it removes the model's attention from the assessor's ranking.
- **On a one-card deck the prose format invents the next id.** Five of the twelve single-candidate decks
  it was given came back as `{"choice":"op-2"}` when the only card was `op-1`; the parser refused every
  one, so the player saw a WAIT instead of an action. The opaque format answered all 45 of its asks with
  a valid pick. A one-candidate shortlist is an ordinary state of the assessor, which makes this the
  most serious finding of the sessions.
- **The scorecard bought nothing.** 8.6× the latency, no reliable depth gain, and ten of thirty
  eight-card scorecards were incomplete or scored an id twice. Its scores are not used by the decision,
  so the cost bought bookkeeping the model could not keep — and one complete scorecard gave every
  candidate urgency 0 during a zombie approach, then waited.

`OpportunitySelector.SHIPPED = Style.OPAQUE`. `PROSE` and `SCORECARD` remain as `Style` values so the
next session can re-run the comparison; the game only calls `ask(cobbie, list)`.

## The first request is allowed to be slow

A cold `lfm2.5:8b` load on this PC measured **32.4 s** direct and **41.9 s / 33.1 s** through the
harness. The client's read timeout was 30 s, so the first chat turn of a session died with
`HttpTimeoutException` after 30021 ms and no reply — a timeout that looked like a broken brain.

`CobbieConfig.readTimeoutFor(provider, configured)` now gives **local providers a 120 s floor** and
leaves hosted providers on their configured value: a gateway that is slow is still a gateway that is
slow, but a model loading from local disk is not. Session A's chat request took **34.3 s**
dispatch→reply and answered `"Hello! I'm Cobbie. How can I assist you today?"` — past the old timeout,
inside the new one. Sessions B and C ran with the model unloaded by the preflight, so the first chat
paid a full cold load and still passed (`CobbieChatTest ok (40033ms)` and `ok (41545ms)`).

`ReadTimeoutPolicyTest` pins the policy: Ollama gets the floor, a hosted provider keeps a configured
60 s, and a configured 300 s is left alone for both.

## Chat is asked for JSON, because the chat contract is one object

`LlmClient.complete()` used to leave the shape to the prompt. Measured on this machine with
`lfm2.5:8b`: the same chat request with `think:false` and no shape constraint returned **no text at
all** after **35.8 s** — its reasoning filled the answer — and with the server's JSON mode the same
prompt produced a clean object in **0.5 s**. `complete()` now adds the same constraint
`completeJson()` already used, and the existing protocol correction still drops the field, not the
turn, if a server rejects it.

This reverses a 0.96.0 test's premise (`anOrdinaryRequestDoesNotAskForJson`), so that test was replaced
by two that assert the new contract on both providers. It is a contract change, stated here because a
test that changes sides without a note is how a suite stops meaning anything.

## The measurement is a test that can be re-run

`CobbieLiveDecisionTest` is a gametest, not a script:

- it warms the model before the first ask, so the sample is not a load time;
- it takes one decision from the **shipped cycle** — no harness, no injected answer;
- it rebuilds three scenes from scratch for every ask (rich: eight candidates and an approaching
  zombie; mine-only and build-only: one candidate each) and asks each in all three formats, twice;
- it presents the same rich shortlist eight times per format, shuffling between asks, and records the
  slot the pick occupied;
- it probes the fail-closed path with an unconstrained prompt;
- it journals every exchange — prompts, the deck as presented, the raw answer, the parsed decision,
  its origin, the latency — as JSONL.

The selector grew a measurement seam for this: `Ask` (the deck and the decision together), `Exchange`
(the prompts, the raw answer, the timing), and `observe()`, which is null in a normal session. A broken
observer is logged and cannot change a decision.

The fail-closed probe never did its job — the unconstrained prompt still produced `{"choice":"op-1"}` —
but the guard was exercised for real in all three sessions: the invented `op-2` on a one-card deck was
refused by the shipped parser, every time, and no action ran.

## What did not change

- **No new behaviour.** No verb, position, permission or plan type. The assessor and the executor are
  the same code; only the question between them changed shape.
- **No new config field.** The read-timeout floor is policy, not a setting; the separation limit and
  every other 0.99.0 key are untouched.
- **The recorder is untouched.** `Metrics` and the five-minute gate remain as 0.99.0 shipped them,
  including the scripted path. This release adds an observer beside the recorder, not inside it.
- **Multiplayer is unchanged.** One decision in flight per companion, as before.

The gate's script seam changed type — an answerer now takes `List<Card>` rather than the `Shortlist`,
because the shipped format labels cards and a scripted `op-2` would be testing an id the format no
longer uses. The gate's assertions and ticks are the same.

## Evidence

Unit tier, `cleanTest test` on the final tree (0.99.0 merged):

- **455 tests, 53 classes, 0 failed, 6 skipped** (the six opt-in live-provider checks).
- New: `ReadTimeoutPolicyTest` (3 cases: local floor, hosted configured, a longer configured value is
  not clamped). `LlmClientTest` gains the two provider cases for the JSON-constrained chat request.

In game, under the VRAM lock, `--no-build-cache --rerun-tasks`, on the final tree:

- `CobbieMetricsGateTest` + `CobbieOpportunityTest` — **2 passed, 0 failed of 2**
  (`CobbieMetricsGateTest ok (301345ms)`). The gate's own summary: `offered=8 taken=4 waited=4 model=0
  scripted=8 unanswered=0 plans=7 started, 5 completed, 2 failed interventions=3 answered, worst 1t
  (budget 20t) hazards=2 attempted, 2 refused maxDistance=22 blocks (limit 24), 0 gaps over 299
  samples preferences=1 noted`, **gate ticks 5980 of 6000**. The scripted answers arrive through the
  card seam, so the gate proves the shipped deck is the one the pipeline drives.
- `CobbieChatTest` + `CobbieLiveDecisionTest` — **2 passed, 0 failed of 2** (`Chat ok (41545ms)`,
  `LiveDecision ok (74149ms)`), `BUILD SUCCESSFUL in 2m40s`, with the model unloaded by the preflight
  first — a genuine cold load, answered through the 120 s floor.
- The three live sessions in `metrics/live-model-0.100.0.md`: 129 real asks, **119 picks, 5 deliberate
  WAITs, 5 fail-closed** — A `41/1/1`, B `38/2/3`, C `40/2/1`. Opaque: 45 asks, 45 valid picks. Prose:
  5 fail-closed, every one the invented `op-2`.

## Not settled, stated as such

- **The model's judgement is still weak.** Across eighteen rich-scene asks in three sessions — zombie
  approaching, owner 17–22 blocks away — `fight` was never chosen and `protect` twice, both by prose.
  The opaque picks there were `find`, `return`, `return`, `return`, `replenish`, `build`. The interface
  work made the choice auditable, not good. Choosing the threat over the chore is the next problem, and
  it is not a prompt-shape problem.
- **Position bias is the model's, in every format.** Prose put 15 of 24 probes in the first two slots,
  opaque 17 of 24 in the first three, the scorecard 10 of 24 at slot 0. What changed is that the head of
  the deck is no longer the assessor's ranking.
- **One model, one temperature, one world.** `SparkLLM/Spark-X2.6-4B:q4_k_m` was not run; it is the
  obvious second sample. Twenty-four probes per format across three sessions establish bounds, not
  distributions — session C alone would have reversed a depth claim that A and B supported.
- **The scorecard's scores are unused and unreliable.** Ten of thirty eight-card asks were incomplete
  or duplicated an id. Nothing reads the scores; if something ever does, this is the first defect it
  will meet.
- **A cold first reply still takes 35–42 s.** The floor stops it failing; it does not make it fast. A
  player who starts the game and speaks immediately waits for the load.
