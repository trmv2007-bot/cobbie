package com.rishi.cobbie.action;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.EggItem;
import net.minecraft.world.item.EnderpearlItem;
import net.minecraft.world.item.ExperienceBottleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SnowballItem;
import net.minecraft.world.item.ThrowablePotionItem;
import net.minecraft.world.item.TridentItem;

public final class RangedItems {

    public enum Kind { BOW, CROSSBOW, TRIDENT, THROWABLE }

    private static final double DEFAULT_THROWABLE_GRAVITY = 0.03;
    private static final double THROWABLE_POTION_GRAVITY = 0.05;
    private static final double EXPERIENCE_BOTTLE_SPEED = 0.7;
    private static final double EXPERIENCE_BOTTLE_GRAVITY = 0.07;
    private static final float THROWABLE_PITCH_OFFSET = -20.0F;

    private RangedItems() {}

    public static boolean isRanged(ItemStack stack) {
        return stack != null && !stack.isEmpty() && kindOf(stack) != null;
    }

    public static Kind kindOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        if (stack.getItem() instanceof BowItem) return Kind.BOW;
        if (stack.getItem() instanceof CrossbowItem) return Kind.CROSSBOW;
        if (stack.getItem() instanceof TridentItem) return Kind.TRIDENT;
        if (isThrowable(stack)) return Kind.THROWABLE;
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
            case THROWABLE -> throwableSpeed(stack);
        };
    }

    public static double gravity(Kind kind, ItemStack stack) {
        return motionProfile(kind, stack).gravity();
    }

    public static BallisticAim.MotionProfile motionProfile(Kind kind, ItemStack stack) {
        return switch (kind) {
            case BOW, TRIDENT -> BallisticAim.MotionProfile.arrow();
            case CROSSBOW -> isFirework(stack)
                    ? BallisticAim.MotionProfile.firework()
                    : BallisticAim.MotionProfile.arrow();
            case THROWABLE -> BallisticAim.MotionProfile.throwable(throwableGravity(stack));
        };
    }

    /** Pitch adjustment vanilla item use adds before spawning the projectile. */
    public static float launchPitchOffset(Kind kind, ItemStack stack) {
        if (kind != Kind.THROWABLE) return 0.0F;
        return stack.getItem() instanceof ThrowablePotionItem
                || stack.getItem() instanceof ExperienceBottleItem
                ? THROWABLE_PITCH_OFFSET
                : 0.0F;
    }

    private static double throwableGravity(ItemStack stack) {
        if (stack.getItem() instanceof ExperienceBottleItem) return EXPERIENCE_BOTTLE_GRAVITY;
        if (stack.getItem() instanceof ThrowablePotionItem) return THROWABLE_POTION_GRAVITY;
        return DEFAULT_THROWABLE_GRAVITY;
    }

    private static boolean isThrowable(ItemStack stack) {
        return stack.getItem() instanceof ThrowablePotionItem
                || stack.getItem() instanceof EnderpearlItem
                || stack.getItem() instanceof SnowballItem
                || stack.getItem() instanceof EggItem
                || stack.getItem() instanceof ExperienceBottleItem;
    }

    private static double throwableSpeed(ItemStack stack) {
        if (stack.getItem() instanceof ThrowablePotionItem) return ThrowablePotionItem.PROJECTILE_SHOOT_POWER;
        if (stack.getItem() instanceof ExperienceBottleItem) return EXPERIENCE_BOTTLE_SPEED;
        if (stack.getItem() instanceof EnderpearlItem) return EnderpearlItem.PROJECTILE_SHOOT_POWER;
        if (stack.getItem() instanceof SnowballItem) return SnowballItem.PROJECTILE_SHOOT_POWER;
        if (stack.getItem() instanceof EggItem) return EggItem.PROJECTILE_SHOOT_POWER;
        throw new IllegalArgumentException("not a throwable item");
    }

    private static boolean isFirework(ItemStack stack) {
        ChargedProjectiles charged = stack.getOrDefault(DataComponents.CHARGED_PROJECTILES,
                ChargedProjectiles.EMPTY);
        return charged.contains(Items.FIREWORK_ROCKET);
    }
}
