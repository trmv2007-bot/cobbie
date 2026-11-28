# Track C Survival Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement Cobbie's mending, vanilla material-anvil repair, and autonomous hunt → raw food → furnace cooking → eating, with direct client-gametest proof.

**Architecture:** `GearMaintenance` owns repair policy and mirrors the verified vanilla XP-repair allocation; `FoodPreparation` owns recipe-based raw/cooked food classification, furnace/fuel discovery, and meal-plan construction. `CobbieEntity` remains the only integration point: XP absorption calls mending before banking, the existing anvil verb delegates material repair to a real `AnvilMenu`, hunger suppresses raw auto-eating only when a viable cook chain exists, and a server-tick hook starts ordered `TaskRunner` meal plans before autonomy can offer another hunt.

**Tech Stack:** Java 25, Fabric Loader 0.19.5, Fabric API 0.162.0+26.3, Minecraft 26.3 unobfuscated/Mojang-mapped, Loom 1.17-SNAPSHOT, JUnit Jupiter 5.10.0, Fabric client gametest harness.

**Spec:** `C:/Users/rishi/Agent/cobbie/docs/superpowers/specs/2026-11-28-practical-parity-design.md` (`docs/superpowers/specs/2026-11-28-practical-parity-design.md` in the repository).

## Global Constraints

- Baseline commit: `1f14873d145640697119a94c600f301302f3c7f1`; Cobbie `0.90.0`.
- Minecraft version: `26.3`; Java release and runtime: `25`; every Gradle invocation must set `JAVA_HOME=C:/Users/rishi/jdk25`.
- Track C delivers the `0.94.0 — gear and food` feature set; this plan stops at source/test completion. Version bump, release notes, jar build/install, and local `master` merge belong to the main-thread release sequence.
- Do not push remotely, publish, or merge a track branch directly to `master`.
- Shared files are integrated by the main thread only. Subagent implementers stop before editing `CobbieEntity.java`, `FakeActor.java`, `ActionVocabulary.java`, `ActionParser.java`, or `CobbieConfig.java` and return the exact integration hunk; the main thread applies and commits it. Tasks run serially within this track.
- Do not edit Gradle wrapper files. Do not edit build files for this feature plan.
- Every multi-tick meal uses the existing `TaskRunner`; controllers never call `TaskRunner` directly and never report success without world/body evidence.
- Re-check permissions at execution time. Cooking requires container permission, collection requires collection permission, hunting requires combat permission, and material anvil work requires crafting permission.
- Preserve items on every refusal: no XP, material, fuel, raw food, or gear is spent until the relevant vanilla/world result is verified.
- Use the real furnace and real `AnvilMenu`; do not approximate repair damage, recipe output, or anvil cost with a hardcoded table.
- Keep raw-food auto-eating as an emergency fallback when no permitted furnace/fuel chain exists; never let it consume raw meat while a viable cook chain is pending.
- Current-checkout note: read-only inspection found `master` at `94273766b30657e6bf8a3b41182af7de3d285ac4`, but every existing file named in this plan is byte-for-byte unchanged from `1f14873`. Execute from a fresh worktree rooted at `1f14873`, not from unrelated current-checkout changes.

### Execution preflight

The approved worktree already exists. Verify it before Task 1; do not create another worktree.

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival"
git branch --show-current
git rev-parse --verify HEAD
git status --short
```

Expected: branch `parity/track-c-survival`, HEAD `1f14873d145640697119a94c600f301302f3c7f1`, and a clean status.

---

## Verified vanilla contract (Minecraft 26.3)

The following names were checked against `C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar` before this plan named them. Re-run these probes if the Minecraft version changes.

```bash
JAR="C:/Users/rishi/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar"
JAVA_HOME=C:/Users/rishi/jdk25 "C:/Users/rishi/jdk25/bin/javap.exe" -p -cp "$JAR" net.minecraft.world.entity.ExperienceOrb net.minecraft.world.item.enchantment.EnchantmentHelper net.minecraft.world.item.enchantment.EnchantmentEffectComponents
JAVA_HOME=C:/Users/rishi/jdk25 "C:/Users/rishi/jdk25/bin/javap.exe" -p -c -cp "$JAR" net.minecraft.world.entity.ExperienceOrb
JAVA_HOME=C:/Users/rishi/jdk25 "C:/Users/rishi/jdk25/bin/javap.exe" -p -c -cp "$JAR" net.minecraft.world.inventory.AnvilMenu
JAVA_HOME=C:/Users/rishi/jdk25 "C:/Users/rishi/jdk25/bin/javap.exe" -p -cp "$JAR" net.minecraft.world.item.ItemStack net.minecraft.world.item.crafting.SingleRecipeInput net.minecraft.world.item.crafting.RecipeManager net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity
```

| Behaviour | Verified 26.3 evidence | Consequence for this plan |
|---|---|---|
| Mending candidate scan | `EnchantmentHelper.getRandomItemWith(DataComponentType<?>, LivingEntity, Predicate<ItemStack>)` iterates `EquipmentSlot.VALUES`, checks `DataComponents.ENCHANTMENTS`, requires the enchantment effect on that slot, then chooses with the entity RNG. `ExperienceOrb` passes `ItemStack::isDamaged`. | Cobbie's worn/held slots are the scan; the custom bag is not a vanilla mending slot. |
| Mending repair ratio and remainder | `ExperienceOrb.repairPlayerItems` calls `EnchantmentHelper.modifyDurabilityToRepairFromXp(ServerLevel, ItemStack, int)`, clamps repair to current damage, subtracts damage, and recursively banks `points - points * repaired / capacity`. `data/minecraft/enchantment/mending.json` has `repair_with_xp` multiply factor `2.0`. | Mirror the allocation exactly and pass only the remainder to Cobbie's existing point-based `addExperience`. |
| Repair-material legality | `ItemStack.isValidRepairItem(ItemStack)` reads `DataComponents.REPAIRABLE` and delegates to `Repairable.isValidRepairItem(ItemStack)`. | Never infer material from item names; ask the target stack. |
| Material-anvil result and charge | `AnvilMenu.createResult()` handles the material branch, repairs up to `min(damage, maxDamage / 4)` per material unit, records `repairItemCountCost`, and exposes `getCost()`. `mayPickup` checks `Player.experienceLevel >= cost`; `onTake` calls `giveExperienceLevels(-cost)` and consumes the recorded material count. | Put one target and one material into a real menu, click result slot `2`, and use the menu's output/cost as the oracle. |
| Smelting lookup | `RecipeManager.getRecipeFor(RecipeType<T>, RecipeInput, Level)` and `SingleRecipeInput(ItemStack)` are the APIs already used by `CobbieEntity.smeltResultFor`. | Raw food is any carried/ground item whose smelting result has `DataComponents.FOOD` with positive nutrition; no raw-meat name list. |
| Furnace fuel | `Containers.isFuel` already wraps `DataComponents.COOKING_FUEL`; `AbstractFurnaceBlockEntity` is the furnace container type. Existing slot constants are input `0`, fuel `1`, result `2`. | Discover real furnaces and accept fuel by the same component the furnace reads. |
| Eating | Existing `Hunger.consume` already calls `ItemStack.use` and `finishUsingItem` on Cobbie's body-forwarding actor. `FoodProperties.nutrition()` and `saturation()` are verified record accessors. | Reuse the existing consumption path for a named cooked item; do not reimplement nutrition/effects/remainders. |

## File map

| File | Responsibility | Tasks |
|---|---|---|
| `src/main/java/com/rishi/cobbie/survival/GearMaintenance.java` | New: vanilla-equivalent XP mending; gear references; damaged-gear and repair-material selection. | 1, 2 |
| `src/main/java/com/rishi/cobbie/survival/FoodPreparation.java` | New: recipe-based raw/cooked classification; nearest usable furnace/fuel check; ordered meal plans; server-tick meal policy. | 3, 5 |
| `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java` | Mending-before-XP hook; material-anvil branch; raw-food policy query; `eat` dispatch; serialized meal tick before autonomy. | 1, 2, 3, 4, 5 |
| `src/main/java/com/rishi/cobbie/actor/FakeActor.java` | New real-menu material repair operation with actor-state cleanup. | 2 |
| `src/main/java/com/rishi/cobbie/entity/Hunger.java` | Named cooked-food consumption; prepared-food-first ranking; conditional raw auto-eat suppression. | 3, 4 |
| `src/main/java/com/rishi/cobbie/action/ActionVocabulary.java` | Add the world-changing `eat` verb and prompt description. | 4 |
| `src/main/java/com/rishi/cobbie/config/CobbieConfig.java` | Permit `eat` as a body action without inventing a new permission switch. | 4 |
| `src/main/java/com/rishi/cobbie/brain/ActionParser.java` | Require a nonblank food target for `eat`. | 4 |
| `src/gametest/java/com/rishi/cobbie/gametest/CobbieExperienceTest.java` | Worn and held mending, XP remainder, non-mending control. | 1 |
| `src/gametest/java/com/rishi/cobbie/gametest/CobbieAnvilTest.java` | Real-menu material repair oracle, exact material/XP consumption, refusal controls. | 2 |
| `src/gametest/java/com/rishi/cobbie/gametest/CobbieHungerTest.java` | Raw auto-eat suppression, cooked-first preference, emergency raw fallback. | 3 |
| `src/gametest/java/com/rishi/cobbie/gametest/CobbieFoodChainTest.java` | New: queued smelt→eat and direct kill→raw→cook→eat proof. | 4, 5 |
| `src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java` | `eat` allowed/described/normalised/world-changing. | 4 |
| `src/test/java/com/rishi/cobbie/brain/ActionParserTest.java` | `eat` target parsing and missing-target rejection. | 4 |

Reviewed without a behavior edit: `CobbieEntity.java:3192-3227` already resolves smelting recipes; `CobbieEntity.java:3339-3407` already drives real furnace input/fuel/result; `CobbieEntity.java:3737-3781` is crafting-grid repair and remains separate; `OpportunityAssessor.java:286-302` remains a hunt offer only. The new meal tick runs before `opportunityTick`, while `mayHunt()` already treats raw food in the bag as `carriesFood()`, so autonomy cannot offer a second hunt behind a pending meal.

## Final interface catalog

These exact signatures are the contract across tasks. Later tasks may add, but may not rename, them.

```java
// com.rishi.cobbie.survival.GearMaintenance
public static int mend(ServerLevel level, LivingEntity wearer, int points);
public record GearRef(ItemStack stack, int bagSlot, EquipmentSlot equipmentSlot) {}
public static List<GearRef> scan(CobbieEntity body);
public static Optional<GearRef> findDamaged(List<GearRef> refs, String targetId);
public static Optional<GearRef> findMaterial(List<GearRef> refs, ItemStack gear, String materialId);
public boolean isBag();
public ItemStack replace(CobbieEntity body, ItemStack value);
public void shrinkOne(CobbieEntity body);

