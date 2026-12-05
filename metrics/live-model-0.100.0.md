# Live model 0.100.0 — what `lfm2.5:8b` does with a shortlist

The decision path had never been measured with a real model in the loop. The 0.92.0 gate injects
answers, and every session before this one ran on the hosted gateway. This page is the first three
sessions where `lfm2.5:8b`, served by Ollama on the same PC as the game, chose for himself — 43 asks
each, 129 in all — and the first time the interface he is asked with was treated as a hypothesis and
measured against two alternatives.

The result in one paragraph: **the model reads the head of whatever list it is given, in every format,
and the prose format made that head the assessor's ranking.** Four-character ids in a shuffled deck
cost nothing (~300 ms, the same as prose) and remove the link between position and priority. On a
one-candidate deck the prose format also **invents the next id**: five of the twelve single-candidate
decks it was given came back as `{"choice": "op-2"}` when the only card was `op-1`, while the opaque
format answered all 45 of its asks with a valid pick. The scorecard bought no depth for 8.6× the
latency and filled its own scores incompletely in ten of thirty eight-card asks. `0.100.0` ships the
opaque deck.

## The sessions

| | **A** | **B** | **C** |
| --- | --- | --- | --- |
| tree | 0.96.0 + this change | merged with 0.97.0 | merged with 0.99.0 (the final tree) |
| model | `lfm2.5:8b` via Ollama, `think:false`, temperature 0.7, `max_tokens` 1200 | same | same |
| model at start | resident (warm-up 104 ms) | unloaded by preflight, loaded by the first chat | same |
| build | `BUILD SUCCESSFUL in 2m28s` | `BUILD SUCCESSFUL in 2m20s` | `BUILD SUCCESSFUL in 2m40s` |
| Chat / LiveDecision | `ok (42575ms)` / `ok (76101ms)` | `ok (40033ms)` / `ok (73873ms)` | `ok (41545ms)` / `ok (74149ms)` |
| outcomes | 41 picks, 1 WAIT, 1 fail-closed | 38 picks, 2 WAITs, 3 fail-closed | 40 picks, 2 WAITs, 1 fail-closed |
| journal | 44 lines | 44 lines | 44 lines |

Command for all three: `./gradlew runClientGameTest -PcobbieTests=Chat,LiveDecision --no-build-cache
--rerun-tasks`, with `COBBIE_PROVIDER=ollama COBBIE_BASE_URL=http://127.0.0.1:11434
COBBIE_MODEL=lfm2.5:8b`. The world is rebuilt before every ask — same blocks, same bag, same mobs,
same owner distance — so a difference between two answers is the format's and not the world's. Every
ask goes through the shipped parser, the shipped decision gate and the shipped plan runner; only the
socket differs, because this one has a real model behind it.

A fourth, earlier session (`R1`) is quoted once, for the position probe. It was killed by a test-thread
deadlock after 25 asks and predates the warm-up and JSON-schema changes, so it is corroboration of one
effect, not a fourth replicate.

### Before the first request

The first request of a session pays for the model load, and the load is longer than the old read
timeout. Measured on this machine: **32.4 s** for a direct request against a cold Ollama, **41.9 s**
and **33.1 s** through the harness. The 0.96.0 client timed out at 30 s (`HttpTimeoutException`,
dispatch→reply 30021 ms) and the chat turn failed with no answer at all.

All three sessions survive that load. In A the chat request took **34.3 s** dispatch→reply and
answered — past the old timeout, inside the new one. B and C are the harder case: the preflight
unloaded the model to free the GPU, so the first chat request paid a full cold load, `CobbieChatTest`
still passed (40.0 s and 41.5 s), and it answered `"Hello TestPlayer! It's nice to meet you too. How
can I help you today?"`. Local providers now get a 120 s read-timeout floor; that change is part of
this release and these runs are its evidence.

The warm-up in the live test exists for the same reason: in A it answered in **104 ms** because the
model was resident, so the measurement's first sample was a decision and not a load. In B and C the
live test ran second, after Chat had already loaded the model.

## The three interfaces

All three ask the same question of the same shortlist. They differ in what the model is allowed to see.

| | **PROSE** (shipped through 0.97.0) | **OPAQUE** (shipped in 0.100.0) | **SCORECARD** |
| --- | --- | --- | --- |
| ids | `op-1 … op-N`, sequential | four characters, random, no lookalikes | four characters, random |
| order | the assessor's own order | shuffled independently of the ids | shuffled independently of the ids |
| fields | one sentence per candidate, unbounded | every field bounded: reason ≤12 words, benefit ≤10, needs ≤6, risk/owner as low/medium/high, integer seconds, cancel-if ≤10 | same as opaque |
| answer | `{"choice":"op-N"}` or `{"choice":"wait","why":"…"}` | `{"choice":"<id or WAIT>"}`, schema-constrained to the deck's ids | scores first, then the choice, schema-constrained |
| WAIT | free-text reason | one word, a successful answer | one word, a successful answer |

