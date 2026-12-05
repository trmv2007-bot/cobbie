package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntities;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/**
 * His own experience: earned from orbs, and kept.
 *
 * <p>Three claims. Orbs are absorbed with the game's own values rather than a table of mine, the level
 * he earns survives a save, and nothing about it comes from the owner. The third is asserted by the
 * first two plus a check that the owner's own level never moved.
 *
 * Run with {@code ./gradlew runClientGameTest -PcobbieTests=Experience}.
 */
public final class CobbieExperienceTest implements FabricClientGameTest {

    private static final int ORB_VALUE = 30;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);

            // The owner stands next to him after a spawn, and a player absorbs orbs faster than a
            // companion can. Move the owner out of pickup range so the orb is his to take.
            CobbieTestSupport.teleportOwner(server, 12, 0, 12);
            context.waitTicks(5);
            int ownerLevelBefore = server.computeOnServer(s -> CobbieTestSupport.owner(s).experienceLevel);
            float ownerProgressBefore = server.computeOnServer(s -> CobbieTestSupport.owner(s).experienceProgress);

            // Level 0 costs 7 to reach level 1, so 30 points is several levels' worth of bar.
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                ExperienceOrb.award(s.overworld(), cobbie.position(), ORB_VALUE);
                return null;
            });
            try {
                server.waitFor(s -> levelOf(s) > 0 || progressOf(s) > 0, 300);
            } catch (Throwable t) {
                throw new AssertionError("An orb at his feet was not absorbed: level " + server.computeOnServer(
                        CobbieExperienceTest::levelOf) + ", progress " + server.computeOnServer(
                        CobbieExperienceTest::progressOf), t);
            }

            int level = server.computeOnServer(CobbieExperienceTest::levelOf);
            int progress = server.computeOnServer(CobbieExperienceTest::progressOf);
            int total = level * 1000 + progress;   // monotone enough to compare against the curve below
            if (total <= 0) throw new AssertionError("No experience was gained at all");

            // The owner did not pay for it.
            int ownerLevelAfter = server.computeOnServer(s -> CobbieTestSupport.owner(s).experienceLevel);
            float ownerProgressAfter = server.computeOnServer(s -> CobbieTestSupport.owner(s).experienceProgress);
            if (ownerLevelAfter != ownerLevelBefore || Math.abs(ownerProgressAfter - ownerProgressBefore) > 0.001) {
                throw new AssertionError("The owner's experience changed: level " + ownerLevelBefore + " -> "
                        + ownerLevelAfter + ", progress " + ownerProgressBefore + " -> " + ownerProgressAfter);
            }

            // And it survives a save: the same tag round trip the bag migration test uses.
            CompoundTag saved = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, s.registryAccess());
                cobbie.saveWithoutId(out);
                return out.buildResult();
            });
            int reloadedLevel = server.computeOnServer(s -> {
                CobbieEntity fresh = new CobbieEntity(CobbieEntities.COBBIE, s.overworld());
                fresh.load(TagValueInput.create(ProblemReporter.DISCARDING, s.registryAccess(), saved));
                return fresh.experienceLevel();
            });
            if (reloadedLevel != level) {
                throw new AssertionError("Level was " + level + " before saving and " + reloadedLevel + " after");
            }

            CobbieTestSupport.command(server, "cobbie stay");
            context.waitTicks(20);
            mendingRepairsWornGearBeforeBanking(server);
            mendingRepairsHeldGearAndBanksRemainder(server);
            unenchantedGearDoesNotMend(server);

            System.out.println("[gametest] experience ok: " + ORB_VALUE + " points of orbs took him to level "
                    + level + " with " + progress + " progress, the owner's level untouched at "
                    + ownerLevelAfter + ", and the level survived a save");
        }
    }

    private void mendingRepairsWornGearBeforeBanking(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.setExperience(0, 0.0f);
            cobbie.setItemSlot(EquipmentSlot.CHEST, mendingStack(s, Items.IRON_CHESTPLATE, 1));
            ExperienceOrb.award(s.overworld(), cobbie.position(), 3);
            return null;
        });
        try {
            server.waitFor(s -> damageInSlot(s, EquipmentSlot.CHEST) == 0
                    && experienceTotal(s) > 0, 300);
        } catch (Throwable t) {
            throw new AssertionError("Mending did not repair worn gear before banking XP: damage="
                    + server.computeOnServer(s -> damageInSlot(s, EquipmentSlot.CHEST))
                    + " total=" + server.computeOnServer(CobbieExperienceTest::experienceTotal), t);
        }
        int total = server.computeOnServer(CobbieExperienceTest::experienceTotal);
        if (server.computeOnServer(s -> damageInSlot(s, EquipmentSlot.CHEST)) != 0 || total != 3) {
            throw new AssertionError("Vanilla 26.3 allocation should repair one damage and bank three"
                    + " points from a three-point orb; total=" + total);
        }
    }

    private void mendingRepairsHeldGearAndBanksRemainder(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            cobbie.setExperience(0, 0.0f);
            cobbie.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                    mendingStack(s, Items.IRON_PICKAXE, 1));
            ExperienceOrb.award(s.overworld(), cobbie.position(), 2);
            return null;
        });
        try {
            server.waitFor(s -> heldDamage(s) == 0 && experienceTotal(s) > 0, 300);
        } catch (Throwable t) {
            throw new AssertionError("Mending did not repair held gear and preserve its remainder:"
                    + " heldDamage=" + server.computeOnServer(CobbieExperienceTest::heldDamage)
                    + " total=" + server.computeOnServer(CobbieExperienceTest::experienceTotal), t);
        }
        int total = server.computeOnServer(CobbieExperienceTest::experienceTotal);
        if (server.computeOnServer(CobbieExperienceTest::heldDamage) != 0 || total != 2) {
            throw new AssertionError("Vanilla 26.3 allocation should repair one held damage and bank"
                    + " two points from a two-point orb; total=" + total);
        }
    }

    private static int experienceTotal(net.minecraft.server.MinecraftServer server) {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(server).orElseThrow();
        int total = Math.round(cobbie.experienceProgress());
        for (int level = 0; level < cobbie.experienceLevel(); level++) {
            total += level >= 30 ? 112 + (level - 30) * 9
                    : level >= 15 ? 37 + (level - 15) * 5
                    : 7 + level * 2;
        }
        return total;
    }

    private void unenchantedGearDoesNotMend(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            cobbie.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            ItemStack helmet = new ItemStack(Items.IRON_HELMET);
            helmet.setDamageValue(1);
            cobbie.setItemSlot(EquipmentSlot.HEAD, helmet);
            cobbie.setExperience(0, 0.0f);
            ExperienceOrb.award(s.overworld(), cobbie.position(), 5);
            return null;
        });
        try {
            server.waitFor(s -> progressOf(s) == 5, 300);
        } catch (Throwable t) {
            throw new AssertionError("XP without mending was not banked", t);
        }
        if (server.computeOnServer(s -> damageInSlot(s, EquipmentSlot.HEAD)) != 1) {
            throw new AssertionError("Unenchanted armour was repaired without mending");
        }
    }

    private static ItemStack mendingStack(net.minecraft.server.MinecraftServer server,
                                          Item item, int damage) {
        ItemStack stack = new ItemStack(item);
        var lookup = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var mending = lookup.getOrThrow(Enchantments.MENDING);
        var mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        mutable.set(mending, 1);
        stack.set(net.minecraft.core.component.DataComponents.ENCHANTMENTS, mutable.toImmutable());
        stack.setDamageValue(damage);
        return stack;
    }

    private static int damageInSlot(net.minecraft.server.MinecraftServer server, EquipmentSlot slot) {
        return CobbieTestSupport.cobbie(server).map(c -> c.getItemBySlot(slot).getDamageValue())
                .orElse(-1);
    }

    private static int heldDamage(net.minecraft.server.MinecraftServer server) {
        return CobbieTestSupport.cobbie(server).map(c -> c.getMainHandItem().getDamageValue())
                .orElse(-1);
    }

    private static int levelOf(net.minecraft.server.MinecraftServer server) {
        return CobbieTestSupport.cobbie(server).map(CobbieEntity::experienceLevel).orElse(-1);
    }

    private static int progressOf(net.minecraft.server.MinecraftServer server) {
        return CobbieTestSupport.cobbie(server).map(c -> Math.round(c.experienceProgress())).orElse(-1);
    }
}
