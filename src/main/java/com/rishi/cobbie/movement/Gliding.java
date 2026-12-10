package com.rishi.cobbie.movement;

/**
 * The elytra's flight model and the four decisions around it: may he start, where does the nose point,
 * may he spend a rocket, and when is the glide over.
 *
 * <p>Nothing here moves the body, and that is the point. In 26.3 the whole model is
 * {@code LivingEntity}'s: {@code travel} sends a fall-flying entity to {@code travelFallFlying}, which
 * reads the look angle and the current velocity and nothing else (see {@code docs/ELYTRAS-26.3.md} for
 * the quoted lines). The only two things a companion can write are the flag and the rotation, and this
 * class is the arithmetic behind those two writes, kept as plain numbers so a unit test can pin every
 * band without a level.
 */
public final class Gliding {

	/** Why a glide did not start, in the words the owner reads. */
	public enum Refusal {
		ALREADY_GLIDING("i am already gliding"),
		ON_GROUND("i am standing on the ground, so the game will not start a glide"),
		IN_LIQUID("i am in liquid"),
		NO_GLIDER("i have no elytra to fly with"),
		GLIDER_WORN("the elytra is one damage point from breaking"),
		NO_TAKE_OFF("i never left the ground, so there was nothing to glide from"),
		CANNOT_GLIDE("the game will not let me glide here");

		private final String line;

		Refusal(String line) {
			this.line = line;
		}

		public String line() {
			return line;
		}
	}

	/**
	 * The start check, term for term what {@code Player.tryToStartFallFlying} reads: not already flying,
	 * the game's own {@code canGlide()}, and not in liquid. The remaining booleans exist only to name
	 * which term said no — the decision itself is {@code canGlide}, which is the game's answer, never a
	 * rule of ours.
	 */
	public record Start(boolean fallFlying, boolean canGlide, boolean inLiquid,
						boolean onGround, boolean hasGlider, boolean gliderWorn) {

		/** Would the game start a glide from this state? */
		public boolean gameWouldStart() {
			return !fallFlying && canGlide && !inLiquid;
		}

		/** The first term that said no, or {@code null} when a glide would start. */
		public Refusal refusal() {
			if (fallFlying) return Refusal.ALREADY_GLIDING;
			if (inLiquid) return Refusal.IN_LIQUID;
			if (canGlide) return null;
			if (onGround) return Refusal.ON_GROUND;
			if (!hasGlider) return Refusal.NO_GLIDER;
			if (gliderWorn) return Refusal.GLIDER_WORN;
			return Refusal.CANNOT_GLIDE;
		}
	}

	/** How the glide ended, when it has. */
	public enum End {
		NONE,
		LANDED,
		GLIDER_GONE,
		TIMED_OUT
	}

	/**
	 * Under this horizontal speed there is not yet a glide: the body is falling more than flying, so the
	 * nose goes down to trade the height for airspeed. A player does the same on the first seconds off a
	 * tower.
	 */
	private static final double SLOW_SPEED = 0.25;

	/**
	 * Faster than this downward and the landing stops being a landing: the nose comes up and the speed
	 * buys height instead. The game's own fall-distance clamp turns at -0.5 (a slower descent never
	 * accumulates fall distance), so this sits just past the line that matters.
	 */
	private static final double TOO_FAST_DOWN = -0.55;

	/** A dive steeper than this is a plunge, not a glide. */
	private static final float MAX_DIVE = 30.0f;

	/** A flare steeper than this climbs until the wing stalls. */
	private static final float MAX_FLARE = -20.0f;

	/**
	 * One damage point buys twenty glide ticks ({@code updateFallFlying} hurts the glider every 20th
	 * tick), so this many points left is still more than a second of flight. Below it the glide is ended
	 * on the ground, not in the air.
	 */
	public static final int RESERVE_POINTS = 6;

	/** No glide is worth spending the last point on. */
	public static final int MIN_TAKE_OFF_POINTS = RESERVE_POINTS + 1;

	private Gliding() {}

	/**
	 * The yaw that points the look vector at {@code (dx, dz)}.
	 *
	 * <p>{@code Entity.calculateViewVector(pitch, yaw)} is {@code (-sin(yaw), ..., cos(yaw))} in the
	 * horizontal plane, so the heading is {@code atan2(-dx, dz)}. Verified against the game's own
	 * function in {@code GlidingTest}, not remembered.
	 */
	public static float yaw(double dx, double dz) {
		return (float) Math.toDegrees(Math.atan2(-dx, dz));
	}

	/**
	 * The pitch (the entity's xRot, positive nose-down) for this part of the approach.
	 *
	 * <p>Three bands, each one a thing the flight model needs:
	 * <ul>
	 *   <li><b>aim</b> — the nose follows the line to the goal, so the glide path ends where the owner
	 *       is instead of sailing past him at altitude;</li>
	 *   <li><b>build speed</b> — under flying speed the nose goes down ten more degrees: height becomes
	 *       airspeed, which is the only currency a glide has;</li>
	 *   <li><b>flatten</b> — a descent faster than the fall-distance clamp pulls the nose up, buying
	 *       height with speed instead of arriving like a dropped stone.</li>
	 * </ul>
	 *
	 * @param height  how far above the goal's y the body is, in blocks
	 * @param distance horizontal distance to the goal, in blocks
	 * @param speed   horizontal speed, blocks per tick
	 * @param verticalSpeed velocity y, blocks per tick
	 */
	public static float pitch(double height, double distance, double speed, double verticalSpeed) {
		// At the surface the game lands him on the next move; a nose-down here would fly him into it.
		if (height <= 1.0) return 0.0f;
		double aim = Math.toDegrees(Math.atan2(height, Math.max(distance, 1.0)));
		if (speed < SLOW_SPEED && height > 4.0) aim += 10.0;
		if (verticalSpeed < TOO_FAST_DOWN) aim -= 18.0;
		return clampPitch(aim);
	}

	/** The dive a forced landing flies: nose down, all the way to the ground, now. */
	public static float landingPitch() {
		return MAX_DIVE;
	}

	private static float clampPitch(double degrees) {
		return (float) Math.max(MAX_FLARE, Math.min(MAX_DIVE, degrees));
	}

	/**
	 * Is a rocket worth spending? Only when he is gliding slowly, still has a way to go, carries one,
	 * and did not just light one — the firework's boost lasts 20-32 ticks, and a second inside that
	 * window is a wasted rocket.
	 */
	public static boolean boostWanted(double speed, double distance, boolean carriesRocket, int sinceLastBoost) {
		return carriesRocket && speed < 0.30 && distance > 8.0 && sinceLastBoost >= 40;
	}

	/** How the glide stands, read off the game's own flag and the ground. */
	public static End ended(boolean fallFlying, boolean onGround, boolean canGlide) {
		if (onGround) return End.LANDED;
		if (!fallFlying) return canGlide ? End.NONE : End.GLIDER_GONE;
		if (!canGlide) return End.GLIDER_GONE;
		return End.NONE;
	}
}