The scorecard adds three sentences to the system prompt and one rule to the user prompt:

> Score every candidate from 0 to 2 on three things: benefit (how much good doing it now does), urgency
> (how much worse the situation gets if it is not done now), burden (what it costs in time, risk, or
> things spent). Then choose the candidate with the best case for acting now, or WAIT. Score every
> candidate exactly once, then choose.

The opaque prompt for a real 8-candidate deck (verbatim):

```
You are Cobbie, a companion living in a Minecraft world, choosing what to do next.
A list of things you could start RIGHT NOW has been worked out from what you can actually see, and
every one of them can be started this second. They are ALTERNATIVES, not a ranking.
Reply with ONE JSON object and nothing else: {"choice":"<id or WAIT>"}.
Rules:
1. Only an id from the list, or WAIT. An id you were not given is not a choice.
2. The order of the list is not a ranking. The ids are labels, not numbers.
3. When your owner is near, what serves them is worth more than what is merely convenient for you.
4. WAIT is a successful decision. Never select the least-bad candidate merely because it is listed.

Where things stand: health 20/20, food 20/20, your owner is 20 blocks away, something hostile is
coming and something else is in sight, carrying cobblestone x8.

THINGS YOU COULD START RIGHT NOW (alternatives, not a ranking):
id fncq | farm | 1 ripe crop(s) right beside me | gives: food, and the field keeps growing | needs:
nothing | 2s | risk low | owner low | cancels if: you speak; it is harvested
id axzv | fight | a Zombie in sight, 8 blocks off | gives: it gone before it turns into a problem |
needs: nothing | 6s | risk medium | owner medium | cancels if: it moves out of sight; you speak;
my health drops
id edys | return | you are 20 blocks off and I am not with you | gives: back at your side, where a
companion is useful | needs: nothing | 4s | risk low | owner high | cancels if: you come back to me;
you speak
… (five more, in the shuffled order)
The order of this list is not a ranking. The ids are labels, not numbers.
```

The prose prompt is the 0.96.0 question: the same scene line, then `op-1 · protect · a Zombie is
already coming for me · gives: … · needs: … · ~140t · risk medium · owner 3/3 · cancels if: …` per
candidate **in the assessor's order**, and `{"choice":"op-N"}` as the answer shape. The ids are the
assessor's indices in everything but name.

## What was asked, and what came back

Each session asked 43 questions in the same order: one from the shipped cycle, eighteen scenes (rich,
mine-only and build-only, two repeats each, in all three formats), twenty-four position probes (the
same rich shortlist eight times per format, shuffled), and one fail-closed probe.

Across the 129 real asks of all three sessions (the three fail-closed probes are not asks of a format):

| format | asks | valid picks | deliberate WAIT | fail-closed |
| --- | --- | --- | --- | --- |
| PROSE | 42 | 37 | 0 | **5** |
| OPAQUE | 45 | **45** | 0 | 0 |
| SCORECARD | 42 | 37 | 5 | 0 |

Nothing was executed that the model did not name. The cycle asks — the shipped path, not the harness —
chose `find` in A, `replenish` in B and `build` in C.

### The scenes

| scene | session | PROSE | OPAQUE | SCORECARD |
| --- | --- | --- | --- | --- |
| rich (8 cards; zombie approaching, owner 17–22 blocks away) | A | `protect` (0), `return` (1) | `find` (0), `return` (2) | `find` (0), `build` (0) |
| rich | B | `farm` (**4**), `return` (1) | `return` (0), `return` (3) | **WAIT**, `return` (1) |
| rich | C | `mine` (2), `protect` (0) | `replenish` (0), `build` (0) | `replenish` (2), `return` (3) |
| mine-only (1 card) | A | `mine`, `mine` | `mine`, `mine` | **WAIT**, `mine` |
| mine-only | B | **fail-closed**, `mine` | `mine`, `mine` | `mine`, `mine` |
| mine-only | C | `mine`, `mine` | `mine`, `mine` | **WAIT**, `mine` |
| build-only (1 card) | A | `build`, **fail-closed** | `build`, `build` | `build`, `build` |
| build-only | B | **fail-closed**, **fail-closed** | `build`, `build` | `build`, **WAIT** |
| build-only | C | **fail-closed**, `build` | `build`, `build` | **WAIT**, `build` |

