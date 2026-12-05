# Cobbie 0.102.0 — the other approved model, measured

0.100.0 measured one local model against three prompt formats and shipped the opaque deck. This release
finishes that comparison: the second approved model on this PC, `SparkLLM/Spark-X2.6-4B:q4_k_m`, asked
the same 43 questions in the same harness, three sessions. The numbers and the journal are in
`metrics/live-model-0.102.0.md` and `metrics/live-model-0.102.0.jsonl`.

The short version: **the smaller model is the one to ship locally.** It answers the shipped deck with a
valid id every time (45 of 45); on the eighteen rich-scene asks it chose `fight` 8 and `protect` 9 where
`lfm2.5:8b` chose `fight` zero and `protect` twice; and it leaves enough VRAM for a client to boot with
it already loaded, with more of the card left over. It pays for that in latency: about 1.1 s per decision against 0.30 s, with half of it on the
CPU at Ollama's default 262144 context.

## The four numbers

Headline: the shipped OPAQUE deck, 15 asks per session.

| | `lfm2.5:8b` (0.100.0) | `Spark-X2.6-4B` (0.102.0) |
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

Both models took **119 valid picks of 129**. They differ in the other ten: `lfm2.5` failed closed five
times (the invented `op-2` on one-card prose decks) and waited five; Spark never failed closed and
waited ten, every WAIT on a one-candidate deck. The scorecard
remains a measurement format and is still unused. Session F of Spark — the timeout — overlapped a
sibling client on the GPU; its picks are counted and its latency is not used.

## What he chose

The rich scene is two zombies, a ripe crop and a dropped ingot, with the owner 22 blocks away. Across
the eighteen rebuilt scene asks (six per format):

| format | `lfm2.5:8b` | Spark |
| --- | --- | --- |
| OPAQUE | find 2, return 3, replenish 1, build 1 | **protect 4**, return 1, **fight 1** |
| PROSE | protect 2, return 2, farm 1, mine 1 | **fight 5**, return 1 |
| SCORECARD | return 2, find 1, build 1, replenish 1, WAIT 1 | **protect 4**, **fight 1**, replenish 1 |

Across the eighteen, `lfm2.5:8b` chose **fight zero times and protect twice**; Spark chose **fight 8 and
protect 9**. The modal pick moved from running away to standing between the owner and the threat. Spark also
spreads across the shuffled deck (opaque slot counts 2, 1, 4, 6, 3, 4, 1, 3) where `lfm2.5` took the
first slot eight times of twenty-four. The shipped cycle chose `fight`, `protect` and `farm` in the
three sessions; the `farm` cycle completed the harvest.

## VRAM, and whether a client boots

Measured on this PC (RTX 3050 8 GB, Windows, `nvidia-smi` used/free MiB):

| state | nvidia-smi | Ollama's own split | client boots? |
| --- | --- | --- | --- |
| idle | 577 / 7465 | — | — |
| Spark resident | 6267 / 1775 | 5.3 GB, **51% CPU / 49% GPU**, context 262144 | **yes** — booted and ran a full 43-ask session |
| `lfm2.5:8b` resident | 6660 / 1382 | 7.3 GB, **13% CPU / 87% GPU**, context 128000 | **yes** — `Status` 1 of 1 in 45 s |

The split is the cost of fitting beside a client: at 262144 context Ollama keeps about half of Spark on
the CPU, which makes **system RAM** the resource to watch. With Spark resident this 16 GB machine had
516 MB free, and loading it *after* the client was already up died once on native memory (`Chunk::new`,
399 MB free). Loading the model first is stable and is the order these sessions used.

The boot test did not separate them today: `lfm2.5` at 5.97 GiB left 1382 MiB and a client booted and
passed `Status` too. The 0.16.1 failure was the same model with 529 MiB free — the desktop's own footprint
decides that number. Spark's advantage is 393 MiB more headroom, not a binary boot/no-boot; its cost is
that it leaves 516 MB of system RAM where `lfm2.5` leaves 9.6 GB.

## What changes

- `BrainPresets.OLLAMA.defaultModel` is now `SparkLLM/Spark-X2.6-4B:q4_k_m`, for the judgement and the
  extra VRAM headroom, not for a boot it wins outright. The Ollama preset writes that tag; a fresh
  install is still keys-first hosted and is untouched.
- `SETUP-WINDOWS.md` names Spark as the local choice, with the measured numbers.
- `CobbieConfigUiTest` asserts the new preset value.
- No behaviour, no verb, no permission, no plan type, no prompt shape, no gate, no recorder change.

## Evidence

- Unit tier on the final tree: **458 tests, 53 classes, 0 failed, 6 skipped**.
- In game: `CobbieConfigUiTest` 1 of 1 (`ok`, 36 s), `CobbieStatusTest` 1 of 1 with Spark resident and
  1 of 1 with `lfm2.5` resident, and `CobbieLiveDecisionTest` in D (39 picks / 4 WAIT / 0 fail),
  E (40 / 3 / 0), G (40 / 3 / 0), the contended F (40 / 2 / 1), and H on 0.101.0's shipped prompt
  (38 / 5 / 0; opaque 15 of 15; protect 30, fight 1).
- The measurements: `metrics/live-model-0.102.0.md`; the journal: `metrics/live-model-0.102.0.jsonl`
  (220 records: 215 asks + five fail-closed probes).

## Not settled

- **One temperature, one world, one scene family.** The judgement flip is real in this harness over 129
  asks; it is not yet a distribution.
- **Spark's latency is the cost.** 1.1 s per decision, and a chat reply is slower than `lfm2.5`'s. The
  decision loop tolerates it; a player waiting on a spoken reply may not.
- **The 262144 context is Ollama's default for this model, not a choice.** Capping `num_ctx` would put
  more of it on the GPU and cut both latency and RAM pressure; that is a request-shape change and was
  not made in a measurement release.
- **The scorecard is still unused and still unreliable.** It is kept as a `Style` value for the next
  comparison, not shipped.
- **The comparison deck predates 0.101.0's `urgency` field.** The matched comparison (D/E/G) is on the
  0.100.x deck; one session on the shipped prompt (H) still answered 15 of 15 and chose `protect` six
  times of six on the rich scene, but a full three-session comparison on the final prompt is the next
  sample.
