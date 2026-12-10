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
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RedstoneSide;

import java.util.List;
import java.util.Map;

/**
 * Redstone dust and a piston: the two redstone pieces a player builds with rather than clicks.
 *
 * <p>Dust is placed through the same {@code place} verb as any block, and its shape is not written
 * here — {@code RedstoneWireBlock.getStateForPlacement} asks every neighbour and returns the
 * connections, so the test reads {@code east}/{@code west} off the world and checks that a signal
 * travels along them. The piston is measured against a real player's same-stance click (the
 * placement oracle this suite already uses for stairs and torches), then extended by flipping the
 * lever he placed beside it: {@code EXTENDED} and the head are the game's answer, not a flag of ours.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Redstone}.
 */
public final class CobbieRedstoneWireTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);

            BlockPos base = server.computeOnServer(s -> cobbie(s).orElseThrow().blockPosition());
            BlockPos lever = base.offset(-1, 0, 3);
            BlockPos dustA = base.offset(0, 0, 3);
            BlockPos dustB = base.offset(1, 0, 3);
            BlockPos piston = base.offset(2, 0, 3);

            // 1. The piston, placed from a named stance and compared with the owner's own click.
            CobbieTestSupport.Spot subject = new CobbieTestSupport.Spot(piston,
                    piston.offset(0, 0, -2), piston.below(), Direction.UP);
            CobbieTestSupport.placedLikeAPlayer(server, "piston", Items.PISTON, subject,
                    subject.moved(3, 0), "minecraft:piston", Map.of("extended", "false"));
            Direction facing = server.computeOnServer(s -> s.overworld().getBlockState(piston)
                    .getValue(DirectionalBlock.FACING));

            // 2. Lever, then the two dust squares, each through place with the material in his bag.
            server.computeOnServer(s -> {
                CobbieEntity cobbie = cobbie(s).orElseThrow();
                cobbie.addItem(new ItemStack(Items.LEVER, 1));
                cobbie.addItem(new ItemStack(Items.REDSTONE, 2));
                return null;
            });
            place(server, lever, Items.LEVER);
            place(server, dustA, Items.REDSTONE);
            place(server, dustB, Items.REDSTONE);

            BlockState a = state(server, dustA);
            BlockState b = state(server, dustB);
            requireSide(a, RedstoneWireBlock.WEST, "dust west of the piston's run, toward the lever");
            requireSide(a, RedstoneWireBlock.EAST, "dust west of the piston's run, toward its neighbour");
            requireSide(b, RedstoneWireBlock.WEST, "dust beside the piston, toward its neighbour");
            requireSide(b, RedstoneWireBlock.EAST, "dust beside the piston, toward the piston");
            if (a.getValue(RedstoneWireBlock.POWER) != 0 || b.getValue(RedstoneWireBlock.POWER) != 0) {
                throw new AssertionError("unpowered dust should read power=0, and reads "
                        + CobbieTestSupport.stateText(a) + " and " + CobbieTestSupport.stateText(b));
            }

            // 3. Flip the lever: the signal crosses both wires and the piston extends.
            use(server, lever);
            try {
                server.waitFor(s -> {
                    BlockState p = s.overworld().getBlockState(piston);
                    return p.hasProperty(PistonBaseBlock.EXTENDED) && p.getValue(PistonBaseBlock.EXTENDED);
                }, 60);
            } catch (Throwable t) {
                throw new AssertionError("the piston never extended after the lever was flipped. "
                        + "dust=" + CobbieTestSupport.stateText(state(server, dustA)) + " / "
                        + CobbieTestSupport.stateText(state(server, dustB)) + ". "
                        + CobbieTestSupport.lastReport(server), t);
            }
            BlockState poweredA = state(server, dustA);
            BlockState poweredB = state(server, dustB);
            int powerA = poweredA.getValue(RedstoneWireBlock.POWER);
            int powerB = poweredB.getValue(RedstoneWireBlock.POWER);
            if (powerA != 15) {
                throw new AssertionError("the dust beside the lever should read power=15 and reads "
                        + powerA + ": " + CobbieTestSupport.stateText(poweredA));
            }
            if (powerB <= 0 || powerB >= powerA) {
                throw new AssertionError("the next dust should carry a decayed signal below " + powerA
                        + " and above 0, and reads " + powerB + ": " + CobbieTestSupport.stateText(poweredB));
            }
            BlockState extended = state(server, piston);
            if (extended.getValue(DirectionalBlock.FACING) != facing) {
                throw new AssertionError("the piston's facing changed while extending: was " + facing
                        + ", reads " + extended.getValue(DirectionalBlock.FACING));
            }
            BlockPos head = piston.relative(facing);
            // The extension is an animation: EXTENDED goes true when the piston starts, and the
            // square holds moving_piston until the move finishes. Poll for the head the move leaves.
            try {
                server.waitFor(s -> s.overworld().getBlockState(head).is(Blocks.PISTON_HEAD), 40);
            } catch (Throwable t) {
                throw new AssertionError("the extended piston should have its head at " + head
                        + " and that square reads " + CobbieTestSupport.stateText(state(server, head)), t);
            }
            BlockState headState = state(server, head);
            if (headState.getValue(DirectionalBlock.FACING) != facing) {
                throw new AssertionError("the piston head faces "
                        + headState.getValue(DirectionalBlock.FACING) + " and the piston faces " + facing);
            }
            requireReport(server, "powered=true", "the lever's report");

            // 4. Flip it back: the signal goes, the dust returns to 0, the piston retracts.
            use(server, lever);
            try {
                server.waitFor(s -> {
                    BlockState p = s.overworld().getBlockState(piston);
                    return p.hasProperty(PistonBaseBlock.EXTENDED) && !p.getValue(PistonBaseBlock.EXTENDED);
                }, 60);
            } catch (Throwable t) {
                throw new AssertionError("the piston never retracted after the lever was flipped back. "
                        + CobbieTestSupport.lastReport(server), t);
            }
            if (state(server, dustA).getValue(RedstoneWireBlock.POWER) != 0
                    || state(server, dustB).getValue(RedstoneWireBlock.POWER) != 0) {
                throw new AssertionError("the dust still carries power after the lever was switched off");
            }
            try {
                server.waitFor(s -> s.overworld().getBlockState(head).isAir(), 40);
            } catch (Throwable t) {
                throw new AssertionError("the piston retracted but its head is still at " + head + ": "
                        + CobbieTestSupport.stateText(state(server, head)), t);
            }

            System.out.println("[gametest] redstone wire ok: dust placed by the game's own connection"
                    + " rules (both neighbours side-connected), a lever sent 15 then " + powerB
                    + " through the run, and the piston placed facing " + facing + " extended and"
                    + " retracted with its head appearing and gone");
        }
    }

    private static void place(TestServerContext server, BlockPos pos, net.minecraft.world.item.Item item) {
        String refusal = CobbieTestSupport.offerPlace(server, pos, item);
        if (refusal != null) throw new AssertionError("place refused at " + pos + ": " + refusal);
        try {
            server.waitFor(s -> !s.overworld().getBlockState(pos).isAir(), 600);
        } catch (Throwable ignored) {
            // the assertion below reports the square and the plan
        }
        CobbieTestSupport.awaitPlanSettled(server, 600);
        BlockState placed = state(server, pos);
        if (placed.isAir()) {
            throw new AssertionError("nothing was placed at " + pos + ". "
                    + CobbieTestSupport.lastReport(server));
        }
    }

    private static void use(TestServerContext server, BlockPos pos) {
        String refusal = server.computeOnServer(s -> cobbie(s).orElseThrow().offerPlan(
                "use that", List.of(new ActionIntent(ActionVocabulary.USE, "",
                        pos.getX(), pos.getY(), pos.getZ(), ""))));
        if (refusal != null) throw new AssertionError("use refused at " + pos + ": " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 400);
    }

    private static BlockState state(TestServerContext server, BlockPos pos) {
        return server.computeOnServer(s -> s.overworld().getBlockState(pos));
    }

    private static void requireSide(BlockState dust, net.minecraft.world.level.block.state.properties.EnumProperty<RedstoneSide> side,
                                    String what) {
        RedstoneSide value = dust.getValue(side);
        if (value != RedstoneSide.SIDE) {
            throw new AssertionError(what + ": " + side.getName() + " should be side and reads " + value
                    + " in " + CobbieTestSupport.stateText(dust));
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
