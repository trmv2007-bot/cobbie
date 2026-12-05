# Live model 0.102.0 — `Spark-X2.6-4B` beside `lfm2.5:8b`

The 0.100.0 page measured one local model. This page asks the other approved model on this PC the same
questions, in the same harness, with the same worlds: three clean sessions, 43 asks each, 129 real asks.
Both tags were already on the disk; nothing was pulled or installed.

The result in one paragraph: **the smaller model is the better local brain for this game.** It answers
the shipped deck with a valid id every time (45 of 45), and on the eighteen rebuilt rich-scene asks it
chooses the threat — `fight` 8, `protect` 9 — where `lfm2.5:8b` chose `fight` zero times and `protect`
twice. It also leaves enough VRAM for a client to boot with it already resident, which `lfm2.5:8b` does
not. It pays in latency: about 1.1 s per decision against 0.30 s, with half of it on the CPU at
Ollama's default 262144 context. On the shipped deck it never failed closed and never waited.

## The runs

| | **lfm2.5:8b** (0.100.0) | **Spark** (0.102.0) |
| --- | --- | --- |
| tag | `lfm2.5:8b` | `SparkLLM/Spark-X2.6-4B:q4_k_m` |
| size on disk | 5.16 GB | 3.54 GB |
| sessions | A, B, C | D, E, G |
| asks | 129 (43 each) | 129 (43 each) |
| provider | Ollama, `think:false` | same |
| temperature / max_tokens | 0.7 / 1200 | same |
| harness | `CobbieLiveDecisionTest` | same |

Same harness means the same sequence: one decision from the shipped cycle, eighteen scene asks (rich,
mine-only, build-only; two repeats; all three formats), twenty-four shuffled position probes, and one
unconstrained fail-closed probe. Every ask rebuilds the scene first. The journal is
`metrics/live-model-0.102.0.jsonl`; it carries a fourth session, F, which is reported separately below.

**Session F is not part of the three.** It overlapped a sibling client on the same GPU: Ollama swapped
Spark and `lfm2.5:8b` every 30–45 s, one scorecard ask hit the 120 s read timeout, and the session
stretched from ~4.5 to 16 minutes. Its picks are intact and counted in the journal — 40 picks, 2 WAITs,
1 fail-closed — but its per-ask times are not usable and no latency here comes from it. The reason is
stated once: the model was being swapped out from under it.

## The four numbers

The shipped deck is OPAQUE. These are the 45 opaque asks per model (15 per session):

| | `lfm2.5:8b` | Spark |
| --- | --- | --- |
| asks | 45 | 45 |
| valid picks | **45 (100%)** | **45 (100%)** |
| invented or unparseable ids | 0 | 0 |
| deliberate WAIT | 0 (0%) | 0 (0%) |
| median per decision | **300 ms** | **1109 ms** (D/E/G: 1109, 1104, 1110) |
| pick distribution | mine 10, build 10, return 8, protect 6, replenish 5, find 3, farm 2, fight 1 | protect 20, fight 7, mine 6, build 6, return 3, farm 2, replenish 1 |

All three formats:

| format | model | asks | valid | WAIT | fail-closed | median |
| --- | --- | --- | --- | --- | --- | --- |
| OPAQUE | lfm2.5 | 45 | 45 | 0 | 0 | 300 ms |
| OPAQUE | Spark | 45 | 45 | 0 | 0 | 1109 ms |
| PROSE | lfm2.5 | 42 | 37 | 0 | 5 | 398 ms |
| PROSE | Spark | 42 | 41 | 1 | 0 | 2654 ms |
| SCORECARD | lfm2.5 | 42 | 37 | 5 | 0 | 2596 ms |
| SCORECARD | Spark | 42 | 33 | 9 | 0 | 12889 ms |

