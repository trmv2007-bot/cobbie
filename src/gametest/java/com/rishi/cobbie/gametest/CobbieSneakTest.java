package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.movement.Sneaking;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;

import java.util.Set;

/**
 * The lip: a sneaking walk stops on the block, and the reason he is sneaking is read off the world.
 *
 * <p>Three reads, on two platforms built for the purpose. The first is the brief's own evidence — a
 * six-block drop, walked at with the owner's word in force, ending with his feet still on the last block
 * of the platform. The second is the same walk with the word withdrawn, which is what makes the first
 * one evidence rather than a coincidence: the same feet, the same target, and he walks off. The third is
 * a platform tall enough that the drop would kill him, with no instruction at all, where the reason
 * reported is {@link Sneaking.Why#DROP} — the automatic half of the rule, not the owner's half.
 *
 * <p>Six blocks is deliberately <em>not</em> lethal at twenty health: the game charges three damage for
 * it, so the automatic rule stays out of the way and the first two reads are about the instruction
 * alone. Twenty-five blocks is twenty-two damage, which is fatal, so the third read cannot be explained
 * by anything but the drop.
 *
 * <p>He is walked with the game's own {@code MoveControl} rather than a path, because a path would route
 * him around the lip and the question here is what his body does when something drives it at the edge.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Sneak}.
 */
public final class CobbieSneakTest implements FabricClientGameTest {

	private static final int LOW_PLATFORM = 6;
	private static final int LETHAL_PLATFORM = 25;

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
				Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
			CobbieTestSupport.awaitWorld(context);
			TestServerContext server = world.getServer();
			CobbieTestSupport.spawn(context, server);

			BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
			int ground = start.getY();

			// ---- the six-block lip, with the owner's word in force ----
			int px = start.getX() + 10;
			int pz = start.getZ() + 10;
			int platformY = ground + LOW_PLATFORM;
			platform(server, px, pz, platformY);
			putHimOn(server, px + 1, platformY, pz + 2);
			CobbieTestSupport.command(server, "cobbie sneak on");
			context.waitTicks(5);

