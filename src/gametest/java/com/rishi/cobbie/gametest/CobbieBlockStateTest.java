package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Placement is a blockstate, not a block appearing.
 *
 * <p>Every block this mod can be asked to place and that carries state from the click — stairs, slabs,
 * torches, doors, beds, signs, chests, ladders — is placed twice here: once by <b>the owner</b>, a real
 * player standing in a named spot and clicking a named face, and once by <b>Cobbie</b> from the same
 * spot on an identical square a few blocks away. The two blockstates have to agree, property by
 * property, and the properties that matter ({@code facing}, {@code half}, {@code type},
 * {@code attachment}, {@code rotation}, {@code part}, {@code hinge}) are also asserted by name so a
 * failure says which one is wrong rather than "the states differ".
 *
 * <p>Why the oracle instead of a table of expectations: the answer <em>is</em> the game's. A stair's
 * facing, a chest's facing and a bed's head are decided by vanilla from the clicker's yaw and the face
 * he clicked, and the rules differ between blocks — the stair faces the way the player looks, the chest
 * faces the player, the bed's head goes away from him. Writing those three rules into the test would be
 * my reading of the game; asking the game, with a real player's right-click, is the thing itself. The
 * named properties are the second witness, so the oracle cannot make a broken state look right by
 * agreeing with itself.
 *
 * <p>Until 0.83.0 the placement path wrote the block into the world itself — {@code setBlock} with a
 * state built from {@code defaultBlockState()} and one guessed {@code facing} — so all of this passed
 * as "a block is there" and none of it was true: the facing was the mirror of the game's, and the
 * half, type, attachment, rotation and part every one of these blocks needs were simply missing.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=BlockState}.
 */
public final class CobbieBlockStateTest implements FabricClientGameTest {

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

