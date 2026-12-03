# Track B Vehicle Steering Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Cobbie mounts, drives, stops, turns, follows rails with, and dismounts from boats and minecarts through server-authoritative vanilla vehicle behavior, without changing player-driven vehicles.

**Architecture:** A Cobbie-owned `VehicleController` converts destination intents into boat inputs or minecart world-space intent; two narrow server-side mixins expose the vanilla boat control step and substitute Cobbie's intent into the new minecart behavior. `CobbieEntity` remains the only TaskRunner integration point and wraps every success in world evidence; controllers never report success themselves.

**Tech Stack:** Java 25, Fabric Loader 0.19.5, Fabric API 0.162.0+26.3, Minecraft 26.3 Mojang mappings, Sponge Mixin 0.8.7 (`JAVA_25` compatibility), JUnit 5.10.0, Fabric client game tests.

**Spec:** `docs/superpowers/specs/2026-11-28-practical-parity-design.md`

**Baseline:** Cobbie 0.90.0 at commit `1f14873`; execution worktree root `C:/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles`.

## Global Constraints

- Implement Track B only: vehicle control, mount/stop/turn/rail-aware motion/dismount, and vehicle-boundary tests. Do not change pathfinding outside that boundary.
- Minecraft is exactly `26.3`; Java release is exactly `25`; every Gradle invocation sets `JAVA_HOME=C:/Users/rishi/jdk25` inside that invocation.
- Do not edit `build.gradle`, `gradle.properties`, Gradle wrapper files, or dependency versions. Do not push, publish, deploy, bump the mod version, or merge to `master` in this track.
- Start from committed baseline `1f14873` in an isolated worktree. The source tree must be clean except for this untracked plan; stop if the baseline or any other working-tree entry does not match.
- Vehicle movement is server-authoritative. Never use teleportation, `Entity.setPos`, copied passenger positions, or synthetic movement to make a vehicle test pass.
- The only direct velocity write permitted is braking: `MinecartBehavior.setDeltaMovement(Vec3.ZERO)` or zeroing a controlled boat's horizontal velocity while preserving Y. Initial test fixtures may place and zero a newly spawned vehicle; no test may move a controlled vehicle after boarding.
- Boat control must invoke vanilla `AbstractBoat.controlBoat()` on the server only when the first passenger is the controlling `CobbieEntity`. Player-first boats must follow the untouched vanilla path.
- Minecart control must inject into `NewMinecartBehavior.calculatePlayerInputSpeed(Vec3)` only when the first passenger is the controlling `CobbieEntity`. Rail shape, slope, powered-rail boost, collision, and slowdown remain vanilla.
- `AbstractMinecart.getBehavior()` is the authority. If a world has `OldMinecartBehavior`, fail closed with an exact refusal; do not emulate it with velocity kicks or teleports.
- All multi-tick work uses `TaskRunner`: validate, begin on the server thread, advance from `CobbieEntity.driveStep`, return one terminal `ActionOutcome`, require `ActionEvidence.World`, and reset on interruption, target loss, death, dimension change, or timeout.
- Controllers do not call `TaskRunner` and do not construct `ActionOutcome`. `CobbieEntity` alone converts controller observations into outcomes.
- No static registry, thread-local command state, client entrypoint, or persistent controller field is allowed. Command state belongs to one `CobbieEntity` and is discarded on reload.
- Shared `CobbieEntity.java`, `fabric.mod.json`, `ActionVocabulary.java`, `CobbieConfig.java`, and `ActionParser.java` edits are integrator-only. Subagent implementers stop before those files and return exact hunks; the main thread applies and commits them serially.
- Preserve existing `BOARD` passenger behavior. Add explicit `drive`, `stop-vehicle`, and `dismount` actions; a non-vehicle action still gets Cobbie off a craft so he cannot become stuck.
- Every successful vehicle action must re-read the vehicle/body state and produce `ActionEvidence.World`; an API return value alone is not success.
- Tests must cover mount, self-driven movement, stop, turn, curved-rail motion, dismount, player-driven isolation, interruption, target removal, world change, and death.
- Keep the known brain-gated `CobbieSmokeTest` and `CobbieChatTest` exception narrow: they may fail only when no brain is configured. Any new failure blocks completion.

## Verified Vanilla API Baseline

Verified on 2026-11-28 with Java 25 `javap` against:

`C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar`

SHA-256: `eae4932ace105bfe555f0ccea143f4ad4e683d41adba7f65ae65decd3c3cd38b`.

| API | Verified 26.3 fact | Plan consequence |
|---|---|---|
| `net.minecraft.world.entity.vehicle.boat.AbstractBoat` | Public `setInput(boolean,boolean,boolean,boolean)`; private `controlBoat()` | Public input storage is insufficient; an invoker is required. |
| `AbstractBoat.tick()` | Calls `controlBoat()` only under `level().isClientSide()`; authoritative branch calls `floatBoat()` then `move(SELF, delta)`; non-authoritative branch writes `Vec3.ZERO` | Invoke `controlBoat()` immediately after `floatBoat()` and before `move`, only for a Cobbie-first boat on a `ServerLevel`. |
| `AbstractBoat.getControllingPassenger()` | Returns a first-passenger `Player`; otherwise falls through to the vehicle default, which is `null` | A Cobbie-first boat is server-authoritative, but vanilla never calls its client control step on the server. |
| `net.minecraft.world.entity.vehicle.minecart.AbstractMinecart` | Public `MinecartBehavior getBehavior()` | Resolve behavior through the cart, never through a guessed concrete field. |
| `AbstractMinecart` constructor | Chooses `NewMinecartBehavior` only when `FeatureFlags.MINECART_IMPROVEMENTS` is enabled; otherwise `OldMinecartBehavior` | Vehicle tests explicitly enable the flag and assert the behavior type. |
| `net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior` | Private `calculatePlayerInputSpeed(Vec3)` returns unchanged speed unless first passenger is `ServerPlayer` | A cancellable HEAD injection supplies Cobbie's world-space intent and otherwise leaves vanilla untouched. |
| `NewMinecartBehavior.calculatePlayerInputSpeed` | Normalizes `ServerPlayer.getLastClientMoveIntent()` and, below horizontal speed squared `0.01`, adds a normalized `0.001` nudge | Cobbie returns the same shape of world-space intent; the mixin does not invent acceleration. |
| `MinecartBehavior` | Public `getDeltaMovement()` and `setDeltaMovement(Vec3)` | Explicit stop may brake through the behavior API; rail motion remains vanilla. |
| `ServerPlayer` | Public `getLastClientInput()`, `setLastClientInput(Input)`, and `getLastClientMoveIntent()` | Player-driven regression uses real server player input. |
| `LivingEntity.stopRiding()` | Calls `Entity.stopRiding()` then server `dismountVehicle(vehicle)` | Dismount uses vanilla relocation and collision-safe placement, never a Cobbie teleport. |
| Sponge Mixin `0.17.4+mixin.0.8.7` | `MixinEnvironment.CompatibilityLevel.JAVA_25` exists | Mixin config uses `JAVA_25` and `defaultRequire: 1`. |

Re-run these read-only probes before implementation if the merged jar or Minecraft version changes:

```bash
"/c/Users/rishi/jdk25/bin/javap.exe" -p -cp "C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar" net.minecraft.world.entity.vehicle.boat.AbstractBoat
"/c/Users/rishi/jdk25/bin/javap.exe" -p -c -cp "C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar" net.minecraft.world.entity.vehicle.boat.AbstractBoat
"/c/Users/rishi/jdk25/bin/javap.exe" -p -cp "C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar" net.minecraft.world.entity.vehicle.minecart.AbstractMinecart net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior net.minecraft.world.entity.vehicle.minecart.MinecartBehavior
"/c/Users/rishi/jdk25/bin/javap.exe" -p -c -cp "C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar" net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior
"/c/Users/rishi/jdk25/bin/javap.exe" -p -cp "C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar" net.minecraft.server.level.ServerPlayer net.minecraft.world.entity.player.Input
```

## File Map

All paths are relative to the execution worktree root.

| File | Change | Responsibility |
|---|---|---|
| `src/main/java/com/rishi/cobbie/movement/VehicleController.java` | Create | Cobbie-owned command state, validation, steering math, braking, progress/stall detection, observations. |
| `src/main/java/com/rishi/cobbie/mixin/AbstractBoatInvoker.java` | Create | Expose private vanilla `controlBoat()` without reflection. |
| `src/main/java/com/rishi/cobbie/mixin/AbstractBoatMixin.java` | Create | Server-only post-`floatBoat` hook for a Cobbie-first boat. |
| `src/main/java/com/rishi/cobbie/mixin/NewMinecartBehaviorMixin.java` | Create | Server-only Cobbie intent substitution for the new minecart behavior. |
| `src/main/resources/cobbie.mixins.json` | Create | Register exactly the vehicle mixins with required injections. |
| `src/main/resources/fabric.mod.json` | Modify, serialized | Add the Cobbie mixin config; preserve existing entrypoints and dependencies. |
| `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java` | Modify, serialized | Own the controller; dispatch vehicle actions; advance/reset them; bridge mixin calls; dismount on death/world change. |
| `src/main/java/com/rishi/cobbie/action/ActionVocabulary.java` | Modify, serialized | Add `DRIVE`, `STOP_VEHICLE`, and `DISMOUNT` as world-proving actions. |
| `src/main/java/com/rishi/cobbie/config/CobbieConfig.java` | Modify, serialized | Permit the three vehicle verbs alongside `board`. |
| `src/main/java/com/rishi/cobbie/brain/ActionParser.java` | Modify, serialized | Require a non-empty vehicle kind for `drive`. |
| `src/test/java/com/rishi/cobbie/movement/VehicleControllerTest.java` | Create | Pure steering/input contract tests. |
| `src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java` | Modify | Prove aliases, position requirements, and world-evidence policy. |
| `src/test/java/com/rishi/cobbie/brain/ActionParserTest.java` | Modify | Prove `drive` target/coordinate validation. |
| `src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java` | Replace and extend | Real client/world proof for all vehicle behavior and isolation. |

`CobbieGameTests.java` already registers `new CobbieRideTest()` at line 32 and needs no edit. No new gametest entrypoint is needed.

---

### Task 0: Verify the Existing Isolated Baseline

**Files:**
- Modify: no source files.

