package com.rishi.cobbie.combat;

import net.minecraft.util.Mth;

/**
 * The low arc a thrown item needs, solved by running the game's own throw physics instead of a
 * closed form.
 *
 * <h2>Why the closed form is not enough</h2>
 * {@link RangedCombat#aimAt} solves a parabola in a vacuum: it has no drag, and it assumes the
 * projectile moves before gravity touches it. An arrow at 3.0 blocks a tick crosses a bow's fifteen
 * blocks in five ticks, so the difference is inside a body and that solution is right for it. A
 * thrown item is another animal. A splash potion leaves the hand at the game's 0.5 blocks a tick and
 * falls at 0.05 a tick, so its whole flight is a handful of blocks and forty ticks of drag; the same
 * closed form misses a potion's aim point by 0.197 blocks at three blocks, and it still calls six
 * reachable when the potion cannot physically get there. A throw that costs an item
 * has to know both answers — where the arc goes and whether one exists — so this simulates the
 * game's own {@code ThrowableProjectile.tick}: gravity first, then drag, then the move.
 *
 * <h2>The model is the game's, not a table</h2>
 * {@code ThrowableProjectile.tick} calls {@code applyGravity} (velocity y minus the entity's own
 * {@code getGravity}), then {@code applyInertia} (the whole velocity times {@code getAirDrag}, 0.99),
 * then moves by the velocity. That order matters at these speeds: a simulation that applies drag
 * before gravity, or in a vacuum, lands somewhere else. The gravity figure is passed in from the
 * projectile the item itself would make ({@code Projectile.getGravity}), so a snowball's 0.03, a
 * potion's 0.05 and an experience bottle's 0.07 are read where the game keeps them rather than
 * written here. The solver was measured against that model at every reachable distance in
 * {@code BallisticAimTest}: the miss is 0.000 blocks wherever it says reachable, against
 * {@code aimAt}'s 0.197 at a splash potion's three blocks and 0.184 at a snowball's twelve.
 *
 * <p>The returned {@code pitch} is the spawn angle: the angle the projectile's own
 * {@code shootFromRotation} receives, before any item-specific launch offset (a potion's -20°). The
 * caller subtracts that offset from the body's pitch, not from this.
 */
public final class BallisticAim {

	/** The game's own air drag for a throwable: {@code ThrowableProjectile.getAirDrag}. */
	public static final double AIR_DRAG = 0.99;

	/** How far a hopeless arc is simulated before it is declared out of range. */
	private static final int MAX_SIMULATION_TICKS = 20_000;

	/** Ternary-search and bisection depth: enough that the pitch is stable to a ten-thousandth. */
	private static final int SEARCH_ITERATIONS = 80;

	private static final float DEGREES_TO_RADIANS = 0.017453292F;
	private static final double VERTICAL_EPSILON = 1.0E-9;
	private static final double REACHABILITY_EPSILON = 1.0E-6;

	/** The gravity and drag of the projectile an item makes, in the game's tick order. */
	public record MotionProfile(double gravity, double drag) {
		public MotionProfile {
			if (!Double.isFinite(gravity) || gravity < 0.0) {
				throw new IllegalArgumentException("gravity must be finite and non-negative");
			}
			if (!Double.isFinite(drag) || drag <= 0.0 || drag > 1.0) {
				throw new IllegalArgumentException("drag must be finite and in (0, 1]");
			}
		}

		/**
		 * The profile of a thrown item: the game applies gravity, then drag, then the move, to a
		 * velocity dragged by 0.99 every tick.
		 */
		public static MotionProfile thrown(double gravity) {
			return new MotionProfile(gravity, AIR_DRAG);
		}
	}

	private BallisticAim() {}

