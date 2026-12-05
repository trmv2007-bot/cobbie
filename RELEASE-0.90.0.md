# Cobbie 0.90.0 — he tells you when he cannot see you

Artifact: `cobbie-0.90.0.jar`.

The one defect nobody could reproduce: a companion standing **bit-identical for thirty seconds** with the
owner fourteen blocks away in hilly terrain. It was seen once, in a full suite, and survived a probe that
ran the same fixture twenty-five times in a row. This slice stops waiting for terrain to produce it and
builds it instead.

## The freeze, made on purpose

`CobbieUnseenTest` seals him in an obsidian room with a three-wide interior, stands the owner twelve blocks
away on flat ground in the owner's own loaded chunk, and gives him a generous minute to close a gap:

```
BEFORE  [unseen] before:  t=39  dist=11.12  sight=VISIBLE  navDone=true  ownerChunkLoaded=true  lines=[]
        [unseen] t=279  pos=(3.408, -60.0, 2.503)  dist=11.09  ...  lines=[]
        — 240 ticks, no path, no words, three centimetres of drift
AFTER   [unseen] said the line at tick 77
        [unseen] gave up at tick 317
        [unseen] ok: one line, one deadline, and he walked 3.07 blocks after the room came down
```

That is the fingerprint, produced deterministically: he is not being interrupted, his chunk is ticking, the
owner is in the loaded world, and there is simply no way from where he stands to where the owner is.

## What the code got wrong

Two silences, both in `followOwnerTick`:

- **The refusal counter was a flag.** The direct-range branch did `followMisses = moveTo(...) ? 0 : 1` — a
  refused path reset the run to *one*, so a way that never exists could never read as more than a single
  miss. The counter that shortens his next aim was also the only evidence of a pattern, and it could not
  hold one.
- **`stepToward` returning null was not counted at all.** When the ground along the line to the owner is not
  loaded, no waypoint is returned and no path is even asked for; the loop returned, silently, every twelve
  ticks.

0.75.2 already turned *one* of the two reasons he cannot get to the owner into a bounded, named wait: the
owner's chunk not being loaded. That half was complete and stayed complete — see the limit below — and the
other half, the pathfinder saying no, was the one that could actually be reached.

## What he does now

`presence/FollowSight` takes a **reason** instead of a boolean, so both halves share one shape and one line:

- `UNLOADED` — the owner's chunk is not loaded, so there is nothing to path into;
- `UNREACHABLE` — the owner is here and the pathfinder has refused three times running (forty ticks of
  trying, long enough that a chunk still streaming in never earns a line);
- `VISIBLE` — follow normally.

One episode: he says `i can't see where you are from here` on the first tick of it and never again for that
episode. Inside the deadline (200 ticks, ten seconds) he keeps trying at the ordinary repath cadence. Past
it the state is `GAVE_UP`: the fast retries stop, and he tries once every sixty ticks instead — quiet, so
the pathfinder is not hammered at nothing, but still trying, so an owner who walks back into reach is
followed without having to say anything. A path found, or his owner stepping inside follow distance, ends
the episode on the same tick and clears it; a later disappearance is a new episode and may speak once more.

## What this does not claim

**The chunk half is not reachable from a real player in singleplayer, and this slice does not pretend it
is.** A player's own chunk is always loaded — that is what a player ticket *is* — so
`level().isLoaded(owner.blockPosition())` is true wherever the owner walks. The sealed-room run prints
`ownerChunkLoaded=true` throughout, from the same class, rather than asserting the branch is exercised. The
`UNLOADED` path stays pinned by unit tests and would fire the day the game lets a player's chunk unload
(multiplayer, which is parked). Whether the original thirty-second freeze was this reach half or something
nobody has found yet is **not settled by this slice**: what is settled is that the reach half produced the
identical fingerprint every time it was asked for, and that it is gone.

## Tests

- Unit: `380 tests, 42 classes, 0 failures, 6 skipped` (the opt-in live provider checks). `FollowSightTest`
  gains the reach half: one line for a refused path, the same deadline, a path found ending the episode, and
  a reason changing mid-episode buying no second line.
- In game, only the classes this change can reach: `CobbieUnseenTest` (new), `CobbieFollowTest`,
  `CobbieFollowProbeTest` (8 of 8 rounds closed the gap), `CobbieApproachTest`, `CobbieClimbTest`,
  `CobbieReachTest`, `CobbieSwimTest`, `CobbieTerrainTest`, `CobbieWallRescueTest`, `CobbieMemoryWorldTest`,
  `CobbieUnsatTest`.
- Run with `--no-build-cache --rerun-tasks`, and with `--offline`: Loom's configuration phase fails on this
  box with `Failed download after 3 attempts` while fetching the Mojang manifest, which is the network and
  not the mod.
