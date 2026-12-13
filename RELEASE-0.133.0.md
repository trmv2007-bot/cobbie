# Cobbie 0.133.0 — the same day, after the trap fix

Artifact: `cobbie-0.133.0.jar`.

0.132.0 made the assessor ask whether a card can **finish** inside the rules that will govern its last
step, bounded `find` to the return line, and made a rule-cancelled plan leave a six-minute mark. This
version measures what that changed for the only configuration a person actually runs — `provider: ollama`,
`base_url: http://127.0.0.1:11434`, `model: lfm2.5:8b` — on the same 24,000-tick day, the same world
and the same owner script as 0.131.0's page. Nothing in the product's behaviour changed in this slice;
the version exists to carry the measurement and the record.

**The answer, in one paragraph:** the trap is gone and the gate is not met. `lfm2.5:8b` answered
**9 of 9** decisions with a parseable choice, **0 WAIT**, and six of its seven `find` picks walked out
13–22 blocks and came back: **7 started, 6 completed, 0 cancelled by the companion's own return rule**
(0.131.0: 8 started, 0 completed, 8 cancelled). The seventh was cancelled before its first step because
the fixture walked the owner 40 blocks away mid-plan — the situation `RuleCooldowns` exists for, not
the old trap. The day completed **two** behaviour kinds (`build`, `find`), not one and not the three
the gate asks for, so the gate line is `GATE: not met behaviours=2 [build, find]`. The full page, with
the per-decision table and the line-by-line comparison to 0.131.0, is
[`metrics/local-brain-0.132.0.md`](metrics/local-brain-0.132.0.md); the journal is
[`metrics/local-brain-0.132.0.jsonl`](local-brain-0.132.0.jsonl).

## What was observed

One 24,000-tick day, **2026-12-13 13:43–14:15 IST**, on master `48ba0f77` (0.132.0),
`BUILD SUCCESSFUL in 31m 57s`, one full run after one launch cancelled before the world loaded (its log
path did not exist yet; no measurement lost):

- **9 decisions asked, 9 answered by the model**, `origins={model=9}`, `scripted=0 rejected=0
  unanswered=0`, `0 of 9` unparseable after `stripThinking`, 0 empty, 0 refusals, **0 WAIT**.
- **Latencies: min 225 ms, median 235 ms, max 22,428 ms.** Eight decisions came in **225–305 ms**; the
  one 22.4 s decision followed a 6 min 24 s gap with no ask, the same order as the 29.9 s cold probe —
  the model was unloaded between asks. The connection probe itself paid **29,938 ms**.
- **`find`: 7 started, 6 completed, 0 cancelled by its own walk.** The one cancellation is a `find`
  that started 116 ticks before the owner was moved 40 blocks in the day's call-home step; the return
  rule fired at 51 blocks and the separation closed in 128 ticks. Every other `find` carries its own
  evidence line, e.g. `arrived at 47 -60 7` then `arrived at 26 -60 0`.
- **The completability gate acted on another family too:** at the third decision (13:49:17) the assessor's own line reads
  `build not offered: its own rules would end it early (furthest 24 block(s) of a 23-block line, 3
  step(s) of 6, ~60t of 3600)`. At 14:01:08 (recorder `t=16280`) it withheld its only card (`the nearest square ... is 23
  blocks from you, at the 24-block line`), the deck was empty and the model was not asked.
- **Behaviours: 2 kinds** `{build=2, find=6}`; 9 own plans started, 8 completed. **Gate line:**
  `GATE: not met behaviours=2 [build, find] closedSeparations=2/2 stoodInLava=false hazardsRefused=0/0
  worstAnswer=1t`.
- **Criteria 2–6 pass:** hazards 0/0 (`dangers recorded=1`, a find plan started 6.08 blocks from lava
  and never in it); 2/2 separations closed (the 500-block move in 2,116 ticks, 23,928 samples, 0
  missing); **interruption** `plan 6 -> CANCELLED; latency=2 ticks; sandstone in chest=8/8`, 3
  interventions answered, worst 1 tick; **preference** `before=true after=false newVein=false
  later=false; vetoes=1; notes=1`, held 2,400 ticks later with 3/3 logs standing; **10 of 10**
  completed plans carry a `Details:` line.
- **Unit tier:** the merged tree's `./gradlew cleanTest test` result is beside this note in the
  PR/report; the in-game class is `1 passed, 0 failed of 1 — {CobbieUnscriptedSessionTest=ok}`.

## What this does not claim

- **That the trap fix alone produced the day's shape.** The model is temperature 0.7 and its first pick
  differed between the two days (`find` in 0.131.0, `build` here). The two runs are the same fixture,
  not a paired experiment; the comparable family-level fact is `find` taken then finished.
- **The three-kind gate.** The day produced two kinds. Nothing here shows a person would see three on
  this configuration; the model still never declined a card.
- **The cooldown read live.** The one rule cancellation left a mark, but the day's last ask was at
  t=22,542 and the clock stopped at t=24,636, so nothing asked at that spot again. The forced class in
  0.132.0 is the mark's only proof, and this day does not extend it.
- **Every detour.** The bound is against the card's own step targets, not every A* node; a walk that
  detours past the line can still be cancelled, which is what the mark covers.
- **Plan durations from the `[metrics] t=` stamp.** On this day the stamp was not monotonic (plan 8
  started `t=14020`, ended `t=14000`; plan 3 both at `t=6840`, with 11–14 s between the log lines).
  Counts and evidence lines are unaffected, and the page quotes only those. The recorder's tick stamp
  is filed as a defect of the instrument, not fixed here.
- **A human owner.** The owner is a script. **Spark-X2.6-4B.** Never run.
- **That the green class is the gate.** The class asserts the process; the gate line is reported and
  says `not met`.
