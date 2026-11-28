# Track D2 — Practical Parity Evidence and Narration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn every cheap unproven parity path into a named gametest fact and make potion-effect/thorns transitions visible through Cobbie's throttled narrator.

**Architecture:** Existing item/block verbs remain unchanged except the generic support gate, which delegates to vanilla `BlockState.canSurvive`. New gametests assert world or body receipts. Effect and thorns hooks feed the existing `Narrator` queue; no per-tick chat spam is introduced.

**Tech Stack:** Java 25, Fabric 26.3, Fabric entity events, JUnit 5, Fabric client gametests.

**Spec:** `docs/superpowers/specs/2026-11-28-practical-parity-design.md`

## Global Constraints

- Worktree: `C:/Users/rishi/Agent/cobbie-worktrees/track-d-lifecycle`, branch `parity/track-d-lifecycle`, baseline `1f14873`.
- Every Gradle command sets `JAVA_HOME=C:/Users/rishi/jdk25`.
- Main thread only: `CobbieEntity.java`, `Cobbie.java`, `CobbieGameTests.java`, version/release/capability docs.
- No remote push, deploy, model call, credential change, or structural player-only feature.
- A test may assert a code-only path only after a real world/body receipt is observed.
- Narration must remain bounded by `Narrator`'s existing cooldown and pending-line policy.

---

### Task D2.1: Use vanilla survival rules for hanging-lantern placement

**Files:**

- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieBlockStateTest.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java:5567-5571` (main thread only)

**Interfaces:**

- Consumes: `BlockState.canSurvive(Level, BlockPos)` and existing `placementRefusal`.
- Produces: placement acceptance that matches vanilla for a lantern hanging from the ceiling.

- [ ] **Step 1: Add a failing placement oracle case**

Add a case that leaves the block below the target air, places stone on the ceiling, asks vanilla
`Blocks.LANTERN.defaultBlockState().canSurvive(level, target)`, and only proceeds when vanilla returns
true. Offer a `PLACE` plan for `minecraft:lantern`; assert the target becomes a lantern. The current
hardcoded below-block gate refuses this valid vanilla case. Minecraft 26.3 sugar cane cannot be used for
this red because its own `canSurvive` also requires a supporting block below; a default vine has no
attached face and likewise cannot prove the generic gate.

- [ ] **Step 2: Verify red**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=BlockState --no-build-cache --rerun-tasks
```

Expected: the new hanging-lantern case fails with `nothing to support a block`.

- [ ] **Step 3: Replace the support heuristic**

```java
if (!supportComing && !NO_SUPPORT_NEEDED.contains(wanted.getBlock())) {
    BlockPos below = pos.below();
    if (!level().isLoaded(below)) return "the ground under " + describe(pos) + " is not loaded";
    if (!wanted.canSurvive(level(), pos) && !canSurviveAsAnyState(wanted, pos)) {
        return "that block cannot survive at " + describe(pos);
    }
}
```

The click chooses orientation, so a default state that cannot survive does not prove every state cannot.
`canSurviveAsAnyState` asks vanilla about each state in the block's state definition and returns true on
the first survivable orientation. Keep world-border, occupancy, reach, and `supportComing` behavior unchanged.

```java
private boolean canSurviveAsAnyState(BlockState wanted, BlockPos pos) {
    for (BlockState state : wanted.getBlock().getStateDefinition().getPossibleStates()) {
        if (state.canSurvive(level(), pos)) return true;
    }
    return false;
}
```

- [ ] **Step 4: Verify green**

Run `BlockState` again and require the vanilla-oracle hanging-lantern case plus all existing placement cases to pass.

### Task D2.2: Prove the remaining cheap item and placement paths

**Files:**

- Modify: `CobbieTailTest.java`, `CobbieMineTest.java`, `CobbieUseTest.java`, `CobbieBlockStateTest.java`
- No production change unless a test exposes a real defect.

**Interfaces:**

- Consumes: existing `USE`, `MINE`, `PLACE`, `FakeActor`, and world-state helpers.
- Produces: direct proof for cats, saplings, silk touch, water fill/place, double slabs, sugar cane, and tall flowers.

- [ ] **Step 1: Add cat interaction proof**

Spawn a cat, offer `USE` with a fish item and the cat's UUID in `data`, and assert the cat enters love mode
or otherwise changes the exact state the vanilla interaction reports. Read the entity state; a successful
`InteractionResult` alone is insufficient.

- [ ] **Step 2: Add sapling placement proof**

Offer `PLACE minecraft:oak_sapling` on valid farmland/dirt and assert the sapling block exists at the target
and one sapling left Cobbie's bag.

