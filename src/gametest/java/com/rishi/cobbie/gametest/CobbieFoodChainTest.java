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
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.UUID;

/** Real furnace proof for ordered cooking and eating. */
public final class CobbieFoodChainTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.permit(server, "containers", true);
            CobbieTestSupport.permit(server, "collection", true);
            CobbieTestSupport.permit(server, "combat", true);
            queuedSmeltThenEat(server);
            directHuntQueuesRawCookEat(server);
            System.out.println("[gametest] food chain ok: queued smelt then eat used a real furnace");
        }
    }

    private void queuedSmeltThenEat(TestServerContext server) {
        BlockPos furnace = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos at = cobbie.blockPosition().offset(2, 0, 0);
            CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY()
                    + " " + at.getZ() + " minecraft:furnace");
            cobbie.addItem(new ItemStack(Items.BEEF, 1));
            cobbie.addItem(new ItemStack(Items.COAL, 1));
            cobbie.addItem(new ItemStack(Items.COBBLESTONE, 7));
            cobbie.setHunger(10, 0.0f);
            return at;
        });
        long before = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("cook and eat one beef", List.of(
                        new ActionIntent(ActionVocabulary.SMELT, "beef",
                                furnace.getX(), furnace.getY(), furnace.getZ(), "1"),
                        new ActionIntent("eat", "cooked_beef", 0, 0, 0, ""))));
        if (refusal != null) throw new AssertionError("meal plan refused outright: " + refusal);
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s).map(c -> {
                var plan = c.planAfter(before);
                return plan != null && plan.isFinished();
            }).orElse(false), 1200);
        } catch (Throwable t) {
            throw new AssertionError("Queued meal never settled: " + lastReport(server), t);
        }

        int raw = count(server, "minecraft:beef");
        int cooked = count(server, "minecraft:cooked_beef");
        int coal = count(server, "minecraft:coal");
        int cobble = count(server, "minecraft:cobblestone");
        int food = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().foodLevel());
        FoodProperties nutrition = server.computeOnServer(s -> new ItemStack(Items.COOKED_BEEF)
                .get(DataComponents.FOOD));
        if (cooked != 0 || raw != 0 || coal != 0 || cobble != 7
                || food != Math.min(20, 10 + nutrition.nutrition())) {
            throw new AssertionError("Queued meal did not finish: raw=" + raw + " cooked=" + cooked
                    + " coal=" + coal + " cobble=" + cobble + " food=" + food
                    + " report=" + lastReport(server));
        }
        List<String> actions = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .lastPlan().steps().stream().map(step -> step.intent().action()).toList());
        if (!actions.equals(List.of("smelt", "eat"))) {
            throw new AssertionError("Meal continuation was not ordered smelt then eat: " + actions);
        }
    }

    private void directHuntQueuesRawCookEat(TestServerContext server) {
        BlockPos furnace = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
                cobbie.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
            }
            cobbie.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            cobbie.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            for (BlockPos probe : BlockPos.betweenClosed(cobbie.blockPosition().offset(-12, -6, -12),
                    cobbie.blockPosition().offset(12, 6, 12))) {
                if (s.overworld().getBlockState(probe).getBlock()
                        instanceof net.minecraft.world.level.block.AbstractFurnaceBlock) {
                    s.overworld().setBlockAndUpdate(probe, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                }
            }
            BlockPos at = cobbie.blockPosition().offset(-2, 0, 0);
            CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY()
                    + " " + at.getZ() + " minecraft:furnace");
            cobbie.addItem(new ItemStack(Items.COAL, 1));
            cobbie.addItem(new ItemStack(Items.DIAMOND_SWORD, 1));
            cobbie.addItem(new ItemStack(Items.COBBLESTONE, 7));
            cobbie.setHunger(6, 0.0f);
            BlockPos cowAt = cobbie.blockPosition().offset(2, 0, 0);
            CobbieTestSupport.command(s, "summon minecraft:cow " + cowAt.getX() + " "
                    + cowAt.getY() + " " + cowAt.getZ());
            return at;
        });
        CobbieTestSupport.teleportOwner(server, 16, 0, 16);
        UUID prey = server.computeOnServer(s -> nearestCow(s).getUUID());
        long beforeHunt = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("hunt a cow for food", List.of(
                        new ActionIntent(ActionVocabulary.ATTACK, "cow", 0, 0, 0, ""))));
        if (refusal != null) throw new AssertionError("hunt refused outright: " + refusal);
        try {
            server.waitFor(s -> {
                Entity found = s.overworld().getEntity(prey);
                return found == null || !found.isAlive();
            }, 1200);
        } catch (Throwable t) {
            throw new AssertionError("The cow was never killed: " + lastReport(server), t);
        }
        try {
            server.waitFor(s -> {
                var plan = CobbieTestSupport.cobbie(s).orElseThrow().lastPlan();
                return plan != null && plan.id() > beforeHunt && plan.isFinished()
                        && "preparing a meal".equals(plan.request());
            }, 1600);
        } catch (Throwable t) {
            throw new AssertionError("The kill did not continue through raw food, furnace, and eating:"
                    + " raw=" + count(server, "minecraft:beef")
                    + " cooked=" + count(server, "minecraft:cooked_beef")
                    + " food=" + server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                            .foodLevel()) + " report=" + lastReport(server), t);
        }

        int raw = count(server, "minecraft:beef");
        int cooked = count(server, "minecraft:cooked_beef");
        int coal = count(server, "minecraft:coal");
        int cobble = count(server, "minecraft:cobblestone");
        int food = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().foodLevel());
        int nutrition = server.computeOnServer(s -> new ItemStack(Items.COOKED_BEEF)
                .get(DataComponents.FOOD).nutrition());
        if (raw != 2 || cooked != 0 || coal != 0 || cobble != 7
                || food != Math.min(20, 6 + nutrition)) {
            String furnaceState = server.computeOnServer(s -> {
                var blockEntity = s.overworld().getBlockEntity(furnace);
                if (!(blockEntity instanceof net.minecraft.world.Container container)) return "missing";
                return "input=" + container.getItem(0) + " fuel=" + container.getItem(1)
                        + " result=" + container.getItem(2);
            });
            throw new AssertionError("Direct hunt chain settled with the wrong world/body state:"
                    + " raw=" + raw + " cooked=" + cooked + " coal=" + coal
                    + " cobble=" + cobble + " food=" + food + " furnace=" + furnace
                    + " slots=" + furnaceState + " report=" + lastReport(server));
        }
        List<String> actions = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .lastPlan().steps().stream().map(step -> step.intent().action()).toList());
        int collect = actions.indexOf("collect");
        int smelt = actions.indexOf("smelt");
        int eat = actions.indexOf("eat");
        if (collect >= 0 && collect > smelt) {
            throw new AssertionError("Collection was queued after cooking: " + actions);
        }
        if (eat != smelt + 1) {
            throw new AssertionError("Eating was not the queued cook continuation: " + actions);
        }
        System.out.println("[gametest] direct hunt chain ok: " + actions
                + " ended at food " + food + ", raw=" + raw + " cooked=0 coal=0");
    }

    private static Cow nearestCow(MinecraftServer server) {
        CobbieEntity cobbie = CobbieTestSupport.cobbie(server).orElseThrow();
        return server.overworld().getEntitiesOfClass(Cow.class,
                        new AABB(cobbie.blockPosition()).inflate(12)).stream()
                .filter(Cow::isAlive)
                .min((a, b) -> Double.compare(cobbie.distanceToSqr(a), cobbie.distanceToSqr(b)))
                .orElseThrow(() -> new AssertionError("Setup failed: no cow near Cobbie"));
    }

    private static int count(TestServerContext server, String id) {
        return server.computeOnServer(s -> countIn(s, id));
    }

    private static int countIn(MinecraftServer server, String id) {
        return CobbieTestSupport.cobbie(server).map(c -> c.countItem(id)).orElse(-1);
    }

    private static String lastReport(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::lastPlan).map(plan -> plan.report()).orElse("no plan"));
    }
}
