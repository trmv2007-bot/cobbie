# Cobbie 0.130.0 — the weapon he swings

Artifact: `cobbie-0.130.0.jar`.

Three `partial` rows in `docs/PLAYER-CAPABILITIES.md` were about the sword rather than the arm: the
enchantment on a held weapon, the mace smash, and knockback given and received. They matter more since
0.127.0, whose reflex answers a hostile already on the owner with a blow inside 6–13 ticks: the damage
and the knockback of that blow are the difference between the owner keeping their health and not.

Two of the three were the game's already. The one that was not is the weapon **choice** — a Sharpness V
sword and a bare one of the same base damage ranked the same — and the fix asks the same
`EnchantmentHelper.modifyDamage` figure the blow itself uses. The mace row was wrong twice, and the
knockback row's only true remainder is the sprint bonus.

Also folded in: **RIS-244**, `CobbieWeaponTest`'s outgoing zero-damage thorns case was red on clean
master. It was not the resistance and not a constant: the incoming thorns hit makes the zombie Cobbie's
last hurt, the 0.127.0 reflex answers it, and its blow leaves the zombie inside the game's ten-tick hurt
window, so the outgoing hit is swallowed. The class now proves the reflex is the cause and switches
combat off for the two narration cases, which measure narration and not fighting.

## Read from the 26.3 jar, not remembered

- `Mob.doHurtTarget(ServerLevel, Entity)` reads `ATTACK_DAMAGE`, hands the held stack to
  `EnchantmentHelper.modifyDamage(level, stack, target, source, f)`, adds
  `Item.getAttackDamageBonus(target, f, source)`, calls `target.hurtServer(...)`, then
  `causeExtraKnockback(target, getKnockback(target, source), ...)`, then `ItemStack.hurtEnemy`, then
  `EnchantmentHelper.doPostAttackEffects`. There is no damage constant of ours anywhere on that path.
- `LivingEntity.getKnockback(Entity, DamageSource)` is
  `EnchantmentHelper.modifyKnockback(level, held, target, source, ATTACK_KNOCKBACK) / 2`.
- `LivingEntity.hurtServer` calls `dealDefaultKnockback(source, damage, blocked)` at strength **0.4**
  from the damage source's position. `LivingEntity.knockback` multiplies by `1 - KNOCKBACK_RESISTANCE`,
  halves the body's existing horizontal motion and subtracts the push; a grounded body's vertical is
  `min(0.4, old/2 + strength)`.
- `MaceItem.getAttackDamageBonus` takes the **attacker** off `source.getDirectEntity()`, returns 0
  unless `MaceItem.canSmashAttack(attacker)` (`fallDistance > 1.5` and not fall-flying), then
  `4d` up to 3, `12 + 2(d-3)` up to 8, `22 + (d-8)` beyond, plus `modifyFallBasedDamage * d`.
- `ItemStack.postHurtEnemy` is called only from `Player.itemAttackInteraction`. `Mob.doHurtTarget` calls
  `ItemStack.hurtEnemy` and **never** `postHurtEnemy`.
- `Zombie.handleAttributes` adds a random `0–0.05` `KNOCKBACK_RESISTANCE` modifier to every zombie
  (`RANDOM_SPAWN_BONUS_ID`). A knockback fixture has to zero it or two identical swings write different
  velocities for a reason that is not the swing.
- `LivingEntity.aiStep` runs `travel` only when `isEffectiveAi()`; for a mob that is false when
  `isNoAi()` is true. A body summoned with `NoAI` never lands, so `onGround()` stays false and the
  knockback rule is the airborne one. The knockback class lands the body first, then freezes and pins
  it.

## What shipped

- **`CobbieEntity.strikeFigure(ItemStack, LivingEntity)`** — the game's enchanted damage against the
  body in front of him: the item's own main-hand damage modifier, `EnchantmentHelper.modifyDamage`, and
  `Item.getAttackDamageBonus`, for the candidate stack and never for the weapon in his hand.
  `betterWeapon`, `bestWeaponSlot` and `raiseBestWeapon` now take the target, so the choice is made
  against the body he is about to hit.
- **`CobbieWeaponEnchantTest`** — one class for the enchantment row: a Sharpness V sword, Smite V on an
  undead and on a spider, an unenchanted control, and the choice between a Sharpness V iron sword and an
  unenchanted diamond sword.
- **`CobbieMaceTest`** — one class for the mace row: a flat swing and a real fall with the body inside
  the mace's own range.
- **`CobbieKnockbackTest`** — one class for the knockback row: his swing against the owner's own swing
  with the same item at an identical body, bare hand and Knockback II, and the received push with and
  without resistance. The first version of it was a fixture lesson: a body summoned `NoAI` never
  *travels* (`aiStep` gates `travel` on `isEffectiveAi()`), so it never lands, `onGround()` stays false
  and the knockback rule it measured was the airborne one. The class lands the body first, then freezes
  and pins it, and the numbers only became identical to the owner's after that fix — which is the
  evidence that the fixture, not the row, was wrong.
- **`CobbieTestSupport.summonNew`** — a spawn helper that identifies the new body by diffing ids, not by
  who is nearest; the 0.127.0 helper returned the previous zombie and measured one body against itself.
- **`CobbieWeaponTest`** — the RIS-244 fixture fix and the two-part proof that the reflex, not the
  resistance, was eating the zero-damage hit.

