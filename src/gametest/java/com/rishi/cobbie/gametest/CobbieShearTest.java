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
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

/**
 * Leaves and vines taken with shears, and the price the game charges for them.
 *
 * <p>The mine verb deliberately raises the cheapest tool that harvests a block, and for leaves that
 * is the hand — leaves are not a block the game requires a tool for. So {@code mine} on a tree gives
 * saplings at the game's chance and never the leaves, which is why this is its own verb: it raises
 * the shears, asks the game for the drops with the shears in hand, and pays
 * {@code ShearsItem.mineBlock}'s own figure. The two receipts are the bag and the damage value; a
 * shear that claimed success over a block that dropped saplings would fail both.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Shear}.
 */
public final class CobbieShearTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.command(server, "cobbie stay");

            BlockPos base = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            BlockPos leaves = base.offset(2, 0, 0);
            BlockPos vine = base.offset(3, 0, 2);
            BlockPos wall = base.offset(3, 0, 3);
            BlockPos spare = base.offset(1, 0, -1);
            server.computeOnServer(s -> {
                // Persistent leaves: the point is the shears, not the decay clock.
                CobbieTestSupport.command(s, "setblock " + leaves.getX() + " " + leaves.getY() + " "
                        + leaves.getZ() + " minecraft:oak_leaves[persistent=true]");
                // The vine hangs on a stone wall of its own. A free-standing vine attached to the
                // leaves is a fixture that breaks itself when the leaves go — the game's support
                // rule, and the first run of this class mistook it for a shear failure.
                CobbieTestSupport.command(s, "setblock " + wall.getX() + " " + wall.getY() + " "
                        + wall.getZ() + " minecraft:stone");
                CobbieTestSupport.command(s, "setblock " + vine.getX() + " " + vine.getY() + " "
                        + vine.getZ() + " minecraft:vine[south=true]");
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.SHEARS, 1));
                return null;
            });

            // 1. Leaves: the block is gone, a leaf block is in his bag, the shears paid one point.
            String refused = shear(server, leaves);
            if (refused != null) throw new AssertionError("shear refused outright: " + refused);
            CobbieTestSupport.awaitPlanSettled(server, 400);
            if (!server.computeOnServer(s -> s.overworld().getBlockState(leaves).isAir())) {
                throw new AssertionError("The leaves are still standing: " + CobbieTestSupport.lastReport(server));
            }
            int leafItems = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:oak_leaves"));
            if (leafItems < 1) {
                throw new AssertionError("No leaf block was kept — the shears were not the tool: "
                        + CobbieTestSupport.lastReport(server));
            }
            int wearOne = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .getMainHandItem().getDamageValue());
            if (wearOne != 1) {
                throw new AssertionError("The shears paid " + wearOne + " instead of 1: "
                        + CobbieTestSupport.lastReport(server));
            }
            String report = CobbieTestSupport.lastReport(server);
            if (!report.contains("damage 0 to 1")) {
                throw new AssertionError("The report does not name the durability cost: " + report);
            }

            // 2. Vines: the same gesture, the same price, and the drop is a vine.
            String vineRefused = shear(server, vine);
            if (vineRefused != null) throw new AssertionError("shearing the vine refused outright: " + vineRefused);
            CobbieTestSupport.awaitPlanSettled(server, 400);
            if (!server.computeOnServer(s -> s.overworld().getBlockState(vine).isAir())) {
                throw new AssertionError("The vine is still standing: " + CobbieTestSupport.lastReport(server));
            }
            int vineItems = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:vine"));
            if (vineItems < 1) {
                throw new AssertionError("No vine was kept: " + CobbieTestSupport.lastReport(server));
            }
            int wearTwo = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .getMainHandItem().getDamageValue());
            if (wearTwo != 2) {
                throw new AssertionError("Two shears paid " + wearTwo + " points instead of 2: "
                        + CobbieTestSupport.lastReport(server));
            }

            // 3. No shears: the gate refuses with the reason and no plan exists.
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.consumeItem("minecraft:shears", cobbie.countItem("minecraft:shears"));
                CobbieTestSupport.command(s, "setblock " + spare.getX() + " " + spare.getY() + " "
                        + spare.getZ() + " minecraft:oak_leaves[persistent=true]");
                return null;
            });
            String bare = shear(server, spare);
            if (bare == null || !bare.contains("no shears")) {
                throw new AssertionError("A shear without shears was not refused with the reason: " + bare);
            }

            System.out.println("[gametest] shear ok: oak leaves and a vine taken, both kept, and the"
                    + " shears paid 2 points through ShearsItem's own rule; a bare hand refused with"
                    + " \"no shears\"");
        }
    }

    private static String shear(TestServerContext server, BlockPos block) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "shear the leaves there",
                List.of(new ActionIntent(ActionVocabulary.SHEAR, "shears",
                        block.getX(), block.getY(), block.getZ(), ""))));
    }
}
