# Track D1 — Cobbie Respawn Lifecycle Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A dead Cobbie returns once with the same owner, name, and XP, without duplicating the bag/armour already handed to the owner.

**Architecture:** `RespawnController` captures a small immutable death snapshot, queues it until the owner is online, and spawns through the existing entity factory on the server tick pump. Items stay with the owner because `CobbieEntity.die` already transferred them; respawn never reclaims or copies them.

**Tech Stack:** Java 25, Fabric 26.3, Fabric entity events, server tick events, JUnit 5, Fabric client gametests.

**Spec:** `docs/superpowers/specs/2026-11-28-practical-parity-design.md`

## Global Constraints

- Worktree: `C:/Users/rishi/Agent/cobbie-worktrees/track-d-lifecycle`, branch `parity/track-d-lifecycle`, baseline `1f14873`.
- Every Gradle command sets `JAVA_HOME=C:/Users/rishi/jdk25`.
- Main thread only: `Cobbie.java`, `CobbieEntity.java`, `CobbieGameTests.java`, version/release/capability docs.
- No remote push, deploy, model call, or credential change.
- Respawn delay is 40 server ticks; offline owners remain pending without item duplication.
- A successful respawn requires exactly one living Cobbie for the owner and read-back of name, owner UUID, level, and progress.

---

### Task D1.1: Prove death-to-respawn identity and non-duplication

**Files:**

- Create: `src/gametest/java/com/rishi/cobbie/gametest/CobbieRespawnTest.java`
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieGameTests.java` (main thread only)

**Interfaces:**

- Consumes: existing `/spawncobbie`, `CobbieEntity.renameTo`, `setExperience`, `getOwner`, `companionName`, and `CobbieTestSupport`.
- Produces: a registered gametest that fails because no respawn occurs.

- [ ] **Step 1: Write the failing gametest**

```java
package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

public final class CobbieRespawnTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieEntity original = CobbieTestSupport.spawn(context, server);
            var ownerId = server.computeOnServer(s -> CobbieTestSupport.owner(s).getUUID());
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.renameTo("Cob");
                body.setExperience(3, 0.25f);
                body.addItem(new ItemStack(Items.DIAMOND, 5));
                return null;
            });

            CobbieTestSupport.command(server, "kill @e[type=cobbie:cobbie]");
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isEmpty(), 100);
            } catch (Throwable t) {
                throw new AssertionError("Cobbie did not die", t);
            }
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isPresent(), 200);
            } catch (Throwable t) {
                throw new AssertionError("Cobbie did not respawn after death", t);
            }

            List<CobbieEntity> alive = server.computeOnServer(s -> s.overworld()
                    .getEntitiesOfClass(CobbieEntity.class, new net.minecraft.world.phys.AABB(
                            CobbieTestSupport.owner(s).blockPosition()).inflate(48)));
            if (alive.size() != 1) throw new AssertionError("Expected one respawned Cobbie, got " + alive.size());
            CobbieEntity returned = alive.get(0);
            if (!ownerId.equals(returned.getOwner())) throw new AssertionError("Owner identity changed");
            if (!"Cob".equals(returned.companionName())) throw new AssertionError("Name changed: " + returned.companionName());
            if (returned.experienceLevel() != 3 || Math.abs(returned.experienceProgress() - 0.25f) > 0.001f) {
                throw new AssertionError("XP changed: " + returned.experienceLevel() + "/" + returned.experienceProgress());
            }
            int ownerDiamonds = server.computeOnServer(s -> CobbieTestSupport.owner(s)
                    .getInventory().countItem(Items.DIAMOND));
            int returnedDiamonds = server.computeOnServer(s -> returned.countItem("minecraft:diamond"));
            if (ownerDiamonds != 5 || returnedDiamonds != 0) {
                throw new AssertionError("Death items duplicated or vanished: owner=" + ownerDiamonds
                        + " returned=" + returnedDiamonds);
            }
            System.out.println("[gametest] respawn ok: same owner/name/XP, items remain with owner");
        }
    }
}
```

- [ ] **Step 2: Register the test and verify red**

Add `new CobbieRespawnTest()` to `CobbieGameTests.ALL`, then run:

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Respawn --no-build-cache --rerun-tasks
```

