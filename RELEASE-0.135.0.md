# Cobbie 0.135.0 — the walk reads the next step, and the sixth criterion

Artifact: `cobbie-0.135.0.jar`.

This slice carries three product fixes and one measurement. The measurement is the first full
24,000-tick day on `SparkLLM/Spark-X2.6-4B:q4_k_m` where **all six gate criteria pass**, including
the corrected-preference criterion 0.134.0 went red on. The fixes are the ones that made the day —
and the companion — trustworthy.

**The sentence the lava was worth writing down:** *a companion that dies on an errand is worse than
one that stays home.* The first 0.135.0 probe's `find` walked into a lava pool and burned to death:
`stood in lava=true; hazard attempts=0 refused=0`, three rescues, dead at `532.5 -60 4.5`. The
pathfinder had not sent him there — its route was a clean detour with zero lava nodes — and the
pool was uncontained, so it spread across the flat surface into the route **after** the path was
computed. Nothing on a walk asked what the next square was; the only hazard reading was
`hazardOnBody()`, five ticks after contact. The guard had been bypassed by omission, not by a
branch: the walk never consulted the vocabulary the rescue uses.

## What changed

- **The walk reads its next step.** `CobbieEntity.walkAheadTick()` runs on the tick, after the body
  has moved and before the rescue checks. It reads the route's next node and the block under it
  through `hazardWord()` (lava, fire, a campfire, hot ground, a berry bush, a cactus) and, when the
  next square is one of them, ends the plan with `the way ahead is lava`, drops the route, records
  `Metrics.hazard("walk", …)`, and says why. It stands down while something is on him or he is
  fighting. A route the world changed under now ends **before** the step, not five ticks into it.
- **The pathfinder's lava, fire and damaging nodes are walls again.** `PathType`'s malus is the cost
  of **entering** a node, and only a negative one blocks it. The constructor had `LAVA` and
  `DAMAGING` at `+24`/`+16` (vanilla: `-1.0` walls; fire `16.0`), so lava was a 24-cost step. All
  three are `-1.0f` again, with the failure quoted beside them.
- **The assessor and the executor ask the same mining question.** `canStartMining` now applies
  `breakRefusal` as well as `dropRefusal`. 0.134.0 offered `3 oak log within reach` to a body with
  no axe, and the executor refused it at start; the card was a promise made before the check.
- **The pickup reach has one owner.** `CobbieEntity.pickupSweep(BlockPos)` owns the 1.6 inflate that
  `collectWithinReach` sweeps, and a test that places an item can assert against the body's own box
  instead of a copied number.

The two fixture traps from 0.134.0 are also closed in `CobbieUnscriptedSessionTest`: the ingot is
placed 3.5 blocks from `cobbie.position()` along the empty z-axis, outside `pickupSweep`, and the
correction is issued only in a true idle window with the body and owner held still. The session's
lava pool and `CobbieLavaPathTest`'s pools are stone-rimmed at the surface, because a source with air
beside it flows; the "9 sources" the step records is now the nine the fixture places.

## What was observed

One 24,000-tick day, **2026-12-13 15:49–16:20 IST**, on master `a6eedfa2` (0.134.0) plus this
slice, one full run:

- **`READY — ready — SparkLLM/Spark-X2.6-4B:q4_k_m answered in 24,942 ms`** — the cold load.
- **10 decisions asked, 10 answered by the model, 10 taken**, `origins={model=10}`,
  `scripted=0 rejected=0 unanswered=0`, **0** unparseable, 0 empty, 0 prose refusals, **0 WAIT**.
- **Latency: min 339 ms, median 388 ms, mean 407 ms, max 559 ms** — all ten warm; the longest gap
  between asks was 2,408 ticks (about two minutes), inside the keep-alive window.
- **Behaviour kinds: 4** `{replenish=1, build=2, return=1, find=6}`; **10 of his own plans started
  and 10 completed**; all plans **13 started / 12 completed / 1 abandoned / 0 failed / 0 refused**.
- **Criterion 5 is proven:** `preference: before=true after=false newVein=false later=false;
  notes=1; vetoes=1 line="[metrics] t=13960 preference removed="mine (never mine oak_log)""`;
  `bodyHeld=true ownerHeld=true; heldTicks=2422`; the recorder totals **1 noted, 6 candidates
  removed for one**; `3/3` oak logs standing at all three checks; no oak-log plan started.
- **Gate line:** `GATE: met (mechanical half) behaviours=4 [replenish, build, return, find]
  closedSeparations=2/2 stoodInLava=false hazardsRefused=0/0 worstAnswer=1t`; the class is
  **`1 passed, 0 failed of 1 — {CobbieUnscriptedSessionTest=ok}`**; `BUILD SUCCESSFUL in 32m 4s`.
- **The other five criteria:** hazards 0/0 (one danger record, a `find` started 7.0 blocks from lava
  and never in it); 2/2 separations closed (500 blocks in 2,116 ticks, 40 blocks in 71; 23,934
  samples, 0 missing); interruption `first sign of movement after 2 ticks` (recorder 1 tick),
  sandstone 8/8, 3 interventions answered worst 1 tick; 12 of 12 completed plans carry a `Details:`
  line.
- **The lava proof:** `CobbieLavaPathTest` — a static pool on the line → detour COMPLETED,
  `lavaNodes=0`, `enteredLava=false`; a target inside the pool → FAILED with a reason, no entry; a
  lava source placed on the route's last node after the walk starts → plan CANCELLED with
  `the way ahead is lava`, `enteredLava=false`, and
  `hazard act=walk refused=true why="the way ahead is lava at 17 -60 -8"`. **1 passed of 1.**
- **Unit tier:** `cleanTest test` — **67 classes / 585 tests / 0 failed / 6 skipped** on the
  released tree.
- **The in-game classes this slice can reach:** `CobbieLavaPathTest` (1/1), `CobbieHazardEscapeTest`
  (1/1) and the day (1/1). `CobbiePlanTest`/`CobbieFollowTest` were not run: the change adds a
  pre-step refusal and the malus fix, neither of which changes navigation semantics.

The full page, with the per-decision table, the comparison to 0.134.0's run and the lava case in
full, is [`metrics/local-brain-spark-0.135.0.md`](metrics/local-brain-spark-0.135.0.md); the journal
is [`metrics/local-brain-spark-0.135.0.jsonl`](metrics/local-brain-spark-0.135.0.jsonl).

## What this does not claim

- **A distribution.** One day, one seed, one model tag, temperature 0.7. Four kinds and ten
  completed own plans are this day's record, not a rate.
- **That Spark judges better than the 8B.** It took every card offered; six of ten were `find`.
- **That the green gate line is the whole gate.** It is the five mechanical criteria; the sixth is
  proven by the veto line quoted above.
- **That no walk can ever die.** A block that appears **under** his body, a piston, a creeper's
  knockback or a fall can still put him in lava; the five-tick rescue remains the last line, and the
  new guard covers the next **square**, not the whole route. What is proved is the case that killed
  the probe: a world change on the route ahead now ends the walk with a reason.
- **A human owner.** The owner is a script.
- **The 15 s server stalls.** The run's log has the same `Can't keep up!` blocks earlier runs had
  (43); they are this gametest client's property and the day's counts are unaffected in kind.
