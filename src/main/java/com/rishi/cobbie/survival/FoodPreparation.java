package com.rishi.cobbie.survival;

import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.station.Containers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CookingFuel;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Recipe-driven raw/cooked food and furnace/fuel discovery. */
public final class FoodPreparation {
    private FoodPreparation() {}

    private static final int SEARCH_XZ = 12;
    private static final int SEARCH_Y = 6;
    private static final List<RecipeType<? extends AbstractCookingRecipe>> COOKING_TYPES =
            List.of(RecipeType.SMELTING, RecipeType.SMOKING, RecipeType.BLASTING);

    public record RawFood(String rawId, String cookedId) {}

    private record RawCandidate(RawFood food, ItemStack stack, int bagSlot, boolean inHand) {
        ItemStack sample() {
            return stack.copyWithCount(1);
        }
    }

    private record FurnaceCandidate(AbstractFurnaceBlockEntity furnace, double distance) {}

    /** The carried source that supplies fuel; a negative bag slot with no hand means the furnace itself. */
    private record FuelChoice(int bagSlot, boolean inHand, boolean freesHand) {
        static final FuelChoice IN_FURNACE = new FuelChoice(-1, false, false);
    }

    /** Raw means: a real cooking recipe turns it into something with positive FOOD nutrition. */
    public static Optional<RawFood> cookedVersion(ServerLevel level, ItemStack stack) {
        for (RecipeType<? extends AbstractCookingRecipe> type : COOKING_TYPES) {
            var food = cookedVersion(level, stack, type);
            if (food.isPresent()) return food;
        }
        return Optional.empty();
    }

    private static Optional<RawFood> cookedVersion(ServerLevel level, ItemStack stack,
                                                    RecipeType<? extends AbstractCookingRecipe> type) {
        if (level == null || stack == null || stack.isEmpty()
                || !(level.recipeAccess() instanceof RecipeManager manager)) {
            return Optional.empty();
        }
        var input = new SingleRecipeInput(stack.copyWithCount(1));
        var found = manager.getRecipeFor(type, input, level);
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

    /** Every distinct raw-food item, main hand first. */
    public static List<RawFood> rawFoodsIn(ServerLevel level, Container bag, ItemStack hand) {
        Set<String> seen = new HashSet<>();
        return rawCandidates(level, bag, hand).stream()
                .filter(candidate -> seen.add(candidate.food().rawId()))
                .map(RawCandidate::food)
                .toList();
    }

    public static Optional<RawFood> rawFoodIn(ServerLevel level, Container bag, ItemStack hand) {
        return rawFoodsIn(level, bag, hand).stream().findFirst();
    }

    private static List<RawCandidate> rawCandidates(ServerLevel level, Container bag, ItemStack hand) {
        Map<String, Optional<RawFood>> classifications = new HashMap<>();
        List<RawCandidate> candidates = new ArrayList<>();
        addRawCandidate(candidates, classifications, level, hand, -1, true);
        if (bag != null) {
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                addRawCandidate(candidates, classifications, level, bag.getItem(slot), slot, false);
            }
        }
        return List.copyOf(candidates);
    }

    private static void addRawCandidate(List<RawCandidate> candidates,
                                        Map<String, Optional<RawFood>> classifications, ServerLevel level,
                                        ItemStack stack, int bagSlot, boolean inHand) {
        if (stack == null || stack.isEmpty()) return;
        String rawId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        Optional<RawFood> food = classifications.computeIfAbsent(rawId,
                ignored -> cookedVersion(level, stack));
        if (food.isEmpty()) return;
        candidates.add(new RawCandidate(food.get(), stack, bagSlot, inHand));
    }

    /**
     * Nearest loaded furnace that can cook this food with fuel already in the furnace. Carried fuel and bag
     * extraction space are evaluated by the full companion query below.
     */
    public static Optional<BlockPos> findFurnace(ServerLevel level, BlockPos origin, RawFood food) {
        if (level == null || origin == null || food == null) return Optional.empty();
        ItemStack sample = BuiltInRegistries.ITEM.getOptional(Identifier.parse(food.rawId()))
                .map(ItemStack::new).orElse(ItemStack.EMPTY);
        if (sample.isEmpty()) return Optional.empty();
        return findFurnace(level, origin,
                List.of(new RawCandidate(food, sample, -1, false)), new SimpleContainer(0),
                ItemStack.EMPTY, false);
    }

