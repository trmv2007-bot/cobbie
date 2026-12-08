package com.rishi.cobbie.movement;

import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.EntityDimensions;

/**
 * The body he wears under a one-block gap.
 *
 * <p>A mob's body never changes with its pose: {@code LivingEntity.getDimensions(Pose)} is final and
 * asks {@code getDefaultDimensions(Pose)}, whose mob answer is the entity type's standing box whatever
 * the pose says. That is why the pathfinder sized every route for a body 1.8 tall and reported "no path"
 * at a one-block tunnel, and why walking into one was a wall. The game does have a crawling body — it is
 * the box a player wears when the game forces them under a gap — so the height comes from the game's own
 * constant rather than from a number chosen here.
 *
 * <p>{@code Avatar.SWIMMING_BB_HEIGHT} is the height of that body (0.6), and {@code Avatar}'s pose table
 * gives it the standing width with the eye two thirds of the way up a 0.6-tall box, which is 0.4. The
 * width is his own, so a wide body would stay wide rather than being shrunk to a player's shoulders.
 */
public final class Crawling {

	/**
	 * Where the game puts the eye on its crawling body: two thirds of the box's height, which for
	 * {@code Avatar.SWIMMING_BB_HEIGHT} is the 0.4 its pose table states.
	 */
	private static final float EYE_FRACTION = 2.0f / 3.0f;

	private Crawling() {}

	/**
	 * The crawling body for a body that stands {@code standing} tall.
	 *
	 * <p>{@code scalable}, not {@code fixed}: the game scales a living body's box by its age and scale
	 * after this answer, and a fixed box would ignore both.
	 */
	public static EntityDimensions box(EntityDimensions standing) {
		return EntityDimensions.scalable(standing.width(), Avatar.SWIMMING_BB_HEIGHT)
				.withEyeHeight(Avatar.SWIMMING_BB_HEIGHT * EYE_FRACTION);
	}
}
