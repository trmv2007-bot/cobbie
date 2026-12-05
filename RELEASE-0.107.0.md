# Cobbie 0.107.0 — he can fight at range

Artifact: `cobbie-0.107.0.jar`.

Every earlier release made him better at a fight he could walk to. A hostile on a cliff, across a ravine, or
on the far side of a wall was a hostile he could only watch: the melee path had one reach, and the game's
ranged items were a `Player` interface with no door for a mob. This release adds the three weapons a person
would reach for, and one rule that says when he reaches for them.

## The one rule

**He shoots a hostile only when he cannot walk into the game's own attack range of it.** Melee reach or a
reachable stance wins, always; a target he can path to is walked to and hit. Animals are excluded outright —
a shot at a cow across a gap is meat left on the far side. The rule asks the game for the answer rather than
writing its own: the pathfinder supplies the stance, `LivingEntity.getAttackRangeWith(heldStack)` supplies
the reach from that stance, and `LivingEntity.isWithinMeleeAttackRange` supplies the close case. The weapon
ranges are the items' own: 15 blocks for a bow (`BowItem.DEFAULT_RANGE`), 8 for a crossbow
(`CrossbowItem.DEFAULT_RANGE`), 10 for a thrown trident. Line of sight is required, and the answer is reused
for 20 ticks so a fight does not search the world twice a tick.

The stated sentences a person can hold him to:

- He shoots only what he cannot reach, and never an animal.
- A bow draws for the game's 20 ticks, a crossbow charges for the game's 25, and a trident is thrown only
  when it has Loyalty (otherwise the game gives a mob no way to pick it back up).
- A Riptide trident is refused, dry or wet: the game's only Riptide path is a player's spin attack.

## The three weapons

| weapon | what the game does | what the release proves |
| --- | --- | --- |
| Bow | `BowItem.getPowerForTime` reaches 1.0 at 20 ticks; `releaseUsing` then spawns an `Arrow` with power 3.0 and the crit flag | a full draw launches at 3.0 blocks a tick inside the game's own inaccuracy spread, crit set, and costs exactly one arrow from his bag; the owner's shot at the same target is the damage oracle (6.0 base + the game's 0–4 crit roll) |
| Crossbow | `CrossbowItem.onUseTick` loads `CHARGED_PROJECTILES` at `getChargeDuration` (25 ticks); a charged crossbow is fired by `performShooting` | nothing leaves inside the charge, the shot lands at tick 28, one arrow is spent, Multishot I spawns the game's three bolts for that one arrow, and a crossbow handed to him already loaded fires at once |
| Trident | `ThrownTrident` from the game's own throw path; Loyalty returns it | a loyal trident leaves his hand, is owned by him, and comes home; a Riptide trident and a trident without Loyalty are refused with the game's reason |

All three are fired through the same fake player the interaction verbs use, so the game's own release path,
enchantments, crit flag, durability and sound run on a real player body; the projectile is then re-owned to
Cobbie so kills, drops and Loyalty credit him. The bow stages the arrows the game will draw into the actor
and removes the same count from his bag, offhand first, in the game's own search order. The crossbow's
charge lives in the stack, so a loaded one is a piece of inventory, not a state of his hands.

## Two idioms this release had to learn

- **`ItemStack.EMPTY` is not null.** The weapon chooser returned `ItemStack.EMPTY` for "no weapon", and two
  callers tested it with `!= null`, so every ranged decision in the first build chose a bow — including a
  crossbow-only bag and an empty one. The fix is one character, but the idiom was wrong in the place that
  decides what he does, and every other `findWeapon` caller was checked.
- **A living body's view vector reads the head yaw, not the body yaw.** The fake player's aim set only
  `yRot`/`xRot`; the bow follows the body's look angle and was correct, while the crossbow follows
  `getViewVector` and fired wherever the actor last looked. Both the actor and the owner oracle now set the
  head yaw with the body yaw.

## Evidence

- The unit tier: 54 classes, 472 tests, 0 failed, 0 errors, 6 skipped (`cleanTest test`).
- In-game, one client run of ten classes with `--no-build-cache --rerun-tasks`: `10 passed, 0 failed of 10`
  — the four ranged classes and the six affected combat classes (`CobbieCombatTest`,
  `CobbieCombatOracleTest`, `CobbieWeaponTest`, `CobbieCombatRetreatTest`, `CobbieThreatTest`,
  `CobbieDefenceTest`). The ranged classes each use the owner as the oracle where the game offers one.
- Every claim above is read back from the game in a test: arrow launch and crit state, crossbow
  `CHARGED_PROJECTILES` and bolt count, trident ownership and return, and the rule's four cases (walk, shoot,
  blocked line of fire, no ammunition).

## What is still unproven

1. **A person playing it.** The evidence is scripted scenes and a fake player. The crossbow's three-bolt
   Multishot and the trident's return are the game's own counts, but nobody has watched a fight happen.
2. **Riptide.** Refused rather than implemented; the game's only Riptide path is a player's spin attack, and
   a mob is not a player.
3. **A second model's audit.** Unavailable: the ChatGPT bridge was down for this slice (the CDP driver timed
   out), so the design was not independently audited. Nothing in the slice depends on a judgement the bridge
   would have changed — every number above is read from the game — but the audit was not performed.
