package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.station.Containers;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Containers and the furnace, which is the capability that changes what he can build.
 *
 * <p>Two stages so a failure says which half broke. First a chest round trip: put cobblestone in,
 * take it back out, both sides verified by counting. Then smelting: raw iron and coal into a furnace,
 * an iron ingot out of it, and — the point of the whole exercise — a <em>craft</em> request for an
 * iron pickaxe that plans the smelt itself and needs no separate instruction.
 *
 * Run with {@code ./gradlew runClientGameTest -PcobbieTests=Container}.
 */
public final class CobbieContainerTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);

            BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            int groundY = start.getY() - 1;          // the block a chest actually occupies
            BlockPos chest = new BlockPos(start.getX() + 2, groundY, start.getZ() - 2);
            BlockPos furnace = new BlockPos(start.getX() - 2, groundY, start.getZ() - 2);
            server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "setblock " + chest.getX() + " " + chest.getY() + " "
                        + chest.getZ() + " minecraft:chest");
                CobbieTestSupport.command(s, "setblock " + furnace.getX() + " " + furnace.getY() + " "
                        + furnace.getZ() + " minecraft:furnace");
                return null;
            });
            boolean placed = server.computeOnServer(s ->
                    s.overworld().getBlockEntity(chest) instanceof net.minecraft.world.Container
                            && s.overworld().getBlockEntity(furnace) instanceof net.minecraft.world.Container);
            if (!placed) throw new AssertionError("Setup failed: no chest or furnace block entity");

            // 1. The permission is off by default, and the refusal says which switch to flip.
            CobbieTestSupport.permit(server, "containers", false);
            String refused = offer(server, ActionVocabulary.PUT, "cobblestone", chest, "16");
            if (refused != null) throw new AssertionError("put refused outright: " + refused);
            context.waitTicks(20);
            if (!reportSays(server, "not allowed")) {
                throw new AssertionError("A refused container action did not say why: " + lastReport(server));
            }

            CobbieTestSupport.permit(server, "containers", true);
            server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .addItem(new ItemStack(Items.COBBLESTONE, 16)));

            String putRefusal = offer(server, ActionVocabulary.PUT, "cobblestone", chest, "16");
            if (putRefusal != null) throw new AssertionError("put refused: " + putRefusal);
            try {
                server.waitFor(s -> chestCount(s, chest, Items.COBBLESTONE) == 16, 300);
            } catch (Throwable t) {
                throw new AssertionError("Chest never got the cobblestone: it holds "
                        + server.computeOnServer(s -> chestCount(s, chest, Items.COBBLESTONE))
                        + "; he is carrying " + inventory(server), t);
            }

            String takeRefusal = offer(server, ActionVocabulary.TAKE, "cobblestone", chest, "16.");
            if (takeRefusal != null) throw new AssertionError("take refused: " + takeRefusal);
            try {
                server.waitFor(s -> chestCount(s, chest, Items.COBBLESTONE) == 0
                        && carried(s, "minecraft:cobblestone") >= 16, 300);
            } catch (Throwable t) {
                throw new AssertionError("Chest was not emptied back into his bag; he carries "
                        + inventory(server), t);
            }

            // 2. Iron: ore plus fuel in, ingot out — the reason a furnace matters.
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.addItem(new ItemStack(Items.RAW_IRON, 4));
                cobbie.addItem(new ItemStack(Items.COAL, 4));
                return null;
            });
            String smeltRefusal = offer(server, ActionVocabulary.CRAFT, "iron_ingot", furnace, "2");
            if (smeltRefusal != null) throw new AssertionError("craft iron ingot refused: " + smeltRefusal);
            try {
                server.waitFor(s -> carried(s, "minecraft:iron_ingot") >= 2, 900);
            } catch (Throwable t) {
                throw new AssertionError("He never smelted the iron. He carries " + inventory(server)
                        + "; furnace holds input=" + furnaceSlot(server, furnace, 0)
                        + " fuel=" + furnaceSlot(server, furnace, 1)
                        + " result=" + furnaceSlot(server, furnace, 2), t);
            }

            // 3. The ring that used to happen: a container bigger than his bag. 45 slots absorb it.
            server.computeOnServer(s -> {
                var be = s.overworld().getBlockEntity(chest);
                if (be instanceof net.minecraft.world.Container container) {
                    container.setItem(0, new ItemStack(Items.COBBLESTONE, 40));
                }
                return null;
            });
            int before = carried(server, "minecraft:cobblestone");
            String bulkRefusal = offer(server, ActionVocabulary.TAKE, "", chest, "64");
            if (bulkRefusal != null) throw new AssertionError("bulk take refused: " + bulkRefusal);
            try {
                server.waitFor(s -> carried(s, "minecraft:cobblestone") >= before + 40, 300);
            } catch (Throwable t) {
                throw new AssertionError("A 40-stack did not fit in his bag; he carries "
                        + carried(server, "minecraft:cobblestone") + " cobblestone and "
                        + inventory(server), t);
            }
            int spilled = server.computeOnServer(s -> s.overworld()
                    .getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            new net.minecraft.world.phys.AABB(start).inflate(8.0),
                            e -> e.getItem().is(Items.COBBLESTONE))
                    .stream().mapToInt(e -> e.getItem().getCount()).sum());
            if (spilled > 0) {
                throw new AssertionError(spilled + " cobblestone was dropped on the ground instead of "
                        + "going in his bag — that is the nine-slot overflow coming back");
            }

            smeltPlanningRegressions(server, furnace);

            System.out.println("[gametest] container ok: chest round-trip of 16 cobblestone, then "
                    + "40 more taken in one go with nothing spilled, then "
                    + carried(server, "minecraft:iron_ingot") + " iron ingot(s) smelted from raw ore; "
                    + lastReport(server));
        }
    }

    private static void smeltPlanningRegressions(TestServerContext server, BlockPos originalFurnace) {
        List<String> failures = new ArrayList<>();
        reviewSmeltCase(failures, "main-hand fuel is loaded by the real smelt executor", ()
                -> mainHandFuelIsLoadedByRealSmelt(server, originalFurnace));
        reviewSmeltCase(failures, "real smelt uses the fuel candidate that frees extraction space", ()
                -> realSmeltUsesFuelCandidateThatFreesSpace(server, originalFurnace));
        reviewSmeltCase(failures, "generic smelt chooses the farther fully viable furnace", ()
                -> genericSmeltChoosesFartherViableFurnace(server, originalFurnace));
        resetSmeltFixtures(server, originalFurnace);
        if (!failures.isEmpty()) {
            throw new AssertionError("Smelt planning regressions:\n - " + String.join("\n - ", failures));
        }
        System.out.println("[gametest] smelt planning regressions: all 3 cases passed");
    }

    private static void reviewSmeltCase(List<String> failures, String name, Runnable test) {
        try {
            test.run();
            System.out.println("[gametest] smelt planning: ok - " + name);
        } catch (AssertionError | RuntimeException failure) {
            System.out.println("[gametest] smelt planning: RED - " + name + " - " + failure);
            failure.printStackTrace(System.out);
            failures.add(name + ": " + failure);
        }
    }

    private static void mainHandFuelIsLoadedByRealSmelt(TestServerContext server, BlockPos originalFurnace) {
        resetSmeltFixtures(server, originalFurnace);
        BlockPos furnace = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos at = cobbie.blockPosition().offset(2, -1, 0);
            placeFurnace(s, at);
            cobbie.addItem(new ItemStack(Items.RAW_IRON));
            cobbie.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COAL));
            return at;
        });
        long before = latestPlanId(server);
        String refusal = offer(server, ActionVocabulary.CRAFT, "iron_ingot", BlockPos.ZERO, "1");
        if (refusal != null) throw new AssertionError("generic smelt refused: " + refusal);
        try {
            server.waitFor(s -> carried(s, "minecraft:iron_ingot") >= 1, 900);
        } catch (Throwable t) {
            throw new AssertionError("Main-hand coal was not loaded by the real executor. Furnace input="
                    + furnaceSlot(server, furnace, 0) + " fuel=" + furnaceSlot(server, furnace, 1)
                    + " result=" + furnaceSlot(server, furnace, 2) + "; " + lastReport(server), t);
        }
        awaitPlanAfter(server, before, 200);
    }

    private static void realSmeltUsesFuelCandidateThatFreesSpace(TestServerContext server,
                                                                  BlockPos originalFurnace) {
        resetSmeltFixtures(server, originalFurnace);
        BlockPos furnace = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos at = cobbie.blockPosition().offset(2, -1, 0);
            placeFurnace(s, at);
            Container bag = cobbie.getInventoryContainer();
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                bag.setItem(slot, new ItemStack(Items.STONE, 64));
            }
            bag.setItem(0, new ItemStack(Items.RAW_IRON, 64));
            bag.setItem(1, new ItemStack(Items.COAL, 64));
            bag.setItem(2, new ItemStack(Items.COAL));
            return at;
        });
        long before = latestPlanId(server);
        String refusal = offer(server, ActionVocabulary.CRAFT, "iron_ingot", BlockPos.ZERO, "1");
        if (refusal != null) throw new AssertionError("generic smelt refused: " + refusal);
        try {
            server.waitFor(s -> carried(s, "minecraft:iron_ingot") >= 1, 900);
        } catch (Throwable t) {
            throw new AssertionError("The executor did not choose the one-coal stack that frees bag space."
                    + " Furnace input=" + furnaceSlot(server, furnace, 0)
                    + " fuel=" + furnaceSlot(server, furnace, 1)
                    + " result=" + furnaceSlot(server, furnace, 2) + "; " + lastReport(server), t);
        }
        awaitPlanAfter(server, before, 200);
    }

    private static void genericSmeltChoosesFartherViableFurnace(TestServerContext server,
                                                                 BlockPos originalFurnace) {
        resetSmeltFixtures(server, originalFurnace);
        BlockPos[] furnaces = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos origin = cobbie.blockPosition();
            BlockPos near = origin.offset(2, -1, 0);
            BlockPos far = origin.offset(5, -1, 0);
            placeFurnace(s, near).setItem(Containers.FURNACE_FUEL, new ItemStack(Items.STONE));
            placeFurnace(s, far).setItem(Containers.FURNACE_FUEL, new ItemStack(Items.COAL));
            cobbie.addItem(new ItemStack(Items.RAW_IRON));
            cobbie.addItem(new ItemStack(Items.COAL));
            return new BlockPos[] {near, far};
        });
        BlockPos near = furnaces[0];
        BlockPos far = furnaces[1];
        long before = latestPlanId(server);
        String refusal = offer(server, ActionVocabulary.CRAFT, "iron_ingot", BlockPos.ZERO, "1");
        if (refusal != null) throw new AssertionError("generic smelt refused: " + refusal);
        try {
            server.waitFor(s -> carried(s, "minecraft:iron_ingot") >= 1, 900);
        } catch (Throwable t) {
            throw new AssertionError("Generic smelt did not choose the farther viable furnace. Near input="
                    + furnaceSlot(server, near, 0) + " fuel=" + furnaceSlot(server, near, 1)
                    + "; far input=" + furnaceSlot(server, far, 0)
                    + " fuel=" + furnaceSlot(server, far, 1) + "; " + lastReport(server), t);
        }
        awaitPlanAfter(server, before, 200);
        if (!"empty".equals(furnaceSlot(server, near, 0))) {
            throw new AssertionError("The unusable nearer furnace was used: near input="
                    + furnaceSlot(server, near, 0));
        }
        if (!"empty".equals(furnaceSlot(server, far, 0))) {
            throw new AssertionError("The farther furnace did not cook the ore: far input="
                    + furnaceSlot(server, far, 0));
        }
    }

    private static void resetSmeltFixtures(TestServerContext server, BlockPos originalFurnace) {
        CobbieTestSupport.permit(server, "containers", true);
        CobbieTestSupport.permit(server, "crafting", true);
        CobbieTestSupport.permit(server, "collect", false);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.interrupt();
            Container bag = cobbie.getInventoryContainer();
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                bag.setItem(slot, ItemStack.EMPTY);
            }
            cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            removeFurnace(s, originalFurnace);
            BlockPos origin = cobbie.blockPosition();
            int[][] offsets = {{2, -1, 0}, {5, -1, 0}, {-2, -1, 0}, {2, -1, 2}};
            for (int[] offset : offsets) {
                removeFurnace(s, origin.offset(offset[0], offset[1], offset[2]));
            }
            return null;
        });
    }

    private static AbstractFurnaceBlockEntity placeFurnace(MinecraftServer server, BlockPos at) {
        var level = server.overworld();
        level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState());
        if (!(level.getBlockEntity(at) instanceof AbstractFurnaceBlockEntity furnace)) {
            throw new AssertionError("Furnace setup failed at " + at);
        }
        return furnace;
    }

    private static void removeFurnace(MinecraftServer server, BlockPos at) {
        var level = server.overworld();
        if (level.getBlockEntity(at) instanceof Container container) {
            container.clearContent();
        }
        level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
    }

    private static String offer(TestServerContext server, String verb, String target, BlockPos at, String data) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                verb + " " + target,
                List.of(new ActionIntent(verb, target, at.getX(), at.getY(), at.getZ(), data))));
    }

    private static long latestPlanId(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
    }

    private static void awaitPlanAfter(TestServerContext server, long before, int ticks) {
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s).map(c -> {
                var plan = c.planAfter(before);
                return plan != null && plan.isFinished();
            }).orElse(false), ticks);
        } catch (Throwable t) {
            throw new AssertionError("The smelt plan never settled: " + lastReport(server), t);
        }
    }

    private static int carried(MinecraftServer server, String id) {
        return CobbieTestSupport.cobbie(server).map(c -> c.countItem(id)).orElse(-1);
    }

    private static int carried(TestServerContext server, String id) {
        return server.computeOnServer(s -> carried(s, id));
    }

    private static int chestCount(MinecraftServer server, BlockPos pos, net.minecraft.world.item.Item item) {
        var entity = server.overworld().getBlockEntity(pos);
        if (!(entity instanceof net.minecraft.world.Container container)) return -1;
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private static String furnaceSlot(TestServerContext server, BlockPos pos, int slot) {
        return server.computeOnServer(s -> {
            var entity = s.overworld().getBlockEntity(pos);
            if (!(entity instanceof net.minecraft.world.Container container)) return "no furnace";
            ItemStack stack = container.getItem(slot);
            return stack.isEmpty() ? "empty" : stack.getCount() + "x " + stack.getItem();
        });
    }

    private static String lastReport(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::lastPlan)
                .map(plan -> plan.report())
                .orElse("no plan"));
    }

    private static boolean reportSays(TestServerContext server, String text) {
        return lastReport(server).toLowerCase(java.util.Locale.ROOT)
                .contains(text.toLowerCase(java.util.Locale.ROOT));
    }

    private static String inventory(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::describeInventory).orElse("no companion"));
    }
}