    private static Optional<BlockPos> findFurnace(ServerLevel level, BlockPos origin,
                                                  List<RawCandidate> rawFoods, Container bag,
                                                  ItemStack hand, boolean requireExtractionSpace) {
        if (rawFoods.isEmpty()) return Optional.empty();
        for (FurnaceCandidate candidate : nearbyFurnaces(level, origin)) {
            AbstractFurnaceBlockEntity furnace = candidate.furnace();
            RecipeType<? extends AbstractCookingRecipe> recipeType = recipeTypeOf(furnace);
            if (recipeType == null) continue;
            LootContext lootContext = lootContext(level, furnace);
            for (RawCandidate raw : rawFoods) {
                ItemStack made = cookingResult(level, recipeType, raw.sample());
                if (made.isEmpty() || !inputFits(furnace, raw.sample())
                        || !resultFits(furnace, made)) {
                    continue;
                }
                var fuel = findFuel(furnace, bag, hand, lootContext);
                if (fuel.isEmpty()) continue;
                if (requireExtractionSpace
                        && !hasExtractionSpace(bag, raw, fuel.get(), made)) {
                    continue;
                }
                return Optional.of(furnace.getBlockPos().immutable());
            }
        }
        return Optional.empty();
    }

    /**
     * Enumerates block entities in loaded chunks rather than probing all 25x13x25 block positions. The list is
     * sorted once, so the first fully viable furnace is the nearest and no farther candidate needs evaluation.
     */
    private static List<FurnaceCandidate> nearbyFurnaces(ServerLevel level, BlockPos origin) {
        BlockPos min = origin.offset(-SEARCH_XZ, -SEARCH_Y, -SEARCH_XZ);
        BlockPos max = origin.offset(SEARCH_XZ, SEARCH_Y, SEARCH_XZ);
        ChunkPos minChunk = ChunkPos.containing(min);
        ChunkPos maxChunk = ChunkPos.containing(max);
        List<FurnaceCandidate> found = new ArrayList<>();
        for (int chunkX = minChunk.x(); chunkX <= maxChunk.x(); chunkX++) {
            for (int chunkZ = minChunk.z(); chunkZ <= maxChunk.z(); chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) continue; // getChunkNow never loads a missing chunk
                for (var blockEntity : chunk.getBlockEntities().values()) {
                    if (!(blockEntity instanceof AbstractFurnaceBlockEntity furnace)
                            || furnace.isRemoved()) {
                        continue;
                    }
                    BlockPos pos = furnace.getBlockPos();
                    if (pos.getX() < min.getX() || pos.getX() > max.getX()
                            || pos.getY() < min.getY() || pos.getY() > max.getY()
                            || pos.getZ() < min.getZ() || pos.getZ() > max.getZ()
                            || !level.isLoaded(pos)) {
                        continue;
                    }
                    found.add(new FurnaceCandidate(furnace, origin.distSqr(pos)));
                }
            }
        }
        found.sort(Comparator.comparingDouble(FurnaceCandidate::distance));
        return found;
    }

    private static RecipeType<? extends AbstractCookingRecipe> recipeTypeOf(AbstractFurnaceBlockEntity furnace) {
        Class<?> type = furnace.getClass();
        if (type == SmokerBlockEntity.class) return RecipeType.SMOKING;
        if (type == BlastFurnaceBlockEntity.class) return RecipeType.BLASTING;
        if (type == FurnaceBlockEntity.class) return RecipeType.SMELTING;
        return null; // an unknown modded furnace needs its own recipe-type contract
    }

    private static ItemStack cookingResult(ServerLevel level,
                                           RecipeType<? extends AbstractCookingRecipe> type, ItemStack sample) {
        if (sample.isEmpty() || !(level.recipeAccess() instanceof RecipeManager manager)) {
            return ItemStack.EMPTY;
        }
        var input = new SingleRecipeInput(sample);
        var found = manager.getRecipeFor(type, input, level);
        if (found.isEmpty()) return ItemStack.EMPTY;
        ItemStack made = found.get().value().assemble(input);
        var food = made.get(DataComponents.FOOD);
        return food != null && food.nutrition() > 0 ? made : ItemStack.EMPTY;
    }

    private static boolean inputFits(AbstractFurnaceBlockEntity furnace, ItemStack sample) {
        ItemStack input = furnace.getItem(Containers.FURNACE_INPUT);
        if (input.isEmpty()) return furnace.canPlaceItem(Containers.FURNACE_INPUT, sample);
        return ItemStack.isSameItemSameComponents(input, sample);
    }

    private static boolean resultFits(AbstractFurnaceBlockEntity furnace, ItemStack made) {
        ItemStack result = furnace.getItem(Containers.FURNACE_RESULT);
        if (result.isEmpty()) return true;
        if (!ItemStack.isSameItemSameComponents(result, made)) return false;
        int limit = Math.min(furnace.getMaxStackSize(), made.getMaxStackSize());
        return (long) result.getCount() + made.getCount() <= limit;
    }

    private static Optional<FuelChoice> findFuel(AbstractFurnaceBlockEntity furnace,
                                                 Container bag, ItemStack hand, LootContext lootContext) {
        if (isBurning(furnace)) return Optional.of(FuelChoice.IN_FURNACE);
        ItemStack inFurnace = furnace.getItem(Containers.FURNACE_FUEL);
        if (hasUsableFuel(inFurnace, lootContext)) return Optional.of(FuelChoice.IN_FURNACE);
        if (!inFurnace.isEmpty()) return Optional.empty(); // carried fuel cannot replace an occupied slot
        if (bag != null) {
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                if (hasUsableFuel(bag.getItem(slot), lootContext)) {
                    return Optional.of(new FuelChoice(slot, false, false));
                }
            }
        }
        if (hasUsableFuel(hand, lootContext)) {
            return Optional.of(new FuelChoice(-1, true, hand.getCount() == 1));
        }
        return Optional.empty();
    }

    private static boolean hasUsableFuel(ItemStack stack, LootContext lootContext) {
        if (stack == null || stack.isEmpty()) return false;
        CookingFuel fuel = stack.get(DataComponents.COOKING_FUEL);
        return fuel != null && fuel.burnTime().get(lootContext, 0) > 0;
    }

    private static boolean isBurning(AbstractFurnaceBlockEntity furnace) {
        var state = furnace.getBlockState();
        return state.hasProperty(AbstractFurnaceBlock.LIT) && state.getValue(AbstractFurnaceBlock.LIT);
    }

    private static LootContext lootContext(ServerLevel level, AbstractFurnaceBlockEntity furnace) {
        LootParams params = new LootParams.Builder(level)
                .withParameter(LootContextParams.BLOCK_STATE, furnace.getBlockState())
                .withParameter(LootContextParams.BLOCK_ENTITY, furnace)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(furnace.getBlockPos()))
                .withParameter(LootContextParams.CONTAINER, furnace)
                .create(LootContextParamSets.CONTAINER_PROCESS);
        return new LootContext.Builder(params).create(Optional.empty());
    }

    private static boolean hasExtractionSpace(Container bag, RawCandidate raw, FuelChoice fuel,
                                              ItemStack made) {
        int bagSize = bag.getContainerSize();
        boolean handFreed = (raw.inHand() && raw.stack().getCount() == 1)
                || (fuel.inHand() && fuel.freesHand());
        SimpleContainer afterLoading = new SimpleContainer(bagSize + (handFreed ? 1 : 0));
        for (int slot = 0; slot < bagSize; slot++) {
            afterLoading.setItem(slot, bag.getItem(slot).copy());
        }
        if (!raw.inHand() && raw.bagSlot() >= 0) shrinkOne(afterLoading, raw.bagSlot());
        if (!fuel.inHand() && fuel.bagSlot() >= 0) shrinkOne(afterLoading, fuel.bagSlot());
        ItemStack result = made.copy();
        int resultCount = result.getCount();
        return Containers.insert(afterLoading, result) == resultCount;
    }

    private static void shrinkOne(Container container, int slot) {
        ItemStack stack = container.getItem(slot);
        if (stack.isEmpty()) return;
        stack.shrink(1);
        if (stack.isEmpty()) container.setItem(slot, ItemStack.EMPTY);
    }

    /**
     * Context-free fuel query retained for callers that only have containers. It rejects non-fuel and
     * zero-burn constant providers; the server query above resolves context-dependent burn providers exactly.
     */
    public static boolean hasFuel(Container furnace, Container bag, ItemStack hand) {
        if (furnace instanceof AbstractFurnaceBlockEntity blockEntity && isBurning(blockEntity)) {
            return true;
        }
        ItemStack inFurnace = furnace == null ? ItemStack.EMPTY
                : furnace.getItem(Containers.FURNACE_FUEL);
        if (hasUsableFuelWithoutContext(inFurnace)) return true;
        if (furnace != null && !inFurnace.isEmpty()) return false;
        if (bag != null) {
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                if (hasUsableFuelWithoutContext(bag.getItem(slot))) return true;
            }
        }
        return hasUsableFuelWithoutContext(hand);
    }

    private static boolean hasUsableFuelWithoutContext(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        CookingFuel fuel = stack.get(DataComponents.COOKING_FUEL);
        if (fuel == null) return false;
        if (fuel.burnTime() instanceof ResolvableInt.Constant constant) {
            return constant.value() > 0;
        }
        return true; // resolved by the server-aware overload when a furnace is actually evaluated
    }

    /** True only when some carried raw food can reach a permitted, fully viable furnace. */
    public static boolean canPrepareRawFood(CobbieEntity body) {
        if (!CobbieConfig.isContainersAllowed() || !(body.level() instanceof ServerLevel level)) {
            return false;
        }
        Container bag = body.getInventoryContainer();
        ItemStack hand = body.getMainHandItem();
        var rawFoods = rawCandidates(level, bag, hand);
        if (rawFoods.isEmpty()) return false;
        return findFurnace(level, body.blockPosition(), rawFoods, bag, hand, true).isPresent();
    }
}
