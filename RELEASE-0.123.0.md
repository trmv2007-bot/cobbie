# Cobbie 0.123.0 — a companion five hundred blocks away is still a companion

Artifact: `cobbie-0.123.0.jar`.

Past the owner's entity-ticking distance his chunk is loaded and not simulated. Nothing in his own tick
ran, so the follow loop, the separation return and `recall_distance` died together — and the owner's chat
answered *"spawn me with /spawncobbie first"* about a companion who existed, was alive, and was standing
four hundred blocks away. The premise in `CrossDimensionFollow`'s own javadoc was the bug: *"same world
means no ticket, ever — the follow loop is already doing the right thing there."* The follow loop only
runs when the body ticks.

## The ticket, at the level that makes a body tick

Read from the merged jar rather than remembered: `ChunkLevel.byStatus(FULL)` is 33, `BLOCK_TICKING` is 32,
`ENTITY_TICKING` is 31, and `ChunkLevel.isEntityTicking(level)` is `level <= 31`. A ticket's level is that
status level minus the radius it was added with, so **radius 2** is the one that makes a body tick; radius
1 or 0 loads the chunk or ticks its blocks and leaves the body frozen.

The ticket is our own `TicketType` — loading, simulation, keep-dimension-active, **not persisted** — so a
crash cannot leave a chunk held open across a restart the way a forced chunk can. It is held only while a
return is owed: owner in his dimension, farther than `separation_limit_blocks`, and his chunk not already
entity-ticking. It moves with him as he walks, and it is released the moment any of those stops being true
— home, owner left the dimension, owner logged off, told to stay — plus a ten-minute deadline for a return
that cannot arrive. The portal crossing uses the same ticket now instead of `setChunkForced`, so the whole
class has one mechanism and nothing to persist.

**The release condition was the interesting one.** Releasing when `isPositionEntityTicking` reads true makes
the ticket flicker on and off every tick, because the ticket itself is what makes the read true: the body
never gets a whole tick to walk in. The read is only honest *before* the ticket exists. Once held, the
ticket is released by a reason, never by its own effect.

## The word, not the loaded set

`CobbieBrain.companionOf` searched a box around the speaker and, finding nothing, answered as though the
companion did not exist. It now goes by the owner recorded on him (`CompanionLink`, written where ownership
is decided and read from disk on load), finds him in any loaded level, and — when his chunk has gone —
loads his last known chunk and takes the ticket that will bring him home. An unregistered class,
`CobbiePortalTest`, is registered: it is the only test of the cross-dimension branch and it never ran.

## What the game said, quoted

One class, `CobbieFarCompanionTest`, walks the whole crossing in a live client:

- `[far] crossing: 485 blocks, his tick advanced 59 in 60 ticks, 2 new distance sample(s), 1 chunk(s) held, simulated=true`
- `[far] crossing: the owner said 'come here' and his client read [§e[Cobbie] §ffollowing you]`
- `[far] crossing: walked home; [metrics] t=2120 gap end length=2100 peak=494 limit=24`
- `[far] corridor: a body entity-ticks in a force-loaded chunk: true`
- `[far] corridor: 459 blocks, tick advanced 200 in 200, 10 sample(s), held=0, simulated=true`
- `[far] corridor: [metrics] t=2420 gap end length=200 peak=502 limit=24`
- `[far] 60 blocks: measured 59, [metrics] t=2600 gap end length=160 peak=57 limit=24`
- `[far] 100 blocks: measured 99, [metrics] t=2960 gap end length=340 peak=97 limit=24`
- `[far] end: held=0 before=0 [heldChunk=null]`

## Two corrections to what the brief said

- **A force-loaded chunk is not "block-ticking only" in 26.3.** `ChunkMap.FORCED_TICKET_LEVEL` is
  `ChunkLevel.byStatus(ENTITY_TICKING)`, and the world says so: `held=0` in the corridor run because the
  body was already simulated there. The session's stall therefore cannot have come from the corridor being
  force-loaded; the unforced case — an owner who simply walks away — is the one that freezes him, and that
  is what the crossing case measures.
- **`Metrics`' sample throttle carries a tick number across worlds.** A class that reads distance samples
  after another class has run reads zero, because the new world's tick never exceeds the old world's. The
  new class resets the recorder at its start, the way `CobbieMetricsGateTest` already does.

## Verification

- Unit tier on this tree: **549 tests, 0 failed** (64 classes).
- In game, `--no-build-cache --rerun-tasks`, on this branch after merging `6e927076` (0.122.0):
  `CobbieFarCompanionTest` **1/1**, and in the same five-class run `CobbieSeparationTest` **1/1**,
  `CobbieFollowTest` **1/1**, `CobbieFollowProbeTest` **1/1**, `CobbieCommandsTest` **1/1**.
  `CobbiePortalTest` **1/1** in its own run (it is registered now, so it runs in future suites too).
