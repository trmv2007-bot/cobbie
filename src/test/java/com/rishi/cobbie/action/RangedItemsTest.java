package com.rishi.cobbie.action;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RangedItemsTest {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Pure classification tests need bound stacks, not a server's datapack tags.
        BuiltInRegistries.ITEM.forEach(item ->
                ((Holder.Reference<Item>) BuiltInRegistries.ITEM.wrapAsHolder(item))
                        .bindComponents(DataComponentMap.EMPTY));
    }

    private static Stream<Arguments> rangedCases() {
        ItemStack fireworkCrossbow = new ItemStack(Items.CROSSBOW);
        fireworkCrossbow.set(DataComponents.CHARGED_PROJECTILES,
                ChargedProjectiles.ofNonEmpty(List.of(new ItemStack(Items.FIREWORK_ROCKET))));

        return Stream.of(
                Arguments.of("bow", new ItemStack(Items.BOW), RangedItems.Kind.BOW, 20, 3.0, 0.05),
                Arguments.of("crossbow", new ItemStack(Items.CROSSBOW), RangedItems.Kind.CROSSBOW, 25, 3.15, 0.05),
                Arguments.of("firework crossbow", fireworkCrossbow, RangedItems.Kind.CROSSBOW, 25, 1.6, 0.0),
                Arguments.of("trident", new ItemStack(Items.TRIDENT), RangedItems.Kind.TRIDENT, 10, 2.5, 0.05),
                Arguments.of("splash potion", new ItemStack(Items.SPLASH_POTION), RangedItems.Kind.THROWABLE, 1, 0.5, 0.03),
                Arguments.of("lingering potion", new ItemStack(Items.LINGERING_POTION), RangedItems.Kind.THROWABLE, 1, 0.5, 0.03),
                Arguments.of("ender pearl", new ItemStack(Items.ENDER_PEARL), RangedItems.Kind.THROWABLE, 1, 1.5, 0.03),
                Arguments.of("snowball", new ItemStack(Items.SNOWBALL), RangedItems.Kind.THROWABLE, 1, 1.5, 0.03),
                Arguments.of("egg", new ItemStack(Items.EGG), RangedItems.Kind.THROWABLE, 1, 1.5, 0.03),
                Arguments.of("experience bottle", new ItemStack(Items.EXPERIENCE_BOTTLE), RangedItems.Kind.THROWABLE, 1, 0.7, 0.07)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rangedCases")
    void classifiesSupportedItemsAndUsesVanillaLaunchConstants(
            String name, ItemStack stack, RangedItems.Kind expectedKind,
            int expectedChargeTicks, double expectedSpeed, double expectedGravity) {
        assertTrue(RangedItems.isRanged(stack), name);
        assertEquals(expectedKind, RangedItems.kindOf(stack), name);
        assertEquals(expectedChargeTicks, RangedItems.defaultChargeTicks(stack, null), name);
        assertEquals(expectedSpeed, RangedItems.speed(expectedKind, stack, expectedChargeTicks), 1.0e-9, name);
        assertEquals(expectedGravity, RangedItems.gravity(expectedKind, stack), 1.0e-9, name);
    }

    private static Stream<Arguments> nonRangedCases() {
        return Stream.of(
                Arguments.of("arrow", Items.ARROW),
                Arguments.of("spectral arrow", Items.SPECTRAL_ARROW),
                Arguments.of("tipped arrow", Items.TIPPED_ARROW),
                Arguments.of("firework rocket", Items.FIREWORK_ROCKET),
                Arguments.of("drinkable potion", Items.POTION),
                Arguments.of("ender eye", Items.ENDER_EYE),
                Arguments.of("stick", Items.STICK)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("nonRangedCases")
    void doesNotTreatAmmunitionOrOtherProjectileItemsAsPlayerThrowables(String name, Item item) {
        ItemStack stack = new ItemStack(item);

        assertFalse(RangedItems.isRanged(stack), name);
        assertNull(RangedItems.kindOf(stack), name);
        assertThrows(IllegalArgumentException.class, () -> RangedItems.defaultChargeTicks(stack, null), name);
    }

    @Test
    void nullAndEmptyStacksAreNotRanged() {
        assertFalse(RangedItems.isRanged(null));
        assertNull(RangedItems.kindOf(null));
        assertFalse(RangedItems.isRanged(ItemStack.EMPTY));
        assertNull(RangedItems.kindOf(ItemStack.EMPTY));
    }
}