Across all 129 asks both models took **119 valid picks**. They differ in the other ten: `lfm2.5` failed
closed five times — every one the invented `op-2` on a one-card prose deck — and waited five times;
Spark never failed closed and waited ten times, **every WAIT on a one-candidate deck**. The one prose
WAIT's reason was *"Owner is only 4 blocks away; no urgent task for them right now."*

The scorecard stays a measurement format. Spark filled it every time it answered, but it waited on
one-card decks more often than `lfm2.5` did and cost 12× the opaque median. Nothing reads the scores.

## The shipped prompt, after 0.101.0

The comparison above is on the 0.100.x deck, because that is the question `lfm2.5:8b` was measured on.
Master moved to 0.101.0 while this page was being written, and 0.101.0 added one field to every card —
`| urgency now/soon/later` — plus one definition line, so the question 0.102.0 actually ships is not
byte-identical to the one D/E/G answered. One session (H) was run on the shipped prompt to check that
the model still answers it:

| | Spark on 0.101.0's prompt |
| --- | --- |
| asks | 43 |
| valid picks | **38 (88%)** |
| deliberate WAIT | 5 — every one on a one-candidate deck |
| fail-closed | 0 |
| OPAQUE | **15 of 15**, 0 WAIT, median 1309 ms |
| pick distribution | protect 30, build 4, mine 3, fight 1 |
| rich-scene asks | **6 of 6 protect** |

The urgency field changes the mix, not the validity: `protect` becomes dominant and `fight` nearly
disappears, because "now = something is being hurt this second" makes the zombie already on the owner
the obvious answer. The deck is still answered with a real id every time on the shipped format. H ran
while a sibling was swapping models again, so its median is indicative, not clean like D/E/G's.

## What he chose

The rich scene is two zombies, a ripe crop and a dropped ingot, with the owner 22 blocks away. The
eighteen rebuilt scene asks — six per format, two repeats per session — are the sharpest comparison,
because the same scene is built for every one:

| format | `lfm2.5:8b` | Spark |
| --- | --- | --- |
| OPAQUE | find 2, return 3, replenish 1, build 1 | **protect 4**, return 1, **fight 1** |
| PROSE | protect 2, return 2, farm 1, mine 1 | **fight 6** |
| SCORECARD | return 2, find 1, build 1, replenish 1, WAIT 1 | **protect 5**, **fight 1** |

Across the eighteen, `lfm2.5:8b` chose **fight zero times and protect twice**; Spark chose **fight 8 and
protect 9**. The modal pick moved from running away to standing between the owner and the threat. The
shipped cycle chose `fight` in D and `protect` in E and G.

The same-shortlist probes agree. Over the thirty rich asks per format including the shuffled probes,
`lfm2.5:8b`'s opaque picks were return 8, protect 6, mine 4, replenish 4, build 3, find 2, farm 2,
fight 1; Spark's were protect 18, fight 6, return 3, farm 2, replenish 1.

Spark is also less position-bound than `lfm2.5` was. The twenty-four shuffled opaque probes landed in
slots 0–7 as **2, 1, 4, 6, 3, 4, 1, 3**; `lfm2.5`'s were **8, 2, 7, 1, 0, 3, 2, 1** — the smaller model
took the first slot twice where the bigger one took it eight times. The opaque deck already removes the
assessor's order from the slot, so this is a difference in the model's attention, not in the interface.

## VRAM, and whether a client boots

Measured on this PC (RTX 3050 8 GB, Windows, `nvidia-smi` used/free MiB):

| state | nvidia-smi | Ollama's own split | client boots? |
| --- | --- | --- | --- |
| idle | 577 / 7465 | — | — |
| Spark resident | 6267 / 1775 | 5.3 GB, **51% CPU / 49% GPU**, context 262144 | **yes** — booted and ran a full 43-ask session |
| `lfm2.5:8b` resident | 6660 / 1382 | 7.3 GB, **13% CPU / 87% GPU**, context 128000; 5.97 GiB VRAM | **yes too** — `Status` 1 of 1 in 45 s |

