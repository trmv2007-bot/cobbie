# Cobbie 0.112.0 — the ranged rule throws

Artifact: `cobbie-0.112.0.jar`.

0.107.0 gave him a bow, a crossbow and a trident under one stated rule: shoot only when he cannot walk
into the game's own attack range, never at an animal, with line of sight. A thrown item was the one
thing that rule could not reach: it has no draw and no arrow, and the game gives it its own physics.
This release adds the six throwables to that same rule — the same `decide`, the same single-call
`FakeActor` lease, the same projectile re-owning and the same bag reconciliation. It is not a second
ranged system.

## The physics is the item's, read back from the projectile

Every throw goes through the item's own `use` on the actor, so the game plays the sound, spends the
item and spawns its own projectile at its own launch speed and its own -20° offset for potions. Then
the projectile is asked, not a table: `getDeltaMovement().length()` is the speed the game actually
gave it, `getGravity()` is the gravity it will fall with (0.03 for a snowball, egg or pearl, 0.05 for
a potion, 0.07 for an experience bottle), and the new `BallisticAim` simulates
`ThrowableProjectile`'s own tick order — gravity, then 0.99 drag, then the move. The throw is then
re-aimed with the solved angles, which is what a player does with the mouse, and re-owned to Cobbie
so the hit is his.

## The solver earned its place, with numbers

`aimAt` solves a vacuum parabola. That is right for an arrow (3.0 blocks a tick, five ticks of
flight) and wrong for a thrown item (0.5–1.5 blocks a tick, ten to forty ticks of drag). Measured
against the game's own tick model in `BallisticAimTest` (0.000 means the flight passes through the aim
point):

| throw | distance | tick solver | closed form |
| --- | --- | --- | --- |
| splash potion | 3 blocks | 0.000 | 0.197 |
| splash potion | 4 blocks | 0.000 | 0.307 |
| experience bottle | 4 blocks | 0.000 | 0.251 |
| snowball | 12 blocks | 0.000 | 0.184 |

The closed form also calls a splash potion at six blocks reachable; the tick solver refuses it,
because 0.5 blocks a tick against 0.05 gravity cannot cross that much drag. A throw that costs an item
has to know both where the arc goes and whether one exists, so `BallisticAim` was ported and `aimAt`
kept only for the three weapons.

## Four reasons, one rule

| throwable | why he throws it | the condition |
| --- | --- | --- |
| snowball, egg | a cheap knockback | a hostile he cannot reach, inside the half-second a 1.5-blocks-a-tick throw takes (12 blocks), and only when no bow, crossbow or trident with ammunition covers it |
| splash or lingering potion | support, never an attack of opportunity | a healing one at an owner below two fifths of his health, before anything goes at the mob; a harming one at a hostile, refused when he or the owner stands inside the game's own four-block splash — and refused outright at an undead body, because `isInvertedHealAndHarm` makes instant damage heal it |
| ender pearl | a way to move | only when the navigator's own path ends short of the owner, aimed at their chest so it lands at their side; never at a mob, where it would only put him inside it |
| experience bottle | a gift with a use | only when the owner carries damaged gear with Mending (the game's own `REPAIR_WITH_XP` search), so the orbs mend something |

A healing potion is never thrown at a mob, and a harming one never at a zombie. A throwable leaves on
the click, so the pace is one every 10 ticks: without it the first build emptied three snowballs in
three ticks.

## Two rules the game taught the tests

- **Instant damage heals the undead.** The first harming-potion test used a zombie and measured no
  damage: `LivingEntity.isInvertedHealAndHarm` means the zombie came out healthier. The rule now
  refuses the potion branch for one, and the evidence uses a spider.
- **A lingering potion does not splash on impact.** `AbstractThrownPotion.onHit` only handles the
  water-sensitive and fire cases; a lingering potion leaves its `AreaEffectCloud`, and the cloud
  applies the effect after its own wait. The test watches the spider's health, not the throw.

## Evidence

- Unit tier: 58 classes, 498 tests, 0 failed, 6 skipped; `BallisticAimTest` holds the comparison table
  above.
- In-game, `CobbieThrowablesTest` with `--no-build-cache --rerun-tasks`: 1 passed of 1, one case per
  throwable plus the preference rule:
  - preference: a bow with arrows at 10 blocks, the snowball only once the arrows are gone
  - snowball: 0.40 blocks/tick of knockback away from him, zero damage, exactly one spent
  - egg: the game's own 1-in-8 roll forced by seeding the spawned egg; a baby chicken appeared, one
    egg spent
  - splash healing: the owner 6.0 → 10.0 before a snowball left his hand
  - harming potion: refused at an undead body and beside the owner, then a spider 16.0 → 10.0
  - lingering: an `AreaEffectCloud` of radius 2.5 lasting 600 ticks, spider 16.0 → 13.0 from the cloud
  - pearl: one spent, he landed 1 block from his owner across a two-block trench no path crosses
  - experience bottle: one spent, the owner's mending pickaxe 40 → 28 damage
- The affected in-game classes: `CobbieRangedRuleTest`, `CobbieRangedBowTest`,
  `CobbieRangedCrossbowTest`, `CobbieRangedTridentTest`, `CobbieCombatTest`, `CobbieCombatOracleTest`,
  `CobbieThreatTest`, `CobbieDefenceTest`, `CobbieWeaponTest`, `CobbieCombatRetreatTest`,
  `CobbieFollowTest`, `CobbieFollowProbeTest` — 12 passed of 13 in one run, where the one red was this
  release's own changed refusal sentence in `CobbieRangedRuleTest` ("ammunition"). The sentence was
  restored and the ranged classes re-run.

## What a throwable cannot do

`decide` never offers a pearl or an experience bottle at a hostile: they are a movement tool and a
gift. A harming potion is limited to what the game's own throw can reach — 0.5 blocks a tick means a
potion's flat arc dies near four and a half blocks, which is why the cliff case, not an open lane, is
where it can honestly land.