**Interfaces:**
- Consumes: the approved worktree at `C:/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles`.
- Produces: a verified clean branch for Tasks 1-8.

- [ ] **Step 1: Verify branch, baseline, status, and toolchain**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles
git branch --show-current
git rev-parse --short HEAD
git status --short
JAVA_HOME=C:/Users/rishi/jdk25 /c/Users/rishi/jdk25/bin/java.exe -version
```

Expected: branch `parity/track-b-vehicles`, HEAD `1f14873`, no status output, and Java 25. The worktree already exists; do not create another. Do not run Gradle in this task.

---

### Task 1: Add the Cobbie-Owned Vehicle Controller

**Files:**
- Create: `src/main/java/com/rishi/cobbie/movement/VehicleController.java`
- Test: `src/test/java/com/rishi/cobbie/movement/VehicleControllerTest.java`

**Interfaces:**
- Consumes: `CobbieEntity`, `ServerLevel`, `AbstractBoat`, `AbstractMinecart`, `NewMinecartBehavior`, `MinecartBehavior`, `Vec3`, `Mth`.
- Produces:
  - `VehicleController(CobbieEntity cobbie)`
  - `Start start(Entity candidate, Vec3 destination)`
  - `Start startStop(Entity candidate)`
  - `Tick tick()`
  - `void reset()`
  - `boolean controls(Entity candidate)`
  - `boolean isActive()`
  - `BoatInput boatInput(AbstractBoat boat)`
  - `Vec3 minecartInput(AbstractMinecart cart)`
  - package-private `static BoatInput boatInput(Vec3 position, Vec3 destination, float yaw)`
  - package-private `static Vec3 minecartInput(Vec3 position, Vec3 destination)`
  - records `BoatInput`, `Start`, `StartStatus`, `Observation`, and `Tick`.

- [ ] **Step 1: Write the failing steering-contract test**

Create `src/test/java/com/rishi/cobbie/movement/VehicleControllerTest.java`:

```java
package com.rishi.cobbie.movement;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VehicleControllerTest {

    @Test
    void southHeadingPaddlesForwardWithoutTurning() {
        VehicleController.BoatInput input = VehicleController.boatInput(
                new Vec3(0.0, 64.0, 0.0), new Vec3(0.0, 64.0, 10.0), 0.0f);

        assertEquals(new VehicleController.BoatInput(false, false, true, false), input);
    }

    @Test
    void eastHeadingTurnsLeftBeforeApplyingForwardThrust() {
        VehicleController.BoatInput input = VehicleController.boatInput(
                new Vec3(0.0, 64.0, 0.0), new Vec3(10.0, 64.0, 0.0), 0.0f);

        assertEquals(new VehicleController.BoatInput(true, false, false, false), input);
    }

    @Test
    void westHeadingTurnsRightBeforeApplyingForwardThrust() {
        VehicleController.BoatInput input = VehicleController.boatInput(
                new Vec3(0.0, 64.0, 0.0), new Vec3(-10.0, 64.0, 0.0), 0.0f);

        assertEquals(new VehicleController.BoatInput(false, true, false, false), input);
    }

    @Test
    void minecartIntentIsNormalizedWorldSpaceNotLocalForward() {
        Vec3 input = VehicleController.minecartInput(
                new Vec3(2.0, 64.0, 3.0), new Vec3(12.0, 64.0, 3.0));

        assertEquals(new Vec3(1.0, 0.0, 0.0), input);
    }

    @Test
    void coincidentMinecartTargetDoesNotInventANudge() {
        Vec3 at = new Vec3(2.0, 64.0, 3.0);

        assertEquals(Vec3.ZERO, VehicleController.minecartInput(at, at));
    }
}
```

- [ ] **Step 2: Run the test and verify the expected red**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests 'com.rishi.cobbie.movement.VehicleControllerTest'
```

Expected: `BUILD FAILED` during test compilation with `cannot find symbol` for `VehicleController` and `VehicleController.BoatInput`. No test may be reported as passed.

- [ ] **Step 3: Implement the minimal complete controller**

Create `src/main/java/com/rishi/cobbie/movement/VehicleController.java`:

```java
package com.rishi.cobbie.movement;

import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.phys.Vec3;

import java.util.Objects;
import java.util.UUID;

/** Server-side command state for the one vehicle Cobbie is driving. */
public final class VehicleController {

    public record BoatInput(boolean left, boolean right, boolean up, boolean down) {
        public static BoatInput none() {
            return new BoatInput(false, false, false, false);
        }
    }

    public enum StartStatus { STARTED, ALREADY_THERE, REFUSED }

    public record Start(StartStatus status, String message) {}

    public record Observation(UUID vehicleId, Vec3 position, Vec3 velocity,
                              float yaw, double distanceToTarget) {}

    public record Tick(boolean settled, String failure, Observation observation) {}

    private static final double ARRIVE_BLOCKS = 1.5;
    private static final double STOP_SPEED = 0.01;
    private static final double TURN_DEADBAND_DEGREES = 6.0;
    private static final double FORWARD_TURN_LIMIT_DEGREES = 75.0;
    private static final double PROGRESS_EPSILON = 0.05;
    private static final int STALL_TICKS = 200;

    private final CobbieEntity cobbie;
    private Entity vehicle;
    private Vec3 destination;
    private boolean braking;
    private int lastProgressTick;
    private double bestDistance = Double.MAX_VALUE;

    public VehicleController(CobbieEntity cobbie) {
        this.cobbie = Objects.requireNonNull(cobbie, "cobbie");
    }

    public Start start(Entity candidate, Vec3 target) {
        if (target == null || !Double.isFinite(target.x) || !Double.isFinite(target.y)
                || !Double.isFinite(target.z)) {
            return refused("that destination is not a real place");
        }
        String refusal = validate(candidate);
        if (refusal != null) return refused(refusal);

        double distance = horizontalDistance(candidate.position(), target);
        if (distance <= ARRIVE_BLOCKS
                && candidate.getDeltaMovement().horizontalDistance() <= STOP_SPEED) {
            return new Start(StartStatus.ALREADY_THERE, "already there and stopped");
        }

        reset();
        vehicle = candidate;
        destination = new Vec3(target.x, target.y, target.z);
        braking = false;
        bestDistance = distance;
        lastProgressTick = cobbie.tickCount;
        return new Start(StartStatus.STARTED, "driving");
    }

    public Start startStop(Entity candidate) {
        String refusal = validate(candidate);
        if (refusal != null) return refused(refusal);

        reset();
        vehicle = candidate;
        destination = null;
        braking = true;
        bestDistance = 0.0;
        lastProgressTick = cobbie.tickCount;
        return new Start(StartStatus.STARTED, "stopping");
    }

    public Tick tick() {
        if (vehicle == null) {
            return new Tick(true, "I lost track of the vehicle", null);
        }

        String refusal = validate(vehicle);
        if (refusal != null) {
            Observation seen = observe(0.0);
            reset();
            return new Tick(true, refusal, seen);
        }

        if (braking) {
            brakeNow();
            Observation stopped = observe(0.0);
            if (stopped.velocity().horizontalDistance() <= STOP_SPEED) {
                reset();
                return new Tick(true, null, stopped);
            }
            return new Tick(false, null, stopped);
        }

        if (destination == null) {
            Observation seen = observe(0.0);
            reset();
            return new Tick(true, "I lost track of where I was driving", seen);
        }

        double distance = horizontalDistance(vehicle.position(), destination);
        if (distance < bestDistance - PROGRESS_EPSILON) {
            bestDistance = distance;
            lastProgressTick = cobbie.tickCount;
        }

        if (cobbie.tickCount - lastProgressTick > STALL_TICKS) {
            Observation seen = observe(distance);
            reset();
            return new Tick(true, "the vehicle stopped making progress", seen);
        }

        if (distance <= ARRIVE_BLOCKS) {
            destination = null;
            braking = true;
            brakeNow();
            return new Tick(false, null, observe(0.0));
        }

        return new Tick(false, null, observe(distance));
    }

    public void reset() {
        Entity old = vehicle;
        vehicle = null;
        destination = null;
        braking = false;
        bestDistance = Double.MAX_VALUE;

        if (old instanceof AbstractBoat boat && boat.getFirstPassenger() == cobbie) {
            boat.setInput(BoatInput.none().left(), BoatInput.none().right(),
                    BoatInput.none().up(), BoatInput.none().down());
            boat.setPaddleState(false, false);
            Vec3 motion = boat.getDeltaMovement();
            boat.setDeltaMovement(0.0, motion.y, 0.0);
        } else if (old instanceof AbstractMinecart cart && cart.getFirstPassenger() == cobbie) {
            cart.getBehavior().setDeltaMovement(Vec3.ZERO);
        }
    }

    public boolean controls(Entity candidate) {
        return candidate != null && candidate == vehicle
                && cobbie.level() instanceof ServerLevel
                && candidate.getFirstPassenger() == cobbie;
    }

    public boolean isActive() {
        return vehicle != null;
    }

    public BoatInput boatInput(AbstractBoat boat) {
        if (!controls(boat) || braking || destination == null) return BoatInput.none();
        return boatInput(boat.position(), destination, boat.getYRot());
    }

    public Vec3 minecartInput(AbstractMinecart cart) {
        if (!controls(cart) || braking || destination == null) return Vec3.ZERO;
        return minecartInput(cart.position(), destination);
    }

    static BoatInput boatInput(Vec3 position, Vec3 destination, float yaw) {
        Vec3 delta = destination.subtract(position);
        if (delta.horizontalDistance() <= ARRIVE_BLOCKS) return BoatInput.none();

        double desiredYaw = Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0;
        double error = Mth.wrapDegrees((float) (desiredYaw - yaw));
        boolean left = error < -TURN_DEADBAND_DEGREES;
        boolean right = error > TURN_DEADBAND_DEGREES;
        boolean up = Math.abs(error) < FORWARD_TURN_LIMIT_DEGREES;
        return new BoatInput(left, right, up, false);
    }

    static Vec3 minecartInput(Vec3 position, Vec3 destination) {
        Vec3 delta = destination.subtract(position).horizontal();
        return delta.lengthSqr() < 1.0E-9 ? Vec3.ZERO : delta.normalize();
    }

    private String validate(Entity candidate) {
        if (!(cobbie.level() instanceof ServerLevel)) return "no server world";
        if (!(candidate instanceof AbstractBoat) && !(candidate instanceof AbstractMinecart)) {
            return "that is not a boat or minecart";
        }
        if (candidate.level() != cobbie.level()) return "that vehicle is in another world";
        if (!candidate.isAlive() || candidate.isRemoved()) return "that vehicle is not here any more";
        if (candidate.getFirstPassenger() != cobbie) return "I am not in the driving seat";
        if (candidate instanceof AbstractMinecart cart
                && !(cart.getBehavior() instanceof NewMinecartBehavior)) {
            return "this world uses legacy minecart movement, so I cannot steer it";
        }
        return null;
    }

    private void brakeNow() {
        if (vehicle instanceof AbstractBoat boat && boat.getFirstPassenger() == cobbie) {
            boat.setInput(BoatInput.none().left(), BoatInput.none().right(),
                    BoatInput.none().up(), BoatInput.none().down());
            boat.setPaddleState(false, false);
            Vec3 motion = boat.getDeltaMovement();
            boat.setDeltaMovement(0.0, motion.y, 0.0);
        } else if (vehicle instanceof AbstractMinecart cart && cart.getFirstPassenger() == cobbie) {
            cart.getBehavior().setDeltaMovement(Vec3.ZERO);
        }
    }

    private Observation observe(double distance) {
        return new Observation(vehicle.getUUID(), vehicle.position(), vehicle.getDeltaMovement(),
                vehicle.getYRot(), distance);
    }

    private static Start refused(String message) {
        return new Start(StartStatus.REFUSED, message);
    }

    private static double horizontalDistance(Vec3 first, Vec3 second) {
        return Math.hypot(first.x - second.x, first.z - second.z);
    }
}
```

