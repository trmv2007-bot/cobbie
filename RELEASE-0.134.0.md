# Cobbie 0.134.0 — the other local model, measured

Artifact: `cobbie-0.134.0.jar`.

Nothing in the product changed in this slice. The version carries the measurement of the second
approved local model — `SparkLLM/Spark-X2.6-4B:q4_k_m` — on the same 24,000-tick day, the same world
and the same owner script as 0.133.0's page, and the three-column comparison that lets a person choose
between the two models he actually has on disk.

**The answer, in one paragraph:** the 4.4 B model met the mechanical gate where the 8 B did not —
**9 of 9** decisions answered with a parseable choice, **0 WAIT**, and **three behaviour kinds**
completed (`build` 2, `find` 4, `return` 1) against the 8B's two — and the same run went **red** on its
own preference guard: `vetoes=0`, because the correction landed while he was walking on a `find`
and the card's disappearance cannot be separated from his own walk. So the day proves criterion 1 and does not
prove criterion 5. The one card refused at start was the fixture's iron ingot: it read as **2 blocks
away** this time, inside the companion's own 2.6-block pickup sweep, which took it in the 502 ms the
model needed to answer. That is the fixture, not the model and not the executor.

**The recommendation, one sentence:** run `SparkLLM/Spark-X2.6-4B:q4_k_m` — on the same day it
completed **three behaviour kinds** where `lfm2.5:8b` completed **two**, at a warm median of **361 ms**
against 235 and **2.86 GiB** of VRAM against 6.2 GiB.

The full page, with the per-decision table and the line-by-line comparison to 0.133.0's page, is
[`metrics/local-brain-spark-0.134.0.md`](metrics/local-brain-spark-0.134.0.md); the journal is
[`metrics/local-brain-spark-0.134.0.jsonl`](metrics/local-brain-spark-0.134.0.jsonl).

## What was observed

One 24,000-tick day, **2026-12-13 14:22–14:54 IST**, on master `2ab4bb50` (0.133.0), one full run:

- **`READY — ready — SparkLLM/Spark-X2.6-4B:q4_k_m answered in 23,315 ms`** — the cold load the first
  request pays, 6.6 s faster than the 8B's 29.9 s probe on the same fixture.
- **9 decisions asked, 9 answered by the model**, `origins={model=9}`, `scripted=0 rejected=0
  unanswered=0`, **0 of 9** unparseable, 0 empty, 0 prose refusals, **0 WAIT**.
- **Latencies: min 300 ms, median 361 ms, mean 3,504 ms, max 27,824 ms.** Seven of the eight warm
  decisions came in **300–502 ms**; the one at 27.8 s followed a 7 min 29 s gap with no ask
  (`t=13772` → `t=21259`), the model unloaded between them — the same shape as the 8B's 22.4 s.
- **Behaviour kinds: 3** `{build=2, find=4, return=1}`; **11 plans started, 9 completed, 2
  abandoned, 0 failed, 1 refused**; his own **8 started, 7 completed, 0 unfinished**.
- **`find`: 5 started, 4 completed, 1 cancelled by the separation rule** — the one that fired when the
  owner walked to the new vein. That cancellation left 0.132.0's cooldown mark, and **the mark was
  read live six times**, from `5873 ticks of the 6000-tick cooldown left` down to `228`, with **four
  empty-deck wakes** (`t=16,160 / 17,360 / 18,560 / 19,760`) where the model was never asked. The
  mark expired before the next `find`, taken at `t=21,259`.
- **Gate line:** `GATE: met (mechanical half) behaviours=3 [build, find, return]
  closedSeparations=3/3 stoodInLava=false hazardsRefused=0/0 worstAnswer=1t`.
- **Criteria 2–4 and 6 pass:** hazards 0/0 (`dangers recorded=1`, a `find` started 7.0 blocks from
  lava and never in it); **3/3 separations closed** (the 500-block move in 2,117 ticks, the
  preference-step walk in 3 ticks, the call-home move in 75 ticks; 23,928 samples, 0 missing);
  **interruption** `latency=3 ticks` (first movement; the recorder's first action is 1 tick),
  `sandstone in chest=8/8`, 3 interventions answered worst 1 tick; `call home: arrived=true in 160
  ticks`; **9 of 9** completed plans carry a `Details:` line.
- **Criterion 5 is not proven, and the class says so:** `preference: before=true after=false
  newVein=false later=false; vetoes=0; notes=1`, `Preferences: 1 noted, 0 candidate(s) removed for
  one`. The class line is **`0 passed, 1 failed of 1 —
  {CobbieUnscriptedSessionTest=FAILED}`**, one check: `the correction removed no candidate: vetoes=0
  (the owner's words never reached OwnerVeto)`.
- **The dead card:** `[metrics] t=500 plan refused request="picking up the Iron Ingot"
  reason="there's nothing to pick up around here"` beside the card's own reason `a Iron Ingot is
  lying 2 blocks away`. The fixture places the ingot 3 blocks from his block position; his fractional
  position made it read 2, inside `new AABB(blockPosition()).inflate(1.6)` (2.6 blocks), and the
  pickup sweep runs every 20 ticks (`PICKUP_INTERVAL`). The sweep took it before the plan started.
- **Unit tier:** `cleanTest test` — **67 classes / 585 tests / 0 failed / 6 skipped** on the released
  tree (the same tree as master plus documentation; the in-game class is the run above).

## What this does not claim

- **A distribution.** One day, one seed, one model tag, temperature 0.7. Three kinds on this day is
  this day's record; the 8B's two-kind day does not mean it can never produce three.
- **That Spark judges better.** It never declined a card and took `find` five times; the measurable
  difference is the spread of families, not the quality of each pick. It also spent its first pick on
  a card the fixture had already satisfied.
- **Criterion 5.** Not proven; the class's guard says so in its own words, and the page marks it red.
- **That the fixture's `replenish` card is a mod defect.** It is a fixture trap, filed as a fixture:
  the ingot must sit beyond the sweep measured from the companion's own position, not from his block.
- **The 15 s server stalls.** The run's log has the same `Can't keep up! … Running 15,0xx ms or 300
  ticks behind` blocks the 0.132.0 run had **43 of**; they are this gametest client's property, and
  the day's counts and latencies are unaffected in kind. The cause is not claimed.
- **A human owner.** The owner is a script, exactly as in 0.124.0–0.133.0.
- **That the green gate line is the whole gate.** It is the five mechanical criteria; the sixth is the
  preference and it is red. The honest pair is a met gate line beside a failed class.
