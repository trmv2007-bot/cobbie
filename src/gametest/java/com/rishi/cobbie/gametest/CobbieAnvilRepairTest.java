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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * The anvil's two repairs, both measured by doing the same thing to the owner.
 *
 * <p>A repair is a number the game computes — how much durability a unit of material puts back, how
 * much a second tool adds, what the whole job costs — and none of it is written down in the mod. So
 * the oracle here is a real {@code AnvilMenu} over a second anvil, given the same two stacks, with
 * the result slot clicked the way a player clicks it: the durability he ends up with, the material
 * that disappears and the levels the anvil asks for are all read off that run.
 *
 * <p>Both forms a player has are covered: an iron ingot on a damaged iron pickaxe, and two damaged
 * swords welded into one. Then the ending that matters most — a repair he cannot afford is refused
 * with the price in the sentence, and the tool and the material are exactly where they were.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=AnvilRepair}.
 */
public final class CobbieAnvilRepairTest implements FabricClientGameTest {

    /** What the game did, from the owner's own anvil: the price, the durability, and what it ate. */
    private record Oracle(int cost, int damage, int consumed, boolean made) {}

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

            // 1. Material repair: an iron ingot on a damaged iron pickaxe.
            ItemStack pick = new ItemStack(Items.IRON_PICKAXE, 1);
            pick.setDamageValue(200);
            ItemStack ingots = new ItemStack(Items.IRON_INGOT, 4);
            Oracle byMaterial = oracle(server, anvil, oracleAnvil, pick, ingots);
            if (!byMaterial.made()) {
                throw new AssertionError("Setup failed: the owner's own anvil mends an iron pickaxe with"
                        + " iron ingots, and this one produced nothing");
            }
            seed(server, 10, List.of(pick.copy(), ingots.copy()));
            String refusal = mend(server, "iron_pickaxe");
            if (refusal != null) throw new AssertionError("repair refused outright: " + refusal);
            CobbieTestSupport.awaitPlanSettled(server, 300);
            String report = lastReport(server);
            if (!report.contains("completed")) {
                throw new AssertionError("The material repair was reported as a failure: " + report);
            }
            String afterMaterial = itemState(server, Items.IRON_PICKAXE);
            if (!afterMaterial.contains("damage=" + byMaterial.damage())) {
                throw new AssertionError("An iron ingot on an iron pickaxe leaves " + byMaterial.damage()
                        + " damage at the owner's anvil and he came out with " + afterMaterial + ". " + report);
            }
            int ingotsLeft = server.computeOnServer(s -> countItem(s, Items.IRON_INGOT));
            if (ingotsLeft != 4 - byMaterial.consumed()) {
                throw new AssertionError("The owner's anvil eats " + byMaterial.consumed() + " ingot(s) and he"
                        + " has " + ingotsLeft + " of 4 left");
            }
            int levelsAfter = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().experienceLevel());
            if (levelsAfter != 10 - byMaterial.cost()) {
                throw new AssertionError("The anvil prices the job at " + byMaterial.cost() + " level(s) and his"
                        + " went 10 -> " + levelsAfter);
            }

            // 2. Tool on tool: two damaged swords into one.
            ItemStack firstSword = new ItemStack(Items.IRON_SWORD, 1);
            firstSword.setDamageValue(100);
            ItemStack secondSword = new ItemStack(Items.IRON_SWORD, 1);
            secondSword.setDamageValue(100);
            Oracle byTool = oracle(server, anvil, oracleAnvil, firstSword, secondSword);
            if (!byTool.made()) {
                throw new AssertionError("Setup failed: the owner's own anvil welds two damaged swords");
            }
            seed(server, 10, List.of(firstSword.copy(), secondSword.copy()));
            String weldRefusal = mend(server, "iron_sword");
            if (weldRefusal != null) throw new AssertionError("tool-on-tool repair refused: " + weldRefusal);
            CobbieTestSupport.awaitPlanSettled(server, 300);
            String weldReport = lastReport(server);
            if (!weldReport.contains("completed")) {
                throw new AssertionError("The tool-on-tool repair was reported as a failure: " + weldReport);
            }
            String swords = itemState(server, Items.IRON_SWORD);
            if (!swords.contains("count=1")) {
                throw new AssertionError("Two damaged swords should weld into one and he carries " + swords);
            }
            if (!swords.contains("damage=" + byTool.damage())) {
                throw new AssertionError("The owner's anvil leaves " + byTool.damage() + " damage on the welded"
                        + " sword and his reads " + swords + ". " + weldReport);
            }
            int weldLevels = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().experienceLevel());
            if (weldLevels != 10 - byTool.cost()) {
                throw new AssertionError("The weld is priced at " + byTool.cost() + " level(s) and his went"
                        + " 10 -> " + weldLevels);
            }

            // 3. Cannot pay: the price is named, and nothing is spent or moved.
            ItemStack poorPick = new ItemStack(Items.IRON_PICKAXE, 1);
            poorPick.setDamageValue(200);
            int oneIngotPrice = oracle(server, anvil, oracleAnvil, poorPick, new ItemStack(Items.IRON_INGOT, 1)).cost();
            seed(server, 0, List.of(poorPick.copy(), new ItemStack(Items.IRON_INGOT, 1)));
            String broke = mend(server, "iron_pickaxe");
            if (broke != null) throw new AssertionError("The dry repair was refused before it ran: " + broke);
            CobbieTestSupport.awaitPlanSettled(server, 300);
            String dry = lastReport(server);
            String lower = dry.toLowerCase(java.util.Locale.ROOT);
            if (!lower.contains("level") || !dry.contains(String.valueOf(oneIngotPrice))) {
                throw new AssertionError("A repair he cannot afford did not name the " + oneIngotPrice
                        + " level(s) it costs: " + dry);
            }
            String untouched = itemState(server, Items.IRON_PICKAXE);
            if (!untouched.contains("damage=200")) {
                throw new AssertionError("A refused repair changed the pickaxe: " + untouched);
            }
            int keptIngots = server.computeOnServer(s -> countItem(s, Items.IRON_INGOT));
            if (keptIngots != 1) {
                throw new AssertionError("A refused repair ate the material: " + keptIngots + " ingot(s) left");
            }
            int dryLevels = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().experienceLevel());
            if (dryLevels != 0) {
                throw new AssertionError("A refused repair charged " + dryLevels + " level(s)");
            }

            System.out.println("[gametest] anvil repair ok: material " + byMaterial.damage() + " damage for "
                    + byMaterial.cost() + " level(s) and " + byMaterial.consumed() + " ingot(s), weld "
                    + byTool.damage() + " for " + byTool.cost() + " level(s), a dry repair named the "
                    + oneIngotPrice + "-level price");
        }
    }

    /**
     * The same job done to the owner: a real anvil menu, the same two stacks, the result clicked.
     *
     * <p>The anvil is replaced before every run because taking a result damages it — 12% of the time
     * the block chips, and three chips remove it, which would make the second oracle fail for a
     * reason that has nothing to do with the thing being measured.
     */
    private static Oracle oracle(TestServerContext server, BlockPos subject, BlockPos oracleAnvil,
                                 ItemStack item, ItemStack addition) {
        return server.computeOnServer(s -> {
            CobbieTestSupport.command(s, "setblock " + oracleAnvil.getX() + " " + oracleAnvil.getY() + " "
                    + oracleAnvil.getZ() + " minecraft:anvil");
            ServerPlayer owner = CobbieTestSupport.owner(s);
            AnvilMenu menu = new AnvilMenu(0, owner.getInventory(),
                    ContainerLevelAccess.create(s.overworld(), oracleAnvil));
            menu.getSlot(0).set(item.copyWithCount(1));
            menu.getSlot(1).set(addition.copy());
            menu.createResult();
            int cost = menu.getCost();
            ItemStack offered = menu.getSlot(2).getItem().copy();
            if (offered.isEmpty()) return new Oracle(cost, -1, 0, false);
            menu.clicked(2, 0, ContainerInput.PICKUP, owner);
            ItemStack taken = menu.getCarried().copy();
            menu.setCarried(ItemStack.EMPTY);
            int left = menu.getSlot(1).getItem().isEmpty() ? 0 : menu.getSlot(1).getItem().getCount();
            menu.getSlot(0).set(ItemStack.EMPTY);
            menu.getSlot(1).set(ItemStack.EMPTY);
            return new Oracle(cost, taken.isEmpty() ? offered.getDamageValue() : taken.getDamageValue(),
                    addition.getCount() - left, true);
        });
    }

    /** A clean bag with exactly the stacks named, and the levels to spend. */
    private static void seed(TestServerContext server, int levels, List<ItemStack> stacks) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
                cobbie.getInventoryContainer().setItem(i, ItemStack.EMPTY);
            }
            cobbie.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            for (ItemStack stack : stacks) cobbie.addItem(stack.copy());
            cobbie.setExperience(levels, 0.0f);
            return null;
        });
    }

    private static String mend(TestServerContext server, String item) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "mend my " + item,
                List.of(new ActionIntent(ActionVocabulary.ANVIL, item, 0, 0, 0, "repair"))));
    }

    /** How many of that item he carries and how damaged the first one is, read off the bag. */
    private static String itemState(TestServerContext server, net.minecraft.world.item.Item item) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            int count = 0;
            int damage = -1;
            for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
                ItemStack stack = cobbie.getInventoryContainer().getItem(i);
                if (stack.isEmpty() || !stack.is(item)) continue;
                count += stack.getCount();
                if (damage < 0) damage = stack.getDamageValue();
            }
            return "count=" + count + " damage=" + damage;
        });
    }

    private static int countItem(MinecraftServer server, net.minecraft.world.item.Item item) {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(server).orElseThrow();
        int count = 0;
        for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
            ItemStack stack = cobbie.getInventoryContainer().getItem(i);
            if (!stack.isEmpty() && stack.is(item)) count += stack.getCount();
        }
        return count;
    }

    private static String lastReport(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::lastPlan).map(plan -> plan.report()).orElse("no plan"));
    }
}