- [ ] **Step 4: Run the steering-contract test and verify green**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests 'com.rishi.cobbie.movement.VehicleControllerTest'
```

Expected: `BUILD SUCCESSFUL`; five tests, zero failures, zero errors.

- [ ] **Step 5: Commit the controller**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && git add src/main/java/com/rishi/cobbie/movement/VehicleController.java src/test/java/com/rishi/cobbie/movement/VehicleControllerTest.java && git commit -m "feat: add server vehicle control policy"
```

Expected: one new commit containing only the controller and its unit test.

---

### Task 2: Expose Vehicle Actions Through the Existing Contract

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/action/ActionVocabulary.java`
- Modify: `src/main/java/com/rishi/cobbie/config/CobbieConfig.java`
- Modify: `src/main/java/com/rishi/cobbie/brain/ActionParser.java`
- Test: `src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java`
- Test: `src/test/java/com/rishi/cobbie/brain/ActionParserTest.java`

**Interfaces:**
- Consumes: existing `ActionIntent`, `ActionVocabulary`, parser, and permission gates.
- Produces:
  - `ActionVocabulary.DRIVE = "drive"`
  - `ActionVocabulary.STOP_VEHICLE = "stop-vehicle"`
  - `ActionVocabulary.DISMOUNT = "dismount"`
  - `drive` requires `x,y,z` and a non-empty `target` containing `boat`/`minecart` (or a recognized synonym).
  - all three verbs prove world state and are permitted alongside `board`.

- [ ] **Step 1: Add failing vocabulary and parser tests**

Append these methods to `ActionVocabularyTest.java` immediately before its final closing brace:

```java
	@Test
	void vehicleVerbsAreFirstClassWorldActions() {
		assertEquals(ActionVocabulary.DRIVE, ActionVocabulary.normalise("steer"));
		assertEquals(ActionVocabulary.STOP_VEHICLE, ActionVocabulary.normalise("brake"));
		assertEquals(ActionVocabulary.DISMOUNT, ActionVocabulary.normalise("get-off"));
		assertTrue(ActionVocabulary.needsPosition(ActionVocabulary.DRIVE));
		assertFalse(ActionVocabulary.needsPosition(ActionVocabulary.STOP_VEHICLE));
		assertFalse(ActionVocabulary.needsPosition(ActionVocabulary.DISMOUNT));
		assertTrue(ActionVocabulary.provesWorld(ActionVocabulary.DRIVE));
		assertTrue(ActionVocabulary.provesWorld(ActionVocabulary.STOP_VEHICLE));
		assertTrue(ActionVocabulary.provesWorld(ActionVocabulary.DISMOUNT));
	}
```

Append these methods to `ActionParserTest.java` immediately before its final closing brace:

```java
	@Test
	void driveNeedsAVehicleKindAndDestination() {
		ActionPlan missingKind = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"drive\",\"target\":\"\",\"x\":10,\"y\":64,\"z\":12}]}");

		assertTrue(missingKind.problems().stream().anyMatch(p -> p.contains("non-empty")),
				missingKind.problems().toString());
		assertFalse(missingKind.actions().stream()
				.anyMatch(a -> a.action().equals(ActionVocabulary.DRIVE)));

		ActionPlan missingPlace = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"drive\",\"target\":\"boat\"}]}");

		assertTrue(missingPlace.problems().stream().anyMatch(p -> p.contains("missing coordinate")),
				missingPlace.problems().toString());
		assertFalse(missingPlace.actions().stream()
				.anyMatch(a -> a.action().equals(ActionVocabulary.DRIVE)));
	}

	@Test
	void driveAliasesReachTheVehicleControllerContract() {
		ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
				+ "{\"action\":\"pilot\",\"target\":\"minecart\",\"x\":10,\"y\":64,\"z\":12}]}");

		assertEquals(1, plan.actions().size());
		assertEquals(ActionVocabulary.DRIVE, plan.actions().get(0).action());
		assertEquals("minecart", plan.actions().get(0).target());
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
	}
```

- [ ] **Step 2: Run the tests and verify the expected red**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests 'com.rishi.cobbie.action.ActionVocabularyTest' --tests 'com.rishi.cobbie.brain.ActionParserTest'
```

Expected: `BUILD FAILED` during test compilation because `DRIVE`, `STOP_VEHICLE`, and `DISMOUNT` do not exist yet.

- [ ] **Step 3: Add the vocabulary constants and policy**

In `ActionVocabulary.java`, add these constants immediately after `BOARD`:

```java
	public static final String DRIVE = "drive";
	public static final String STOP_VEHICLE = "stop-vehicle";
	public static final String DISMOUNT = "dismount";
```

Replace the `ALLOWED` list with:

```java
	private static final Set<String> ALLOWED = new LinkedHashSet<>(List.of(
			ANSWER, CHAT, FOLLOW, STAY, WAVE, WALK_TO, MINE, PLACE, WRITE, ATTACK, COLLECT, EXPLORE, LIGHT, GIVE, DROP, EQUIP, CRAFT, SMELT, TAKE, PUT, USE, REPAIR, DYE, ENCHANT, ANVIL, BOARD, DRIVE, STOP_VEHICLE, DISMOUNT, BREW, SMITH, GRIND, WEAVE, MAP, FARM, BREED, TRADE, REMEMBER, LOOKUP, WAIT));
```

Replace `NEEDS_POSITION` with:

```java
	private static final Set<String> NEEDS_POSITION = Set.of(WALK_TO, MINE, PLACE, WRITE, LIGHT, TAKE, PUT, SMELT, DRIVE);
```

Replace `WORLD_CHANGING` with:

```java
	private static final Set<String> WORLD_CHANGING =
			Set.of(MINE, PLACE, WRITE, ATTACK, COLLECT, LIGHT, GIVE, DROP, EQUIP, CRAFT, SMELT, TAKE, PUT, USE,
					REPAIR, DYE, ENCHANT, ANVIL, DRIVE, STOP_VEHICLE, DISMOUNT, BREW, SMITH, GRIND, WEAVE, MAP, FARM, BREED, TRADE);
```

Add these aliases immediately after the existing `BOARD` alias case:

```java
			case "drive", "pilot", "steer" -> DRIVE;
			case "stop-vehicle", "stop-driving", "brake" -> STOP_VEHICLE;
			case "dismount", "get-off", "leave-vehicle", "exit-vehicle" -> DISMOUNT;
```

Replace the `BOARD` description branch in `describe()` with:

```java
			else if (BOARD.equals(verb)) sb.append(" (target = boat|minecart; rides as a passenger)");
			else if (DRIVE.equals(verb)) sb.append(" (needs x,y,z; target = boat|minecart; drives there and stops)");
			else if (STOP_VEHICLE.equals(verb)) sb.append(" (brakes the boat or minecart you are in)");
			else if (DISMOUNT.equals(verb)) sb.append(" (gets out of the current boat or minecart)");
```

- [ ] **Step 4: Require a drive target and permit the verbs**

In `ActionParser.java`, extend the target-required condition to:

```java
		if ((verb.equals(ActionVocabulary.PLACE) || verb.equals(ActionVocabulary.ATTACK)
				|| verb.equals(ActionVocabulary.CHAT) || verb.equals(ActionVocabulary.CRAFT)
				|| verb.equals(ActionVocabulary.DRIVE))
				&& target.isBlank()) {
			problems.add("action #" + index + " (" + verb + ") needs a non-empty \"target\"");
			return null;
		}
```

In `CobbieConfig.java`, replace the always-permitted action case with:

```java
			case "board", "drive", "stop-vehicle", "dismount", "follow", "stay", "wave", "chat",
					"answer", "wait", "walk-to", "give", "drop", "equip", "remember", "lookup" -> true;
```

- [ ] **Step 5: Run the focused tests and verify green**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests 'com.rishi.cobbie.action.ActionVocabularyTest' --tests 'com.rishi.cobbie.brain.ActionParserTest' --tests 'com.rishi.cobbie.movement.VehicleControllerTest'
```

Expected: `BUILD SUCCESSFUL`; all vocabulary, parser, and controller tests pass.

- [ ] **Step 6: Commit the action contract**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && git add src/main/java/com/rishi/cobbie/action/ActionVocabulary.java src/main/java/com/rishi/cobbie/config/CobbieConfig.java src/main/java/com/rishi/cobbie/brain/ActionParser.java src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java src/test/java/com/rishi/cobbie/brain/ActionParserTest.java && git commit -m "feat: expose vehicle action vocabulary"
```

Expected: one commit containing only the action contract and its tests. This is a serialized shared-file integration point; no other track may edit these files concurrently.

---

### Task 3: Make Cobbie-Driven Boats Move on the Server

