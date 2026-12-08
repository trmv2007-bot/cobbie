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
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ComparatorMode;

import java.util.List;

/**
 * A repeater's delay and a comparator's mode: two settings a player changes with a click, where the
 * only honest report is the setting that came out of it.
 *
 * <p>The repeater is clicked through its whole cycle — 1, 2, 3, 4, 1 — and the world's {@code DELAY}
 * is read after each click, because "the block is still a repeater" is true of every one of those
 * states. The comparator toggles between compare and subtract the same way.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Redstone}.
 */
public final class CobbieRedstoneSettingTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);

            BlockPos base = server.computeOnServer(s -> cobbie(s).orElseThrow().blockPosition());
            BlockPos repeater = base.offset(1, 0, 1);
            BlockPos comparator = base.offset(2, 0, 1);

            // 1. The repeater's delay: 1 -> 2 -> 3 -> 4 -> 1, each read off the block and named.
            place(server, repeater, "minecraft:repeater[facing=north,delay=1]");
            for (int delay : new int[] {2, 3, 4, 1}) {
                use(server, repeater);
                assertDelay(server, repeater, delay);
                requireReport(server, "delay=" + delay, "the repeater's report");
            }

            // 2. The comparator's mode: compare -> subtract -> compare.
            place(server, comparator, "minecraft:comparator[facing=north,mode=compare]");
            use(server, comparator);
            assertMode(server, comparator, ComparatorMode.SUBTRACT);
            requireReport(server, "mode=subtract", "the comparator's report");
            use(server, comparator);
            assertMode(server, comparator, ComparatorMode.COMPARE);
            requireReport(server, "mode=compare", "the comparator's second report");

            System.out.println("[gametest] redstone settings ok: repeater delay cycled 1 -> 2 -> 3 -> 4 -> 1"
                    + " and comparator mode compare -> subtract -> compare, each read back off the block");
        }
    }

    private static void place(TestServerContext server, BlockPos pos, String state) {
        CobbieTestSupport.command(server, "setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ()
                + " " + state);
    }

    private static void use(TestServerContext server, BlockPos pos) {
        String refusal = server.computeOnServer(s -> cobbie(s).orElseThrow().offerPlan(
                "use that", List.of(new ActionIntent(ActionVocabulary.USE, "",
                        pos.getX(), pos.getY(), pos.getZ(), ""))));
        if (refusal != null) throw new AssertionError("use refused at " + pos + ": " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 400);
    }

    private static void assertDelay(TestServerContext server, BlockPos pos, int wanted) {
        BlockState state = server.computeOnServer(s -> s.overworld().getBlockState(pos));
        if (!state.hasProperty(BlockStateProperties.DELAY)) {
            throw new AssertionError("the repeater at " + pos + " holds "
                    + CobbieTestSupport.stateText(state) + " and has no delay property");
        }
        int delay = state.getValue(BlockStateProperties.DELAY);
        if (delay != wanted) {
            throw new AssertionError("the repeater's delay should be " + wanted + " and reads " + delay
                    + ": " + CobbieTestSupport.stateText(state) + ". " + CobbieTestSupport.lastReport(server));
        }
    }

    private static void assertMode(TestServerContext server, BlockPos pos, ComparatorMode wanted) {
        BlockState state = server.computeOnServer(s -> s.overworld().getBlockState(pos));
        if (!state.hasProperty(BlockStateProperties.MODE_COMPARATOR)) {
            throw new AssertionError("the comparator at " + pos + " holds "
                    + CobbieTestSupport.stateText(state) + " and has no mode property");
        }
        ComparatorMode mode = state.getValue(BlockStateProperties.MODE_COMPARATOR);
        if (mode != wanted) {
            throw new AssertionError("the comparator's mode should be " + wanted + " and reads " + mode
                    + ": " + CobbieTestSupport.stateText(state) + ". " + CobbieTestSupport.lastReport(server));
        }
    }

    private static void requireReport(TestServerContext server, String needle, String what) {
        String report = CobbieTestSupport.lastReport(server);
        if (!report.contains(needle)) {
            throw new AssertionError(what + " does not name " + needle + ": " + report);
        }
    }

    private static java.util.Optional<CobbieEntity> cobbie(MinecraftServer server) {
        return CobbieTestSupport.cobbie(server);
    }
}
