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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

public final class CobbieMiningFidelityTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "mining", true);
            CobbieTestSupport.permit(server, "collection", false);
            CobbieTestSupport.elapsed(server, 20);

            blockSurvivesMidBreak(server);
            crackStageAdvances(server);
        }
    }

    private static void blockSurvivesMidBreak(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            return null;
        });
        BlockPos target = stoneBeside(server);
        long before = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());

        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("mine one stone", List.of(new ActionIntent(ActionVocabulary.MINE,
                        "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
        require(refusal == null, "mine was refused: " + refusal);

        try {
            server.waitFor(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                return body.isBusy() && body.getMainHandItem().is(Items.STONE_PICKAXE);
            }, 40);
        } catch (Throwable failure) {
            throw new AssertionError("mining never entered a multi-tick session", failure);
        }

        require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
                "the stone vanished before a mid-break observation");
        require(server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId()) > before,
                "the mine did not create a plan");

        try {
            server.waitFor(s -> s.overworld().getBlockState(target).isAir(), 200);
        } catch (Throwable failure) {
            throw new AssertionError("the stone never finished mining", failure);
        }
    }

    private static void crackStageAdvances(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            return null;
        });
        BlockPos target = stoneBeside(server);
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("mine with visible progress", List.of(new ActionIntent(ActionVocabulary.MINE,
                        "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
        require(refusal == null, "mine was refused: " + refusal);

        try {
            server.waitFor(s -> {
                var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot();
                return snapshot.target() != null && snapshot.progress() > 0.15F;
            }, 60);
        } catch (Throwable failure) {
            throw new AssertionError("no partial mining progress was observed", failure);
        }
        var partial = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot());
        require(partial.crackStage() > 0 && partial.crackStage() < 10,
                "expected a partial crack stage, got " + partial);
        require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
                "the block disappeared while the crack stage was partial");

        try {
            server.waitFor(s -> s.overworld().getBlockState(target).isAir(), 200);
        } catch (Throwable failure) {
            throw new AssertionError("the visibly cracking block never broke", failure);
        }
        require(server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot().target() == null),
                "mining state survived completion");
    }

    private static BlockPos stoneBeside(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos[] candidates = {cobbie.blockPosition().east(), cobbie.blockPosition().west(),
                    cobbie.blockPosition().north(), cobbie.blockPosition().south()};
            for (BlockPos spot : candidates) {
                if (!s.overworld().getBlockState(spot).isAir()
                        || !s.overworld().getBlockState(spot.above()).isAir()) continue;
                CobbieTestSupport.command(s, "setblock " + spot.getX() + " " + spot.getY() + " "
                        + spot.getZ() + " minecraft:stone");
                return spot;
            }
            throw new AssertionError("no free square beside Cobbie at " + cobbie.blockPosition());
        });
    }

    private static void clear(CobbieEntity cobbie) {
        cobbie.cancelTask("mining fidelity setup");
        cobbie.interrupt();
        for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
            cobbie.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
        }
        cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        cobbie.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        cobbie.setTarget(null);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