**Files:**
- Replace: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java`
- Create: `src/main/java/com/rishi/cobbie/mixin/AbstractBoatInvoker.java`
- Create: `src/main/java/com/rishi/cobbie/mixin/AbstractBoatMixin.java`
- Create: `src/main/resources/cobbie.mixins.json`
- Modify: `src/main/resources/fabric.mod.json`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java`

**Interfaces:**
- Consumes: Task 1 `VehicleController`; Task 2 `DRIVE` and `DISMOUNT`; existing `BOARD`, `TaskRunner`, and `CobbieTestSupport`.
- Produces:
  - `AbstractBoatInvoker.cobbie$invokeControlBoat()`
  - `CobbieEntity.cobbie$controlsBoat(AbstractBoat)`
  - `CobbieEntity.cobbie$boatInput(AbstractBoat)`
  - `CobbieEntity.planById(long)`
  - server-authoritative boat `drive` and vanilla `dismount`
  - a `CobbieRideTest` fixture that never moves a boarded vehicle by test-side positioning.

- [ ] **Step 1: Replace the ride test with a real boat-driving red test**

Replace `src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java` with:

```java
package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Real vehicle proof: Cobbie drives and stops through vanilla vehicle behavior. */
public final class CobbieRideTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        boatMountMoveDismount(context);
    }

    private void boatMountMoveDismount(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture fixture = spawnBoat(server);

            offer(server, "get in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            assertMounted(server, fixture.boat());

            Vec3 before = position(server, fixture.boat());
            BlockPos destination = fixture.anchor().offset(6, 0, 0);
            offer(server, "drive east across the water", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", destination.getX(), destination.getY(),
                    destination.getZ(), ""));
            Vec3 after = position(server, fixture.boat());

            if (horizontalDistance(before, after) < 4.0) {
                throw new AssertionError("Cobbie asked the boat to drive but it moved only "
                        + horizontalDistance(before, after) + " blocks: " + before + " -> " + after);
            }
            assertMounted(server, fixture.boat());

            offer(server, "get out of the boat",
                    new ActionIntent(ActionVocabulary.DISMOUNT, "boat", 0, 0, 0, ""));
            assertDismounted(server, fixture.boat());

            System.out.println("[gametest] boat ok: mounted, self-drove "
                    + String.format("%.1f", horizontalDistance(before, after))
                    + " blocks, and dismounted through vanilla placement");
        }
    }

    private record BoatFixture(Entity boat, BlockPos anchor) {}

    private static TestSingleplayerContext createVehicleWorld(ClientGameTestContext context) {
        return context.worldBuilder()
                .setUseConsistentSettings(true)
                .adjustSettings(state -> {
                    state.getNormalPresetList().stream()
                            .filter(e -> e.preset().unwrapKey().map(WorldPresets.FLAT::equals).orElse(false))
                            .findFirst()
                            .ifPresent(state::setWorldType);
                    state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
                    state.setDifficulty(Difficulty.PEACEFUL);
                    state.setAllowCommands(true);

                    WorldCreationContext settings = state.getSettings();
                    state.setSettings(new WorldCreationContext(
                            settings.options(),
                            settings.selectedDimensions(),
                            settings.worldgenRegistries(),
                            settings.dataPackResources(),
                            settings.dataConfiguration().expandFeatures(
                                    FeatureFlagSet.of(FeatureFlags.MINECART_IMPROVEMENTS)),
                            settings.initialWorldCreationOptions()));
                })
                .create();
    }

    private static BoatFixture spawnBoat(TestServerContext server) {
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            BlockPos owner = CobbieTestSupport.owner(s).blockPosition();
            int y = owner.getY() - 1;
            CobbieTestSupport.command(s, "fill " + (owner.getX() + 2) + " " + y + " "
                    + (owner.getZ() + 2) + " " + (owner.getX() + 20) + " " + y + " "
                    + (owner.getZ() + 20) + " minecraft:water");

            Entity boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
            if (boat == null) throw new AssertionError("The world refused to create an oak boat");
            boat.setPos(owner.getX() + 4.5, owner.getY(), owner.getZ() + 4.5);
            if (!level.addFreshEntity(boat)) throw new AssertionError("The world refused the boat fixture");
            return new BoatFixture(boat, boat.blockPosition());
        });
    }

    private static void offer(TestServerContext server, String request, ActionIntent intent) {
        long planId = startPlan(server, request, intent, false);
        awaitPlan(server, planId, 1200);
        assertPlanCompleted(server, planId);
    }

    private static long startPlan(TestServerContext server, String request,
                                  ActionIntent intent, boolean urgent) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            String refusal = urgent
                    ? cobbie.offerUrgentPlan(request, List.of(intent))
                    : cobbie.offerPlan(request, List.of(intent));
            if (refusal != null) throw new AssertionError("Vehicle plan refused: " + refusal);
            return cobbie.latestPlanId();
        });
    }

    private static void awaitPlan(TestServerContext server, long planId, int ticks) {
        try {
            server.waitFor(s -> {
                var plan = CobbieTestSupport.cobbie(s).orElseThrow().planById(planId);
                return plan != null && plan.isFinished();
            }, ticks);
        } catch (Throwable failure) {
            String state = server.computeOnServer(s -> {
                var plan = CobbieTestSupport.cobbie(s).orElseThrow().planById(planId);
                return plan == null ? "missing plan" : plan.status() + ": " + plan.report();
            });
            throw new AssertionError("Vehicle plan " + planId + " did not settle: " + state, failure);
        }
    }

    private static void assertPlanCompleted(TestServerContext server, long planId) {
        String state = server.computeOnServer(s -> {
            var plan = CobbieTestSupport.cobbie(s).orElseThrow().planById(planId);
            return plan == null ? "missing plan" : plan.status() + ": " + plan.report();
        });
        if (!state.startsWith("COMPLETED")) {
            throw new AssertionError("Vehicle plan did not complete: " + state);
        }
    }

    private static void assertMounted(TestServerContext server, Entity vehicle) {
        boolean mounted = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Entity craft = s.overworld().getEntity(vehicle.getUUID());
            return craft != null && cobbie.getVehicle() == craft
                    && craft.getFirstPassenger() == cobbie
                    && craft.getPassengers().contains(cobbie);
        });
        if (!mounted) throw new AssertionError("Cobbie is not the first passenger of " + vehicle);
    }

    private static void assertDismounted(TestServerContext server, Entity vehicle) {
        boolean dismounted = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Entity craft = s.overworld().getEntity(vehicle.getUUID());
            return cobbie.getVehicle() == null && craft != null
                    && !craft.getPassengers().contains(cobbie)
                    && cobbie.position().distanceTo(craft.position()) <= 4.0;
        });
        if (!dismounted) throw new AssertionError("Dismount did not leave Cobbie safely on foot");
    }

    private static Vec3 position(TestServerContext server, Entity vehicle) {
        Vec3 found = server.computeOnServer(s -> {
            Entity current = s.overworld().getEntity(vehicle.getUUID());
            return current == null ? null : current.position();
        });
        if (found == null) throw new AssertionError("The vehicle fixture disappeared");
        return found;
    }

    private static double horizontalDistance(Vec3 first, Vec3 second) {
        return Math.hypot(first.x - second.x, first.z - second.z);
    }
}
```

- [ ] **Step 2: Run the boat test and verify the expected red**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: `BUILD FAILED` during gametest compilation with `cannot find symbol` for `CobbieEntity.planById(long)`. This is the intentional red: the test cannot inspect the exact vehicle plan until Task 3 adds the read-only bridge. The old test's exact calls `craft.setPos(craft.getX() + 2.0, craft.getY(), craft.getZ())` and `craft.setDeltaMovement(0.4, 0.0, 0.0)` must be absent from the replacement.

- [ ] **Step 3: Add the boat invoker and server tick hook**

Create `src/main/java/com/rishi/cobbie/mixin/AbstractBoatInvoker.java`:

```java
package com.rishi.cobbie.mixin;

import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractBoat.class)
public interface AbstractBoatInvoker {
    @Invoker("controlBoat")
    void cobbie$invokeControlBoat();
}
```

Create `src/main/java/com/rishi/cobbie/mixin/AbstractBoatMixin.java`:

```java
package com.rishi.cobbie.mixin;

import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.movement.VehicleController;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractBoat.class)
public abstract class AbstractBoatMixin {

    @Inject(method = "tick", at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/vehicle/boat/AbstractBoat;floatBoat()V",
            shift = At.Shift.AFTER))
    private void cobbie$controlOnServer(CallbackInfo callback) {
        AbstractBoat boat = (AbstractBoat) (Object) this;
        if (!(boat.level() instanceof ServerLevel)) return;
        if (!(boat.getFirstPassenger() instanceof CobbieEntity cobbie)) return;
        if (!cobbie.cobbie$controlsBoat(boat)) return;

        VehicleController.BoatInput input = cobbie.cobbie$boatInput(boat);
        boat.setInput(input.left(), input.right(), input.up(), input.down());
        ((AbstractBoatInvoker) boat).cobbie$invokeControlBoat();
    }
}
```

Create `src/main/resources/cobbie.mixins.json`:

```json
{
  "required": true,
  "minVersion": "0.8.7",
  "package": "com.rishi.cobbie.mixin",
  "compatibilityLevel": "JAVA_25",
  "mixins": [
    "AbstractBoatInvoker",
    "AbstractBoatMixin"
  ],
  "injectors": {
    "defaultRequire": 1
  }
}
```

In `src/main/resources/fabric.mod.json`, insert the mixin declaration between `entrypoints` and `depends`:

```json
  "mixins": [
    "cobbie.mixins.json"
  ],
```

- [ ] **Step 4: Integrate the controller into CobbieEntity**

Add the import beside the other `com.rishi.cobbie` imports:

```java
import com.rishi.cobbie.movement.VehicleController;
```

Add the deadline constant beside `STEP_DEADLINE_TICKS`:

```java
	private static final int VEHICLE_STEP_TICKS = 1200;
```

Add the field beside `tasks`:

```java
	private final VehicleController vehicleController;
```

Initialize it in the constructor immediately after `this.tasks.setListener(this);`:

```java
		this.vehicleController = new VehicleController(this);
```

Replace the passenger auto-dismount guard at the start of `begin` with:

```java
		// Vehicle verbs keep their seat. Every other verb gets him off a craft so a companion cannot
		// become stuck in water; stop-vehicle joins this set in Task 4.
		if (this.isPassenger() && !ActionVocabulary.BOARD.equals(verb)
				&& !ActionVocabulary.DRIVE.equals(verb)
				&& !ActionVocabulary.DISMOUNT.equals(verb)) {
			vehicleController.reset();
			this.stopRiding();
		}
```