Expected: failure at `Cobbie did not respawn after death`.

### Task D1.2: Implement the queued respawn controller

**Files:**

- Create: `src/main/java/com/rishi/cobbie/lifecycle/RespawnController.java`
- Modify: `src/main/java/com/rishi/cobbie/Cobbie.java` (main thread only)

**Interfaces:**

- Consumes: Fabric `ServerLivingEntityEvents.AFTER_DEATH`, `ServerTickEvents.END_SERVER_TICK`, `CobbieEntities.COBBIE`, `EntitySpawnReason.COMMAND`.
- Produces: `RespawnController.onDeath(LivingEntity, DamageSource)` and `tick(MinecraftServer)`.

- [ ] **Step 1: Write the controller**

```java
package com.rishi.cobbie.lifecycle;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.entity.CobbieEntities;
import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;

public final class RespawnController {
    private static final int DELAY_TICKS = 40;
    private static final Queue<Pending> PENDING = new ArrayDeque<>();

    private record Pending(UUID owner, String name, int level, float progress, long dueTick) {}

    private RespawnController() {}

    public static void onDeath(LivingEntity dead, DamageSource source) {
        if (!(dead instanceof CobbieEntity cobbie) || cobbie.getOwner() == null) return;
        UUID owner = cobbie.getOwner();
        String name = cobbie.companionName();
        int level = cobbie.experienceLevel();
        float progress = cobbie.experienceProgress();
        long due = cobbie.getServer().getTickCount() + DELAY_TICKS;
        PENDING.removeIf(p -> p.owner.equals(owner));
        PENDING.add(new Pending(owner, name, level, progress, due));
    }

    public static void tick(MinecraftServer server) {
        int size = PENDING.size();
        for (int i = 0; i < size; i++) {
            Pending pending = PENDING.poll();
            if (pending == null) break;
            ServerPlayer owner = server.getPlayerList().getPlayer(pending.owner);
            if (owner == null || server.getTickCount() < pending.dueTick) {
                PENDING.add(pending);
                continue;
            }
            if (hasLiving(server, pending.owner)) continue;
            ServerLevel level = owner.level();
            CobbieEntity fresh = CobbieEntities.COBBIE.create(level, EntitySpawnReason.COMMAND);
            if (fresh == null) {
                PENDING.add(pending);
                continue;
            }
            fresh.setOwner(pending.owner);
            fresh.setExperience(pending.level, pending.progress);
            String refusal = fresh.renameTo(pending.name);
            if (refusal != null) {
                fresh.discard();
                PENDING.add(pending);
                continue;
            }
            Vec3 at = owner.position();
            fresh.setPos(at.x + 2.0, at.y, at.z + 2.0);
            fresh.startFollowing();
            if (!level.addFreshEntity(fresh)) {
                fresh.discard();
                PENDING.add(pending);
                continue;
            }
            Cobbie.LOGGER.info("Cobbie respawned for {} as {}", pending.owner, pending.name);
        }
    }

    private static boolean hasLiving(MinecraftServer server, UUID owner) {
        for (ServerLevel level : server.getAllLevels()) {
            if (!level.getEntitiesOfClass(CobbieEntity.class,
                    e -> e.isAlive() && !e.isRemoved() && owner.equals(e.getOwner())).isEmpty()) return true;
        }
        return false;
    }
}
```

- [ ] **Step 2: Wire death and tick events**

In `Cobbie.onInitialize`, register:

```java
net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register(
        (living, source) -> com.rishi.cobbie.lifecycle.RespawnController.onDeath(living, source));
```

Inside the existing `ServerTickEvents.END_SERVER_TICK` callback add:

```java
com.rishi.cobbie.lifecycle.RespawnController.tick(server);
```

- [ ] **Step 3: Verify green**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Respawn,DeathLoot,Reattach,Persistence --no-build-cache --rerun-tasks
```

Expected: all four classes pass; exactly one companion returns and item counts do not duplicate.

### Task D1.3: Regression gate and handoff

- [ ] Run the full unit suite and full client suite.
- [ ] Confirm only the known brain-gated classes may fail.
- [ ] Record commit hash and focused/full results in the report.
- [ ] Do not build, deploy, bump version, or merge; the 0.95.0 integrator owns those steps.
