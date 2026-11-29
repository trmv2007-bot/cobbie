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
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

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
            queuedSmeltThenEat(server);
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