Add the dispatch cases beside `BOARD`:

```java
			case ActionVocabulary.DRIVE -> startDrive(intent);
			case ActionVocabulary.DISMOUNT -> dismountCraft(intent);
```

Add reset at the start of `interrupt()`:

```java
		vehicleController.reset();
```

Add the multi-tick route before the existing attack/craft routes in `driveStep`:

```java
		if (ActionVocabulary.DRIVE.equals(verb)) return vehicleTick();
```

Add these cases to `checkStep` before its `default`:

```java
			case ActionVocabulary.DRIVE -> {
				Entity craft = getVehicle();
				if (!(craft instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat)
						&& !(craft instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart)) {
					yield StepCheck.broken("I am not riding a boat or minecart any more");
				}
				if (craft.getFirstPassenger() != this) {
					yield StepCheck.broken("I am no longer in the driving seat");
				}
				BlockPos destination = new BlockPos(intent.x(), intent.y(), intent.z());
				if (!level().isLoaded(destination)) {
					yield StepCheck.unknown("the place I was driving to is not loaded");
				}
				yield StepCheck.ready();
			}
			case ActionVocabulary.DISMOUNT -> this.isPassenger()
					? StepCheck.ready()
					: StepCheck.satisfied("I am already on foot");
```

Add `DRIVE` to `statusWord`:

```java
				case ActionVocabulary.DRIVE -> "driving";
```

Replace `boardCraft` and `nearestCraft` with the following block, preserving `nearestCraft`'s existing search behavior:

```java
	/** Mount an empty nearby boat or minecart as a passenger. Driving is a separate action. */
	private ActionOutcome boardCraft(ActionIntent intent) {
		if (this.isPassenger()) {
			Entity riding = this.getVehicle();
			return ActionOutcome.ok(ActionVocabulary.BOARD,
					"already in " + (riding == null ? "something" : riding.getName().getString()),
					ActionEvidence.world("i am one of the passengers of what i am riding"));
		}
		Entity craft = nearestCraft(intent.target());
		if (craft == null) {
			return ActionOutcome.fail(ActionVocabulary.BOARD,
					"there is no boat or minecart near me to get into");
		}
		vehicleController.reset();
		if (!this.startRiding(craft, true, true)) {
			return ActionOutcome.fail(ActionVocabulary.BOARD,
					"the " + craft.getName().getString() + " would not take me");
		}
		if (!craft.getPassengers().contains(this)) {
			return ActionOutcome.fail(ActionVocabulary.BOARD,
					"I got in but the " + craft.getName().getString() + " is not carrying me");
		}
		return ActionOutcome.ok(ActionVocabulary.BOARD, "in the " + craft.getName().getString(),
				ActionEvidence.world("i am one of the passengers of the " + craft.getName().getString()));
	}

	private ActionOutcome startDrive(ActionIntent intent) {
		Entity craft = getVehicle();
		if (!(craft instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat)
				&& !(craft instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart)) {
			return ActionOutcome.fail(ActionVocabulary.DRIVE, "I am not riding a boat or minecart");
		}
		String wanted = intent.target() == null ? "" : intent.target().toLowerCase(Locale.ROOT);
		if (!wanted.contains("boat") && !wanted.contains("raft") && !wanted.contains("cart")) {
			return ActionOutcome.fail(ActionVocabulary.DRIVE, "name a boat or minecart to drive");
		}
		if (wanted.contains("boat") && !(craft instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat)) {
			return ActionOutcome.fail(ActionVocabulary.DRIVE, "that is not the boat I was asked to drive");
		}
		if ((wanted.contains("cart")) && !(craft instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart)) {
			return ActionOutcome.fail(ActionVocabulary.DRIVE, "that is not the minecart I was asked to drive");
		}

		Vec3 destination = new Vec3(intent.x() + 0.5, intent.y(), intent.z() + 0.5);
		VehicleController.Start started = vehicleController.start(craft, destination);
		if (started.status() == VehicleController.StartStatus.REFUSED) {
			return ActionOutcome.fail(ActionVocabulary.DRIVE, started.message());
		}
		String name = craft.getName().getString();
		if (started.status() == VehicleController.StartStatus.ALREADY_THERE) {
			return ActionOutcome.ok(ActionVocabulary.DRIVE, "already at the destination and stopped",
					ActionEvidence.world("the " + name + " is at " + craft.position()
							+ " and its horizontal speed is " + craft.getDeltaMovement().horizontalDistance()));
		}

		active = intent;
		activeDeadlineTick = this.tickCount + VEHICLE_STEP_TICKS;
		getNavigation().stop();
		return null;
	}

	private ActionOutcome dismountCraft(ActionIntent intent) {
		Entity craft = getVehicle();
		if (craft == null) {
			return ActionOutcome.ok(ActionVocabulary.DISMOUNT, "already on foot",
					ActionEvidence.world("i am not riding a vehicle"));
		}
		vehicleController.reset();
		this.stopRiding();
		if (this.isPassenger() || craft.getPassengers().contains(this)) {
			return ActionOutcome.fail(ActionVocabulary.DISMOUNT, "the vehicle did not let me out");
		}
		return ActionOutcome.ok(ActionVocabulary.DISMOUNT, "out of the " + craft.getName().getString(),
				ActionEvidence.world("i am on foot at " + this.position() + ", "
						+ this.position().distanceTo(craft.position()) + " block(s) from the "
						+ craft.getName().getString()));
	}

	private ActionOutcome vehicleTick() {
		String verb = active.action();
		VehicleController.Tick result = vehicleController.tick();
		if (!result.settled()) return null;
		clearActive();

		if (result.failure() != null) {
			Entity craft = getVehicle();
			if (craft != null && craft.isRemoved()) this.stopRiding();
			return ActionOutcome.fail(verb, result.failure());
		}
		VehicleController.Observation seen = result.observation();
		if (seen == null) {
			return ActionOutcome.fail(verb, "the vehicle moved without an observation");
		}
		Entity craft = getVehicle();
		String name = craft == null ? "vehicle" : craft.getName().getString();
		String summary = String.format(Locale.ROOT,
				"the %s is at %.2f, %.2f, %.2f and moving %.3f block(s) per tick",
				name, seen.position().x, seen.position().y, seen.position().z,
				seen.velocity().horizontalDistance());
		return ActionOutcome.ok(verb, "drove and stopped the " + name,
				ActionEvidence.world(summary));
	}

	public boolean cobbie$controlsBoat(net.minecraft.world.entity.vehicle.boat.AbstractBoat boat) {
		return vehicleController.controls(boat);
	}

	public VehicleController.BoatInput cobbie$boatInput(
			net.minecraft.world.entity.vehicle.boat.AbstractBoat boat) {
		return vehicleController.boatInput(boat);
	}

	public com.rishi.cobbie.task.TaskPlan planById(long id) {
		return tasks.planById(id);
	}

	/** The nearest boat or minecart, honouring a hint of which kind he was asked for. */
	private Entity nearestCraft(String hint) {
		String wanted = hint == null ? "" : hint.trim().toLowerCase(Locale.ROOT);
		boolean boatsOnly = wanted.contains("boat") || wanted.contains("raft");
		boolean cartsOnly = wanted.contains("cart");
		List<Entity> found = level().getEntitiesOfClass(Entity.class,
				new AABB(this.blockPosition()).inflate(10.0),
				e -> e.isAlive() && !e.isRemoved() && e.getPassengers().isEmpty()
						&& (e instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat
								|| e instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart)
						&& (!boatsOnly || e instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat)
						&& (!cartsOnly || e instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart));
		Entity best = null;
		double bestDist = Double.MAX_VALUE;
		for (Entity candidate : found) {
			double d = candidate.distanceToSqr(this);
			if (d < bestDist) {
				bestDist = d;
				best = candidate;
			}
		}
		return best;
	}
```

- [ ] **Step 5: Run the boat test and verify green**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: `CobbieRideTest ok`; console includes `boat ok: mounted, self-drove` and `dismounted through vanilla placement`. The boat moves more than four blocks without any test-side `setPos` or `setDeltaMovement` after boarding.

- [ ] **Step 6: Run the unit suite and verify no contract regression**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test
```

Expected: `BUILD SUCCESSFUL`; zero unit failures or errors.

- [ ] **Step 7: Commit server boat control**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && git add src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java src/main/java/com/rishi/cobbie/mixin/AbstractBoatInvoker.java src/main/java/com/rishi/cobbie/mixin/AbstractBoatMixin.java src/main/resources/cobbie.mixins.json src/main/resources/fabric.mod.json src/main/java/com/rishi/cobbie/entity/CobbieEntity.java && git commit -m "feat: drive boats on the server"
```

Expected: one commit containing the boat test, boat mixins, mixin registration, and serialized `CobbieEntity` integration.

---

### Task 4: Add Explicit Boat Stop and Turn Control

**Files:**
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java`

**Interfaces:**
- Consumes: Task 1 braking/arrival state; Task 2 `STOP_VEHICLE`; Task 3 boat driving.
- Produces:
  - `stop-vehicle` cancels and supersedes an active vehicle drive, brakes through `VehicleController.startStop`, and keeps Cobbie mounted.
  - urgent `dismount` uses the same supersede rule, so a suspended drive cannot resume and immediately fail on foot.
  - boat destination steering turns before forward thrust and stops at arrival.

- [ ] **Step 1: Add the failing stop-and-turn test**

In `CobbieRideTest.runTest`, replace the single call with:

```java
    public void runTest(ClientGameTestContext context) {
        boatMountMoveDismount(context);
        boatStopAndTurn(context);
    }