// com.rishi.cobbie.actor.FakeActor
public static AnvilOutcome applyMaterialRepair(CobbieEntity body, ServerLevel level, BlockPos anvil,
        ItemStack item, ItemStack material, int xpLevel, float progress);

// com.rishi.cobbie.survival.FoodPreparation
public record RawFood(String rawId, String cookedId) {}
public static Optional<RawFood> cookedVersion(ServerLevel level, ItemStack stack);
public static boolean isRawFood(ServerLevel level, ItemStack stack);
public static Optional<RawFood> rawFoodIn(ServerLevel level, Container bag, ItemStack hand);
public static Optional<BlockPos> findFurnace(ServerLevel level, BlockPos origin, RawFood food);
public static boolean hasFuel(Container furnace, Container bag, ItemStack hand);
public static boolean canPrepareRawFood(CobbieEntity body);
public record MealPlan(String rawId, String cookedId, BlockPos furnace, BlockPos pickup,
        List<ActionIntent> steps) {}
public static Optional<MealPlan> plan(CobbieEntity body);
public void tick(CobbieEntity body);

// com.rishi.cobbie.entity.Hunger
boolean tryEat(String registryId);

// com.rishi.cobbie.entity.CobbieEntity
public boolean canPrepareRawFood();
public boolean wantsFood();
public boolean hasQueuedTasks();
private ActionOutcome startEat(ActionIntent intent);
private void foodPreparationTick();
```

`GearRef.bagSlot >= 0` means the custom bag; otherwise `equipmentSlot` names the worn/held slot. `MAINHAND` replacement uses `setItemInHand`; every other equipment slot uses `setItemSlot`.

## Task 1: Mend worn and held gear before banking XP

**Files:**
- Create: `src/main/java/com/rishi/cobbie/survival/GearMaintenance.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java:3452-3464`
- Test: `src/gametest/java/com/rishi/cobbie/gametest/CobbieExperienceTest.java:72-92`

**Interfaces:**
- Consumes: vanilla `ServerLevel`, `LivingEntity`, `EquipmentSlot.VALUES`, `EnchantmentEffectComponents.REPAIR_WITH_XP`, `EnchantmentHelper.getRandomItemWith`, `EnchantmentHelper.modifyDurabilityToRepairFromXp`.
- Produces: `GearMaintenance.mend(ServerLevel, LivingEntity, int)` returning unspent XP points; `CobbieEntity.absorbExperience` banks only that remainder.

> **Execution correction (2026-11-28):** Minecraft 26.3 bytecode and the live gametest show the plan's
> hardcoded 2:1 remainder below is wrong. The vanilla integer allocation repairs one damage and banks all
> 3 points from a 3-point orb, or all 2 points from a 2-point orb. Final tests assert those totals and the
> `repaired <= 0` branch returns 0. Ignore the original `progress == 6` / `progress == 1` expectations.

- [ ] **Step 1: Add the failing worn/held mending tests**

Add these imports to `CobbieExperienceTest.java`:

```java
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
```

Insert the three calls immediately after the save/reload assertion and before the existing success `System.out.println`:

```java
mendingRepairsWornGearBeforeBanking(server);
mendingRepairsHeldGearAndBanksRemainder(server);
unenchantedGearDoesNotMend(server);
```

Add these exact methods and helpers to the class:

```java
private void mendingRepairsWornGearBeforeBanking(TestServerContext server) {
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        cobbie.setExperience(0, 4.0f);
        cobbie.setItemSlot(EquipmentSlot.CHEST, mendingStack(s, Items.IRON_CHESTPLATE, 1));
        ExperienceOrb.award(s.overworld(), cobbie.position(), 3);
        return null;
    });
    try {
        server.waitFor(s -> damageInSlot(s, EquipmentSlot.CHEST) == 0
                && progressOf(s) == 6, 300);
    } catch (Throwable t) {
        throw new AssertionError("Mending did not repair worn gear before banking XP: damage="
                + server.computeOnServer(s -> damageInSlot(s, EquipmentSlot.CHEST))
                + " progress=" + server.computeOnServer(CobbieExperienceTest::progressOf), t);
    }
    if (server.computeOnServer(s -> damageInSlot(s, EquipmentSlot.CHEST)) != 0) {
        throw new AssertionError("The worn mending item is still damaged");
    }
    if (server.computeOnServer(CobbieExperienceTest::progressOf) != 6) {
        throw new AssertionError("Three XP repaired one damage at the verified 2:1 ratio;"
                + " the two-point remainder was not banked");
    }
}

private void mendingRepairsHeldGearAndBanksRemainder(TestServerContext server) {
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        cobbie.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        cobbie.setExperience(0, 0.0f);
        cobbie.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                mendingStack(s, Items.IRON_PICKAXE, 1));
        ExperienceOrb.award(s.overworld(), cobbie.position(), 2);
        return null;
    });
    try {
        server.waitFor(s -> heldDamage(s) == 0 && progressOf(s) == 1, 300);
    } catch (Throwable t) {
        throw new AssertionError("Mending did not repair held gear and preserve its remainder:"
                + " heldDamage=" + server.computeOnServer(CobbieExperienceTest::heldDamage)
                + " progress=" + server.computeOnServer(CobbieExperienceTest::progressOf), t);
    }
}

private void unenchantedGearDoesNotMend(TestServerContext server) {
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        cobbie.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        cobbie.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        ItemStack helmet = new ItemStack(Items.IRON_HELMET);
        helmet.setDamageValue(1);
        cobbie.setItemSlot(EquipmentSlot.HEAD, helmet);
        cobbie.setExperience(0, 0.0f);
        ExperienceOrb.award(s.overworld(), cobbie.position(), 5);
        return null;
    });
    try {
        server.waitFor(s -> progressOf(s) == 5, 300);
    } catch (Throwable t) {
        throw new AssertionError("XP without mending was not banked", t);
    }
    if (server.computeOnServer(s -> damageInSlot(s, EquipmentSlot.HEAD)) != 1) {
        throw new AssertionError("Unenchanted armour was repaired without mending");
    }
}

private static ItemStack mendingStack(net.minecraft.server.MinecraftServer server,
                                      Item item, int damage) {
    ItemStack stack = new ItemStack(item);
    var lookup = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
    var mending = lookup.getOrThrow(Enchantments.MENDING);
    var mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
    mutable.set(mending, 1);
    stack.set(net.minecraft.core.component.DataComponents.ENCHANTMENTS, mutable.toImmutable());
    stack.setDamageValue(damage);
    return stack;
}

private static int damageInSlot(net.minecraft.server.MinecraftServer server, EquipmentSlot slot) {
    return CobbieTestSupport.cobbie(server).map(c -> c.getItemBySlot(slot).getDamageValue())
            .orElse(-1);
}

private static int heldDamage(net.minecraft.server.MinecraftServer server) {
    return CobbieTestSupport.cobbie(server).map(c -> c.getMainHandItem().getDamageValue())
            .orElse(-1);
}
```

The production break these tests catch is “absorb XP first” or “scan only the bag”: either leaves the worn/held stack damaged and banks all points.

- [ ] **Step 2: Run the focused test and verify the correct red**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Experience
```

Expected: the original orb/save assertions pass, then `mendingRepairsWornGearBeforeBanking` fails after 300 ticks with worn damage `1` and progress `7` instead of damage `0` and progress `6`.

- [ ] **Step 3: Create `GearMaintenance` with the vanilla allocation**