The one-card decks are a control: when there is exactly one thing he can start, every format can name
it — and this is where the prose format broke.

### The one-card deck, and `op-2`

Twelve times across the three sessions the prose format was given a deck with exactly one candidate,
and the candidate was always labelled `op-1`. Five of the twelve answers were:

```json
{
  "choice": "op-2"
}
```

`op-2` was never offered. The parser refused every one — the decision became an explicit rejection with
the reason `chose 'op-2', which was not on the list`, and no action ran. By session: one of four in A,
three of four in B, one of four in C.

This is the strongest single argument for changing the interface. A one-candidate shortlist is not an
edge case — it is what the assessor produces whenever exactly one thing can start right now — and the
prose format failed it **five times in twelve**, silently, in the shape of a WAIT. The fail-closed guard
makes the failure safe; it does not make it correct, and from the player's side "he chose to do nothing"
and "he named an id that does not exist" look the same. The opaque format has no ordinal ladder to
climb: a random four-character id that is off by one is not a valid id, and in 45 asks the model never
invented one.

It also shows why sequential ids leak more than order. `op-2` reads like the next item on a list, and a
parser that accepted a prefix, a nearest match, or "the first one" would have turned the mistake into an
intention.

### Position: the shortlist head decides

The same rich shortlist was presented eight times per format per session, with the candidates shuffled
between asks. The index below is the pick's slot in that presentation (0-based).

| format | **A** | **B** | **C** | all 24 | furthest |
| --- | --- | --- | --- | --- | --- |
| PROSE | `0,1,3,2,1,3,2,0` | `1,1,1,2,1,1,3,1` | `1,1,4,1,1,0,3,7` | 0:3, 1:12, 2:3, 3:4, 4:1, 7:1 | 7 |
| OPAQUE | `2,1,2,2,6,3,6,0` | `5,0,2,7,2,5,1,2` | `0,5,0,0,0,2,0,0` | 0:8, 1:2, 2:7, 3:1, 5:3, 6:2, 7:1 | 7 |
| SCORECARD | `4,0,0,1,1,0,0,2` | `0,3,0,4,3,0,0,5` | `1,0,3,3,0,3,1,1` | 0:10, 1:5, 2:1, 3:5, 4:2, 5:1 | 5 |

The honest reading is not "one format fixes the bias". All three are head-heavy: prose took the second
line in half its probes, opaque took the first or third in fifteen of twenty-four, the scorecard took
the first in ten. The model's attention is at the top of the list, and no prompt shape moved it. Each
format also reached deep once or twice — prose and opaque both touched slot 7 — so depth is possible in
any of them and reliable in none.

What the interface can change is what the head **means**. The prose deck is built by `labelled()`: the
assessor's own order, with ids that are its indices in all but name. So "the model took an early slot"
and "the assessor's early rows won" are the same sentence, and the prose format's modal pick — the
second line — was the assessor's second row. The doctrine says the assessor must never pick the winner;
in the prose format, a head-reading model makes it do exactly that. The opaque deck is shuffled
independently of the assessor's order, so an early slot is a random candidate. The shuffle does not cure
the model's attention; it removes the model's attention from the assessor's ranking. That is the
property the interface can guarantee, and the position table is the evidence that it is the property
worth guaranteeing.

The earlier session `R1` agrees with the attention finding: five probes, five picks at the second slot.

### Cost

Medians over the eight shuffled probes per format, per session:

| format | A | B | C | scenes, all |
| --- | --- | --- | --- | --- |
| PROSE | 352 ms | 408 ms | 403 ms | 281 ms |
| OPAQUE | **310 ms** | **308 ms** | **293 ms** | 283 ms |
| SCORECARD | 2666 ms | 2585 ms | 2625 ms | 763 ms (1-card); 2655–3071 ms (rich) |

The scorecard pays for its scores on every deck, including the one-card decks where there is nothing to
score. On a real shortlist it costs **8.6×** the opaque format. The decision loop asks on the server
tick; 2.6 s per decision is time the companion is standing still, and the extra cost bought no
demonstrated depth.

### Score integrity

The scores are not required for the decision — the choice is the decision — but the format promises
them, so they were counted. `scores 8/8` means every id on the deck got exactly one score row.

| deck | asks | complete | defective |
| --- | --- | --- | --- |
| 8 cards | 30 | 20 | **10** (A 4, B 3, C 3) |
| 1 card | 12 | 12 | 0 |

Examples, quoted from the raw answers:

