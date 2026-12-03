# Cobbie 0.91.0: blocks break like a player's

## Outcome

Mining is a Cobbie-owned server-thread session. The target persists across ticks, vanilla destroy progress drives crack stages and duration, cancellation resets the session, and the existing harvest path runs exactly once at completion.

## Implementation

- `MiningController` owns target, progress, stage, completion, and reset.
- `FakeActor.Lease` supplies a survival-mode player view for vanilla progress arithmetic and restores all borrowed actor state.
- `CobbieEntity` serializes the session through `TaskRunner.poll`, advances it once per server tick, uses its own entity id for crack packets, and closes the lease on every terminal path.

## Verified

| what | result |
|---|---|
| `JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon` | 389 tests, 0 failed, 6 skipped; gametest compilation passed |
| `runClientGameTest -PcobbieTests=MiningFidelity` | 1 class passed; all 9 mining fidelity cases passed |
| `runClientGameTest -PcobbieTests=Mine` | 1 passed of 1 |
| `runClientGameTest -PcobbieTests=ToolChoice` | 1 passed of 1 |
| `runClientGameTest -PcobbieTests=Initiative` | 1 passed of 1 |
| `runClientGameTest -PcobbieTests=Opportunity` | 1 passed of 1 |
| `runClientGameTest -PcobbieTests=FatalDig` | 1 passed of 1 after syncing the FakePlayer's grounded state to Cobbie's |
| `runClientGameTest -PcobbieTests=Station` | 1 passed of 1 after binding each wait to its own new plan id |
| `runClientGameTest --no-build-cache --rerun-tasks` | 84 passed, 2 failed of 86; only brain-gated Smoke/Chat remained |
| absolute mining duration | wooden pickaxe matched vanilla's 23-tick stone break within one tick after the duplicate-drive fix |
| mid-break/crack/speed/cancel/durability assertions | all passed in `CobbieMiningFidelityTest` |

## Limits

Creative-mode instant break is deliberately not granted to the FakePlayer. Structural mining exclusions and all non-Track-A parity work remain unchanged.

## Rollback

`mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.91.0.jar" "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.91.0.jar" && mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.90.0.jar" "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.90.0.jar"`
