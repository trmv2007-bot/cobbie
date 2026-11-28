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
            if (repaired <= 0) return 0;

            stack.setDamageValue(stack.getDamageValue() - repaired);
            int leftover = remaining - remaining * repaired / capacity;
            if (leftover <= 0) return 0;
            remaining = leftover;
        }
        return 0;
    }
}