```java
package com.rishi.cobbie.survival;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantedItemInUse;

import java.util.Optional;

/** Repair policy for Cobbie's worn and held gear. */
public final class GearMaintenance {
    private GearMaintenance() {}

    /**
     * Mirrors Minecraft 26.3 ExperienceOrb.repairPlayerItems: choose a damaged equipped/held
     * stack with REPAIR_WITH_XP, apply the enchantment's repair multiplier, and return the
     * unspent point remainder. The custom bag is deliberately not a vanilla mending slot.
     */
    public static int mend(ServerLevel level, LivingEntity wearer, int points) {
        int remaining = Math.max(0, points);
        while (remaining > 0) {
            Optional<EnchantedItemInUse> chosen = EnchantmentHelper.getRandomItemWith(
                    EnchantmentEffectComponents.REPAIR_WITH_XP, wearer, ItemStack::isDamaged);
            if (chosen.isEmpty()) return remaining;

            ItemStack stack = chosen.get().itemStack();
            int capacity = EnchantmentHelper.modifyDurabilityToRepairFromXp(level, stack, remaining);
            int repaired = Math.min(capacity, stack.getDamageValue());
            if (repaired <= 0) return remaining;

            stack.setDamageValue(stack.getDamageValue() - repaired);
            int leftover = remaining - remaining * repaired / capacity;
            if (leftover <= 0) return 0;
            remaining = leftover;
        }
        return 0;
    }
}
```

- [ ] **Step 4: Hook mending into XP absorption**

Replace the final line of `CobbieEntity.absorbExperience()`:

```java
if (gained > 0) addExperience(gained);
```

with:

```java
if (gained <= 0) return;
int remainder = com.rishi.cobbie.survival.GearMaintenance.mend(
        (ServerLevel) level(), this, gained);
if (remainder > 0) addExperience(remainder);
```

Do not change `addExperience` or the saved level/progress representation; `GearMaintenance` allocates raw XP points, then `addExperience` normalizes the remainder into Cobbie's level/progress bar.

- [ ] **Step 5: Run the focused test and verify green**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Experience
```

Expected: all original experience assertions plus worn mending (`damage 1 → 0`, progress `4 + 2 = 6`), held mending (`2 points → 1 repair + 1 banked`), and the unenchanted control pass.

- [ ] **Step 6: Commit the serialized integration**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && git add src/main/java/com/rishi/cobbie/survival/GearMaintenance.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/gametest/java/com/rishi/cobbie/gametest/CobbieExperienceTest.java && git commit -m "feat: mend worn and held gear before banking xp"
```

---

## Task 2: Repair damaged gear with real anvil materials

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/survival/GearMaintenance.java`
- Modify: `src/main/java/com/rishi/cobbie/actor/FakeActor.java:406-459`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java:3895-3988`
- Test: `src/gametest/java/com/rishi/cobbie/gametest/CobbieAnvilTest.java:69-92`

**Interfaces:**
- Consumes: `GearMaintenance.mend`; vanilla `ItemStack.isValidRepairItem`, `AnvilMenu.createResult`, `AnvilMenu.getCost`, result-slot click.
- Produces: `GearMaintenance.GearRef`, `scan`, `findDamaged`, `findMaterial`; `FakeActor.applyMaterialRepair`; `CobbieEntity.materialRepairFromBag`.

- [ ] **Step 1: Add the failing real-menu material-repair tests**

Add these imports to `CobbieAnvilTest.java`:

```java
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
```

Add both calls after the existing funded-book assertions and before the success print:

```java
materialRepairMatchesVanillaMenu(server);
wrongRepairMaterialIsRefusedWithoutSpendingIt(server);
```

Add these exact methods and helpers:

```java
private void materialRepairMatchesVanillaMenu(TestServerContext server) {
    BlockPos anvil = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition()
            .offset(2, -1, 0));
    server.computeOnServer(s -> {
        CobbieTestSupport.command(s, "setblock " + anvil.getX() + " " + anvil.getY() + " "
                + anvil.getZ() + " minecraft:anvil");
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        cobbie.addItem(damagedSword());
        cobbie.addItem(new ItemStack(Items.DIAMOND, 3));
        cobbie.addItem(new ItemStack(Items.COBBLESTONE, 2));
        cobbie.setExperience(3, 0.25f);
        return null;
    });

    int[] oracle = server.computeOnServer(s -> {
        var menu = new AnvilMenu(0, CobbieTestSupport.owner(s).getInventory(),
                ContainerLevelAccess.create(s.overworld(), anvil));
        menu.getSlot(0).set(damagedSword());
        menu.getSlot(1).set(new ItemStack(Items.DIAMOND));
        menu.createResult();
        ItemStack offered = menu.getSlot(2).getItem().copy();
        if (offered.isEmpty()) throw new AssertionError("Vanilla refused the material-repair oracle");
        return new int[] {offered.getDamageValue(), menu.getCost()};
    });

    String refusal = anvilMaterial(server, "diamond_sword", "material");
    if (refusal != null) throw new AssertionError("material anvil refused outright: " + refusal);
    CobbieTestSupport.awaitPlanSettled(server, 300);

    int damage = server.computeOnServer(s -> mostDamaged(s, Items.DIAMOND_SWORD));
    int diamonds = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:diamond"));
    int cobble = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:cobblestone"));
    int levelAfter = server.computeOnServer(CobbieAnvilTest::level);
    float progressAfter = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .experienceProgress());
    if (damage != oracle[0]) {
        throw new AssertionError("Material repair damage " + damage + " != vanilla menu "
                + oracle[0] + ". " + lastReport(server));
    }
    if (diamonds != 2) throw new AssertionError("One diamond was not consumed exactly once: " + diamonds);
    if (cobble != 2) throw new AssertionError("Unrelated cobblestone changed: " + cobble);
    if (levelAfter != 3 - oracle[1] || Math.abs(progressAfter - 0.25f) > 0.001f) {
        throw new AssertionError("Anvil XP mismatch: level=" + levelAfter + " progress=" + progressAfter
                + " vanillaCost=" + oracle[1]);
    }

    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        cobbie.addItem(damagedSword());
        cobbie.setExperience(0, 0.0f);
        return null;
    });
    String shortRefusal = anvilMaterial(server, "diamond_sword", "material");
    if (shortRefusal != null) throw new AssertionError("level-short material anvil refused outright");
    CobbieTestSupport.awaitPlanSettled(server, 300);
    if (server.computeOnServer(s -> mostDamaged(s, Items.DIAMOND_SWORD)) != 100) {
        throw new AssertionError("A level-short repair changed the sword");
    }
    if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:diamond")) != 2) {
        throw new AssertionError("A level-short repair spent a diamond");
    }
    if (!reportSays(server, "level")) {
        throw new AssertionError("The level-short refusal did not explain XP: " + lastReport(server));
    }
}

private void wrongRepairMaterialIsRefusedWithoutSpendingIt(TestServerContext server) {
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        ItemStack pickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
        pickaxe.setDamageValue(100);
        cobbie.addItem(pickaxe);
        cobbie.addItem(new ItemStack(Items.COBBLESTONE, 1));
        cobbie.setExperience(5, 0.0f);
        return null;
    });
    int cobbleBefore = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:cobblestone"));
    String refusal = anvilMaterial(server, "diamond_pickaxe", "material:cobblestone");
    if (refusal != null) throw new AssertionError("wrong-material anvil refused outright");
    CobbieTestSupport.awaitPlanSettled(server, 300);
    if (server.computeOnServer(s -> mostDamaged(s, Items.DIAMOND_PICKAXE)) != 100) {
        throw new AssertionError("Wrong material repaired the pickaxe");
    }
    if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:cobblestone")) != cobbleBefore) {
        throw new AssertionError("Wrong material was consumed");
    }
    if (server.computeOnServer(CobbieAnvilTest::level) != 5) {
        throw new AssertionError("Wrong material spent XP");
    }
    if (!reportSays(server, "not a repair material")) {
        throw new AssertionError("Wrong-material refusal was not explicit: " + lastReport(server));
    }
}

private static ItemStack damagedSword() {
    ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
    sword.setDamageValue(100);
    return sword;
}

private static String anvilMaterial(TestServerContext server, String target, String mode) {
    return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
            "repair my gear with material",
            List.of(new ActionIntent(ActionVocabulary.ANVIL, target, 0, 0, 0, mode))));
}

private static int mostDamaged(net.minecraft.server.MinecraftServer server,
                               net.minecraft.world.item.Item item) {
    CobbieEntity cobbie = CobbieTestSupport.cobbie(server).orElseThrow();
    int worst = -1;
    for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
        ItemStack stack = cobbie.getInventoryContainer().getItem(i);
        if (!stack.isEmpty() && stack.is(item)) worst = Math.max(worst, stack.getDamageValue());
    }
    ItemStack hand = cobbie.getMainHandItem();
    if (!hand.isEmpty() && hand.is(item)) worst = Math.max(worst, hand.getDamageValue());
    return worst;
}
```

- [ ] **Step 2: Run the focused test and verify the correct red**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Anvil
```

Expected: the original book tests pass; `materialRepairMatchesVanillaMenu` settles with sword damage still `100` instead of the vanilla oracle, because `data="material"` currently enters the enchanted-book lookup.

- [ ] **Step 3: Extend `GearMaintenance` with location-safe gear and material selection**

Add imports for `BlockPos`-independent types only as needed:

```java
import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
```

Add these types and methods inside `GearMaintenance`:

```java
public record GearRef(ItemStack stack, int bagSlot, EquipmentSlot equipmentSlot) {
    public boolean isBag() {
        return bagSlot >= 0;
    }

    public ItemStack replace(CobbieEntity body, ItemStack value) {
        ItemStack safe = value == null ? ItemStack.EMPTY : value.copy();
        if (isBag()) {
            body.getInventoryContainer().setItem(bagSlot, safe);
        } else if (equipmentSlot == EquipmentSlot.MAINHAND) {
            body.setItemInHand(InteractionHand.MAIN_HAND, safe);
        } else {
            body.setItemSlot(equipmentSlot, safe);
        }
        return safe;
    }

