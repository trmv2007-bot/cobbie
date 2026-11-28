# Track A Hands and Ranged Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give Cobbie real multi-tick mining and continuous item-use/ranged behavior, with server-authoritative progress, vanilla charge/release, exact consumption, aimed projectiles, body-owned effects, and no leaked FakePlayer state.

**Architecture:** Track-local controllers own mining progress, use timing, aim, and cooldown state; `FakeActor.Lease` borrows the cached per-level FakePlayer only for a bounded server-thread session and restores every borrowed field in `finally`. `CobbieEntity` remains the sole `TaskRunner.Executor` integration point, and its shared-file edits are applied by the main thread in two serialized releases: 0.91.0 mining, then 0.92.0 ranged/throwables.

**Tech Stack:** Java 25, Minecraft 26.3, Fabric Loader 0.19.5, Fabric API 0.162.0+26.3, Gradle wrapper, JUnit 5, Fabric client gametests, Mojang-mapped classes from `minecraft-merged.jar`.

**Spec:** `docs/superpowers/specs/2026-11-28-practical-parity-design.md`

## Global Constraints

- Baseline source is commit `1f14873` (`Plan Cobbie practical player parity`), Cobbie `0.90.0`. The current `master` head `9427376` only adds the worktree ledger; `git diff --quiet 1f14873 -- src build.gradle gradle.properties` must pass before execution.
- Mining executes in `C:/Users/rishi/Agent/cobbie-worktrees/track-a-mining` on `parity/track-a-mining`; ranged executes in `C:/Users/rishi/Agent/cobbie-worktrees/track-a-ranged` on `parity/track-a-ranged`.
- Minecraft `26.3`; Java `25`; every Gradle command uses `JAVA_HOME=C:/Users/rishi/jdk25`.
- Never edit or regenerate Gradle wrapper files. No `build.gradle` or `fabric.mod.json` change is needed by this plan.
- No remote push, publication, paid model call, credential change, or direct track merge to `master`.
- Shared files are main-thread-only and serialized: `CobbieEntity.java`, `ActionIntent.java`, `ActionVocabulary.java`, `CobbieGameTests.java`, `gradle.properties`, and release/capability documents. No subagent may edit them concurrently.
- Controllers never call `TaskRunner` and never report success directly. `CobbieEntity` returns one terminal `ActionOutcome`; every success carries `ActionEvidence.world(...)`.
- Cancel/reset on owner interruption, target change, death, dimension change, or deadline. A cancelled use commits neither stack changes nor ammunition nor cooldown.
- FakePlayer sessions force `instabuild=false`, `invulnerable=false`, `mayfly=false`, and `flying=false`; survival consumption and real charge rules apply even in a creative test world.
- No phantom actor state: restore main/off hands, complete inventory, active-use flag, touched cooldown groups, abilities, position, rotation, and grounded state in `finally`.
- Structural exclusions remain excluded: riptide/spin attack, fishing, critical hits, sweep, sleeping, elytra, saddled-animal steering, multiplayer, and voice.
- The only allowed full-client failures are the existing brain-gated `CobbieSmokeTest` and `CobbieChatTest`, and only when their sole cause remains no configured brain.
- Builds are future execution steps, not part of writing this plan. After a green release build, park the outgoing jar, install the new jar, and assert exactly one top-level Cobbie jar.

---

## Verified Baseline and Vanilla Contracts

The following shapes were read from `C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar` with JDK 25 `javap` before being named in this plan:

```bash
JAVA_HOME=C:/Users/rishi/jdk25
JAR=C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar
"$JAVA_HOME/bin/javap" -p -cp "$JAR" net.minecraft.server.level.ServerLevel net.minecraft.world.level.block.state.BlockState net.minecraft.world.entity.player.Player
"$JAVA_HOME/bin/javap" -p -cp "$JAR" net.minecraft.world.item.ItemStack net.minecraft.world.entity.LivingEntity net.minecraft.world.item.BowItem net.minecraft.world.item.CrossbowItem net.minecraft.world.item.TridentItem
"$JAVA_HOME/bin/javap" -p -cp "$JAR" net.minecraft.world.entity.projectile.Projectile net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl net.minecraft.world.item.ItemCooldowns net.minecraft.world.item.component.ChargedProjectiles net.minecraft.core.component.DataComponents
```

Verified signatures and behavior:

- `ServerLevel.destroyBlockProgress(int, BlockPos, int)` exists. Use Cobbie's known entity id, not the unplaced FakePlayer id, so the client can render the crack packet.
- `BlockState.getDestroyProgress(Player, BlockGetter, BlockPos)` exists. Vanilla multiplies this per-tick value into accumulated progress, derives stage `(int)(progress * 10.0F)`, and sends only when the stage changes.
- `Player.getDestroySpeed(BlockState)` exists and reads the selected stack, mining efficiency, effects, `BLOCK_BREAK_SPEED`, water, and grounded state. `FakeActor.Lease` must mirror `body.onGround()`.
- `ItemStack.releaseUsing(Level, LivingEntity, int)` delegates to the item's `releaseUsing`. `BowItem`, `CrossbowItem`, and `TridentItem` all expose `boolean releaseUsing(ItemStack, Level, LivingEntity, int)`.
- `BowItem.getPowerForTime(int)` saturates at charge `20`; `BowItem.MAX_DRAW_DURATION` is `20`; release refuses power below `0.1F`. `Player.getProjectile(ItemStack)` resolves held ammunition and then inventory ammunition.
- `CrossbowItem.isCharged(ItemStack)` reads `DataComponents.CHARGED_PROJECTILES`. `CrossbowItem.onUseTick(Level, LivingEntity, ItemStack, int)` loads ammunition when charge reaches `getChargeDuration`; `performShooting` clears that component. A precharged crossbow fires from `use` without a multi-tick draw.
- `TridentItem.THROW_THRESHOLD_TIME` is `10`. Its release path requires a `Player`, damages/consumes the trident, and spawns `ThrownTrident`; riptide remains out of scope.
- `Projectile.setOwner(Entity)` is public. Reconcile every projectile spawned through FakePlayer to Cobbie before the next world tick.
- In 26.3, `ThrownEnderpearl.isAllowedToTeleportOwner` accepts a living, non-sleeping owner in the same dimension; it is not restricted to `ServerPlayer`. The generic owner branch calls `Entity.teleport(TeleportTransition)`, so `setOwner(body)` gives the required body teleport. The older capability-map wording about `ServerPlayer` is stale.
- `ItemCooldowns` exposes `isOnCooldown`, `getCooldownGroup`, `addCooldown`, `removeCooldown`, and `tick`; `UseCooldown.seconds()` supplies the duration. `ServerItemCooldowns` is in `net.minecraft.world.item`, not `net.minecraft.server.level`.
- `ChargedProjectiles` exposes `isEmpty`, `size`, `contains`, `itemCopies`, `ofNonEmpty`, and `asMutable`; `ItemStack.set/remove/get` carry the component.
- `Entity.getGravity()`, `Entity.getEyePosition()`, `Entity.getViewVector(float)`, `Entity.teleport(TeleportTransition)`, `ServerLevel.getAllEntities()`, and `EntityGetter.getEntitiesOfClass(Class, AABB, Predicate)` exist.
- Verified 26.3 ballistic constants: arrow/trident gravity `0.05`; throwable gravity `0.03`; bow speed `3.0F * power`; crossbow arrow speed `3.15F`; crossbow firework speed `1.6F`; trident speed `2.5F`; snowball/egg/pearl speed `1.5F`; thrown potion speed `0.5F`.

Current-code facts that drive the plan:

- `CobbieEntity.mineBlock` destroys immediately and wears once; it becomes the single completion call, never the per-tick driver.
- `FakeActor.useInAir` clears the hand after one `gameMode.useItem`; it cannot hold a bow/crossbow/trident across ticks.
- `FakePlayer.get(ServerLevel, GameProfile)` caches one actor per level/profile. Its constructor is `protected`, so `FakeActor` can subclass it if needed, but this plan keeps the supported cached instance and serializes leases.
- `USE` already owns item interaction permission under `building`; no new verb or permission is introduced.

---

## File Map

| File | Responsibility | Owner |
|---|---|---|
| `src/main/java/com/rishi/cobbie/action/MiningController.java` | Pure per-target progress, crack stage, completion, reset | Track A mining |
| `src/main/java/com/rishi/cobbie/actor/FakeActor.java` | Add bounded `Lease`, actor staging, aim, ammo count, guaranteed restoration | Track A mining, then ranged extends use |
| `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java` | Serialize mining/use into `driveStep`; own snapshots, cancellation, evidence, exactly-once commits | Main thread only |
| `src/main/java/com/rishi/cobbie/action/RangedUseRequest.java` | Parse `charge=<ticks>` and `entity=<uuid>` from existing `ActionIntent.data` | Track A ranged |
| `src/main/java/com/rishi/cobbie/action/UseSession.java` | Pure start/tick/release/cancel state machine | Track A ranged |
| `src/main/java/com/rishi/cobbie/action/BallisticAim.java` | Low-arc aim solution from verified speed/gravity | Track A ranged |
| `src/main/java/com/rishi/cobbie/action/RangedItems.java` | Classify ranged items and supply vanilla charge/speed/gravity | Track A ranged |
| `src/main/java/com/rishi/cobbie/action/ContinuousUseController.java` | Lease lifecycle, per-tick `onUseTick`, release, ammo/stack/cooldown commit, owner reconciliation, impact polling | Track A ranged |
| `src/main/java/com/rishi/cobbie/action/ActionIntent.java` | Document the existing `data` grammar; record shape stays unchanged | Main thread only |
| `src/main/java/com/rishi/cobbie/action/ActionVocabulary.java` | Describe aimed projectile use; no new verb | Main thread only |
| `src/test/java/com/rishi/cobbie/action/MiningControllerTest.java` | Progress/crack/reset unit proof | Track A mining |
| `src/test/java/com/rishi/cobbie/action/RangedUseRequestTest.java` | Request parsing unit proof | Track A ranged |
| `src/test/java/com/rishi/cobbie/action/UseSessionTest.java` | Charge/release/cancel unit proof | Track A ranged |
| `src/test/java/com/rishi/cobbie/action/BallisticAimTest.java` | Aim math unit proof | Track A ranged |
| `src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java` | Prompt/contract regression | Main thread only |
| `src/gametest/java/com/rishi/cobbie/gametest/CobbieMiningFidelityTest.java` | Mid-break survival, crack, speed, cancellation, durability | Track A mining |
| `src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java` | Charge/release, ammo, cooldown, aim, effects, pearl body teleport, no phantom state | Track A ranged |
| `src/gametest/java/com/rishi/cobbie/gametest/CobbieGameTests.java` | Register the two new classes | Main thread only |
| `gradle.properties` | `mod_version=0.91.0`, then `0.92.0` | Main thread only |
| `RELEASE-0.91.0.md`, `RELEASE-0.92.0.md` | Observed release evidence and rollback | Main thread only |
| `docs/PLAYER-CAPABILITIES.md` | Close only mining/ranged/cooldown rows after proof | Main thread only |

Existing `CobbieMineTest`, `CobbieToolChoiceTest`, `CobbieUseTest`, and `CobbieWeaponTest` remain regression suites; this plan does not rewrite them.

---

## Exact Shared Interfaces

These names are fixed for every later task:

```java
public final class MiningController {
    public record Snapshot(BlockPos target, float progress, int crackStage, Status status) {}
    public enum Status { IDLE, MINING, COMPLETE, CANCELLED }
    public record Tick(float progress, int crackStage, boolean complete) {}
    public void begin(BlockPos target);
    public Tick advance(float progressThisTick);
    public void cancel();
    public Snapshot snapshot();
}

public static final class FakeActor.Lease implements AutoCloseable {
    public FakePlayer actor();
    public void aim(float yaw, float pitch);
    public void stageAmmo(List<ItemStack> stacks);
    public int ammoCount(Predicate<ItemStack> filter);
    public ItemStack remainingMainHand();
    public ItemStack remainingOffHand();
    public void close();
}

public record RangedUseRequest(int x, int y, int z, UUID entityUuid, int chargeTicks) {
    public static RangedUseRequest parse(ActionIntent intent);
    public boolean hasBlockAim();
}

public final class UseSession {
    public enum Status { IDLE, USING, READY, RELEASED, CANCELLED }
    public record Tick(int elapsedTicks, int remainingTicks, boolean release) {}
    public void start(int durationTicks, int chargeTicks);
    public Tick tick();
    public void release();
    public void cancel();
    public Status status();
    public int elapsedTicks();
}

public record BallisticAim(float yaw, float pitch) {
    public static BallisticAim between(double dx, double dy, double dz, double speed, double gravity);
}

public final class RangedItems {
    public enum Kind { BOW, CROSSBOW, TRIDENT, THROWABLE }
    public static boolean isRanged(ItemStack stack);
    public static Kind kindOf(ItemStack stack);
    public static int defaultChargeTicks(ItemStack stack, LivingEntity body);
    public static double speed(Kind kind, ItemStack stack, int chargeTicks);
    public static double gravity(Kind kind, ItemStack stack);
}

public final class ContinuousUseController {
    public record Snapshot(RangedItems.Kind kind, int elapsedTicks, int chargeTicks,
                           boolean using, boolean charged, ItemStack held) {}
    public ContinuousUseController(CobbieEntity body);
    public static boolean isRanged(ItemStack stack);
    public ActionOutcome start(CobbieEntity body, ActionIntent intent,
                               ItemStack held, ItemStack offHand);
    public ActionOutcome poll();
    public void cancel();
    public void tickCooldowns();
    public boolean isActive();
    public Snapshot snapshot();
}

public MiningController.Snapshot miningSnapshot(); // CobbieEntity
public ContinuousUseController.Snapshot useSnapshot(); // CobbieEntity
```

`ActionIntent.data` grammar for a ranged `USE` is exactly `charge=<positive ticks>;entity=<uuid>`. Either token may be omitted. `charge` defaults to the item-specific full charge; absent coordinates mean the body's current facing. Other existing `data` tokens remain untouched for non-ranged interactions.

---

## Execution Order and Serialization

1. Execute Tasks M1-M3 in the mining worktree. Main thread applies every `CobbieEntity`/`CobbieGameTests` hunk in Task M2 before any subagent continues.
2. Execute Task M4 on `master`: review the mining diff, merge `--no-ff`, verify, version, build, install, and record rollback.
3. In the ranged worktree, merge the released `master` once so `FakeActor.Lease` and the mining integration are present:
   `git merge master --no-edit`.
