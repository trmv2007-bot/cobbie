# Cobbie 0.91.1: the two lines of work become one

Artifact: `cobbie-0.91.1.jar`.

## Outcome

Two branches had forked at `0.89.0` and both had real work on them. Rishi's local line ran twenty-two
commits to an unpublished `0.90.0` (the autonomy dashboard) and a `0.91.0` (mining fidelity); `master` ran
one commit to a published `0.90.0` (the follow-sight fix). This release merges them in one tree. Neither
side's behaviour is dropped, and where the two touched the same method the reason each survives is written
down below rather than left to the diff.

**Why `0.91.1` and not `0.92.0`.** `0.91.0` is already spent by the local line. `0.92.0` is reserved by
`docs/superpowers/plans/2026-11-28-practical-parity-integration.md` for the ranged-and-throwables track, so
spending it on a reconciliation would cost a number the plan already allocated. `master`'s history therefore
jumps `0.90.0` to `0.91.1` with no `0.91.0` in between; that gap is deliberate, and this note is the reason
for it.

## What came from the local line

Twenty-two commits, forked at `417b603`. Their content is unchanged by the merge; the two release notes
below are the record of what they did.

### `0.90.0` — autonomy has a dashboard

Never published, superseded inside the same line by `0.91.0`, and preserved verbatim as
[`RELEASE-0.90.0-dashboard.md`](RELEASE-0.90.0-dashboard.md) because the code it documents is now shipped.

`AutonomyMetrics` is a per-entity session counter, `OpportunityCycle` records the shortlist and the model's
choice, and `CobbieEntity` tracks the accepted initiative plan by id so a report from a *different* plan
cannot close the autonomous plan's metrics. `/cobbie metrics` prints the result and mutates nothing.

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
  [`docs/AUDIT.md`](docs/AUDIT.md#a-green-that-observed-nothing-and-the-save-it-was-not-testing).

## What came from `master`

### `0.90.0` — he says so when he cannot see you, then goes quiet

Kept in [`RELEASE-0.90.0.md`](RELEASE-0.90.0.md), unchanged.

`FollowSight` now takes a **reason** instead of a boolean, so the two ways he can fail to reach his owner
share one shape: `UNLOADED` (the owner's chunk is not there to path into) and `UNREACHABLE` (the pathfinder
refused three times running). One episode speaks `i can't see where you are from here` on its first tick and
never again, holds a 200-tick deadline, then drops to `GAVE_UP` with one quiet attempt every sixty ticks. A
path found, or the owner stepping inside follow distance, ends the episode and clears it.

Two supporting corrections in the same commit: `followMisses` became a **run** rather than a flag
(`Math.min(4, followMisses + 1)` instead of resetting to `1`, which could never read as a pattern), and
`stepToward` returning null — no waypoint, no path even asked for — is now counted instead of silently
returned.

## Where the two met

One production method, one test registry, one property, one file name.

### `CobbieEntity.followOwnerTick()` — the only real code conflict

`master` rewrote the body around the `FollowSight` state machine. The local line changed one line near the
top of the same method, adding a guard so following does not repath him mid-break:

```java
if (navigatingForAction || miningLease != null) return;
```

**Both are kept, and they are ordered so they cannot fight.** The mining guard returns *before* the sight
machine runs, so a mining session suspends following outright rather than racing it for the same tick. The
`FollowSight` clock only compares tick deltas and speaks once per episode, so a pause frozen by a long
break can at most carry an already-open episode to `GAVE_UP` — which is the correct wall-clock answer — and
can never earn a second line. Nothing chose between the two behaviours because the two behaviours do not
want the same tick.

### `CobbieGameTests` — both registrations kept

`master` adds `CobbieUnseenTest` beside the follow probes; the local line adds `CobbieMiningFidelityTest`
beside `CobbieMineTest`. Both are registered, at different positions, and the registry now holds **87**
classes. Neither side's suite was displaced to make room for the other.

### `gradle.properties` — resolved to `0.91.1`

Both lines bumped it, to different numbers, so a resolution was unavoidable. Reason above.

### `RELEASE-0.90.0.md` — two documents, one name

Both lines wrote one. `master`'s is the `0.90.0` that was published, so it keeps the name and the content
byte for byte. The local line's never-published note is preserved verbatim as
`RELEASE-0.90.0-dashboard.md` with a provenance header, rather than deleted, because "nothing is dropped
silently" has to include documents as well as code.

## What this does not claim

Mining fidelity and follow-sight are proved separately, by their own classes, and that is still true after
the merge — no in-game case drives a break and a failed follow in the same run. The interaction is argued
from the tick ordering above, not measured. The `UNLOADED` half of `FollowSight` remains unreachable from a
real singleplayer player, exactly as `RELEASE-0.90.0.md` says; the merge neither fixes nor worsens that.

## Verified

Every command was run on the merged tree, after the merge commit, with `JAVA_HOME=C:/Users/rishi/jdk25`.

| what | result |
|---|---|
| `./gradlew cleanTest test --no-daemon` | **391 tests, 44 classes, 0 failures, 0 errors, 6 skipped** |
| `runClientGameTest -PcobbieTests=MiningFidelity,Mine,ToolChoice,FatalDig,Station,Persistence --no-build-cache --rerun-tasks --no-daemon` | **6 passed, 0 failed of 6** in 2m40s — `{CobbieMineTest=ok, CobbieMiningFidelityTest=ok, CobbiePersistenceTest=ok, CobbieToolChoiceTest=ok, CobbieFatalDigTest=ok, CobbieStationTest=ok}` |
| `runClientGameTest -PcobbieTests=Unseen,Follow,FollowProbe,Initiative,Opportunity --no-build-cache --rerun-tasks --no-daemon` | **5 passed, 0 failed of 5** in 2m17s — `{CobbieFollowTest=ok, CobbieInitiativeTest=ok, CobbieOpportunityTest=ok, CobbieFollowProbeTest=ok, CobbieUnseenTest=ok}` |

`tools/gametest-preflight.ps1` reported `6587 MiB free of 8192 MiB (need 2500)` before the first batch and
`ok` both times; the counts above are the summary lines' own `N passed of N`, not the build's exit code.

The unit tier grew from `master`'s 380 tests / 42 classes to 391 / 44: the merged tree carries both sides'
unit tests, `FollowSightTest`'s new reach cases and `MiningControllerTest` + `AutonomyMetricsTest`. Six
skipped are the opt-in live-provider checks and skip on both lines.

### What was not run, and why

The full in-game suite. It is 87 classes and two of them (`CobbieSmokeTest`, `CobbieChatTest`) are
brain-gated against a live provider; only the eleven classes above cover code either side touched. Nothing
that stands between this merge and a release is unmeasured — but "the merge is green" here means those
eleven, not all eighty-seven.

## Rollback

```bash
mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.91.1.jar" \
   "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.91.1.jar" &&
mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.91.0.jar" \
   "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.91.0.jar"
```
