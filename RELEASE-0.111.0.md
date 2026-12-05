# Cobbie 0.111.0 — the shield test measures the shield

Artifact: `cobbie-0.111.0.jar`.

`CobbieWeaponTest`'s shield case failed intermittently on 0.107.0: the same tree could report
`the same blow cost 3.0 health without a shield and 3.0 with one raised (blocking true)` and then pass on
a rerun. A block that depends on tick order is not a measurement, and a test that is sometimes red is
worse than no test.

## The cause

`blow()` pointed both entities' look controls at each other and then swung in the same server tick. A look
control only takes effect on the next AI tick, so the blow could land before Cobbie's body and head had
turned to the zombie. Vanilla blocks only what comes from in front of the body: the shield was up and
`isBlocking()` was true, but the arc was not the one the case meant to measure. Nothing in the mod was
broken — the test was reading the wrong geometry.

## The fix

Both rotations are pinned to the line between the two bodies immediately before `doHurtTarget`, for
Cobbie and for the zombie. The game's five-tick block delay, the control blow, and every assertion are
unchanged. The case now measures the shield instead of the look tick.

## Evidence

Six consecutive client runs of `CobbieWeaponTest` with `--no-build-cache --rerun-tasks`: **6 passed,
0 failed of 6** (five before the 0.110.0 merge, one after it). Before the fix the same class failed on untouched 0.107.0 and again on a branch that had
not touched the shield path, and passed on other runs of the same trees.
