package com.rishi.cobbie.gametest;

import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;

/**
 * The step: one block up, walked at twice — once with auto-jump off and once with it on.
 *
 * <p>The step is a three-by-three of stone with its top one block above the ground, and he is walked at
 * it by the game's own {@code MoveControl}, not by a path: a path would have a jump node in it and the
 * navigator would take the step itself, which is a different mechanism and would hide the one under
 * test. Nothing here creates a path, so "without a path recompute" is not an assertion about a path
 * surviving — it is the stronger fact that no path exists at all.
 *
 * <p>What the switch changes is measured, not assumed: with it off he must never leave the ground, and
 * with it on he must leave it at least once and finish on top of the step. His own step height is a full
 * block, so whether his feet can take the step without jumping at all is a fact this run prints rather
 * than one this file claims.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=AutoJump}.
 */
public final class CobbieAutoJumpTest implements FabricClientGameTest {

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
				Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
			CobbieTestSupport.awaitWorld(context);
			TestServerContext server = world.getServer();
			CobbieTestSupport.spawn(context, server);

			BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
			int ground = start.getY();
			int sx = start.getX() + 10;
			int sz = start.getZ() + 10;
			// One block up: the stone occupies y=ground, so its top surface is ground+1.
			CobbieTestSupport.command(server, "fill " + sx + " " + ground + " " + sz + " "
					+ (sx + 2) + " " + ground + " " + (sz + 2) + " minecraft:stone");

			boolean was = server.computeOnServer(s -> CobbieConfig.isAutoJumpEnabled());
			try {
				server.computeOnServer(s -> {
					CobbieConfig.setAutoJump(false);
					return null;
				});
				if (server.computeOnServer(s -> CobbieConfig.isAutoJumpEnabled())) {
					throw new AssertionError("auto_jump would not switch off, so the off half means nothing");
				}

				// ---- off ----
				place(server, sx - 2, ground, sz + 1);
				// A teleport leaves him a tick in the air; a walk that starts on that tick would count the
				// landing as a jump.
				context.waitTicks(5);
				CobbieTestSupport.Walk off = CobbieTestSupport.walkAt(server,
						sx + 1.5, ground + 1, sz + 1.5, 120);
				double offY = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s)
						.orElseThrow().getY());
				if (off.airborne()) {
					throw new AssertionError("Auto-jump is off and he left the ground anyway (y="
							+ String.format("%.2f", offY) + "); " + describe(server));
				}
				System.out.println("[gametest] auto-jump off: never left the ground; finished at y="
						+ String.format("%.2f", offY) + " against a step top of " + (ground + 1));

				// ---- on ----
				server.computeOnServer(s -> {
					CobbieConfig.setAutoJump(true);
					return null;
				});
				boolean readBack = server.computeOnServer(s -> CobbieConfig.isAutoJumpEnabled());
				if (!readBack) {
					throw new AssertionError("auto_jump would not switch on, so the on half means nothing");
				}

				place(server, sx - 2, ground, sz + 1);
				context.waitTicks(5);
				CobbieTestSupport.Walk on = CobbieTestSupport.walkAt(server,
						sx + 1.5, ground + 1, sz + 1.5, 120);
				if (!on.airborne()) {
					throw new AssertionError("Auto-jump is on and he walked into the step without ever leaving "
							+ "the ground; " + describe(server));
				}
				boolean onTop;
				try {
					server.waitFor(s -> CobbieTestSupport.cobbie(s)
							.map(c -> c.getY() >= ground + 0.9).orElse(false), 200);
					onTop = true;
				} catch (Throwable t) {
					onTop = false;
				}
				if (!onTop) {
					throw new AssertionError("He jumped but never got on top of the one-block step; "
							+ describe(server));
				}

				boolean pathed = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
						.map(c -> c.getNavigation().getPath() != null).orElse(true));
				if (pathed) {
					throw new AssertionError("A navigation path appeared during the walk, so this was not the "
							+ "body taking the step; " + describe(server));
				}

				double y = server.computeOnServer(s -> (double) CobbieTestSupport.cobbie(s).orElseThrow().getY());
				System.out.println("[gametest] auto-jump on: left the ground and finished at y="
						+ String.format("%.2f", y) + " on top of the step, with no path ever created"
						+ " (auto_jump read back as " + readBack + ")");
			} finally {
				server.computeOnServer(s -> {
					CobbieConfig.setAutoJump(was);
					return null;
				});
			}
		}
	}

	/** Put him on the ground facing the step, with the follow loop switched off so nothing else drives him. */
	private static void place(TestServerContext server, int x, int y, int z) {
		server.computeOnServer(s -> {
			CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
			cobbie.stopFollowing();
			cobbie.getNavigation().stop();
			cobbie.teleportTo(s.overworld(), x + 0.5, y, z + 0.5, java.util.Set.of(), 270.0f, 0.0f, true);
			cobbie.getNavigation().stop();
			return null;
		});
	}

	private static String describe(TestServerContext server) {
		return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
				.map(c -> "at " + c.blockPosition().toShortString() + " y=" + String.format("%.2f", c.getY())
						+ " onGround=" + c.onGround() + " horizontalCollision=" + c.horizontalCollision)
				.orElse("no companion"));
	}
}
