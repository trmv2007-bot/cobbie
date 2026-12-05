# Cobbie 0.109.0 — he comes back, and placement asks the world

Artifact: `cobbie-0.109.0.jar`.

Rishi's lifecycle track of 2026-11-29, reconciled onto 0.107.0. The largest of its gifts is the one the
capability ledger had listed as missing since the first release: a dead body stayed dead.

## He comes back

A companion who dies now returns to his owner after the game's two-second pause, with the name he was
given and the levels he had. `RespawnController` is the whole mechanism:

- `ServerLivingEntityEvents.AFTER_DEATH` records the owner, the name and the XP, and unregisters the body.
- `ServerTickEvents.END_SERVER_TICK` waits 40 ticks, then looks for a living companion of that owner
  before spawning anything — one alive body per owner, never a pair.
- The new body is `EntityType.create` + `addFreshEntity`, positioned beside the owner, following, and
  named through the same `renameTo` the owner uses.
- `CompanionRegistry` plus `ServerEntityEvents` load/unload keep a companion that is merely in an
  unloaded chunk from being counted as dead, so a trip through a portal does not summon a duplicate.
- The death-loot path is untouched: his bag still goes to the owner before the respawn.

## Thorns and effects speak

The game applies thorns retaliation inside `hurtServer`; nothing in this mod ever said so. He now says
`my thorns hurt` when his armour retaliates and `thorns hurt me` when it lands on him, exactly once per
hit. A zero-damage hit says nothing — the receipt is the health that actually moved, read around the
damage event rather than guessed from the source. Potion effects are narrated the same way on add and
remove. `CobbieWeaponTest` proves both thorns directions and the silent zero case; `CobbieHungerTest`
proves the regeneration transition lines.

## Placement asks the world

The branch's second half closes the placement gaps the ledger listed: a second slab merges into a double
slab through the game's own click; a standing sign may place its wall variant; saplings, sunflowers and
sugar cane are placed and read back; and the support check no longer waves through a ladder, snow layer,
tripwire hook or lever as if it needed no support. `CobbieBlockStateTest` compares his blockstate with the
owner's own click for each case, and `CobbieMineTest` adds a Silk Touch receipt.

`use` can also name an entity by UUID now, so an owner can point him at the exact animal or villager they
mean instead of the nearest of its type.

## Evidence

- Unit: **56 classes, 477 tests, 0 failed, 0 errors, 6 skipped**.
- One client over the seven classes this change can affect, `--no-build-cache --rerun-tasks`:
  **7 passed, 0 failed of 7** — `Respawn`, `BlockState`, `Use`, `Tail`, `Weapon`, `Mine`, `Hunger`,
  class count asserted.

## Meeting points with master, and who won

| collision | winner | why |
| --- | --- | --- |
| `AutonomyMetrics` | master 0.97.0 | moved into `Metrics.Companion`; branch copy and test dropped |
| `followOwnerTick` pre-checks | master 0.99.0 | `SeparationReturn` owns retreat, hazard, fight and owner-plan feet |
| mining fidelity + double-advance fix | master 0.95.1 | already reconciled |
| `offerNarration` | master | same method as `narrate()`; callers kept, alias removed |
