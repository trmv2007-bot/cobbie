# Cobbie 0.137.0 — the full suite, once

Artifact: `cobbie-0.137.0.jar`.

The in-game registry reached **139 classes**, and this release is the first time every one of them
ran, once, on one push, with the result recorded per chunk: **128 passed, 11 failed, 0 skipped**, in
**2h 18m 46s** of client time across 17 runs. The full record is
[`metrics/full-suite-0.137.0.md`](metrics/full-suite-0.137.0.md).

Nothing in the mod's behaviour changed in this slice. The version carries the measurement: what green
means for this tree, which reds are the harness lying and which are the mod, and what the suite still
cannot see.

## What the run found

- **Eleven reds: eight fixtures, three real defects, no provider failure.** Every one is named with
  its failing line in the page; none was re-run to make it green.
- **The most valuable red is the night day.** `CobbieNightSessionTest` passed all six of its night
  criteria over 24,000 ticks and then failed its preference check: the correction removed no candidate
  (`vetoes=0`) because the fixture gave him a pickaxe and no axe, and since 0.135.0 the assessor
  refuses an oak-log card he cannot start. The check had been unmeasured since 0.135.0; this run is
  what caught it. RIS-256.
- **The three real defects:** a model promise delivered with no plan behind it under Spark
  (`CobbieNarrationTest`, RIS-262); a guard refusal costing a second model call
  (`CobbieBornFailingTest`, RIS-263); a `REPLENISH` plan that cannot pick up the ingot the gate drops
  beside him (`CobbieMetricsGateTest`, RIS-264).
- **One environment failure, named:** chunk 7's client died with a `GpuOutOfMemoryException` on the
  8 GB card after `CobbieBonemealTest`. The six classes it cut off were re-run together as chunk 7b and
  are green 6 of 6. The machine drop in chunk 15 was the same shape: `CobbieHarnessTest` and
  `CobbiePortalTest` were re-run as 15b, green 2 of 2.

## The two session days

- `CobbieUnscriptedSessionTest`: **1 passed of 1**, `BUILD SUCCESSFUL in 34m 56s`, 24,000/24,000 ticks,
  gate `met behaviours=3 [replenish, build, find] closedSeparations=2/2 worstAnswer=1t`.
- `CobbieNightSessionTest`: **0 passed of 1**, `BUILD FAILED in 33m 13s` — six criteria pass, the
  preference instrument fails on an empty deck. Verdict **fixture**.

Both ran on `b88e0332` (0.136.0 merged) with Spark passed through `-Pcobbie.session.brain`; the other
137 classes ran on `ffda79a5e` (0.135.0). The page says which class ran on which tree.

## What green means for this version

- `CobbieGameTests.ALL` registers **139**, the run printed **139** results, and the registry count
  was asserted per chunk against its `running N class(es)` line.
- The reds are named, not hidden: the eight fixture reds mean those classes measured nothing this run,
  and the three real reds are measured failures.
- Unit tier on the merged tree: **68 classes, 592 tests, 0 failed, 6 skipped** (the six opt-in live
  checks). A single transient `SapiVoiceEngineTest` failure was seen earlier and named rather than
  re-rolled: the same PowerShell script by hand wrote an 80,056-byte WAV and two targeted re-runs were
  green.

## What this does not claim

- Not the same instrument as 0.100.1's one-process suite: a fresh client and world per chunk breaks
  cross-class contamination at every boundary, so a leak spanning two chunks is invisible here.
- One tree, two revisions: 0.136.0's card start gate is not exercised by the 137 classes that ran on
  0.135.0.
- The model is present, not judged: the suite asserts the mod's contracts around Spark, not that
  Spark chooses well, over one day and one seed.
- Nothing covers a second player, the in-game voice path, a real game restart, render behaviour beyond
  screenshots, or a distribution over seeds.