4. Execute Tasks R1-R6 in the ranged worktree. Main thread applies the shared `CobbieEntity`, vocabulary, and test-registry hunks in Task R2 before weapon-specific work proceeds.
5. Execute Task R7 on `master`: review, merge `--no-ff`, verify, version, build, install, and record rollback.

No task may run a build while another task is editing shared files. A red test stops the sequence; fix the root cause and create a new commit rather than amending or bypassing hooks.

---

# Release 0.91.0 — Mining Fidelity

### Task M1: Add the pure mining-progress controller

**Files:**
- Create: `src/main/java/com/rishi/cobbie/action/MiningController.java`
- Test: `src/test/java/com/rishi/cobbie/action/MiningControllerTest.java`

**Interfaces:**
- Consumes: `BlockPos`.
- Produces: `MiningController.begin/advance/cancel/snapshot` for Task M2.

- [ ] **Step 1: Write the failing unit tests**

Create `src/test/java/com/rishi/cobbie/action/MiningControllerTest.java`:

```java
package com.rishi.cobbie.action;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiningControllerTest {

    @Test
    void blockSurvivesUntilAccumulatedProgressReachesOne() {
        MiningController controller = new MiningController();
        controller.begin(new BlockPos(1, 2, 3));

        MiningController.Tick first = controller.advance(0.20F);
        assertFalse(first.complete());
        assertEquals(0.20F, first.progress(), 0.0001F);
        assertEquals(2, first.crackStage());

        MiningController.Tick second = controller.advance(0.20F);
        assertFalse(second.complete());
        assertEquals(0.40F, second.progress(), 0.0001F);

        MiningController.Tick last = controller.advance(0.60F);
        assertTrue(last.complete());
        assertEquals(1.0F, last.progress(), 0.0001F);
        assertEquals(9, last.crackStage());
    }

    @Test
    void crackStageIsClampedLikeVanilla() {
        MiningController controller = new MiningController();
        controller.begin(new BlockPos(4, 5, 6));

        assertEquals(0, controller.advance(0.09F).crackStage());
        assertEquals(1, controller.advance(0.01F).crackStage());
        for (int i = 0; i < 20; i++) controller.advance(0.10F);

        assertEquals(1.0F, controller.snapshot().progress(), 0.0001F);
        assertEquals(9, controller.snapshot().crackStage());
        assertEquals(MiningController.Status.COMPLETE, controller.snapshot().status());
    }

    @Test
    void beginningAnotherTargetStartsFromZero() {
        MiningController controller = new MiningController();
        controller.begin(new BlockPos(1, 2, 3));
        controller.advance(0.90F);

        controller.begin(new BlockPos(7, 8, 9));

        assertEquals(new BlockPos(7, 8, 9), controller.snapshot().target());
        assertEquals(0.0F, controller.snapshot().progress(), 0.0001F);
        assertEquals(0, controller.snapshot().crackStage());
        assertEquals(MiningController.Status.MINING, controller.snapshot().status());
    }

    @Test
    void cancellationClearsTargetProgressAndStage() {
        MiningController controller = new MiningController();
        controller.begin(new BlockPos(1, 2, 3));
        controller.advance(0.50F);

        controller.cancel();

        assertNull(controller.snapshot().target());
        assertEquals(0.0F, controller.snapshot().progress(), 0.0001F);
        assertEquals(0, controller.snapshot().crackStage());
        assertEquals(MiningController.Status.CANCELLED, controller.snapshot().status());
    }
}
```

- [ ] **Step 2: Run the test and verify the expected failure**

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-a-mining
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests com.rishi.cobbie.action.MiningControllerTest --no-daemon
```

Expected: compilation fails with `cannot find symbol: class MiningController`.

- [ ] **Step 3: Implement the minimal controller**

Create `src/main/java/com/rishi/cobbie/action/MiningController.java`:

```java
package com.rishi.cobbie.action;

import net.minecraft.core.BlockPos;

/** Server-thread mining progress. The world supplies the vanilla per-tick delta. */
public final class MiningController {

    public enum Status { IDLE, MINING, COMPLETE, CANCELLED }

    public record Snapshot(BlockPos target, float progress, int crackStage, Status status) {}

    public record Tick(float progress, int crackStage, boolean complete) {}

    private BlockPos target;
    private float progress;
    private int crackStage;
    private Status status = Status.IDLE;

    public void begin(BlockPos target) {
        if (target == null) throw new IllegalArgumentException("mining target is required");
        this.target = target.immutable();
        this.progress = 0.0F;
        this.crackStage = 0;
        this.status = Status.MINING;
    }

    public Tick advance(float progressThisTick) {
        if (status != Status.MINING || target == null) {
            throw new IllegalStateException("no mining session is active");
        }
        if (progressThisTick > 0.0F) {
            progress = Math.min(1.0F, progress + progressThisTick);
        }
        crackStage = Math.min(9, (int) (progress * 10.0F));
        if (progress >= 1.0F) status = Status.COMPLETE;
        return new Tick(progress, crackStage, status == Status.COMPLETE);
    }

    public void cancel() {
        target = null;
        progress = 0.0F;
        crackStage = 0;
        status = Status.CANCELLED;
    }

    public Snapshot snapshot() {
        return new Snapshot(target, progress, crackStage, status);
    }
}
```

- [ ] **Step 4: Run the test and verify it passes**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests com.rishi.cobbie.action.MiningControllerTest --no-daemon
```

Expected: `4 tests`, `0 failed`.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/rishi/cobbie/action/MiningController.java src/test/java/com/rishi/cobbie/action/MiningControllerTest.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Add server-side mining progress state"
```

### Task M2: Serialize FakePlayer mining and prove mid-break/crack behavior

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/actor/FakeActor.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java` (main thread only)
- Create: `src/gametest/java/com/rishi/cobbie/gametest/CobbieMiningFidelityTest.java`
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieGameTests.java` (main thread only)

**Interfaces:**
- Consumes: `MiningController` from M1; `ServerLevel.destroyBlockProgress`; `BlockState.getDestroyProgress`.
- Produces: `FakeActor.Lease`; `CobbieEntity.miningSnapshot()`; multi-tick `MINE` execution.

- [ ] **Step 1: Write a gametest that fails against instant destruction**

Create `src/gametest/java/com/rishi/cobbie/gametest/CobbieMiningFidelityTest.java`:

```java
package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

public final class CobbieMiningFidelityTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "mining", true);
            CobbieTestSupport.permit(server, "collection", false);
            CobbieTestSupport.elapsed(server, 20);

            blockSurvivesMidBreak(server);
        }
    }

    private static void blockSurvivesMidBreak(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            return null;
        });
        BlockPos target = stoneBeside(server);
        long before = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());

        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("mine one stone", List.of(new ActionIntent(ActionVocabulary.MINE,
                        "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
        require(refusal == null, "mine was refused: " + refusal);

        try {
            server.waitFor(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                return body.isBusy() && body.getMainHandItem().is(Items.STONE_PICKAXE);
            }, 40);
        } catch (Throwable failure) {
            throw new AssertionError("mining never entered a multi-tick session", failure);
        }

        require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
                "the stone vanished before a mid-break observation");
        require(server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId()) > before,
                "the mine did not create a plan");

        try {
            server.waitFor(s -> s.overworld().getBlockState(target).isAir(), 200);
        } catch (Throwable failure) {
            throw new AssertionError("the stone never finished mining", failure);
        }
    }

    private static BlockPos stoneBeside(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos[] candidates = {cobbie.blockPosition().east(), cobbie.blockPosition().west(),
                    cobbie.blockPosition().north(), cobbie.blockPosition().south()};
            for (BlockPos spot : candidates) {
                if (!s.overworld().getBlockState(spot).isAir()
                        || !s.overworld().getBlockState(spot.above()).isAir()) continue;
                CobbieTestSupport.command(s, "setblock " + spot.getX() + " " + spot.getY() + " "
                        + spot.getZ() + " minecraft:stone");
                return spot;
            }
            throw new AssertionError("no free square beside Cobbie at " + cobbie.blockPosition());
        });
    }

    private static void clear(CobbieEntity cobbie) {
        cobbie.cancelTask("mining fidelity setup");
        cobbie.interrupt();
        for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
            cobbie.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
        }
        cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        cobbie.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        cobbie.setTarget(null);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
```

- [ ] **Step 2: Run the gametest and verify it fails on baseline behavior**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=MiningFidelity --no-build-cache --rerun-tasks
```

Expected: `CobbieMiningFidelityTest FAILED` with `mining never entered a multi-tick session` or `the stone vanished before a mid-break observation`.

- [ ] **Step 3: Add the bounded FakePlayer lease**

Add `import java.util.List;`, `import java.util.Set;`, and `import java.util.function.Predicate;` to `FakeActor.java`. Then add this nested class and factory before its final closing brace. The static active set serializes the one cached actor per level across all Cobbie bodies.

```java
private static final java.util.Set<FakePlayer> ACTIVE_LEASES =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

public static Lease lease(CobbieEntity body, ServerLevel level, ItemStack held,
                          ItemStack offHand, Vec3 aim) {
    if (body == null || level == null || held == null) {
        throw new IllegalArgumentException("body, level, and held stack are required");
    }
    FakePlayer actor = actorFor(level);
    if (actor.isUsingItem() || !ACTIVE_LEASES.add(actor)) {
        throw new IllegalStateException("the Cobbie actor is already in use");
    }
    try {
        return new Lease(actor, body, held, offHand == null ? ItemStack.EMPTY : offHand, aim);
    } catch (RuntimeException failure) {
        ACTIVE_LEASES.remove(actor);
        throw failure;
    }
}

public static final class Lease implements AutoCloseable {
    private final FakePlayer actor;
    private final ItemStack previousMain;
    private final ItemStack previousOff;
    private final List<ItemStack> previousInventory = new java.util.ArrayList<>();
    private final Vec3 previousPosition;
    private final float previousYaw;
    private final float previousPitch;
    private final boolean previousOnGround;
    private final boolean previousInstabuild;
    private final boolean previousInvulnerable;
    private final boolean previousMayFly;
    private final boolean previousFlying;
    private final ItemStack initialMain;
    private final ItemStack initialOff;
    private boolean closed;

    private Lease(FakePlayer actor, CobbieEntity body, ItemStack held,
                  ItemStack offHand, Vec3 aim) {
        this.actor = actor;
        previousMain = actor.getItemInHand(InteractionHand.MAIN_HAND).copy();
        previousOff = actor.getItemInHand(InteractionHand.OFF_HAND).copy();
        for (int slot = 0; slot < actor.getInventory().getContainerSize(); slot++) {
            previousInventory.add(actor.getInventory().getItem(slot).copy());
        }
        previousPosition = actor.position();
        previousYaw = actor.getYRot();
        previousPitch = actor.getXRot();
        previousOnGround = actor.onGround();
        previousInstabuild = actor.getAbilities().instabuild;
        previousInvulnerable = actor.getAbilities().invulnerable;
        previousMayFly = actor.getAbilities().mayfly;
        previousFlying = actor.getAbilities().flying;
        initialMain = held.copy();
        initialOff = offHand.copy();

        actor.setPos(body.getX(), body.getY(), body.getZ());
        actor.setOnGround(body.onGround());
        actor.setYRot(body.getYRot());
        actor.setXRot(body.getXRot());
        actor.getAbilities().instabuild = false;
        actor.getAbilities().invulnerable = false;
        actor.getAbilities().mayfly = false;
        actor.getAbilities().flying = false;
        actor.setItemInHand(InteractionHand.MAIN_HAND, held.copy());
        actor.setItemInHand(InteractionHand.OFF_HAND, offHand.copy());
        if (aim != null) {
            Vec3 eye = actor.getEyePosition();
            double dx = aim.x - eye.x;
            double dy = aim.y - eye.y;
            double dz = aim.z - eye.z;
            double flat = Math.sqrt(dx * dx + dz * dz);
            actor.setYRot((float) (Math.atan2(dz, dx) * 180.0 / Math.PI) - 90.0F);
            actor.setXRot((float) (-(Math.atan2(dy, flat) * 180.0 / Math.PI)));
        }
    }

    public FakePlayer actor() {
        return actor;
    }

    public void aim(float yaw, float pitch) {
        actor.setYRot(yaw);
        actor.setXRot(pitch);
    }

    public void stageAmmo(List<ItemStack> stacks) {
        int slot = 0;
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            while (slot < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE
                    && !actor.getInventory().getItem(slot).isEmpty()) slot++;
            if (slot >= net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE) {
                throw new IllegalStateException("not enough actor inventory space for ammunition");
            }
            actor.getInventory().setItem(slot++, stack.copy());
        }
    }

    public int ammoCount(java.util.function.Predicate<ItemStack> filter) {
        int count = 0;
        for (int slot = 0; slot < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE; slot++) {
            ItemStack stack = actor.getInventory().getItem(slot);
            if (!stack.isEmpty() && filter.test(stack)) count += stack.getCount();
        }
        ItemStack off = actor.getItemInHand(InteractionHand.OFF_HAND);
        if (!off.isEmpty() && filter.test(off)) count += off.getCount();
        return count;
    }

    public ItemStack remainingMainHand() {
        return actor.getItemInHand(InteractionHand.MAIN_HAND).copy();
    }

    public ItemStack remainingOffHand() {
        return actor.getItemInHand(InteractionHand.OFF_HAND).copy();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            actor.stopUsingItem();
        } catch (RuntimeException ignored) {
            // Restoration below is mandatory even if a modded item throws during stop.
        } finally {
            try {
                actor.getCooldowns().removeCooldown(actor.getCooldowns().getCooldownGroup(initialMain));
                actor.getCooldowns().removeCooldown(actor.getCooldowns().getCooldownGroup(initialOff));
                actor.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                actor.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                for (int slot = 0; slot < previousInventory.size(); slot++) {
                    actor.getInventory().setItem(slot, previousInventory.get(slot).copy());
                }
                actor.setItemInHand(InteractionHand.MAIN_HAND, previousMain.copy());
                actor.setItemInHand(InteractionHand.OFF_HAND, previousOff.copy());
                actor.getAbilities().instabuild = previousInstabuild;
                actor.getAbilities().invulnerable = previousInvulnerable;
                actor.getAbilities().mayfly = previousMayFly;
                actor.getAbilities().flying = previousFlying;
                actor.setPos(previousPosition.x, previousPosition.y, previousPosition.z);
                actor.setYRot(previousYaw);
                actor.setXRot(previousPitch);
                actor.setOnGround(previousOnGround);
            } finally {
                ACTIVE_LEASES.remove(actor);
            }
        }
    }
}
```

- [ ] **Step 4: Integrate mining into CobbieEntity on the server thread**

