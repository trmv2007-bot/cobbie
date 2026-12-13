package com.rishi.cobbie.gametest;

import com.rishi.cobbie.actor.FakeActor;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Map;

/**
 * The slab row: a slab's half is the game's click, and two halves on one square are the game's merge.
 *
 * <p>Every state is read back off the world and quoted. Nothing here computes {@code type}: a slab on
 * the ground is placed through the mod's own {@code place} verb, a second slab through the same verb,
 * and the two side clicks through the fake actor's own {@code useItemOn} — the same call the server
 * performs for a client with a slab in hand. The game's rules, read from the 26.3 jar, are:
 * {@code SlabBlock.getStateForPlacement} returns {@code type=double} when the clicked square already
 * holds the same slab (not double), and otherwise returns {@code type=top} when
 * {@code getClickLocation().y - clickedPos.y > 0.5} and {@code type=bottom} otherwise. The two
 * side-click cases are that one comparison at 0.75 and 0.25 on the same support; the difference
 * between them is the click, not a rule in this mod.
 *
 * <p>The verb's own click list ({@code FakeActor.clicksFor}) aims at face centres, which is exactly
 * 0.5, so the verb places bottom slabs from a side; the upper-half click is proved through the actor
 * at a point a player's aim can name, and the release note says so rather than pretending the verb
 * chooses it.
 *
 * <p>Fixture: the flat world's grass surface, a lane of six blocks per case along the owner's south.
 * The side cases put a stone support at {@code square.north()} and stand the builder two south of the
 * square, so the clicked face is the support's south face and the block lands in the square.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Slab --no-build-cache --rerun-tasks}.
 */