            // Feet height on the flat world, and a strip of lanes to the owner's south: each case owns
            // six blocks of it, with the oracle square three east of the subject's.
            int feet = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition().getY());
            BlockPos origin = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition()
                    .offset(0, 0, 6));
            Lanes lanes = new Lanes(feet, origin);

            // 1. Stairs: the half they sit on, and the way they face.
            expect(server, lanes, "oak stairs", Items.OAK_STAIRS, "minecraft:oak_stairs",
                    Map.of("facing", "south", "half", "bottom"), true);

            // 2. Slab: which half of the square it fills. A click at the middle of a face is the
            //    bottom half — the top half needs a click in the upper part of a side, which is a finer
            //    aim than a right-click at a block carries, for him and for a player alike.
            expect(server, lanes, "stone slab", Items.STONE_SLAB, "minecraft:stone_slab",
                    Map.of("type", "bottom"), true);

            // 3. A torch on the floor, and 4. the same torch on a wall. In 26.3 the floor/wall
            //    distinction is two blocks rather than a property — a floor torch carries no state at all
            //    and a wall torch carries only its facing — so the block id is the attachment claim here,
            //    and the facing is the property that comes from the face that was clicked.
            expect(server, lanes, "torch on the ground", Items.TORCH, "minecraft:torch",
                    Map.of(), true);
            expect(server, lanes, "torch on a wall", Items.TORCH, "minecraft:wall_torch",
                    Map.of("facing", "south"), false);

            // 5. A ladder hung on the same wall: it faces away from the wall, toward whoever placed it.
            expect(server, lanes, "ladder on a wall", Items.LADDER, "minecraft:ladder",
                    Map.of("facing", "south"), false);

            // 6. A door: both halves, the same facing, and the hinge the game picks.
            expect(server, lanes, "oak door", Items.OAK_DOOR, "minecraft:oak_door",
                    Map.of("half", "lower", "facing", "south"), true);

            // 7. A bed: the foot where he was asked to build, the head where the game puts it.
            expect(server, lanes, "white bed", Items.BED.white(), "minecraft:white_bed",
                    Map.of("part", "foot", "facing", "south"), true);

            // 8. A standing sign: the rotation that points it at the placer. The block id is the claim
            //    here — a sign clicked on a wall would be oak_wall_sign with a facing instead.
            expect(server, lanes, "oak sign", Items.OAK_SIGN, "minecraft:oak_sign",
                    Map.of("rotation", "8"), true);

            // 9. A chest: it faces the player who placed it, which is the opposite direction from the
            //    stair's — one more reason the answer has to come from the game and not from a rule.
            expect(server, lanes, "chest", Items.CHEST, "minecraft:chest",
                    Map.of("facing", "north", "type", "single"), true);

            // 10. The control: a block with no state at all, so "nothing to assert" is proved rather
            //     than assumed, and the stack still shrinks by exactly one.
            expect(server, lanes, "dirt", Items.DIRT, "minecraft:dirt", Map.of(), true);
            saplingPlacementShrinksBag(server, lanes);
            doubleSlabMerges(server, lanes);
            topSlabMerges(server, lanes);
            expect(server, lanes, "sunflower", Items.SUNFLOWER, "minecraft:sunflower",
                    Map.of("half", "lower"), true);
            hangingLanternUsesVanillaSurvivalRules(server);
            wallSignUsesAlternateBlockSurvival(server);
            ceilingHangingSignUsesVanillaSupport(server);
            sugarCaneOnBankUsesVanillaSupport(server);
            unsupportedAttachedBlocksAreRefused(server);
            ceilingOnlyDoesNotSupportStandingBlocks(server);

            System.out.println("[gametest] blockstate ok: " + lanes.count
                    + " placements match the owner's own right-click, property by property"
                    + " (stairs, slab, torch on floor and on wall, ladder, door both halves, bed both"
                    + " halves, sign, chest, dirt, oak sapling, double slab, sunflower both halves);"
                    + " hanging lantern, wall sign and unsupported-support refusals also passed");
        }
    }

    private static void saplingPlacementShrinksBag(TestServerContext server, Lanes lanes) {
        CobbieTestSupport.Spot subject = lanes.next(server, true, false);
        CobbieTestSupport.Spot oracle = subject.moved(Lanes.OracleDistance, 0);
        BlockState byPlayer = CobbieTestSupport.playerUseOnBlock(server, oracle, Items.OAK_SAPLING);
        if (byPlayer.isAir()) {
            throw new AssertionError("oak sapling: the owner's own right-click placed nothing at "
                    + oracle.square() + " either, so this case cannot be measured");
        }
        int before = carried(server, "minecraft:oak_sapling");
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.OAK_SAPLING, 2));
            return null;
        });
        int stocked = carried(server, "minecraft:oak_sapling");
        if (stocked != before + 2) {
            throw new AssertionError("oak sapling fixture expected " + (before + 2)
                    + " saplings, got " + stocked);
        }
        CobbieTestSupport.stand(server, subject.feet());
        String refusal = CobbieTestSupport.offerPlace(server, subject.square(), Items.OAK_SAPLING);
        if (refusal != null) throw new AssertionError("oak sapling: the plan was refused — " + refusal);
        try {
            server.waitFor(s -> s.overworld().getBlockState(subject.square()).is(Blocks.OAK_SAPLING), 400);
        } catch (Throwable ignored) {
            // the state and plan report below carry the failure
        }
        CobbieTestSupport.awaitPlanSettled(server, 400);
        BlockState placed = server.computeOnServer(s -> s.overworld().getBlockState(subject.square()));
        if (!placed.is(Blocks.OAK_SAPLING)) {
            throw new AssertionError("oak sapling: nothing was placed at " + subject.square() + ". "
                    + CobbieTestSupport.lastReport(server));
        }
        if (!placed.equals(byPlayer)) {
            throw new AssertionError("oak sapling: a player standing where he stood gets "
                    + CobbieTestSupport.stateText(byPlayer) + ", and he built "
                    + CobbieTestSupport.stateText(placed) + ". " + CobbieTestSupport.lastReport(server));
        }
        String text = server.computeOnServer(s -> CobbieTestSupport.stateText(
                s.overworld().getBlockState(subject.square())));
        if (!text.contains("stage=0")) {
            throw new AssertionError("oak sapling: " + subject.square() + " should read stage=0 and reads "
                    + text);
        }
        int after = carried(server, "minecraft:oak_sapling");
        if (after != stocked - 1) {
            throw new AssertionError("oak sapling placed but the stack went from " + stocked + " to " + after);
        }
        lanes.count++;
    }

    private static void doubleSlabMerges(TestServerContext server, Lanes lanes) {
        CobbieTestSupport.Spot subject = lanes.next(server, true, false);
        CobbieTestSupport.Spot oracle = subject.moved(Lanes.OracleDistance, 0);
        CobbieTestSupport.placedLikeAPlayer(server, "stone slab", Items.STONE_SLAB, subject, oracle,
                "minecraft:stone_slab", Map.of("type", "bottom"));
        lanes.count++;

        int before = carried(server, "minecraft:stone_slab");
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.STONE_SLAB, 1));
            return null;
        });
        int stocked = carried(server, "minecraft:stone_slab");
        if (stocked != before + 1) {
            throw new AssertionError("second-slab fixture expected " + (before + 1)
                    + " stone slabs, got " + stocked);
        }
        CobbieTestSupport.stand(server, subject.feet());
        String refusal = CobbieTestSupport.offerPlace(server, subject.square(), Items.STONE_SLAB);
        if (refusal != null) {
            throw new AssertionError("second slab on the same square was refused — " + refusal);
        }
        try {
            server.waitFor(s -> {
                BlockState state = s.overworld().getBlockState(subject.square());
                return state.is(Blocks.STONE_SLAB) && state.getValue(SlabBlock.TYPE) == SlabType.DOUBLE;
            }, 400);
        } catch (Throwable t) {
            throw new AssertionError("two slabs did not become a double slab at " + subject.square()
                    + ": " + CobbieTestSupport.lastReport(server), t);
        }
        CobbieTestSupport.awaitPlanSettled(server, 400);
        BlockState placed = server.computeOnServer(s -> s.overworld().getBlockState(subject.square()));
        if (!placed.is(Blocks.STONE_SLAB) || placed.getValue(SlabBlock.TYPE) != SlabType.DOUBLE) {
            throw new AssertionError("second slab left " + CobbieTestSupport.stateText(placed)
                    + " instead of minecraft:stone_slab[type=double]");
        }
        if (!server.computeOnServer(s -> s.overworld().getBlockState(subject.square().above()).isAir())) {
            throw new AssertionError("bottom-slab merge left a stray slab above the target");
        }
        int after = carried(server, "minecraft:stone_slab");
        if (after != stocked - 1) {
            throw new AssertionError("double slab placed but the stack went from " + stocked + " to " + after);
        }
    }

    private static void topSlabMerges(TestServerContext server, Lanes lanes) {
        CobbieTestSupport.Spot subject = lanes.next(server, true, false);
        server.computeOnServer(s -> {
            CobbieTestSupport.command(s, "setblock " + subject.square().getX() + " "
                    + subject.square().getY() + " " + subject.square().getZ()
                    + " minecraft:stone_slab[type=top]");
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.STONE_SLAB, 1));
            return null;
        });
        int stocked = carried(server, "minecraft:stone_slab");
        CobbieTestSupport.stand(server, subject.feet());
        String refusal = CobbieTestSupport.offerPlace(server, subject.square(), Items.STONE_SLAB);
        if (refusal != null) throw new AssertionError("top-slab merge was refused — " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 400);
        BlockState placed = server.computeOnServer(s -> s.overworld().getBlockState(subject.square()));
        if (!placed.is(Blocks.STONE_SLAB) || placed.getValue(SlabBlock.TYPE) != SlabType.DOUBLE) {
            throw new AssertionError("top-slab merge left " + CobbieTestSupport.stateText(placed)
                    + " instead of minecraft:stone_slab[type=double]: " + CobbieTestSupport.lastReport(server));
        }
        if (!server.computeOnServer(s -> s.overworld().getBlockState(subject.square().above()).isAir())) {
            throw new AssertionError("top-slab merge left a stray slab above the target");
        }
        if (carried(server, "minecraft:stone_slab") != stocked - 1) {
            throw new AssertionError("top-slab merge did not consume exactly one slab");
        }
    }

    private static int carried(TestServerContext server, String id) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(cobbie -> cobbie.countItem(id)).orElse(-1));
    }

    private static void hangingLanternUsesVanillaSurvivalRules(TestServerContext server) {
        BlockPos target = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            for (net.minecraft.core.Direction direction : List.of(net.minecraft.core.Direction.EAST,
                    net.minecraft.core.Direction.WEST, net.minecraft.core.Direction.NORTH,
                    net.minecraft.core.Direction.SOUTH)) {
                BlockPos candidate = cobbie.blockPosition().relative(direction, 2);
                for (BlockPos clearing : List.of(candidate, candidate.below())) {
                    s.overworld().setBlockAndUpdate(clearing, Blocks.AIR.defaultBlockState());
                }
                BlockPos support = candidate.above();
                s.overworld().setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
                var lantern = Blocks.LANTERN.defaultBlockState().setValue(
                        net.minecraft.world.level.block.LanternBlock.HANGING, true);
                if (lantern.canSurvive(s.overworld(), candidate)) {
                    cobbie.addItem(new ItemStack(Items.LANTERN, 1));
                    return candidate;
                }
            }
            throw new AssertionError("Could not build a vanilla-valid hanging lantern fixture");
        });
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("place a hanging lantern", List.of(new ActionIntent(
                        ActionVocabulary.PLACE, "minecraft:lantern", target.getX(), target.getY(),
                        target.getZ(), ""))));
        if (refusal != null) throw new AssertionError("Vanilla-valid lantern was refused: " + refusal);
        try {
            server.waitFor(s -> {
                var plan = CobbieTestSupport.cobbie(s).orElseThrow().lastPlan();
                return plan != null && plan.isFinished();
            }, 120);
        } catch (Throwable failure) {
            throw new AssertionError("Lantern placement did not settle", failure);
        }
        String state = server.computeOnServer(s -> {
            var plan = CobbieTestSupport.cobbie(s).orElseThrow().lastPlan();
            return plan.status() + ": " + plan.report();
        });
        if (!state.startsWith("COMPLETED")) throw new AssertionError("Lantern placement failed: " + state);
        if (!server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.LANTERN))) {
            throw new AssertionError("Vanilla-valid lantern did not appear at " + target);
        }
        if (!server.computeOnServer(s -> s.overworld().getBlockState(target)
                .getValue(net.minecraft.world.level.block.LanternBlock.HANGING))) {
            throw new AssertionError("The lantern was placed standing instead of hanging from the ceiling");
        }
    }

    private static void wallSignUsesAlternateBlockSurvival(TestServerContext server) {
        BlockPos target = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            for (net.minecraft.core.Direction direction : List.of(net.minecraft.core.Direction.EAST,
                    net.minecraft.core.Direction.WEST, net.minecraft.core.Direction.NORTH,
                    net.minecraft.core.Direction.SOUTH)) {
                BlockPos candidate = cobbie.blockPosition().relative(direction, 2);
                for (BlockPos clearing : List.of(candidate, candidate.below(), candidate.above())) {
                    s.overworld().setBlockAndUpdate(clearing, Blocks.AIR.defaultBlockState());
                }
                s.overworld().setBlockAndUpdate(candidate.south(), Blocks.STONE.defaultBlockState());
                if (Blocks.OAK_WALL_SIGN.defaultBlockState().canSurvive(s.overworld(), candidate)) {
                    cobbie.addItem(new ItemStack(Items.OAK_SIGN, 1));
                    return candidate;
                }
            }
            throw new AssertionError("Could not build a vanilla-valid wall sign fixture");
        });
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("place a wall sign", List.of(new ActionIntent(
                        ActionVocabulary.PLACE, "minecraft:oak_sign", target.getX(), target.getY(),
                        target.getZ(), ""))));
        if (refusal != null) throw new AssertionError("Vanilla-valid wall sign was refused: " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 120);
        if (!server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.OAK_WALL_SIGN))) {
            throw new AssertionError("The sign item did not place its vanilla wall variant: "
                    + CobbieTestSupport.lastReport(server));
        }
    }

    private static void ceilingHangingSignUsesVanillaSupport(TestServerContext server) {
        BlockPos target = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos candidate = cobbie.blockPosition().east(2);
            for (BlockPos clearing : List.of(candidate, candidate.below(), candidate.north(),
                    candidate.south(), candidate.east(), candidate.west())) {
                s.overworld().setBlockAndUpdate(clearing, Blocks.AIR.defaultBlockState());
            }
            s.overworld().setBlockAndUpdate(candidate.above(), Blocks.STONE.defaultBlockState());
            cobbie.addItem(new ItemStack(Items.OAK_HANGING_SIGN, 1));
            return candidate;
        });
        if (!server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .canPlace("minecraft:oak_hanging_sign", target))) {
            throw new AssertionError("Vanilla-valid ceiling hanging sign was refused");
        }
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("place a hanging sign", List.of(new ActionIntent(
                        ActionVocabulary.PLACE, "minecraft:oak_hanging_sign", target.getX(), target.getY(),
                        target.getZ(), ""))));
        if (refusal != null) throw new AssertionError("hanging sign was refused: " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 120);
        if (!server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.OAK_HANGING_SIGN))) {
            throw new AssertionError("The hanging sign did not attach to the ceiling: "
                    + CobbieTestSupport.lastReport(server));
        }
    }

    private static void sugarCaneOnBankUsesVanillaSupport(TestServerContext server) {
        BlockPos target = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos candidate = cobbie.blockPosition().east(2);
            for (BlockPos clearing : List.of(candidate, candidate.above(), candidate.below(),
                    candidate.below().east(), candidate.below().north(), candidate.below().south(),
                    candidate.below().west())) {
                s.overworld().setBlockAndUpdate(clearing, Blocks.AIR.defaultBlockState());
            }
            s.overworld().setBlockAndUpdate(candidate.below(), Blocks.DIRT.defaultBlockState());
            s.overworld().setBlockAndUpdate(candidate.below().east(), Blocks.WATER.defaultBlockState());
            if (!Blocks.SUGAR_CANE.defaultBlockState().canSurvive(s.overworld(), candidate)) {
                throw new AssertionError("Could not build a vanilla-valid sugar cane bank");
            }
            cobbie.addItem(new ItemStack(Items.SUGAR_CANE, 1));
            return candidate;
        });
        int stocked = carried(server, "minecraft:sugar_cane");
        if (!server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .canPlace("minecraft:sugar_cane", target))) {
            throw new AssertionError("Vanilla-valid sugar cane bank was refused");
        }
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("plant sugar cane", List.of(new ActionIntent(
                        ActionVocabulary.PLACE, "minecraft:sugar_cane", target.getX(), target.getY(),
                        target.getZ(), ""))));
        if (refusal != null) throw new AssertionError("sugar cane was refused: " + refusal);
        CobbieTestSupport.awaitPlanSettled(server, 120);
        if (!server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.SUGAR_CANE))) {
            throw new AssertionError("Sugar cane did not grow on the bank: "
                    + CobbieTestSupport.lastReport(server));
        }
        if (carried(server, "minecraft:sugar_cane") != stocked - 1) {
            throw new AssertionError("Sugar cane placement did not consume exactly one item");
        }
    }

    private static void unsupportedAttachedBlocksAreRefused(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos target = cobbie.blockPosition().east(2);
            for (BlockPos clearing : List.of(target, target.below(), target.above(), target.north(),
                    target.south(), target.east(), target.west())) {
                s.overworld().setBlockAndUpdate(clearing, Blocks.AIR.defaultBlockState());
            }
            cobbie.addItem(new ItemStack(Items.LADDER, 1));
            cobbie.addItem(new ItemStack(Items.LANTERN, 1));
            cobbie.addItem(new ItemStack(Items.OAK_SIGN, 1));
            cobbie.addItem(new ItemStack(Items.TORCH, 1));
            cobbie.addItem(new ItemStack(Items.SNOW, 1));
            for (String block : List.of("minecraft:ladder", "minecraft:lantern", "minecraft:oak_sign",
                    "minecraft:torch", "minecraft:snow")) {
                if (cobbie.canPlace(block, target)) {
                    throw new AssertionError("Unsupported " + block + " passed placement preflight");
                }
            }
            return null;
        });
    }

    private static void ceilingOnlyDoesNotSupportStandingBlocks(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos target = cobbie.blockPosition().east(2);
            for (BlockPos clearing : List.of(target, target.below(), target.north(), target.south(),
                    target.east(), target.west())) {
                s.overworld().setBlockAndUpdate(clearing, Blocks.AIR.defaultBlockState());
            }
            s.overworld().setBlockAndUpdate(target.above(), Blocks.STONE.defaultBlockState());
            cobbie.addItem(new ItemStack(Items.LADDER, 1));
            cobbie.addItem(new ItemStack(Items.OAK_SIGN, 1));
            cobbie.addItem(new ItemStack(Items.TORCH, 1));
            for (String block : List.of("minecraft:ladder", "minecraft:oak_sign", "minecraft:torch")) {
                if (cobbie.canPlace(block, target)) {
                    throw new AssertionError("Ceiling-only support let preflight accept standing " + block);
                }
            }
            return null;
        });
    }

    /** Lanes of clear ground, allocated one per case, so no two cases share a square or a neighbour. */
    private static final class Lanes {
        private final int feet;
        private final BlockPos origin;
        private int used;
        int count;

        Lanes(int feet, BlockPos origin) {
            this.feet = feet;
            this.origin = origin;
        }

        /** The next case's subject stance; the oracle is the same stance three blocks east. */
        CobbieTestSupport.Spot next(TestServerContext server, boolean ground, boolean wallNorth) {
            BlockPos square = origin.offset(used * 6, 0, 0);
            used++;
            if (!ground) square = square.above();
            if (wallNorth) CobbieTestSupport.stoneAt(server, square.north());
            CobbieTestSupport.Spot spot;
            if (ground) {
                // Standing on the ground two north of the square, clicking the ground under it.
                spot = new CobbieTestSupport.Spot(square, square.offset(0, 0, -2), square.below(),
                        net.minecraft.core.Direction.UP);
            } else {
                // Standing on the ground two south, clicking the wall's south face: a torch or a
                // ladder at head height is attached to the wall, not to the ground.
                spot = new CobbieTestSupport.Spot(square, square.offset(0, -1, 2), square.north(),
                        net.minecraft.core.Direction.SOUTH);
            }
            if (wallNorth) CobbieTestSupport.stoneAt(server, spot.moved(OracleDistance, 0).clicked());
            return spot;
        }

        private static final int OracleDistance = 3;
    }

    /**
     * Place the same item twice from the same stance, and require the two states to agree.
     *
     * @param named the properties that must read this way, asserted by name as the second witness
     */
    private static void expect(TestServerContext server, Lanes lanes, String what, Item item, String blockId,
            Map<String, String> named, boolean ground) {
        CobbieTestSupport.Spot subject = lanes.next(server, ground, !ground);
        CobbieTestSupport.Spot oracle = subject.moved(Lanes.OracleDistance, 0);
        CobbieTestSupport.placedLikeAPlayer(server, what, item, subject, oracle, blockId, named);
        lanes.count++;
        if (blockId.equals("minecraft:oak_door") || blockId.equals("minecraft:white_bed")) {
            // The other half of each of these is placed by the game beside the square he was asked to
            // build in, and it is part of what was asked for: a door with no top is not a door.
            BlockPos beside = blockId.equals("minecraft:oak_door") ? subject.square().above()
                    : subject.square().south();
            Map<String, String> half = blockId.equals("minecraft:oak_door")
                    ? Map.of("half", "upper", "facing", "south")
                    : Map.of("part", "head", "facing", "south");
            String text = server.computeOnServer(s -> CobbieTestSupport.stateText(s.overworld().getBlockState(beside)));
            if (!text.startsWith(blockId)) {
                throw new AssertionError(what + ": " + beside + " holds " + text + " instead of " + blockId);
            }
            for (Map.Entry<String, String> property : half.entrySet()) {
                if (!text.contains(property.getKey() + "=" + property.getValue())) {
                    throw new AssertionError(what + ": " + beside + " should read " + property.getKey() + "="
                            + property.getValue() + " and reads " + text);
                }
            }
        }
        if (blockId.equals("minecraft:sunflower")) {
            BlockPos upper = subject.square().above();
            String text = server.computeOnServer(s -> CobbieTestSupport.stateText(
                    s.overworld().getBlockState(upper)));
            if (!text.startsWith(blockId) || !text.contains("half=upper")) {
                throw new AssertionError(what + ": " + upper + " should read " + blockId
                        + "[half=upper] and reads " + text);
            }
        }
    }
}
