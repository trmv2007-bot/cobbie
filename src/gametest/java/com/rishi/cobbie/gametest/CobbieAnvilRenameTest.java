package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * "Call my sword Excalibur" — the name, the game's price, and the refusal when he cannot pay.
 *
 * <p>Three claims, and the price is not the test's own number: the owner's anvil is asked what the
 * same rename costs, by building him the real {@code AnvilMenu}, setting the same name and reading
 * {@code getCost()}. Cobbie's levels must fall by exactly that. The second claim is the read-back —
 * the name is read off the item he carries afterwards, not off the menu's offer. The third is the
 * refusal: a rename he cannot afford names the price, and a rename with no anvil is refused where it
 * is read, as one sentence and no plan.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=AnvilRename}.
 */
public final class CobbieAnvilRenameTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
             TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                     Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "crafting", true);

            BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            int ground = start.getY() - 1;
            BlockPos anvil = new BlockPos(start.getX() + 2, ground, start.getZ());
            BlockPos oracleAnvil = new BlockPos(start.getX() - 2, ground, start.getZ());
            placeAnvils(server, anvil, oracleAnvil);
            seed(server, 5);

            // What the game charges for this rename, asked of a real anvil holding the same two things.
            int price = server.computeOnServer(s -> {
                AnvilMenu menu = new AnvilMenu(0, CobbieTestSupport.owner(s).getInventory(),
                        ContainerLevelAccess.create(s.overworld(), oracleAnvil));
                menu.getSlot(0).set(new ItemStack(Items.DIAMOND_SWORD, 1));
                menu.setItemName("Excalibur");
                menu.createResult();
                int cost = menu.getCost();
                ItemStack offered = menu.getSlot(2).getItem();
                if (offered.isEmpty()) {
                    throw new AssertionError("Setup failed: the owner's own anvil will not rename a sword");
                }
                return cost;
            });
            if (price <= 0) throw new AssertionError("Setup failed: the anvil priced the rename at " + price);

            // 1. The rename happens, costs what the game charges, and the name is on the item afterwards.
            String refusal = rename(server, "diamond_sword", "Excalibur");
            if (refusal != null) throw new AssertionError("rename refused outright: " + refusal);
            CobbieTestSupport.awaitPlanSettled(server, 300);
            String report = lastReport(server);
            if (!report.contains("completed")) {
                throw new AssertionError("The rename was reported as a failure: " + report);
            }
            String named = server.computeOnServer(CobbieAnvilRenameTest::swordState);
            if (!named.startsWith("name=Excalibur")) {
                throw new AssertionError("He said it worked and the sword is not named: " + named);
            }
            int levels = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().experienceLevel());
            if (levels != 5 - price) {
                throw new AssertionError("The anvil charges " + price + " level(s) and his went 5 -> "
                        + levels + ". " + report);
            }

            // 2. Cannot pay: the cost is named, and nothing is spent.
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().setExperience(0, 0.0f);
                return null;
            });
            String second = rename(server, "diamond_sword", "Stormbringer");
            if (second != null) throw new AssertionError("The dry rename was refused before it ran: " + second);
            CobbieTestSupport.awaitPlanSettled(server, 300);
            String broke = lastReport(server);
            if (!broke.toLowerCase(java.util.Locale.ROOT).contains("level")) {
                throw new AssertionError("A rename he cannot afford did not name the cost: " + broke);
            }
            if (!broke.contains(String.valueOf(price))) {
                throw new AssertionError("The refusal did not name the price (" + price + "): " + broke);
            }
            String stillNamed = server.computeOnServer(CobbieAnvilRenameTest::swordState);
            if (!stillNamed.startsWith("name=Excalibur") || !stillNamed.contains("swords=1")) {
                throw new AssertionError("A refused rename changed his sword anyway: " + stillNamed);
            }
            int stillZero = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().experienceLevel());
            if (stillZero != 0) {
                throw new AssertionError("A refused rename charged " + stillZero + " level(s)");
            }

            // 3. No anvil: refused where it is read, in one sentence, and no plan is made.
            String planBefore = lastReport(server);
            // Both anvils, not just his: the owner's oracle anvil stands within the search radius, so
            // removing one left a perfectly good anvil in reach and the rename had somewhere to happen.
            server.computeOnServer(s -> {
                for (BlockPos pos : List.of(anvil, oracleAnvil)) {
                    CobbieTestSupport.command(s, "setblock " + pos.getX() + " " + pos.getY() + " "
                            + pos.getZ() + " minecraft:air");
                }
                return null;
            });
            String noAnvil = rename(server, "diamond_sword", "Umbra");
            if (noAnvil == null) {
                throw new AssertionError("A rename with no anvil was accepted as a plan");
            }
            if (!noAnvil.toLowerCase(java.util.Locale.ROOT).contains("anvil")) {
                throw new AssertionError("The refusal did not say an anvil is missing: " + noAnvil);
            }
            if (noAnvil.contains("\n")) {
                throw new AssertionError("The refusal was more than one sentence: " + noAnvil);
            }
            String planAfter = lastReport(server);
            if (!planBefore.equals(planAfter)) {
                throw new AssertionError("A refused rename still made a plan: " + planAfter);
            }
            String untouched = server.computeOnServer(CobbieAnvilRenameTest::swordState);
            if (!untouched.startsWith("name=Excalibur")) {
                throw new AssertionError("The refused rename changed the sword: " + untouched);
            }

            System.out.println("[gametest] anvil rename ok: charged " + price + " level(s) as the owner's"
                    + " own anvil does, name read back, a dry rename named the cost, no anvil was refused"
                    + " with no plan");
        }
    }

    private static void placeAnvils(TestServerContext server, BlockPos anvil, BlockPos oracleAnvil) {
        server.computeOnServer(s -> {
            CobbieTestSupport.command(s, "setblock " + anvil.getX() + " " + anvil.getY() + " "
                    + anvil.getZ() + " minecraft:anvil");
            CobbieTestSupport.command(s, "setblock " + oracleAnvil.getX() + " " + oracleAnvil.getY() + " "
                    + oracleAnvil.getZ() + " minecraft:anvil");
            return null;
        });
        boolean placed = server.computeOnServer(s ->
                s.overworld().getBlockState(anvil).getBlock() instanceof net.minecraft.world.level.block.AnvilBlock
                        && s.overworld().getBlockState(oracleAnvil).getBlock()
                                instanceof net.minecraft.world.level.block.AnvilBlock);
        if (!placed) throw new AssertionError("Setup failed: an anvil would not stand where it was put");
    }

    /** One clean diamond sword in his bag and the levels to spend. */
    private static void seed(TestServerContext server, int levels) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clearBag(cobbie);
            cobbie.addItem(new ItemStack(Items.DIAMOND_SWORD, 1));
            cobbie.setExperience(levels, 0.0f);
            return null;
        });
    }

    private static void clearBag(CobbieEntity cobbie) {
        for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
            cobbie.getInventoryContainer().setItem(i, ItemStack.EMPTY);
        }
        cobbie.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }

    private static String rename(TestServerContext server, String item, String name) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "call my " + item + " " + name,
                List.of(new ActionIntent(ActionVocabulary.RENAME, item, 0, 0, 0, name))));
    }

    /** The sword's name and how many he carries, read off the bag. */
    private static String swordState(MinecraftServer server) {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(server).orElseThrow();
        int swords = 0;
        String name = "none";
        for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
            ItemStack stack = cobbie.getInventoryContainer().getItem(i);
            if (stack.isEmpty() || !stack.is(Items.DIAMOND_SWORD)) continue;
            swords++;
            var custom = stack.get(DataComponents.CUSTOM_NAME);
            if (custom != null) name = custom.getString();
        }
        return "name=" + name + " swords=" + swords;
    }

    private static String lastReport(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::lastPlan).map(plan -> plan.report()).orElse("no plan"));
    }
}
