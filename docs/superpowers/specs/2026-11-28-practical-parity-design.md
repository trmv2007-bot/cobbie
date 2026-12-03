# Cobbie practical player parity — design

Date: 2026-11-28  
Baseline: Cobbie 0.90.0  
Delivery: four parallel API tracks, integrated as sequential playable releases  
Authority: Rishi approved full practical player parity and autonomous execution on 2026-11-28.

## 1. Goal

Close every non-structural remainder in `docs/PLAYER-CAPABILITIES.md:321-349` and prove each result in the
real client game-test harness. "Complete" means a player-visible capability is implemented, evidenced, and
covered by a named test—not merely present as code.

The finish line is:

1. blocks break with real swing, crack, tool-speed, cancellation, and durability semantics;
2. bows, crossbows, tridents, and aimed throwables work through a real multi-tick use lifecycle;
3. boats and minecarts can be driven, stopped, turned, and dismounted;
4. mending, material anvil repair, and hunt → cook → eating work end to end;
5. respawn/reattach preserves identity and progression without duplication;
6. cats, saplings, silk touch, water fill/place, double slabs, sugar cane, and tall flowers have direct proof;
7. thorns and potion-effect transitions are narrated through the existing throttled voice path;
8. the capability map, release notes, unit suite, client suite, built jar, and installed jar agree.

## 2. Non-goals

These stay deliberately excluded because they require a second visible player, player-only body state, or
a separate product direction:

- sleeping, elytra, critical hits, sweep, saddled-animal steering, fishing, pistons/redstone graphs, armour
  stands, and beacons;
- multiplayer and voice;
- preference-aware autonomy and the 20-minute live-brain acceptance gate;
- new model providers, paid model setup, or KeyPool credential work;
- remote push, publication, or external release.

The 0.90.0 live-autonomy blocker remains recorded in `RELEASE-0.90.0.md`; parity work must not claim to
close it.

## 3. Parallel track ownership

### Track A — hands and ranged

Owns:

- a Cobbie-owned mining session with persistent target, tool, progress, crack stage, deadline, and reset;
- a continuous item-use session with start, tick, release, cancel, and guaranteed cleanup;
- projectile aim representation, charge/release, ammunition, cooldown, and owner reconciliation;
- FakePlayer lifecycle changes required by continuous use.

Delivers:

- mining fidelity;
- bows, crossbows, and tridents;
- splash/lingering potions, snowballs, eggs, and ender pearls with aim and world/body evidence.

Primary files:

- `actor/FakeActor.java`
- `action/ActionIntent.java`
- `action/ActionVocabulary.java`
- `entity/CobbieEntity.java`
- new focused controllers under `action/` or `actor/`
- `CobbieMineTest`, `CobbieToolChoiceTest`, and a new ranged/use gametest.

Track A may split internally into mining and ranged branches, but both share the same continuous-step
contract and integrator.

### Track B — movement

Owns:

- a vehicle controller for server-authoritative boat/minecart movement;
- mount, steer, stop, turn, rail-aware motion, and dismount behavior;
- no changes to pathfinding outside the vehicle boundary.

Delivers:

- boats and minecarts that Cobbie drives rather than merely rides.

Primary files:

- new `movement/VehicleController.java`
- ride hooks in `entity/CobbieEntity.java`
- `CobbieRideTest`.

Saddled animals remain excluded. If 26.3 boat input cannot be made server-authoritative without a mixin,
the track must stop and report the exact API blocker rather than fake movement with teleports.

### Track C — survival

Owns:

- repair-before-XP mending for Cobbie's worn/held equipment;
- material-based anvil repair with exact material and XP consumption;
- raw-food detection, furnace/fuel discovery, queued smelting, and cooked-food preference;
- preventing automatic raw-food consumption from defeating the cook chain.

Delivers:

- mending;
- tool-on-material anvil repair;
- kill → raw meat → cook → eat.

Primary files:

- new `survival/GearMaintenance.java`
- new `survival/FoodPreparation.java`
- XP/anvil/hunger/smelt hooks in `entity/CobbieEntity.java`
- `CobbieExperienceTest`, `CobbieAnvilTest`, `CobbieCraftTest`, `CobbieContainerTest`, and
  `CobbiePermissionTest`.

### Track D — lifecycle and evidence

Owns:

- death snapshot, delayed respawn, reattachment, and duplication-safe restoration;
- direct proof for cats, saplings, silk touch, water fill/place, double slabs, sugar cane, and tall flowers;
- effect and thorns narration using the existing throttled queue.

Delivers:

- a dead Cobbie returns with the correct identity, owner, name, bag, and XP;
- all proof-only remainder becomes "yes" in the capability map;
- potion effects and thorns no longer read as silent missing behavior.

Primary files:

- new `lifecycle/RespawnController.java`
- Fabric server-event hooks in `Cobbie.java`
- relevant entity/narrator hooks in `entity/CobbieEntity.java`
- `CobbieDeathLootTest`, `CobbieReattachTest`, `CobbiePersistenceTest`, `CobbieTailTest`,
  `CobbieMineTest`, `CobbieUseTest`, `CobbieBlockStateTest`, `CobbieWeaponTest`, and
  `CobbieHungerTest`.

