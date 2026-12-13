package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.ArrayList;
import java.util.List;

/**
 * The double-plant row: a plant that is more than one block is placed as the two blockstates the game
 * builds, and breaking the lower half takes the upper one with it.
 *
 * <p>Each case places through the mod's own {@code place} verb, which hands the square to
 * {@code FakeActor.placeAt} and lets {@code BlockItem.place} + {@code DoublePlantBlock.setPlacedBy}
 * decide the pair. Both blockstates are read back off the world and quoted, and the same item placed
 * by the owner from the identical stance on an identical square is the oracle for both halves.
 * Nothing here writes a state or computes a half.
 *
 * <p>Read from the 26.3 jar, not from memory: {@code TallFlowerBlock} (sunflower) and
 * {@code DoublePlantBlock} (tall grass) declare only {@code HALF}; this version has no {@code facing}
 * property on either, so a sunflower's "own facing" is that it has none. Tall grass is the
 * two-block {@code DoublePlantBlock} — the one-block {@code TallGrassBlock} in this jar is
 * {@code short_grass}, a different block. Sugar cane's {@code canSurvive} has no height cap;
 * {@code randomTick} stops growing once the column is 3 high, so 3 is the height the game grows and
 * the height this class stacks. A fourth placement is recorded as the game answers it.
 *
 * <p>Fixtures, for the next thread: double plants sit on the flat world's grass at foot level, with
 * one air block above; the builder stands two north of the square and clicks the grass under it.
 * The sugar-cane bank is a sand block at {@code bank.below()}, a water source at
 * {@code bank.below().east()} (same level as the sand), and three air blocks above the sand; the
 * builder stands two north of the sand. A second, identical bank four east is the owner's oracle.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=DoublePlant --no-build-cache --rerun-tasks}.
 */
