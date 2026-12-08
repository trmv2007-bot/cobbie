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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * The shift-click, measured against the owner's own.
 *
 * <p>A player's shift-click is one call — {@code AbstractContainerMenu.clicked(slot, QUICK_MOVE)} —
 * and what it leaves behind is a layout: which chest slot each stack reached, and where each stack
 * went in the bag. Anything less than comparing the whole layout proves only that something moved.
 *
 * <p>So every case here builds two identical stations and two identical inventories. The owner
 * shift-clicks one, Cobbie asks for the same job at the other, and the two containers must hold the
 * same thing slot for slot. The units are the game's, not the test's: the owner goes through the
 * real {@code ChestMenu}/{@code FurnaceMenu} that the server would give him, and the only thing the
 * test fixes is where he stands.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=ShiftClick}.
 */
public final class CobbieShiftClickTest implements FabricClientGameTest {

    /**
     * Two partial stacks of one item, so the chest layout says whether they were merged or not.
     *
     * <p>Built inside the test and never in a static field: this class is loaded when the game starts,
     * and an {@code ItemStack} built before the item registry's components are bound throws
     * "Components not bound yet" — which takes the whole entrypoint down before a single class runs.
     */
    private static List<ItemStack> load() {
        return List.of(
                new ItemStack(Items.COBBLESTONE, 20),
                new ItemStack(Items.OAK_LOG, 12),
                new ItemStack(Items.TORCH, 5),
                new ItemStack(Items.COBBLESTONE, 4),
                new ItemStack(Items.APPLE, 3));
    }

    /** What a furnace has to be offered to say anything: fuel, an ore, and two things it refuses. */
    private static List<ItemStack> furnaceLoad() {
        return List.of(
                new ItemStack(Items.COAL, 8),
                new ItemStack(Items.RAW_IRON, 5),
                new ItemStack(Items.COBBLESTONE, 3),
                new ItemStack(Items.IRON_INGOT, 2));
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
             TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                     Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "containers", true);

            BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            int ground = start.getY() - 1;
            BlockPos subjectChest = new BlockPos(start.getX() + 3, ground, start.getZ() + 2);
            BlockPos oracleChest = new BlockPos(start.getX() + 3, ground, start.getZ() - 2);
            BlockPos subjectFurnace = new BlockPos(start.getX() - 3, ground, start.getZ() + 2);
            BlockPos oracleFurnace = new BlockPos(start.getX() - 3, ground, start.getZ() - 2);
            server.computeOnServer(s -> {
                for (BlockPos pos : List.of(subjectChest, oracleChest)) {
                    CobbieTestSupport.command(s, "setblock " + pos.getX() + " " + pos.getY() + " "
                            + pos.getZ() + " minecraft:chest");
                }
                for (BlockPos pos : List.of(subjectFurnace, oracleFurnace)) {
                    CobbieTestSupport.command(s, "setblock " + pos.getX() + " " + pos.getY() + " "
                            + pos.getZ() + " minecraft:furnace");
                }
                return null;
            });
            boolean built = server.computeOnServer(s -> s.overworld().getBlockEntity(subjectChest) instanceof Container
                    && s.overworld().getBlockEntity(oracleChest) instanceof Container
                    && s.overworld().getBlockEntity(subjectFurnace) instanceof Container
                    && s.overworld().getBlockEntity(oracleFurnace) instanceof Container);
            if (!built) throw new AssertionError("Setup failed: a chest or furnace has no block entity");

            // 1. A chest, both directions. The owner shift-clicks 36 slots, one click each.
            seed(server, load());
            ownerShift(server, oracleChest, false);
            String refusal = put(server, subjectChest, "");
            if (refusal != null) throw new AssertionError("put refused outright: " + refusal);
            CobbieTestSupport.awaitPlanSettled(server, 200);
            compare(server, "a chest of shift-clicked stacks", oracleChest, subjectChest);
            if (!bag(server).equals(emptyBag())) {
                throw new AssertionError("He still carries something after storing everything: " + bag(server));
            }