## 4. Shared contracts

### Active-step lifecycle

Every multi-tick capability uses the existing `TaskRunner` contract:

1. validate the target and permission;
2. begin a controller on the server thread;
3. advance it from `CobbieEntity.driveStep`;
4. return one terminal `ActionOutcome`;
5. require `ActionEvidence` for success;
6. cancel/reset on owner interruption, target change, death, dimension change, or timeout.

Controllers do not call `TaskRunner` and do not report success directly. `CobbieEntity` remains the single
integration point, but track-local state and policy live in focused classes.

### No phantom actor state

`FakeActor` is cached per level. Continuous use must restore hand, inventory, active-use flag, cooldown,
and abilities in `finally`. Tests must assert no state leaks between calls. A success without world or
body evidence is a failure.

### Parallel-work safety

- Each track gets an isolated git worktree and branch from the committed 0.90.0 baseline.
- Track agents own disjoint new files and tests.
- Shared files (`CobbieEntity`, `ActionIntent`, `ActionVocabulary`, `CobbieGameTests`, `build.gradle`,
  `fabric.mod.json`, `gradle.properties`) are integrated by the main thread only.
- No track merges directly to `master`.
- No track pushes remotely.
- A track is not complete until its focused tests pass and its diff has been read by the integrator.

## 5. Release sequence

Parallel implementation does not mean simultaneous release. Integration order is:

1. **0.91.0 — mining fidelity** (Track A, mining branch).
2. **0.92.0 — ranged and throwables** (Track A, use branch).
3. **0.93.0 — vehicles** (Track B).
4. **0.94.0 — gear and food** (Track C).
5. **0.95.0 — lifecycle and evidence** (Track D).

Each release:

- bumps `mod_version`;
- adds `RELEASE-<v>.md` separating observed behavior from unverified behavior;
- runs the full unit suite;
- runs focused client gametests;
- runs the full client suite;
- builds and internally validates the jar;
- parks the old jar, installs the new jar, and audits Fabric ids;
- merges locally into `master` only after the evidence is green.

Known brain-gated `CobbieSmokeTest` and `CobbieChatTest` failures may remain only if they still fail solely
because no brain is configured. Any new failure blocks the merge.

## 6. Verification matrix

| Area | Required proof |
|---|---|
| Mining | block survives mid-swing; crack stage advances; correct tool changes duration; owner cancellation resets progress; completion wears exactly one tool; world reads air only after break |
| Ranged | charge advances over ticks; release spawns the correct projectile; ammunition/charge state is consumed once; cooldown is respected; aim hits the intended target/effect; ender pearl moves Cobbie's body |
| Vehicles | Cobbie mounts, moves under his own control, stops, turns, follows rails where applicable, and dismounts without teleport tricks |
| Mending | damaged equipped/held gear repairs before XP is banked; XP remainder is preserved |
| Anvil repair | correct material is consumed; damage and XP match the vanilla menu result; unrelated items are unchanged |
| Food | hunted raw meat is collected, cooked in a real furnace with fuel, then eaten; raw auto-eat does not bypass the chain |
| Respawn | death transfers ownership once; delayed return restores name/owner/XP; no duplicate bag or companion exists |
| Proof gaps | each named item/placement path has a direct world-state assertion |
| Narration | thorns/effect transitions produce bounded, meaningful lines rather than per-tick spam |

## 7. Merge and rollback

Rishi explicitly authorized local merges. Remote push remains out of scope.

For every release:

- record the pre-merge head;
- merge with `--no-ff` so the release boundary is visible;
- run verification on the merged tree, not only on the feature branch;
- build and install from `master`;
- park the outgoing jar in `mods/_parked/`;
- report one command that moves the parked jar back.

If a merge or full suite fails, stop the release. Keep the feature branch and working tree intact; do not
reset or discard work to force a green result.

## 8. ChatGPT consultation

After 0.95.0 is merged, built, and installed, ask the local ChatGPT bridge:

> Is Cobbie now complete for practical single-player companion parity? Based on the shipped capability map
> and the deliberately excluded structural features, what high-value gaps remain, and what should be added
> next?

Send the current capability summary, release list, explicit non-goals, and test evidence. Do not send
credentials or private logs.

Triage the response into:

- **accept now** — clearly inside practical parity and supported by evidence;
- **backlog** — valuable but a new product direction or large subsystem;
- **reject** — duplicates shipped work, contradicts standing decisions, or requires structural player-only
  behavior.

Add accepted and backlog items to the Cobbie roadmap with rationale. If the bridge returns the known GPT
402/no-credit blocker, record that exact result; do not silently substitute another model and call it
ChatGPT.

## 9. Completion report

The final report must separate:

- what was implemented per track;
- what was proven by unit and client tests;
- what was merged and committed;
- what jar was built and installed;
- what remains deliberately excluded;
- what ChatGPT said, or the exact blocker if it could not answer;
- the one-command rollback for the installed release.
