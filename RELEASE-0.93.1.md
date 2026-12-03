# Cobbie 0.93.1: the two lines of work become one

Artifact: `cobbie-0.93.1.jar`.

## Outcome

Two branches forked at `0.89.0` and both carried work that had been played. Rishi's local line ran
twenty-two commits to an unpublished `0.90.0` (the autonomy dashboard) and a `0.91.0` (mining fidelity).
`master` ran `0.90.0` (the follow-sight fix), then `0.92.0` (the recorder and the five-minute gate), then
`0.93.0` (cooking) — all three while this merge sat in review. This release merges them into one tree.
Neither side's behaviour is dropped, and every place the two wrote the same hook is written down below
rather than left to the diff.

**Why `0.93.1`.** `0.91.1` was chosen and committed when `master` stood at `0.90.0`, on the reasoning that
`0.91.0` was already spent by the local line. `master` then published `0.92.0`, and later `0.93.0`, so the
reconciliation takes the next free number above both. `master`'s history therefore jumps `0.90.0` to
`0.93.1` with no `0.91.0` in between; that gap is the local line's, and this note is the record of it.

One consequence to hand on, because it is a plan collision rather than a code one: the parity plan at
`docs/superpowers/plans/2026-11-28-practical-parity-integration.md` reserved `0.92.0` for the
ranged-and-throwables track and `0.93.0` for vehicles. Both numbers went elsewhere — the instrument and
cooking — so from that plan's Task 7 onward the version numbers are off by two. Named here so the next
slice re-plans deliberately instead of discovering it.

## What came from the local line

Twenty-two commits, forked at `417b603`. Their content is unchanged by the merge.

### `0.90.0` — autonomy has a dashboard

Never published, superseded inside the same line by `0.91.0`, and preserved verbatim as
[`RELEASE-0.90.0-dashboard.md`](RELEASE-0.90.0-dashboard.md) because the code it documents is now shipped.

`AutonomyMetrics` is a per-entity session counter, `OpportunityCycle` records the shortlist and the model's
choice, and `CobbieEntity` tracks the accepted initiative plan by id so a report from a *different* plan
cannot close the autonomous plan's metrics. `/cobbie metrics autonomy` prints the result and mutates
nothing.

### `0.91.0` — blocks break like a player's

Kept in [`RELEASE-0.91.0.md`](RELEASE-0.91.0.md). `MiningController` owns a target and its progress,
`FakeActor.Lease` supplies a survival-mode player view for vanilla progress arithmetic, and `CobbieEntity`
advances the session once per server tick with its own entity id for the crack packets. The harvest and
wear path runs exactly once, at completion.

### The supporting commits, which matter as much as the releases

- `f0b1a9b6` — mining advanced twice per server tick. The step drive now lives in `poll()` alone instead of
  running from both the entity tick and the poller; a stone break landed at vanilla's 23 ticks only after it.
- `8c0cdf96` — release the mining actor on cancellation and removal, so a cancelled break does not leave a
  borrowed actor holding the last block's swing.
- `2736ae58` — mining speed while standing on the target: the actor's grounded state follows Cobbie's.
- `96517fc3` — station and dig checks bind to their own plan ids, so one plan's wait cannot be satisfied by
  another plan's completion.
- `206a95b2`, `97b63502` — placement survival proved with vanilla `canSurvive`, and hanging vines used as the
  support case.
- `b25647b` — the persistence save is gated on the marker it is testing. Test-only; see
  [`docs/AUDIT.md`](docs/AUDIT.md).

## What came from `master`

### `0.90.0` — he says so when he cannot see you, then goes quiet

Kept in [`RELEASE-0.90.0.md`](RELEASE-0.90.0.md), unchanged.

`FollowSight` takes a **reason** instead of a boolean, so the two ways he can fail to reach his owner share
one shape: `UNLOADED` (the owner's chunk is not there to path into) and `UNREACHABLE` (the pathfinder refused
three times running). One episode speaks `i can't see where you are from here` on its first tick and never
again, holds a 200-tick deadline, then drops to `GAVE_UP` with one quiet attempt every sixty ticks. A path
found, or the owner stepping inside follow distance, ends the episode and clears it.

Two supporting corrections in the same commit: `followMisses` became a **run** rather than a flag
(`Math.min(4, followMisses + 1)` instead of resetting to `1`, which could never read as a pattern), and
`stepToward` returning null — no waypoint, no path even asked for — is now counted instead of silently
returned.

### `0.92.0` — the instrument, and the first numbers

Kept in [`RELEASE-0.92.0.md`](RELEASE-0.92.0.md), unchanged.

`metrics/Metrics` writes one line per event to the game log and to `cobbie-metrics.log`, `/cobbie metrics`
prints the session totals, `OwnerVeto` lets a typed correction take a candidate off the shortlist, and
`CobbieMetricsGateTest` soaks a five-minute session and reads the numbers back. It is the slice that made
"is he useful over five minutes" answerable with a figure instead of an adjective.

