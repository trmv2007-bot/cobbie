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
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;

import java.util.List;

/**
 * A note block: the note advances, the instrument stays what the game made it, and both are named in
 * what he says happened.
 *
 * <p>A note block's {@code INSTRUMENT} is decided by the block under it when it is placed, so the
 * test sets one explicitly and then requires the click to leave it alone. The note is read off the
 * block; the report names the note it changed; the evidence sentence carries both full blockstates,
 * which is where the unchanged instrument has to appear.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Redstone}.
 */
public final class CobbieRedstoneNoteTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);

            BlockPos base = server.computeOnServer(s -> cobbie(s).orElseThrow().blockPosition());
            BlockPos note = base.offset(1, 0, 1);
            CobbieTestSupport.command(server, "setblock " + note.getX() + " " + note.getY() + " "
                    + note.getZ() + " minecraft:note_block[note=0,instrument=harp,powered=false]");

            use(server, note);

            BlockState state = server.computeOnServer(s -> s.overworld().getBlockState(note));
            int played = state.getValue(BlockStateProperties.NOTE);
            if (played != 1) {
                throw new AssertionError("the note block should have advanced from note 0 to 1 and reads "
                        + played + ": " + CobbieTestSupport.stateText(state));
            }
            NoteBlockInstrument instrument = state.getValue(NoteBlock.INSTRUMENT);
            if (instrument != NoteBlockInstrument.HARP) {
                throw new AssertionError("the note block's instrument should still be harp and reads "
                        + instrument + ": " + CobbieTestSupport.stateText(state));
            }
            String report = CobbieTestSupport.lastReport(server);
            if (!report.contains("note=1")) {
                throw new AssertionError("the note block's report does not name the new note: " + report);
            }
            String evidence = evidence(server);
            if (!evidence.contains("note=0") || !evidence.contains("note=1")
                    || !evidence.contains("instrument=harp")) {
                throw new AssertionError("the note block's evidence should carry note=0, note=1 and"
                        + " instrument=harp, and reads: " + evidence);
            }

            System.out.println("[gametest] note block ok: note 0 -> 1 through use, the report names note=1,"
                    + " and the evidence carries instrument=harp unchanged");
        }
    }

    private static void use(TestServerContext server, BlockPos pos) {
        String refusal = server.computeOnServer(s -> cobbie(s).orElseThrow().offerPlan(
                "use that", List.of(new ActionIntent(ActionVocabulary.USE, "",
                        pos.getX(), pos.getY(), pos.getZ(), ""))));
        if (refusal != null) throw new AssertionError("use refused at " + pos + ": " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 400);
    }

    /** The evidence sentence of the plan's one step, or "" when the plan or its evidence is absent. */
    private static String evidence(TestServerContext server) {
        return server.computeOnServer(s -> {
            var plan = cobbie(s).orElseThrow().lastPlan();
            if (plan == null || plan.steps().isEmpty() || plan.steps().get(0).evidence() == null) return "";
            return plan.steps().get(0).evidence().observed();
        });
    }

    private static java.util.Optional<CobbieEntity> cobbie(MinecraftServer server) {
        return CobbieTestSupport.cobbie(server);
    }
}