```

Insert this method immediately after `boatMountMoveDismount` and before `private record BoatFixture`:

```java
    private void boatStopAndTurn(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture fixture = spawnBoat(server);

            offer(server, "get in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            BlockPos far = fixture.anchor().offset(14, 0, 0);
            long driveId = startPlan(server, "drive east", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", far.getX(), far.getY(), far.getZ(), ""));
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.boat().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The boat never reached driving speed", failure);
            }

            long stopId = startPlan(server, "stop the boat", new ActionIntent(
                    ActionVocabulary.STOP_VEHICLE, "boat", 0, 0, 0, ""), true);
            awaitPlan(server, stopId, 200);
            assertPlanCompleted(server, stopId);

            String oldDrive = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(driveId).status().name());
            if (!"CANCELLED".equals(oldDrive)) {
                throw new AssertionError("A stop command left the old drive able to resume: " + oldDrive);
            }

            Vec3 stoppedAt = position(server, fixture.boat());
            context.waitTicks(20);
            Vec3 stillAt = position(server, fixture.boat());
            if (horizontalDistance(stoppedAt, stillAt) > 0.2
                    || velocity(server, fixture.boat()).horizontalDistance() > 0.01) {
                throw new AssertionError("The stop command did not hold the boat still: "
                        + stoppedAt + " -> " + stillAt + ", velocity "
                        + velocity(server, fixture.boat()));
            }
            assertMounted(server, fixture.boat());

            float yawBefore = yaw(server, fixture.boat());
            BlockPos north = new BlockPos((int) Math.floor(stillAt.x),
                    (int) Math.floor(stillAt.y), (int) Math.floor(stillAt.z) - 6);
            offer(server, "drive north", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", north.getX(), north.getY(), north.getZ(), ""));
            Vec3 northAt = position(server, fixture.boat());
            float yawAfter = yaw(server, fixture.boat());
            float turned = Math.abs(net.minecraft.util.Mth.wrapDegrees(yawAfter - yawBefore));

            if (northAt.z > stillAt.z - 3.0 || turned < 45.0f) {
                throw new AssertionError("The boat did not turn and drive north: z "
                        + stillAt.z + " -> " + northAt.z + ", yaw " + yawBefore + " -> " + yawAfter);
            }
            assertMounted(server, fixture.boat());

            System.out.println("[gametest] boat ok: urgent stop held position, then turned "
                    + String.format("%.0f", turned) + " degrees and drove north");
        }
    }
```

Insert these helpers immediately before `position`:

```java
    private static Vec3 velocity(TestServerContext server, Entity vehicle) {
        return server.computeOnServer(s -> {
            Entity current = s.overworld().getEntity(vehicle.getUUID());
            return current == null ? null : current.getDeltaMovement();
        });
    }

    private static float yaw(TestServerContext server, Entity vehicle) {
        return server.computeOnServer(s -> {
            Entity current = s.overworld().getEntity(vehicle.getUUID());
            return current == null ? null : current.getYRot();
        });
    }
```

- [ ] **Step 2: Run the ride test and verify the expected red**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: `CobbieRideTest FAILED` at `assertPlanCompleted(server, stopId)` with `FAILED: unhandled verb` for `stop-vehicle`. The old drive may still be suspended, which is exactly the behavior this task removes.

- [ ] **Step 3: Make urgent vehicle commands supersede a drive**

Replace `offerUrgentPlan` with:

```java
	public String offerUrgentPlan(String request, List<ActionIntent> intents) {
		if (intents != null && intents.size() == 1 && intents.get(0) != null
				&& (ActionVocabulary.STOP_VEHICLE.equals(intents.get(0).action())
						|| ActionVocabulary.DISMOUNT.equals(intents.get(0).action()))) {
			tasks.cancel("the owner asked me to stop or leave the vehicle");
		}
		return offerPlan(request, intents, true);
	}
```

Extend the passenger guard in `begin` so `STOP_VEHICLE` keeps its seat:

```java
		if (this.isPassenger() && !ActionVocabulary.BOARD.equals(verb)
				&& !ActionVocabulary.DRIVE.equals(verb)
				&& !ActionVocabulary.STOP_VEHICLE.equals(verb)
				&& !ActionVocabulary.DISMOUNT.equals(verb)) {
			vehicleController.reset();
			this.stopRiding();
		}
```

Add the dispatch case:

```java
			case ActionVocabulary.STOP_VEHICLE -> startStop(intent);
```

Add the multi-tick route:

```java
		if (ActionVocabulary.DRIVE.equals(verb) || ActionVocabulary.STOP_VEHICLE.equals(verb)) {
			return vehicleTick();
		}
```

Add this `checkStep` case before `DISMOUNT`:

```java
			case ActionVocabulary.STOP_VEHICLE -> {
				Entity craft = getVehicle();
				if (!(craft instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat)
						&& !(craft instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart)) {
					yield StepCheck.broken("I am not in a boat or minecart to stop");
				}
				if (craft.getFirstPassenger() != this) {
					yield StepCheck.broken("I am not in the driving seat");
				}
				yield StepCheck.ready();
			}
```

Add the status label:

```java
				case ActionVocabulary.STOP_VEHICLE -> "braking";
```

Insert `startStop` immediately before `dismountCraft`:

```java
	private ActionOutcome startStop(ActionIntent intent) {
		Entity craft = getVehicle();
		if (!(craft instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat)
				&& !(craft instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart)) {
			return ActionOutcome.fail(ActionVocabulary.STOP_VEHICLE,
					"I am not in a boat or minecart to stop");
		}
		VehicleController.Start started = vehicleController.startStop(craft);
		if (started.status() == VehicleController.StartStatus.REFUSED) {
			return ActionOutcome.fail(ActionVocabulary.STOP_VEHICLE, started.message());
		}
		active = intent;
		activeDeadlineTick = this.tickCount + VEHICLE_STEP_TICKS;
		getNavigation().stop();
		return null;
	}
```

Change the success summary in `vehicleTick` to distinguish braking from arrival:

```java
		String summary = String.format(Locale.ROOT,
				"the %s is at %.2f, %.2f, %.2f and moving %.3f block(s) per tick",
				name, seen.position().x, seen.position().y, seen.position().z,
				seen.velocity().horizontalDistance());
		String completed = ActionVocabulary.STOP_VEHICLE.equals(verb)
				? "stopped the " + name : "drove and stopped the " + name;
		return ActionOutcome.ok(verb, completed, ActionEvidence.world(summary));
```

- [ ] **Step 4: Run the ride test and verify green**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: `CobbieRideTest ok`; console includes `urgent stop held position, then turned` and reports a turn of at least 45 degrees. The old drive is `CANCELLED`, not suspended.

- [ ] **Step 5: Run the unit suite and verify no contract regression**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test
```

Expected: `BUILD SUCCESSFUL`; zero unit failures or errors.

- [ ] **Step 6: Commit stop and turn control**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && git add src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java && git commit -m "feat: add vehicle stop and turn controls"
```

Expected: one commit containing the stop/turn proof and serialized `CobbieEntity` changes.

---

### Task 5: Drive New-Behavior Minecarts Through Vanilla Rail Motion

**Files:**
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java`
- Create: `src/main/java/com/rishi/cobbie/mixin/NewMinecartBehaviorMixin.java`
- Modify: `src/main/resources/cobbie.mixins.json`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java`

**Interfaces:**
- Consumes: Task 1 minecart intent/braking; Task 4 urgent stop; `AbstractMinecart.getBehavior()`; `NewMinecartBehavior.calculatePlayerInputSpeed(Vec3)`.
- Produces:
  - `NewMinecartBehaviorMixin` supplies Cobbie world-space intent only for a Cobbie-first cart on a `ServerLevel`.
  - `CobbieEntity.cobbie$controlsMinecart(AbstractMinecart)`
  - `CobbieEntity.cobbie$minecartInput(AbstractMinecart)`
  - curved-rail movement, yaw change, rail contact, explicit stop, and dismount proof.

- [ ] **Step 1: Add the failing minecart rail test**

Add these imports to `CobbieRideTest.java`:

```java
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
```

Replace `runTest` with:

```java
    @Override
    public void runTest(ClientGameTestContext context) {
        boatMountMoveDismount(context);
        boatStopAndTurn(context);
        minecartRailDrive(context);
    }
```

Insert this method immediately after `boatStopAndTurn` and before `private record BoatFixture`:

```java
    private void minecartRailDrive(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CartFixture fixture = spawnCart(server);

            if (!(fixture.cart() instanceof AbstractMinecart cart)
                    || !(cart.getBehavior() instanceof NewMinecartBehavior)) {
                throw new AssertionError("The fixture did not enable NewMinecartBehavior: "
                        + fixture.cart().getClass().getName());
            }

            offer(server, "get in the minecart",
                    new ActionIntent(ActionVocabulary.BOARD, "minecart", 0, 0, 0, ""));
            Vec3 before = position(server, fixture.cart());
            float yawBefore = yaw(server, fixture.cart());
            BlockPos firstStop = fixture.end().offset(0, 0, 10);

            offer(server, "follow the rails north", new ActionIntent(
                    ActionVocabulary.DRIVE, "minecart", firstStop.getX(), firstStop.getY(),
                    firstStop.getZ(), ""));
            Vec3 afterCurve = position(server, fixture.cart());
            float yawAfterCurve = yaw(server, fixture.cart());
            float curveTurn = Math.abs(net.minecraft.util.Mth.wrapDegrees(yawAfterCurve - yawBefore));

            if (horizontalDistance(before, afterCurve) < 7.0
                    || afterCurve.z > before.z - 4.0 || curveTurn < 30.0f) {
                throw new AssertionError("The minecart did not follow the curved rail: "
                        + before + " -> " + afterCurve + ", yaw " + yawBefore + " -> " + yawAfterCurve);
            }
            if (!onRails(server, fixture.cart())) {
                throw new AssertionError("The driven minecart left the rail fixture");
            }
            assertMounted(server, fixture.cart());

            long driveId = startPlan(server, "continue north", new ActionIntent(
                    ActionVocabulary.DRIVE, "minecart", fixture.end().getX(), fixture.end().getY(),
                    fixture.end().getZ(), ""));
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.cart().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The minecart never reached driving speed", failure);
            }

            long stopId = startPlan(server, "stop the minecart", new ActionIntent(
                    ActionVocabulary.STOP_VEHICLE, "minecart", 0, 0, 0, ""), true);
            awaitPlan(server, stopId, 200);
            assertPlanCompleted(server, stopId);
            String oldDrive = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(driveId).status().name());
            if (!"CANCELLED".equals(oldDrive)) {
                throw new AssertionError("The minecart stop left the old drive able to resume: " + oldDrive);
            }

            Vec3 stoppedAt = position(server, fixture.cart());
            context.waitTicks(20);
            if (horizontalDistance(stoppedAt, position(server, fixture.cart())) > 0.2
                    || velocity(server, fixture.cart()).horizontalDistance() > 0.01) {
                throw new AssertionError("The minecart stop did not hold its position");
            }
            if (!onRails(server, fixture.cart())) {
                throw new AssertionError("The stopped minecart is not on rails");
            }
            assertMounted(server, fixture.cart());

            offer(server, "get out of the minecart",
                    new ActionIntent(ActionVocabulary.DISMOUNT, "minecart", 0, 0, 0, ""));
            assertDismounted(server, fixture.cart());

            System.out.println("[gametest] minecart ok: self-drove around a "
                    + String.format("%.0f", curveTurn)
                    + " degree rail turn, stayed on rails, stopped, and dismounted");
        }
    }