### `0.93.0` — he cooks what he hunts

Kept in [`RELEASE-0.93.0.md`](RELEASE-0.93.0.md), unchanged.

`station/Cooking` asks the smelting recipe table what a stack becomes and how long it takes, so the raw/cooked
question is the game's rather than a table of meats; `Hunger.worstFoodSlot` eats anything already cooked
first. `Containers.isLit` now reads the blockstate the furnace sets, because a lit furnace was being
refuelled and the cook abandoned on the next tick.

## Where the two met

Four production conflicts, all of them the same shape: two independent recorders reaching for one hook, or
two lines claiming one command name.

### `CobbieEntity.followOwnerTick()` — the mining guard against the sight machine

`master` rewrote the body around `FollowSight`. The local line changed one line near the top of the same
method so following does not repath him mid-break:

```java
if (navigatingForAction || miningLease != null) return;
```

Both are kept, and they are ordered so they cannot fight: the mining guard returns **before** the sight
machine runs, so a mining session suspends following outright rather than racing it for the same tick.
`FollowSight` only compares tick deltas and speaks once per episode, so a pause frozen by a long break can
at most carry an already-open episode to `GAVE_UP` — the correct wall-clock answer — and can never earn a
second line. Nothing had to choose between the two behaviours because the two behaviours do not want the
same tick.

### `CobbieEntity.cancelTask()` — two recorders, one cancellation

`master` records `Metrics.intervention("cancel: …")`; the local line records
`autonomyMetrics.ownerInterrupted(…)` and clears the initiative plan id. Both are kept, in that order. They
answer different questions, and the next section is why that is not duplication.

### `OpportunityCycle` — two recorders, one decision

The local line records `autonomyMetrics.offered/waited/chosen/refusedStart/nothingOffered`; `master` records
`Metrics.noteOpportunity/planRefused/nothingOffered`. Both survive at every one of those points, and the
merged loop now emits both sets on the same event.

### `CobbieCommands` — `/cobbie metrics` was claimed twice

Both lines added a `metrics` subcommand *and* a `private static int metrics(…)`, which is a real collision
and not a merge artefact: two methods cannot share a name.

`master`'s is the published one — it is what `RELEASE-0.92.0.md` describes and what `metrics/README.md`
tells a person to type — so it keeps `/cobbie metrics` and `reset` exactly as shipped. The local line's
per-companion dump moved to **`/cobbie metrics autonomy`**, beside `reset`, and its method was renamed
`autonomyMetrics`. Both remain reachable in one command tree; nothing published was renamed to make room.

`CobbieInitiativeTest` is what made that claim testable rather than asserted: it read `/cobbie metrics` and
expected the autonomy counters, so the first full pass of the merged tree failed with *"did not show the
completed gather"* and printed master's session report back. It now reads `/cobbie metrics autonomy`. The
failure is the reason the rename is safe to describe — the old assertion failed loudly instead of passing
against the wrong report.

### `CobbieGameTests` — four registrations kept

`master` adds `CobbieUnseenTest` (0.90.0), `CobbieMetricsGateTest` (0.92.0) and `CobbieCookTest` (0.93.0);
the local line adds `CobbieMiningFidelityTest`. All four are registered, at their own positions, and the
registry now holds **89** classes. No suite was displaced for another.

### The `0.93.0` merge, which was almost clean

`master`'s cooking slice touched `CobbieEntity` again, and that file now carries all three lines' work. This
merge auto-merged it and conflicted only on `mod_version`, which is exactly the case where a green merge can
still be wrong, so the result was checked by symbol rather than by exit code: `beginMining`, `mineTick`,
`closeMiningLease`, the `miningLease` follow guard and both recorders' hooks are present, and so is every
`0.93.0` addition (`furnaceFuelFromBag`, `rawFoodInBag`, `furnaceSiteNear`, `kitchen()`, `canCookNow`,
`mayCook`). `OpportunityAssessor` and `Containers` were auto-merged and are exercised in the run below.

### `gradle.properties` — resolved to `0.93.1`

Reason above.

### `RELEASE-0.90.0.md` — two documents, one name

Both lines wrote one. `master`'s is the `0.90.0` that was published, so it keeps the name and the content
byte for byte. The local line's never-published note is preserved verbatim as
`RELEASE-0.90.0-dashboard.md` with a provenance header, rather than deleted, because "nothing is dropped
silently" has to include documents as well as code.

## Two metrics systems now exist, and that is a decision

Merging puts `AutonomyMetrics` and `Metrics` in the same jar. They overlap on opportunities and on
cancellations, which is why they collided three times, so the difference is worth stating plainly:

