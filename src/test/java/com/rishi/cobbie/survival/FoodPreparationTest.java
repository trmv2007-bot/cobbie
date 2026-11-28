package com.rishi.cobbie.survival;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CookingFuel;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.loot.providers.number.floats.ResolvableFloat;
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Furnace-fuel policy tested with real 26.3 stacks and block entities. */
class FoodPreparationTest {

    @BeforeAll
    static void bootstrapVanilla() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // 26.3 binds default item components during resource loading, after registry bootstrap. Unit
        // fixtures need the same binding step before an ItemStack can read its holder's components.
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createWorldLookup())
                .forEach(DataComponentInitializers.PendingComponents::apply);
    }

    @Test
    void aNonFuelItemInTheFurnaceFuelSlotIsNotFuel() {
        Container furnace = new SimpleContainer(3);
        furnace.setItem(1, new ItemStack(Items.STONE));

        assertFalse(FoodPreparation.hasFuel(furnace, new SimpleContainer(0), ItemStack.EMPTY),
                "A stone occupying the fuel slot cannot burn");
    }

    @Test
    void aZeroBurnFuelComponentDoesNotMakeAFurnaceViable() {
        Container furnace = new SimpleContainer(3);
        ItemStack zeroBurnCoal = new ItemStack(Items.COAL);
        zeroBurnCoal.set(DataComponents.COOKING_FUEL, new CookingFuel(
                new ResolvableInt.Constant(0), new ResolvableFloat.Constant(1.0f)));
        furnace.setItem(1, zeroBurnCoal);

        assertFalse(FoodPreparation.hasFuel(furnace, new SimpleContainer(0), ItemStack.EMPTY),
                "A cooking-fuel component with zero burn time cannot light the furnace");
    }

    @Test
    void aLitFurnaceHasRemainingBurnEvenWithAnEmptyFuelSlot() {
        FurnaceBlockEntity furnace = new FurnaceBlockEntity(BlockPos.ZERO,
                Blocks.FURNACE.defaultBlockState().setValue(AbstractFurnaceBlock.LIT, true));
        CompoundTag burn = new CompoundTag();
        burn.putInt("lit_time_remaining", 40);
        burn.putInt("lit_total_time", 80);
        burn.putFloat("speed_multiplier", 1.0f);
        furnace.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING,
                VanillaRegistries.createWorldLookup(), burn));
        assertEquals(40, furnace.saveCustomOnly(VanillaRegistries.createWorldLookup())
                .getIntOr("lit_time_remaining", 0),
                "The fixture must contain real remaining burn, not only LIT");

        assertTrue(FoodPreparation.hasFuel(furnace, new SimpleContainer(0), ItemStack.EMPTY),
                "Vanilla LIT means the furnace still has burn time remaining");
    }
}
