package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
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
 * Sowing a row, and the stone square the game refuses.
 *
 * <p>The claim is not "a block can be placed" — {@code CobbiePlaceTest} settles that. It is three
 * things a placement test cannot see: the seed goes in through the item's own use, so the game's soil
 * and light rules and its item cost are the truth (ten saplings in, seven left after a row of three);
 * the shape is one row with a lane beside it and not a wall; and a gate refuses stone before a plan
 * exists instead of planting nothing and reporting a job.
 *
 * <p>Survival on purpose. In creative the fake player's hands spend nothing, and half of this class
 * is the cost; {@code FakeActor.place} strips the actor's creative abilities so a seeded row is
 * charged wherever the world itself is survival.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Plant}.
 */
public final class CobbiePlantTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.command(server, "cobbie stay");
            // The owner is a standing body too: move them off the plot so this class tests the ground,
            // not a square somebody happened to be standing on.
            CobbieTestSupport.teleportOwner(server, 16, 0, 16);

            BlockPos base = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            int groundY = base.getY() - 1;
            BlockPos anchor = new BlockPos(base.getX() + 1, groundY, base.getZ());
            server.computeOnServer(s -> {
                // A stone apron around one strip of soil: the only direction with a row in it is east.
                for (int dx = -2; dx <= 7; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        CobbieTestSupport.command(s, "setblock " + (base.getX() + dx) + " " + groundY + " "
                                + (base.getZ() + dz) + " minecraft:stone");
                    }
                }
                for (int dx = 1; dx <= 6; dx++) {
                    CobbieTestSupport.command(s, "setblock " + (base.getX() + dx) + " " + groundY + " "
                            + base.getZ() + " minecraft:dirt");
                    CobbieTestSupport.command(s, "setblock " + (base.getX() + dx) + " " + base.getY() + " "
                            + base.getZ() + " minecraft:air");
                }
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.OAK_SAPLING, 10));
                return null;
            });

            // 1. Three saplings, one row along the soil, and the game charged three saplings.
            String refused = plant(server, "oak_sapling", anchor, "3");
            if (refused != null) throw new AssertionError("plant refused outright: " + refused);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            int planted = server.computeOnServer(s -> {
                int found = 0;
                for (int dx = 1; dx <= 3; dx++) {
                    if (s.overworld().getBlockState(base.offset(dx, 0, 0)).is(Blocks.OAK_SAPLING)) found++;
                }
                return found;
            });
            if (planted != 3) {
                throw new AssertionError("Expected 3 saplings in one row at x+1..x+3, found " + planted
                        + " — the blocks read " + row(server, base) + ". " + CobbieTestSupport.lastReport(server));
            }
            int left = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:oak_sapling"));
            if (left != 7) {
                throw new AssertionError("The game spent no sapling: 10 went in, 3 were planted and " + left
                        + " are left. " + CobbieTestSupport.lastReport(server));
            }
            boolean lane = server.computeOnServer(s -> s.overworld()
                    .getBlockState(base.offset(1, 0, 1)).isAir());
            if (!lane) {
                throw new AssertionError("The lane beside the row is not clear: " + row(server, base));
            }
            String report = CobbieTestSupport.lastReport(server);
            if (!report.contains("one row")) {
                throw new AssertionError("The report does not state the shape it sowed: " + report);
            }

            // 2. Stone: the gate names the ground and no plan starts, so nothing is spent.
            BlockPos stone = new BlockPos(base.getX() + 1, groundY, base.getZ() + 2);
            String stoneRefusal = plant(server, "oak_sapling", stone, "3");
            if (stoneRefusal == null || !stoneRefusal.contains("will not grow on")) {
                throw new AssertionError("A stone square was not refused with the reason the game gives: "
                        + stoneRefusal);
            }
            int afterRefusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:oak_sapling"));
            if (afterRefusal != 7) {
                throw new AssertionError("The refused row spent saplings: " + afterRefusal + " left");
            }

            System.out.println("[gametest] plant ok: 3 oak saplings sown in one row, 3 spent and a clear lane"
                    + " beside it; a stone square refused with the game's own soil rule and nothing spent");
        }
    }

    private static String plant(TestServerContext server, String item, BlockPos ground, String count) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "plant a row of " + item,
                List.of(new ActionIntent(ActionVocabulary.PLANT, item,
                        ground.getX(), ground.getY(), ground.getZ(), count))));
    }

    private static String row(TestServerContext server, BlockPos base) {
        return server.computeOnServer(s -> {
            StringBuilder sb = new StringBuilder();
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = 0; dx <= 4; dx++) {
                    sb.append(dx).append(',').append(dz).append('=')
                            .append(CobbieTestSupport.stateText(s.overworld().getBlockState(base.offset(dx, 0, dz))))
                            .append("  ");
                }
                sb.append('\n');
            }
            return sb.toString();
        });
    }
}