public final class CobbieSlabTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);

            BlockPos origin = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition()
                    .offset(0, 0, 6));
            Checks checks = new Checks();

            BlockPos ground = origin;
            BlockPos groundFeet = ground.offset(0, 0, -2);
            CobbieTestSupport.Spot subject = new CobbieTestSupport.Spot(ground, groundFeet,
                    ground.below(), Direction.UP);
            CobbieTestSupport.Spot oracle = subject.moved(3, 0);
            CobbieTestSupport.placedLikeAPlayer(server, "slab on the ground", Items.STONE_SLAB,
                    subject, oracle, "minecraft:stone_slab", Map.of("type", "bottom"));
            BlockState bottom = read(server, ground);
            require(isSlab(bottom, SlabType.BOTTOM),
                    "the ground slab reads " + text(bottom) + " instead of type=bottom");
            require(shapeMaxY(server, ground, bottom) == 0.5,
                    "the bottom slab's collision top is " + shapeMaxY(server, ground, bottom) + ", not 0.5");
            checks.passed("slab on the ground is " + text(bottom));
            secondSlabOnBottomIsDouble(server, ground, groundFeet, checks);
            sideClick(server, origin.offset(6, 0, 0), true, checks);
            sideClick(server, origin.offset(12, 0, 0), false, checks);
            checks.print();
        }
    }

    /**
     * A second slab on the first is one full block, not two blocks.
     *
     * <p>The first slab was placed by the verb above. The second is offered to the same square: the
     * actor's click list sees the slab and offers its top face, and {@code SlabBlock.getStateForPlacement}
     * reads the standing slab and returns {@code type=double}. The collision shape is the second
     * witness — 1.0 instead of 0.5 — so "one full block" is measured and not just named.
     */
    private static void secondSlabOnBottomIsDouble(TestServerContext server, BlockPos square,
                                                   BlockPos feet, Checks checks) {
        int before = carried(server, "minecraft:stone_slab");
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.STONE_SLAB, 1));
            return null;
        });
        int stocked = carried(server, "minecraft:stone_slab");
        require(stocked == before + 1, "second-slab fixture expected " + (before + 1)
                + " stone slabs, got " + stocked);
        CobbieTestSupport.stand(server, feet);
        String refusal = CobbieTestSupport.offerPlace(server, square, Items.STONE_SLAB);
        require(refusal == null, "a second slab on the first was refused — " + refusal);
        try {
            server.waitFor(s -> isSlab(s.overworld().getBlockState(square), SlabType.DOUBLE), 400);
        } catch (Throwable failure) {
            throw new AssertionError("two slabs did not become a double slab at " + square + ": "
                    + CobbieTestSupport.lastReport(server), failure);
        }
        CobbieTestSupport.awaitPlanSettled(server, 400);
        BlockState doubled = read(server, square);
        require(isSlab(doubled, SlabType.DOUBLE),
                "the merged slab reads " + text(doubled) + " instead of type=double");
        require(shapeMaxY(server, square, doubled) == 1.0,
                "the double slab's collision top is " + shapeMaxY(server, square, doubled)
                        + " instead of 1.0 — it is not one full block");
        require(server.computeOnServer(s -> s.overworld().getBlockState(square.above()).isAir()),
                "the merge left a stray block above " + square);
        int after = carried(server, "minecraft:stone_slab");
        require(after == stocked - 1, "the merge did not consume exactly one slab: " + stocked + " -> " + after);
        checks.passed("second slab on the first is " + text(doubled)
                + ", collision top " + shapeMaxY(server, square, doubled));
    }

    /**
     * The same support and the same item, clicked high then low: {@code type=top} then
     * {@code type=bottom}. Both the owner and the fake actor make the click, and the two states must
     * agree with each other and with the named half.
     */
    private static void sideClick(TestServerContext server, BlockPos square, boolean high,
                                  Checks checks) {
        BlockPos support = square.north();
        BlockPos subjectFeet = square.south(2);
        BlockPos oracleSquare = square.east(3);
        BlockPos oracleSupport = oracleSquare.north();
        BlockPos oracleFeet = oracleSquare.south(2);
        server.computeOnServer(s -> {
            s.overworld().setBlockAndUpdate(square, Blocks.AIR.defaultBlockState());
            s.overworld().setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
            s.overworld().setBlockAndUpdate(oracleSquare, Blocks.AIR.defaultBlockState());
            s.overworld().setBlockAndUpdate(oracleSupport, Blocks.STONE.defaultBlockState());
            return null;
        });
        double y = high ? 0.75 : 0.25;
        BlockHitResult subjectHit = clickOnFace(support, Direction.SOUTH, y);
        BlockHitResult oracleHit = clickOnFace(oracleSupport, Direction.SOUTH, y);

        BlockState byPlayer = CobbieTestSupport.playerClickAt(server, oracleFeet, oracleSquare,
                oracleHit, Items.STONE_SLAB);
        CobbieTestSupport.stand(server, subjectFeet);
        BlockState byActor = actorClick(server, square, subjectHit, Items.STONE_SLAB);

        SlabType wanted = high ? SlabType.TOP : SlabType.BOTTOM;
        require(isSlab(byPlayer, wanted), "the owner's " + (high ? "high" : "low") + " side click at "
                + oracleSquare + " reads " + CobbieTestSupport.stateText(byPlayer)
                + " instead of type=" + wanted.getSerializedName());
        require(isSlab(byActor, wanted), "the actor's " + (high ? "high" : "low") + " side click at "
                + square + " reads " + CobbieTestSupport.stateText(byActor)
                + " instead of type=" + wanted.getSerializedName());
        require(byActor.equals(byPlayer), "the actor built " + CobbieTestSupport.stateText(byActor)
                + " and the owner's identical click built " + CobbieTestSupport.stateText(byPlayer));
        double maxY = shapeMaxY(server, square, byActor);
        require(high ? maxY == 1.0 : maxY == 0.5,
                "the " + wanted.getSerializedName() + " slab's collision top is " + maxY
                        + (high ? ", not 1.0" : ", not 0.5"));
        double minY = shapeMinY(server, square, byActor);
        require(high ? minY == 0.5 : minY == 0.0,
                "the " + wanted.getSerializedName() + " slab's collision bottom is " + minY
                        + (high ? ", not 0.5" : ", not 0.0"));
        checks.passed((high ? "upper" : "lower") + "-half side click is " + text(byActor)
                + ", collision " + minY + ".." + maxY + " (owner's identical click agrees)");

        if (high) {
            // A second slab on the top half merges to double through the same game rule. The owner
            // makes the same click on the oracle square so the merge is not taken from our say-so.
            BlockHitResult subjectDown = bottomClick(square);
            BlockHitResult oracleDown = bottomClick(oracleSquare);
            BlockState byPlayerMerge = CobbieTestSupport.playerClickAt(server, oracleFeet, oracleSquare,
                    oracleDown, Items.STONE_SLAB);
            CobbieTestSupport.stand(server, subjectFeet);
            BlockState byActorMerge = actorClick(server, square, subjectDown, Items.STONE_SLAB);
            require(isSlab(byPlayerMerge, SlabType.DOUBLE), "the owner's second slab on the top half reads "
                    + CobbieTestSupport.stateText(byPlayerMerge) + " instead of type=double");
            require(isSlab(byActorMerge, SlabType.DOUBLE), "the actor's second slab on the top half reads "
                    + CobbieTestSupport.stateText(byActorMerge) + " instead of type=double");
            require(byActorMerge.equals(byPlayerMerge), "the actor merged to "
                    + CobbieTestSupport.stateText(byActorMerge) + " and the owner to "
                    + CobbieTestSupport.stateText(byPlayerMerge));
            checks.passed("second slab on the top half is " + text(byActorMerge)
                    + ", collision top " + shapeMaxY(server, square, byActorMerge));
        }
    }

    /** A click at a named height on a support's side face, exactly as a client sends it. */
    private static BlockHitResult clickOnFace(BlockPos support, Direction face, double fractionUp) {
        Vec3 hit = new Vec3(support.getX() + 0.5,
                support.getY() + fractionUp,
                support.getZ() + 0.5).relative(face, 0.5);
        return new BlockHitResult(hit, face, support, false);
    }

    /** A click on the underside of a slab, the other face that merges a half into a full block. */
    private static BlockHitResult bottomClick(BlockPos square) {
        return new BlockHitResult(new Vec3(square.getX() + 0.5, square.getY(), square.getZ() + 0.5),
                Direction.DOWN, square, false);
    }

    /**
     * The fake actor makes the click: the same {@code ServerPlayerGameMode.useItemOn} a client's
     * packet reaches. No state is written by this test; the state at the square is the game's answer.
     */
    private static BlockState actorClick(TestServerContext server, BlockPos square, BlockHitResult hit,
                                         Item item) {
        return server.computeOnServer(s -> {
            BlockState before = s.overworld().getBlockState(square);
            try (FakeActor.Lease lease = FakeActor.lease(CobbieTestSupport.cobbie(s).orElseThrow(),
                    s.overworld(), new ItemStack(item), ItemStack.EMPTY, hit.getLocation())) {
                InteractionResult result = lease.actor().gameMode.useItemOn(lease.actor(), s.overworld(),
                        lease.actor().getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND, hit);
                BlockState after = s.overworld().getBlockState(square);
                if (after.equals(before)) {
                    throw new AssertionError("the actor's click changed nothing at " + square
                            + " (" + result + ")");
                }
                return after;
            }
        });
    }

    private static boolean isSlab(BlockState state, SlabType type) {
        return state.is(Blocks.STONE_SLAB) && state.getValue(SlabBlock.TYPE) == type;
    }

    private static BlockState read(TestServerContext server, BlockPos pos) {
        return server.computeOnServer(s -> s.overworld().getBlockState(pos));
    }

    private static String text(BlockState state) {
        return CobbieTestSupport.stateText(state);
    }

    private static double shapeMaxY(TestServerContext server, BlockPos pos, BlockState state) {
        return server.computeOnServer(s -> state.getCollisionShape(s.overworld(), pos).max(Direction.Axis.Y));
    }

    private static double shapeMinY(TestServerContext server, BlockPos pos, BlockState state) {
        return server.computeOnServer(s -> state.getCollisionShape(s.overworld(), pos).min(Direction.Axis.Y));
    }

    private static int carried(TestServerContext server, String id) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(cobbie -> cobbie.countItem(id)).orElse(-1));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Checks {
        private int passed;
        private int total;

        void passed(String line) {
            total++;
            passed++;
            System.out.println("[gametest] slab row " + total + ": " + line);
        }

        void print() {
            System.out.println("[gametest] slab row: " + passed + " of " + total
                    + " in-game cases passed — ground type=bottom, second slab type=double, "
                    + "upper-half click type=top, lower-half click type=bottom, top-half merge type=double");
        }
    }
}