Add `import com.rishi.cobbie.action.MiningController;` to `CobbieEntity.java`. Add fields beside the existing action state:

```java
private final MiningController mining = new MiningController();
private FakeActor.Lease miningLease;
private Block miningExpectedBlock;
```

Add these methods near `startMine`:

```java
private ActionOutcome beginMining(BlockPos pos) {
    if (!(level() instanceof ServerLevel serverLevel)) {
        return ActionOutcome.fail(ActionVocabulary.MINE, "no server world");
    }
    BlockState state = serverLevel.getBlockState(pos);
    if (state.isAir()) return ActionOutcome.fail(ActionVocabulary.MINE, "nothing there any more");
    if (PROTECTED.contains(state.getBlock())) {
        return ActionOutcome.fail(ActionVocabulary.MINE, "I will not break " + blockId(state));
    }
    if (this.blockPosition().distSqr(pos) > reachSquared()) {
        return ActionOutcome.fail(ActionVocabulary.MINE, describe(pos) + " is out of reach");
    }
    if (pos.equals(this.blockPosition().below())) {
        String fatal = fatalDigNote(pos);
        if (fatal != null) return ActionOutcome.fail(ActionVocabulary.MINE, fatal);
    }
    float hardness = state.getDestroySpeed(serverLevel, pos);
    if (hardness < 0) return ActionOutcome.fail(ActionVocabulary.MINE, blockId(state) + " cannot be broken");
    String refusal = breakRefusal(state, blockId(state), hardness);
    if (refusal != null) return ActionOutcome.fail(ActionVocabulary.MINE, refusal);

    ItemStack tool = equipBestToolFor(state);
    mining.begin(pos);
    miningExpectedBlock = state.getBlock();
    try {
        miningLease = FakeActor.lease(this, serverLevel, tool, ItemStack.EMPTY, Vec3.atCenterOf(pos));
        state.attack(serverLevel, pos, miningLease.actor());
        serverLevel.destroyBlockProgress(this.getId(), pos, 0);
        return null;
    } catch (RuntimeException failure) {
        closeMiningLease();
        mining.cancel();
        return ActionOutcome.fail(ActionVocabulary.MINE,
                "could not start mining (" + failure.getClass().getSimpleName() + ")");
    }
}

private ActionOutcome mineTick() {
    if (!(level() instanceof ServerLevel serverLevel) || miningLease == null) {
        interrupt();
        return ActionOutcome.fail(ActionVocabulary.MINE, "lost the mining actor");
    }
    BlockPos pos = mining.snapshot().target();
    if (pos == null) {
        interrupt();
        return ActionOutcome.fail(ActionVocabulary.MINE, "lost the mining target");
    }
    BlockState state = serverLevel.getBlockState(pos);
    if (state.getBlock() != miningExpectedBlock) {
        interrupt();
        return ActionOutcome.fail(ActionVocabulary.MINE, "the block changed while I was mining it");
    }
    float delta = state.getDestroyProgress(miningLease.actor(), serverLevel, pos);
    int previousStage = mining.snapshot().crackStage();
    MiningController.Tick tick = mining.advance(delta);
    if (tick.crackStage() != previousStage || tick.complete()) {
        serverLevel.destroyBlockProgress(this.getId(), pos, tick.complete() ? -1 : tick.crackStage());
    }
    if (!tick.complete()) return null;

    ActionOutcome outcome = mineBlock(pos);
    clearActive();
    return outcome;
}

private void closeMiningLease() {
    if (miningLease != null) {
        try {
            miningLease.close();
        } finally {
            miningLease = null;
        }
    }
    miningExpectedBlock = null;
}

public MiningController.Snapshot miningSnapshot() {
    return mining.snapshot();
}
```

The stage comparison reads the prior stage before `advance`, matching vanilla's changed-stage packet rule.

Replace the in-reach return in `startMine` with an asynchronous hand-off:

```java
ActionOutcome outcome = beginMining(pos);
if (outcome == null) {
    active = intent;
    activeTarget = null;
    workTarget = pos;
    navigatingForAction = false;
    activeDeadlineTick = this.tickCount + STEP_DEADLINE_TICKS;
}
return outcome;
```

Replace the `MINE` branch in `performNow`:

```java
case ActionVocabulary.MINE -> beginMining(work);
```

Add the multi-tick dispatch before the attack branch in `driveStep`:

```java
if (ActionVocabulary.MINE.equals(verb)) return mineTick();
```

Make `clearActive` and `interrupt` release the lease and reset progress:

```java
private void clearActive() {
    closeMiningLease();
    mining.cancel();
    active = null;
    activeTarget = null;
    workTarget = null;
    navigatingForAction = false;
}
```

Add the same two calls at the start of `interrupt()`:

```java
closeMiningLease();
mining.cancel();
```

Call `interrupt()` at the start of `die(DamageSource source)` before `super.die(source)` so a dying body cannot leave a live lease.

- [ ] **Step 5: Register the gametest**

Add `new CobbieMiningFidelityTest()` immediately after `new CobbieMineTest()` in `CobbieGameTests.ALL`.

- [ ] **Step 6: Compile and run the focused proof**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=MiningFidelity --no-build-cache --rerun-tasks
```

Expected: compilation passes; the stone survives the mid-break read and later becomes air; `CobbieMiningFidelityTest ok`.

- [ ] **Step 7: Add the crack-stage assertion**

Add this method to `CobbieMiningFidelityTest` and call it after `blockSurvivesMidBreak(server)`:

```java
private static void crackStageAdvances(TestServerContext server) {
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        clear(cobbie);
        cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
        return null;
    });
    BlockPos target = stoneBeside(server);
    String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .offerPlan("mine with visible progress", List.of(new ActionIntent(ActionVocabulary.MINE,
                    "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
    require(refusal == null, "mine was refused: " + refusal);

    try {
        server.waitFor(s -> {
            var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot();
            return snapshot.target() != null && snapshot.progress() > 0.15F;
        }, 60);
    } catch (Throwable failure) {
        throw new AssertionError("no partial mining progress was observed", failure);
    }
    var partial = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot());
    require(partial.crackStage() > 0 && partial.crackStage() < 10,
            "expected a partial crack stage, got " + partial);
    require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
            "the block disappeared while the crack stage was partial");

    try {
        server.waitFor(s -> s.overworld().getBlockState(target).isAir(), 200);
    } catch (Throwable failure) {
        throw new AssertionError("the visibly cracking block never broke", failure);
    }
    require(server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot().target() == null),
            "mining state survived completion");
}
```

- [ ] **Step 8: Run the expanded proof**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=MiningFidelity --no-build-cache --rerun-tasks
```

Expected: both cases pass; partial progress has stage `1..9`, and completion clears the snapshot.

- [ ] **Step 9: Commit**

```bash
git add src/main/java/com/rishi/cobbie/actor/FakeActor.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/gametest/java/com/rishi/cobbie/gametest/CobbieMiningFidelityTest.java src/gametest/java/com/rishi/cobbie/gametest/CobbieGameTests.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Drive mining through real per-tick progress"
```

### Task M3: Prove tool speed, cancellation reset, and exactly-once durability

**Files:**
- Test: `src/gametest/java/com/rishi/cobbie/gametest/CobbieMiningFidelityTest.java`

**Interfaces:**
- Consumes: M2 `miningSnapshot()` and multi-tick `MINE`.
- Produces: the complete mining acceptance matrix required by the spec.

- [ ] **Step 1: Add the remaining acceptance tests**

Add `import net.minecraft.world.item.Item;` and these methods to `CobbieMiningFidelityTest`. The final `runTest` sequence after setup is exactly:

```java
blockSurvivesMidBreak(server);
crackStageAdvances(server);
correctToolChangesDuration(server);
cancellationResetsProgress(server);
completionWearsTheToolExactlyOnce(server);
```

```java
private static void correctToolChangesDuration(TestServerContext server) {
    int woodenTicks = mineWith(server, Items.WOODEN_PICKAXE);
    int diamondTicks = mineWith(server, Items.DIAMOND_PICKAXE);
    require(diamondTicks < woodenTicks,
            "diamond pickaxe took " + diamondTicks + " ticks; wooden took " + woodenTicks);
}

private static void cancellationResetsProgress(TestServerContext server) {
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        clear(cobbie);
        cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
        return null;
    });
    BlockPos target = stoneBeside(server);
    offerMine(server, target);

    try {
        server.waitFor(s -> {
            var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot();
            return snapshot.target() != null && snapshot.progress() > 0.20F;
        }, 60);
    } catch (Throwable failure) {
        throw new AssertionError("mining did not reach a cancellable partial state", failure);
    }
    server.computeOnServer(s -> {
        CobbieTestSupport.cobbie(s).orElseThrow().cancelTask("owner interrupted mining");
        return null;
    });
    try {
        server.waitFor(s -> !CobbieTestSupport.cobbie(s).orElseThrow().isBusy(), 40);
    } catch (Throwable failure) {
        throw new AssertionError("mining stayed busy after cancellation", failure);
    }
    require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
            "cancellation broke the block");
    require(server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot().target() == null),
            "cancellation retained a mining target");

    offerMine(server, target);
    try {
        server.waitFor(s -> {
            var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot();
            return snapshot.target() != null;
        }, 40);
    } catch (Throwable failure) {
        throw new AssertionError("the restarted mine never began", failure);
    }
    float restarted = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot().progress());
    require(restarted < 0.20F, "the restarted mine resumed at " + restarted + " instead of zero");
    try {
        server.waitFor(s -> s.overworld().getBlockState(target).isAir(), 200);
    } catch (Throwable failure) {
        throw new AssertionError("the restarted mine never completed", failure);
    }
}

private static void completionWearsTheToolExactlyOnce(TestServerContext server) {
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        clear(cobbie);
        cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
        return null;
    });
    BlockPos target = stoneBeside(server);
    offerMine(server, target);
    try {
        server.waitFor(s -> s.overworld().getBlockState(target).isAir()
                && !CobbieTestSupport.cobbie(s).orElseThrow().isBusy(), 200);
    } catch (Throwable failure) {
        throw new AssertionError("the durability mine never settled", failure);
    }
    int afterBreak = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().getMainHandItem().getDamageValue());
    require(afterBreak == 1, "one broken stone must wear one point, got " + afterBreak);
    CobbieTestSupport.elapsed(server, 40);
    int later = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().getMainHandItem().getDamageValue());
    require(later == 1, "the completed tool kept wearing after the block was gone: " + later);
}

private static int mineWith(TestServerContext server, Item tool) {
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        clear(cobbie);
        cobbie.addItem(new ItemStack(tool));
        return null;
    });
    BlockPos target = stoneBeside(server);
    int started = server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount);
    offerMine(server, target);
    try {
        server.waitFor(s -> s.overworld().getBlockState(target).isAir()
                && !CobbieTestSupport.cobbie(s).orElseThrow().isBusy(), 300);
    } catch (Throwable failure) {
        throw new AssertionError("mining with " + tool + " never settled", failure);
    }
    return server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount) - started;
}

private static void offerMine(TestServerContext server, BlockPos target) {
    String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .offerPlan("mine the stone", List.of(new ActionIntent(ActionVocabulary.MINE,
                    "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
    require(refusal == null, "mine was refused: " + refusal);
}
```

- [ ] **Step 2: Run the complete mining proof**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=MiningFidelity,Mine,ToolChoice --no-build-cache --rerun-tasks
```

Expected: `CobbieMiningFidelityTest`, `CobbieMineTest`, and `CobbieToolChoiceTest` all pass; diamond is faster than wood, cancellation restarts below `0.20`, and damage remains exactly `1`.

- [ ] **Step 3: Run the unit suite**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test --no-daemon
```

Expected: `389 tests`, `0 failed`, `6 skipped` (385 baseline plus four `MiningControllerTest` methods).

- [ ] **Step 4: Commit**

```bash
git add src/gametest/java/com/rishi/cobbie/gametest/CobbieMiningFidelityTest.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Prove mining speed cancellation and durability"
```

### Task M4: Release 0.91.0 — mining fidelity

**Files:**
- Merge: `parity/track-a-mining`
- Modify: `gradle.properties`
- Create: `RELEASE-0.91.0.md`
- Modify: `docs/PLAYER-CAPABILITIES.md`

**Interfaces:**
- Consumes: reviewed, green mining branch.
- Produces: locally merged, verified, built, and installed Cobbie `0.91.0`.

- [ ] **Step 1: Review and merge the mining branch**

```bash
cd /c/Users/rishi/Agent/cobbie
git diff 1f14873...parity/track-a-mining -- src/main/java/com/rishi/cobbie/actor/FakeActor.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/main/java/com/rishi/cobbie/action/MiningController.java src/gametest/java/com/rishi/cobbie/gametest/CobbieMiningFidelityTest.java src/gametest/java/com/rishi/cobbie/gametest/CobbieGameTests.java src/test/java/com/rishi/cobbie/action/MiningControllerTest.java
git merge --no-ff parity/track-a-mining -m "Merge practical parity: mining fidelity"
```

Reject the diff if durability is charged before completion, FakePlayer is used for the crack entity id, cancellation retains progress, or a success lacks world evidence.

- [ ] **Step 2: Run merged-tree verification**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Mine,ToolChoice,MiningFidelity,Initiative,Opportunity --no-build-cache --rerun-tasks
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest --no-build-cache --rerun-tasks
```

Expected: `389` unit tests pass with `6` skipped; all focused classes pass; full client result is `84 passed, 2 failed of 86`, with only `CobbieSmokeTest` and `CobbieChatTest` failing solely for no configured brain.

- [ ] **Step 3: Bump the version and close the mining capability row**

Change only `mod_version=0.90.0` to `mod_version=0.91.0` in `gradle.properties`.

Replace the `Real breaking progress (hardness, no instant-pop)` row with:

```markdown
| Real breaking progress (hardness, no instant-pop) | `ServerLevel.destroyBlockProgress(int, BlockPos, int)`, `BlockState.getDestroyProgress(Player, BlockGetter, BlockPos)`, `Player.getDestroySpeed(BlockState)` | **yes.** Cobbie owns a per-target session, advances vanilla destroy progress on the server thread, sends crack stages under Cobbie's entity id, resets on cancellation/target change/death/dimension change, and calls the existing harvest/wear path exactly once at completion. `CobbieMiningFidelityTest` proves mid-break survival, stage advancement, tool-speed difference, cancellation reset, and one durability point; `CobbieToolChoiceTest` remains the harvest-tool oracle. | nothing | done |
```

Replace remainder item 1 with:

```markdown
1. **Blocks break with real progress.** `CobbieMiningFidelityTest` proves the block survives mid-swing, the crack stage advances, the correct tool changes duration, cancellation starts from zero, and completion wears exactly one point.
```

- [ ] **Step 4: Write the release note**

Create `RELEASE-0.91.0.md` with this exact evidence structure:

```markdown
# Cobbie 0.91.0: blocks break like a player's

