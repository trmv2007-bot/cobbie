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
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Bone meal where the game accepts it, and none where it does not.
 *
 * <p>Three claims: a crop's age moves by the game's own stage ({@code CropBlock.getAge}) and the
 * bone meal is spent; a fully grown crop is refused at the gate with the reason, before a plan
 * exists and before one item is spent; and a sapling that can grow becomes something else, read off
 * the world rather than off a success flag. The refusal is the half that a player notices most — a
 * companion that empties a stack into ripe wheat is worse than one that cannot feed at all.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Bonemeal}.
 */
public final class CobbieBonemealTest implements FabricClientGameTest {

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
            BlockPos youngFarmland = base.offset(2, -1, 0);
            BlockPos youngCrop = youngFarmland.above();
            BlockPos matureFarmland = base.offset(2, -1, 2);
            BlockPos matureCrop = matureFarmland.above();
            BlockPos saplingGround = base.offset(4, -1, 2);
            BlockPos sapling = saplingGround.above();
            server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "setblock " + youngFarmland.getX() + " " + youngFarmland.getY()
                        + " " + youngFarmland.getZ() + " minecraft:farmland");
                CobbieTestSupport.command(s, "setblock " + youngCrop.getX() + " " + youngCrop.getY() + " "
                        + youngCrop.getZ() + " minecraft:wheat[age=0]");
                CobbieTestSupport.command(s, "setblock " + matureFarmland.getX() + " " + matureFarmland.getY()
                        + " " + matureFarmland.getZ() + " minecraft:farmland");
                CobbieTestSupport.command(s, "setblock " + matureCrop.getX() + " " + matureCrop.getY() + " "
                        + matureCrop.getZ() + " minecraft:wheat[age=7]");
                CobbieTestSupport.command(s, "setblock " + saplingGround.getX() + " " + saplingGround.getY()
                        + " " + saplingGround.getZ() + " minecraft:dirt");
                CobbieTestSupport.command(s, "setblock " + sapling.getX() + " " + sapling.getY() + " "
                        + sapling.getZ() + " minecraft:oak_sapling");
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.BONE_MEAL, 32));
                return null;
            });

            // 1. A young crop: the age moves and the item is spent.
            String refused = bonemeal(server, youngCrop);
            if (refused != null) throw new AssertionError("bonemeal refused outright: " + refused);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            int age = server.computeOnServer(s -> ageOf(s.overworld().getBlockState(youngCrop)));
            if (age <= 0) {
                throw new AssertionError("The crop is still at age " + age + ". "
                        + CobbieTestSupport.lastReport(server));
            }
            int left = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:bone_meal"));
            if (left >= 32) {
                throw new AssertionError("The crop grew and no bone meal was spent: " + left + " left. "
                        + CobbieTestSupport.lastReport(server));
            }
            String report = CobbieTestSupport.lastReport(server);
            if (!report.contains("age went from 0 to")) {
                throw new AssertionError("The report does not say what the game did to the crop: " + report);
            }

            // 2. A fully grown crop: refused with the reason, and not one item spent.
            String matureRefusal = bonemeal(server, matureCrop);
            if (matureRefusal == null || !matureRefusal.contains("fully grown")) {
                throw new AssertionError("A ripe crop was not refused as fully grown: " + matureRefusal);
            }
            int afterMature = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:bone_meal"));
            if (afterMature != left) {
                throw new AssertionError("The refused feeding still spent bone meal: " + left + " -> " + afterMature);
            }

            // 3. A sapling that can grow becomes something that is not a sapling, read back.
            String grown = bonemeal(server, sapling);
            if (grown != null) throw new AssertionError("bonemeal on the sapling refused outright: " + grown);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            BlockState now = server.computeOnServer(s -> s.overworld().getBlockState(sapling));
            if (now.is(Blocks.OAK_SAPLING)) {
                throw new AssertionError("The sapling is still a sapling: " + CobbieTestSupport.stateText(now)
                        + ". " + CobbieTestSupport.lastReport(server));
            }
            String saplingReport = CobbieTestSupport.lastReport(server);
            if (!saplingReport.contains("changed")) {
                throw new AssertionError("The sapling grew without the report saying it changed: " + saplingReport);
            }

            System.out.println("[gametest] bonemeal ok: a young wheat advanced from age 0 to " + age
                    + " with bone meal spent; a ripe crop refused as fully grown with nothing spent;"
                    + " a sapling grew into " + CobbieTestSupport.stateText(now));
        }
    }

    private static String bonemeal(TestServerContext server, BlockPos plant) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "bonemeal the crop there",
                List.of(new ActionIntent(ActionVocabulary.BONEMEAL, "",
                        plant.getX(), plant.getY(), plant.getZ(), ""))));
    }

    private static int ageOf(BlockState state) {
        return state.getBlock() instanceof CropBlock crop ? crop.getAge(state) : -1;
    }
}
