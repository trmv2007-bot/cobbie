# Cobbie 0.119.0 — the lip, the gap and the step

Artifact: `cobbie-0.119.0.jar`.

Three rows the capability map still called unbuilt, and all three were the same kind of gap: the game has
the behaviour, the body had no seam to ask for it. He walked off ledges, he reported "no path" at a hole a
player crawls through, and a jump key was a thing nothing in this mod had ever pressed.

## The lip

`Player.maybeBackOffFromEdge` is where a sneaking player stops at an edge instead of walking off it, and
it is `protected` on `Player`. A `PathfinderMob` never sees it: `Entity.move` calls
`maybeBackOffFromEdge` virtually on every move, and the `Entity` version is the no-op `Player` overrides.
So the rule existed, ran for players, and had never once run for him.

`CobbieEntity.maybeBackOffFromEdge` is that method reproduced from 26.3 — the 0.05 walk-back in three
passes, `isAboveGround` before it and `canFallAtLeast` inside it, both of which are private on `Player` and
are reproduced beside their originals' names. The one thing the rule asks of the body, "am I staying on
the ground surface", is answered by the sneak flag exactly as `Player.isStayingOnGroundSurface` answers it.
No new movement code was written; the game's own hook was given an implementation.

Three conditions, and no others (`movement/Sneaking`): a **lethal drop ahead**, read through `world/Falls`
so "lethal" is the same arithmetic the dig refusal uses; **lava or fire one square away**, read with the
hazard list the escape already owns; or **the owner's word**, `/cobbie sneak on`.

Measured, `CobbieSneakTest`, on a five-by-five platform six blocks up:

| read | what the world said |
| --- | --- |
| walked at the lip, `/cobbie sneak on` | stopped with his box starting at x=14.999 against a block ending at 15 — feet still on the block, lowest y unchanged |
| the same walk, `/cobbie sneak off` | went over it, lowest y six blocks down |
| a 25-block platform, nothing asked of him | `sneakReason()` = `DROP`, and he stayed at y=-35 |

Twenty-five blocks is twenty-two damage against twenty health, so the third read cannot be the
instruction's doing; six blocks is three damage, so the first two cannot be the automatic rule's.

**Not done: he does not slow down.** A player's sneak speed is client input scaling — `LocalPlayer`
multiplies the move vector when `isMovingSlowly()` — and there is no server-side number to borrow. Writing
0.3 here would have been inventing a figure, so the pose and the edge are the game's and the speed is
unchanged.

## The gap

A mob's body never changes with its pose. `LivingEntity.getDimensions(Pose)` is `final` and asks
`getDefaultDimensions(Pose)`, whose mob answer is the entity type's standing box whatever the pose says —
which is why `WalkNodeEvaluator`, which sizes its search column from `mob.getBbHeight()`, could never see a
one-block tunnel as a route. It reported the closest node it could reach instead, and "the closest node it
could reach" is his own block.

That partial answer is the actual bug, and it is worth naming: **the finder never says no.** The first
build of `CrawlAwareNavigation` retried only when the standing search returned null, and in the sealed-room
probe it never retried once — the standing search came back with a path that ended at the tunnel mouth,
which every caller downstream reads as success. `Path.canReach()` is the path's own record of whether it
arrived, and that is what the retry is keyed on.

`Crawling.box` is the game's crawling body, not a chosen one: `Avatar.SWIMMING_BB_HEIGHT` (0.6) tall, the
standing width, the eye two thirds up — the same box `Avatar`'s pose table gives a player forced under a
gap. `CobbieEntity.getDefaultDimensions` returns it for `Pose.SWIMMING`, `refreshDimensions()` applies it,
and the same search now sizes its column at `floor(0.6 + 1) = 1`.

Measured, `CobbieCrawlTest`: a closed stone room, one one-block hole in the east wall, the owner eight
blocks outside. In at x=13 through the hole, out at x=15.5, standing again with a body 1.20 tall.

## The step

There is no server-side auto-jump flag to borrow. Every class in 26.3 was read: auto-jump lives in
`Options`, `LocalPlayer` and the controls screen, and nowhere else — it is a client prediction, not a
movement rule. So `movement/AutoJump` states the same decision for a mob, on the mob's own jump control
(`Mob.getJumpControl().jump()` → `JumpControl.tick()` → `LivingEntity.aiStep`), with the conditions the
game's own `canAutoJump` uses — on, on the ground, not staying on the ground surface, not riding, not in
water, moving — plus the one a body that is not a player's needs: the rise has to be one a jump can take.

`auto_jump` is a config field, **off**, and `/cobbie autojump on` flips it and saves it.

What the switch buys is worth being plain about. His `STEP_HEIGHT` is already 1.0, so his feet take a
one-block step without a jump — measured, not assumed. What auto-jump adds is the jump, which is exactly
what people dislike about a player's auto-jump, and is why it is off.

Measured, `CobbieAutoJumpTest`, walked at a one-block step by the game's own move control with no path ever
created:

| `auto_jump` | what the world said |
| --- | --- |
| off | never left the ground; finished on top at y=-59 anyway, on his step height |
| on | left the ground, finished on top at y=-59, config read back as `true` |

## Also in this release

- `CrawlAwareNavigation extends GateAwareNavigation`: two rules on one navigator, one class each.
- `CobbieEntity.movementTick` runs at the top of `aiStep`, so the sneak flag, the pose and the jump flag
  are all decided before the game reads them in that same step.
- `CobbieConfigScreen` and `cobbie.json` carry `auto_jump`; `/cobbie sneak on|off` and
  `/cobbie autojump on|off` are the owner's switches.
- 19 unit tests for the three rules; three in-game classes, all green, plus the eleven existing classes
  whose walking this touches (follow, terrain, climb, doors, stuck, wall rescue, river path, reach, riding,
  separation, perf) re-run against them.

## What is not proved

- The sneak slowdown, for the reason above.
- Auto-jump on anything but a one-block rise: a two-block wall is not a step and is refused by the rule,
  and nothing in this release tests a half-block.
- The hazard half of the sneak rule in a world: `movement/Sneaking` is unit-tested for all three
  conditions and the drop and owner halves are proved in-game, but no in-game class puts lava beside him.