## Outcome

Mining is a Cobbie-owned server-thread session. The target persists across ticks, vanilla destroy progress drives crack stages and duration, cancellation resets the session, and the existing harvest path runs exactly once at completion.

## Implementation

- `MiningController` owns target, progress, stage, completion, and reset.
- `FakeActor.Lease` supplies a survival-mode player view for vanilla progress arithmetic and restores all borrowed actor state.
- `CobbieEntity` serializes the session through `driveStep`, uses its own entity id for crack packets, and closes the lease on every terminal path.

## Verified

| what | result |
|---|---|
| `JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon` | 389 tests, 0 failed, 6 skipped; gametest compilation passed |
| `runClientGameTest -PcobbieTests=Mine,ToolChoice,MiningFidelity` | 3 passed of 3 |
| `runClientGameTest --no-build-cache --rerun-tasks` | 84 passed, 2 failed of 86; only brain-gated Smoke/Chat remained |
| mid-break/crack/speed/cancel/durability assertions | all passed in `CobbieMiningFidelityTest` |

## Limits

Creative-mode instant break is deliberately not granted to the FakePlayer. Structural mining exclusions and all non-Track-A parity work remain unchanged.

## Rollback

`mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.91.0.jar" "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.91.0.jar" && mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.90.0.jar" "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.90.0.jar"`
```

- [ ] **Step 5: Commit release metadata**

```bash
git add gradle.properties RELEASE-0.91.0.md docs/PLAYER-CAPABILITIES.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Cobbie 0.91.0: blocks break like a player's"
```

- [ ] **Step 6: Build and validate the exact artifact**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew build --no-daemon
unzip -p build/libs/cobbie-0.91.0.jar fabric.mod.json
sha256sum build/libs/cobbie-0.91.0.jar
```

Expected: build passes; metadata names `cobbie` version `0.91.0`; the jar exists at that exact path.

- [ ] **Step 7: Lock-gate, park, install, and audit**

```bash
cd /c/Users/rishi/AppData/Roaming/.minecraft/mods
mv cobbie-0.90.0.jar cobbie-0.90.0.jar.locktest
mv cobbie-0.90.0.jar.locktest cobbie-0.90.0.jar
mkdir -p _parked
mv cobbie-0.90.0.jar _parked/cobbie-0.90.0.jar
cp /c/Users/rishi/Agent/cobbie/build/libs/cobbie-0.91.0.jar .
sha256sum cobbie-0.91.0.jar
find . -maxdepth 1 -type f -name 'cobbie-*.jar' -print
```

Expected: the lock renames succeed; exactly one line prints, `./cobbie-0.91.0.jar`; its SHA-256 matches the built jar. Run the `modcheck` skill for the all-mod Fabric-id audit. If the game lock is held, stop with the jar still in `build/libs/` and do not call deployment complete.

---

# Release 0.92.0 — Continuous Use, Ranged, and Throwables

Before Task R1, bring the released mining integration into the ranged worktree:

```bash
cd /c/Users/rishi/Agent/cobbie-worktrees/track-a-ranged
git merge master --no-edit
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test --no-daemon
```

Expected: the merge contains `FakeActor.Lease`, `MiningController`, and the 0.91.0 version; `389` tests pass with `6` skipped.

### Task R1: Add request, timing, and ballistic-aim primitives

**Files:**
- Create: `src/main/java/com/rishi/cobbie/action/RangedUseRequest.java`
- Create: `src/main/java/com/rishi/cobbie/action/UseSession.java`
- Create: `src/main/java/com/rishi/cobbie/action/BallisticAim.java`
- Create: `src/main/java/com/rishi/cobbie/action/RangedItems.java`
- Test: `src/test/java/com/rishi/cobbie/action/RangedUseRequestTest.java`
- Test: `src/test/java/com/rishi/cobbie/action/UseSessionTest.java`
- Test: `src/test/java/com/rishi/cobbie/action/BallisticAimTest.java`

**Interfaces:**
- Consumes: existing `ActionIntent` and `ItemStack`; verified 26.3 charge/speed/gravity constants.
- Produces: the fixed request/session/aim/item-classification interfaces used by every ranged task.

- [ ] **Step 1: Write the failing request tests**

Create `src/test/java/com/rishi/cobbie/action/RangedUseRequestTest.java`:

```java
package com.rishi.cobbie.action;

import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RangedUseRequestTest {

    @Test
    void absentTokensMeanFullChargeAndBodyFacing() {
        RangedUseRequest request = RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, Items.BOW.toString(), 0, 0, 0, ""));

        assertEquals(0, request.chargeTicks());
        assertNull(request.entityUuid());
        assertFalse(request.hasBlockAim());
    }

    @Test
    void explicitChargeAndEntityAreParsedExactlyOnce() {
        UUID target = UUID.fromString("11111111-2222-3333-4444-555555555555");
        RangedUseRequest request = RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, Items.CROSSBOW.toString(), 3, 4, 5,
                "charge=12;entity=" + target));

        assertEquals(12, request.chargeTicks());
        assertEquals(target, request.entityUuid());
        assertTrue(request.hasBlockAim());
        assertEquals(3, request.x());
        assertEquals(4, request.y());
        assertEquals(5, request.z());
    }

    @Test
    void malformedChargeAndEntityTokensAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, Items.BOW.toString(), 0, 0, 0, "charge=abc")));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, Items.BOW.toString(), 0, 0, 0, "charge=0")));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, Items.BOW.toString(), 0, 0, 0, "charge=72001")));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, Items.BOW.toString(), 0, 0, 0, "entity=not-a-uuid")));
    }

    @Test
    void unrelatedDataRemainsCompatibleWithEntityInteraction() {
        RangedUseRequest request = RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, Items.SHEARS.toString(), 0, 0, 0, "sheep"));

        assertEquals(0, request.chargeTicks());
        assertNull(request.entityUuid());
        assertFalse(request.hasBlockAim());
    }
}
```

- [ ] **Step 2: Write the failing use-session tests**

Create `src/test/java/com/rishi/cobbie/action/UseSessionTest.java`:

```java
package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UseSessionTest {

    @Test
    void chargeAdvancesAcrossTicksAndReportsRemainingTime() {
        UseSession session = new UseSession();
        session.start(72000, 20);

        UseSession.Tick first = session.tick();
        assertEquals(1, first.elapsedTicks());
        assertEquals(71999, first.remainingTicks());
        assertFalse(first.release());

        for (int i = 1; i < 20; i++) session.tick();
        UseSession.Tick release = session.tick();

        assertEquals(20, release.elapsedTicks());
        assertEquals(71980, release.remainingTicks());
        assertTrue(release.release());
        assertEquals(UseSession.Status.READY, session.status());
    }

    @Test
    void releaseCanHappenOnlyOnce() {
        UseSession session = new UseSession();
        session.start(100, 5);
        for (int i = 0; i < 5; i++) session.tick();

        session.release();
        assertEquals(UseSession.Status.RELEASED, session.status());
        assertThrows(IllegalStateException.class, session::release);
        assertFalse(session.tick().release());
    }

    @Test
    void cancellationClearsElapsedTimeAndCannotRelease() {
        UseSession session = new UseSession();
        session.start(100, 10);
        session.tick();
        session.tick();

        session.cancel();

        assertEquals(UseSession.Status.CANCELLED, session.status());
        assertEquals(0, session.elapsedTicks());
        assertThrows(IllegalStateException.class, session::release);
    }

    @Test
    void invalidDurationsAndChargeTargetsAreRejected() {
        UseSession session = new UseSession();
        assertThrows(IllegalArgumentException.class, () -> session.start(0, 1));
        assertThrows(IllegalArgumentException.class, () -> session.start(10, 0));
        assertThrows(IllegalArgumentException.class, () -> session.start(10, 11));
    }
}
```

- [ ] **Step 3: Write the failing aim tests**

Create `src/test/java/com/rishi/cobbie/action/BallisticAimTest.java`:

```java
package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BallisticAimTest {

    @Test
    void levelArrowTargetUsesTheLowArc() {
        BallisticAim aim = BallisticAim.between(10.0, 0.0, 0.0, 3.0, 0.05);

        assertEquals(-90.0F, aim.yaw(), 0.001F);
        assertEquals(-1.592369F, aim.pitch(), 0.001F);
    }

    @Test
    void pearlAndHigherTargetUseTheirOwnSpeedAndGravity() {
        BallisticAim pearl = BallisticAim.between(6.0, 0.0, 0.0, 1.5, 0.03);
        BallisticAim higher = BallisticAim.between(10.0, 3.0, 0.0, 3.0, 0.05);

        assertEquals(-2.294283F, pearl.pitch(), 0.001F);
        assertEquals(-18.305134F, higher.pitch(), 0.001F);
    }

    @Test
    void zeroGravityIsAStraightLineAndUnreachableTargetsFail() {
        BallisticAim straight = BallisticAim.between(10.0, 2.0, 0.0, 3.0, 0.0);
        assertEquals((float) -Math.toDegrees(Math.atan2(2.0, 10.0)), straight.pitch(), 0.001F);
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(100.0, 0.0, 0.0, 1.0, 0.05));
    }
}
```

- [ ] **Step 4: Run the tests and verify the expected compile failures**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests com.rishi.cobbie.action.RangedUseRequestTest --tests com.rishi.cobbie.action.UseSessionTest --tests com.rishi.cobbie.action.BallisticAimTest --no-daemon
```

Expected: compilation fails on `RangedUseRequest`, `UseSession`, and `BallisticAim`.

- [ ] **Step 5: Implement the request parser**

Create `src/main/java/com/rishi/cobbie/action/RangedUseRequest.java`:

```java
package com.rishi.cobbie.action;

import com.rishi.cobbie.action.ActionIntent;

import java.util.UUID;

public record RangedUseRequest(int x, int y, int z, UUID entityUuid, int chargeTicks) {

    public static RangedUseRequest parse(ActionIntent intent) {
        if (intent == null) throw new IllegalArgumentException("ranged intent is required");
        Integer requestedCharge = null;
        UUID entity = null;
        String data = intent.data() == null ? "" : intent.data();
        for (String raw : data.split("[;,]")) {
            String token = raw.trim();
            if (token.isEmpty() || token.equalsIgnoreCase("ranged")) continue;
            if (token.startsWith("charge=")) {
                try {
                    requestedCharge = Integer.parseInt(token.substring("charge=".length()).trim());
                } catch (NumberFormatException failure) {
                    throw new IllegalArgumentException("charge must be a positive integer", failure);
                }
            } else if (token.startsWith("entity=")) {
                try {
                    entity = UUID.fromString(token.substring("entity=".length()).trim());
                } catch (IllegalArgumentException failure) {
                    throw new IllegalArgumentException("entity must be a UUID", failure);
                }
            }
        }
        if (requestedCharge != null && (requestedCharge <= 0 || requestedCharge > 72000)) {
            throw new IllegalArgumentException("charge must be between 1 and 72000 ticks");
        }
        return new RangedUseRequest(intent.x(), intent.y(), intent.z(), entity,
                requestedCharge == null ? 0 : requestedCharge);
    }

    public boolean hasBlockAim() {
        return x != 0 || y != 0 || z != 0;
    }
}
```

- [ ] **Step 6: Implement the timing state machine**

Create `src/main/java/com/rishi/cobbie/action/UseSession.java`:

```java
package com.rishi.cobbie.action;

public final class UseSession {

    public enum Status { IDLE, USING, READY, RELEASED, CANCELLED }

    public record Tick(int elapsedTicks, int remainingTicks, boolean release) {}

    private Status status = Status.IDLE;
    private int durationTicks;
    private int chargeTicks;
    private int elapsedTicks;

    public void start(int durationTicks, int chargeTicks) {
        if (durationTicks <= 0) throw new IllegalArgumentException("use duration must be positive");
        if (chargeTicks <= 0 || chargeTicks > durationTicks) {
            throw new IllegalArgumentException("charge target is outside the use duration");
        }
        this.durationTicks = durationTicks;
        this.chargeTicks = chargeTicks;
        this.elapsedTicks = 0;
        this.status = Status.USING;
    }

    public Tick tick() {
        if (status != Status.USING) {
            return new Tick(elapsedTicks, Math.max(0, durationTicks - elapsedTicks), false);
        }
        elapsedTicks++;
        int remaining = Math.max(0, durationTicks - elapsedTicks);
        if (elapsedTicks >= chargeTicks) status = Status.READY;
        return new Tick(elapsedTicks, remaining, status == Status.READY);
    }

    public void release() {
        if (status != Status.READY) throw new IllegalStateException("use is not ready to release");
        status = Status.RELEASED;
    }

    public void cancel() {
        durationTicks = 0;
        chargeTicks = 0;
        elapsedTicks = 0;
        status = Status.CANCELLED;
    }

    public Status status() {
        return status;
    }

    public int elapsedTicks() {
        return elapsedTicks;
    }
}
```

- [ ] **Step 7: Implement ballistic aim**

Create `src/main/java/com/rishi/cobbie/action/BallisticAim.java`:

```java
package com.rishi.cobbie.action;

public record BallisticAim(float yaw, float pitch) {

    public static BallisticAim between(double dx, double dy, double dz,
                                       double speed, double gravity) {
        if (speed <= 0.0 || gravity < 0.0) {
            throw new IllegalArgumentException("speed must be positive and gravity non-negative");
        }
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
        if (horizontal < 1.0E-9) {
            return new BallisticAim(0.0F, (float) (dy >= 0.0 ? -90.0 : 90.0));
        }
        double pitch;
        if (gravity == 0.0) {
            pitch = -Math.toDegrees(Math.atan2(dy, horizontal));
        } else {
            double speedSquared = speed * speed;
            double discriminant = speedSquared * speedSquared
                    - gravity * (gravity * horizontal * horizontal + 2.0 * dy * speedSquared);
            if (discriminant < 0.0) {
                throw new IllegalArgumentException("target is outside ballistic range");
            }
            double tangent = (speedSquared - Math.sqrt(discriminant)) / (gravity * horizontal);
            pitch = -Math.toDegrees(Math.atan(tangent));
        }
        return new BallisticAim((float) yaw, (float) pitch);
    }
}
```

- [ ] **Step 8: Implement item classification and vanilla constants**

Create `src/main/java/com/rishi/cobbie/action/RangedItems.java`:

```java
package com.rishi.cobbie.action;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileItem;
import net.minecraft.world.item.ThrowablePotionItem;
import net.minecraft.world.item.TridentItem;