            seed(server, load());
            fillChest(server, oracleChest, load());
            fillChest(server, subjectChest, load());
            ownerShift(server, oracleChest, true);
            String takeRefusal = take(server, subjectChest, "");
            if (takeRefusal != null) throw new AssertionError("take refused outright: " + takeRefusal);
            CobbieTestSupport.awaitPlanSettled(server, 200);
            compare(server, "a chest emptied by shift-click", oracleChest, subjectChest);
            String hisBag = bag(server);
            String theOwnerBag = server.computeOnServer(s -> bagOf(CobbieTestSupport.owner(s).getInventory()));
            if (!hisBag.equals(theOwnerBag)) {
                throw new AssertionError("A take left him holding a different bag from the owner's own"
                        + " shift-click. his: " + hisBag + " the owner's: " + theOwnerBag);
            }

            // 2. A furnace: the direction the menu chooses, which is the point of using the menu at all.
            seed(server, furnaceLoad());
            ownerShift(server, oracleFurnace, false);
            String furnaceRefusal = put(server, subjectFurnace, "");
            if (furnaceRefusal != null) throw new AssertionError("put at a furnace refused: " + furnaceRefusal);
            CobbieTestSupport.awaitPlanSettled(server, 200);
            compare(server, "a furnace offered fuel and ore", oracleFurnace, subjectFurnace);
            String furnace = contents(server, subjectFurnace);
            if (!furnace.contains("0=minecraft:raw_iron")) {
                throw new AssertionError("The ore did not reach the input slot: " + furnace
                        + " (the owner's: " + contents(server, oracleFurnace) + ")");
            }
            if (!furnace.contains("1=minecraft:coal")) {
                throw new AssertionError("The coal did not reach the fuel slot: " + furnace
                        + " (the owner's: " + contents(server, oracleFurnace) + ")");
            }

