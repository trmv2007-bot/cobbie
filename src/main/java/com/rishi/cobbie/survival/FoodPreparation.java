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
