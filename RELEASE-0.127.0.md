# Cobbie 0.127.0 — the eighty-five ticks before the first blow

Cobbie is a whitelisted robot companion for Minecraft 26.3 (Fabric). This is the reflex slice:
a hostile already on the owner is answered by deterministic code, this tick, with no model call.
The version is **0.127.0**.

## The defect, measured

The 0.126.0 night (`metrics/autonomy-night-0.126.0.md`) recorded one zombie on the owner with
Cobbie already holding it as his target:

| tick | what |
| --- | --- |
| 5137 | the zombie is his target (18 ticks before the first bite) |
| 5155 | the first bite lands |
| 5240, 5252, 5268 | his blows land |
| 5278 | the owner is dead (20.0 → 5.0 health, then gone) |

**Eighty-five ticks from the bite to his first blow.** The `protect` choice the model made on the
way cost 1,973 ms — about 39 ticks of the 85. A warning with no reflex is a companion who narrates
the owner being eaten.

## What ships

`DefenceReflex` (new, pure rule) + `reflexTick()` in `CobbieEntity`, run every tick after the
threat watch, before the plan executor:

- **Who it answers.** An `Enemy` whose own AI has chosen the owner *and* is inside the game's own
  melee reach (`Mob#isWithinMeleeAttackRange`) — the bite test, not a radius of ours. Also one that
  has just taken the owner's health (`getLastHurtByMob` + its own 20-tick stamp) within eight
  blocks, and the same two clauses for a hostile on Cobbie himself.
- **One target.** Held by UUID; a live target the owner or a plan put there is never replaced. A
  plan's own attack step is left alone; the reflex re-acquires when it ends.
- **Held is not re-acquired.** The strict run's first version re-evaluated the acquisition rule every
  tick, and a zombie that turned on Cobbie after one blow counted as "no longer on the owner" — the
  reflex released and a walk carried him off. A fight he started is his to finish: `holds()` keeps
  the target while it is alive and within eight blocks of **either** body; it releases on death,
  removal, or leaving both.
- **Released** on death, removal, leaving both radii, combat off, a retreat, fire, or a hazard on his
  body. An explicit order (`interrupt()`) clears it too.
- **No model.** No assessor, no shortlist, no round trip. `reflexEngaged()` gates the opportunity
  cycle and the assessor's `protect` offer while the fight runs.
- **The old goal is gone.** `OwnerDefenseGoal` (a 20-tick target-selector scan) is removed; the
  reflex scans around the owner every tick, which is the 45-tick detection lag the night recorded.

## The measurement

The strict bound, measured in game (`CobbieReflexTest`), three fixtures:

| fixture | first target | bite | first blow | bite → blow | owner health |
| --- | --- | --- | --- | --- | --- |
| a zombie on the owner (1.0 from them, Cobbie four blocks off) | t=106, before the bite | t=120 | **t=112, eight ticks before the bite** | **6 ticks to the next blow** (detection 0, approach 6, cooldown 0) | 20.0 → 17.0 (3.0 lost) |
| a zombie at 2.5 from the owner (just past his reach) | t=57, at the bite | t=57 | t=70 | **13 ticks** (detection 0, approach 5, cooldown 8) | 20.0 → 14.0 (6.0 lost) |
| at the owner's side, the zombie not biting | t=225 | none | t=225 | no bite to answer | 20.0 → 20.0 |
| pulled away, 30 blocks | t=281, 1 tick after it appeared | t=281 | t=442 | 161 ticks of approach | 20.0 → 10.4 |

The closest case is the strongest: at one block the reflex acquired **fourteen ticks before the zombie's first bite**, reached it at 112 and landed the first blow **eight ticks before the bite**. The six above is the next swing after it. The 2.5-block case is the one where the reflex can only answer at the bite — that blow lands thirteen ticks after it.

The next blows in the three close fixtures land 14, 13 and 19 ticks after the previous one — the
game's own attack cooldown, measured, not a reflex delay. The first-blow interval is therefore
detection + approach + however much of that cooldown was left (0 in the close case, 8 in the 2.5
case); the floor with the strict trigger is the bite tick itself when the cooldown is ready and the
blow cannot land before the zombie is in reach, and the measured 6 and 13 are 14 and 7 ticks under
the 20-tick bound.

Against the night's 85: **72 ticks (3.6 s) sooner in the 2.5 case**, and in the close case he is
already striking before the bite — the eighty-five ticks do not exist. The owner loses 3.0 rather
than 15.0 health in the close case, 6.0 in the 2.5 case.

The four-block case is the narrowest honest reading of the brief: the reflex does not go looking. A
hostile that has not reached them, or has not hit them, is still the model's to choose.

## What the first strict run caught (kept, because it is the evidence)

The first strict run was red in two places, and both were real:

1. `CobbieThreatTest`'s priority case: its spawn helper identified the zombie it had just summoned
   by proximity, and the two spawn points were close enough that the second lookup returned the
   first zombie. Both variables named one body, the two `setTarget` calls overwrote each other, both
   ended up outside melee reach, and the reflex correctly did nothing. The helper now identifies the
   new body by what was already there before the summon; the case prints the owner's at one block
   beating his own at one block.
2. `CobbieDefenceTest`'s walking-away case: one blow, the zombie turned on Cobbie, the acquisition
   rule said "not on the owner" and released; the walk carried him off at fourteen health. Fixed
   with `holds()`: a fight he started is his to finish while the target is within eight blocks of
   either body.

## Verification

- Unit tier: `cleanTest test` — **568 tests, 6 skipped, 0 failures, 0 errors** (65 XML suites).
- In game: the full affected set — **11 passed, 0 failed of 11** (`Follow, Sneak, Commands, Threat,
  Defence, Reflex, CombatRetreat, FollowProbe, Separation, FarCompanion, Disengage`), 7m 58s.
- After the strict revert and the fixes: **6 passed, 0 failed of 6** (`Reflex, Defence, Threat,
  FarCompanion, CombatRetreat, Disengage`), 6m 28s, log `~/.capy/work/strict-0.127c.log`. The
  unit tier was re-run on the final main code: 568 tests, 6 skipped, 0 failures, 0 errors.
- `CobbieNightSessionTest` was **not run**: this worktree's run config has no KeyPool key ("the AI is
  unreachable — no API key yet"). The local `lfm2.5:8b` would make the six gate criteria a measure of
  model choice, not of the reflex; the 85 above is the recorded 0.126.0 night.

## The reflex in one sentence

The model decides what to do; a hostile already on the owner is not a decision — it is a bite to
answer, and 0.127.0 answers it in 6 to 13 ticks.
