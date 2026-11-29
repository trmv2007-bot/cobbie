package com.rishi.cobbie.survival;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.station.Containers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.food.FoodProperties;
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
import java.util.IdentityHashMap;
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
    public record SmeltRequest(String inputId, String resultId) {}
    public record MealPlan(String rawId, String cookedId, BlockPos furnace, BlockPos pickup,
                           List<ActionIntent> steps) {}

    /** A real inventory location. {@link #NONE} means the item is already in the furnace. */
    public record ItemSource(int bagSlot, boolean inHand) {
        public static final ItemSource NONE = new ItemSource(-1, false);

        public boolean inBag() {
            return !inHand && bagSlot >= 0;
        }
    }

    /** The nearest fully viable furnace and the exact sources its executor must spend. */
    public record SmeltPlan(BlockPos furnace, ItemSource inputSource, ItemSource fuelSource,
                            String inputId, String resultId) {}

    private record RawCandidate(RawFood food, ItemStack stack, ItemSource source) {}

    private record FurnaceCandidate(AbstractFurnaceBlockEntity furnace, double distance) {}
    private record InputOption(ItemSource source, ItemStack sample) {}
    private record CookingMatch(AbstractCookingRecipe recipe, ItemStack result) {}
    private record FuelValues(int burnTicks, float speedMultiplier) {}
    private record FuelOption(ItemSource source) {}
    private record FurnaceState(int litTimeRemaining, float speedMultiplier) {}

    /** Raw means: a real cooking recipe turns it into something with positive FOOD nutrition. */
    public static Optional<RawFood> cookedVersion(ServerLevel level, ItemStack stack) {
        for (RecipeType<? extends AbstractCookingRecipe> type : COOKING_TYPES) {
            var match = cookingMatch(level, stack, type);
            if (match.isEmpty()) continue;
            ItemStack made = match.get().result();
            var food = made.get(DataComponents.FOOD);
            if (food == null || food.nutrition() <= 0) continue;
            return Optional.of(new RawFood(itemId(stack), itemId(made)));
        }
        return Optional.empty();
    }

    private static Optional<CookingMatch> cookingMatch(ServerLevel level, ItemStack sample,
                                                       RecipeType<? extends AbstractCookingRecipe> type) {
        if (level == null || sample == null || sample.isEmpty()
                || !(level.recipeAccess() instanceof RecipeManager manager)) {
            return Optional.empty();
        }
        var input = new SingleRecipeInput(sample.copyWithCount(1));
        var found = manager.getRecipeFor(type, input, level);
        if (found.isEmpty()) return Optional.empty();
        ItemStack made = found.get().value().assemble(input);
        if (made.isEmpty()) return Optional.empty();
        return Optional.of(new CookingMatch(found.get().value(), made));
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
        addRawCandidate(candidates, classifications, level, hand, new ItemSource(-1, true));
        if (bag != null) {
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                addRawCandidate(candidates, classifications, level, bag.getItem(slot), new ItemSource(slot, false));
            }
        }
        return List.copyOf(candidates);
    }

    private static void addRawCandidate(List<RawCandidate> candidates,
                                        Map<String, Optional<RawFood>> classifications, ServerLevel level,
                                        ItemStack stack, ItemSource source) {
        if (stack == null || stack.isEmpty()) return;
        String rawId = itemId(stack);
        Optional<RawFood> food = classifications.computeIfAbsent(rawId,
                ignored -> cookedVersion(level, stack));
        if (food.isEmpty()) return;
        candidates.add(new RawCandidate(food.get(), stack, source));
    }

    /**
     * Legacy find-then-check query: nearest furnace whose current input/result fit and whose own fuel can
     * cook the food. Use the carried-inventory overload when extraction space and carried fuel matter.
     */
    public static Optional<BlockPos> findFurnace(ServerLevel level, BlockPos origin, RawFood food) {
        if (level == null || origin == null || food == null) return Optional.empty();
        ItemStack sample = BuiltInRegistries.ITEM.getOptional(Identifier.parse(food.rawId()))
                .map(ItemStack::new).orElse(ItemStack.EMPTY);
        if (sample.isEmpty()) return Optional.empty();
        for (FurnaceCandidate candidate : nearbyFurnaces(level, origin)) {
            AbstractFurnaceBlockEntity furnace = candidate.furnace();
            RecipeType<? extends AbstractCookingRecipe> type = recipeTypeOf(furnace);
            if (type == null) continue;
            var match = cookingMatch(level, sample, type);
            if (match.isEmpty() || !itemId(match.get().result()).equals(food.cookedId())
                    || !inputFits(furnace, sample) || !resultFits(furnace, match.get().result())) {
                continue;
            }
            if (!fuelOptions(level, furnace, match.get().recipe().cookingTime(),
                    null, ItemStack.EMPTY, lootContext(level, furnace)).isEmpty()) {
                return Optional.of(furnace.getBlockPos().immutable());
            }
        }
        return Optional.empty();
    }

    /**
     * Nearest loaded furnace viable with the carried bag and main hand. Kept alongside {@link #hasFuel}
     * so callers can use the public find-then-check pattern without losing carried-fuel candidates.
     */
    public static Optional<BlockPos> findFurnace(ServerLevel level, BlockPos origin, RawFood food,
                                                 Container bag, ItemStack hand) {
        if (level == null || origin == null || food == null) return Optional.empty();
        return findSmeltPlan(level, origin,
                List.of(new SmeltRequest(food.rawId(), food.cookedId())), bag, hand)
                .map(SmeltPlan::furnace);
    }

    /** Nearest fully viable furnace for one generic furnace recipe. */
    public static Optional<SmeltPlan> findSmeltPlan(ServerLevel level, BlockPos origin,
                                                    Container bag, ItemStack hand,
                                                    String inputId, String resultId) {
        return findSmeltPlan(level, origin, List.of(new SmeltRequest(inputId, resultId)), bag, hand);
    }

    /** Nearest fully viable furnace for any of the requested input/result pairs. */
    public static Optional<SmeltPlan> findSmeltPlan(ServerLevel level, BlockPos origin,
                                                    List<SmeltRequest> requests, Container bag, ItemStack hand) {
        if (level == null || origin == null || requests == null || requests.isEmpty()) return Optional.empty();
        for (FurnaceCandidate candidate : nearbyFurnaces(level, origin)) {
            for (SmeltRequest request : requests) {
                if (request == null || request.inputId() == null || request.resultId() == null) continue;
                var plan = planAt(level, candidate.furnace(), bag, hand,
                        request.inputId(), request.resultId());
                if (plan.isPresent()) return plan;
            }
        }
        return Optional.empty();
    }

    /** Full viability and exact source plan for one already-selected furnace. */
    public static Optional<SmeltPlan> planSmeltAt(ServerLevel level, BlockPos furnacePos,
                                                  Container bag, ItemStack hand,
                                                  String inputId, String resultId) {
        if (level == null || furnacePos == null || !level.isLoaded(furnacePos)
                || inputId == null || resultId == null) {
            return Optional.empty();
        }
        if (!(level.getBlockEntity(furnacePos) instanceof AbstractFurnaceBlockEntity furnace)) {
            return Optional.empty();
        }
        return planAt(level, furnace, bag, hand, inputId, resultId);
    }

    private static Optional<SmeltPlan> planAt(ServerLevel level, AbstractFurnaceBlockEntity furnace,
                                              Container bag, ItemStack hand,
                                              String inputId, String resultId) {
        RecipeType<? extends AbstractCookingRecipe> recipeType = recipeTypeOf(furnace);
        if (recipeType == null) return Optional.empty();
        ItemStack existingInput = furnace.getItem(Containers.FURNACE_INPUT);
        List<InputOption> inputs = inputOptions(furnace, existingInput, inputId, bag, hand);
        if (inputs.isEmpty()) return Optional.empty();
        LootContext lootContext = lootContext(level, furnace);
        for (InputOption input : inputs) {
            if (existingInput.isEmpty() && !furnace.canPlaceItem(Containers.FURNACE_INPUT, input.sample())) {
                continue;
            }
            var match = cookingMatch(level, input.sample(), recipeType);
            if (match.isEmpty() || !itemId(match.get().result()).equals(resultId)) continue;
            ItemStack made = match.get().result();
            for (FuelOption fuel : fuelOptions(level, furnace, match.get().recipe().cookingTime(),
                    bag, hand, lootContext)) {
                Optional<SimpleContainer> afterLoading = afterLoadingBag(
                        bag, existingInput, inputId, input.source(), fuel.source());
                if (afterLoading.isEmpty()) continue;
                if (resultAndExtractionViable(furnace, resultId, made, afterLoading.get())) {
                    return Optional.of(new SmeltPlan(furnace.getBlockPos().immutable(),
                            input.source(), fuel.source(), inputId, resultId));
                }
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

    private static List<InputOption> inputOptions(AbstractFurnaceBlockEntity furnace,
                                                  ItemStack existing, String inputId,
                                                  Container bag, ItemStack hand) {
        List<InputOption> options = new ArrayList<>();
        if (!existing.isEmpty() && itemId(existing).equals(inputId)) {
            // The real executor treats a same-ID input as correct and will not replace bad components.
            if (inputFits(furnace, existing)) {
                options.add(new InputOption(ItemSource.NONE, existing.copyWithCount(1)));
            }
            return options;
        }
        addCarriedInputOptions(options, bag, inputId);
        if (!hand.isEmpty() && itemId(hand).equals(inputId)) {
            options.add(new InputOption(new ItemSource(-1, true), hand.copyWithCount(1)));
        }
        return options;
    }

    private static void addCarriedInputOptions(List<InputOption> options, Container bag, String inputId) {
        if (bag == null) return;
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            ItemStack stack = bag.getItem(slot);
            if (!stack.isEmpty() && itemId(stack).equals(inputId)) {
                options.add(new InputOption(new ItemSource(slot, false), stack.copyWithCount(1)));
            }
        }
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

    private static List<FuelOption> fuelOptions(ServerLevel level, AbstractFurnaceBlockEntity furnace,
                                                int cookingTime, Container bag, ItemStack hand,
                                                LootContext lootContext) {
        List<FuelOption> options = new ArrayList<>();
        FurnaceState state = furnaceState(level, furnace);
        ItemStack inFurnace = furnace.getItem(Containers.FURNACE_FUEL);
        FuelValues inFurnaceFuel = fuelValues(inFurnace, lootContext);
        int remaining = Math.max(0, state.litTimeRemaining());
        float currentSpeed = speed(state.speedMultiplier());

        if (remaining > 0) {
            if (burnCovers(remaining, currentSpeed, cookingTime)
                    || inFurnaceFuel.burnTicks() > 0
                    && combinedBurnCovers(remaining, currentSpeed, inFurnaceFuel, cookingTime)) {
                options.add(new FuelOption(ItemSource.NONE));
            }
            if (inFurnace.isEmpty()) {
                addCarriedFuelOptions(options, furnace, bag, cookingTime, lootContext,
                        remaining, currentSpeed);
                if (!hand.isEmpty()) {
                    addCarriedFuelOption(options, furnace, hand, new ItemSource(-1, true),
                            cookingTime, lootContext, remaining, currentSpeed);
                }
            }
            return options;
        }

        if (inFurnaceFuel.burnTicks() > 0 && burnCovers(inFurnaceFuel, cookingTime)) {
            options.add(new FuelOption(ItemSource.NONE));
            return options;
        }
        if (!inFurnace.isEmpty()) return options; // carried fuel cannot replace an occupied slot
        addCarriedFuelOptions(options, furnace, bag, cookingTime, lootContext, 0, 1.0f);
        if (!hand.isEmpty()) {
            addCarriedFuelOption(options, furnace, hand, new ItemSource(-1, true),
                    cookingTime, lootContext, 0, 1.0f);
        }
        return options;
    }

    private static void addCarriedFuelOptions(List<FuelOption> options, AbstractFurnaceBlockEntity furnace,
                                              Container bag, int cookingTime, LootContext lootContext,
                                              int remainingBurn, float currentSpeed) {
        if (bag == null) return;
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            addCarriedFuelOption(options, furnace, bag.getItem(slot), new ItemSource(slot, false),
                    cookingTime, lootContext, remainingBurn, currentSpeed);
        }
    }

    private static void addCarriedFuelOption(List<FuelOption> options, AbstractFurnaceBlockEntity furnace,
                                             ItemStack stack, ItemSource source, int cookingTime,
                                             LootContext lootContext, int remainingBurn, float currentSpeed) {
        if (stack.isEmpty() || !furnace.canPlaceItem(Containers.FURNACE_FUEL, stack)) return;
        FuelValues fuel = fuelValues(stack, lootContext);
        if (fuel.burnTicks() <= 0) return;
        boolean enough = remainingBurn > 0
                ? combinedBurnCovers(remainingBurn, currentSpeed, fuel, cookingTime)
                : burnCovers(fuel, cookingTime);
        if (enough) options.add(new FuelOption(source));
    }

    private static FuelValues fuelValues(ItemStack stack, LootContext lootContext) {
        if (stack == null || stack.isEmpty()) return new FuelValues(0, 1.0f);
        CookingFuel fuel = stack.get(DataComponents.COOKING_FUEL);
        if (fuel == null) return new FuelValues(0, 1.0f);
        int burnPerItem = fuel.burnTime().get(lootContext, 0);
        int availableBurn = burnPerItem <= 0 ? burnPerItem
                : (int) Math.min(Integer.MAX_VALUE, (long) burnPerItem * stack.getCount());
        return new FuelValues(availableBurn, fuel.speedMultiplier().get(lootContext, 1.0f));
    }

    private static boolean burnCovers(FuelValues fuel, int cookingTime) {
        return burnCovers(fuel.burnTicks(), fuel.speedMultiplier(), cookingTime);
    }

    private static boolean burnCovers(int burnTicks, float speedMultiplier, int cookingTime) {
        if (burnTicks <= 0) return false;
        int required = (int) Math.ceil(cookingTime / (double) speed(speedMultiplier));
        return burnTicks >= required;
    }

    /** Mirrors vanilla's proportional cooking-timer rescale when one fuel gives way to the next. */
    private static boolean combinedBurnCovers(int remainingBurn, float currentSpeed,
                                               FuelValues nextFuel, int cookingTime) {
        if (remainingBurn <= 0) return burnCovers(nextFuel, cookingTime);
        float firstSpeed = speed(currentSpeed);
        int firstTotal = (int) Math.ceil(cookingTime / (double) firstSpeed);
        int used = Math.min(remainingBurn, firstTotal);
        if (used >= firstTotal) return true;
        int nextTotal = (int) Math.ceil(cookingTime / (double) speed(nextFuel.speedMultiplier()));
        int nextSpent = (int) Math.ceil((used / (double) firstTotal) * nextTotal);
        return nextFuel.burnTicks() >= nextTotal - nextSpent;
    }

    private static float speed(float speedMultiplier) {
        return speedMultiplier > 0.0f ? speedMultiplier : 1.0f;
    }

    private static FurnaceState furnaceState(ServerLevel level, AbstractFurnaceBlockEntity furnace) {
        CompoundTag data = furnace.saveCustomOnly(level.registryAccess());
        return new FurnaceState(data.getIntOr("lit_time_remaining", 0),
                data.getFloatOr("speed_multiplier", 1.0f));
    }

    private static Optional<SimpleContainer> afterLoadingBag(Container bag, ItemStack existingInput,
                                                             String inputId, ItemSource inputSource,
                                                             ItemSource fuelSource) {
        int bagSize = bag == null ? 0 : bag.getContainerSize();
        SimpleContainer afterLoading = new SimpleContainer(bagSize);
        if (bag != null) {
            for (int slot = 0; slot < bagSize; slot++) {
                afterLoading.setItem(slot, bag.getItem(slot).copy());
            }
        }
        if (!removeOne(afterLoading, inputSource)) return Optional.empty();
        if (!removeOne(afterLoading, fuelSource)) return Optional.empty();
        if (!existingInput.isEmpty() && !itemId(existingInput).equals(inputId)) {
            ItemStack returned = existingInput.copy();
            int count = returned.getCount();
            if (Containers.insert(afterLoading, returned) != count) return Optional.empty();
        }
        return Optional.of(afterLoading);
    }

    private static boolean removeOne(Container container, ItemSource source) {
        if (source == null || source.equals(ItemSource.NONE) || source.inHand()) return true;
        if (!source.inBag() || source.bagSlot() >= container.getContainerSize()) return false;
        ItemStack stack = container.getItem(source.bagSlot());
        if (stack.isEmpty()) return false;
        stack.shrink(1);
        if (stack.isEmpty()) container.setItem(source.bagSlot(), ItemStack.EMPTY);
        return true;
    }

    private static boolean resultAndExtractionViable(AbstractFurnaceBlockEntity furnace, String resultId,
                                                      ItemStack made, Container bagAfterLoading) {
        SimpleContainer resultGhost = new SimpleContainer(3);
        resultGhost.setItem(Containers.FURNACE_RESULT, furnace.getItem(Containers.FURNACE_RESULT).copy());

        // The real job extracts matching results before it loads fuel or input.
        Containers.extract(resultGhost, resultId, Integer.MAX_VALUE, bagAfterLoading);
        ItemStack remaining = resultGhost.getItem(Containers.FURNACE_RESULT);
        if (!remaining.isEmpty() && !ItemStack.isSameItemSameComponents(remaining, made)) return false;
        int limit = Math.min(furnace.getMaxStackSize(), made.getMaxStackSize());
        if ((long) remaining.getCount() + made.getCount() > limit) return false;
        if (remaining.isEmpty()) {
            resultGhost.setItem(Containers.FURNACE_RESULT, made.copy());
        } else {
            remaining.grow(made.getCount());
        }

        // A cooked result is useful only if the real bag destination can take at least one of it.
        return Containers.extract(resultGhost, resultId, Integer.MAX_VALUE, bagAfterLoading) > 0;
    }

    private static boolean isBurning(AbstractFurnaceBlockEntity furnace) {
        var state = furnace.getBlockState();
        return state.hasProperty(AbstractFurnaceBlock.LIT) && state.getValue(AbstractFurnaceBlock.LIT);
    }

    private static boolean hasRemainingBurn(AbstractFurnaceBlockEntity furnace) {
        if (!isBurning(furnace)) return false;
        if (furnace.getLevel() instanceof ServerLevel level) {
            return furnaceState(level, furnace).litTimeRemaining() > 0;
        }
        return true; // context-free unit fixture; its NBT is populated with real remaining burn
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

    /**
     * Context-free fuel query retained for callers that only have containers. It rejects non-fuel and
     * zero-burn constant providers; the server-aware planner resolves context-dependent providers and
     * compares the available burn with the actual recipe time.
     */
    public static boolean hasFuel(Container furnace, Container bag, ItemStack hand) {
        if (furnace instanceof AbstractFurnaceBlockEntity blockEntity && hasRemainingBurn(blockEntity)) {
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
        return true; // resolved by the server-aware planner when a furnace is actually evaluated
    }

    /** One optional pickup, one real smelt, then one named eat; prepared food skips the furnace. */
    public static Optional<MealPlan> plan(CobbieEntity body) {
        if (body == null || !(body.level() instanceof ServerLevel level)) return Optional.empty();
        Container bag = body.getInventoryContainer();
        ItemStack hand = body.getMainHandItem();
        String prepared = preparedFood(level, bag, hand);
        if (prepared != null) {
            return Optional.of(new MealPlan("", prepared, null, null,
                    List.of(new ActionIntent(ActionVocabulary.EAT, prepared, 0, 0, 0, ""))));
        }
        if (!CobbieConfig.isContainersAllowed()) return Optional.empty();

        RawFood raw = rawFoodIn(level, bag, hand).orElse(null);
        BlockPos pickup = null;
        Container planningBag = bag;
        if (raw == null) {
            if (!CobbieConfig.isCollectionAllowed()) return Optional.empty();
            ItemEntity drop = nearestRawDrop(body, level);
            if (drop == null) return Optional.empty();
            raw = cookedVersion(level, drop.getItem()).orElse(null);
            if (raw == null) return Optional.empty();
            planningBag = copyBag(bag);
            if (Containers.insert(planningBag, drop.getItem().copy()) != 0) return Optional.empty();
            pickup = drop.blockPosition().immutable();
        }

        SmeltRequest request = new SmeltRequest(raw.rawId(), raw.cookedId());
        SmeltPlan smelt = findSmeltPlan(level, body.blockPosition(), List.of(request), planningBag, hand)
                .orElse(null);
        if (smelt == null) return Optional.empty();
        List<ActionIntent> steps = new ArrayList<>();
        if (pickup != null) {
            steps.add(new ActionIntent(ActionVocabulary.COLLECT, "",
                    pickup.getX(), pickup.getY(), pickup.getZ(), ""));
        }
        steps.add(new ActionIntent(ActionVocabulary.SMELT, raw.rawId(),
                smelt.furnace().getX(), smelt.furnace().getY(), smelt.furnace().getZ(), "1"));
        steps.add(new ActionIntent(ActionVocabulary.EAT, raw.cookedId(), 0, 0, 0, ""));
        return Optional.of(new MealPlan(raw.rawId(), raw.cookedId(), smelt.furnace(), pickup,
                List.copyOf(steps)));
    }

    private static String preparedFood(ServerLevel level, Container bag, ItemStack hand) {
        int bestNutrition = Integer.MAX_VALUE;
        float bestSaturation = Float.MAX_VALUE;
        String bestId = null;
        IdentityHashMap<ItemStack, Boolean> seen = new IdentityHashMap<>();
        List<ItemStack> stacks = new ArrayList<>();
        stacks.add(hand);
        if (bag != null) {
            for (int slot = 0; slot < bag.getContainerSize(); slot++) stacks.add(bag.getItem(slot));
        }
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty() || seen.put(stack, Boolean.TRUE) != null
                    || isRawFood(level, stack)) continue;
            FoodProperties food = stack.get(DataComponents.FOOD);
            if (food == null || food.nutrition() <= 0) continue;
            if (food.nutrition() < bestNutrition
                    || food.nutrition() == bestNutrition && food.saturation() < bestSaturation) {
                bestNutrition = food.nutrition();
                bestSaturation = food.saturation();
                bestId = itemId(stack);
            }
        }
        return bestId;
    }

    private static ItemEntity nearestRawDrop(CobbieEntity body, ServerLevel level) {
        ItemEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class,
                new net.minecraft.world.phys.AABB(body.blockPosition()).inflate(12), ItemEntity::isAlive)) {
            if (cookedVersion(level, item.getItem()).isEmpty() || !body.canWalkTo(item.blockPosition())) continue;
            double distance = body.distanceToSqr(item);
            if (distance < bestDistance) {
                best = item;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static Container copyBag(Container bag) {
        SimpleContainer copy = new SimpleContainer(bag.getContainerSize());
        for (int slot = 0; slot < bag.getContainerSize(); slot++) copy.setItem(slot, bag.getItem(slot).copy());
        return copy;
    }

    /** True only when some carried raw food can reach a permitted, fully viable furnace. */
    public static boolean canPrepareRawFood(CobbieEntity body) {
        if (!CobbieConfig.isContainersAllowed() || !(body.level() instanceof ServerLevel level)) {
            return false;
        }
        Container bag = body.getInventoryContainer();
        ItemStack hand = body.getMainHandItem();
        List<SmeltRequest> requests = rawFoodsIn(level, bag, hand).stream()
                .map(food -> new SmeltRequest(food.rawId(), food.cookedId()))
                .toList();
        if (requests.isEmpty()) return false;
        return findSmeltPlan(level, body.blockPosition(), requests, bag, hand).isPresent();
    }

    private static String itemId(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }
}
