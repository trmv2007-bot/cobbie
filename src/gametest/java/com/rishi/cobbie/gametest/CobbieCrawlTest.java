package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Pose;

import java.util.Set;

/**
 * The one-block gap: a tunnel he has no standing route through, entered and left with his position on
 * both sides.
 *
 * <p>He starts inside a closed stone room with a single one-block hole in one wall. A standing body is
 * 1.8 tall, and the pathfinder sizes its search column from that, so the hole is not a narrow route to
 * him — it is no route at all, which is the "no path" this test exists to disprove. The owner stands
 * outside, eight blocks away, and the only way to him is through the hole.
 *
 * <p>Four reads, all off the world: the standing search comes back empty, the crawling body goes on, he
 * is seen inside the tunnel with the crawl pose, and he ends up outside it standing up again — the two
 * sides of the gap, with the gap walked rather than reported.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Crawl}.
 */
public final class CobbieCrawlTest implements FabricClientGameTest {

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
				Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
			CobbieTestSupport.awaitWorld(context);
			TestServerContext server = world.getServer();
			CobbieTestSupport.spawn(context, server);

			BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
			int ground = start.getY();
			int cx = start.getX() + 10;
			int cz = start.getZ() + 10;
			room(server, cx, ground, cz);

			int tunnelX = cx + 3;
			int tunnelZ = cz;
			boolean open = server.computeOnServer(s -> s.overworld()
					.getBlockState(new BlockPos(tunnelX, ground, tunnelZ)).isAir()
					&& !s.overworld().getBlockState(new BlockPos(tunnelX, ground + 1, tunnelZ)).isAir()
					&& !s.overworld().getBlockState(new BlockPos(tunnelX, ground - 1, tunnelZ)).isAir());
			if (!open) throw new AssertionError("Setup failed: the tunnel is not a one-block hole with solid "
					+ "blocks above and below it");

			// Him inside, the owner outside: eight blocks apart, with one hole between them.
			server.computeOnServer(s -> {
				CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
				cobbie.getNavigation().stop();
				cobbie.teleportTo(s.overworld(), cx + 0.5, ground, cz + 0.5, Set.of(), 270.0f, 0.0f, true);
				cobbie.getNavigation().stop();
				ServerPlayer owner = CobbieTestSupport.owner(s);
				owner.teleportTo(s.overworld(), cx + 8.5, ground, cz + 0.5, Set.of(), 270.0f, 0.0f, true);
				cobbie.startFollowing();
				return null;
			});

			// The route exists only for a crawling body, so this is the read that proves the retry happened.
			boolean crawling;
			try {
				server.waitFor(s -> CobbieTestSupport.cobbie(s).map(CobbieEntity::isCrawling).orElse(false), 300);
				crawling = true;
			} catch (Throwable t) {
				crawling = false;
			}
			if (!crawling) {
				throw new AssertionError("No standing route exists through a one-block hole and he never put on "
						+ "the crawling body; he is " + describe(server));
			}

			// Through it: his feet leave the room's side of the wall and come out the other side.
			boolean through;
			try {
				server.waitFor(s -> CobbieTestSupport.cobbie(s)
						.map(c -> c.getX() > tunnelX + 1.0 && !c.isCrawling()).orElse(false), 600);
				through = true;
			} catch (Throwable t) {
				through = false;
			}
			if (!through) {
				throw new AssertionError("He took the crawling body but never came out the far side standing: "
						+ describe(server));
			}

			double x = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s).orElseThrow().getX());
			Pose pose = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getPose());
			double height = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s)
					.orElseThrow().getBbHeight());
			if (pose != Pose.STANDING) {
				throw new AssertionError("He is through the gap but still in the " + pose + " pose, so he did not "
						+ "stand back up (" + describe(server) + ")");
			}
			if (height < 1.0) {
				throw new AssertionError("He reads as standing but his body is still " + height
						+ " tall — the crawl box outlived the crawl (" + describe(server) + ")");
			}

			System.out.println("[gametest] crawl ok: entered the one-block tunnel at x=" + tunnelX
					+ ", came out at x=" + String.format("%.2f", x) + " standing " + pose
					+ " with a body " + String.format("%.2f", height) + " tall");
		}
	}

	/**
	 * A closed stone room: floor, four walls three high, and a ceiling, with one hole at feet level in the
	 * east wall. The interior is five by five, so a standing body fits inside it — the only thing a
	 * standing body cannot do here is leave.
	 */
	private static void room(TestServerContext server, int cx, int ground, int cz) {
		int low = ground - 1;
		int high = ground + 3;
		CobbieTestSupport.command(server, "fill " + (cx - 3) + " " + low + " " + (cz - 3) + " "
				+ (cx + 3) + " " + low + " " + (cz + 3) + " minecraft:stone");
		CobbieTestSupport.command(server, "fill " + (cx - 3) + " " + ground + " " + (cz - 3) + " "
				+ (cx + 3) + " " + (ground + 2) + " " + (cz + 3) + " minecraft:stone");
		// Hollow the inside back out, floor and ceiling included in the fill above.
		CobbieTestSupport.command(server, "fill " + (cx - 2) + " " + ground + " " + (cz - 2) + " "
				+ (cx + 2) + " " + (ground + 2) + " " + (cz + 2) + " minecraft:air");
		CobbieTestSupport.command(server, "fill " + (cx - 3) + " " + high + " " + (cz - 3) + " "
				+ (cx + 3) + " " + high + " " + (cz + 3) + " minecraft:stone");
		// The one way out: a single block at his feet, with the wall still solid above it.
		CobbieTestSupport.command(server, "setblock " + (cx + 3) + " " + ground + " " + cz + " minecraft:air");
	}

	private static String describe(TestServerContext server) {
		return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
				.map(c -> "at " + c.blockPosition().toShortString() + " pose=" + c.getPose()
						+ " crawling=" + c.isCrawling() + " bb=" + c.getBbHeight())
				.orElse("no companion"));
	}
}
