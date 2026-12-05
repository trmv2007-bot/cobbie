package com.rishi.cobbie.combat;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The thrown-arc solver against the closed form, measured on the same target.
 *
 * <p>Both are aimed at the same point and both are flown through the game's own
 * {@code ThrowableProjectile.tick}: gravity first, then drag, then the move. The number compared is
 * how close the flight passes to the aim point, in blocks. The simulation is written out here rather
 * than called, so this test is an independent oracle of the solver rather than a restatement of it.
 *
 * <p>What it records: the tick solver passes through the aim point (0.000 blocks) wherever it says
 * the throw reaches; the closed form is 0.197 blocks off for a splash potion at three blocks and
 * 0.251 for an experience bottle at four, and it still returns a pitch for a potion thrown at six
 * blocks even though the potion's drag-limited flight cannot get there. That is why the throw path
 * uses {@link BallisticAim} and the three weapons keep {@link RangedCombat#aimAt}.
 */
class BallisticAimTest {

	private static final double DRAG = 0.99;

	/** The gravity the game's own projectiles carry: snowball/egg/pearl, potion, experience bottle. */
	private static final double SNOWBALL_GRAVITY = 0.03;
	private static final double POTION_GRAVITY = 0.05;
	private static final double BOTTLE_GRAVITY = 0.07;

	private record Item(String name, double speed, double gravity) {}

	private static final List<Item> ITEMS = List.of(
			new Item("snowball", 1.5, SNOWBALL_GRAVITY),
			new Item("splash potion", 0.5, POTION_GRAVITY),
			new Item("experience bottle", 0.7, BOTTLE_GRAVITY));

	/**
	 * Every reachable target is hit exactly, and the null answer is a real reachability answer.
	 *
	 * <p>The last two assertions are the ones that changed the release: the closed form keeps
	 * answering at a distance the item cannot fly, and the tick solver refuses it.
	 */
	@Test
	void theTickSolverLandsOnTheAimPointAndKnowsWhenThereIsNoArc() {
		List<String> table = new ArrayList<>();
		double worstAimAt = 0.0;
		int reachable = 0;
		for (Item item : ITEMS) {
			for (double dy : new double[] {0.0, 1.6}) {
				for (int distance : new int[] {3, 4, 5, 6, 8, 12}) {
					RangedCombat.Aim solved = BallisticAim.between(distance, dy, 0.0, item.speed(),
							BallisticAim.MotionProfile.thrown(item.gravity()));
					double aimAtMiss = missAt(RangedCombat.aimAt(
							new net.minecraft.world.phys.Vec3(0, 0, 0),
							new net.minecraft.world.phys.Vec3(distance, dy, 0), item.speed(), item.gravity()),
							item, distance, dy);
					if (solved == null) {
						continue;
					}
					reachable++;
					double solvedMiss = missAt(solved, item, distance, dy);
					table.add(String.format(Locale.ROOT,
							"%-18s d=%2d dy=%.1f  tick=%.3f  closed=%.3f  pitch=%.1f",
							item.name(), distance, dy, solvedMiss, aimAtMiss, solved.pitch()));
					assertTrue(solvedMiss < 0.01,
							item.name() + " at " + distance + " blocks: the tick solver missed by "
									+ solvedMiss + " blocks");
					worstAimAt = Math.max(worstAimAt, aimAtMiss);
				}
			}
		}
		System.out.println("[ballistic] throwable aim, tick solver against the closed form:");
		table.forEach(line -> System.out.println("[ballistic]   " + line));
		assertTrue(reachable >= 10, "the comparison should cover the reachable arcs, got " + reachable);

		// The closed form has no drag, so its error grows with flight time. A potion at three blocks
		// is already 0.197 off; a body is 0.6 wide, so it only stays a hit at the shortest throws.
		assertTrue(worstAimAt > 0.15,
				"the closed form should visibly miss on the slow throws, worst was " + worstAimAt);

		// A splash potion's 0.5 blocks a tick against 0.05 gravity cannot cross six blocks of drag,
		// but the closed form has no way to know that and answers anyway. The throw path must not
		// spend the potion on it.
		assertNull(BallisticAim.between(6, 0, 0, 0.5, BallisticAim.MotionProfile.thrown(0.05)),
				"a splash potion at six blocks is out of the game's own range and must be refused");
		assertNotNull(RangedCombat.aimAt(new net.minecraft.world.phys.Vec3(0, 0, 0),
						new net.minecraft.world.phys.Vec3(6, 0, 0), 0.5, 0.05),
				"the closed form is expected to answer where there is no arc, which is the point");

		// A snowball's own 1.5 blocks a tick reaches twelve blocks comfortably: the solver must not
		// refuse the knockback range the rule allows.
		assertNotNull(BallisticAim.between(12, 0, 0, 1.5, BallisticAim.MotionProfile.thrown(0.03)),
				"a snowball at twelve blocks is within its own flight");
	}

	/** A throw with no horizontal reach to ask about is a direction, not an error. */
	@Test
	void aTargetStraightAboveOrBelowIsAStraightThrow() {
		RangedCombat.Aim above = BallisticAim.between(0, 4, 0, 1.5,
				BallisticAim.MotionProfile.thrown(SNOWBALL_GRAVITY));
		assertNotNull(above);
		assertEquals(-90.0f, above.pitch(), 0.001f);
		RangedCombat.Aim below = BallisticAim.between(0, -4, 0, 1.5,
				BallisticAim.MotionProfile.thrown(SNOWBALL_GRAVITY));
		assertNotNull(below);
		assertEquals(90.0f, below.pitch(), 0.001f);
	}

	/** Zero speed or a zero vector is nothing to solve, not a throw at nothing. */
	@Test
	void nothingToSolveIsNull() {
		assertNull(BallisticAim.between(4, 0, 0, 0, BallisticAim.MotionProfile.thrown(0.03)));
		assertNull(BallisticAim.between(0, 0, 0, 1.5, BallisticAim.MotionProfile.thrown(0.03)));
	}

	// ------------------------------------------------------------------
	// The oracle: the game's own throw tick, simulated independently
	// ------------------------------------------------------------------

	/**
	 * How close the item's flight passes to the aim point, in blocks.
	 *
	 * <p>The same tick order as {@code ThrowableProjectile.tick}: the velocity loses gravity, then the
	 * whole velocity is dragged, then the position moves. The distance is measured from the aim point
	 * to the nearest point on the flight's polyline, so a throw that lands short is measured by its
	 * landing point rather than pretending it arrived.
	 */
	private static double missAt(RangedCombat.Aim aim, Item item, double dx, double dy) {
		double pitch = Math.toRadians(aim.pitch());
		double yaw = Math.toRadians(aim.yaw());
		double horizontalDirection = Math.cos(pitch);
		double vx = -Math.sin(yaw) * horizontalDirection * item.speed();
		double vz = Math.cos(yaw) * horizontalDirection * item.speed();
		double vy = -Math.sin(pitch) * item.speed();
		// The aim point is along +x; rotate the velocity into that frame.
		double forward = vx * 1.0 + vz * 0.0;
		double x = 0;
		double y = 0;
		double best = Double.MAX_VALUE;
		for (int tick = 0; tick < 2_000; tick++) {
			double px = x;
			double py = y;
			vy -= item.gravity();
			forward *= DRAG;
			vy *= DRAG;
			x += forward;
			y += vy;
			best = Math.min(best, distanceToSegment(dx, dy, px, py, x, y));
			if (x > dx || y < -512) break;
		}
		return best;
	}

	private static double distanceToSegment(double tx, double ty, double x0, double y0, double x1, double y1) {
		double ex = x1 - x0;
		double ey = y1 - y0;
		double lengthSq = ex * ex + ey * ey;
		double t = lengthSq < 1.0e-12 ? 0.0 : ((tx - x0) * ex + (ty - y0) * ey) / lengthSq;
		t = Math.max(0.0, Math.min(1.0, t));
		double cx = x0 + ex * t;
		double cy = y0 + ey * t;
		return Math.hypot(tx - cx, ty - cy);
	}
}
