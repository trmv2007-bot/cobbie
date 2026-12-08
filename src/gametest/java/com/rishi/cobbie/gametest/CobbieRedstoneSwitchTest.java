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

import java.util.List;

/**
 * The lever and the two buttons: a click that changes the game's own {@code POWERED} bit, read back
 * off the block, and a button that releases itself on the game's schedule rather than his.
 *
 * <p>The old redstone class asserted the state changed somewhere inside {@code use}. This one asserts
 * what the owner is told: the report names the property, and the world agrees with it. A button is
 * the case a property-only check would miss — it is pressed when the plan settles and released a
 * second later by {@code ButtonBlock}'s own scheduled tick.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Redstone}.
 */
public final class CobbieRedstoneSwitchTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);

            BlockPos base = server.computeOnServer(s -> cobbie(s).orElseThrow().blockPosition());
            BlockPos lever = base.offset(1, 0, 1);
            BlockPos stone = base.offset(2, 0, 1);
            BlockPos wood = base.offset(3, 0, 1);

            // 1. A lever: off, on, off — each click's report names the bit and the world holds it.
            place(server, lever, "minecraft:lever[face=floor,facing=north,powered=false]");
            use(server, lever);
            assertPowered(server, lever, true, "the lever after one click");
            requireReport(server, "powered=true", "the lever's report");
            use(server, lever);
            assertPowered(server, lever, false, "the lever after a second click");
            requireReport(server, "powered=false", "the lever's second report");

            // 2. A stone button: pressed now, released by the game's own 20-tick schedule.
            place(server, stone, "minecraft:stone_button[face=floor,facing=north,powered=false]");
            use(server, stone);
            assertPowered(server, stone, true, "the stone button right after the press");
            requireReport(server, "powered=true", "the stone button's report");
            int stoneWaited = CobbieTestSupport.elapsed(server, 30);
            assertPowered(server, stone, false, "the stone button " + stoneWaited + " ticks after the press");

            // 3. A wooden button: same gesture, the game's longer 30-tick schedule.
            place(server, wood, "minecraft:oak_button[face=floor,facing=north,powered=false]");
            use(server, wood);
            assertPowered(server, wood, true, "the wooden button right after the press");
            requireReport(server, "powered=true", "the wooden button's report");
            int woodWaited = CobbieTestSupport.elapsed(server, 40);
            assertPowered(server, wood, false, "the wooden button " + woodWaited + " ticks after the press");

            System.out.println("[gametest] redstone switches ok: a lever powered and unpowered through"
                    + " use with the bit named in the report; a stone button pressed and released by the"
                    + " game after " + stoneWaited + " ticks, a wooden one after " + woodWaited);
        }
    }

    private static void place(TestServerContext server, BlockPos pos, String state) {
        CobbieTestSupport.command(server, "setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ()
                + " " + state);
    }

    /** One use plan at the square, waiting for it to settle, refusing a plan the gate would not start. */
    private static void use(TestServerContext server, BlockPos pos) {
        String refusal = server.computeOnServer(s -> cobbie(s).orElseThrow().offerPlan(
                "use that", List.of(new ActionIntent(ActionVocabulary.USE, "",
                        pos.getX(), pos.getY(), pos.getZ(), ""))));
        if (refusal != null) throw new AssertionError("use refused at " + pos + ": " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 400);
    }

    private static void assertPowered(TestServerContext server, BlockPos pos, boolean wanted, String what) {
        BlockState state = server.computeOnServer(s -> s.overworld().getBlockState(pos));
        if (!state.hasProperty(BlockStateProperties.POWERED)) {
            throw new AssertionError(what + ": " + pos + " holds " + CobbieTestSupport.stateText(state)
                    + ", which has no powered property");
        }
        boolean powered = state.getValue(BlockStateProperties.POWERED);
        if (powered != wanted) {
            throw new AssertionError(what + ": " + pos + " reads "
                    + CobbieTestSupport.stateText(state) + ", wanted powered=" + wanted + ". "
                    + CobbieTestSupport.lastReport(server));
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