public final class RangedItems {

    public enum Kind { BOW, CROSSBOW, TRIDENT, THROWABLE }

    private RangedItems() {}

    public static boolean isRanged(ItemStack stack) {
        return stack != null && !stack.isEmpty() && kindOf(stack) != null;
    }

    public static Kind kindOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        if (stack.getItem() instanceof BowItem) return Kind.BOW;
        if (stack.getItem() instanceof CrossbowItem) return Kind.CROSSBOW;
        if (stack.getItem() instanceof TridentItem) return Kind.TRIDENT;
        if (stack.getItem() instanceof ProjectileItem) return Kind.THROWABLE;
        return null;
    }

    public static int defaultChargeTicks(ItemStack stack, LivingEntity body) {
        return switch (kindOf(stack)) {
            case BOW -> BowItem.MAX_DRAW_DURATION;
            case CROSSBOW -> CrossbowItem.getChargeDuration(stack, body);
            case TRIDENT -> TridentItem.THROW_THRESHOLD_TIME;
            case THROWABLE -> 1;
            case null -> throw new IllegalArgumentException("not a ranged item");
        };
    }

    public static double speed(Kind kind, ItemStack stack, int chargeTicks) {
        return switch (kind) {
            case BOW -> 3.0 * BowItem.getPowerForTime(chargeTicks);
            case CROSSBOW -> isFirework(stack) ? 1.6 : 3.15;
            case TRIDENT -> 2.5;
            case THROWABLE -> stack.getItem() instanceof ThrowablePotionItem ? 0.5 : 1.5;
        };
    }

    public static double gravity(Kind kind, ItemStack stack) {
        return switch (kind) {
            case BOW, TRIDENT -> 0.05;
            case CROSSBOW -> isFirework(stack) ? 0.0 : 0.05;
            case THROWABLE -> 0.03;
        };
    }

    private static boolean isFirework(ItemStack stack) {
        ChargedProjectiles charged = stack.getOrDefault(DataComponents.CHARGED_PROJECTILES,
                ChargedProjectiles.EMPTY);
        return charged.contains(Items.FIREWORK_ROCKET);
    }
}
```

Classification deliberately uses `ProjectileItem`; the controller uses `ProjectileWeaponItem` directly for ammunition.

- [ ] **Step 9: Run the primitive tests**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests com.rishi.cobbie.action.RangedUseRequestTest --tests com.rishi.cobbie.action.UseSessionTest --tests com.rishi.cobbie.action.BallisticAimTest --no-daemon
```

Expected: `11 tests`, `0 failed`.

- [ ] **Step 10: Commit**

```bash
git add src/main/java/com/rishi/cobbie/action/RangedUseRequest.java src/main/java/com/rishi/cobbie/action/UseSession.java src/main/java/com/rishi/cobbie/action/BallisticAim.java src/main/java/com/rishi/cobbie/action/RangedItems.java src/test/java/com/rishi/cobbie/action/RangedUseRequestTest.java src/test/java/com/rishi/cobbie/action/UseSessionTest.java src/test/java/com/rishi/cobbie/action/BallisticAimTest.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Add continuous-use timing and ballistic aim"
```

### Task R2: Wire continuous use, prove bow charge/release, cancellation, aim, ammo, and cleanup

**Files:**
- Create: `src/main/java/com/rishi/cobbie/action/ContinuousUseController.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java` (main thread only)
- Modify: `src/main/java/com/rishi/cobbie/action/ActionIntent.java` (main thread only)
- Modify: `src/main/java/com/rishi/cobbie/action/ActionVocabulary.java` (main thread only)
- Modify: `src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java` (main thread only)
- Create: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java`
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieGameTests.java` (main thread only)

**Interfaces:**
- Consumes: R1 request/session/aim/item primitives; M2 `FakeActor.Lease`.
- Produces: `ContinuousUseController`; `CobbieEntity.useSnapshot()`; working `USE` routing for projectile items; exact bow lifecycle.

- [ ] **Step 1: Write the failing bow gametest**

Create `src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java`:

```java
package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.task.TaskPlan;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class CobbieRangedTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.permit(server, "collection", false);
            CobbieTestSupport.elapsed(server, 20);

            bowChargesReleasesAndCancelsCleanly(server);
        }
    }

    private static void bowChargesReleasesAndCancelsCleanly(TestServerContext server) {
        BlockPos anchor = reset(server);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.addItem(new ItemStack(Items.BOW));
            cobbie.addItem(new ItemStack(Items.ARROW, 10));
            return null;
        });
        UUID targetId = zombie(server, anchor.east(6));
        float healthBefore = server.computeOnServer(s -> {
            Entity target = entity(s, targetId);
            return target instanceof Zombie zombie ? zombie.getHealth() : 20.0F;
        });
        ActorState actorBefore = actorState(server);

        offerUse(server, Items.BOW, anchor.east(6), "charge=20");
        try {
            server.waitFor(s -> {
                var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().useSnapshot();
                return snapshot != null && snapshot.elapsedTicks() >= 5;
            }, 60);
        } catch (Throwable failure) {
            throw new AssertionError("the bow never charged across ticks", failure);
        }
        require(count(server, "minecraft:arrow") == 10,
                "charging consumed an arrow");
        require(projectiles(server).stream().noneMatch(Arrow.class::isInstance),
                "an arrow appeared before release");

        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().cancelTask("owner interrupted the draw");
            return null;
        });
        try {
            server.waitFor(s -> !CobbieTestSupport.cobbie(s).orElseThrow().isBusy(), 40);
        } catch (Throwable failure) {
            throw new AssertionError("the cancelled draw stayed busy", failure);
        }
        require(count(server, "minecraft:arrow") == 10,
                "cancellation consumed ammunition");
        require(actorState(server).equals(actorBefore),
                "cancelled FakePlayer session leaked state: before=" + actorBefore
                        + " after=" + actorState(server));
        require(server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().useSnapshot() == null),
                "cancelled use state survived");

        long before = offerUse(server, Items.BOW, anchor.east(6), "charge=20");
        TaskPlan plan = awaitPlan(server, before, 200);
        require(plan.status() == TaskPlan.Status.COMPLETED,
                "the released bow did not complete: " + plan.report());
        require(count(server, "minecraft:arrow") == 9,
                "one shot must consume exactly one arrow");
        Arrow arrow = projectiles(server).stream()
                .filter(Arrow.class::isInstance)
                .map(Arrow.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no arrow was spawned"));
        CobbieEntity owner = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
        require(arrow.getOwner() == owner,
                "the arrow is owned by " + arrow.getOwner() + ", not Cobbie");
        try {
            server.waitFor(s -> {
                Entity target = entity(s, targetId);
                return target == null || !target.isAlive()
                        || (target instanceof Zombie zombie && zombie.getHealth() < healthBefore);
            }, 200);
        } catch (Throwable failure) {
            throw new AssertionError("the aimed arrow did not hit the intended zombie", failure);
        }
    }

    private static BlockPos reset(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.cancelTask("ranged test reset");
            cobbie.interrupt();
            for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
                cobbie.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
            }
            cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            cobbie.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            cobbie.setTarget(null);
            return null;
        });
        BlockPos anchor = server.computeOnServer(s ->
                CobbieTestSupport.owner(s).blockPosition().offset(-2, 0, 0));
        CobbieTestSupport.stand(server, anchor);
        CobbieTestSupport.elapsed(server, 5);
        return anchor;
    }

    private static UUID zombie(TestServerContext server, BlockPos at) {
        return server.computeOnServer(s -> {
            CobbieTestSupport.command(s, "summon minecraft:zombie " + (at.getX() + 0.5) + " "
                    + at.getY() + " " + (at.getZ() + 0.5) + " {NoAI:1b}");
            return s.overworld().getEntitiesOfClass(Zombie.class, new AABB(at).inflate(2))
                    .stream().findFirst().map(Entity::getUUID).orElseThrow();
        });
    }

    private static long offerUse(TestServerContext server,
                                 net.minecraft.world.item.Item item, BlockPos aim, String data) {
        long before = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("use " + item + " at the target", List.of(new ActionIntent(
                        ActionVocabulary.USE, item.toString(), aim.getX(), aim.getY(), aim.getZ(), data))));
        require(refusal == null, "use was refused: " + refusal);
        return before;
    }

    private static TaskPlan awaitPlan(TestServerContext server, long since, int ticks) {
        try {
            server.waitFor(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                TaskPlan plan = cobbie.planAfter(since);
                return plan != null && plan.isFinished();
            }, ticks);
        } catch (Throwable failure) {
            throw new AssertionError("the ranged plan never settled: "
                    + CobbieTestSupport.lastReport(server), failure);
        }
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().planAfter(since));
    }

    private static List<Projectile> projectiles(TestServerContext server) {
        return server.computeOnServer(s -> ((ServerLevel) s.overworld()).getAllEntities().stream()
                .filter(Projectile.class::isInstance)
                .map(Projectile.class::cast)
                .toList());
    }

    private static int count(TestServerContext server, String itemId) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().countItem(itemId));
    }

    private static Entity entity(net.minecraft.server.MinecraftServer server, UUID id) {
        return ((ServerLevel) server.overworld()).getEntity(id);
    }

    private static ActorState actorState(TestServerContext server) {
        return server.computeOnServer(s -> {
            FakePlayer actor = FakeActor.actorFor(s.overworld());
            List<String> inventory = new ArrayList<>();
            for (int slot = 0; slot < actor.getInventory().getContainerSize(); slot++) {
                inventory.add(actor.getInventory().getItem(slot).toString());
            }
            return new ActorState(actor.isUsingItem(),
                    actor.getMainHandItem().toString(),
                    actor.getOffhandItem().toString(),
                    List.copyOf(inventory),
                    actor.getAbilities().instabuild,
                    actor.getAbilities().invulnerable,
                    actor.getAbilities().mayfly,
                    actor.getAbilities().flying,
                    actor.getCooldowns().isOnCooldown(new ItemStack(Items.BOW)),
                    actor.getX(), actor.getY(), actor.getZ(), actor.getYRot(), actor.getXRot());
        });
    }

    private record ActorState(boolean using, String main, String off, List<String> inventory,
                              boolean instabuild, boolean invulnerable, boolean mayFly,
                              boolean flying, boolean cooldown,
                              double x, double y, double z, float yaw, float pitch) {}

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
```

- [ ] **Step 2: Verify the new test fails before integration**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew compileGametestJava --no-daemon
```

Expected: compilation fails on `CobbieEntity.useSnapshot()`; the baseline has no continuous-use controller.

- [ ] **Step 3: Implement the bow-capable continuous-use controller**

Create `src/main/java/com/rishi/cobbie/action/ContinuousUseController.java`:

```java
package com.rishi.cobbie.action;

import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.component.UseCooldown;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

public final class ContinuousUseController {

    public record Snapshot(RangedItems.Kind kind, int elapsedTicks, int chargeTicks,
                           boolean using, boolean charged, ItemStack held) {}

    private final CobbieEntity body;
    private final ItemCooldowns cooldownKeys = new ItemCooldowns();
    private final Map<Identifier, Integer> cooldownUntilTick = new HashMap<>();
    private FakeActor.Lease lease;
    private UseSession session;
    private RangedItems.Kind kind;
    private RangedUseRequest request;
    private ItemStack originalMain;
    private ItemStack originalOff;
    private Predicate<ItemStack> ammoFilter;
    private int ammoBefore;
    private int durationTicks;
    private int chargeTicks;
    private UUID pearlId;
    private Vec3 pearlStart;
    private int pearlDeadlineTick;

    public ContinuousUseController(CobbieEntity body) {
        this.body = body;
    }

    public static boolean isRanged(ItemStack stack) {
        return RangedItems.isRanged(stack);
    }

    public ActionOutcome start(CobbieEntity body, ActionIntent intent,
                               ItemStack held, ItemStack offHand) {
        if (isActive()) return ActionOutcome.fail(ActionVocabulary.USE, "already using an item");
        try {
            this.request = RangedUseRequest.parse(intent);
            this.kind = RangedItems.kindOf(held);
            if (kind == null) return ActionOutcome.fail(ActionVocabulary.USE, "that is not a ranged item");
            if (kind != RangedItems.Kind.BOW) {
                return ActionOutcome.fail(ActionVocabulary.USE,
                        "continuous use for " + BuiltInRegistries.ITEM.getKey(held.getItem())
                                + " is not wired yet");
            }
            originalMain = held.copy();
            originalOff = offHand == null ? ItemStack.EMPTY : offHand.copy();
            if (!cooldownReady(originalMain)) {
                return ActionOutcome.fail(ActionVocabulary.USE, "that item is still cooling down");
            }
            Vec3 aim = resolveAim(request);
            if (aim == null) return ActionOutcome.fail(ActionVocabulary.USE, "I cannot see that target");
            durationTicks = held.getUseDuration(body);
            chargeTicks = request.chargeTicks() == 0
                    ? RangedItems.defaultChargeTicks(held, body) : request.chargeTicks();
            if (chargeTicks < 1 || chargeTicks > durationTicks) {
                return ActionOutcome.fail(ActionVocabulary.USE, "that charge time is not valid for this item");
            }
            BallisticAim ballistic = BallisticAim.between(
                    aim.x - body.getEyePosition().x,
                    aim.y - body.getEyePosition().y,
                    aim.z - body.getEyePosition().z,
                    RangedItems.speed(kind, held, chargeTicks),
                    RangedItems.gravity(kind, held));
            lease = FakeActor.lease(body, (ServerLevel) body.level(), held, originalOff, aim);
            lease.aim(ballistic.yaw(), ballistic.pitch());

            if (held.getItem() instanceof ProjectileWeaponItem weapon) {
                ammoFilter = weapon.getAllSupportedProjectiles();
                List<ItemStack> staged = new ArrayList<>();
                if (!originalOff.isEmpty() && ammoFilter.test(originalOff)) staged.add(originalOff.copy());
                for (int slot = 0; slot < body.getInventoryContainer().getContainerSize()
                        && staged.size() < 3; slot++) {
                    ItemStack stack = body.getInventoryContainer().getItem(slot);
                    if (!stack.isEmpty() && ammoFilter.test(stack)) staged.add(stack.copy());
                }
                lease.stageAmmo(staged);
                ammoBefore = lease.ammoCount(ammoFilter);
                if (ammoBefore == 0) {
                    cancel();
                    return ActionOutcome.fail(ActionVocabulary.USE, "I have no ammunition for that");
                }
            }

            InteractionResult result = lease.actor().gameMode.useItem(
                    lease.actor(), body.level(), lease.remainingMainHand(), InteractionHand.MAIN_HAND);
            if (!result.consumesAction()) {
                cancel();
                return ActionOutcome.fail(ActionVocabulary.USE, "the item did not start using");
            }
            if (lease.actor().isUsingItem()) {
                session = new UseSession();
                session.start(durationTicks, chargeTicks);
                return null;
            }
            return finishImmediate();
        } catch (RuntimeException failure) {
            cancel();
            return ActionOutcome.fail(ActionVocabulary.USE,
                    "could not use that (" + failure.getClass().getSimpleName() + ")");
        }
    }

