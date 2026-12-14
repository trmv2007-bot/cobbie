# Cobbie 0.139.0 — the eight that were the harness

Artifact: `cobbie-0.139.0.jar`.

The 0.137.0 full suite left eleven reds. Three are real defects in the mod and belong to another slice
(RIS-262, RIS-263, RIS-264). The other eight were classes whose red was the fixture: the class could not
measure the thing it names. This slice fixes those eight and changes **no production code**.

They are three shapes, and the shape is the point:

- **out of date** — the mod changed and the fixture still asserts yesterday;
- **wrong premise** — the scene never could have shown what the assertion reads;
- **timing** — the wait could not reach the fact, or read it while the body it needs is legitimately gone.

| class | verdict | the red | what the fixture now asks |
| --- | --- | --- | --- |
| `CobbieNightSessionTest` | out of date | `the correction removed no candidate at night: vetoes=0`, with `offered before=false` | gives him the iron axe the day fixture documents, and fails on `!offeredBefore` before it reads the removal it cannot measure |
| `CobbieRideTest` | timing | `NoSuchElementException` at `CobbieRideTest.java:586`, inside the wait for the drive's plan | the death case holds the plan and the body that died; the release is read on that body in the tick `die()` runs, and the predicate tolerates the legitimate 40-tick absence |
| `CobbieRespawnTest` | timing | `Cobbie did not respawn on schedule`; the 39-tick predicate had a 20-tick budget | the budget is 40 evaluations, which is what a 39-tick predicate needs |
| `CobbieInteractTest` | out of date | `rod refused outright: I cannot fish …` | the refusal at the instruction is the assertion: it names fishing, mints no plan and leaves no bobber |
| `CobbieToolChoiceTest` | out of date | `A mine of obsidian with a wooden pickaxe never settled`; no plan was ever going to exist | the card's refusal names the proper tool, mints no plan, leaves the obsidian standing and the pickaxe unworn |
| `CobbieHungerTest` | wrong premise | `/cobbie status never printed his food`; the command's reply went to the test's sink | reads the command's own answer with `captureCommand` and requires the companion's exact hunger line in it |
| `CobbieMemoryWorldTest` | wrong premise | `/cobbie remember the boat is by the lake was rejected by the command parser` | seeds the three memories through `OwnerWords.parse` + `WorldMemory.learnFromOwner`, the owner's real phrase path, proves they persisted, then reads the prompt |
| `CobbiePermissionTest` | wrong premise | `op-1(return)`; the owner was parked past the separation line, so every mining card was discarded | places the owner four blocks from the companion, asserts the measured distance against the line, then reads the two piles |

## The night's axe, and the check that had nothing to remove

The night day's preference instrument was right and its deck was empty. Since 0.135.0 the assessor asks
`breakRefusal` before it offers a mining card, and an oak log is hardness 2.0: a survival body with no axe
is refused, so there was no oak-log candidate for the correction to remove. The fixture gave him a sword, a
pickaxe, torches and cobblestone — not the axe the day fixture documents for exactly this reason. The fixture
now carries one, and `!offeredBefore` is a failure in its own right: a before/after pair measured on an
empty deck is not a measurement, and asserting only the effect let the empty deck pass.

## The ride's death, and the body the helper will not answer with

`CobbieRideTest`'s wait dereferenced "the companion" on every poll, and the companion is legitimately gone
between death and the 40-tick respawn. The predicate now tolerates absence and still requires the plan to
finish.

The same premise had a second face, and it would have been the next red: `CobbieTestSupport.cobbie()`
answers only with a **living** companion since 0.129.0, and the respawned body is a new entity with its own
plan store. So after death the fixture cannot ask the world for either the released body or the drive.
It now captures the `TaskPlan` before the kill, runs the kill and both release assertions on the dying body
in the same server tick (`die()` resets the vehicle controller and cancels the task synchronously), then
waits on the captured plan and requires `CANCELLED`.

## The command's reply, and the sentence that was never a command

Two fixtures were reading through doors that do not open: since 0.129.0 `command()` runs its command
through a sink (so the client never hears it) and its parse check refuses what the dispatcher cannot parse.
`CobbieHungerTest` now reads the sink's own answer, and `CobbieMemoryWorldTest` no longer sends
`/cobbie remember` — a subcommand that has never existed outside the help sentence — but calls the same
`OwnerWords.parse` → `WorldMemory.learnFromOwner` path an owner's chat phrase takes.