    public void shrinkOne(CobbieEntity body) {
        stack.shrink(1);
        if (stack.isEmpty()) replace(body, ItemStack.EMPTY);
    }
}

/** Bag first, then worn/held slots, with identity de-duplication for MAIN_HAND. */
public static List<GearRef> scan(CobbieEntity body) {
    List<GearRef> refs = new ArrayList<>();
    IdentityHashMap<ItemStack, Boolean> seen = new IdentityHashMap<>();
    for (int slot = 0; slot < body.getInventoryContainer().getContainerSize(); slot++) {
        ItemStack stack = body.getInventoryContainer().getItem(slot);
        if (!stack.isEmpty() && seen.put(stack, Boolean.TRUE) == null) {
            refs.add(new GearRef(stack, slot, null));
        }
    }
    for (EquipmentSlot slot : EquipmentSlot.VALUES) {
        ItemStack stack = body.getItemBySlot(slot);
        if (!stack.isEmpty() && seen.put(stack, Boolean.TRUE) == null) {
            refs.add(new GearRef(stack, -1, slot));
        }
    }
    return List.copyOf(refs);
}

/** Null/blank target chooses the most damaged matching stack; ties keep scan order. */
public static Optional<GearRef> findDamaged(List<GearRef> refs, String targetId) {
    GearRef best = null;
    for (GearRef ref : refs) {
        ItemStack stack = ref.stack();
        if (!stack.isDamageableItem() || !stack.isDamaged()
                || stack.getDamageValue() >= stack.getMaxDamage()) continue;
        if (targetId != null && !targetId.isBlank()
                && !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(targetId)) continue;
        if (best == null || stack.getDamageValue() > best.stack().getDamageValue()) best = ref;
    }
    return Optional.ofNullable(best);
}

/** Null/blank material id lets the target's REPAIRABLE component choose. */
public static Optional<GearRef> findMaterial(List<GearRef> refs, ItemStack gear, String materialId) {
    for (GearRef ref : refs) {
        ItemStack candidate = ref.stack();
        if (candidate == gear || candidate.isEmpty()) continue;
        if (!gear.isValidRepairItem(candidate)) continue;
        if (materialId != null && !materialId.isBlank()
                && !BuiltInRegistries.ITEM.getKey(candidate.getItem()).toString().equals(materialId)) {
            continue;
        }
        return Optional.of(ref);
    }
    return Optional.empty();
}
```

- [ ] **Step 4: Add the real-menu material repair operation to `FakeActor`**

Insert after `applyBook`:

```java
/**
 * Repair one damaged stack with one vanilla-valid repair material at a real anvil.
 * The menu owns damage, cost, pickup legality, and input consumption; this method only
 * stages copies and returns the post-click result.
 */
public static AnvilOutcome applyMaterialRepair(CobbieEntity body, ServerLevel level, BlockPos anvil,
        ItemStack item, ItemStack material, int xpLevel, float progress) {
    FakePlayer actor = place(body, level, ItemStack.EMPTY, null);
    if (actor == null) {
        return new AnvilOutcome(false, "no server world", item, xpLevel, progress, 0);
    }
    boolean oldInstabuild = actor.getAbilities().instabuild;
    int oldLevel = actor.experienceLevel;
    float oldProgress = actor.experienceProgress;
    try {
        actor.getAbilities().instabuild = false;
        actor.experienceLevel = xpLevel;
        actor.experienceProgress = progress;
        var access = net.minecraft.world.inventory.ContainerLevelAccess.create(level, anvil);
        var menu = new net.minecraft.world.inventory.AnvilMenu(0, actor.getInventory(), access);
        try {
            menu.getSlot(0).set(item.copyWithCount(1));
            menu.getSlot(1).set(material.copyWithCount(1));
            menu.createResult();
            ItemStack offered = menu.getSlot(2).getItem().copy();
            if (offered.isEmpty() || offered.getItem() != item.getItem()
                    || offered.getDamageValue() >= item.getDamageValue()) {
                return new AnvilOutcome(false, "the anvil will not repair that with this material",
                        item, xpLevel, progress, 0);
            }
            menu.clicked(2, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, actor);
            ItemStack taken = menu.getCarried().copy();
            if (taken.isEmpty()) {
                return new AnvilOutcome(false,
                        "I need more levels for that than I have (" + xpLevel + ")",
                        item, xpLevel, progress, 0);
            }
            int afterLevel = actor.experienceLevel;
            float afterProgress = actor.experienceProgress;
            return new AnvilOutcome(true, null, taken, afterLevel, afterProgress,
                    xpLevel - afterLevel);
        } finally {
            menu.setCarried(ItemStack.EMPTY);
            menu.getSlot(0).set(ItemStack.EMPTY);
            menu.getSlot(1).set(ItemStack.EMPTY);
            menu.getSlot(2).set(ItemStack.EMPTY);
        }
    } catch (RuntimeException e) {
        return new AnvilOutcome(false,
                "the anvil went wrong (" + e.getClass().getSimpleName() + ")",
                item, xpLevel, progress, 0);
    } finally {
        actor.experienceLevel = oldLevel;
        actor.experienceProgress = oldProgress;
        actor.getAbilities().instabuild = oldInstabuild;
        clearHand(actor);
    }
}
```

- [ ] **Step 5: Route `anvil` material mode before the existing book path**

At the start of `anvilFromBag`, after the real anvil is found and before `Pick work`, insert:

```java
String mode = intent.data() == null ? "" : intent.data().trim().toLowerCase(Locale.ROOT);
if (mode.equals("material") || mode.startsWith("material:")) {
    return materialRepairFromBag(intent, mode);
}
```

Add the new handler immediately after `anvilFromBag`:

```java
private ActionOutcome materialRepairFromBag(ActionIntent intent, String mode) {
    if (!CobbieConfig.permits("anvil")) {
        return ActionOutcome.fail("anvil", "making things is switched off — /cobbie permit crafting on");
    }
    if (!(level() instanceof ServerLevel serverLevel)) {
        return ActionOutcome.fail("anvil", "no server world");
    }
    BlockPos anvil = findAnvil();
    if (anvil == null) return ActionOutcome.fail("anvil", "I need an anvil and there is none near me");

    String asked = intent.target() == null ? "" : intent.target().trim();
    String targetId = asked.isEmpty() ? null : resolveItemId(asked);
    if (!asked.isEmpty() && targetId == null) {
        return ActionOutcome.fail("anvil", "there is no item called " + asked);
    }
    String materialId = null;
    if (mode.startsWith("material:")) {
        String askedMaterial = mode.substring("material:".length()).trim();
        materialId = resolveItemId(askedMaterial);
        if (materialId == null) {
            return ActionOutcome.fail("anvil", "there is no repair material called " + askedMaterial);
        }
    }

    List<com.rishi.cobbie.survival.GearMaintenance.GearRef> refs =
            com.rishi.cobbie.survival.GearMaintenance.scan(this);
    var target = com.rishi.cobbie.survival.GearMaintenance.findDamaged(refs, targetId);
    if (target.isEmpty()) {
        return ActionOutcome.fail("anvil", asked.isEmpty()
                ? "I have no damaged gear to repair"
                : "I have no damaged " + asked);
    }
    var gear = target.get();
    var material = com.rishi.cobbie.survival.GearMaintenance.findMaterial(
            refs, gear.stack(), materialId);
    if (material.isEmpty()) {
        return ActionOutcome.fail("anvil", (materialId == null ? "I have no repair material"
                : materialId + " is not a repair material") + " for "
                + BuiltInRegistries.ITEM.getKey(gear.stack().getItem()).getPath());
    }

    int beforeDamage = gear.stack().getDamageValue();
    String materialName = BuiltInRegistries.ITEM.getKey(material.get().stack().getItem()).toString();
    com.rishi.cobbie.actor.FakeActor.AnvilOutcome used =
            com.rishi.cobbie.actor.FakeActor.applyMaterialRepair(this, serverLevel, anvil,
                    gear.stack().copy(), material.get().stack().copyWithCount(1),
                    experienceLevel, experienceProgress);
    if (used == null || !used.success()) {
        return ActionOutcome.fail("anvil", used == null ? "the anvil would not take it" : used.reason());
    }

    if (used.remaining().getDamageValue() >= beforeDamage
            || used.remaining().getItem() != gear.stack().getItem()) {
        return ActionOutcome.fail("anvil", "the anvil returned no verified repair");
    }
    ItemStack repaired = gear.replace(this, used.remaining());
    material.get().shrinkOne(this);
    this.experienceLevel = used.levelAfter();
    this.experienceProgress = used.progressAfter();
    if (repaired.getDamageValue() != used.remaining().getDamageValue()) {
        return ActionOutcome.fail("anvil", "the repaired item did not stay in its slot");
    }
    com.rishi.cobbie.memory.WorldMemory.observeStation(this, anvil);
    return ActionOutcome.ok("anvil", "repaired "
                + BuiltInRegistries.ITEM.getKey(repaired.getItem()).getPath()
                + " with one " + materialName + " for " + used.levelsSpent() + " level(s)",
            ActionEvidence.world("the carried item now has " + repaired.getDamageValue()
                    + " damage, one " + materialName + " is gone, and the anvil charged "
                    + used.levelsSpent() + " level(s)"));
}
```

The existing enchanted-book path is unchanged whenever `data` is blank or names a book.

- [ ] **Step 6: Run the focused test and verify green**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Anvil
```