    public ActionOutcome poll() {
        if (!isActive()) return null;
        try {
            if (pearlId != null) return pollPearl();
            if (session == null) return null;
            UseSession.Tick tick = session.tick();
            ItemStack used = lease.remainingMainHand();
            used.onUseTick(body.level(), lease.actor(), tick.remainingTicks());
            if (!tick.release()) return null;

            Vec3 aim = resolveAim(request);
            if (aim == null) {
                cancel();
                return ActionOutcome.fail(ActionVocabulary.USE, "the target moved out of sight");
            }
            BallisticAim ballistic = BallisticAim.between(
                    aim.x - body.getEyePosition().x,
                    aim.y - body.getEyePosition().y,
                    aim.z - body.getEyePosition().z,
                    RangedItems.speed(kind, originalMain, chargeTicks),
                    RangedItems.gravity(kind, originalMain));
            lease.aim(ballistic.yaw(), ballistic.pitch());

            session.release();
            Set<UUID> before = projectileIds();
            used.releaseUsing(body.level(), lease.actor(), tick.remainingTicks());
            lease.actor().stopUsingItem();
            List<Projectile> spawned = newProjectiles(before);
            if (spawned.isEmpty()) {
                cancel();
                return ActionOutcome.fail(ActionVocabulary.USE, "the item released but spawned no projectile");
            }
            for (Projectile projectile : spawned) projectile.setOwner(body);
            return commitAndFinish(spawned);
        } catch (RuntimeException failure) {
            cancel();
            return ActionOutcome.fail(ActionVocabulary.USE,
                    "the use went wrong (" + failure.getClass().getSimpleName() + ")");
        }
    }

    private ActionOutcome finishImmediate() {
        Set<UUID> before = projectileIds();
        List<Projectile> spawned = newProjectiles(before);
        if (spawned.isEmpty()) {
            cancel();
            return ActionOutcome.fail(ActionVocabulary.USE, "the item used but spawned no projectile");
        }
        for (Projectile projectile : spawned) projectile.setOwner(body);
        return commitAndFinish(spawned);
    }

    private ActionOutcome commitAndFinish(List<Projectile> spawned) {
        ItemStack remainingMain = lease.remainingMainHand();
        ItemStack remainingOff = lease.remainingOffHand();
        int ammoAfter = ammoFilter == null ? ammoBefore : lease.ammoCount(ammoFilter);
        int consumed = Math.max(0, ammoBefore - ammoAfter);
        if (consumed > 0) consumeAmmo(ammoFilter, consumed);
        captureCooldown();

        body.setItemInHand(InteractionHand.MAIN_HAND, remainingMain);
        body.setItemSlot(EquipmentSlot.OFFHAND, remainingOff);
        String itemName = BuiltInRegistries.ITEM.getKey(originalMain.getItem()).toString();
        String projectileNames = spawned.stream()
                .map(projectile -> BuiltInRegistries.ENTITY_TYPE.getKey(projectile.getType()).toString())
                .reduce((a, b) -> a + ", " + b).orElse("no projectile");
        boolean pearl = kind == RangedItems.Kind.THROWABLE && originalMain.is(Items.ENDER_PEARL);
        UUID launchedPearl = pearl ? spawned.getFirst().getUUID() : null;
        closeLeaseOnly();

        if (pearl) {
            pearlId = launchedPearl;
            pearlStart = body.position();
            pearlDeadlineTick = body.tickCount + 200;
            return null;
        }
        return ActionOutcome.ok(ActionVocabulary.USE, "used " + itemName,
                ActionEvidence.world(spawned.size() + " projectile(s) spawned: " + projectileNames
                        + "; owner is Cobbie; " + consumed + " ammunition consumed"));
    }

    private ActionOutcome pollPearl() {
        if (!(body.level() instanceof ServerLevel level)) {
            cancel();
            return ActionOutcome.fail(ActionVocabulary.USE, "no server world for the pearl");
        }
        if (body.tickCount > pearlDeadlineTick) {
            cancel();
            return ActionOutcome.fail(ActionVocabulary.USE, "the ender pearl never landed");
        }
        Entity pearl = level.getEntity(pearlId);
        if (pearl != null) return null;
        Vec3 start = pearlStart;
        Vec3 now = body.position();
        boolean moved = now.distanceToSqr(start) > 4.0;
        pearlId = null;
        pearlStart = null;
        if (!moved) {
            return ActionOutcome.fail(ActionVocabulary.USE, "the ender pearl landed but Cobbie did not move");
        }
        return ActionOutcome.ok(ActionVocabulary.USE, "threw an ender pearl",
                ActionEvidence.world("Cobbie moved from " + start + " to " + now));
    }

    private void consumeAmmo(Predicate<ItemStack> filter, int amount) {
        int left = amount;
        ItemStack off = body.getItemBySlot(EquipmentSlot.OFFHAND);
        if (!off.isEmpty() && filter.test(off)) {
            int take = Math.min(left, off.getCount());
            off.shrink(take);
            left -= take;
            if (off.isEmpty()) body.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        }
        for (int slot = 0; slot < body.getInventoryContainer().getContainerSize() && left > 0; slot++) {
            ItemStack stack = body.getInventoryContainer().getItem(slot);
            if (stack.isEmpty() || !filter.test(stack)) continue;
            int take = Math.min(left, stack.getCount());
            stack.shrink(take);
            left -= take;
            if (stack.isEmpty()) body.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
        }
        if (left != 0) throw new IllegalStateException("body ammunition changed during use");
    }

    private void captureCooldown() {
        UseCooldown cooldown = originalMain.get(DataComponents.USE_COOLDOWN);
        if (cooldown == null || !lease.actor().getCooldowns().isOnCooldown(originalMain)) return;
        Identifier group = lease.actor().getCooldowns().getCooldownGroup(originalMain);
        int ticks = (int) Math.ceil(cooldown.seconds() * 20.0F);
        cooldownUntilTick.put(group, body.tickCount + ticks);
    }

    private boolean cooldownReady(ItemStack stack) {
        Identifier group = cooldownKeys.getCooldownGroup(stack);
        int readyAt = cooldownUntilTick.getOrDefault(group, 0);
        return body.tickCount >= readyAt;
    }

    public void tickCooldowns() {
        cooldownUntilTick.entrySet().removeIf(entry -> body.tickCount >= entry.getValue());
    }

    private Vec3 resolveAim(RangedUseRequest request) {
        if (!(body.level() instanceof ServerLevel level)) return null;
        if (request.entityUuid() != null) {
            Entity entity = level.getEntity(request.entityUuid());
            if (!(entity instanceof LivingEntity target) || target instanceof Player
                    || target == body || !target.isAlive() || !body.hasLineOfSight(target)) return null;
            return target.position().add(0.0, target.getBbHeight() * 0.5, 0.0);
        }
        if (request.hasBlockAim()) {
            BlockPos pos = new BlockPos(request.x(), request.y(), request.z());
            return level.isLoaded(pos) ? Vec3.atCenterOf(pos) : null;
        }
        return body.getEyePosition().add(body.getLookAngle().scale(10.0));
    }

    private Set<UUID> projectileIds() {
        if (!(body.level() instanceof ServerLevel level)) return Set.of();
        Set<UUID> ids = new HashSet<>();
        for (Entity entity : level.getAllEntities()) ids.add(entity.getUUID());
        return ids;
    }

    private List<Projectile> newProjectiles(Set<UUID> before) {
        if (!(body.level() instanceof ServerLevel level)) return List.of();
        List<Projectile> spawned = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof Projectile projectile && !before.contains(entity.getUUID())) {
                spawned.add(projectile);
            }
        }
        return spawned;
    }

    private void closeLeaseOnly() {
        if (lease != null) lease.close();
        lease = null;
        session = null;
        request = null;
        originalMain = null;
        originalOff = null;
        ammoFilter = null;
        ammoBefore = 0;
        durationTicks = 0;
        chargeTicks = 0;
        kind = null;
    }

    public void cancel() {
        closeLeaseOnly();
        pearlId = null;
        pearlStart = null;
        pearlDeadlineTick = 0;
    }

    public boolean isActive() {
        return lease != null || pearlId != null;
    }

    public Snapshot snapshot() {
        if (lease == null) return null;
        return new Snapshot(kind, session == null ? 0 : session.elapsedTicks(), chargeTicks,
                lease.actor().isUsingItem(),
                net.minecraft.world.item.CrossbowItem.isCharged(lease.remainingMainHand()),
                lease.remainingMainHand());
    }
}
```

The controller imports `EquipmentSlot` explicitly; no wildcard imports are used.

- [ ] **Step 4: Integrate the controller into CobbieEntity on the main thread**

Add `import com.rishi.cobbie.action.ContinuousUseController;` to `CobbieEntity.java`. Add the field beside `mining`:

```java
private final ContinuousUseController continuousUse = new ContinuousUseController(this);
```

At the start of the server-side `tick`, after the existing world-change/rescue calls, add:

```java
continuousUse.tickCooldowns();
```

In `driveStep`, before the existing attack branch, add:

```java
if (continuousUse.isActive()) {
    ActionOutcome outcome = continuousUse.poll();
    if (outcome != null) clearActive();
    return outcome;
}
```

In `startUse`, after the hazard gate and before block walking/entity interaction, add:

```java
if (ContinuousUseController.isRanged(held)) {
    ActionOutcome outcome = continuousUse.start(
            this, intent, held, this.getItemBySlot(EquipmentSlot.OFFHAND));
    if (outcome == null) {
        active = intent;
        activeTarget = null;
        workTarget = null;
        navigatingForAction = false;
        activeDeadlineTick = this.tickCount + STEP_DEADLINE_TICKS;
    }
    return outcome;
}
```

In `clearActive` and `interrupt`, add:

```java
continuousUse.cancel();
```

Add the public snapshot near `miningSnapshot()`:

```java
public ContinuousUseController.Snapshot useSnapshot() {
    return continuousUse.snapshot();
}
```

Add `case ActionVocabulary.USE -> "using";` to `statusWord()`.

- [ ] **Step 5: Document the data grammar and prompt contract**

In `ActionIntent.java`, replace the `data` field comment with:

```java
String data      // extra payload; ranged USE accepts charge=<ticks>;entity=<uuid>
```

In `ActionVocabulary.describe()`, extend the existing `USE` description with:

```java
sb.append("; projectile items use x,y,z as aim and accept data=charge=<ticks>;entity=<uuid>");
```

Add this test to `ActionVocabularyTest`:

```java
@Test
void useDescriptionExplainsAimedProjectileData() {
    String described = ActionVocabulary.describe();
    assertTrue(described.contains("charge=<ticks>"));
    assertTrue(described.contains("entity=<uuid>"));
}
```

- [ ] **Step 6: Register the ranged gametest**

Add `new CobbieRangedTest()` immediately after `new CobbieUseTest()` in `CobbieGameTests.ALL`.

- [ ] **Step 7: Compile and run the bow proof**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged --no-build-cache --rerun-tasks
```

Expected: `401 tests`, `0 failed`, `6 skipped`; gametest compilation passes; `CobbieRangedTest ok` with charge observed before release, cancellation restoring actor state, one arrow consumed, Cobbie owning the arrow, and the intended zombie hit.

- [ ] **Step 8: Commit**

```bash
git add src/main/java/com/rishi/cobbie/action/ContinuousUseController.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/main/java/com/rishi/cobbie/action/ActionIntent.java src/main/java/com/rishi/cobbie/action/ActionVocabulary.java src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java src/gametest/java/com/rishi/cobbie/gametest/CobbieGameTests.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Drive bows through continuous use and release"

### Task R3: Add crossbow charging, precharged firing, and charged-ammunition consumption

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/action/ContinuousUseController.java`
- Test: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java`

**Interfaces:**
- Consumes: R2 lease/session/commit pipeline and `CrossbowItem.onUseTick`.
- Produces: charged and precharged crossbow use with exact `CHARGED_PROJECTILES` consumption.

- [ ] **Step 1: Add the failing crossbow test**

Add these imports to `CobbieRangedTest`:

```java
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.ChargedProjectiles;
```

Clean old projectiles and targets in `reset` by adding this inside its `server.computeOnServer` block before `return null`:

```java
for (Entity entity : s.overworld().getEntitiesOfClass(Entity.class,
        new AABB(CobbieTestSupport.owner(s).blockPosition()).inflate(48),
        candidate -> candidate instanceof Projectile || candidate instanceof Zombie)) {
    entity.discard();
}
```

Add this method and call it after `bowChargesReleasesAndCancelsCleanly(server)`:

```java
private static void crossbowLoadsAndConsumesChargedProjectilesOnce(TestServerContext server) {
    BlockPos anchor = reset(server);
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        cobbie.addItem(new ItemStack(Items.CROSSBOW));
        cobbie.addItem(new ItemStack(Items.ARROW, 3));
        return null;
    });
    UUID targetId = zombie(server, anchor.east(6));

    long before = offerUse(server, Items.CROSSBOW, anchor.east(6), "charge=30");
    try {
        server.waitFor(s -> {
            var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().useSnapshot();
            return snapshot != null && snapshot.charged() && snapshot.elapsedTicks() < 30;
        }, 80);
    } catch (Throwable failure) {
        throw new AssertionError("the crossbow never reached a loaded partial-charge state", failure);
    }
    require(count(server, "minecraft:arrow") == 3,
            "loading exposed ammunition in Cobbie's bag before commit");
    TaskPlan plan = awaitPlan(server, before, 100);
    require(plan.status() == TaskPlan.Status.COMPLETED,
            "the loaded crossbow did not fire: " + plan.report());
    require(count(server, "minecraft:arrow") == 2,
            "a single loaded crossbow shot must consume one arrow");
    CobbieEntity cobbie = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
    require(!CrossbowItem.isCharged(cobbie.getMainHandItem()),
            "the crossbow retained its charged component after firing");
    require(cobbie.getMainHandItem().getDamageValue() == 1,
            "the crossbow did not wear exactly once");
    Arrow arrow = projectiles(server).stream()
            .filter(Arrow.class::isInstance).map(Arrow.class::cast).findFirst()
            .orElseThrow(() -> new AssertionError("the crossbow spawned no arrow"));
    require(arrow.getOwner() == cobbie, "the crossbow arrow is not owned by Cobbie");
    try {
        server.waitFor(s -> {
            Entity target = entity(s, targetId);
            return target == null || !target.isAlive()
                    || (target instanceof Zombie zombie && zombie.getHealth() < 20.0F);
        }, 200);
    } catch (Throwable failure) {
        throw new AssertionError("the crossbow arrow did not hit its aimed target", failure);
    }

    reset(server);
    server.computeOnServer(s -> {
        CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
        ItemStack precharged = new ItemStack(Items.CROSSBOW);
        precharged.set(DataComponents.CHARGED_PROJECTILES,
                ChargedProjectiles.of(new ItemStackTemplate(Items.ARROW)));
        body.addItem(precharged);
        body.addItem(new ItemStack(Items.ARROW, 3));
        return null;
    });
    BlockPos secondAnchor = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
    long secondBefore = offerUse(server, Items.CROSSBOW, secondAnchor.east(6), "");
    TaskPlan second = awaitPlan(server, secondBefore, 40);
    require(second.status() == TaskPlan.Status.COMPLETED,
            "the precharged crossbow did not fire immediately: " + second.report());
    require(count(server, "minecraft:arrow") == 3,
            "firing a precharged crossbow consumed bag ammunition");
    CobbieEntity secondBody = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
    require(!CrossbowItem.isCharged(secondBody.getMainHandItem()),
            "the precharged component was not cleared");
    require(secondBody.getMainHandItem().getDamageValue() == 1,
            "the precharged shot did not wear exactly once");
    require(projectiles(server).stream().anyMatch(Arrow.class::isInstance),
            "the precharged crossbow spawned no arrow");
}
```

- [ ] **Step 2: Run the test and verify the expected failure**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged --no-build-cache --rerun-tasks
```

