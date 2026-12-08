# Cobbie 0.114.0 — water is a rule, not a buoyancy

Artifact: `cobbie-0.114.0.jar`.

He could already cross a pond: `CobbieSwimTest` has swum a walled pool since 0.18. What he could not do
was *decide*. `swimTick` added buoyancy toward the surface every tick, so a destination under water was
unreachable by construction and a lid over the water was a death sentence, because the one stroke he had
pushed him up into it. This release gives the water a rule and lets the stroke follow it.

## Oxygen was the game's all along

The brief was to find out what a mob body already gets for free before writing any of it, and the answer
is all of it. `LivingEntity.baseTick` charges **any** living entity one air a tick while its eye is in
water, refills four a tick up to `getMaxAirSupply()` (300 ticks), and applies
`damageSources().drown()` for 2.0 every twenty ticks once the supply passes -20. A `PathfinderMob`
drowns with exactly a player's numbers. Nothing in this release duplicates that, and
`CobbieOxygenTest` proves the four figures off the world rather than trusting them:

| what | read from the world |
| --- | --- |
| ceiling | `getMaxAirSupply()` = 300 ticks |
| drain | 20 ticks under a lid: air −20 (1 a tick) |
| refill | 20 ticks with the eyes in air: air +80 (4 a tick) |
| drown damage | first event takes exactly 2.0, and he says "i am drowning" |

So the slice was ascent and escape, not oxygen plumbing.

## The rule, in one function

`survival/Breath.plan(body, goal)` answers the three questions in this order, and the order is the policy:

1. **Not in water** is not a water decision. Otherwise:
2. **Is he running out?** Eye in water at or below **140 ticks** (seven seconds) of air and the stroke is
   up, whatever the destination is.
3. **Can he get out?** The water above him has to end in air. Ice, stone or a roof over the top water
   block means he cannot breathe where he is.
4. **Is the way down affordable?** A goal below the surface is a dive. Starting one is priced at twice
   the distance at **8 ticks a block** plus the 140 floor plus 40 ticks of margin; from a full breath
   that is **7 blocks** (`MAX_DIVE`) and no more. Half way down, only the way back is priced, so he keeps
   descending while the climb from where he is still fits and turns around the moment it does not.

The same arithmetic answers every reason to go down — following you, collecting something, leaving a
mob — because "how deep can I go on this breath" does not depend on why. A body that can breathe under
water (`canBreatheUnderwater`, water breathing, conduit power) skips question four entirely.

Each of the three refusals has one sentence, said once per episode and cleared when he is breathing again
with four fifths of a lung:

- low air — *"my air is running out, so i am going up"*
- a lid — *"there is ice over the water, so i am going to open water"*, or *"...and no open water within
  16 blocks"* when the bounded search finds none
- too deep — *"the bottom is deeper than one breath will take me"*

## Bubble columns stopped being capped

`Entity.handleOnInsideBubbleColumn` gives `min(0.7, vy + 0.06)` a tick inside a column and
`min(1.8, vy + 0.1)` at its mouth. The old assist rebuilt the motion every tick with
`min(vy + 0.06, 0.16)` — the game's lift capped at under a quarter of it. Inside a column the assist now
keeps its hands off the vertical entirely, and `CobbieBubbleColumnTest` measures him against a vanilla
`ArmorStand` in the identical next column instead of against a constant in a comment.

A downward column whose bottom reaches lava is the one water route that can kill him without his air
being involved. `Breath.dragsIntoHazard` scans from the bottom of the column, not from his square (a six
block column with lava under it is invisible from the top), and the body leaves sideways with
*"that column goes down toward lava, so i am swimming out of it"*.

## Water entry is deliberate

The same rule decides whether he enters at all: a five-block tank is dived, a twelve-block one is refused
at the surface with the sentence above. Crossing a river is untouched — the goal is at or above the
surface, so the stroke is the surface one, and `CobbieRiverPathTest` reads the navigator's own path to
prove the route goes *through* the water rather than round the end of it.

## Evidence

- Unit tier, `cleanTest test`: **504 tests, 59 classes, 0 failed, 0 errors, 6 skipped**.
- In game, all seven water classes with `--no-build-cache --rerun-tasks`:
  **7 passed, 0 failed of 7**.
  - `CobbieOxygenTest` — ceiling 300; 20 ticks under the lid: air −20; 20 ticks with the eyes out: air
    +80; the first drown damage takes exactly 2.0 after 40 ticks from air 20, and he says
    *"i am drowning"*.
  - `CobbieAscentTest` — 5.1 blocks up in 29 ticks (**0.176 blocks a tick, 5.7 ticks a block**, against
    the 8 the rule budgets) with the goal pointing *down* at the owner; air 36 → 76 with the eyes out;
    the low-air line exactly once; then back down to the goal at air 261/300, eyes under.
  - `CobbieSurfaceRefusalTest` — iced over a 4×22 tank from z=8 to z=17, open beyond; he starts under the
    ice with a full lung, says *"there is ice over the water, so i am going to open water"* once, and has
    his eyes out at (11, -57, 22) after 111 ticks with health 20.0 → 20.0. The low-air line is once, not
    the three it was before the episode reset moved to a one-second quiet window.
  - `CobbieBubbleColumnTest` — **9.2 blocks up in 40 ticks against the game's own 9.3** for a vanilla
    `ArmorStand` in the identical column beside him; the downward column over lava is refused with no
    tick of lava contact and one line.
  - `CobbieRiverPathTest` — the navigator's own path carried **7 water nodes of 14**, the seven-block
    channel was crossed in 47 ticks, and he drifted 0.0 blocks sideways: the route goes through the water,
    not round the end of it.
  - `CobbieWaterEntryTest` — dived to y=-58.0 in the five-block tank; stayed above y=-50.0 (one block
    below the surface) in the twelve-block one and said the refusal exactly once.
  - `CobbieSwimTest` — the 0.18 crossing still passes: 12 blocks in 69 ticks, 3.48 blocks a second.

## What the tests found, and what it cost

Four defects were in the slice itself and each was found by the class that now guards it:

1. **A line said about a search that had not run.** The open-water search was throttled against a zero
   tick counter, so the first covered-surface tick reported *"no open water within 16 blocks"* without
   looking — and `saidCapped` then kept the correct line from ever being said. The first search after a
   plan starts is now free of the throttle.
2. **A line repeated every tick.** Clearing the one-shot water lines while the condition was still true
   put eight copies of *"the bottom is deeper than one breath will take me"* in one run. They are cleared
   after a second of quiet now, not on a tick, because a body treading water dips its eye in and out.
3. **`bubble_column`'s property is `drag`, not `drag_down`.** The columns in the first two runs were
   silently never placed: a `/fill` with an unknown state prints to chat, and the test's own assertion was
   the only thing that said so.
4. **The flat preset has three blocks between the grass and bedrock.** A twelve-block pool has to be a
   walled tank standing on the grass (`CobbieTestSupport.waterTank`), not a hole — the first draft was a
   setup failure that read like the rule.

The VRAM guard refused this machine on the way at 2490, 2456 and 2184 MiB free against its 2500 bar,
while clients booted and ran classes at all three figures (two classes at 2184, seven at 2008), so the
guard's number is conservative for a single client with no live game; the run written up above was taken
with the card measured at 6863 MiB free.
