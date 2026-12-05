# Cobbie 0.110.0 — he drives the boat

Artifact: `cobbie-0.110.0.jar`.

Rishi's vehicle track of 2026-11-29, reconciled onto 0.107.0. Boarding already existed: 0.105.0's gate
could put him in a boat or a minecart and the game carried him. Nothing steered. This release gives him
the helm, and fixes a stop that did not stop everything behind it.

## The helm

Three verbs join the vocabulary, taking the count from 38 to 41 (32 of them world-changing):

- `drive <x,y,z>` with `target = boat|minecart` — he boards if needed, then steers to the square.
- `stop-vehicle` — brakes where he is.
- `dismount` — leaves the vehicle.

The control is the game's, on the server:

| vehicle | what the game exposes | how he drives |
| --- | --- | --- |
| Boat | `AbstractBoat.setInput(boolean,boolean,boolean,boolean)`, `setPaddleState`, private `controlBoat()` | `AbstractBoatInvoker` + `AbstractBoatMixin` apply the input and run the boat's own control tick; steering, drag and collision stay vanilla |
| Minecart | `AbstractMinecart.getBehavior()` and `NewMinecartBehavior` owns movement on rails | `NewMinecartBehaviorMixin` feeds the same input the behavior expects; the rail's own exits decide the corners |

`VehicleController` turns a destination into input: it turns above a six-degree deadband, refuses to
reverse at speed, brakes inside the arrival radius, and gives up after 200 ticks without progress with a
sentence instead of a silent plan. Arrival and failure are read from the vehicle's position, not from the
input having been sent.

On death, a world change, an interruption, or an owner order to stop or leave, the vehicle control is
released and he stops riding — a dead body does not keep a boat.

## A stop stops the parked work too

`TaskRunner.cancel` used to return early when the active plan had already finished, leaving queued,
urgent and parked work behind it — a `stop` that let a parked drive resume eight ticks later. It now
clears those queues before the early return and reports whether there was anything to stop.
`TaskRunnerTest` keeps the case: a finished urgent plan, a parked drive behind it, and an owner cancel
that must leave the drive unstarted. Master's `abandon()` (0.99.0) is kept beside it; the two endings are
different questions.

## Evidence

- Unit: **55 classes, 487 tests, 0 failed, 0 errors, 6 skipped** (adds `VehicleControllerTest`, plus the
  vocabulary, parser and runner cases).
- One client, `--no-build-cache --rerun-tasks`: **2 passed, 0 failed of 2** — `CobbieRideTest`, which covers
  boat mount/move/dismount, boat stop and turn, minecart rail drive, player-driven vehicles staying
  vanilla, world-change and target-loss cleanup, and death releasing the vehicle. (`CobbieRangedTridentTest`
  also matched the `Ride` filter and passed; it is not part of this change.)

## Meeting points with master, and who won

| collision | winner | why |
| --- | --- | --- |
| verb table | union | master's `FETCH` and 0.105.0's `BOARD` stay; `DRIVE`, `STOP_VEHICLE`, `DISMOUNT` join them |
| `TaskRunner.cancel` | branch | master still left parked work behind a finished plan; the fix is kept with `abandon()` |
| `offerUrgentPlan` / `cancelTask` | union | branch's stop/dismount handling plus master's owner-contact and metrics lines |
| `interrupt()` | union | vehicle control released and an in-flight ranged fight cancelled |
| `die()` | branch | a dead body leaves the vehicle before the corpse path |
| `followOwnerTick` pre-checks | master 0.99.0 | `SeparationReturn` owns those feet |
| `AutonomyMetrics`, mining fidelity | master | 0.97.0 and 0.95.1 |
