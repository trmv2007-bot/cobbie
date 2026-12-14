# The full suite, once — 139 classes, 0.137.0

**Verdict: every one of the 139 registered classes ran and produced a result — 128 passed, 11 failed,
0 skipped, 2h 18m 46s of client time across 17 runs. But green is not the whole story: eight of the
eleven reds are fixture defects (the class cannot measure what it names) and three are real defects in
the mod. None is a provider failure. The most valuable red is the night day, and it is the only
assertion red in the run: 0.135.0's break gate reached a fixture nobody had re-run since.**

The run: `ffda79a5e` (0.135.0) for the 137 ordinary classes, `b88e0332` (0.136.0, merged before the
session days) for the two 24,000-tick sessions, under `C:/Users/rishi/Agent/.gametest.lock`, one fresh
client and world per chunk, `--no-build-cache --rerun-tasks`. The brain was Rishi's configured
`SparkLLM/Spark-X2.6-4B:q4_k_m` on `127.0.0.1:11434`, passed to the client with
`-Pcobbie.session.brain` (memory-only `COBBIE_*` variables, no config file written);
`cobbie.session.model` stayed at `required`, so a session that got no model answer would fail rather
than pass on the deterministic path.

The one number that says what green means here: `CobbieGameTests.ALL` registers **139** classes and
the run printed **139** results — 128 `ok` and 11 `FAILED`. The registry count and the run agree.
Nothing was skipped.

## How it was run

The registry was split into contiguous 12-class chunks in registry order, written to
`C:/Users/rishi/Agent/fullsuite/chunks.txt` first. Each chunk got its own client boot, its own world
(the preflight deletes `saves/`), and its own `[gametest] running N class(es)` line, so a machine
drop costs the chunk in flight and nothing else. A chunk's summary was appended to
`C:/Users/rishi/Agent/fullsuite/progress.md` before the next chunk started; a chunk with a summary on
disk was never re-run.

Three exceptions, all recorded:

- **Chunk 7's client crashed on a GPU OOM** after `CobbieBonemealTest` (see below), so the six classes
  after it had no result. They were re-run together as chunk **7b** — not the whole chunk, and not the
  six that had already been measured.
- **Chunk 15's process was killed mid-`CobbieHarnessTest`** when the device session dropped. The two
  classes without results were re-run as chunk **15b**; `CobbieMetricsGateTest` was already red and
  was not re-run.
- **Chunk 14 (the night day) was not re-run.** It is red; a red is named, never re-rolled.

No red class was re-run to make it green.

## The chunks

| chunk | classes | result | red | wall |
| --- | --- | --- | --- | --- |
| 1 | 12 | 10 passed, 2 failed | `CobbieRideTest`, `CobbieRespawnTest` | 3m 57s |
| 2 | 12 | 12 passed, 0 failed | — | 7m 03s |
| 3 | 12 | 12 passed, 0 failed | — | 4m 25s |
| 4 | 12 | 11 passed, 1 failed | `CobbieInteractTest` | 2m 55s |
| 5 | 12 | 12 passed, 0 failed | — | 4m 34s |
| 6 | 12 | 12 passed, 0 failed | — | 9m 00s |
| 7 | 12 | 5 passed, 1 failed, 6 unrun (client GPU OOM) | `CobbieNarrationTest` | 8m 04s |
| 7b | 6 | 6 passed, 0 failed | — | 1m 34s |
| 8 | 12 | 12 passed, 0 failed | — | 4m 20s |
| 9 | 12 | 12 passed, 0 failed | — | 6m 24s |
| 10 | 12 | 11 passed, 1 failed | `CobbieToolChoiceTest` | 6m 36s |
| 11 | 12 | 10 passed, 2 failed | `CobbieHungerTest`, `CobbieMemoryWorldTest` | 3m 06s |
| 12 | 2 | 0 passed, 2 failed | `CobbiePermissionTest`, `CobbieBornFailingTest` | 1m 39s |
| 13 | 1 | 1 passed, 0 failed | — | 34m 59s |
| 14 | 1 | 0 passed, 1 failed | `CobbieNightSessionTest` | 33m 14s |
| 15 | 3 | 0 passed, 1 failed, 2 unrun (process killed) | `CobbieMetricsGateTest` | 6m 03s |
| 15b | 2 | 2 passed, 0 failed | — | 0m 53s |

