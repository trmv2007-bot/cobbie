# Cobbie 0.121.0 — the seven that were not a claim

Artifact: `cobbie-0.121.0.jar`.

The capability map had one honesty hole left: seven rows marked **untested**, which its own legend defines
as "the code path exists and nothing proves it. This is **not** a claim". Seven rows is not a feature gap;
it is seven chances for the map to be confidently wrong. Every one now reads **yes** with the class and
the observed line quoted, and the untested count is zero.

## What was proved, and where

`CobbieThrowablesTest` already existed from 0.112.0 and was green; the map had never been updated to
believe it. This slice extended it for the claims the brief actually makes, and added
`CobbieBucketsTest` for the two bucket rows, which had no case at all.

- **A splash reaches a body that was not the target.** Two spiders two blocks apart, one aimed at:
  `splash area: one break hit the aimed spider 16.0 -> 10.0 and the bystander 16.0 -> 12.0 two blocks
  away, which was never the target`. The bystander's smaller loss is `applySplash`'s own
  distance scaling — which is how a splash is distinguishable from a second hit.
- **A lingering potion is the game's cloud.** `lingering potion: cloud r=2.5 duration=600, spider
  16.0 -> 13.0`, both figures read off the `AreaEffectCloud`, and the damage arriving from the cloud
  after its own wait.
- **Snowballs and eggs.** `snowball: knockback 0.40 blocks/tick away, spent one, health 20.0 -> 20.0`;
  `egg: one spent, the game's own baby chicken spawned (seed 4096)`. The egg's 1-in-8 roll is seeded so
  the game's own path is forced rather than hoped for.
- **The pearl teleports him.** `pearl: one spent, the game moved him 11.2 blocks in one tick and landed
  him 0.0 blocks from the pearl's break, 2.3 blocks from his owner, health 20.0`. A one-tick 11.2-block
  move cannot be a walk, and health 20 is the point: the 5 damage belongs to the player branch.
- **Water comes back up.** `water pickup: 3, -60, 0 Block{minecraft:water}[level=0] … Source ->
  Block{minecraft:air} …, bucket filled, empty bucket spent`.
- **Lava goes down and comes back, and the guard reads it.** `lava placed:
  Block{minecraft:lava}[level=0] … Source at 1, -60, 0, he stands at 0, -59, 0, shift=true
  reason=HAZARD, the 10-node path goes around it`; then `lava pickup: … -> Block{minecraft:air} …,
  one lava bucket held`. The source he placed is read as a hazard by the same `hazardBeside()` branch
  that reads world lava, and no node of the planner's path stands on it.

## Two things the brief said that 26.3 does not

Both were checked against the merged-deobf jar, not against memory.

- **`ThrownEnderpearl.isAllowedToTeleportOwner` is not a `ServerPlayer` gate.** It answers
  alive-and-not-sleeping for any `LivingEntity` in the same dimension (and `canUsePortal` across one),
  and the non-player branch is a plain `Entity.teleport(new TeleportTransition(level, oldPosition, …))`
  plus `resetFallDistance`. A mob's pearl does teleport; the game proved it with 11.2 blocks in one tick.
- **The pearl does not damage what it hits.** `onHitEntity` calls
  `hurt(damageSources().thrown(this, owner), 0.0f)`. The 5 damage is inside the
  `owner instanceof ServerPlayer` branch, so it is a player's cost, never a mob's.

The map cells now say so, which also removes the old sentence claiming a `ServerPlayer` limit.

## The throw-budget follow-up is not a bug

HOME-301 flagged "a second throw at the same target" as a possible budget refusal. The answer is in the
game: `second throw: two distinct snowballs at one zombie, 10 ticks apart, three in the bag became one`.
The cadence is the ten-tick one the class states; there is no per-target cap and none was added.

## A real bug found on the way

The first read of the water case failed with "nothing happened", and it was the code, not the fixture:
`FakeActor.place` aimed raycast items from **Cobbie's** eye (1.02 above his feet) while the actor it
places stands with a player's 1.62. Every fluid pickup missed by six tenths of a block — a water source
three blocks away on flat ground was simply not under the ray. It now aims from `actor.getEyePosition()`
after the actor is positioned. `BucketItem.use`'s `SOURCE_ONLY` raycast is the proof.

The lava fixture also taught its own lesson, recorded in the class: the flat world's surface is
`ground-1`, so a body teleported to `ground+1` before the floor exists falls back to `ground`, and a fill
at `ground` then walls him into the block he is standing in. Build the platform first, stand him on it
after.

## Verification

- Unit tier on this tree: **549 tests, 6 skipped, 0 failed** (64 classes).
- In game, `--no-build-cache --rerun-tasks`, on this branch (HEAD is `08d26fb4`, identical to
  `origin/master` at the push):
  `CobbieBucketsTest` **1 passed of 1**, `CobbieThrowablesTest` **1 passed of 1**.
- One named red, not this change: the first unit run had `SapiVoiceEngineTest` at 6251 ms against its
  5000 ms bound while a sibling thread's Gradle build was running; the clean rerun passed. Voice is out
  of scope here and no voice code was touched.