Expected: original book behavior still passes; material damage and level cost equal the real-menu oracle; exactly one diamond disappears; cobblestone and XP remain unchanged on both refusal controls.

- [ ] **Step 7: Commit the serialized integration**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && git add src/main/java/com/rishi/cobbie/survival/GearMaintenance.java src/main/java/com/rishi/cobbie/actor/FakeActor.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/gametest/java/com/rishi/cobbie/gametest/CobbieAnvilTest.java && git commit -m "feat: repair gear with vanilla anvil materials"
```

## Task 3: Detect raw food, suppress premature auto-eating, prefer cooked food

**Files:**
- Create: `src/main/java/com/rishi/cobbie/survival/FoodPreparation.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/Hunger.java:191-229,274-291`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java:241-248,6329-6370`
- Test: `src/gametest/java/com/rishi/cobbie/gametest/CobbieHungerTest.java:69-80`

**Interfaces:**
- Consumes: real smelting `RecipeManager`, `SingleRecipeInput`, `DataComponents.FOOD`, `Containers.isFuel`, existing furnace slot constants.
- Produces: `FoodPreparation.RawFood`, `cookedVersion`, `isRawFood`, `rawFoodIn`, `findFurnace`, `hasFuel`, `canPrepareRawFood`; `CobbieEntity.canPrepareRawFood`.

- [ ] **Step 1: Add failing hunger-policy tests before any food is left in the bag**

Insert these calls immediately after `sprintRule(server)` and before `mushroomStewReturnsItsBowl(server)`:

```java
rawFoodIsNotAutoEatenWhenCookChainExists(server);
rawFoodRemainsEmergencyFallbackWithoutCookChain(server);
cookedFoodIsPreferredToRawFood(server);
```

Add these exact methods and helper:

```java
private void rawFoodIsNotAutoEatenWhenCookChainExists(TestServerContext server) {
    BlockPos furnace = server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        BlockPos at = cobbie.blockPosition().offset(2, -1, 0);
        CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " "
                + at.getZ() + " minecraft:furnace");
        cobbie.addItem(new ItemStack(Items.BEEF, 1));
        cobbie.addItem(new ItemStack(Items.COAL, 1));
        cobbie.setHunger(10, 0.0f);
        return at;
    });
    CobbieTestSupport.permit(server, "containers", true);
    CobbieTestSupport.elapsed(server, 25);
    int beef = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:beef"));
    int food = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().foodLevel());
    if (beef != 1 || food != 10) {
        throw new AssertionError("Raw beef was auto-eaten while a furnace and fuel were ready:"
                + " beef=" + beef + " food=" + food + " furnace=" + furnace);
    }
}

private void rawFoodRemainsEmergencyFallbackWithoutCookChain(TestServerContext server) {
    BlockPos furnace = server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        BlockPos at = cobbie.blockPosition().offset(2, -1, 0);
        CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " "
                + at.getZ() + " minecraft:air");
        cobbie.setHunger(10, 0.0f);
        return at;
    });
    int before = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:beef"));
    CobbieTestSupport.elapsed(server, 25);
    int after = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:beef"));
    int food = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().foodLevel());
    if (before != 1 || after != 0 || food != 10 + foodOf(Items.BEEF).nutrition()) {
        throw new AssertionError("Raw food was not the emergency fallback without a furnace:"
                + " before=" + before + " after=" + after + " food=" + food
                + " removedFurnace=" + furnace);
    }
}

private void cookedFoodIsPreferredToRawFood(TestServerContext server) {
    int cookedNutrition = foodOf(Items.COOKED_BEEF).nutrition();
    server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        cobbie.setHunger(6, 0.0f);
        cobbie.addItem(new ItemStack(Items.BEEF, 1));
        cobbie.addItem(new ItemStack(Items.COOKED_BEEF, 1));
        return null;
    });
    if (!server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().eatSomething())) {
        throw new AssertionError("He refused to eat with raw and cooked beef in the bag");
    }
    int raw = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:beef"));
    int cooked = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .countItem("minecraft:cooked_beef"));
    int food = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().foodLevel());
    if (raw != 1 || cooked != 0 || food != 6 + cookedNutrition) {
        throw new AssertionError("Cooked food was not preferred: raw=" + raw + " cooked="
                + cooked + " food=" + food + " expectedFood=" + (6 + cookedNutrition));
    }
    server.computeOnServer(s -> {
        CobbieTestSupport.cobbie(s).orElseThrow().consumeItem("minecraft:beef", 1);
        return null;
    });
}
```

The break caught here is a single “lowest nutrition first” list that always chooses raw beef, plus an unconditional auto-eat that destroys the cook chain.

- [ ] **Step 2: Run the focused test and verify the correct red**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Hunger
```

Expected: sprint-rule assertions pass; `rawFoodIsNotAutoEatenWhenCookChainExists` fails with `beef=0` and `food=13` instead of `beef=1` and `food=10`.

- [ ] **Step 3: Create recipe-based food and furnace classification**

```java
package com.rishi.cobbie.survival;

import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.station.Containers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;

import java.util.Optional;

/** Recipe-driven raw/cooked food and furnace/fuel discovery. */
public final class FoodPreparation {
    private FoodPreparation() {}

    public record RawFood(String rawId, String cookedId) {}

    /** Raw means: this item smelts into something with positive FOOD nutrition. */
    public static Optional<RawFood> cookedVersion(ServerLevel level, ItemStack stack) {
        if (level == null || stack == null || stack.isEmpty()
                || !(level.recipeAccess() instanceof RecipeManager manager)) {
            return Optional.empty();
        }
        var input = new SingleRecipeInput(stack.copyWithCount(1));
        var found = manager.getRecipeFor(RecipeType.SMELTING, input, level);
        if (found.isEmpty()) return Optional.empty();
        ItemStack made = found.get().value().assemble(input);
        if (made.isEmpty()) return Optional.empty();
        var food = made.get(DataComponents.FOOD);
        if (food == null || food.nutrition() <= 0) return Optional.empty();
        return Optional.of(new RawFood(
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                BuiltInRegistries.ITEM.getKey(made.getItem()).toString()));
    }

    public static boolean isRawFood(ServerLevel level, ItemStack stack) {
        return cookedVersion(level, stack).isPresent();
    }

    public static Optional<RawFood> rawFoodIn(ServerLevel level, Container bag, ItemStack hand) {
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            var food = cookedVersion(level, bag.getItem(slot));
            if (food.isPresent()) return food;
        }
        return cookedVersion(level, hand);
    }

    /** Nearest loaded furnace whose current input/result do not belong to another job. */
    public static Optional<BlockPos> findFurnace(ServerLevel level, BlockPos origin, RawFood food) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos probe : BlockPos.betweenClosed(
                origin.offset(-12, -6, -12), origin.offset(12, 6, 12))) {
            if (!level.isLoaded(probe)) continue;
            Container furnace = Containers.resolve(level, probe, null, false);
            if (furnace == null || !Containers.isFurnace(furnace)) continue;
            ItemStack input = furnace.getItem(Containers.FURNACE_INPUT);
            ItemStack result = furnace.getItem(Containers.FURNACE_RESULT);
            if (!input.isEmpty()
                    && !BuiltInRegistries.ITEM.getKey(input.getItem()).toString().equals(food.rawId())) {
                continue;
            }
            if (!result.isEmpty()
                    && !BuiltInRegistries.ITEM.getKey(result.getItem()).toString().equals(food.cookedId())) {
                continue;
            }
            double distance = origin.distSqr(probe);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = probe.immutable();
            }
        }
        return Optional.ofNullable(best);
    }

    public static boolean hasFuel(Container furnace, Container bag, ItemStack hand) {
        if (furnace != null && !furnace.getItem(Containers.FURNACE_FUEL).isEmpty()) return true;
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            if (Containers.isFuel(bag.getItem(slot))) return true;
        }
        return Containers.isFuel(hand);
    }

    /** True only when raw food can actually reach a permitted, fuelled furnace. */
    public static boolean canPrepareRawFood(CobbieEntity body) {
        if (!CobbieConfig.isContainersAllowed() || !(body.level() instanceof ServerLevel level)) {
            return false;
        }
        var raw = rawFoodIn(level, body.getInventoryContainer(), body.getMainHandItem());
        if (raw.isEmpty()) return false;
        var furnace = findFurnace(level, body.blockPosition(), raw.get());
        if (furnace.isEmpty()) return false;
        Container container = Containers.resolve(level, furnace.get(), body.owner(),
                CobbieConfig.isEnderChestAllowed());
        return Containers.isFurnace(container)
                && hasFuel(container, body.getInventoryContainer(), body.getMainHandItem());
    }
}
```

- [ ] **Step 4: Make hunger prefer prepared food and suppress only viable raw auto-eating**

Replace `worstFoodSlot()` with a two-pass policy:

```java
private int worstFoodSlot() {
    int prepared = worstFoodSlot(false);
    return prepared >= 0 ? prepared : worstFoodSlot(true);
}

