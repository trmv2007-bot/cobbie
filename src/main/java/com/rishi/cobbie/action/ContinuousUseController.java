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
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.component.UseCooldown;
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

    public ContinuousUseController(CobbieEntity body) {
        this.body = body;
    }

    public static boolean isRanged(ItemStack stack) {
        return RangedItems.isRanged(stack);
    }

    public static float bodyPitch(float solvedPitch, float launchOffset) {
        return solvedPitch - launchOffset;
    }

    public ActionOutcome start(CobbieEntity body, ActionIntent intent,
                               ItemStack held, ItemStack offHand) {
        if (isActive()) return ActionOutcome.fail(ActionVocabulary.USE, "already using an item");
        try {
            this.request = RangedUseRequest.parse(intent);
            this.kind = RangedItems.kindOf(held);
            if (kind == null) {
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
            // A throwable leaves on the click itself: it has no draw to size, so a charge figure on one is
            // meaningless rather than wrong, and refusing the throw would be the actual error.
            if (kind != RangedItems.Kind.THROWABLE
                    && (chargeTicks < 1 || chargeTicks > durationTicks)) {
                return ActionOutcome.fail(ActionVocabulary.USE, "that charge time is not valid for this item");
            }
            lease = FakeActor.lease(body, (ServerLevel) body.level(), held, originalOff, aim);
            aimAt(aim, originalMain);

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
                // A trident is its own ammunition and a loaded crossbow already holds its shot, so neither
                // of them needs anything left in the bag to go through.
                boolean carriesItsOwnAmmunition = kind == RangedItems.Kind.TRIDENT
                        || CrossbowItem.isCharged(held);
                if (ammoBefore == 0 && !carriesItsOwnAmmunition) {
                    cancel();
                    return ActionOutcome.fail(ActionVocabulary.USE, "I have no ammunition for that");
                }
            }

            Set<UUID> seenBeforeUse = projectileIds();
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
            // A charged crossbow fires on the click instead of starting a draw, so the shot has to be
            // settled here rather than waited on.
            List<Projectile> immediate = newProjectiles(seenBeforeUse);
            if (!immediate.isEmpty()) {
                for (Projectile projectile : immediate) projectile.setOwner(body);
                return commitAndFinish(immediate);
            }
            return fail("the item did not begin a continuous use");
        } catch (RuntimeException failure) {
            cancel();
            return ActionOutcome.fail(ActionVocabulary.USE,
                    "could not use that (" + failure.getClass().getSimpleName() + ")");
        }
    }

    public ActionOutcome poll() {
        if (!isActive()) return null;
        try {
            if (session == null) return null;
            UseSession.Tick tick = session.tick();
            // The item's own tick writes into the stack it is given — a crossbow loads its ammunition into
            // a component on it — so this has to be the actor's live held stack, not a copy of it.
            ItemStack used = lease.actor().getItemInHand(InteractionHand.MAIN_HAND);
            used.onUseTick(body.level(), lease.actor(), tick.remainingTicks());
            if (!tick.release()) return null;

            Vec3 aim = resolveAim(request);
            if (aim == null) return fail("the target moved out of sight");
            aimAt(aim, originalMain);
            session.release();
            Set<UUID> before = projectileIds();
            if (kind == RangedItems.Kind.CROSSBOW) return releaseCrossbow(used, before);
            used.releaseUsing(body.level(), lease.actor(), tick.remainingTicks());
            lease.actor().stopUsingItem();
            List<Projectile> spawned = newProjectiles(before);
            if (spawned.isEmpty()) return fail("the item released but spawned no projectile");
            for (Projectile projectile : spawned) projectile.setOwner(body);
            return commitAndFinish(spawned);
        } catch (RuntimeException failure) {
            cancel();
            return ActionOutcome.fail(ActionVocabulary.USE,
                    "the use went wrong (" + failure.getClass().getSimpleName() + ")");
        }
    }

    /**
     * A crossbow is two clicks: the draw loads it and the next click fires what it holds.
     *
     * <p>The game does the loading itself, inside {@code onUseTick}, once the draw has run the item's own
     * charge time — so the only thing to decide at release is whether the string came up. A short draw
     * leaves the ammunition where it was and says so, because an unloaded companion who shrugs is worse
     * than one who reports he needs to aim again.
     */
    private ActionOutcome releaseCrossbow(ItemStack drawn, Set<UUID> before) {
        lease.actor().stopUsingItem();
        if (!CrossbowItem.isCharged(drawn)) return fail("the draw was too short to load the crossbow");
        InteractionResult fired = lease.actor().gameMode.useItem(
                lease.actor(), body.level(), lease.remainingMainHand(), InteractionHand.MAIN_HAND);
        if (!fired.consumesAction()) return fail("the loaded crossbow refused to fire");
        List<Projectile> spawned = newProjectiles(before);
        if (spawned.isEmpty()) return fail("the loaded crossbow spawned no projectile");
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
        closeLeaseOnly();
        return ActionOutcome.ok(ActionVocabulary.USE, "used " + itemName,
                ActionEvidence.world(spawned.size() + " projectile(s) spawned: " + projectileNames
                        + "; owner is Cobbie; " + consumed + " ammunition consumed"));
    }

    private ActionOutcome fail(String reason) {
        cancel();
        return ActionOutcome.fail(ActionVocabulary.USE, reason);
    }

    private void aimAt(Vec3 aim, ItemStack stack) {
        BallisticAim ballistic = BallisticAim.between(
                aim.x - body.getEyePosition().x,
                aim.y - body.getEyePosition().y,
                aim.z - body.getEyePosition().z,
                RangedItems.speed(kind, stack, chargeTicks),
                RangedItems.motionProfile(kind, stack));
        lease.aim(ballistic.yaw(), bodyPitch(ballistic.pitch(),
                RangedItems.launchPitchOffset(kind, stack)));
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
        return body.tickCount >= cooldownUntilTick.getOrDefault(group, 0);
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
        if (session != null) session.cancel();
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
    }

    public boolean isActive() {
        return lease != null;
    }

    public Snapshot snapshot() {
        if (lease == null) return null;
        return new Snapshot(kind, session == null ? 0 : session.elapsedTicks(), chargeTicks,
                lease.actor().isUsingItem(),
                kind == RangedItems.Kind.CROSSBOW && CrossbowItem.isCharged(lease.remainingMainHand()),
                lease.remainingMainHand());
    }
}