```

Insert the cart fixture and helpers immediately after `private record BoatFixture`:

```java
    private record CartFixture(Entity cart, BlockPos start, BlockPos corner, BlockPos end) {}

    private static CartFixture spawnCart(TestServerContext server) {
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            BlockPos owner = CobbieTestSupport.owner(s).blockPosition();
            int x = owner.getX();
            int y = owner.getY() - 1;
            int z = owner.getZ() - 5;

            CobbieTestSupport.command(s, "fill " + (x - 2) + " " + y + " " + z + " "
                    + (x + 9) + " " + y + " " + z + " minecraft:rail[shape=east_west]");
            CobbieTestSupport.command(s, "setblock " + (x + 10) + " " + y + " " + z
                    + " minecraft:rail[shape=north_east]");
            CobbieTestSupport.command(s, "fill " + (x + 10) + " " + y + " " + (z - 1) + " "
                    + (x + 10) + " " + y + " " + (z - 20)
                    + " minecraft:rail[shape=north_south]");

            Entity cart = EntityTypes.MINECART.create(level, EntitySpawnReason.COMMAND);
            if (cart == null) throw new AssertionError("The world refused to create a minecart");
            cart.setPos(x + 1.5, y + 1.0, z + 0.5);
            cart.setDeltaMovement(Vec3.ZERO);
            if (!level.addFreshEntity(cart)) throw new AssertionError("The world refused the cart fixture");

            return new CartFixture(cart, cart.blockPosition(), new BlockPos(x + 10, y, z),
                    new BlockPos(x + 10, y, z - 20));
        });
    }

    private static boolean onRails(TestServerContext server, Entity vehicle) {
        return server.computeOnServer(s -> {
            Entity current = s.overworld().getEntity(vehicle.getUUID());
            return current instanceof AbstractMinecart cart && cart.isOnRails();
        });
    }
```

- [ ] **Step 2: Run the ride test and verify the expected red**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: boat cases pass; `CobbieRideTest` fails in the minecart case with `FAILED: the vehicle stopped making progress`. The cart remains at its spawn position because vanilla ignores Cobbie's non-`ServerPlayer` passenger.

- [ ] **Step 3: Add the narrow new-minecart input injection**

Create `src/main/java/com/rishi/cobbie/mixin/NewMinecartBehaviorMixin.java`:

```java
package com.rishi.cobbie.mixin;

import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NewMinecartBehavior.class)
public abstract class NewMinecartBehaviorMixin {

    @Shadow
    @Final
    protected AbstractMinecart minecart;

    @Inject(method = "calculatePlayerInputSpeed", at = @At("HEAD"), cancellable = true)
    private void cobbie$supplyServerIntent(Vec3 speed, CallbackInfoReturnable<Vec3> callback) {
        if (!(minecart.level() instanceof ServerLevel)) return;
        if (!(minecart.getFirstPassenger() instanceof CobbieEntity cobbie)) return;
        if (!cobbie.cobbie$controlsMinecart(minecart)) return;
        callback.setReturnValue(cobbie.cobbie$minecartInput(minecart));
    }
}
```

In `cobbie.mixins.json`, replace the `mixins` array with:

```json
  "mixins": [
    "AbstractBoatInvoker",
    "AbstractBoatMixin",
    "NewMinecartBehaviorMixin"
  ],
```

Add the Cobbie bridge methods immediately after `cobbie$boatInput`:

```java
	public boolean cobbie$controlsMinecart(
			net.minecraft.world.entity.vehicle.minecart.AbstractMinecart cart) {
		return vehicleController.controls(cart);
	}

	public Vec3 cobbie$minecartInput(
			net.minecraft.world.entity.vehicle.minecart.AbstractMinecart cart) {
		return vehicleController.minecartInput(cart);
	}
```

- [ ] **Step 4: Run the ride test and verify green**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: `CobbieRideTest ok`; console includes `minecart ok: self-drove around a` with at least a 30-degree rail turn, followed by `stayed on rails, stopped, and dismounted`. No test code moves or accelerates the cart after `BOARD`.

- [ ] **Step 5: Run the unit suite and verify no contract regression**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test
```

Expected: `BUILD SUCCESSFUL`; zero unit failures or errors.

- [ ] **Step 6: Commit minecart control**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && git add src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java src/main/java/com/rishi/cobbie/mixin/NewMinecartBehaviorMixin.java src/main/resources/cobbie.mixins.json src/main/java/com/rishi/cobbie/entity/CobbieEntity.java && git commit -m "feat: drive minecarts through vanilla behavior"
```

Expected: one commit containing the rail test, minecart mixin, mixin registration, and serialized Cobbie bridge methods.

---

### Task 6: Prove Player-Driven Vehicles Keep Vanilla Control

**Files:**
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java`

**Interfaces:**
- Consumes: real `ServerPlayer` input, vanilla player-first boat authority, and the Cobbie-first guards in both mixins.
- Produces: one client gametest method proving a player-first boat is not server-controlled by Cobbie and a player-first minecart still accelerates from `ServerPlayer` input.

- [ ] **Step 1: Add the player-isolation regression**

Add these imports:

```java
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
```

Replace `runTest` with:

```java
    @Override
    public void runTest(ClientGameTestContext context) {
        boatMountMoveDismount(context);
        boatStopAndTurn(context);
        minecartRailDrive(context);
        playerDrivenVehiclesKeepVanillaControl(context);
    }
```

Insert this method immediately after `minecartRailDrive` and before `private record BoatFixture`:

```java
    private void playerDrivenVehiclesKeepVanillaControl(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture boat = spawnBoat(server);
            CartFixture cart = spawnCart(server);

            float boatYaw = server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                Entity craft = s.overworld().getEntity(boat.boat().getUUID());
                if (!(craft instanceof AbstractBoat boatEntity) || !owner.startRiding(boatEntity)) {
                    throw new AssertionError("The owner could not take the driving seat of the boat");
                }
                owner.setLastClientInput(Input.EMPTY);
                owner.setYRot(0.0f);
                boatEntity.setInput(true, false, true, false);
                return boatEntity.getYRot();
            });
            context.waitTicks(10);

            boolean boatUntouched = server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                Entity craft = s.overworld().getEntity(boat.boat().getUUID());
                return craft != null && owner.getVehicle() == craft
                        && craft.getControllingPassenger() == owner
                        && Math.abs(net.minecraft.util.Mth.wrapDegrees(craft.getYRot() - boatYaw)) < 0.001f
                        && craft.getDeltaMovement().horizontalDistance() < 1.0E-9;
            });
            if (!boatUntouched) {
                throw new AssertionError("Cobbie's boat hook changed a player-authoritative boat");
            }
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).setLastClientInput(Input.EMPTY);
                CobbieTestSupport.owner(s).stopRiding();
                return null;
            });

            Vec3 cartBefore = server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                Entity craft = s.overworld().getEntity(cart.cart().getUUID());
                if (craft == null || !owner.startRiding(craft)) {
                    throw new AssertionError("The owner could not take the driving seat of the minecart");
                }
                owner.setYRot(-90.0f);
                owner.setLastClientInput(new Input(true, false, false, false,
                        false, false, false));
                return craft.position();
            });
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(cart.cart().getUUID());
                    return craft != null && craft.getX() > cartBefore.x + 0.5;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("Vanilla ServerPlayer input no longer drives the minecart", failure);
            }
            Vec3 cartAfter = position(server, cart.cart());
            if (horizontalDistance(cartBefore, cartAfter) < 0.5) {
                throw new AssertionError("The player-driven minecart did not move far enough");
            }
            boolean cobbieClear = server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                return owner.getVehicle() == s.overworld().getEntity(cart.cart().getUUID())
                        && cobbie.getVehicle() == null;
            });
            if (!cobbieClear) {
                throw new AssertionError("The player-driven cart and Cobbie share vehicle control");
            }
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).setLastClientInput(Input.EMPTY);
                CobbieTestSupport.owner(s).stopRiding();
                return null;
            });

            System.out.println("[gametest] vehicle isolation ok: player-first boat and minecart "
                    + "kept vanilla control");
        }
    }
```

- [ ] **Step 2: Run the isolation regression**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: `CobbieRideTest ok`; console includes `vehicle isolation ok`. If the boat assertion fails, remove any hook that lacks the `CobbieEntity` first-passenger guard. If the minecart assertion fails, remove any cancellation that lacks the same guard; do not change vanilla player input to make the test pass.

- [ ] **Step 3: Run the unit suite**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test
```

Expected: `BUILD SUCCESSFUL`; zero unit failures or errors.

- [ ] **Step 4: Commit the isolation proof**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && git add src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java && git commit -m "test: prove player vehicle control is unchanged"
```

Expected: one test-only commit. No production code is changed in this task.

---

### Task 7: Reset and Dismount on Interruption, Target Loss, World Change, and Death

**Files:**
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java`

**Interfaces:**
- Consumes: existing `cancelTask`, `onWorldChanged`, `die`, `Entity.discard`, and Task 1 reset/braking.
- Produces:
  - world change cancels the active plan, releases control, brakes, and dismounts even when no plan is active.
  - death cancels the plan and releases the vehicle before vanilla death processing.
  - target removal settles the drive as a failure and leaves Cobbie on foot.
  - owner cancellation followed by a non-vehicle action leaves Cobbie safely dismounted.

- [ ] **Step 1: Add the failing lifecycle tests**

Replace `runTest` with:

```java
    @Override
    public void runTest(ClientGameTestContext context) {
        boatMountMoveDismount(context);
        boatStopAndTurn(context);
        minecartRailDrive(context);
        playerDrivenVehiclesKeepVanillaControl(context);
        worldChangeAndTargetLossCleanup(context);
        deathReleasesVehicle(context);
    }