private int worstFoodSlot(boolean allowRaw) {
    int best = -1;
    int bestNutrition = Integer.MAX_VALUE;
    float bestSaturation = Float.MAX_VALUE;
    ServerLevel level = body.level() instanceof ServerLevel server ? server : null;
    for (int i = 0; i < body.bagSize(); i++) {
        ItemStack stack = body.bagStack(i);
        if (stack.isEmpty()) continue;
        FoodProperties food = stack.get(DataComponents.FOOD);
        if (food == null || food.nutrition() <= 0) continue;
        if (!allowRaw && com.rishi.cobbie.survival.FoodPreparation.isRawFood(level, stack)) continue;
        if (food.nutrition() < bestNutrition
                || (food.nutrition() == bestNutrition && food.saturation() < bestSaturation)) {
            best = i;
            bestNutrition = food.nutrition();
            bestSaturation = food.saturation();
        }
    }
    return best;
}
```

Replace the final line of `autoConsume()`:

```java
if (foodLevel() <= EAT_AT) tryEat();
```

with:

```java
if (foodLevel() <= EAT_AT && !body.canPrepareRawFood()) tryEat();
```

Add the field beside `hunger` in `CobbieEntity` and the public query beside the other hunger methods:

```java
private final com.rishi.cobbie.survival.FoodPreparation foodPreparation =
        new com.rishi.cobbie.survival.FoodPreparation();

public boolean canPrepareRawFood() {
    return foodPreparation.canPrepareRawFood(this);
}
```

- [ ] **Step 5: Run the focused test and verify green**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Hunger
```

Expected: viable furnace/fuel suppresses raw auto-eating; removing the furnace restores emergency raw eating; explicit eating chooses cooked beef while leaving raw beef; all pre-existing hunger tests still pass.

- [ ] **Step 6: Commit the serialized integration**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && git add src/main/java/com/rishi/cobbie/survival/FoodPreparation.java src/main/java/com/rishi/cobbie/entity/Hunger.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/gametest/java/com/rishi/cobbie/gametest/CobbieHungerTest.java && git commit -m "feat: preserve raw food for viable cooking"
```

---

## Task 4: Add named cooked-food eating and prove queued smelt → eat

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/action/ActionVocabulary.java:31-77,168-199`
- Modify: `src/main/java/com/rishi/cobbie/config/CobbieConfig.java:487-513`
- Modify: `src/main/java/com/rishi/cobbie/brain/ActionParser.java:181-187`
- Modify: `src/main/java/com/rishi/cobbie/entity/Hunger.java:191-194`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java:2175-2228,6347-6350`
- Create: `src/gametest/java/com/rishi/cobbie/gametest/CobbieFoodChainTest.java`
- Test: `src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java`
- Test: `src/test/java/com/rishi/cobbie/brain/ActionParserTest.java`

**Interfaces:**
- Consumes: existing `SMELT` furnace job and `Hunger.consume`.
- Produces: `ActionVocabulary.EAT = "eat"`, `Hunger.tryEat(String)`, `CobbieEntity.startEat`, and a `TaskRunner` plan whose final step is `eat`.

- [ ] **Step 1: Add failing vocabulary and parser tests**

Add to `ActionVocabularyTest`:

```java
@Test
void eatIsAWorldChangingVerb() {
    assertEquals("eat", ActionVocabulary.normalise("eat"));
    assertTrue(ActionVocabulary.isAllowed("eat"));
    assertTrue(ActionVocabulary.describe().contains("eat"));
    assertTrue(ActionVocabulary.isWorldChanging("eat"));
    assertTrue(ActionVocabulary.provesWorld("eat"));
}
```

Add to `ActionParserTest`:

```java
@Test
void parsesNamedEatTarget() {
    ActionPlan plan = ActionParser.parse("{\"answer\":\"I will eat it.\",\"actions\":["
            + "{\"action\":\"eat\",\"target\":\"cooked_beef\"}]}");
    assertTrue(plan.problems().isEmpty(), plan.problems().toString());
    assertEquals(1, plan.actions().size());
    assertEquals("eat", plan.actions().get(0).action());
    assertEquals("cooked_beef", plan.actions().get(0).target());
}

@Test
void eatWithoutFoodTargetIsRejected() {
    ActionPlan plan = ActionParser.parse("{\"answer\":\"ok\",\"actions\":["
            + "{\"action\":\"eat\",\"target\":\"\"}]}");
    assertTrue(plan.problems().stream().anyMatch(p -> p.contains("needs a non-empty target")),
            plan.problems().toString());
    assertFalse(plan.actions().stream().anyMatch(a -> a.action().equals("eat")));
}
```

- [ ] **Step 2: Run the unit tests and verify the correct red**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests '*ActionVocabularyTest' --tests '*ActionParserTest'
```

Expected: `eatIsAWorldChangingVerb` fails because `normalise("eat")` returns `null`; parser tests reject the unknown verb.

- [ ] **Step 3: Add the failing queued smelt → eat gametest**

Create `CobbieFoodChainTest.java`:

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
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/** Real furnace proof for ordered cooking and eating. */
public final class CobbieFoodChainTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.permit(server, "containers", true);
            CobbieTestSupport.permit(server, "collection", true);
            queuedSmeltThenEat(server);
            System.out.println("[gametest] food chain ok: queued smelt then eat used a real furnace");
        }
    }

    private void queuedSmeltThenEat(TestServerContext server) {
        BlockPos furnace = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos at = cobbie.blockPosition().offset(2, -1, 0);
            CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " "
                    + at.getZ() + " minecraft:furnace");
            cobbie.addItem(new ItemStack(Items.BEEF, 1));
            cobbie.addItem(new ItemStack(Items.COAL, 1));
            cobbie.addItem(new ItemStack(Items.COBBLESTONE, 7));
            cobbie.setHunger(10, 0.0f);
            return at;
        });
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("cook and eat one beef", List.of(
                        new ActionIntent(ActionVocabulary.SMELT, "beef",
                                furnace.getX(), furnace.getY(), furnace.getZ(), "1"),
                        new ActionIntent("eat", "cooked_beef", 0, 0, 0, ""))));
        if (refusal != null) throw new AssertionError("meal plan refused outright: " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 1200);

        int raw = count(server, "minecraft:beef");
        int cooked = count(server, "minecraft:cooked_beef");
        int coal = count(server, "minecraft:coal");
        int cobble = count(server, "minecraft:cobblestone");
        int food = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().foodLevel());
        FoodProperties nutrition = server.computeOnServer(s -> new ItemStack(Items.COOKED_BEEF)
                .get(DataComponents.FOOD));
        if (cooked != 0 || raw != 0 || coal != 0 || cobble != 7
                || food != Math.min(20, 10 + nutrition.nutrition())) {
            throw new AssertionError("Queued meal did not finish: raw=" + raw + " cooked=" + cooked
                    + " coal=" + coal + " cobble=" + cobble + " food=" + food
                    + " report=" + lastReport(server));
        }
        List<String> actions = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .lastPlan().steps().stream().map(step -> step.intent().action()).toList());
        if (!actions.equals(List.of("smelt", "eat"))) {
            throw new AssertionError("Meal continuation was not ordered smelt then eat: " + actions);
        }
    }

    private static int count(TestServerContext server, String id) {
        return server.computeOnServer(s -> countIn(s, id));
    }

    private static int countIn(MinecraftServer server, String id) {
        return CobbieTestSupport.cobbie(server).map(c -> c.countItem(id)).orElse(-1);
    }

    private static String lastReport(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::lastPlan).map(plan -> plan.report()).orElse("no plan"));
    }
}
```

- [ ] **Step 4: Run the gametest and verify the correct red**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=FoodChain
```

Expected: the furnace smelts the beef, but the invalid `eat` step is dropped; the plan settles with one `cooked_beef`, food still `10`, and no `eat` step.

- [ ] **Step 5: Add the `eat` verb, permission, parser rule, and named consumption**

In `ActionVocabulary`:

```java
public static final String EAT = "eat";
```

Add `EAT` beside `COLLECT` in `ALLOWED`, add it to `WORLD_CHANGING`, and add this `describe()` branch:

```java
else if (EAT.equals(verb)) sb.append(" (target = the food to eat, e.g. cooked_beef)");
```

In `CobbieConfig.permits`, add `"eat"` to the always-permitted body-action case with `board`, `follow`, `stay`, `wave`, `chat`, `answer`, `wait`, `walk-to`, `give`, `drop`, `equip`, `remember`, and `lookup`.

In `ActionParser.toIntent`, extend the nonblank-target condition:

```java
if ((verb.equals(ActionVocabulary.PLACE) || verb.equals(ActionVocabulary.ATTACK)
        || verb.equals(ActionVocabulary.CHAT) || verb.equals(ActionVocabulary.CRAFT)
        || verb.equals(ActionVocabulary.EAT)) && target.isBlank()) {
```

Replace the existing private `consume(int slot)` in `Hunger` with the shared bag/held implementation below, and add `tryEat(String)`:

```java
boolean tryEat(String registryId) {
    for (int slot = 0; slot < body.bagSize(); slot++) {
        ItemStack stack = body.bagStack(slot);
        if (stack.isEmpty() || registryId == null
                || !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem())
                        .toString().equals(registryId)) continue;
        FoodProperties food = stack.get(DataComponents.FOOD);
        if (food != null && food.nutrition() > 0) return consume(slot);
    }
    ItemStack hand = body.getMainHandItem();
    if (hand.isEmpty() || registryId == null
            || !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(hand.getItem())
                    .toString().equals(registryId)) return false;
    FoodProperties food = hand.get(DataComponents.FOOD);
    return food != null && food.nutrition() > 0
            && consume(hand, after -> body.setItemInHand(InteractionHand.MAIN_HAND, after));
}

private boolean consume(int slot) {
    return consume(body.bagStack(slot), after -> body.setBagStack(slot, after));
}

private boolean consume(ItemStack source,
        java.util.function.Consumer<ItemStack> writeBack) {
    if (!(body.level() instanceof ServerLevel level) || source.isEmpty()) return false;
    Actor a = actor(level);
    if (a == null) return false;

    emptyActorBag(a);
    ItemStack hand = source.copy();
    a.setItemInHand(InteractionHand.MAIN_HAND, hand);
    ItemStack after;
    try {
        InteractionResult started = hand.use(level, a, InteractionHand.MAIN_HAND);
        if (!started.consumesAction()) return false;
        if (a.isUsingItem()) {
            after = a.getItemInHand(InteractionHand.MAIN_HAND).finishUsingItem(level, a);
            a.stopUsingItem();
        } else {
            after = a.getItemInHand(InteractionHand.MAIN_HAND);
        }
    } catch (RuntimeException e) {
        com.rishi.cobbie.Cobbie.LOGGER.warn("Cobbie could not consume {}: {}",
                source.getItem(), e.toString());
        return false;
    } finally {
        a.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }
    writeBack.accept(after == null ? ItemStack.EMPTY : after.copy());
    sweepActorBag(a);
    return true;
}
```

Add `case ActionVocabulary.EAT -> startEat(intent);` to `CobbieEntity.dispatch` and add:

```java
private ActionOutcome startEat(ActionIntent intent) {
    String wanted = resolveItemId(intent.target());
    if (wanted == null) {
        return ActionOutcome.fail("eat", "tell me what food to eat");
    }
    int beforeCount = countItem(wanted);
    int beforeFood = foodLevel();
    if (beforeCount <= 0) return ActionOutcome.fail("eat", "I have no " + wanted + " to eat");
    if (!hunger.tryEat(wanted)) {
        return ActionOutcome.fail("eat", "the game would not let me eat " + wanted);
    }
    int afterCount = countItem(wanted);
    int afterFood = foodLevel();
    if (afterCount != beforeCount - 1) {
        return ActionOutcome.fail("eat", "eating " + wanted + " left no verified change");
    }
    return ActionOutcome.ok("eat", "ate one " + wanted,
            ActionEvidence.world("my " + wanted + " count fell from " + beforeCount + " to "
                    + afterCount + " and my food moved from " + beforeFood + " to " + afterFood));
}
```

- [ ] **Step 6: Run unit and gametest verification**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test --tests '*ActionVocabularyTest' --tests '*ActionParserTest'
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=FoodChain
```

Expected: unit tests pass; the real furnace consumes one beef and one coal, produces then eats one cooked beef, leaves seven cobblestone, raises food by the item's own nutrition, and records exactly `["smelt", "eat"]`.

- [ ] **Step 7: Commit the serialized integration**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && git add src/main/java/com/rishi/cobbie/action/ActionVocabulary.java src/main/java/com/rishi/cobbie/config/CobbieConfig.java src/main/java/com/rishi/cobbie/brain/ActionParser.java src/main/java/com/rishi/cobbie/entity/Hunger.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/gametest/java/com/rishi/cobbie/gametest/CobbieFoodChainTest.java src/test/java/com/rishi/cobbie/action/ActionVocabularyTest.java src/test/java/com/rishi/cobbie/brain/ActionParserTest.java && git commit -m "feat: queue cooked food eating after smelting"
```

## Task 5: Start autonomous meal plans and prove kill → raw → cook → eat

**Files:**
- Modify: `src/main/java/com/rishi/cobbie/survival/FoodPreparation.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java:1366-1412,6329-6370`
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieFoodChainTest.java`

**Interfaces:**
- Consumes: Task 3 classification/furnace/fuel helpers; Task 4 `EAT`; existing `COLLECT`, `SMELT`, `ATTACK`, `TaskRunner`.
- Produces: `FoodPreparation.MealPlan`, `plan`, `tick`; `CobbieEntity.wantsFood`, `hasQueuedTasks`, `foodPreparationTick`.

- [ ] **Step 1: Add the failing direct hunt-chain acceptance test**

Add these imports to `CobbieFoodChainTest`:

```java
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.UUID;
```

Call the new case after the explicit meal:

```java
directHuntQueuesRawCookEat(server);
```

Add the exact test and helpers:

```java
private void directHuntQueuesRawCookEat(TestServerContext server) {
    CobbieTestSupport.permit(server, "combat", true);
    BlockPos furnace = server.computeOnServer(s -> {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
        BlockPos at = cobbie.blockPosition().offset(-1, -1, 0);
        CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " "
                + at.getZ() + " minecraft:furnace");
        cobbie.addItem(new ItemStack(Items.COAL, 1));
        cobbie.addItem(new ItemStack(Items.DIAMOND_SWORD, 1));
        cobbie.setHunger(6, 0.0f);
        BlockPos cowAt = cobbie.blockPosition().offset(2, 0, 0);
        CobbieTestSupport.command(s, "summon minecraft:cow " + cowAt.getX() + " "
                + cowAt.getY() + " " + cowAt.getZ());
        return at;
    });
    CobbieTestSupport.teleportOwner(server, 16, 0, 16);
    UUID prey = server.computeOnServer(s -> nearestCow(s).getUUID());
    String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .offerPlan("hunt a cow for food", List.of(
                    new ActionIntent(ActionVocabulary.ATTACK, "cow", 0, 0, 0, ""))));
    if (refusal != null) throw new AssertionError("hunt refused outright: " + refusal);
    try {
        server.waitFor(s -> {
            Entity found = s.overworld().getEntity(prey);
            return found == null || !found.isAlive();
        }, 1200);
    } catch (Throwable t) {
        throw new AssertionError("The cow was never killed: " + lastReport(server), t);
    }
    try {
        server.waitFor(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            var plan = cobbie.lastPlan();
            if (plan == null || !plan.isFinished()
                    || !plan.request().equals("preparing a meal")) return false;
            List<String> actions = plan.steps().stream()
                    .map(step -> step.intent().action()).toList();
            int smelt = actions.indexOf("smelt");
            return smelt >= 0 && smelt + 1 < actions.size()
                    && actions.get(smelt + 1).equals("eat");
        }, 1600);
    } catch (Throwable t) {
        throw new AssertionError("The kill did not continue through raw food, furnace, and eating:"
                + " raw=" + count(server, "minecraft:beef")
                + " cooked=" + count(server, "minecraft:cooked_beef")
                + " food=" + server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                        .foodLevel()) + " report=" + lastReport(server), t);
    }

    int raw = count(server, "minecraft:beef");
    int cooked = count(server, "minecraft:cooked_beef");
    int coal = count(server, "minecraft:coal");
    int cobble = count(server, "minecraft:cobblestone");
    int food = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().foodLevel());
    int nutrition = server.computeOnServer(s -> new ItemStack(Items.COOKED_BEEF)
            .get(DataComponents.FOOD).nutrition());
    if (raw != 0 || cooked != 0 || coal != 0 || cobble != 7
            || food != Math.min(20, 6 + nutrition)) {
        throw new AssertionError("Direct hunt chain settled with the wrong world/body state:"
                + " raw=" + raw + " cooked=" + cooked + " coal=" + coal
                + " cobble=" + cobble + " food=" + food + " furnace=" + furnace
                + " report=" + lastReport(server));
    }
    List<String> actions = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
            .lastPlan().steps().stream().map(step -> step.intent().action()).toList());
    int collect = actions.indexOf("collect");
    int smelt = actions.indexOf("smelt");
    int eat = actions.indexOf("eat");
    if (collect >= 0 && collect > smelt) {
        throw new AssertionError("Collection was queued after cooking: " + actions);
    }
    if (eat != smelt + 1) {
        throw new AssertionError("Eating was not the queued cook continuation: " + actions);
    }
    System.out.println("[gametest] direct hunt chain ok: " + actions
            + " ended at food " + food + ", raw=0 cooked=0 coal=0");
}

private static Cow nearestCow(net.minecraft.server.MinecraftServer server) {
    CobbieEntity cobbie = CobbieTestSupport.cobbie(server).orElseThrow();
    return server.overworld().getEntitiesOfClass(Cow.class,
                    new AABB(cobbie.blockPosition()).inflate(12)).stream()
            .filter(Cow::isAlive)
            .min((a, b) -> Double.compare(cobbie.distanceToSqr(a), cobbie.distanceToSqr(b)))
            .orElseThrow(() -> new AssertionError("Setup failed: no cow near Cobbie"));
}
```

The test is intentionally red until the autonomous meal tick exists: Tasks 3-4 suppress raw auto-eating, so the baseline for this task kills the cow and preserves raw meat but never queues a furnace job.

- [ ] **Step 2: Run the direct test and verify the correct red**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=FoodChain
```

Expected: the explicit smelt→eat case still passes; the direct case kills the cow, then times out waiting for a plan named `preparing a meal`, with raw beef still present and food still `6`.

- [ ] **Step 3: Add ordered meal-plan construction to `FoodPreparation`**

Add imports:

```java
import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
```

Add fields and the final planning API:

```java
private static final int POLICY_INTERVAL_TICKS = 20;
private int nextPolicyTick;

public record MealPlan(String rawId, String cookedId, BlockPos furnace, BlockPos pickup,
        List<ActionIntent> steps) {}

/** One collect (optional), one real smelt, then one named eat. */
public static Optional<MealPlan> plan(CobbieEntity body) {
    if (!CobbieConfig.isContainersAllowed() || !(body.level() instanceof ServerLevel level)) {
        return Optional.empty();
    }
    String prepared = preparedFood(level, body.getInventoryContainer(), body.getMainHandItem());
    if (prepared != null) {
        return Optional.of(new MealPlan("", prepared, null, null,
                List.of(new ActionIntent(ActionVocabulary.EAT, prepared, 0, 0, 0, ""))));
    }

    RawFood raw = rawFoodIn(level, body.getInventoryContainer(), body.getMainHandItem())
            .orElse(null);
    BlockPos pickup = null;
    if (raw == null) {
        if (!CobbieConfig.isCollectionAllowed()) return Optional.empty();
        ItemEntity drop = nearestRawDrop(body, level);
        if (drop == null) return Optional.empty();
        raw = cookedVersion(level, drop.getItem()).orElse(null);
        if (raw == null) return Optional.empty();
        pickup = drop.blockPosition();
        if (!body.canWalkTo(pickup)) return Optional.empty();
    }

    BlockPos furnace = findFurnace(level, body.blockPosition(), raw).orElse(null);
    if (furnace == null) return Optional.empty();
    Container container = Containers.resolve(level, furnace, body.owner(),
            CobbieConfig.isEnderChestAllowed());
    if (!Containers.isFurnace(container)
            || !hasFuel(container, body.getInventoryContainer(), body.getMainHandItem())) {
        return Optional.empty();
    }

    List<ActionIntent> steps = new ArrayList<>();
    if (pickup != null) {
        steps.add(new ActionIntent(ActionVocabulary.COLLECT, "",
                pickup.getX(), pickup.getY(), pickup.getZ(), ""));
    }
    steps.add(new ActionIntent(ActionVocabulary.SMELT, raw.rawId(),
            furnace.getX(), furnace.getY(), furnace.getZ(), "1"));
    steps.add(new ActionIntent(ActionVocabulary.EAT, raw.cookedId(), 0, 0, 0, ""));
    return Optional.of(new MealPlan(raw.rawId(), raw.cookedId(), furnace, pickup,
            List.copyOf(steps)));
}

/** Called only by CobbieEntity after the previous plan report has been delivered. */
public void tick(CobbieEntity body) {
    if (body.tickCount < nextPolicyTick) return;
    nextPolicyTick = body.tickCount + POLICY_INTERVAL_TICKS;
    if (!body.wantsFood() || body.isBusy() || body.hasQueuedTasks() || body.isUsingItem()) return;
    plan(body).ifPresent(meal -> body.offerPlan("preparing a meal", meal.steps()));
}

private static String preparedFood(ServerLevel level, Container bag, ItemStack hand) {
    String bestId = null;
    int bestNutrition = Integer.MAX_VALUE;
    float bestSaturation = Float.MAX_VALUE;
    List<ItemStack> stacks = new ArrayList<>();
    for (int slot = 0; slot < bag.getContainerSize(); slot++) stacks.add(bag.getItem(slot));
    stacks.add(hand);
    for (ItemStack stack : stacks) {
        FoodProperties food = stack.get(DataComponents.FOOD);
        if (food == null || food.nutrition() <= 0 || isRawFood(level, stack)) continue;
        if (food.nutrition() < bestNutrition
                || (food.nutrition() == bestNutrition && food.saturation() < bestSaturation)) {
            bestNutrition = food.nutrition();
            bestSaturation = food.saturation();
            bestId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        }
    }
    return bestId;
}

private static ItemEntity nearestRawDrop(CobbieEntity body, ServerLevel level) {
    ItemEntity best = null;
    double bestDistance = Double.MAX_VALUE;
    for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class,
            new AABB(body.blockPosition()).inflate(12), ItemEntity::isAlive)) {
        if (cookedVersion(level, item.getItem()).isEmpty() || !body.canWalkTo(item.blockPosition())) {
            continue;
        }
        double distance = body.distanceToSqr(item);
        if (distance < bestDistance) {
            bestDistance = distance;
            best = item;
        }
    }
    return best;
}
```

- [ ] **Step 4: Serialize the meal tick into `CobbieEntity` before autonomy**

Add beside the hunger API:

```java
public boolean wantsFood() {
    return hunger.foodLevel() <= Hunger.EAT_AT;
}

public boolean hasQueuedTasks() {
    return tasks.queuedCount() > 0;
}

private void foodPreparationTick() {
    if (active != null || tasks.hasActiveTask() || tasks.queuedCount() > 0 || isUsingItem()) return;
    foodPreparation.tick(this);
}
```

In `CobbieEntity.tick`, immediately after the existing `collectWithinReach()` block and immediately before `opportunityTick()`, insert:

```java
foodPreparationTick();
```

This ordering is load-bearing: the previous plan's report is already delivered, a raw drop within arm's reach is already in the bag so no stale `collect` step is queued, no autonomy candidate has yet been offered, and a farther raw drop can become a collect/cook/eat plan before `opportunityTick` proposes another hunt.

- [ ] **Step 5: Run the direct test and verify green**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=FoodChain
```

Expected: both cases pass. The direct case records a plan named `preparing a meal`, with optional `collect` before `smelt` and `eat` immediately after `smelt`; the cow's raw beef is cooked in the real furnace and eaten, fuel is consumed, unrelated cobblestone remains, and food rises by cooked beef's own nutrition.

- [ ] **Step 6: Commit the serialized integration**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && git add src/main/java/com/rishi/cobbie/survival/FoodPreparation.java src/main/java/com/rishi/cobbie/entity/CobbieEntity.java src/gametest/java/com/rishi/cobbie/gametest/CobbieFoodChainTest.java && git commit -m "feat: continue hunts through cooking and eating"
```

---

## Task 6: Full regression gate and Track C completion

**Files:**
- No new production files. Fix only a demonstrated regression, with its failing test first.
- Re-read the complete diff against `1f14873` before the final commit.

**Interfaces:**
- Consumes: all interfaces from Tasks 1-5.
- Produces: a green unit suite, focused survival gametests, and full client-suite evidence suitable for the main-thread `0.94.0` release gate.

- [ ] **Step 1: Run the full hermetic unit suite**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew test
```

Expected: all unit tests pass, including the new `eat` vocabulary/parser cases. Live-provider tests remain excluded unless explicitly enabled.

- [ ] **Step 2: Run every focused survival/regression gametest together**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Experience,Anvil,Hunger,FoodChain,Permission,Craft,Container
```

Expected: all seven classes pass. `Permission` proves hunting safety is unchanged; `Craft` proves crafting-grid repair is unchanged; `Container` proves existing smelting still works.

- [ ] **Step 3: Run the full client gametest suite**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest
```

Expected: no new failure. The only allowed failures are the known brain-gated `CobbieSmokeTest` and `CobbieChatTest` cases, and only when their reports show no configured brain. Any other failure blocks completion.

- [ ] **Step 4: Read the final diff and verify the acceptance matrix**

```bash
cd "C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival" && git diff --check 1f14873 -- src/main/java/com/rishi/cobbie src/gametest/java/com/rishi/cobbie src/test/java/com/rishi/cobbie && git diff --stat 1f14873 -- src/main/java/com/rishi/cobbie src/gametest/java/com/rishi/cobbie src/test/java/com/rishi/cobbie
```

Verify each row directly against the named test:

| Spec requirement | Direct proof |
|---|---|
| Damaged equipped/held gear repairs before XP is banked | `CobbieExperienceTest`: worn and held damage reaches zero; exact XP remainder is banked; unenchanted control stays damaged. |
| Correct anvil material is consumed; damage and XP match vanilla | `CobbieAnvilTest`: real `AnvilMenu` oracle; one diamond consumed; level-short and wrong-material controls spend nothing. |
| Raw auto-eat does not bypass cooking | `CobbieHungerTest`: furnace+fuel keeps raw beef and food unchanged; no-furnace control eats raw as fallback. |
| Cooked food is preferred | `CobbieHungerTest`: cooked beef is eaten before raw beef. |
| Furnace/fuel discovery and queued continuation | `CobbieFoodChainTest`: explicit `["smelt", "eat"]`; autonomous plan has optional `collect`, then `smelt`, then `eat`. |
| Kill → raw → cook → eat | `CobbieFoodChainTest`: real cow killed by Cobbie, beef cooked in a real furnace, cooked beef eaten, fuel consumed, unrelated item unchanged. |
| Shared integration is serialized | Commit history shows Tasks 1-5 as separate sequential commits; no parallel `CobbieEntity` edits. |

- [ ] **Step 5: Commit only if the gate required a fix**

If a regression fix was needed, its test must have been observed failing before the fix. Commit that fix separately with a message naming the behavior; do not amend an earlier task commit and do not create an empty commit when the tree is already clean.

- [ ] **Step 6: Hand off to the main-thread release integrator**

Report these as separate facts: source implemented, unit suite passed, focused client suite passed, full client suite passed or exact allowed brain-only failures, and commits created. Do not call the jar built, installed, merged, or deployed from this plan; those steps were intentionally not performed.

## Completion criteria

Track C is complete only when all five task commits exist on the feature branch, the full unit suite is green, the seven focused gametest classes are green, the full client suite has no non-brain-gated failure, and the direct cow test proves the entire kill → raw → furnace → eat chain in a real world. The main thread may then integrate the reviewed diff into the `0.94.0` release sequence.