## Evidence

**Unit tier** on the edited tree, `./gradlew cleanTest test --no-build-cache --rerun-tasks`:
**68 classes, 592 tests, 0 failed, 6 skipped**, `BUILD SUCCESSFUL in 40s`. The six skips are the opt-in
live-provider checks. `./gradlew compileGametestJava --no-build-cache --rerun-tasks` is also green, so the
eight edits are in the client's source set.

**Seven of the eight, one client** (`-PcobbieTests=RideTest,RespawnTest,InteractTest,ToolChoiceTest,HungerTest,MemoryWorldTest,PermissionTest`):

```
[gametest] summary: 7 passed, 0 failed of 7 — {CobbieRideTest=ok, CobbieRespawnTest=ok,
CobbieInteractTest=ok, CobbieToolChoiceTest=ok, CobbieHungerTest=ok, CobbieMemoryWorldTest=ok,
CobbiePermissionTest=ok}
BUILD SUCCESSFUL in 2m 5s
```

Each class's own line, quoted:

- `CobbieRideTest ok (29188ms)` — `[gametest] lifecycle ok: death cancelled the drive and released the boat`
- `CobbieRespawnTest ok (22583ms)` — `[gametest] respawn ok: same owner/name/XP, items remain with owner`
  (plus the unloaded-companion and cross-session cases)
- `CobbieInteractTest ok (2276ms)` — `[gametest] interact ok: … refused a fishing cast with the reason and left no bobber behind; lit a fire with flint and steel`
- `CobbieToolChoiceTest ok (3657ms)` — `[toolchoice] refusal: "I need a proper tool for minecraft:obsidian and have none", obsidian still standing, wooden pickaxe unworn, no plan born`
- `CobbieHungerTest ok (8709ms)` — `[gametest] hunger: "food 13/20, saturation 2.0, exhaustion 3.0" on the panel and in /cobbie status`
- `CobbieMemoryWorldTest ok (2283ms)` — `[gametest] retrieved for "put the iron in the chest": - chest: holds 30 iron_ingot …`
- `CobbiePermissionTest ok (14998ms)` — `[gametest] permission: the same stone is offered outside eight blocks of a remembered place and refused inside it — op-1(mine) op-2(replenish) op-3(find)`

**Each of the seven alone**, one client and one world per class: `CobbieRideTest 1 passed of 1`,
`CobbieRespawnTest 1 passed of 1`, `CobbieInteractTest 1 passed of 1`, `CobbieToolChoiceTest 1 passed of 1`,
`CobbieHungerTest 1 passed of 1`, `CobbieMemoryWorldTest 1 passed of 1`, `CobbiePermissionTest 1 passed of 1`
(each run's exit 0 and summary read from its own log).

**The night day, alone with Spark** (`-PcobbieTests=NightSessionTest -Pcobbie.session.brain=ollama,http://127.0.0.1:11434,SparkLLM/Spark-X2.6-4B:q4_k_m`):

**The night day, alone with Spark** (`-PcobbieTests=NightSessionTest -Pcobbie.session.brain=ollama,http://127.0.0.1:11434,SparkLLM/Spark-X2.6-4B:q4_k_m`):

```
[night] brain: READY — ready — SparkLLM/Spark-X2.6-4B:q4_k_m answered in 22049 ms
[night] preference: before=true after=false newVein=false later=false; vetoes=1; notes=1; standing=3/3/3
[gametest] summary: 1 passed, 0 failed of 1 — {CobbieNightSessionTest=ok}
BUILD SUCCESSFUL in 31m 31s
```

The seventh check now has a deck: `before=true`, the correction fired `vetoes=1`, and the candidate was
still gone 2,400 ticks later (`later=false`) with the logs standing 3/3/3. All six printed criteria pass
again — behaviours 4 `[help, mine, find, build]`, 4/4 separations closed, interruption answered in 1 tick,
12/12 completions with a `Details:` line — and the recorder reads `plans=13/12 done, 0 failed, 1
abandoned, 0 refused`. The scene line names the axe: `he carries a sword, a pick, an axe, 8 torches and 8
cobblestone`.

## What did not change

No production code. `docs/AUDIT.md` gains the one shape this slice names: **a fourth premise dies when the
helper tells the truth.** RIS-256 is closed with the eight verdicts; the three real reds remain RIS-262,
RIS-263 and RIS-264 for their own slice.