public final class CobbieDoublePlantTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.permit(server, "mining", true);
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);

            BlockPos origin = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition()
                    .offset(0, 0, 6));
            Checks checks = new Checks();

            tallPlant(server, origin, Items.SUNFLOWER, "sunflower", checks);
            breakLower(server, origin, "sunflower", Items.SUNFLOWER, true, checks);
            tallPlant(server, origin.offset(6, 0, 0), Items.TALL_GRASS, "tall grass", checks);
            breakLower(server, origin.offset(6, 0, 0), "tall grass", Items.TALL_GRASS, false, checks);
            sugarCaneOnBank(server, origin.offset(12, 0, 0), checks);

            checks.print();
        }
    }

    /**
     * Place a double plant and read both halves back. The owner places the same item from the same
     * stance three east, and the two lower states and the two upper states must agree exactly.
     */
    private static void tallPlant(TestServerContext server, BlockPos square, Item item, String what,
                                  Checks checks) {
        BlockPos oracleSquare = square.east(3);
        BlockPos feet = square.north(2);
        BlockPos oracleFeet = oracleSquare.north(2);
        server.computeOnServer(s -> {
            for (BlockPos air : List.of(square, square.above(), oracleSquare, oracleSquare.above())) {
                s.overworld().setBlockAndUpdate(air, Blocks.AIR.defaultBlockState());
            }
            return null;
        });

        int before = carried(server, item);
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(item, 1));
            return null;
        });
        int stocked = carried(server, item);
        require(stocked == before + 1, what + " fixture expected " + (before + 1)
                + " items, got " + stocked);
        CobbieTestSupport.stand(server, feet);
        String refusal = CobbieTestSupport.offerPlace(server, square, item);
        require(refusal == null, what + " placement was refused — " + refusal);
        try {
            server.waitFor(s -> s.overworld().getBlockState(square).is(blockOf(item))
                    && s.overworld().getBlockState(square.above()).is(blockOf(item)), 400);
        } catch (Throwable failure) {
            throw new AssertionError(what + " did not produce two blockstates at " + square + ": "
                    + CobbieTestSupport.lastReport(server), failure);
        }
        CobbieTestSupport.awaitPlanSettled(server, 400);

        BlockState lower = read(server, square);
        BlockState upper = read(server, square.above());
        require(lower.is(blockOf(item)) && lower.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER,
                what + ": " + square + " reads " + text(lower) + " instead of half=lower");
        require(upper.is(blockOf(item)) && upper.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER,
                what + ": " + square.above() + " reads " + text(upper) + " instead of half=upper");
        require(propertyNames(lower).equals(List.of("half")),
                what + " carries " + propertyNames(lower) + " in 26.3; this class reads only half");
        require(carried(server, item) == stocked - 1, what + " was placed but the stack went from "
                + stocked + " to " + carried(server, item));

        CobbieTestSupport.Spot oracle = new CobbieTestSupport.Spot(oracleSquare, oracleFeet,
                oracleSquare.below(), Direction.UP);
        BlockState byPlayerLower = CobbieTestSupport.playerUseOnBlock(server, oracle, item);
        BlockState byPlayerUpper = read(server, oracleSquare.above());
        require(lower.equals(byPlayerLower), what + ": the owner's own click at " + oracleSquare
                + " built " + text(byPlayerLower) + " and he built " + text(lower));
        require(upper.equals(byPlayerUpper), what + ": the owner's own click left "
                + text(byPlayerUpper) + " above and he left " + text(upper));
        checks.passed(what + " on grass is " + text(lower) + " + " + text(upper)
                + " (owner's click: " + text(byPlayerLower) + " + " + text(byPlayerUpper)
                + "; properties " + propertyNames(lower) + ")");
    }

    /**
     * Break the lower half through the {@code mine} verb and read both squares back. For the
     * sunflower the loot table names {@code half=lower}, so the same one item must come back; tall
     * grass is not asserted for its drop, only for the removal, because its loot table is seeds or
     * shears, not itself.
     */
    private static void breakLower(TestServerContext server, BlockPos square, String what, Item item,
                                   boolean assertDrop, Checks checks) {
        String blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(blockOf(item)).toString();
        int stocked = carried(server, item);
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("break the " + what + " so the pair goes",
                        List.of(new ActionIntent(ActionVocabulary.MINE, blockId,
                                square.getX(), square.getY(), square.getZ(), ""))));
        require(refusal == null, "mining the " + what + "'s lower half was refused — " + refusal);
        try {
            server.waitFor(s -> s.overworld().getBlockState(square).isAir()
                    && s.overworld().getBlockState(square.above()).isAir(), 400);
        } catch (Throwable failure) {
            throw new AssertionError("breaking the " + what + "'s lower half left "
                    + text(read(server, square)) + " and " + text(read(server, square.above()))
                    + " instead of two air blocks: " + CobbieTestSupport.lastReport(server), failure);
        }
        CobbieTestSupport.awaitPlanSettled(server, 400);
        require(read(server, square).isAir() && read(server, square.above()).isAir(),
                "the " + what + " left a block behind after the break");
        if (assertDrop) {
            require(carried(server, item) == stocked + 1,
                    "the sunflower's lower half should return one item; the bag went " + stocked
                            + " -> " + carried(server, item));
        }
        checks.passed("breaking the " + what + "'s lower half leaves " + square + " and "
                + square.above() + " air" + (assertDrop ? " and returns one sunflower" : "")
                + " — " + CobbieTestSupport.lastReport(server));
    }

    /**
     * Sugar cane on a sand bank with water beside the sand, stacked to the height the game grows (3),
     * with the owner's own click placing the identical three-block column on an identical bank four
     * east. The fourth placement is the game's answer, compared with the game's own
     * {@code canSurvive} predicate rather than with a rule from here.
     */
    private static void sugarCaneOnBank(TestServerContext server, BlockPos bank, Checks checks) {
        BlockPos oracleBank = bank.east(4);
        BlockPos feet = bank.north(2);
        BlockPos oracleFeet = oracleBank.north(2);
        server.computeOnServer(s -> {
            buildBank(s, bank);
            buildBank(s, oracleBank);
            return null;
        });

        int stocked = carried(server, "minecraft:sugar_cane");
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.SUGAR_CANE, 3));
            return null;
        });
        require(carried(server, "minecraft:sugar_cane") == stocked + 3,
                "sugar-cane fixture expected three items in the bag");
        CobbieTestSupport.stand(server, feet);

        for (int level = 0; level < 3; level++) {
            BlockPos target = bank.above(level);
            int before = carried(server, "minecraft:sugar_cane");
            String refusal = CobbieTestSupport.offerPlace(server, target, Items.SUGAR_CANE);
            require(refusal == null, "sugar cane at +" + level + " was refused — " + refusal);
            int at = level;
            try {
                server.waitFor(s -> s.overworld().getBlockState(target).is(Blocks.SUGAR_CANE), 200);
            } catch (Throwable failure) {
                throw new AssertionError("sugar cane did not stack at +" + at + " on the sand bank: "
                        + CobbieTestSupport.lastReport(server), failure);
            }
            CobbieTestSupport.awaitPlanSettled(server, 200);
            BlockState placed = read(server, target);
            require(placed.is(Blocks.SUGAR_CANE), "sugar cane +" + level + " reads " + text(placed));
            require(placed.getValue(SugarCaneBlock.AGE) == 0,
                    "sugar cane +" + level + " reads " + text(placed) + " instead of age=0");
            require(carried(server, "minecraft:sugar_cane") == before - 1,
                    "sugar cane +" + level + " did not consume exactly one item");

            BlockPos clicked = level == 0 ? oracleBank.below() : oracleBank.above(level - 1);
            CobbieTestSupport.Spot oracle = new CobbieTestSupport.Spot(oracleBank.above(level),
                    oracleFeet, clicked, Direction.UP);
            BlockState byPlayer = CobbieTestSupport.playerUseOnBlock(server, oracle, Items.SUGAR_CANE);
            require(placed.equals(byPlayer), "sugar cane +" + level + ": the owner's own click at "
                    + oracleBank.above(level) + " built " + text(byPlayer) + " and he built " + text(placed));
            checks.passed("sugar cane +" + level + " on sand beside water is " + text(placed)
                    + " (owner's click agrees)");
        }

        BlockPos fourth = bank.above(3);
        server.computeOnServer(s -> {
            s.overworld().setBlockAndUpdate(fourth, Blocks.AIR.defaultBlockState());
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.SUGAR_CANE, 1));
            return null;
        });
        boolean survives = server.computeOnServer(s ->
                Blocks.SUGAR_CANE.defaultBlockState().canSurvive(s.overworld(), fourth));
        String refusal = CobbieTestSupport.offerPlace(server, fourth, Items.SUGAR_CANE);
        boolean placed = false;
        if (refusal == null) {
            CobbieTestSupport.awaitPlanSettled(server, 200);
            placed = read(server, fourth).is(Blocks.SUGAR_CANE);
        }
        require(placed == survives, "the fourth sugar cane's placement (" + placed
                + ") disagreed with the game's own canSurvive (" + survives + "): "
                + (refusal == null ? CobbieTestSupport.lastReport(server) : refusal));
        checks.passed("sugar cane four-high: canSurvive=" + survives + ", placed=" + placed
                + (placed ? " (the jar's growth cap is 3: SugarCaneBlock.randomTick stops at height >= 3)"
                        : " (refused: " + refusal + ")"));
    }

    private static void buildBank(net.minecraft.server.MinecraftServer server, BlockPos bank) {
        var level = server.overworld();
        for (int dy = 0; dy <= 3; dy++) {
            level.setBlockAndUpdate(bank.above(dy), Blocks.AIR.defaultBlockState());
        }
        level.setBlockAndUpdate(bank.below(), Blocks.SAND.defaultBlockState());
        level.setBlockAndUpdate(bank.below().east(), Blocks.WATER.defaultBlockState());
    }

    private static net.minecraft.world.level.block.Block blockOf(Item item) {
        return net.minecraft.world.level.block.Block.byItem(item);
    }

    private static List<String> propertyNames(BlockState state) {
        List<String> names = new ArrayList<>();
        state.getProperties().forEach(property -> names.add(property.getName()));
        return names;
    }

    private static BlockState read(TestServerContext server, BlockPos pos) {
        return server.computeOnServer(s -> s.overworld().getBlockState(pos));
    }

    private static String text(BlockState state) {
        return CobbieTestSupport.stateText(state);
    }

    private static int carried(TestServerContext server, String id) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(cobbie -> cobbie.countItem(id)).orElse(-1));
    }

    private static int carried(TestServerContext server, Item item) {
        return carried(server, net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString());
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
            System.out.println("[gametest] double-plant row " + total + ": " + line);
        }

        void print() {
            System.out.println("[gametest] double-plant row: " + passed + " of " + total
                    + " in-game cases passed — sunflower half=lower + half=upper, break lower removes both, "
                    + "tall grass half=lower + half=upper, break lower removes both, "
                    + "sugar cane age=0 stacked three high on sand beside water, fourth placement recorded");
        }
    }
}
