package com.rishi.cobbie.survival;

import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantedItemInUse;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;

/** Repair policy for Cobbie's worn and held gear. */
public final class GearMaintenance {
    private GearMaintenance() {}

    public record GearRef(ItemStack stack, int bagSlot, EquipmentSlot equipmentSlot) {
        public boolean isBag() {
            return bagSlot >= 0;
        }

        /** Read the current stack in this ref's real bag, hand, or worn slot. */
        public ItemStack read(CobbieEntity body) {
            if (isBag()) {
                return body.getInventoryContainer().getItem(bagSlot);
            }
            if (equipmentSlot == EquipmentSlot.MAINHAND) {
                return body.getItemInHand(InteractionHand.MAIN_HAND);
            }
            return body.getItemBySlot(equipmentSlot);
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
