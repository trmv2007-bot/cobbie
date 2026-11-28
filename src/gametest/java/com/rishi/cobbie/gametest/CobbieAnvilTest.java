package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.survival.GearMaintenance;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;

import java.util.List;

/**
 * An enchanted book onto a sword, at a real anvil.
 *
 * <p>The first anvil capability, and the one an anvil is mostly for. Three claims: the enchantment
 * lands on the item, the anvil's own level charge is paid, and the book is spent. A level-short
 * attempt is refused without inventing a number it cannot read.
 *
 * Run with {@code ./gradlew runClientGameTest -PcobbieTests=Anvil}.
 */
public final class CobbieAnvilTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "crafting", true);

            BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            BlockPos anvil = new BlockPos(start.getX() + 2, start.getY() - 1, start.getZ());
            server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "setblock " + anvil.getX() + " " + anvil.getY() + " "
                        + anvil.getZ() + " minecraft:anvil");
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.addItem(new ItemStack(Items.IRON_SWORD, 1));
                cobbie.addItem(sharpnessBook(s, 1));
                cobbie.setExperience(6, 0.0f);
                return null;
            });
            if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:enchanted_book") != 1)) {
                throw new AssertionError("Setup failed: no enchanted book in his bag");
            }

            // 1. Level-short: refused, and the refusal says what it can without inventing a price.
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().setExperience(0, 0.0f);
                return null;
            });
            String refusal = anvil(server);
            if (refusal != null) throw new AssertionError("anvil refused outright: " + refusal);
            CobbieTestSupport.awaitPlanSettled(server, 200);
            if (!reportSays(server, "level")) {
                throw new AssertionError("A refused anvil use did not mention levels: " + lastReport(server));
            }

            // 2. Funded: the book goes on the sword.
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().setExperience(6, 0.0f);
                return null;
            });
            int levelBefore = server.computeOnServer(CobbieAnvilTest::level);
            String again = anvil(server);
            if (again != null) throw new AssertionError("anvil refused: " + again);
            CobbieTestSupport.awaitPlanSettled(server, 300);

            boolean enchanted = server.computeOnServer(CobbieAnvilTest::swordEnchanted);
            int levelAfter = server.computeOnServer(CobbieAnvilTest::level);
            int books = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:enchanted_book"));
            if (!enchanted) throw new AssertionError("The sword gained no enchantment. " + lastReport(server));
            if (books != 0) throw new AssertionError("The book was not spent: " + books + " left");
            if (levelAfter >= levelBefore) {
                throw new AssertionError("The anvil charged nothing: " + levelBefore + " -> " + levelAfter
                        + ". " + lastReport(server));
            }

            materialRepairMatchesVanillaMenu(server);
            wrongRepairMaterialIsRefusedWithoutSpendingIt(server);
            gearRefReadReturnsCurrentRealSlot(server);
            mainHandMaterialRepairUsesHeldStack(server);
            wornChestplateMaterialRepairUsesWornStack(server);
            materialRepairRestoresCachedFakePlayerState(server);

            System.out.println("[gametest] anvil ok: book applied, level " + levelBefore + " -> " + levelAfter
                    + ", book spent; a level-short attempt was refused");
        }
    }

    private void materialRepairMatchesVanillaMenu(TestServerContext server) {
        BlockPos anvil = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition()
                .offset(2, -1, 0));
        server.computeOnServer(s -> {
            CobbieTestSupport.command(s, "setblock " + anvil.getX() + " " + anvil.getY() + " "
                    + anvil.getZ() + " minecraft:anvil");
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.addItem(damagedSword());
            cobbie.addItem(new ItemStack(Items.DIAMOND, 3));
            cobbie.addItem(new ItemStack(Items.COBBLESTONE, 2));
            cobbie.setExperience(3, 0.25f);
            return null;
        });

        int[] oracle = server.computeOnServer(s -> {
            var menu = new AnvilMenu(0, CobbieTestSupport.owner(s).getInventory(),
                    ContainerLevelAccess.create(s.overworld(), anvil));
            menu.getSlot(0).set(damagedSword());
            menu.getSlot(1).set(new ItemStack(Items.DIAMOND));
            menu.createResult();
            ItemStack offered = menu.getSlot(2).getItem().copy();
            if (offered.isEmpty()) throw new AssertionError("Vanilla refused the material-repair oracle");
            return new int[] {offered.getDamageValue(), menu.getCost()};
        });

        String refusal = anvilMaterial(server, "diamond_sword", "material");
        if (refusal != null) throw new AssertionError("material anvil refused outright: " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 300);

        int damage = server.computeOnServer(s -> mostDamaged(s, Items.DIAMOND_SWORD));
        int diamonds = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:diamond"));
        int cobble = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:cobblestone"));
        int levelAfter = server.computeOnServer(CobbieAnvilTest::level);
        float progressAfter = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .experienceProgress());
        if (damage != oracle[0]) {
            throw new AssertionError("Material repair damage " + damage + " != vanilla menu "
                    + oracle[0] + ". " + lastReport(server));
        }
        if (diamonds != 2) throw new AssertionError("One diamond was not consumed exactly once: " + diamonds);
        if (cobble != 2) throw new AssertionError("Unrelated cobblestone changed: " + cobble);
        if (levelAfter != 3 - oracle[1] || Math.abs(progressAfter - 0.25f) > 0.001f) {
            throw new AssertionError("Anvil XP mismatch: level=" + levelAfter + " progress=" + progressAfter
                    + " vanillaCost=" + oracle[1]);
        }

        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.addItem(damagedSword());
            cobbie.setExperience(0, 0.0f);
            return null;
        });
        String shortRefusal = anvilMaterial(server, "diamond_sword", "material");
        if (shortRefusal != null) throw new AssertionError("level-short material anvil refused outright");
        CobbieTestSupport.awaitPlanSettled(server, 300);
        if (server.computeOnServer(s -> mostDamaged(s, Items.DIAMOND_SWORD)) != 100) {
            throw new AssertionError("A level-short repair changed the sword");
        }
        if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:diamond")) != 2) {
            throw new AssertionError("A level-short repair spent a diamond");
        }
        if (!reportSays(server, "level")) {
            throw new AssertionError("The level-short refusal did not explain XP: " + lastReport(server));
        }
    }

    private void wrongRepairMaterialIsRefusedWithoutSpendingIt(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ItemStack pickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
            pickaxe.setDamageValue(100);
            cobbie.addItem(pickaxe);
            cobbie.addItem(new ItemStack(Items.COBBLESTONE, 1));
            cobbie.setExperience(5, 0.0f);
            return null;
        });
        int cobbleBefore = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:cobblestone"));
        String refusal = anvilMaterial(server, "diamond_pickaxe", "material:cobblestone");
        if (refusal != null) throw new AssertionError("wrong-material anvil refused outright");
        CobbieTestSupport.awaitPlanSettled(server, 300);
        if (server.computeOnServer(s -> mostDamaged(s, Items.DIAMOND_PICKAXE)) != 100) {
            throw new AssertionError("Wrong material repaired the pickaxe");
        }
        if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:cobblestone")) != cobbleBefore) {
            throw new AssertionError("Wrong material was consumed");
        }
        if (server.computeOnServer(CobbieAnvilTest::level) != 5) {
            throw new AssertionError("Wrong material spent XP");
        }
        if (!reportSays(server, "not a repair material")) {
            throw new AssertionError("Wrong-material refusal was not explicit: " + lastReport(server));
        }
    }

    private void gearRefReadReturnsCurrentRealSlot(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ItemStack oldHand = cobbie.getMainHandItem().copy();
            ItemStack oldChest = cobbie.getItemBySlot(EquipmentSlot.CHEST).copy();
            ItemStack oldBag = cobbie.getInventoryContainer().getItem(0).copy();
            try {
                cobbie.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.ARROW));
                ItemStack held = cobbie.getMainHandItem();
                var heldRef = new GearMaintenance.GearRef(new ItemStack(Items.STICK), -1,
                        EquipmentSlot.MAINHAND);
                assertReadsActualSlot(heldRef, cobbie, held, "main hand");

                cobbie.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
                assertReadsActualSlot(heldRef, cobbie, cobbie.getMainHandItem(), "replaced main hand");

                cobbie.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                ItemStack worn = cobbie.getItemBySlot(EquipmentSlot.CHEST);
                var wornRef = new GearMaintenance.GearRef(new ItemStack(Items.GOLDEN_CHESTPLATE), -1,
                        EquipmentSlot.CHEST);
                assertReadsActualSlot(wornRef, cobbie, worn, "chest slot");

                cobbie.getInventoryContainer().setItem(0, new ItemStack(Items.EMERALD));
                ItemStack bag = cobbie.getInventoryContainer().getItem(0);
                var bagRef = new GearMaintenance.GearRef(new ItemStack(Items.DIAMOND), 0, null);
                assertReadsActualSlot(bagRef, cobbie, bag, "bag slot");
            } finally {
                cobbie.setItemInHand(InteractionHand.MAIN_HAND, oldHand);
                cobbie.setItemSlot(EquipmentSlot.CHEST, oldChest);
                cobbie.getInventoryContainer().setItem(0, oldBag);
            }
            return null;
        });
    }

    private void mainHandMaterialRepairUsesHeldStack(TestServerContext server) {
        BlockPos anvil = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition()
                .offset(2, -1, 0));
        ItemStack heldGear = damaged(Items.NETHERITE_PICKAXE, 100);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.setItemInHand(InteractionHand.MAIN_HAND, heldGear.copy());
            cobbie.addItem(new ItemStack(Items.NETHERITE_INGOT, 2));
            cobbie.setExperience(4, 0.25f);
            return null;
        });
        int[] oracle = materialRepairOracle(server, anvil, heldGear, new ItemStack(Items.NETHERITE_INGOT));

        String refusal = anvilMaterial(server, "netherite_pickaxe", "material:netherite_ingot");
        if (refusal != null) throw new AssertionError("main-hand material anvil refused outright: " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 300);

        int[] observed = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ItemStack held = cobbie.getMainHandItem();
            if (!held.is(Items.NETHERITE_PICKAXE)) {
                throw new AssertionError("The repaired pickaxe left the main hand");
            }
            return new int[] {held.getDamageValue(), cobbie.countItem("minecraft:netherite_ingot"),
                    bagCount(s, Items.NETHERITE_PICKAXE), CobbieAnvilTest.level(s)};
        });
        float progress = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .experienceProgress());
        if (observed[0] != oracle[0]) {
            throw new AssertionError("Main-hand repair damage " + observed[0] + " != vanilla menu "
                    + oracle[0] + ". " + lastReport(server));
        }
        if (observed[1] != 1) {
            throw new AssertionError("Main-hand repair did not consume exactly one netherite ingot");
        }
        if (observed[2] != 0) throw new AssertionError("Main-hand repair put the pickaxe in the bag");
        if (observed[3] != 4 - oracle[1] || Math.abs(progress - 0.25f) > 0.001f) {
            throw new AssertionError("Main-hand repair XP mismatch: level=" + observed[3]
                    + " progress=" + progress + " vanillaCost=" + oracle[1]);
        }
    }

    private void wornChestplateMaterialRepairUsesWornStack(TestServerContext server) {
        BlockPos anvil = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition()
                .offset(2, -1, 0));
        ItemStack chestplate = damaged(Items.IRON_CHESTPLATE, 80);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.setItemSlot(EquipmentSlot.CHEST, chestplate.copy());
            cobbie.addItem(new ItemStack(Items.IRON_INGOT, 2));
            cobbie.setExperience(4, 0.25f);
            return null;
        });
        int[] oracle = materialRepairOracle(server, anvil, chestplate, new ItemStack(Items.IRON_INGOT));

        String refusal = anvilMaterial(server, "iron_chestplate", "material:iron_ingot");
        if (refusal != null) throw new AssertionError("worn material anvil refused outright: " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 300);

        int[] observed = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ItemStack worn = cobbie.getItemBySlot(EquipmentSlot.CHEST);
            if (!worn.is(Items.IRON_CHESTPLATE)) throw new AssertionError("The repaired chestplate left the chest slot");
            return new int[] {worn.getDamageValue(), cobbie.countItem("minecraft:iron_ingot"),
                    bagCount(s, Items.IRON_CHESTPLATE), CobbieAnvilTest.level(s)};
        });
        float progress = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .experienceProgress());
        if (observed[0] != oracle[0]) {
            throw new AssertionError("Worn repair damage " + observed[0] + " != vanilla menu "
                    + oracle[0] + ". " + lastReport(server));
        }
        if (observed[1] != 1) throw new AssertionError("Worn repair did not consume exactly one iron ingot");
        if (observed[2] != 0) throw new AssertionError("Worn repair put the chestplate in the bag");
        if (observed[3] != 4 - oracle[1] || Math.abs(progress - 0.25f) > 0.001f) {
            throw new AssertionError("Worn repair XP mismatch: level=" + observed[3]
                    + " progress=" + progress + " vanillaCost=" + oracle[1]);
        }
    }

    private void materialRepairRestoresCachedFakePlayerState(TestServerContext server) {
        int actorIdentity = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.addItem(damaged(Items.STONE_PICKAXE, 80));
            cobbie.addItem(new ItemStack(Items.COBBLESTONE, 2));
            cobbie.setExperience(3, 0.4f);
            FakePlayer actor = FakeActor.actorFor(s.overworld());
            primeFakePlayer(actor);
            return System.identityHashCode(actor);
        });
        int cobbleBefore = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:cobblestone"));

        String refusal = anvilMaterial(server, "stone_pickaxe", "material:cobblestone");
        if (refusal != null) throw new AssertionError("FakePlayer-state material anvil refused outright: " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 300);
        server.computeOnServer(s -> {
            assertFakePlayerStateRestored(FakeActor.actorFor(s.overworld()), actorIdentity);
            return null;
        });
        if (server.computeOnServer(s -> mostDamaged(s, Items.STONE_PICKAXE)) >= 80) {
            throw new AssertionError("The FakePlayer-state repair did not repair the pickaxe. " + lastReport(server));
        }
        int cobbleAfter = cobbleBefore - 1;
        if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:cobblestone")) != cobbleAfter) {
            throw new AssertionError("The FakePlayer-state repair did not consume exactly one cobblestone");
        }

        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.addItem(damaged(Items.STONE_PICKAXE, 80));
            cobbie.setExperience(0, 0.0f);
            primeFakePlayer(FakeActor.actorFor(s.overworld()));
            return null;
        });
        String shortRefusal = anvilMaterial(server, "stone_pickaxe", "material:cobblestone");
        if (shortRefusal != null) throw new AssertionError("level-short FakePlayer-state anvil refused outright");
        CobbieTestSupport.awaitPlanSettled(server, 300);
        server.computeOnServer(s -> {
            assertFakePlayerStateRestored(FakeActor.actorFor(s.overworld()), actorIdentity);
            return null;
        });
        if (server.computeOnServer(s -> mostDamaged(s, Items.STONE_PICKAXE)) != 80) {
            throw new AssertionError("The level-short FakePlayer-state repair changed the pickaxe");
        }
        if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:cobblestone")) != cobbleAfter) {
            throw new AssertionError("The level-short FakePlayer-state repair spent cobblestone");
        }
        if (!reportSays(server, "level")) {
            throw new AssertionError("The level-short FakePlayer-state refusal did not explain XP: "
                    + lastReport(server));
        }
    }

    private static void assertReadsActualSlot(GearMaintenance.GearRef ref, CobbieEntity body,
                                               ItemStack actual, String where) {
        if (ref.read(body) != actual) {
            throw new AssertionError("GearRef.read returned a stale stack for the " + where);
        }
    }

    private static int[] materialRepairOracle(TestServerContext server, BlockPos anvil,
                                               ItemStack gear, ItemStack material) {
        return server.computeOnServer(s -> {
            var menu = new AnvilMenu(0, CobbieTestSupport.owner(s).getInventory(),
                    ContainerLevelAccess.create(s.overworld(), anvil));
            menu.getSlot(0).set(gear.copyWithCount(1));
            menu.getSlot(1).set(material.copyWithCount(1));
            menu.createResult();
            ItemStack offered = menu.getSlot(2).getItem().copy();
            if (offered.isEmpty()) throw new AssertionError("Vanilla refused the material-repair oracle");
            return new int[] {offered.getDamageValue(), menu.getCost()};
        });
    }

    private static int bagCount(MinecraftServer server, Item item) {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(server).orElseThrow();
        int count = 0;
        for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
            ItemStack stack = cobbie.getInventoryContainer().getItem(i);
            if (!stack.isEmpty() && stack.is(item)) count += stack.getCount();
        }
        return count;
    }

    private static void primeFakePlayer(FakePlayer actor) {
        actor.getAbilities().instabuild = true;
        actor.experienceLevel = 17;
        actor.experienceProgress = 0.6f;
        actor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
    }

    private static void assertFakePlayerStateRestored(FakePlayer actor, int expectedIdentity) {
        if (System.identityHashCode(actor) != expectedIdentity) {
            throw new AssertionError("Material repair replaced the cached FakePlayer");
        }
        if (actor.experienceLevel != 17 || Math.abs(actor.experienceProgress - 0.6f) > 0.001f) {
            throw new AssertionError("Material repair leaked FakePlayer XP: level=" + actor.experienceLevel
                    + " progress=" + actor.experienceProgress);
        }
        if (!actor.getAbilities().instabuild) {
            throw new AssertionError("Material repair left FakePlayer instabuild disabled");
        }
        if (!actor.getItemInHand(InteractionHand.MAIN_HAND).isEmpty()) {
            throw new AssertionError("Material repair left an item in FakePlayer's hand");
        }
    }

    private static ItemStack damagedSword() {
        return damaged(Items.DIAMOND_SWORD, 100);
    }

    private static ItemStack damaged(Item item, int damage) {
        ItemStack stack = new ItemStack(item);
        stack.setDamageValue(damage);
        return stack;
    }

    private static String anvilMaterial(TestServerContext server, String target, String mode) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "repair my gear with material",
                List.of(new ActionIntent(ActionVocabulary.ANVIL, target, 0, 0, 0, mode))));
    }

    private static int mostDamaged(net.minecraft.server.MinecraftServer server,
                               net.minecraft.world.item.Item item) {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(server).orElseThrow();
        int worst = -1;
        for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
            ItemStack stack = cobbie.getInventoryContainer().getItem(i);
            if (!stack.isEmpty() && stack.is(item)) worst = Math.max(worst, stack.getDamageValue());
        }
        ItemStack hand = cobbie.getMainHandItem();
        if (!hand.isEmpty() && hand.is(item)) worst = Math.max(worst, hand.getDamageValue());
        return worst;
    }

    /**
     * A sharpness book, built through the enchantment API.
     *
     * <p>Not with {@code /enchant}: on a held book that command leaves an *empty* stored-enchantment map,
     * which the anvil then refuses — and a presence-only assertion on the component passes anyway. The
     * oracle that proved this was a real player at the same anvil getting no result from that book and
     * one from this one.
     */
    private static ItemStack sharpnessBook(MinecraftServer server, int level) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        var lookup = server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        var sharpness = lookup.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS);
        var mutable = new net.minecraft.world.item.enchantment.ItemEnchantments.Mutable(
                net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY);
        mutable.set(sharpness, level);
        book.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
        var stored = book.get(DataComponents.STORED_ENCHANTMENTS);
        if (stored == null || stored.isEmpty()) {
            throw new AssertionError("Setup failed: the book carries no enchantment");
        }
        return book;
    }

    private static String anvil(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "put the book on my sword",
                List.of(new ActionIntent(ActionVocabulary.ANVIL, "iron_sword", 0, 0, 0, ""))));
    }

    private static int level(MinecraftServer server) {
        return CobbieTestSupport.cobbie(server).map(CobbieEntity::experienceLevel).orElse(-1);
    }

    private static boolean swordEnchanted(MinecraftServer server) {
        var cobbie = CobbieTestSupport.cobbie(server).orElse(null);
        if (cobbie == null) return false;
        for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
            ItemStack stack = cobbie.getInventoryContainer().getItem(i);
            if (stack.isEmpty() || !stack.is(Items.IRON_SWORD)) continue;
            if (stack.get(DataComponents.ENCHANTMENTS) != null) return true;
        }
        return false;
    }

    private static boolean reportSays(TestServerContext server, String text) {
        return lastReport(server).toLowerCase(java.util.Locale.ROOT)
                .contains(text.toLowerCase(java.util.Locale.ROOT));
    }

    private static String lastReport(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::lastPlan).map(plan -> plan.report()).orElse("no plan"));
    }
}