	/**
	 * The low arc from one point to another, or null when no throw reaches it.
	 *
	 * <p>Two answers come out of the same model. The highest pitch that still crosses the target's
	 * horizontal distance is the arc's ceiling; if that ceiling is below the target, the item cannot
	 * get there at all and null is the honest answer — a throw spent on an impossible arc is an item
	 * thrown away. Otherwise a bisection between straight down and that ceiling finds the first
	 * crossing walking up from the ground: the low arc, the one a person aims by eye and the only one
	 * that does not hang in the air waiting to be dodged.
	 *
	 * @param dx    target x relative to the throw
	 * @param dy    target y relative to the throw
	 * @param dz    target z relative to the throw
	 * @param speed the spawn speed the game gives this item, in blocks a tick
	 * @param profile the gravity and drag the projectile itself carries
	 * @return the spawn yaw and pitch, or null when the target is outside the arc
	 */
	public static RangedCombat.Aim between(double dx, double dy, double dz, double speed,
			MotionProfile profile) {
		if (!Double.isFinite(speed) || speed <= 0.0) return null;
		if (dx == 0.0 && dy == 0.0 && dz == 0.0) return null;

		double horizontal = Math.hypot(dx, dz);
		double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
		while (yaw < -180.0) yaw += 360.0;
		while (yaw > 180.0) yaw -= 360.0;

		if (horizontal < VERTICAL_EPSILON) {
			// Straight up or straight down: the only question is whether the item climbs high enough.
			double pitch = dy > 0.0 ? -90.0 : 90.0;
			return verticalReachable(dy, speed, profile, pitch)
					? new RangedCombat.Aim(0.0f, (float) pitch)
					: null;
		}

		double unitX = dx / horizontal;
		double unitZ = dz / horizontal;
		double highestPitch = highestPitch(yaw, unitX, unitZ, horizontal, speed, profile);
		double ceiling = heightAt(highestPitch, yaw, unitX, unitZ, horizontal, speed, profile);
		if (ceiling < dy - REACHABILITY_EPSILON) return null;

		// Search up from straight down toward the ceiling; the first crossing is the low arc.
		double below = 90.0;
		double above = highestPitch;
		for (int iteration = 0; iteration < SEARCH_ITERATIONS; iteration++) {
			double middle = (below + above) / 2.0;
			double height = heightAt(middle, yaw, unitX, unitZ, horizontal, speed, profile);
			if (height < dy) {
				below = middle;
			} else {
				above = middle;
			}
		}
		return new RangedCombat.Aim((float) yaw, (float) above);
	}

	/** Convenience for callers with a world-space origin and target. */
	public static RangedCombat.Aim between(net.minecraft.world.phys.Vec3 from,
			net.minecraft.world.phys.Vec3 to, double speed, MotionProfile profile) {
		return between(to.x - from.x, to.y - from.y, to.z - from.z, speed, profile);
	}

	/** The pitch that carries the item highest at this horizontal distance, by ternary search. */
	private static double highestPitch(double yaw, double unitX, double unitZ, double horizontal,
			double speed, MotionProfile profile) {
		double low = -90.0;
		double high = 90.0;
		for (int iteration = 0; iteration < SEARCH_ITERATIONS; iteration++) {
			double first = low + (high - low) / 3.0;
			double second = high - (high - low) / 3.0;
			double firstHeight = heightAt(first, yaw, unitX, unitZ, horizontal, speed, profile);
			double secondHeight = heightAt(second, yaw, unitX, unitZ, horizontal, speed, profile);
			if (firstHeight < secondHeight) {
				low = first;
			} else {
				high = second;
			}
		}
		return (low + high) / 2.0;
	}

	/**
	 * The height the item is at when it has crossed this much ground toward the target, interpolated
	 * between the two ticks that straddle the crossing.
	 */
	private static double heightAt(double pitch, double yaw, double unitX, double unitZ,
			double horizontal, double speed, MotionProfile profile) {
		float pitchRadians = (float) pitch * DEGREES_TO_RADIANS;
		float yawRadians = (float) yaw * DEGREES_TO_RADIANS;
		float horizontalDirection = Mth.cos(pitchRadians);
		double velocityX = -Mth.sin(yawRadians) * horizontalDirection * speed;
		double velocityZ = Mth.cos(yawRadians) * horizontalDirection * speed;
		double horizontalSpeed = velocityX * unitX + velocityZ * unitZ;
		double velocityY = -Mth.sin(pitchRadians) * speed;
		if (horizontalSpeed <= 0.0) return Double.NEGATIVE_INFINITY;

		double positionX = 0.0;
		double positionY = 0.0;
		for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
			double previousX = positionX;
			double previousY = positionY;
			velocityY -= profile.gravity();
			horizontalSpeed *= profile.drag();
			velocityY *= profile.drag();
			positionX += horizontalSpeed;
			positionY += velocityY;
			if (positionX >= horizontal) {
				double fraction = (horizontal - previousX) / (positionX - previousX);
				return previousY + (positionY - previousY) * fraction;
			}
			if (positionY < -512.0) return Double.NEGATIVE_INFINITY;
		}
		return Double.NEGATIVE_INFINITY;
	}

	/** Whether a straight-up or straight-down throw can climb to a target directly above or below. */
	private static boolean verticalReachable(double dy, double speed, MotionProfile profile, double pitch) {
		float pitchRadians = (float) pitch * DEGREES_TO_RADIANS;
		double velocityY = -Mth.sin(pitchRadians) * speed;
		double positionY = 0.0;
		double extreme = 0.0;
		for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
			velocityY -= profile.gravity();
			velocityY *= profile.drag();
			positionY += velocityY;
			extreme = dy > 0.0 ? Math.max(extreme, positionY) : Math.min(extreme, positionY);
		}
		return dy > 0.0 ? extreme >= dy - REACHABILITY_EPSILON : extreme <= dy + REACHABILITY_EPSILON;
	}
}