			boolean asked = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
					.map(CobbieEntity::isShiftKeyDown).orElse(false));
			Sneaking.Why why = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
					.map(CobbieEntity::sneakReason).orElse(null));
			if (!asked || why != Sneaking.Why.OWNER) {
				throw new AssertionError("He was told to stay low and his body says shift=" + asked
						+ " reason=" + why + " (" + describe(server) + ")");
			}

			double from = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s)
					.orElseThrow().getX());
			CobbieTestSupport.Walk sneak = CobbieTestSupport.walkAt(server,
					px + 8.5, platformY, pz + 2.5, 120);

			if (sneak.lowest() < platformY - 0.01) {
				throw new AssertionError("A sneaking walk to the lip of a six-block drop went over it: his "
						+ "lowest point was y=" + String.format("%.2f", sneak.lowest()) + " against a platform at "
						+ platformY + " (" + describe(server) + ")");
			}
			if (sneak.farthest() <= from + 1.0) {
				throw new AssertionError("He never walked toward the edge (x " + String.format("%.2f", from)
						+ " -> " + String.format("%.2f", sneak.farthest()) + "), so stopping proves nothing ("
						+ describe(server) + ")");
			}
			// The lip is the last solid column; a body stops with its box still on it, which for a
			// 0.6-wide body means its centre can hang a little past the block edge — the game's own rule
			// stops the movement at the first footprint that would leave support, not at the centre.
			int edgeX = px + 4;
			BlockPos feet = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
					.orElseThrow().blockPosition());
			double atLip = server.computeOnServer(s -> {
				CobbieEntity c = CobbieTestSupport.cobbie(s).orElseThrow();
				return c.getX() - c.getBbWidth() / 2.0;
			});
			boolean onEdgeBlock = feet.getY() == platformY && atLip < edgeX + 1.0
					&& server.computeOnServer(s -> !s.overworld().getBlockState(
							new BlockPos(edgeX, platformY - 1, pz + 2)).isAir());
			if (!onEdgeBlock) {
				throw new AssertionError("He stopped, but not on the last block of the platform: his feet are at "
						+ feet + " with his box starting at x=" + String.format("%.2f", atLip)
						+ " and the lip is the column x=" + edgeX + " (" + describe(server) + ")");
			}
			System.out.println("[gametest] sneak ok: stopped at the lip of a " + LOW_PLATFORM
					+ "-block drop with his feet on the block at x=" + edgeX + " (his box starts at x="
					+ String.format("%.3f", atLip) + ", the block ends at " + (edgeX + 1) + "), y=" + platformY
					+ "; walked from x=" + String.format("%.2f", from) + " to "
					+ String.format("%.2f", sneak.farthest()) + ", lowest y="
					+ String.format("%.2f", sneak.lowest()));

			// ---- the same lip, with the word withdrawn ----
			CobbieTestSupport.command(server, "cobbie sneak off");
			CobbieTestSupport.Walk off = CobbieTestSupport.walkAt(server,
					px + 8.5, platformY, pz + 2.5, 120);
			if (off.lowest() >= platformY - 2.0) {
				throw new AssertionError("With the instruction withdrawn he still would not walk off the "
						+ LOW_PLATFORM + "-block lip (lowest y=" + String.format("%.2f", off.lowest())
						+ "), so the stop above was not the sneak rule (" + describe(server) + ")");
			}
			System.out.println("[gametest] sneak off: the same walk went over the same lip (lowest y="
					+ String.format("%.2f", off.lowest()) + "), which is what makes the stop evidence");

			// ---- a drop that would kill him, with no instruction at all ----
			int qx = start.getX() + 26;
			int qz = start.getZ() + 10;
			int tallY = ground + LETHAL_PLATFORM;
			platform(server, qx, qz, tallY);
			putHimOn(server, qx + 1, tallY, qz + 2);
			context.waitTicks(5);

			// The rule reads the square in front of his feet, so it can only fire once the lip is that
			// square: he has to be walked at the edge before the world can tell him about it.
			CobbieTestSupport.Walk tall = CobbieTestSupport.walkAt(server, qx + 8.5, tallY, qz + 2.5, 100);
			Sneaking.Why automatic = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
					.map(CobbieEntity::sneakReason).orElse(null));
			if (!tall.sneaked() || automatic != Sneaking.Why.DROP) {
				throw new AssertionError("Nothing was asked of him and the drop ahead would kill him, but his "
						+ "body never went low (sneaked=" + tall.sneaked() + " reason=" + automatic + "); "
						+ describe(server));
			}
			if (tall.lowest() < tallY - 0.01) {
				throw new AssertionError("A lethal drop pulled him over the edge without being asked: his lowest "
						+ "point was y=" + String.format("%.2f", tall.lowest()) + " against a platform at " + tallY
						+ " (" + describe(server) + ")");
			}
			System.out.println("[gametest] sneak rule: a " + LETHAL_PLATFORM + "-block drop ahead was read as "
					+ automatic + " with nothing asked of him, and he stayed at y="
					+ String.format("%.2f", tall.lowest()));
		}
	}

	/** A five-by-five stone platform whose top surface is {@code topY}. */
	private static void platform(TestServerContext server, int x, int z, int topY) {
		CobbieTestSupport.command(server, "fill " + x + " " + (topY - 1) + " " + z + " "
				+ (x + 4) + " " + (topY - 1) + " " + (z + 4) + " minecraft:stone");
	}

	/** Put him and the owner on the platform, him two blocks from the owner and both facing the lip. */
	private static void putHimOn(TestServerContext server, int x, int y, int z) {
		server.computeOnServer(s -> {
			ServerPlayer owner = CobbieTestSupport.owner(s);
			owner.teleportTo(s.overworld(), x + 0.5, y, z + 0.5, Set.of(), 270.0f, 0.0f, true);
			CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
			cobbie.getNavigation().stop();
			cobbie.teleportTo(s.overworld(), x + 1.5, y, z + 2.5, Set.of(), 270.0f, 0.0f, true);
			cobbie.getNavigation().stop();
			return null;
		});
	}

	private static String describe(TestServerContext server) {
		return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
				.map(c -> "at " + c.blockPosition().toShortString() + " y=" + String.format("%.2f", c.getY())
						+ " shift=" + c.isShiftKeyDown() + " reason=" + c.sneakReason()
						+ " onGround=" + c.onGround())
				.orElse("no companion"));
	}
}