            // 3. A stack in the part of his bag no menu addresses still reaches the chest, because it is
            //    brought into view first. This is the one case a player has no equivalent for.
            seed(server, List.of());
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.getInventoryContainer().setItem(44, new ItemStack(Items.COBBLESTONE, 7));
                return null;
            });
            String packRefusal = put(server, subjectChest, "cobblestone");
            if (packRefusal != null) throw new AssertionError("put from the pack refused: " + packRefusal);
            CobbieTestSupport.awaitPlanSettled(server, 200);
            int inChest = server.computeOnServer(s -> countIn(s.overworld(), subjectChest, Items.COBBLESTONE));
            if (inChest != 7) {
                throw new AssertionError("A stack in his forty-fifth slot did not reach the chest: it holds "
                        + inChest + ", his bag reads " + bag(server));
            }

            System.out.println("[gametest] shift-click ok: chest layout, bag layout and furnace"
                    + " directions match the owner's own, and a pack slot still reaches the chest");
        }
    }

    // ---- the two sides of the comparison ----

    /**
     * The owner's own shift-click, through the menu the server would give him.
     *
     * <p>{@code clicked(..., QUICK_MOVE)} is what the server runs when his client reports a shift-click:
     * it checks {@code mayPickup}, calls {@code quickMoveStack} and writes the result into the slots.
     * The menu is built with his real inventory, so nothing here is a stand-in for a player.
     */
    private static void ownerShift(TestServerContext server, BlockPos pos, boolean outOfStation) {
        server.computeOnServer(s -> {
            ServerPlayer owner = CobbieTestSupport.owner(s);
            Container container = (Container) s.overworld().getBlockEntity(pos);
            boolean furnace = container instanceof net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
            var menu = furnace
                    ? new FurnaceMenu(0, owner.getInventory(), container, new SimpleContainerData(4))
                    : new ChestMenu(MenuType.GENERIC_9x3, 0, owner.getInventory(), container, 3);
            int stationSlots = furnace ? 3 : 27;
            int playerBase = stationSlots;
            try {
                if (outOfStation) {
                    int usable = furnace ? 1 : stationSlots;
                    for (int i = 0; i < usable; i++) {
                        menu.clicked(furnace ? 2 : i, 0, ContainerInput.QUICK_MOVE, owner);
                    }
                } else {
                    for (int i = 0; i < 36; i++) {
                        menu.clicked(playerBase + i, 0, ContainerInput.QUICK_MOVE, owner);
                    }
                }
            } finally {
                menu.removed(owner);
            }
            return null;
        });
    }

    private static String put(TestServerContext server, BlockPos pos, String what) {
        return offer(server, ActionVocabulary.PUT, what, pos, "");
    }

    private static String take(TestServerContext server, BlockPos pos, String what) {
        return offer(server, ActionVocabulary.TAKE, what, pos, "");
    }

    private static String offer(TestServerContext server, String verb, String what, BlockPos pos, String data) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                verb + " " + (what.isBlank() ? "everything" : what),
                List.of(new ActionIntent(verb, what, pos.getX(), pos.getY(), pos.getZ(), data))));
    }

    // ---- identical starting points ----

    /**
     * The same stacks in the same slots on both sides: the owner's real inventory and Cobbie's bag.
     *
     * <p>Both are emptied first, including the hand, so a layout that happens to match because both
     * were already empty cannot pass.
     */
    private static void seed(TestServerContext server, List<ItemStack> stacks) {
        server.computeOnServer(s -> {
            ServerPlayer owner = CobbieTestSupport.owner(s);
            owner.getInventory().clearContent();
            owner.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Container bag = cobbie.getInventoryContainer();
            for (int i = 0; i < bag.getContainerSize(); i++) bag.setItem(i, ItemStack.EMPTY);
            cobbie.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            for (int i = 0; i < stacks.size(); i++) {
                owner.getInventory().setItem(i, stacks.get(i).copy());
                bag.setItem(i, stacks.get(i).copy());
            }
            return null;
        });
    }

    private static void fillChest(TestServerContext server, BlockPos pos, List<ItemStack> stacks) {
        server.computeOnServer(s -> {
            Container container = (Container) s.overworld().getBlockEntity(pos);
            for (int i = 0; i < container.getContainerSize(); i++) container.setItem(i, ItemStack.EMPTY);
            for (int i = 0; i < stacks.size(); i++) container.setItem(i, stacks.get(i).copy());
            return null;
        });
    }

    // ---- reading the world back ----

    private static void compare(TestServerContext server, String what, BlockPos oracle, BlockPos subject) {
        String theirs = contents(server, oracle);
        String his = contents(server, subject);
        if (!theirs.equals(his)) {
            throw new AssertionError(what + ": the owner's own shift-click leaves [" + theirs
                    + "] and his " + what + " holds [" + his + "]. " + CobbieTestSupport.lastReport(server));
        }
    }

    /** Every slot, item and count, so "same layout" means the same slot for the same stack. */
    private static String contents(TestServerContext server, BlockPos pos) {
        return server.computeOnServer(s -> contents(s.overworld(), pos));
    }

    private static String contents(ServerLevel level, BlockPos pos) {
        Container container = (Container) level.getBlockEntity(pos);
        if (container == null) return "no container";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(i).append('=').append(net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .getKey(stack.getItem())).append('x').append(stack.getCount());
        }
        return sb.length() == 0 ? "empty" : sb.toString();
    }

    private static int countIn(ServerLevel level, BlockPos pos, net.minecraft.world.item.Item item) {
        Container container = (Container) level.getBlockEntity(pos);
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    /** His bag's first 36 slots — the part a menu can address — named and counted. */
    private static String bag(TestServerContext server) {
        return server.computeOnServer(s -> bagOf(CobbieTestSupport.cobbie(s).orElseThrow().getInventoryContainer()));
    }

    private static String emptyBag() {
        return "empty";
    }

    private static String bagOf(Container bag) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 36 && i < bag.getContainerSize(); i++) {
            ItemStack stack = bag.getItem(i);
            if (stack.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(i).append('=').append(net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .getKey(stack.getItem())).append('x').append(stack.getCount());
        }
        return sb.length() == 0 ? "empty" : sb.toString();
    }
}
