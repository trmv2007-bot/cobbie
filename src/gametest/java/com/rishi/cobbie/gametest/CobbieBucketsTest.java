package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.movement.Sneaking;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The empty bucket's two jobs: taking a source back out of the world, and putting lava down without
 * standing in it.
 *
 * <p>Every click is the game's. {@code BucketItem.use} in this version raycasts the fluid from the
 * actor's eye ({@code getFluidContext()} is {@code SOURCE_ONLY} for an empty bucket), finds the
 * {@code BucketPickup} block and asks it for its stack; that is what these cases read back. The
 * lava half is the same click plus the one thing the map's row says is the hard part: the hazard
 * guard has to treat the lava he just placed as a hazard, not as a floor he may stand on. So the
 * lava is placed into a one-block pit under his own feet-neighbour, where the guard's own
 * "lava below the square beside me" branch is what has to fire.
 *
 * <p>The lava is in a pit rather than poured over open ground on purpose: a poured source spreads
 * toward the body that placed it, and a fixture where the test burns him before it can read the
 * sneak reason would be a red about the fixture, not the guard.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Buckets}.
 */
public final class CobbieBucketsTest implements FabricClientGameTest {

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
				Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
			CobbieTestSupport.awaitWorld(context);
			TestServerContext server = world.getServer();
			CobbieTestSupport.spawn(context, server);
			// The `use` verb sits under the owner's building switch (`CobbieConfig.permits`), and the
			// switch is process-wide state the harness keeps for the whole run. The first read of this
			// class came back "my owner has not allowed that" — the fixture had never flipped it.
			CobbieTestSupport.permit(server, "building", true);
			CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
			BlockPos base = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());

			picksWaterBackUp(server, base);
			placesLavaAndTreatsItAsAHazard(server, base);
		}
	}

	// ------------------------------------------------------------------
	// Water: the source leaves the world and turns up in his bucket
	// ------------------------------------------------------------------

	private static void picksWaterBackUp(TestServerContext server, BlockPos base) {
		BlockPos water = base.east(3);
		CobbieRangedSupport.ownerAside(server, base);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.standAt(server, base);
		CobbieTestSupport.command(server, "cobbie stay");
		server.computeOnServer(s -> {
			CobbieTestSupport.command(s, "setblock " + water.getX() + " " + water.getY() + " "
					+ water.getZ() + " minecraft:water");
			CobbieRangedSupport.body(s).addItem(new ItemStack(Items.BUCKET, 1));
			return null;
		});
		String before = state(server, water);

		String refused = use(server, "bucket", water, "");
		if (refused != null) throw new AssertionError("the water pickup was refused outright: " + refused);
		CobbieTestSupport.awaitPlanSettled(server, 200);

		int filled = CobbieRangedSupport.count(server, "minecraft:water_bucket");
		require(filled == 1, "no water bucket after the pickup, he holds "
				+ CobbieRangedSupport.count(server, "minecraft:water_bucket") + " water bucket(s) and "
				+ CobbieRangedSupport.count(server, "minecraft:bucket") + " empty one(s); "
				+ CobbieRangedSupport.bag(server) + "; " + CobbieTestSupport.lastReport(server));
		require(CobbieRangedSupport.count(server, "minecraft:bucket") == 0,
				"the empty bucket was not spent into the filled one: " + CobbieRangedSupport.bag(server));
		String after = state(server, water);
		require(server.computeOnServer(s -> !s.overworld().getBlockState(water).getFluidState().isSource()),
				"the water source is still in the world: " + after);
		System.out.println("[buckets] water pickup: " + water.toShortString() + " " + before + " -> " + after
				+ ", bucket filled, empty bucket spent");
	}

	// ------------------------------------------------------------------
	// Lava: place it, read the blockstate, read the guard, take it back
	// ------------------------------------------------------------------

	private static void placesLavaAndTreatsItAsAHazard(TestServerContext server, BlockPos base) {
		int ground = base.getY();
		// The world's surface is the grass at ground-1, so his feet are on ground. A one-layer fill at
		// `ground` would put stone in the block his own feet occupy — the first fixture teleported him
		// to ground+1 before there was a floor under it, he fell back to ground, and the fill then
		// walled him in. Two layers first, stand him on top afterwards: his feet at ground+1, the pit
		// at ground, and the block he clicks (the pit's floor) at ground-1.
		BlockPos pit = base.east(1);
		BlockPos click = pit.below();
		CobbieRangedSupport.reset(server);
		CobbieTestSupport.command(server, "cobbie stay");
		ownerAt(server, base.east(30));
		server.computeOnServer(s -> {
			CobbieTestSupport.command(s, "fill " + (base.getX() - 1) + " " + (ground - 1) + " " + (base.getZ() - 1)
					+ " " + (base.getX() + 6) + " " + ground + " " + (base.getZ() + 1) + " minecraft:stone");
			CobbieTestSupport.command(s, "setblock " + pit.getX() + " " + pit.getY() + " " + pit.getZ()
					+ " minecraft:air");
			return null;
		});
		CobbieRangedSupport.standAt(server, base.above());
		server.computeOnServer(s -> {
			CobbieRangedSupport.body(s).addItem(new ItemStack(Items.LAVA_BUCKET, 1));
			return null;
		});
		CobbieTestSupport.elapsed(server, 2);

		String refused = use(server, "lava_bucket", click, "");
		if (refused != null) throw new AssertionError("the lava placement was refused with the owner "
				+ "30 blocks clear: " + refused);
		// Where the game put it is read back, not predicted: the click decides a face and the face
		// decides a block, and the state that matters is the source's own.
		BlockPos source = awaitLavaSource(server, pit, 200);
		String lavaState = state(server, source);
		boolean inLavaAtPlacement = server.computeOnServer(s -> s.overworld().getBlockState(
				CobbieRangedSupport.body(s).blockPosition()).getFluidState().is(FluidTags.LAVA));
		require(CobbieRangedSupport.count(server, "minecraft:lava_bucket") == 0,
				"the lava bucket was not spent: " + CobbieRangedSupport.bag(server));
		require(CobbieRangedSupport.count(server, "minecraft:bucket") == 1,
				"the spent lava bucket did not come back empty: " + CobbieRangedSupport.bag(server));

		// The hazard half: the source stands beside him, so the body has to take the sneaking pose
		// for the HAZARD reason — the same hazardBeside() branch that reads world lava, now reading a
		// block his own click put there.
		CobbieTestSupport.elapsed(server, 4);
		boolean shift = server.computeOnServer(s -> CobbieRangedSupport.body(s).isShiftKeyDown());
		Sneaking.Why why = server.computeOnServer(s -> CobbieRangedSupport.body(s).sneakReason());
		require(!inLavaAtPlacement, "the lava was placed in the block he is standing in");
		require(shift && why == Sneaking.Why.HAZARD,
				"the lava he just placed was not read as a hazard: shift=" + shift + " reason=" + why
						+ " (" + describe(server) + "), source at " + source.toShortString() + " " + lavaState);

		// And the planner must not treat the lava column as a floor: a path across the platform has
		// to go around it rather than stand on it.
		String pathReport = server.computeOnServer(s -> {
			CobbieEntity cobbie = CobbieRangedSupport.body(s);
			Path path = cobbie.getNavigation().createPath(base.east(6).above(), 1);
			if (path == null) return "null";
			int over = 0;
			StringBuilder nodes = new StringBuilder();
			for (int i = 0; i < path.getNodeCount(); i++) {
				Node node = path.getNode(i);
				BlockPos at = new BlockPos(node.x, node.y, node.z);
				nodes.append(at.toShortString()).append(' ');
				if (s.overworld().getBlockState(at.below()).getFluidState().is(FluidTags.LAVA)
						|| s.overworld().getBlockState(at).getFluidState().is(FluidTags.LAVA)) over++;
			}
			return path.getNodeCount() + "|" + over + "|" + nodes;
		});
		String[] parts = pathReport.split("\\|", 3);
		require(!parts[0].equals("null"), "no path across the platform at all");
		require(Integer.parseInt(parts[1]) == 0,
				"the path to the far side of the platform stands on the lava it placed at "
						+ source.toShortString() + " (" + parts[1] + " of " + parts[0] + " nodes): " + parts[2]);
		System.out.println("[buckets] lava placed: " + lavaState + " at " + source.toShortString()
				+ ", he stands at " + server.computeOnServer(s -> CobbieRangedSupport.body(s).blockPosition()
				.toShortString()) + ", shift=" + shift + " reason=" + why + ", the "
				+ parts[0] + "-node path goes around it");

		// The pickup: the same empty bucket takes the source back out of the world.
		String refusedPickup = use(server, "bucket", source, "");
		if (refusedPickup != null) {
			throw new AssertionError("the lava pickup was refused outright: " + refusedPickup);
		}
		CobbieTestSupport.awaitPlanSettled(server, 200);
		int filled = CobbieRangedSupport.count(server, "minecraft:lava_bucket");
		require(filled == 1, "no lava bucket after the pickup, he holds "
				+ CobbieRangedSupport.count(server, "minecraft:lava_bucket") + " lava bucket(s) and "
				+ CobbieRangedSupport.count(server, "minecraft:bucket") + " empty one(s); "
				+ CobbieRangedSupport.bag(server) + "; " + CobbieTestSupport.lastReport(server));
		String after = state(server, source);
		require(server.computeOnServer(s -> !s.overworld().getBlockState(source).getFluidState().isSource()),
				"the lava source is still in the world: " + after);
		System.out.println("[buckets] lava pickup: " + source.toShortString() + " " + lavaState + " -> "
				+ after + ", one lava bucket held");
	}

	// ------------------------------------------------------------------
	// Fixtures and reads
	// ------------------------------------------------------------------

	private static String use(TestServerContext server, String item, BlockPos at, String mob) {
		return server.computeOnServer(s -> CobbieRangedSupport.body(s).offerPlan(
				"use my " + item, List.of(new ActionIntent(ActionVocabulary.USE, item,
						at.getX(), at.getY(), at.getZ(), mob))));
	}

	private static void ownerAt(TestServerContext server, BlockPos feet) {
		server.computeOnServer(s -> {
			ServerPlayer owner = CobbieTestSupport.owner(s);
			owner.teleportTo(s.overworld(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5,
					Set.of(), 0.0f, 0.0f, true);
			return null;
		});
		CobbieTestSupport.elapsed(server, 2);
	}

	/** Wait for the nearest lava source the click left behind, and hand back where it is. */
	private static BlockPos awaitLavaSource(TestServerContext server, BlockPos near, int ticks) {
		BlockPos[] found = {null};
		try {
			server.waitFor(s -> {
				BlockPos best = null;
				for (BlockPos p : BlockPos.betweenClosed(near.offset(-5, -5, -5), near.offset(5, 5, 5))) {
					if (!s.overworld().getBlockState(p).getFluidState().is(FluidTags.LAVA)) continue;
					if (!s.overworld().getBlockState(p).getFluidState().isSource()) continue;
					if (best == null || p.distSqr(near) < best.distSqr(near)) best = p.immutable();
				}
				found[0] = best;
				return best != null;
			}, ticks);
		} catch (Throwable failure) {
			throw new AssertionError("no lava source appeared near " + near.toShortString() + "; lava there: "
					+ lavaAround(server, near) + "; he is " + describe(server) + "; "
					+ CobbieTestSupport.lastReport(server), failure);
		}
		return found[0];
	}

	private static String lavaAround(TestServerContext server, BlockPos near) {
		return server.computeOnServer(s -> {
			StringBuilder out = new StringBuilder();
			for (BlockPos p : BlockPos.betweenClosed(near.offset(-5, -5, -5), near.offset(5, 5, 5))) {
				if (!s.overworld().getBlockState(p).getFluidState().is(FluidTags.LAVA)) continue;
				out.append(p.toShortString()).append('=').append(s.overworld().getBlockState(p)).append(' ');
			}
			return out.length() == 0 ? "none" : out.toString();
		});
	}

	private static String state(TestServerContext server, BlockPos at) {
		return server.computeOnServer(s -> s.overworld().getBlockState(at).toString()
				+ " fluid=" + s.overworld().getFluidState(at));
	}

	private static String describe(TestServerContext server) {
		return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
				.map(c -> "at " + c.blockPosition().toShortString()
						+ " health=" + c.getHealth() + " onGround=" + c.onGround())
				.orElse("no companion"));
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
