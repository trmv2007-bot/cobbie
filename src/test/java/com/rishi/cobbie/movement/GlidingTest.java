package com.rishi.cobbie.movement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Gliding — the numbers the elytra slice writes into a rotation, and the four decisions around them.
 *
 * <p>The flight model itself is the game's ({@code LivingEntity.travelFallFlying}, quoted in
 * {@code docs/ELYTRAS-26.3.md}); what is pinned here is only what this code adds: the heading that points
 * the game's own view vector at a square, the pitch bands, the terms of the start check, and when a
 * rocket is worth spending. Every band is a boundary, so every test names one.
 */
class GlidingTest {

	private static final double EPS = 1.0e-4;

	// ---- heading ----

	/**
	 * {@code Entity.calculateViewVector(pitch, yaw)} is {@code (-sin yaw, -sin pitch, cos yaw)}. The
	 * heading this code computes has to reproduce that horizontal pair for every quadrant, because the
	 * game flies the look vector and not a bearing of our own.
	 */
	@Test
	void theHeadingReproducesTheGamesViewVector() {
		double[][] deltas = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}, {1, 1}, {-1, 1}, {1, -1}, {-3, 7}};
		for (double[] d : deltas) {
			double length = Math.sqrt(d[0] * d[0] + d[1] * d[1]);
			double yaw = Math.toRadians(Gliding.yaw(d[0], d[1]));
			assertEquals(d[0] / length, -Math.sin(yaw), EPS, "x of the view vector for " + d[0] + "," + d[1]);
			assertEquals(d[1] / length, Math.cos(yaw), EPS, "z of the view vector for " + d[0] + "," + d[1]);
		}
	}

	@Test
	void dueNorthIsZeroAndEastIsMinusNinety() {
		assertEquals(0.0f, Gliding.yaw(0, 10), EPS);
		assertEquals(-90.0f, Gliding.yaw(10, 0), EPS);
		assertEquals(90.0f, Gliding.yaw(-10, 0), EPS);
	}

	// ---- pitch ----

	@Test
	void theNoseFollowsTheLineToTheGoal() {
		// atan2(30, 30) is 45 degrees; a glide does not plunge 45, it caps at a dive.
		assertEquals(30.0f, Gliding.pitch(30, 30, 0.5, -0.02), EPS);
		// atan2(3, 10) is 16.7, inside the band.
		assertEquals((float) Math.toDegrees(Math.atan2(3, 10)), Gliding.pitch(3, 10, 0.5, -0.02), 0.01f);
	}

	@Test
	void atTheSurfaceTheNoseIsLevel() {
		assertEquals(0.0f, Gliding.pitch(1.0, 40, 0.4, -0.02), EPS);
		assertEquals(0.0f, Gliding.pitch(0.4, 1.0, 0.4, -0.6), EPS);
	}

	@Test
	void belowFlyingSpeedTheNoseGoesDownToBuyAirspeed() {
		float level = Gliding.pitch(20, 100, 0.5, -0.02);
		float slow = Gliding.pitch(20, 100, 0.1, -0.02);
		assertEquals(level + 10.0f, slow, 0.01f);
	}

	@Test
	void aFastDescentPullsTheNoseUpInstead() {
		// A shallow line (2.9 degrees) with a falling body turns into a flare, not a dive.
		float flaring = Gliding.pitch(5, 100, 0.5, -0.8);
		assertEquals((float) Math.toDegrees(Math.atan2(5, 100)) - 18.0f, flaring, 0.01f);
		assertTrue(flaring < 0.0f, "a fast body at a shallow angle should be nose-up: " + flaring);
	}

	@Test
	void theFlareAndDiveBandsAreTheCaps() {
		// A nose-up command is the aim minus the flare band, so a shallow line ends near -18: the aim is
		// never negative above the surface, and the -20 cap only guards the impossible.
		assertEquals((float) Math.toDegrees(Math.atan2(2, 400)) - 18.0f,
				Gliding.pitch(2, 400, 0.6, -1.2), 0.01f);
		assertEquals(30.0f, Gliding.pitch(200, 1, 0.0, -0.1), EPS);
	}

	@Test
	void aForcedLandingFliesTheDiveBand() {
		assertEquals(30.0f, Gliding.landingPitch(), EPS);
	}

	// ---- the start check ----

	private static Gliding.Start start(boolean fallFlying, boolean canGlide, boolean inLiquid,
									   boolean onGround, boolean hasGlider, boolean worn) {
		return new Gliding.Start(fallFlying, canGlide, inLiquid, onGround, hasGlider, worn);
	}

	@Test
	void airborneWithAGoodGliderTheGameStartsIt() {
		Gliding.Start ok = start(false, true, false, false, true, false);
		assertTrue(ok.gameWouldStart());
		assertNull(ok.refusal());
	}

	@Test
	void onTheGroundTheGameRefusesAndSaysSo() {
		Gliding.Start ground = start(false, false, false, true, true, false);
		assertFalse(ground.gameWouldStart());
		assertEquals(Gliding.Refusal.ON_GROUND, ground.refusal());
	}

	@Test
	void noElytraIsNamedAsNoElytra() {
		assertEquals(Gliding.Refusal.NO_GLIDER, start(false, false, false, false, false, false).refusal());
	}

	@Test
	void anAlmostBrokenElytraIsNamedAsWorn() {
		assertEquals(Gliding.Refusal.GLIDER_WORN, start(false, false, false, false, true, true).refusal());
	}

	@Test
	void liquidIsThePlayersOwnExtraTerm() {
		Gliding.Start wet = start(false, true, true, false, true, false);
		assertFalse(wet.gameWouldStart());
		assertEquals(Gliding.Refusal.IN_LIQUID, wet.refusal());
	}

	@Test
	void alreadyFlyingIsReportedAsSuch() {
		assertEquals(Gliding.Refusal.ALREADY_GLIDING, start(true, true, false, false, true, false).refusal());
	}

	// ---- ending ----

	@Test
	void onTheGroundTheGlideHasLanded() {
		assertEquals(Gliding.End.LANDED, Gliding.ended(true, true, false));
		assertEquals(Gliding.End.LANDED, Gliding.ended(false, true, false));
	}

	@Test
	void aWingTheGameTookAwayEndsTheGlide() {
		assertEquals(Gliding.End.GLIDER_GONE, Gliding.ended(true, false, false));
		assertEquals(Gliding.End.GLIDER_GONE, Gliding.ended(false, false, false));
	}

	@Test
	void aHealthyGlideIsNotOver() {
		assertEquals(Gliding.End.NONE, Gliding.ended(true, false, true));
	}

	// ---- rockets ----

	@Test
	void aRocketIsSpentOnlyWhenSlowFarAndOffCooldown() {
		assertTrue(Gliding.boostWanted(0.1, 40, true, 40));
		assertFalse(Gliding.boostWanted(0.4, 40, true, 40), "already flying fast");
		assertFalse(Gliding.boostWanted(0.1, 4, true, 40), "almost there");
		assertFalse(Gliding.boostWanted(0.1, 40, false, 40), "no rocket");
		assertFalse(Gliding.boostWanted(0.1, 40, true, 10), "the last boost is still burning");
	}

	@Test
	void theReserveIsMoreThanASecondAndTakeOffNeedsMoreThanTheReserve() {
		// One point is 20 ticks, so the reserve alone is two seconds of flight.
		assertTrue(Gliding.RESERVE_POINTS * 20 >= 40);
		assertTrue(Gliding.MIN_TAKE_OFF_POINTS > Gliding.RESERVE_POINTS);
	}
}