```

Insert these methods immediately after `playerDrivenVehiclesKeepVanillaControl` and before `private record BoatFixture`:

```java
    private void worldChangeAndTargetLossCleanup(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture fixture = spawnBoat(server);

            offer(server, "get in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            BlockPos far = fixture.anchor().offset(14, 0, 0);
            long worldChangeDrive = startPlan(server, "drive east", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", far.getX(), far.getY(), far.getZ(), ""));
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.boat().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The boat never reached driving speed", failure);
            }

            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().onWorldChanged();
                return null;
            });
            awaitPlan(server, worldChangeDrive, 200);
            String changedState = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(worldChangeDrive).status().name());
            if (!"CANCELLED".equals(changedState)) {
                throw new AssertionError("World change did not cancel the drive: " + changedState);
            }
            assertDismounted(server, fixture.boat());
            if (velocity(server, fixture.boat()).horizontalDistance() > 0.01) {
                throw new AssertionError("World change left the boat moving");
            }

            offer(server, "get back in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            long removalDrive = startPlan(server, "drive east again", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", far.getX(), far.getY(), far.getZ(), ""));
            server.computeOnServer(s -> {
                s.overworld().getEntity(fixture.boat().getUUID()).discard();
                return null;
            });
            awaitPlan(server, removalDrive, 400);
            String removalState = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(removalDrive).status().name());
            if (!"FAILED".equals(removalState)) {
                throw new AssertionError("Removing the target vehicle did not fail the drive: " + removalState);
            }
            boolean clearOfRemovedCart = server.computeOnServer(s ->
                    CobbieTestSupport.cobbie(s).orElseThrow().getVehicle() == null);
            if (!clearOfRemovedCart) {
                throw new AssertionError("Cobbie is still attached to a removed vehicle");
            }

            BoatFixture third = spawnBoat(server);
            offer(server, "get in the fresh boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            long interruptedDrive = startPlan(server, "drive east", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", third.anchor().offset(14, 0, 0).getX(),
                    third.anchor().getY(), third.anchor().offset(14, 0, 0).getZ(), ""));
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(third.boat().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The fresh boat never reached driving speed", failure);
            }
            boolean cancelled = server.computeOnServer(s ->
                    CobbieTestSupport.cobbie(s).orElseThrow().cancelTask("the owner interrupted the drive"));
            if (!cancelled) throw new AssertionError("There was no active drive to cancel");
            awaitPlan(server, interruptedDrive, 200);
            offer(server, "stay here", new ActionIntent(ActionVocabulary.STAY, "", 0, 0, 0, ""));
            assertDismounted(server, third.boat());
            if (velocity(server, third.boat()).horizontalDistance() > 0.01) {
                throw new AssertionError("Owner interruption left the boat moving");
            }

            System.out.println("[gametest] lifecycle ok: world change, target removal, and owner "
                    + "interruption released vehicle control");
        }
    }

    private void deathReleasesVehicle(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture fixture = spawnBoat(server);

            offer(server, "get in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            BlockPos far = fixture.anchor().offset(14, 0, 0);
            long driveId = startPlan(server, "drive east", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", far.getX(), far.getY(), far.getZ(), ""));
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.boat().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The boat never reached driving speed", failure);
            }

            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.die(s.overworld().damageSources().genericKill());
                return null;
            });
            awaitPlan(server, driveId, 200);

            boolean released = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                Entity craft = s.overworld().getEntity(fixture.boat().getUUID());
                return !cobbie.isAlive() && cobbie.getVehicle() == null
                        && craft instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat boat
                        && boat.getPassengers().isEmpty()
                        && boat.getDeltaMovement().horizontalDistance() <= 0.01
                        && !boat.getPaddleState(net.minecraft.world.entity.vehicle.boat.AbstractBoat.PADDLE_LEFT)
                        && !boat.getPaddleState(net.minecraft.world.entity.vehicle.boat.AbstractBoat.PADDLE_RIGHT);
            });
            if (!released) {
                throw new AssertionError("Death left Cobbie controlling or riding the boat");
            }
            String planState = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(driveId).status().name());
            if (!"CANCELLED".equals(planState)) {
                throw new AssertionError("Death did not cancel the active drive: " + planState);
            }

            System.out.println("[gametest] lifecycle ok: death cancelled the drive and released the boat");
        }
    }
```

- [ ] **Step 2: Run the lifecycle tests and verify the expected red**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: earlier cases pass; `worldChangeAndTargetLossCleanup` fails at `assertDismounted` because `onWorldChanged()` cancels the plan but leaves Cobbie in the boat. If execution reaches the death case, it must also fail because `die()` does not yet cancel/release vehicle control.

- [ ] **Step 3: Release vehicle control on world change and death**

Replace `onWorldChanged` with:

```java
	public void onWorldChanged() {
		if (tasks.hasActiveTask()) {
			cancelTask(WORLD_CHANGED);
			say(WORLD_CHANGED);
		}
		vehicleController.reset();
		if (this.isPassenger()) this.stopRiding();
	}
```

At the start of `die`, before the existing `ServerLevel level` declaration, insert:

```java
		vehicleController.reset();
		if (this.isPassenger()) this.stopRiding();
		cancelTask("I died");
```

- [ ] **Step 4: Run the ride test and verify green**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: `CobbieRideTest ok`; console includes both lifecycle lines. World change and death produce `CANCELLED`; target removal produces `FAILED`; every path leaves Cobbie off the craft and the craft stationary.

- [ ] **Step 5: Run the unit suite**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test
```

Expected: `BUILD SUCCESSFUL`; zero unit failures or errors.

- [ ] **Step 6: Commit lifecycle cleanup**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && git add src/gametest/java/com/rishi/cobbie/gametest/CobbieRideTest.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java && git commit -m "fix: release vehicle control on interruption and death"
```

Expected: one commit containing lifecycle proof and serialized `CobbieEntity` cleanup hooks.

---

### Task 8: Verify the Complete Track Before Handoff

**Files:**
- Modify: no files. This task is verification and reporting only; do not create an empty commit.

**Interfaces:**
- Consumes: committed Tasks 1-7 on `parity/track-b-vehicles`.
- Produces: a clean verified branch, exact test evidence, and a handoff that separates committed, tested, built, installed, merged, and deferred states.

- [ ] **Step 1: Review the complete branch diff**

```bash
git -C /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles diff --check 1f14873...HEAD
git -C /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles diff --stat 1f14873...HEAD
git -C /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles diff 1f14873...HEAD -- src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/main/resources/fabric.mod.json src/main/resources/cobbie.mixins.json
```

Expected: no whitespace errors; the stat contains only the file-map paths; the shared-file diff contains the serialized vehicle integration and no unrelated track changes. Read the full diff, not only the stat.

- [ ] **Step 2: Run the full hermetic unit suite**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test
```

Expected: `BUILD SUCCESSFUL`; zero failures and zero errors. `LiveProviderTest` remains excluded unless explicitly run with the existing live-provider flag.

- [ ] **Step 3: Run the focused real-client vehicle suite**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride
```

Expected: `CobbieRideTest ok`; console includes all six proof lines:

- `boat ok: mounted, self-drove`
- `boat ok: urgent stop held position, then turned`
- `minecart ok: self-drove around a`
- `vehicle isolation ok: player-first boat and minecart kept vanilla control`
- both `lifecycle ok:` lines

Any vehicle, mixin, assertion, or world-fixture failure blocks handoff.

- [ ] **Step 4: Run the full real-client suite**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest
```

Expected: every non-brain class reports `ok`. If no brain is configured, only `CobbieSmokeTest` and `CobbieChatTest` may report `FAILED`, and each failure must state the missing-brain/provider condition. Any other failed class, or a brain-gated failure with another cause, blocks handoff. The runner must still exit nonzero when those known failures remain; record the exact summary rather than calling the whole suite green.

- [ ] **Step 5: Verify the branch is clean and report exact state**

```bash
git -C /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles status --short
git -C /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles log --oneline 1f14873..HEAD
```

Expected: no status output and seven task commits in order:

1. `feat: add server vehicle control policy`
2. `feat: expose vehicle action vocabulary`
3. `feat: drive boats on the server`
4. `feat: add vehicle stop and turn controls`
5. `feat: drive minecarts through vanilla behavior`
6. `test: prove player vehicle control is unchanged`
7. `fix: release vehicle control on interruption and death`

Do not run `build`, install a jar, merge, tag, push, or deploy in this track. The handoff must say: source committed on `parity/track-b-vehicles`; focused and full test results stated exactly; release jar not built; jar not installed; branch not merged; release/deploy deferred to the serialized 0.93.0 release integrator.

---

## Completion Self-Review

Before handing the branch to the integrator, verify each item against the diff and test output:

- **Spec coverage:** Task 3 proves mount and boat motion; Task 4 proves stop and turn; Task 5 proves minecart rail motion, turn, stop, and dismount; Task 6 proves player isolation; Task 7 proves cleanup; Task 8 runs the full evidence gates.
- **No phantom success:** every vehicle success is built from `VehicleController.Observation` after the controller has stopped or after vanilla dismount, and is wrapped in `ActionEvidence.World` by `CobbieEntity`.
- **No movement cheating:** `CobbieRideTest` contains no post-board `setPos`, position copying, or acceleration write. The only fixture velocity write is the initial minecart `Vec3.ZERO`; production velocity writes are the documented brake path.
- **Vanilla authority:** boat movement comes from the invoker plus vanilla `tick`/`move`; minecart motion comes from vanilla `NewMinecartBehavior` after the single input substitution; player-first entities bypass both hooks.
- **Type consistency:** `VehicleController.StartStatus`, `Start`, `Tick`, `Observation`, and `BoatInput` names match every call site; `DRIVE`, `STOP_VEHICLE`, and `DISMOUNT` constants match vocabulary, config, parser, dispatch, status, and tests.
- **Shared-file serialization:** `CobbieEntity.java` and `fabric.mod.json` were edited only in Tasks 3, 4, 5, and 7, never by parallel workers.
- **Placeholder scan:** search this plan for unresolved markers, omitted implementation text, cross-task substitutions, and omission ellipses. Every match must be removed before execution.
- **Failure honesty:** if the merged jar lacks any verified signature, a mixin injection fails, the world selects `OldMinecartBehavior`, or a test cannot prove self-driven motion, stop the track and report the exact blocker. Do not substitute teleportation, synthetic player state, or a fake green test.