The split is the cost of the smaller model fitting beside a client: at its default 262144 context Ollama
keeps about half of Spark on the CPU, which makes **system RAM** the resource to watch. With Spark
resident this 16 GB machine had 516 MB free; one attempt to load it *after* the client was already up
died on native memory (`Chunk::new`, 399 MB free) even though VRAM was fine. Loading the model first is
stable, and it is the order these sessions used.

The boot test did not separate the models the way 0.16.1 suggested. With `lfm2.5:8b` resident at
5.97 GiB — 1.38 GiB free — a client booted and passed `Status` in 45 s, and the model stayed resident.
The 0.16.1 failure was the same model with **529 MiB** free, which is what the free number depends on:
today's idle desktop uses 577 MiB where that session had more. So the honest statement is headroom, not
binary: Spark leaves **1775** MiB free and `lfm2.5` leaves **1382**, both above the 800–1400 MiB a
game-test client actually needs, and both below the preflight's conservative 2.5 GiB bar. A real client
at a higher resolution or with a texture pack eats the margin; neither model is safe to leave resident
on a card with another heavy application, and the preflight's unload remains the right default.

What separates them is not the boot but the judgement (below) and the system RAM: with Spark resident
this 16 GB box had 516 MB free; with `lfm2.5` it had 9.6 GB.

## What ships

`BrainPresets.OLLAMA.defaultModel` is now `SparkLLM/Spark-X2.6-4B:q4_k_m`. It does not lose on the
shipped deck — same 45 of 45 valid, same 0 WAITs — and it turns the rich-scene answer from running away
into standing between the owner and the threat. It costs 3.7× the latency (1.1 s, inside the decision
loop's budget) and most of the machine's free system RAM; it buys 393 MiB more VRAM headroom. The boot
test did not separate them today, so the reason is the judgement, with the VRAM headroom as a tie-break,
not the binary "one boots, one does not" the brief anticipated. `lfm2.5:8b` stays installed and stays
selectable for the machine that needs the speed.

Nothing behavioural changed: no verb, position, permission, plan type, prompt shape, gate or recorder.
`CobbieConfigUiTest` now asserts the new preset value; `SETUP-WINDOWS.md` names the measured choice.

## Limits

- **One temperature, one world, one scene family.** The judgement flip is real in this harness over 129
  asks; it is not a distribution, and the rich scene is synthetic.
- **The latency is Spark's real cost.** 1.1 s per decision on the shipped deck; a chat reply is slower
  than `lfm2.5`'s. The decision loop tolerates it. A player waiting on a spoken answer may not.
- **The 262144 context is Ollama's default for this model, not a design choice.** Capping `num_ctx`
  would put more of it on the GPU and cut both latency and RAM pressure; that changes the request shape
  and was not done in a measurement release.
- **Session F is counted for picks, not for time**; it ran while a sibling client swapped models on the
  GPU.
- **The scorecard is unused and still unreliable**: 33 of 42 valid, nine WAITs, and no check that the
  scores are right — only that the rows are complete.

## Reproducing it

```bash
tools/gametest-preflight.ps1                      # unloads Ollama, checks free VRAM
COBBIE_PROVIDER=ollama COBBIE_BASE_URL=http://127.0.0.1:11434 \
COBBIE_MODEL='SparkLLM/Spark-X2.6-4B:q4_k_m' \
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest \
  -PcobbieTests=LiveDecision --no-build-cache --rerun-tasks
```

with `C:/Users/rishi/Agent/.gametest.lock` held for the duration. The journal lands at
`build/run/clientGameTest/cobbie-live-decisions.jsonl`; the committed copy is
`metrics/live-model-0.102.0.jsonl`, one JSON object per ask with the session, the deck as presented, the
raw answer, the parsed decision, its origin and the latency. Every number on this page is a count or a
median over that file.