Expected: `CobbieRangedTest FAILED` with `continuous use for minecraft:crossbow is not wired yet`.

- [ ] **Step 3: Enable the crossbow branch**

In `ContinuousUseController.start`, replace the bow-only guard:

```java
if (kind != RangedItems.Kind.BOW) {
    return ActionOutcome.fail(ActionVocabulary.USE,
            "continuous use for " + BuiltInRegistries.ITEM.getKey(held.getItem())
                    + " is not wired yet");
}
```

with:

```java
if (kind != RangedItems.Kind.BOW && kind != RangedItems.Kind.CROSSBOW) {
    return ActionOutcome.fail(ActionVocabulary.USE,
            "continuous use for " + BuiltInRegistries.ITEM.getKey(held.getItem())
                    + " is not wired yet");
}
```

No other controller change is needed: `onUseTick` loads at full charge, `releaseUsing` fires a charged crossbow, and `gameMode.useItem` fires a precharged crossbow immediately.

- [ ] **Step 4: Run the crossbow proof**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged --no-build-cache --rerun-tasks
```

Expected: bow and both crossbow cases pass; one bag arrow is consumed only for the uncharged load, the precharged payload is cleared without touching bag arrows, and each shot wears once.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/rishi/cobbie/action/ContinuousUseController.java src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Add crossbow charge and precharged firing"
```

### Task R4: Add trident charge, early-release refusal, and throw ownership

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/action/ContinuousUseController.java`
- Test: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java`

**Interfaces:**
- Consumes: R2 continuous release pipeline; `TridentItem.THROW_THRESHOLD_TIME`.
- Produces: trident throw with no ammunition, exactly-once stack consumption, and Cobbie ownership.

- [ ] **Step 1: Add the failing trident test**

Add `import net.minecraft.world.entity.projectile.arrow.ThrownTrident;`, add this method, and call it after the crossbow case:

```java
private static void tridentThrowsOnlyAfterItsThreshold(TestServerContext server) {
    BlockPos anchor = reset(server);
    server.computeOnServer(s -> {
        CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.TRIDENT));
        return null;
    });
    zombie(server, anchor.east(6));

    long earlyBefore = offerUse(server, Items.TRIDENT, anchor.east(6), "charge=5");
    TaskPlan early = awaitPlan(server, earlyBefore, 40);
    require(early.status() == TaskPlan.Status.FAILED,
            "a trident released before ten ticks must fail");
    require(count(server, "minecraft:trident") == 1,
            "an early trident release consumed the trident");
    require(projectiles(server).stream().noneMatch(ThrownTrident.class::isInstance),
            "an early trident release spawned a projectile");

    long before = offerUse(server, Items.TRIDENT, anchor.east(6), "charge=10");
    try {
        server.waitFor(s -> {
            var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().useSnapshot();
            return snapshot != null && snapshot.elapsedTicks() >= 5;
        }, 40);
    } catch (Throwable failure) {
        throw new AssertionError("the trident never charged", failure);
    }
    require(projectiles(server).stream().noneMatch(ThrownTrident.class::isInstance),
            "the trident spawned before its threshold");
    TaskPlan plan = awaitPlan(server, before, 60);
    require(plan.status() == TaskPlan.Status.COMPLETED,
            "the trident did not throw: " + plan.report());
    require(count(server, "minecraft:trident") == 0,
            "a successful non-loyalty throw must consume the trident");
    ThrownTrident trident = projectiles(server).stream()
            .filter(ThrownTrident.class::isInstance).map(ThrownTrident.class::cast).findFirst()
            .orElseThrow(() -> new AssertionError("no thrown trident appeared"));
    CobbieEntity cobbie = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
    require(trident.getOwner() == cobbie, "the trident is not owned by Cobbie");
}
```

- [ ] **Step 2: Run the test and verify the expected failure**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged --no-build-cache --rerun-tasks
```

Expected: `continuous use for minecraft:trident is not wired yet`.

- [ ] **Step 3: Enable the trident branch**

Replace the supported-kind guard with:

```java
if (kind != RangedItems.Kind.BOW && kind != RangedItems.Kind.CROSSBOW
        && kind != RangedItems.Kind.TRIDENT) {
    return ActionOutcome.fail(ActionVocabulary.USE,
            "continuous use for " + BuiltInRegistries.ITEM.getKey(held.getItem())
                    + " is not wired yet");
}
```

The existing `ItemStack.releaseUsing` call now reaches `TridentItem.releaseUsing`; no manual spawn or durability code is added.

- [ ] **Step 4: Run the trident proof**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged --no-build-cache --rerun-tasks
```

Expected: early release fails without consumption; the ten-tick release spawns one Cobbie-owned `ThrownTrident` and leaves no trident in hand or bag.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/rishi/cobbie/action/ContinuousUseController.java src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Add trident charge and release"
```

### Task R5: Add aimed snowballs, eggs, splash potions, and lingering potions

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/action/ContinuousUseController.java`
- Test: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java`

**Interfaces:**
- Consumes: R2 immediate-use commit and owner reconciliation; verified throwable speeds/gravity.
- Produces: correct projectile class, aim, single consumption, potion effect/cloud evidence, and no actor leak.

- [ ] **Step 1: Add the failing throwable tests**

Add these imports:

```java
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEgg;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownLingeringPotion;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
```

Add both methods and call them after the trident case:

```java
private static void snowballsAndEggsAreAimedAndBodyOwned(TestServerContext server) {
    throwableAtWall(server, Items.SNOWBALL, Snowball.class);
    throwableAtWall(server, Items.EGG, ThrownEgg.class);
}

private static void splashAndLingeringPotionsApplyTheirEffect(TestServerContext server) {
    potionAtZombie(server, Items.SPLASH_POTION, ThrownSplashPotion.class, false);
    potionAtZombie(server, Items.LINGERING_POTION, ThrownLingeringPotion.class, true);
}

private static <T extends Projectile> void throwableAtWall(
        TestServerContext server, net.minecraft.world.item.Item item, Class<T> type) {
    BlockPos anchor = reset(server);
    server.computeOnServer(s -> {
        CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(item));
        return null;
    });
    BlockPos wall = anchor.east(6);
    wall(server, wall);
    long before = offerUse(server, item, wall, "");
    TaskPlan plan = awaitPlan(server, before, 40);
    require(plan.status() == TaskPlan.Status.COMPLETED,
            item + " did not throw: " + plan.report());
    require(count(server, net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString()) == 0,
            item + " was not consumed exactly once");
    T projectile = projectiles(server).stream().filter(type::isInstance).map(type::cast).findFirst()
            .orElseThrow(() -> new AssertionError("no " + type.getSimpleName() + " appeared"));
    CobbieEntity cobbie = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
    require(projectile.getOwner() == cobbie, type.getSimpleName() + " is not owned by Cobbie");
    try {
        server.waitFor(s -> ((ServerLevel) s.overworld()).getAllEntities().stream()
                .filter(Projectile.class::isInstance).noneMatch(type::isInstance), 120);
    } catch (Throwable failure) {
        throw new AssertionError(type.getSimpleName() + " did not impact the aimed wall", failure);
    }
}

private static <T extends Projectile> void potionAtZombie(
        TestServerContext server, net.minecraft.world.item.Item item, Class<T> type, boolean lingering) {
    BlockPos anchor = reset(server);
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        ItemStack potion = new ItemStack(item);
        potion.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.SLOWNESS));
        cobbie.addItem(potion);
        return null;
    });
    UUID targetId = zombie(server, anchor.east(6));
    long before = offerUse(server, item, anchor.east(6), "");
    TaskPlan plan = awaitPlan(server, before, 40);
    require(plan.status() == TaskPlan.Status.COMPLETED,
            item + " did not throw: " + plan.report());
    T projectile = projectiles(server).stream().filter(type::isInstance).map(type::cast).findFirst()
            .orElseThrow(() -> new AssertionError("no " + type.getSimpleName() + " appeared"));
    CobbieEntity cobbie = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
    require(projectile.getOwner() == cobbie, type.getSimpleName() + " is not owned by Cobbie");
    try {
        server.waitFor(s -> {
            Entity target = entity(s, targetId);
            if (lingering) {
                boolean cloud = s.overworld().getEntitiesOfClass(AreaEffectCloud.class,
                        new AABB(anchor.east(6)).inflate(4)).stream().anyMatch(AreaEffectCloud::isAlive);
                return cloud && target instanceof Zombie zombie && zombie.hasEffect(MobEffects.SLOWNESS);
            }
            return target instanceof Zombie zombie && zombie.hasEffect(MobEffects.SLOWNESS);
        }, 200);
    } catch (Throwable failure) {
        throw new AssertionError(item + " did not apply its aimed effect", failure);
    }
}

private static void wall(TestServerContext server, BlockPos at) {
    server.computeOnServer(s -> {
        CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " "
                + at.getZ() + " minecraft:stone");
        return null;
    });
}
```

- [ ] **Step 2: Run the tests and verify the expected failure**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged --no-build-cache --rerun-tasks
```

Expected: `continuous use for minecraft:snowball is not wired yet`.

- [ ] **Step 3: Enable instant throwables**

Remove the supported-kind guard entirely. Immediately after the `kind == null` refusal, keep ender pearls disabled until Task R6:

```java
if (kind == RangedItems.Kind.THROWABLE && held.is(Items.ENDER_PEARL)) {
    return ActionOutcome.fail(ActionVocabulary.USE,
            "continuous use for minecraft:ender_pearl is not wired yet");
}
```

Replace the duration/charge calculation with:

```java
if (kind == RangedItems.Kind.THROWABLE) {
    durationTicks = 1;
    chargeTicks = 1;
} else {
    durationTicks = held.getUseDuration(body);
    chargeTicks = request.chargeTicks() == 0
            ? RangedItems.defaultChargeTicks(held, body) : request.chargeTicks();
}
```

The existing `gameMode.useItem` call now launches vanilla throwables; `finishImmediate` reconciles their owner to Cobbie and commits the vanilla stack shrink once.

- [ ] **Step 4: Run the throwable proof**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged --no-build-cache --rerun-tasks
```

Expected: snowball and egg impact the aimed wall as Cobbie-owned projectiles; splash and lingering potions apply slowness, with a real `AreaEffectCloud` for lingering.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/rishi/cobbie/action/ContinuousUseController.java src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Add aimed throwables and potion effects"
```

### Task R6: Prove ender-pearl body teleport and persistent cooldown

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/action/ContinuousUseController.java`
- Test: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java`

**Interfaces:**
- Consumes: R5 instant throwable path; 26.3 generic living-owner pearl teleport; `UseCooldown`.
- Produces: body teleport evidence, cooldown refusal without consumption, cooldown expiry, and no phantom state.

- [ ] **Step 1: Add the failing pearl test**

Add `import java.nio.file.Files;`, `import java.nio.file.Path;`, and `import net.minecraft.world.level.storage.LevelResource;` to `CobbieRangedTest`. Add this method and call it after the potion cases:

```java
private static void enderPearlMovesCobbieAndHonorsCooldown(TestServerContext server) {
    BlockPos anchor = reset(server);
    server.computeOnServer(s -> {
        CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.ENDER_PEARL, 2));
        return null;
    });
    ActorState actorBefore = actorState(server);
    BlockPos firstWall = anchor.east(6);
    wall(server, firstWall);
    net.minecraft.world.phys.Vec3 start = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().position());

    long firstBefore = offerUse(server, Items.ENDER_PEARL, firstWall, "");
    TaskPlan first = awaitPlan(server, firstBefore, 400);
    require(first.status() == TaskPlan.Status.COMPLETED,
            "the ender pearl did not settle: " + first.report());
    require(count(server, "minecraft:ender_pearl") == 1,
            "the first pearl was not consumed exactly once");
    net.minecraft.world.phys.Vec3 landed = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().position());
    require(landed.distanceToSqr(start) > 4.0,
            "Cobbie's body did not teleport: start=" + start + " landed=" + landed);
    require(actorState(server).equals(actorBefore),
            "the pearl session leaked FakePlayer state");

    BlockPos secondWall = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().blockPosition().east(6));
    wall(server, secondWall);
    long secondBefore = offerUse(server, Items.ENDER_PEARL, secondWall, "");
    TaskPlan second = awaitPlan(server, secondBefore, 40);
    require(second.status() == TaskPlan.Status.FAILED,
            "a second pearl inside cooldown must be refused");
    require(second.report().toLowerCase(java.util.Locale.ROOT).contains("cooling down"),
            "the cooldown refusal was not explicit: " + second.report());
    require(count(server, "minecraft:ender_pearl") == 1,
            "the cooldown refusal consumed a pearl");

    net.minecraft.world.item.component.UseCooldown cooldown = new ItemStack(Items.ENDER_PEARL)
            .get(DataComponents.USE_COOLDOWN);
    require(cooldown != null, "26.3 ender pearls must expose USE_COOLDOWN");
    int waitTicks = (int) Math.ceil(cooldown.seconds() * 20.0F) + 1;
    CobbieTestSupport.elapsed(server, waitTicks);

    BlockPos thirdWall = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().blockPosition().east(6));
    wall(server, thirdWall);
    long thirdBefore = offerUse(server, Items.ENDER_PEARL, thirdWall, "");
    TaskPlan third = awaitPlan(server, thirdBefore, 400);
    require(third.status() == TaskPlan.Status.COMPLETED,
            "the pearl was still refused after cooldown expiry: " + third.report());
    require(count(server, "minecraft:ender_pearl") == 0,
            "the post-cooldown pearl was not consumed");
    net.minecraft.world.phys.Vec3 finalPosition = server.computeOnServer(s ->
            CobbieTestSupport.cobbie(s).orElseThrow().position());
    require(finalPosition.distanceToSqr(landed) > 4.0,
            "the post-cooldown pearl did not move Cobbie's body");
    noPhantomPlayerState(server);
}

private static void noPhantomPlayerState(TestServerContext server) {
    server.computeOnServer(s -> {
        s.getPlayerList().saveAll();
        return null;
    });
    Path playerData = server.computeOnServer(s -> s.getWorldPath(LevelResource.PLAYER_DATA_DIR));
    Path phantom = playerData.resolve(FakeActor.PROFILE_ID + ".dat");
    require(!Files.exists(phantom), "the continuous-use actor wrote player data at " + phantom);
    int players = server.computeOnServer(s -> s.getPlayerList().getPlayers().size());
    require(players == 1, "the player list has " + players + " entries after continuous use");
}
```