- [ ] **Step 3: Add silk-touch proof**

Give Cobbie a Silk Touch pickaxe, mine a stone block, and assert `minecraft:stone`—not cobblestone—is in the
bag and the target is air.

- [ ] **Step 4: Add the water fill/place chain**

Use an empty bucket on a water source, assert one water bucket is carried, then use it on a valid adjacent
block and assert a water source appears and the bucket becomes empty. Assert exact counts before and after.

- [ ] **Step 5: Add double-slab and tall-flower placement proof**

Place two slabs on one square and assert `type=double`; place tall grass or a two-high flower and assert the
expected two blockstates exist. Use the existing player-oracle helper where available.

- [ ] **Step 6: Run the focused proof suites**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Tail,Mine,Use,BlockState --no-build-cache --rerun-tasks
```

Expected: all four classes pass. If a code-only path fails, write the smallest production fix and rerun.

### Task D2.3: Narrate potion effects and thorns

**Files:**

- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieHungerTest.java`
- Modify: `src/gametest/java/com/rishi/cobbie/gametest/CobbieWeaponTest.java`
- Modify: `src/main/java/com/rishi/cobbie/entity/CobbieEntity.java` (main thread only)
- Modify: `src/main/java/com/rishi/cobbie/Cobbie.java` (main thread only)

**Interfaces:**

- Consumes: `LivingEntity.onEffectAdded`, `onEffectsRemoved`, `ServerLivingEntityEvents.AFTER_DAMAGE`,
  `DamageSources.thorns(Entity)`, `Narrator.offer`.
- Produces: one bounded line for meaningful effect transitions and incoming/outgoing thorns.

- [ ] **Step 1: Add failing effect-narration assertions**

In `CobbieHungerTest`, add regeneration with `cobbie.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 100, 0))`,
wait for `recentLines()` to contain `regeneration`, then remove the effect and wait for a line containing
`wore off`. Current hooks produce no such lines.

- [ ] **Step 2: Add failing thorns-narration assertions**

In `CobbieWeaponTest`, create a zombie and a real `DamageSource` with `level.damageSources().thorns(cobbie)`;
damage the zombie and assert Cobbie's recent lines contain `thorns`. Then damage Cobbie with a thorns source
whose causing entity is the zombie and assert one incoming-thorns line. The existing damage hook only
adjusts exhaustion, so both assertions fail before implementation.

- [ ] **Step 3: Verify red**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Hunger,Weapon --no-build-cache --rerun-tasks
```

Expected: only the new narration assertions fail.

- [ ] **Step 4: Add effect hooks**

```java
@Override
protected void onEffectAdded(MobEffectInstance effect, Entity source) {
    super.onEffectAdded(effect, source);
    narrator.offer("the " + effect.getEffect().value().getDisplayName().getString().toLowerCase(Locale.ROOT)
            + " effect is working on me");
}

@Override
protected void onEffectsRemoved(Collection<MobEffectInstance> effects) {
    super.onEffectsRemoved(effects);
    for (MobEffectInstance effect : effects) {
        narrator.offer("the " + effect.getEffect().value().getDisplayName().getString().toLowerCase(Locale.ROOT)
                + " effect wore off");
    }
}
```

Import `MobEffectInstance`, `Entity`, and `Collection` as needed. The narrator's pending-line policy keeps
only the newest transition if several land in one tick.

- [ ] **Step 5: Register thorns narration**

In `Cobbie.onInitialize`:

```java
net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.register(
        (victim, source, amount, taken, blocked) -> {
            if (!source.is(net.minecraft.world.damagesource.DamageTypes.THORNS)) return;
            if (victim instanceof CobbieEntity cobbie) {
                cobbie.offerNarration("something's thorns hurt me");
            } else if (source.getEntity() instanceof CobbieEntity cobbie) {
                cobbie.offerNarration("my thorns hurt " + victim.getName().getString());
            }
        });
```

Add `public void offerNarration(String line) { narrator.offer(line); }` to `CobbieEntity`.

- [ ] **Step 6: Verify green and no spam**

Run `Hunger,Weapon,Narration`. Require the new lines to appear and the existing narration tests to pass.

### Task D2.4: Track D completion gate

- [ ] Run the full unit suite and full client suite.
- [ ] Confirm every formerly untested row now names its proving gametest.
- [ ] Confirm only known brain-gated failures remain.
- [ ] Record commits and exact focused/full results.
- [ ] Do not build, deploy, bump version, or merge; the 0.95.0 integrator owns those steps.