| | `AutonomyMetrics` (local line) | `Metrics` (`master` 0.92.0) |
|---|---|---|
| scope | one companion, one spawn | the world session |
| kept | in memory on the entity, reset on reload | static, one line per event to the log and to `cobbie-metrics.log` |
| settles by | plan id, so a foreign report cannot close it | tick-stamped event |
| answers | how is *this* companion doing right now | was the session useful, and where did he stray |
| reads at | `/cobbie metrics autonomy` | `/cobbie metrics` |

Neither is a duplicate of the other and neither was deleted to make the merge tidy. But they are two rate
cards over one set of facts, and the numbers will not agree unless someone makes them. If they should be
one recorder, that is a design decision for a later slice — stated here so it is decided deliberately
rather than rediscovered from a mismatched pair of lines in a log.

## What this does not claim

- No in-game case drives a break and a failed follow in the same run. The interaction is argued from the
  tick ordering above, not measured.
- The `UNLOADED` half of `FollowSight` stays unreachable from a real singleplayer player, exactly as
  `RELEASE-0.90.0.md` says; the merge neither fixes nor worsens that.
- The two recorders are not reconciled. See the table above.

## Verified

Every command was run on the merged tree, after the merge commit, with `JAVA_HOME=C:/Users/rishi/jdk25`.

| what | result |
|---|---|
| `./gradlew cleanTest test --no-daemon` | **410 tests, 46 classes, 0 failures, 0 errors, 6 skipped** |
| `runClientGameTest -PcobbieTests=Cook,Hunger,Container,Station,Endings,Opportunity,Initiative,Craft,Commands,MetricsGate,Permission,MiningFidelity,Mine,ToolChoice,FatalDig,Persistence,Unseen,Follow,FollowProbe --no-build-cache --rerun-tasks` | **19 passed, 0 failed of 19** in 11m10s, one run on the final merged tree |

All nineteen, by name: `FollowTest, CraftTest, CommandsTest, MineTest, MiningFidelityTest, ContainerTest,
PersistenceTest, InitiativeTest, OpportunityTest, FollowProbeTest, UnseenTest, EndingsTest, ToolChoiceTest,
FatalDigTest, StationTest, HungerTest, CookTest, PermissionTest, MetricsGateTest`. That set is the union of
every class any of the three `master` releases or the local line touches, not a sample.

The unit tier is `master`'s `399 tests / 44 classes` plus the local line's `MiningControllerTest` and
`AutonomyMetricsTest` — 410 / 46, which is the arithmetic the merge should produce. The six skipped are the
opt-in live-provider checks and skip on every line.

`CobbieMetricsGateTest` put the merged tree through a real five-minute session: **5980 of its 6000-tick
budget, 8 questions asked, 4 taken and 4 waited, 6 plans started and 5 completed, 2 owner interventions both
answered (worst 1 tick of a 20-tick budget), 2 hazards attempted and 2 refused by the guard, 299 distance
samples with maximum separation 20 of 24 blocks and zero gaps past it, 1 preference noted removing 2
candidates.** Master's 0.92.0 reported 4 taken / 4 waited and 18 blocks of separation on its own tree; the
counts match where they should and the separation differs only because the world did.

### The one failure, and what it was

`CobbieInitiativeTest` read `/cobbie metrics` and expected the autonomy counters. After the rename it got
master's session report instead and failed with *"did not show the completed gather"*, printing the session
report back as its own evidence. That is the rename being caught by the test that owns the claim, which is
the only reason the move is safe to describe. It now reads `/cobbie metrics autonomy`, and it is green.

### The probe, named rather than smoothed over

`CobbieFollowProbeTest` failed one round of one batch with `dist` bit-identical at `14.14` for 620 ticks,
`ownerChunkLoaded=true`, `navPath=present`, `navDone=true`, and `said="i can't see where you are from
here"`. It then passed **solo** (8 of 8 rounds) and passed on an **identical rerun of the same batch**
(10 of 10). It is intermittent, and the printout says why it is worth reading rather than re-rolling: the
round was one where `FollowSight` classified the spot `UNREACHABLE` and correctly spoke once and waited,
while the probe — written before 0.90.0 and not changed by it — still treats "no movement" as a failure
without asking whether the spot was reachable. `CobbieUnseenTest`, which 0.90.0 added for exactly that
state, passed both times.

This is not attributed to the merge: neither side's diff touches navigation while he is idle and no mining
lease is held, and the guard that could (`miningLease != null`) is false whenever no `MINE` step is active.
Master's own `RELEASE-0.90.0.md` says the original thirty-second freeze is not fully settled by that slice,
so this is reported as an open intermittent, not as a fixed thing. A `master`-only control run would not
settle it either, at one pass per run.

### What was not run, and why

The full in-game suite. It is 89 classes, two of which (`CobbieSmokeTest`, `CobbieChatTest`) are brain-gated
against a live provider; the classes above cover every file either side touched.

## Rollback

```bash
mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.93.1.jar" \
   "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.93.1.jar" &&
mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.93.0.jar" \
   "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.93.0.jar"
```