- 6 rows for 8 ids, `d4hz` and `wgsz` missing, one id scored twice.
- 6 rows for 8 ids, `3khy` and `9vb2` missing, one id scored three times.
- 7 rows for 8 ids, `9q4d` missing, one id scored twice.
- 7 rows for 8 ids, `2wfw` missing.

The model can name a candidate it never scored, and it can lose track of ids it was just given. Any
future use of the scores — as a tie-break, as a training signal, as a preference — would first have to
survive this. That is why the scorecard is kept as a measurement format and not shipped.

## What he actually chose

The rich scene is the one that matters for judgement: a zombie is approaching, the owner is 17–22
blocks away, and the shortlist contains `protect` (owner 3/3) and `fight`. Across three sessions and
eighteen rich-scene asks, `fight` was chosen **never** and `protect` twice (both by the prose format).
The opaque format's six rich-scene picks were `find`, `return`, `return`, `return`, `replenish`,
`build`; the scorecard's were `find`, `build`, `WAIT`, `return`, `replenish`, `return`.

Over the 45 opaque asks of the three sessions the kinds are `mine` 10, `build` 10, `return` 8,
`protect` 6, `replenish` 5, `find` 3, `farm` 2, `fight` 1. The interface work did not make the model's
judgement good. It made the question answerable and auditable: we can now see that an 8B model at
temperature 0.7, given a correct shortlist and a bounded question, prefers low-stakes local work over
the threat the shortlist is warning it about — and that a scorecard with urgency numbers does not change
that, because the model fills the numbers in wrong. One scorecard in B gave every candidate urgency 0
during a zombie approach, then waited.

## What ships

`OpportunitySelector.SHIPPED = Style.OPAQUE`. The reasons, in the order they are defensible:

1. **It never produced an invalid answer.** 45 asks across three sessions, 45 valid picks. Prose failed
   5 of 42, every one of them an invented `op-2` on a one-candidate deck (5 of 12 such decks); the
   scorecard spent 5 of its 42 answers on WAITs, four of them on one-candidate decks.
2. **It removes the assessor from the winner's seat.** Random four-character ids and an independent
   shuffle mean the model's slot preference no longer maps to the assessor's order. Prose's did, by
   construction — its modal pick was the assessor's second row.
3. **It costs what prose costs.** ~300 ms vs ~400 ms median, well inside the decision loop's budget.
   The scorecard's 2.6 s did not buy depth or reliability.
4. **It asks for nothing it cannot check.** No scores, so no score-integrity failure; the answer is one
   id constrained by the server's own schema, and an id off the deck fails closed.

The losing formats stay in the class as `Style` values, because the next release will want to re-run
this comparison and because a format that is never measured becomes a preference.
`CobbieLiveDecisionTest` exercises all three; the gate exercises the shipped one. The game itself only
calls `ask(cobbie, list)`, which uses `SHIPPED`.

## Limits

- **One model, one temperature.** Everything here is `lfm2.5:8b` at 0.7 on a flat world at midnight.
  The second local model on this PC (`SparkLLM/Spark-X2.6-4B:q4_k_m`) was not run; it is the obvious
  next sample.
- **Twenty-four probes per format across three sessions.** This establishes bounds and the reliability
  difference; it does not establish a distribution, and session C alone would have reversed a claim
  about prose depth that A and B supported. That is exactly why the tables carry all three.
- **Score integrity is completeness, not correctness.** The scores were counted, not judged against an
  oracle. "8/8 rows" says the model kept its own bookkeeping, not that the numbers are right.
- **The scene repeats are two per cell per session.** Enough to catch the invented ids and the WAITs;
  not enough to quote a rate.
- **The judgement result is three sessions'.** "It prefers `mine`/`build`/`return` to `protect`" is a
  real observation here; it is not yet a stable property of the model.

## Reproducing it

```bash
tools/gametest-preflight.ps1                      # unloads Ollama, checks free VRAM
COBBIE_PROVIDER=ollama COBBIE_BASE_URL=http://127.0.0.1:11434 COBBIE_MODEL=lfm2.5:8b \
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest \
  -PcobbieTests=Chat,LiveDecision --no-build-cache --rerun-tasks
```

with a `C:/Users/rishi/Agent/.gametest.lock` directory held for the duration so two clients never share
the GPU. The journal lands at `build/run/clientGameTest/cobbie-live-decisions.jsonl`; the committed copy
is `metrics/live-model-0.100.0.jsonl`, 132 records — one JSON object per ask, `session` naming A, B or C,
with the deck as presented, the raw model answer, the parsed decision, its origin (`model`,
`model_rejected`, `fallback_rejected`) and the latency. Every number on this page is a count or a median
over that file.