- [ ] **Step 2: Run the test and verify the expected failure**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged --no-build-cache --rerun-tasks
```

Expected on pre-R6 behavior: `CobbieRangedTest FAILED` with `continuous use for minecraft:ender_pearl is not wired yet`. If that guard is accidentally removed early, the next failure must be `Cobbie's body did not teleport` or a missing cooldown refusal.

- [ ] **Step 3: Enable the body-owned pearl path and keep cooldown in Cobbie state**

Remove the Task R5 ender-pearl guard. The R2 controller already captures `UseCooldown` before closing the lease and checks `cooldownUntilTick` before opening a new lease. Verify these exact properties in the implementation:

```java
private void captureCooldown() {
    UseCooldown cooldown = originalMain.get(DataComponents.USE_COOLDOWN);
    if (cooldown == null || !lease.actor().getCooldowns().isOnCooldown(originalMain)) return;
    Identifier group = lease.actor().getCooldowns().getCooldownGroup(originalMain);
    int ticks = (int) Math.ceil(cooldown.seconds() * 20.0F);
    cooldownUntilTick.put(group, body.tickCount + ticks);
}

private boolean cooldownReady(ItemStack stack) {
    Identifier group = cooldownKeys.getCooldownGroup(stack);
    int readyAt = cooldownUntilTick.getOrDefault(group, 0);
    return body.tickCount >= readyAt;
}
```

`FakeActor.Lease.close` removes the touched actor-local cooldown group, so the cached FakePlayer stays clean while Cobbie's controller retains the real cooldown. The existing `pollPearl` waits for the body-owned projectile to disappear and then requires body displacement greater than two blocks.

- [ ] **Step 4: Run the complete ranged proof**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged,Use,Weapon,Combat --no-build-cache --rerun-tasks
```

Expected: all four classes pass; pearl body teleport, immediate cooldown refusal, post-cooldown reuse, exact consumption, and actor-state restoration are all observed.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/rishi/cobbie/action/ContinuousUseController.java src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java
git -c user.name=rishi -c user.email=rishi@local commit -m "Move Cobbie with ender pearls and keep cooldowns"

### Task R7: Release 0.92.0 — continuous use, ranged, and throwables

**Files:**
- Merge: `parity/track-a-ranged`
- Modify: `gradle.properties`
- Create: `RELEASE-0.92.0.md`
- Modify: `docs/PLAYER-CAPABILITIES.md`

**Interfaces:**
- Consumes: reviewed, green ranged branch and released 0.91.0 `master`.
- Produces: locally merged, verified, built, and installed Cobbie `0.92.0`.

- [ ] **Step 1: Review and merge the ranged branch**

```bash
cd /c/Users/rishi/Agent/cobbie
git diff master...parity/track-a-ranged -- src/main/java/com/rishi/cobbie/action src/main/java/com/rishi/cobbie/actor/FakeActor.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/test/java/com/rishi/cobbie/action src/gametest/java/com/rishi/cobbie/gametest/CobbieRangedTest.java src/gametest/java/com/rishi/cobbie/gametest/CobbieGameTests.java
git merge --no-ff parity/track-a-ranged -m "Merge practical parity: ranged and throwables"
```

Reject the diff if any success rests only on stack shrink, any projectile remains FakePlayer-owned, cancellation commits consumption, cooldown lives only on the cached actor, or ender-pearl success is reported before body movement.

- [ ] **Step 2: Run merged-tree verification**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ranged,Use,Weapon,Combat,Mine,ToolChoice,MiningFidelity --no-build-cache --rerun-tasks
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest --no-build-cache --rerun-tasks
```

Expected: `401 tests`, `0 failed`, `6 skipped`; all seven focused classes pass; full client result is `85 passed, 2 failed of 87`, with only `CobbieSmokeTest` and `CobbieChatTest` failing solely for no configured brain.

- [ ] **Step 3: Bump the version and close the ranged capability rows**

Change only `mod_version=0.91.0` to `mod_version=0.92.0` in `gradle.properties`.

Replace the bow row with:

```markdown
| Bow: draw, charge, shoot | `ItemStack.releaseUsing(Level, LivingEntity, int)`, `BowItem.releaseUsing`, `BowItem.getPowerForTime(int)`, `Player.getProjectile(ItemStack)`, `Projectile.setOwner(Entity)` | **yes.** A Cobbie-owned use session starts the real item use, advances charge over server ticks, calls vanilla release, consumes resolved ammunition once, reconciles the arrow owner to Cobbie, and proves an aimed hit. `CobbieRangedTest` also proves cancellation leaves ammo and actor state untouched. | nothing | done |
```

Replace the crossbow row with:

```markdown
| Crossbow: charge, load, fire | `CrossbowItem.onUseTick`, `CrossbowItem.isCharged`, `DataComponents.CHARGED_PROJECTILES`, `CrossbowItem.performShooting`, `CrossbowItem.getChargeDuration` | **yes.** Uncharged crossbows load through vanilla `onUseTick`; precharged crossbows fire immediately; firing clears the charged component, consumes bag ammunition only when loading occurred, wears once, and produces a Cobbie-owned aimed arrow. `CobbieRangedTest`. | nothing | done |
```

Replace the trident row with:

```markdown
| Trident: throw and riptide | `TridentItem.releaseUsing`, `TridentItem.THROW_THRESHOLD_TIME`, `ThrownTrident`, `Projectile.setOwner(Entity)` | **yes for throwing.** Charge below ten ticks is refused without consumption; a valid release consumes the trident once and spawns a Cobbie-owned aimed projectile. Riptide/spin attack remains deliberately excluded because it is Player-only movement state. | riptide remains structural | done for practical parity |
```

Replace the splash, lingering, snowball/egg, and ender-pearl rows with:

```markdown
| Splash potion (thrown, area) | `ThrownSplashPotion`, `PotionContents`, `Projectile.setOwner(Entity)` | **yes.** `USE` aims the vanilla thrown potion, consumes one bottle, assigns Cobbie as owner, and `CobbieRangedTest` observes the intended slowness effect on the target. | nothing | done |
| Lingering potion | `ThrownLingeringPotion`, `AreaEffectCloud`, `PotionContents` | **yes.** The vanilla lingering projectile creates a real `AreaEffectCloud`; `CobbieRangedTest` observes both the cloud and the aimed slowness effect. | nothing | done |
| Snowballs and eggs | `Snowball`, `ThrownEgg`, `ProjectileItem`, `Projectile.setOwner(Entity)` | **yes.** Both use the vanilla projectile path with ballistic aim, one-item consumption, Cobbie ownership, and observed wall impact in `CobbieRangedTest`. | nothing | done |
| Ender pearl (throw and teleport) | `EnderpearlItem`, `ThrownEnderpearl`, `Projectile.setOwner(Entity)`, `Entity.teleport(TeleportTransition)` | **yes.** The pearl is owned by Cobbie's body, the action waits for landing, and success requires body displacement. `CobbieRangedTest` also proves immediate cooldown refusal without consumption and successful reuse after expiry. | nothing | done |
```

Replace the item-cooldown row with:

```markdown
| Item cooldowns | `DataComponents.USE_COOLDOWN`, `UseCooldown.seconds()`, `ItemCooldowns.getCooldownGroup`, `ItemCooldowns.isOnCooldown` | **yes.** Cobbie owns a per-item cooldown map ticked with the body; the FakePlayer's touched cooldown group is removed on lease close. `CobbieRangedTest` proves an ender pearl is refused inside cooldown, consumes nothing, and works after expiry. | nothing | done |
```

Replace remainder items 2 and 9 with:

```markdown
2. **Bows, crossbows, and tridents use a real hold/release lifecycle.** `CobbieRangedTest` proves charge over ticks, release, exact ammunition or stack consumption, cooldown where applicable, aimed projectiles, Cobbie ownership, and cancellation cleanup.
9. **Splash/lingering potions, snowballs, eggs, and ender pearls are aimed and proven.** Potions apply their effect, snowballs/eggs impact the intended wall, and an ender pearl moves Cobbie's actual body; no projectile remains owned by a phantom FakePlayer.
```

- [ ] **Step 4: Write the release note**

Create `RELEASE-0.92.0.md`:

```markdown
# Cobbie 0.92.0: he draws, aims, and releases

## Outcome

Projectile items now use a real server-thread lifecycle. Bows, crossbows, and tridents charge across ticks and release through vanilla item code; aimed throwables consume once, belong to Cobbie's body, and produce world/effect evidence. Ender pearls move Cobbie and honor a Cobbie-owned cooldown.

## Implementation

- `UseSession` owns charge/release/cancel timing.
- `BallisticAim` supplies the low-arc yaw/pitch using verified 26.3 speed and gravity.
- `ContinuousUseController` owns lease, ammunition staging, exact commit, cooldown, owner reconciliation, and pearl impact polling.
- `FakeActor.Lease` restores every borrowed actor field and removes touched actor-local cooldowns.

## Verified

| what | result |
|---|---|
| `JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon` | 401 tests, 0 failed, 6 skipped; gametest compilation passed |
| `runClientGameTest -PcobbieTests=Ranged,Use,Weapon,Combat,Mine,ToolChoice,MiningFidelity` | 7 passed of 7 |
| `runClientGameTest --no-build-cache --rerun-tasks` | 85 passed, 2 failed of 87; only brain-gated Smoke/Chat remained |
| bow/crossbow/trident/throwable/pearl assertions | all passed in `CobbieRangedTest` |

## Limits

Riptide/spin attack, fishing, critical hits, sweep, and other structural player-only behavior remain excluded. No multiplayer or voice claim is made.

## Rollback

`mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.92.0.jar" "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.92.0.jar" && mv "/c/Users/rishi/AppData/Roaming/.minecraft/mods/_parked/cobbie-0.91.0.jar" "/c/Users/rishi/AppData/Roaming/.minecraft/mods/cobbie-0.91.0.jar"`
```

- [ ] **Step 5: Commit release metadata**

```bash
git add gradle.properties RELEASE-0.92.0.md docs/PLAYER-CAPABILITIES.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Cobbie 0.92.0: he draws, aims, and releases"
```

- [ ] **Step 6: Build and validate the exact artifact**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew build --no-daemon
unzip -p build/libs/cobbie-0.92.0.jar fabric.mod.json
sha256sum build/libs/cobbie-0.92.0.jar
```

Expected: build passes; metadata names `cobbie` version `0.92.0`; the jar exists at that exact path.

- [ ] **Step 7: Lock-gate, park, install, and audit**

```bash
cd /c/Users/rishi/AppData/Roaming/.minecraft/mods
mv cobbie-0.91.0.jar cobbie-0.91.0.jar.locktest
mv cobbie-0.91.0.jar.locktest cobbie-0.91.0.jar
mkdir -p _parked
mv cobbie-0.91.0.jar _parked/cobbie-0.91.0.jar
cp /c/Users/rishi/Agent/cobbie/build/libs/cobbie-0.92.0.jar .
sha256sum cobbie-0.92.0.jar
find . -maxdepth 1 -type f -name 'cobbie-*.jar' -print
```

Expected: the lock renames succeed; exactly one line prints, `./cobbie-0.92.0.jar`; its SHA-256 matches the built jar. Run the `modcheck` skill for the all-mod Fabric-id audit. If the game lock is held, leave the artifact in `build/libs/`, keep the source commit, and report that deployment is waiting for the game to close.

---

## Self-Review and Completion Gate

Before marking Track A complete, the executor must answer every line with on-disk evidence:

- Spec mining proof: mid-break survival, crack stage, tool-speed difference, cancellation reset, completion wear exactly once, and air read-back are covered by `CobbieMiningFidelityTest` plus `CobbieToolChoiceTest`.
- Spec ranged proof: charge advances, release spawns the correct projectile, ammunition/charged payload is consumed once, cooldown is respected, aim hits the intended target/effect, and ender pearl moves the body are covered by `CobbieRangedTest`.
- Shared contract: `CobbieEntity` is the only `TaskRunner.Executor`; controllers do not call `TaskRunner`; every success carries world/body evidence.
- Cleanup: main/off hands, inventory, active-use flag, touched cooldown groups, abilities, position, rotation, and grounded state are restored on success, failure, cancellation, and exception.
- No phantom state: player list remains unchanged, no FakePlayer data file is written, and every spawned projectile's owner is Cobbie.
- Release separation: 0.91.0 contains mining only; 0.92.0 contains ranged/throwables; shared-file integration occurred serially.
- Verification: focused and full unit/client results match the expected counts above; any additional failure blocks the release.
- Artifact: built and installed jar ids/versions/hashes match; outgoing jars are parked; one-command rollback is recorded.

## Execution Handoff

Plan complete and saved to `docs/superpowers/plans/2026-11-28-track-a-hands-ranged.md`. Two execution options:

1. **Subagent-Driven (recommended)** — dispatch a fresh subagent per track-local task, with the main thread applying every shared-file hunk and reviewing between tasks.
2. **Inline Execution** — execute tasks in order with `superpowers:executing-plans`, stopping at each red/green checkpoint.

Which approach?





