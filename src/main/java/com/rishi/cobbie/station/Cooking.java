package com.rishi.cobbie.station;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;

/**
 * The furnace's own rules, asked as questions instead of answered from a table.
 *
 * <p>Everything here is a query to the game's smelting recipe table: what a stack becomes, how long the
 * game takes over it, and whether it is raw food at all. There is no list of meats in this file, so a food
 * added by a mod cooks, a potato bakes, and an item the game has no recipe for is not guessed at.
 *
 * <p><b>What "raw food" means, in the game's terms:</b> the stack has a {@code FOOD} component, the
 * furnace has a recipe that consumes it, and the thing that comes out is a different item that is also
 * food. That is the whole rule. It is why bread is not raw (no recipe), why a cooked steak is not raw
 * (no recipe consumes it), and why a potato is.
 */
public final class Cooking {

	private Cooking() {}

	/** One answer from the table: what comes out and how many ticks the game gives it. */
	public record Smelt(ItemStack result, int ticks) {
		public boolean found() {
			return result != null && !result.isEmpty();
		}
	}

	/** What a furnace turns this stack into, with the game's own cooking time; empty when it cooks nothing. */
	public static Smelt smeltOf(ServerLevel level, ItemStack input) {
		RecipeHolder<? extends AbstractCookingRecipe> holder = recipeFor(level, input);
		if (holder == null) return new Smelt(ItemStack.EMPTY, 0);
		ItemStack made = holder.value().assemble(new SingleRecipeInput(input));
		if (made == null || made.isEmpty()) return new Smelt(ItemStack.EMPTY, 0);
		return new Smelt(made, holder.value().cookingTime());
	}

	/** What a furnace turns this stack into, or empty. */
	public static ItemStack resultOf(ServerLevel level, ItemStack input) {
		return smeltOf(level, input).result();
	}

	/**
	 * Whether this stack is food the furnace would make into different food — raw meat, a potato, kelp.
	 *
	 * <p>Asked of the recipe table rather than of a name, so the answer is the game's.
	 */
	public static boolean isRawFood(ServerLevel level, ItemStack stack) {
		if (level == null || stack == null || stack.isEmpty()) return false;
		if (!isFood(stack)) return false;
		ItemStack cooked = resultOf(level, stack);
		if (cooked.isEmpty()) return false;
		return !ItemStack.isSameItem(cooked, stack) && isFood(cooked);
	}

	/** Whether the game gives this item nutrition at all — the same component his eating policy reads. */
	public static boolean isFood(ItemStack stack) {
		if (stack == null || stack.isEmpty()) return false;
		FoodProperties food = stack.get(DataComponents.FOOD);
		return food != null && food.nutrition() > 0;
	}

	private static RecipeHolder<? extends AbstractCookingRecipe> recipeFor(ServerLevel level, ItemStack input) {
		if (level == null || input == null || input.isEmpty()) return null;
		if (!(level.recipeAccess() instanceof RecipeManager manager)) return null;
		var found = manager.getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(input), level);
		return found.isEmpty() ? null : found.get();
	}
}
