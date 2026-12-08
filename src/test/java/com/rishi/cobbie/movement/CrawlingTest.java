package com.rishi.cobbie.movement;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.EntityDimensions;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Crawling — the body he wears under a one-block gap.
 *
 * <p>The numbers are not chosen here: the height is {@code Avatar.SWIMMING_BB_HEIGHT}, the width is his
 * own, and the eye is the two thirds of the box that {@code Avatar}'s pose table gives its crawling body.
 * What this pins is the consequence — that the box is short enough for the pathfinder to see a one-block
 * gap as a way through, which is the whole reason the body exists.
 */
class CrawlingTest {

	/** A standing body of his own proportions: the width his type declares, 1.8 tall. */
	private static final EntityDimensions STANDING = EntityDimensions.scalable(0.6f, 1.8f).withEyeHeight(1.62f);

	@Test
	void theHeightIsTheGamesOwnCrawlingHeight() {
		assertEquals(Avatar.SWIMMING_BB_HEIGHT, Crawling.box(STANDING).height(), 1.0e-6f);
	}

	@Test
	void theWidthIsHisOwnRatherThanAPlayersShoulders() {
		EntityDimensions wide = EntityDimensions.scalable(1.4f, 2.4f);
		assertEquals(1.4f, Crawling.box(wide).width(), 1.0e-6f);
	}

	@Test
	void theEyeSitsTwoThirdsOfTheWayUp() {
		// Avatar's pose table gives its 0.6-tall crawling body an eye at 0.4, which is two thirds.
		assertEquals(Avatar.SWIMMING_BB_HEIGHT * 2.0f / 3.0f, Crawling.box(STANDING).eyeHeight(), 1.0e-6f);
	}

	@Test
	void theCrawlingBodyFitsAGapTheStandingBodyCannot() {
		// WalkNodeEvaluator sizes its column from floor(height + 1): two blocks for a standing body, one
		// for this one. That is the difference between "no path" at a one-high tunnel and a route through.
		assertEquals(2, Mth.floor(STANDING.height() + 1.0f));
		assertEquals(1, Mth.floor(Crawling.box(STANDING).height() + 1.0f));
	}

	@Test
	void theCrawlingBodyIsShorterThanStanding() {
		assertTrue(Crawling.box(STANDING).height() < STANDING.height());
	}
}
