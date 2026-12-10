# Cobbie 0.125.0 — the elytra

Artifact: `cobbie-0.125.0.jar`.

`docs/PLAYER-CAPABILITIES.md` carried two `no` rows for elytra flight with a reason that was a memory:
"`isFallFlying` is player state and there is no glide physics for a mob". The jar does not say that.
This release is the code and the test that settle it, and the row now reads **yes**.

## What the jar said

Read from `minecraft-merged.jar` (26.3, unobfuscated) with Vineflower, quoted line by line in
[`docs/ELYTRAS-26.3.md`](docs/ELYTRAS-26.3.md):

- `FLAG_FALL_FLYING` is flag 7 and `setSharedFlag` is `protected` on `Entity`, so a `PathfinderMob`
  subclass may set it. `Player.startFallFlying()` is exactly that one statement.
- `LivingEntity.travel` sends a fall-flying entity to `travelFallFlying`, which flies it from
  `getLookAngle()` and its current velocity — no player, no abilities, no client.
- `isFallFlying()`, `canGlide()`, `canGlideUsing`, `updateFallFlying` and the durability damage are
  `LivingEntity` methods. `Player` only adds `!abilities.flying` and `!isInLiquid()`.
- The landing is the game's own `checkFallDistanceAccumulation` + `calculateFallDamage`: a shallow
  arrival clamps the fall distance to 1.0 and costs nothing; a real fall charges
  `floor(distance - SAFE_FALL_DISTANCE)`.
- `FireworkRocketEntity(Level, ItemStack, LivingEntity)` attaches a rocket to any living entity, and
  the boost is the projectile's own tick while the target `isFallFlying()`.

## What shipped

- `movement/Gliding.java` — the four decisions as plain, unit-tested numbers: the yaw that reproduces
  the game's view vector, the pitch bands (aim at the goal, nose down under flying speed, pull up when
  the descent is faster than the fall-distance clamp), the start check term for term as
  `Player.tryToStartFallFlying`, the rocket rule, and the ending rule.
- `CobbieEntity` — `requestGlide(goal)` walks him off the edge and lets the game's own `canGlide()`
  start the flag; `steerGlide` writes the rotation immediately before `LivingEntity.travel` reads it;
  `glideBoost` spends one rocket through the game's own constructor; `glideTick` ends on the ground,
  on a wing that is nearly spent, or on a flight that ran long. `/cobbie glide` and `/cobbie glide stop`
  are the owner's control.
- `CobbieElytraTest` — the in-game proof, four scenarios in one world.

## What was measured

Run on master `49f66c0b` with `./gradlew runClientGameTest -PcobbieTests=Elytra --no-build-cache
--rerun-tasks`:

```
[gametest] elytra flat ground: canGlide()=false, note="i never left the ground, so there was nothing to glide from", never fall-flying over 120 ticks
[gametest] elytra tower glide: 85.0 blocks in 61 ticks (1.394 blocks/tick average, 1.86 peak), start y=-35.0; rocket 0.800 -> 1.629 blocks/tick, attached 29 ticks; landing distance 1.23 -> game figure 0 damage, health 20.0 -> 20.0; elytra damage 0 -> 3 of 432
[gametest] elytra second landing: 1.16 blocks -> 0 damage (game figure 0), health 20.0 -> 20.0
[gametest] elytra worn wing: flag cleared mid-air, elytra 431 of 432, the fall charged 17 for 20.90 blocks (game figure 17)
[gametest] elytra ok: 4 scenarios, game's flag and damage figures read back from the world
```

The tower is 24 blocks; the owner stands 80 blocks out on the same axis; the goal line is 17 degrees.
The first scenario is the refusal: on flat ground the game's own `canGlide()` is false, the take-off
never leaves the ground, and no tick of the 120 ever sets the flag. The fourth is the wing: two damage
points left, the game clears the flag at 431 of 432 while he is still in the air, and the fall that
follows costs the game's own figure.

## Two bugs the slice found

1. **The safety rule made the capability impossible.** `sneakTick` arms the sneak on a lethal drop, and
   `maybeBackOffFromEdge` — the reproduced player edge rule — then holds him at the lip of the tower
   forever. The rule was honest: the rule was right, and the take-off was the new thing that owns the
   drop. `glideLaunching()` suppresses the automatic lethal-drop reason while a glide is being launched
   with a wing the game would accept; `/cobbie sneak on` is untouched, and `CobbieSneakTest` still
   proves the lip stop outside a glide.
2. **A negative damage figure.** `calculateFallDamage` returns a negative number below the safe-fall
   distance, while `causeFallDamage` only hurts above zero. `fallDamageFor` and the recorded landing now
   clamp at zero, so "the game's figure" means the damage the game applies.

Also learned: a take-off step with a zero vertical velocity reads as "not on the ground" in
`Entity.move`, which started glides on the cap; the take-off presses gently down instead.

## What is deliberately not done

- **The arrival is gentle, not a flare.** The aim line is capped at a 30-degree dive, and the game's own
  `checkFallDistanceAccumulation` clamps a slow descent, so a glide landing costs no damage; the test
  prints the game's figure (0) rather than inventing a number. A landing flare would be a second slice.
- **No autonomous use.** The glide is an owner command (`/cobbie glide`) and a method on the body; the
  opportunity assessor does not offer it.
- **Water, slime, a mid-air passenger and client rendering are untested.** The proof is the server-side
  movement of one `PathfinderMob`; it says nothing about how the wing is drawn on a remote client or how
  another mob subclass behaves. Of the four full runs at this geometry, the glide measured 85.2, 84.6, 85.0 and
  83.6 blocks in 62, 61, 61 and 63 ticks — consistent, but four runs of one scenario.
- **A wing that gives out mid-air ends the glide, not the fall.** The controller stops claiming the
  glide and the game charges its own fall damage; there is no slow-fall rescue in this slice.
- Steering a boat, sleeping and the night session are untouched.

## Verification

- **Unit tier** (`JAVA_HOME="C:/Users/rishi/jdk25" ./gradlew cleanTest test`): **568 tests, 0 failures,
  0 errors, 6 skipped**, 65 classes — including the new `GlidingTest` (19 tests).
- **In-game tier**, classes named because the change can reach them:
  `CobbieElytraTest` (new), `CobbieFollowTest`, `CobbieSneakTest`, `CobbieCrawlTest`,
  `CobbieFollowProbeTest`, `CobbieSeparationTest`, `CobbieFarCompanionTest` — run together with
  `--no-build-cache --rerun-tasks`.