Each chunk's exact `running N class(es)` and `summary: X passed, Y failed of N` lines are in
`C:/Users/rishi/Agent/fullsuite/progress.md`; the per-chunk logs (`chunk-01.log` … `chunk-15.log`,
`7b.log`, `15b.log`, `unit.log`, `unit-final.log`) sit beside it.

## The eleven reds, with a verdict and the line

| # | class | chunk | verdict | the line that proves it |
| --- | --- | --- | --- | --- |
| 1 | `CobbieNightSessionTest` | 14 | **fixture** — the run's most valuable red | `CobbieNightSessionTest.java:689` — `the correction removed no candidate at night: vetoes=0`; the step reports `offered before=false` |
| 2 | `CobbieRideTest` | 1 | **fixture** (timing-dependent) | `Optional.orElseThrow` in the `awaitPlan` predicate, `CobbieRideTest.java:586`, called from `deathReleasesVehicle:443` — the companion is legitimately absent between death and respawn |
| 3 | `CobbieRespawnTest` | 1 | **fixture** | `CobbieRespawnTest.java:47` waits for `killTick + 39` with a 20-tick budget; `waitFor` runs one tick per iteration |
| 4 | `CobbieInteractTest` | 4 | **fixture** (stale since 0.104.0) | `CobbieInteractTest.java:111` — `rod refused outright: I cannot fish …`; the refusal now happens where the instruction is read (`CobbieEntity.java:1497`) |
| 5 | `CobbieNarrationTest` | 7 | **real** | `CobbieNarrationTest.java:228` — `"cobbie shear that sheep" -> no new plan … he said: "I'll shear that sheep for wool."` |
| 6 | `CobbieToolChoiceTest` | 10 | **fixture** (offer-time refusal ignored) | `CobbieToolChoiceTest.java:206` ignores `offerPlan`'s refusal; `no plans after 21` |
| 7 | `CobbieHungerTest` | 11 | **fixture** (harness swallowed output) | `CobbieHungerTest.java:492` expects `/cobbie status` on the client; `CobbieTestSupport.command` sends it to a sink (since 0.129.0) |
| 8 | `CobbieMemoryWorldTest` | 11 | **fixture** (born broken) | `CobbieMemoryWorldTest.java:108` sends `/cobbie remember …`, a subcommand that has never existed |
| 9 | `CobbiePermissionTest` | 12 | **fixture** (scene interaction) | `CobbiePermissionTest.java:311` parks the owner on the 24-block limit; the shortlist is `op-1(return)` |
| 10 | `CobbieBornFailingTest` | 12 | **real** | `CobbieBornFailingTest.java:606` — `the refusal asked the model again 2 times; a plan was born and its failure started a follow-up` |
| 11 | `CobbieMetricsGateTest` | 15 | **real** | `CobbieMetricsGateTest.java:187`; the plan's own line: `collect [failed) x2 — nothing to pick up around here` |

### The most valuable red: the night day's preference was measured on nothing

`CobbieNightSessionTest` ran its 24,000 ticks and **all six of its criteria passed** — behaviours
3 `[help, build, find]`, no dangerous unsolicited act, 4/4 separations closed, interruption answered
in 1 tick, preference held, 12/12 completions carrying a `Details:` line. What failed is the seventh,
extra check: `the correction removed no candidate at night: vetoes=0`
(`CobbieNightSessionTest.java:689`, class assertion at `:214`). Its own step line says why:
`offered before=false`. The night fixture gives him an iron pickaxe (`CobbieNightSessionTest.java:300`)
but no axe, and since 0.135.0 the assessor asks `breakRefusal` before it offers a card: an oak log is
hardness 2.0, so in a survival world a body with no axe is refused
(`CobbieEntity.breakRefusal`: `slowByHand = hardness > 1.5f && !worldIsCreative()`). The day fixture
documents exactly this and gives him an iron axe (`CobbieUnscriptedSessionTest.java:323`). With no
candidate there was nothing for the correction to remove.