## Observed

The class output is the evidence; these are the lines it printed.

```text
[weapon-enchant] plain diamond sword on a zombie [component level 0]: attribute 7.0, the game's answer 7.0, health lost 7.0
[weapon-enchant] Sharpness V diamond sword on a zombie [component level 5]: attribute 7.0, the game's answer 10.0, health lost 10.0
[weapon-enchant] Smite V diamond sword on a zombie (undead) [component level 5]: attribute 7.0, the game's answer 19.5, health lost 19.5
[weapon-enchant] Smite V diamond sword on a spider (not undead) [component level 5]: attribute 7.0, the game's answer 7.0, health lost 7.0
[weapon-enchant] Sharpness V added 3.0 health of damage over the bare sword; Smite V added 12.5 against the undead and 0.0 against a spider
[weapon-enchant] choice: Sharpness V iron sword (level 5) was raised over an unenchanted diamond sword, because the game's enchanted figure against the target is higher
[mace] a flat swing: mace on the ground: fall 0.0, canSmash false, attribute 6.0, the game's answer 6.0 (fall bonus 0.0), health lost 6.0
[mace] on the way down: mace on the way down: fall 5.688388764858246, canSmash true, attribute 6.0, the game's answer 23.376778 (fall bonus 17.376778), health lost 23.376778
[mace] the fall added 17.376778 health of damage; a player's own swing would also reset the fall distance after the hit (MaceItem.postHurtEnemy), and the mob path does not call it
[knockback] bare hand (his swing): delta (0.0, 0.4, 0.4000000059604645), 0.4 blocks/tick horizontal, health lost 0.94000053; the owner's own swing: bare hand (owner's swing): delta (0.0, 0.4, 0.4000000059604645), 0.4 blocks/tick horizontal, health lost 0.1922245
[knockback] iron sword, Knockback II (his swing): delta (0.0, 0.4, 1.2000000029802322), 1.2 blocks/tick horizontal, health lost 5.9040003; the owner's own swing: iron sword, Knockback II (owner's swing): delta (0.0, 0.4, 1.2000000029802322), 1.2 blocks/tick horizontal, health lost 1.1402359
[knockback] the game's modifyKnockback answer for Knockback II was read as 2.0, and getKnockback halves it: 0.4/2 + 1.0 = 1.2 blocks/tick
[knockback] zombie blow (on him): delta (0.0, 0.4, -0.4000000059604645), 0.4 blocks/tick horizontal, health lost 3.0; the owner: zombie blow (on the owner): delta (0.0, 0.4, -0.4000000059604645), 0.4 blocks/tick horizontal, health lost 3.0
[knockback] zombie blow, KNOCKBACK_RESISTANCE 1.0 (on him): delta (0.0, 0.0, 0.0), 0.0 blocks/tick horizontal, health lost 3.0; the owner without resistance: zombie blow, KNOCKBACK_RESISTANCE 1.0 (on the owner): delta (0.0, 0.4, -0.4000000059604645), 0.4 blocks/tick horizontal, health lost 3.0
[weapon] a thorns hit from a zombie arms the reflex: combat on cost the zombie 3.7600021 health, combat off 0.0 — which is why the two narration cases switch it off
```

## Not observed, or deliberately not changed

- **The mace's post-hit fall reset.** A player's swing reaches `ItemStack.postHurtEnemy` through
  `Player.itemAttackInteraction`; the mob path does not, so `MaceItem.postHurtEnemy` never runs and his
  fall distance stands after a smash. Adding that call to a mob's swing would be our rule, not the
  game's, so the row stays `partial` with this named as the remainder.
- **Sprint knockback.** `Player.attack` adds 0.5 when `isSprinting()`. A mob has no sprint state and
  `Mob.doHurtTarget` has no branch for it; the row stays `partial` for exactly this.
- **Not every weapon's player-only attack path.** The classes prove what `Mob.doHurtTarget` runs for the
  item in hand — the sword, the mace and the knockback enchantment. A spear's player `stabAttack` or any
  other branch that a player's swing has and a mob's does not is not claimed or measured here.
- **The mace's smash knockback on nearby bodies** (`MaceItem.hurtEnemy`'s 3.5-block push) is not measured;
  the class reads the target's health and the game's bonus.

## Verification

- Unit tier on the merged tree: `cleanTest test`, **65 classes / 568 tests / 0 failures / 0 errors / 6
  skipped** (the six opt-in live checks).
- In game on the merged tree (master's 0.129.0 harness merge included), one run,
  `--no-build-cache --rerun-tasks`: **10 passed, 0 failed of 10** — `Weapon, WeaponEnchant, Mace,
  Knockback, Combat, CombatOracle, CombatRetreat, Reflex, Threat, Defence`.
- `build -x test` produced `cobbie-0.130.0.jar`, and its `fabric.mod.json` reads `"version":"0.130.0"`.
- The RIS-244 red on master was reproduced first (`0 passed, 1 failed of 1` for `Weapon` on clean
  `3a17ad61`), then this class proves the cause and passes with the fixture correction.
- The map's own count sentence was stale before these rows moved (it read 149 / 124 / 6); the mechanical
  recount is **150 rows, 126 yes, 5 partial, 17 no**, one incidental and one `n/a`.