Verdict: **fixture** — but this is the red that earned the run. It is the only assertion red, it is a
real class-level change (0.135.0's break gate) reaching a class nobody named, and it had been sitting
unmeasured since 0.135.0 shipped. The check should fail on `!offeredBefore` as its precondition, and
the fixture should give him the axe the day fixture documents.

### The three real defects

**5. `CobbieNarrationTest` — a promise with no plan behind it.** With Spark answering, one of six
plain requests got a sentence that promised the act and no queued step: `"cobbie shear that sheep" ->
no new plan (lastPlan is still "cobbie take the sharpness off this axe") | he said: "I'll shear that
sheep for wool."` The 0.100.1 fallback replaced this shape with "i couldn't turn that into a step —
tell me again in different words"; it did not fire here. The model's promise is the trigger, the
delivery is the mod's. RIS-262.

**10. `CobbieBornFailingTest` — a guard refusal costs a second model call.** The TNT scene refused
correctly, said "i will not", started no plan — and asked the scripted brain twice. The class asserts
one call per ask, with the follow-up path explicitly excluded. Not provider-dependent: the brain there
is a local scripted HTTP server. RIS-263.

**11. `CobbieMetricsGateTest` — a replenish plan that cannot pick up the ingot.** The gate drops an
ingot beside him and drives one `REPLENISH`; the plan was born and then failed:
`replenish plan 3 did not complete: failed — picking up the Iron Ingot: 0/1 steps done, 1 failed,
1 retries. Details: collect [failed) x2 — nothing to pick up around here`. It reached a terminal
FAILED, so this is not the drive window running out — the collect verb did not see an item the fixture
had just placed. RIS-264.

### The eight fixture defects

All are written up, with their lines, in RIS-256. Short form:

- **`CobbieNightSessionTest`** — no axe at night, so no oak-log candidate to remove; the check that
  fails is the effect, and the precondition (`offered before=true`) was never asserted.
- **`CobbieRideTest`** — the `awaitPlan` predicate dereferences the companion with `orElseThrow()`
  while he is dead; a poll in the 40-tick respawn gap throws `NoSuchElementException: No value
  present`. Green alone at 0.110.0, red under full-suite timing.
- **`CobbieRespawnTest`** — `waitFor(…, 20)` cannot wait 39 ticks. The predicate is right and the
  budget is the bug; it can only pass if the preceding death wait happens to burn ~20 ticks.
- **`CobbieInteractTest`** — asserts the pre-0.104.0 behaviour: the rod should be accepted and then
  fail inside the plan. Since 0.104.0 the mod refuses where it reads the instruction.
- **`CobbieToolChoiceTest`** — ignores the refusal `offerPlan` now returns for "mine obsidian with a
  wooden pickaxe", then waits 200 ticks for a plan record that was never created.
- **`CobbieHungerTest`** — wants the client to hear `/cobbie status`, but the harness helper runs
  commands through a message sink (0.129.0's parse check), so the replies never reach the client. The
  `Food:` line itself is still printed by `CobbieCommands` and was never the missing thing.
- **`CobbieMemoryWorldTest`** — calls `/cobbie remember …`; the only place that phrase exists is the
  help sentence, which is a chat phrase. The class was born broken at 0.86.0.
- **`CobbiePermissionTest`** — parks the owner exactly on the separation limit to keep him out of the
  way, and the shortlist collapses to a single `return` card, so the memory-radius case measures the
  separation guard instead.

## The crash, named

Chunk 7's client died at 17:18:26 local, after `CobbieBonemealTest ok`:

```
com.mojang.renderpearl.api.device.GpuOutOfMemoryException: Could not allocate buffer of 134217728
  at … GlDevice.createBuffer(GlDevice.java:259)
  at … SectionRenderDispatcher.uploadTerrainBuffersToGpu(SectionRenderDispatcher.java:162)
```

The RTX 3050 has 8 GB and the preflight had unloaded the model before boot, but the client's own
terrain buffers plus the Spark model were too much by mid-run. This is the environment the CREW notes
describe, not a mod exception. The six classes the crash cut off (`CobbieShearTest`,
`CobbieLeadTest`, `CobbieTameTest`, `CobbieFarmProbeTest`, `CobbieBreedTest`,
`CobbieAnimalProbeTest`) were re-run as 7b and are green 6 of 6.

The other machine drop was not a class failure: chunk 15's process was killed mid-`CobbieHarnessTest`
when the device session dropped. `CobbieHarnessTest` and `CobbiePortalTest` were re-run as 15b and are
green 2 of 2.

## What this run does not cover

- **Cross-chunk state leaks.** A fresh client and world per chunk breaks the chain at every chunk
  boundary. A leak that spans two classes in different chunks is invisible here; a leak inside a
  chunk still shows. The 0.100.1 full suite was one process, so this chunked run is *not* the same
  instrument for leaks — it is a stricter one for isolation and a weaker one for contamination.
- **One tree, two revisions.** 137 classes were measured on `ffda79a5e`; the two session days on
  `b88e0332` after 0.136.0 merged. A defect introduced by 0.136.0's card start gate in a class that
  ran on 0.135.0 would not be caught by those 137 results.
- **The model is present, not judged.** `CobbieSmokeTest` and `CobbieChatTest` reached Spark and
  passed; `CobbieNarrationTest` and the two session days exercised live decisions. The suite asserts
  the mod's contracts around the model — a plan, a refusal, a line — never that Spark's choices are
  good, and never over more than one day and one seed.
- **The reds leave behaviours unverified.** The eight fixture reds mean those classes measured
  nothing this run: the night preference correction, ride-death release, the 40-tick respawn boundary,
  the fishing refusal, tool-tier refusal at the card, the status line, world memory, and the
  permission radius. The three real reds are measured failures, not gaps.
- **Nothing in the suite covers** a second player (all fixtures are one owner, `TestPlayer`), the
  voice path in game (SAPI is unit-tier only), a real game restart for persistence (`CobbiePersistence`
  is in-process), shader/render behaviour beyond screenshots, or a distribution over world seeds.

## The two session days

Both were run alone, one class per client, on `b88e0332` (0.136.0 merged), with
`-Pcobbie.session.brain=ollama,http://127.0.0.1:11434,SparkLLM/Spark-X2.6-4B:q4_k_m`.

**`CobbieUnscriptedSessionTest` — green, `1 passed, 0 failed of 1`, `BUILD SUCCESSFUL in 34m 56s`.**
The day ran 24,000 of 24,000 ticks with the model answering the asks; the gate line is
`GATE: met (mechanical half) behaviours=3 [replenish, build, find] closedSeparations=2/2
stoodInLava=false hazardsRefused=0/0 worstAnswer=1t`. Twelve plans were recorded, eleven completed
(the twelfth is plan 6, cancelled by the owner's own "come here" interruption at t=13262, answered in
2 ticks); the preference correction removed the oak-log candidate and kept it removed 2,410 ticks
later; the 168-block separation closed in 732 ticks.

**`CobbieNightSessionTest` — red, `0 passed, 1 failed of 1`, `BUILD FAILED in 33m 13s`.** 24,000
ticks, all six night criteria passed (see above); the seventh check, the preference instrument, failed
on an empty deck (`vetoes=0`) because the fixture gave him no axe. Verdict **fixture**; the line and
the reasoning are in the red table.

## The unit tier

`./gradlew cleanTest test --no-build-cache --rerun-tasks` on the merged tree: **68 classes, 592 tests,
0 failed, 6 skipped, `BUILD SUCCESSFUL in 29s`** (the six skips are the opt-in live-provider checks).

One transient red was seen earlier on the same tree and named rather than re-rolled:
`SapiVoiceEngineTest.anUnknownVoiceNameStillSpeaks()` failed once in the first unit run (585 tests,
1 failed, 6 skipped) with `IllegalStateException: no audio was written: Windows PowerShell terminated
with the following error` after 0.21 s. The same PowerShell script by hand wrote an 80,056-byte WAV,
and two targeted re-runs of the class were green. The failure is a transient engine start on this
machine, not the tree.

## The registry, as expected and as run

| | count |
| --- | --- |
| `CobbieGameTests.ALL` at `ffda79a5e` | 139 |
| classes with a result in this run | 139 (137 on `ffda79a5e`, 2 on `b88e0332`) |
| passed | 128 |
| failed | 11 |
| skipped | 0 |
