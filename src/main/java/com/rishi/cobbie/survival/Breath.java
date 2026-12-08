package com.rishi.cobbie.survival;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Water, and the one rule that governs it: <b>crossing is travel, going under is a dive, and a dive is
 * only started when the air he carries can bring him back</b>.
 *
 * <h2>What the game already does, and what this class does not</h2>
 * Oxygen is the game's. {@code LivingEntity.baseTick} drops a mob's air by one each tick while its eye
 * is in water, refills it by four up to {@code getMaxAirSupply()} (300 ticks) with the eye out, and
 * applies {@code damageSources().drown()} for 2.0 every twenty ticks once the supply passes -20. A
 * {@code PathfinderMob} body drowns exactly as a player does, with the same numbers, and nothing in
 * this class repeats any of that: {@link #plan} only reads what the game has already charged him.
 *
 * <p>What the game does not do is decide. A land mob has no reason to go under and no reason to come
 * up; it floats or it sinks. The deciding is here, in one function, and the three questions it answers
 * are the whole policy:
 *
 * <ol>
 *   <li><b>Is he running out?</b> At or below {@link #AIR_FLOOR} ticks of air with his eye in water, he
 *       goes up and stays up until his eyes leave the water. Seven seconds is the floor because the
 *       first drown damage arrives fifteen seconds after his head goes under, and the climb back from
 *       the deepest dive he is allowed to start is budgeted inside it.</li>
 *   <li><b>Can he get out?</b> The water above him has to end in air. Ice, stone, a roof or a hull over
 *       the column means he cannot breathe where he is, and he swims for the nearest open water inside
 *       {@link #SEARCH_RADIUS} instead of drowning quietly under it.</li>
 *   <li><b>Is the way down affordable?</b> A goal below the surface is a dive. Starting one is priced
 *       as the full round trip — twice the distance, at {@link #TICKS_PER_BLOCK} ticks a block, plus
 *       the floor and {@link #DIVE_MARGIN} — and is refused when a full lung cannot pay for it. Half
 *       way down, what matters is only the way back, so he keeps descending while the climb from where
 *       he is still fits in the air he has. From a full breath that is {@link #MAX_DIVE} blocks and no
 *       more. The same arithmetic answers every reason to go down — following his owner, collecting
 *       something, or getting away from a mob — because "how deep can I go on this breath" does not
 *       depend on why he wants to.</li>
 * </ol>
 *
 * <p>A living thing that can breathe under water (the game's own {@code canBreatheUnderwater}, water
 * breathing or conduit power) skips the third question entirely: a budget is for someone who has to
 * come back up.
 *
 * <h2>Bubble columns are the game's, and none of them may end in lava</h2>
 * The lift and the drag are {@code Entity.onInsideBubbleColumn} and {@code onAboveBubbleColumn} —
 * {@link #columnStroke} only reads which one is at his square so the swim assist can keep its hands off
 * the vertical there. A column that drags down toward lava is the one water route that can kill him
 * without his air being involved, so {@link #dragsIntoHazard} answers that, and the body leaves the
 * column sideways rather than riding it down.
 */
public final class Breath {

	/**
	 * Air, in ticks, at or below which he stops descending and starts climbing.
	 *
	 * <p>Seven seconds: the first drown damage arrives fifteen seconds after his head goes under, so
	 * this is the half of the lung he refuses to spend going down, and it is more than the deepest dive
	 * the admission test below allows him to be at when it trips.
	 */
	public static final int AIR_FLOOR = 140;

	/**
	 * Air, in ticks, that a dive costs on top of the distance: the descent is slower than the climb, a
	 * current can push him sideways, and a landing is not a touch-and-go.
	 */
	public static final int DIVE_MARGIN = 40;

	/**
	 * How many ticks one block of climb is budgeted at.
	 *
	 * <p>The swim assist's own cap is 0.16 blocks a tick (6.25 ticks a block), but water drag means the
	 * climb is slower than the cap; eight ticks a block is the conservative figure the rule uses, so a
	 * dive it allows is a dive he can actually come back from. {@code CobbieAscentTest} prints the
	 * measured figure beside it.
	 */
	public static final int TICKS_PER_BLOCK = 8;

	/** How far round him open water is looked for when the surface above him is covered. */
	public static final int SEARCH_RADIUS = 16;

	/** How deep below a downward column lava still makes the column a refusal. */
	public static final int LAVA_DROP = 5;

	/** Air, in ticks, at which a line about water may be said again: four fifths of a lung. */
	public static final int AIR_CLEARED = 240;

	/** The deepest dive a full breath buys, in blocks: {@code (300 - 140 - 40) / (2 * 8)}. */
	public static final int MAX_DIVE = (300 - AIR_FLOOR - DIVE_MARGIN) / (2 * TICKS_PER_BLOCK);

	/** Where the body should be going vertically. */
	public enum Stroke {
		/** Stay at the waterline; the plant of a crossing or of a wait. */
		HOLD,
		/** Climb until the eyes are out of water. */
		UP,
		/** Go down toward the goal. */
		DOWN
	}

	/** Why the stroke is what it is. Three of these have a sentence of their own; the rest are quiet. */
	public enum Why {
		DRY,
		BREATHING,
		LOW_AIR,
		CAPPED,
		NOTHING_TO_DO,
		AT_SURFACE,
		CAN_BREATHE,
		AFFORDABLE,
		CONTINUE,
		TOO_DEEP
	}

	public record Plan(Stroke stroke, Why why) {}

	private Breath() {}

	// ------------------------------------------------------------------
	// The rule
	// ------------------------------------------------------------------

	/**
	 * What his body should do in the water this tick, and why.
	 *
	 * <p>{@code goal} is where he is trying to get to (the navigator's target, the walk in flight, or
	 * the owner); null when nothing is asking him to be anywhere. The order of the questions is the
	 * policy: not being in water is not a water decision at all, air outranks every destination, a
	 * covered surface outranks it too, and only then is the way down priced.
	 */
	public static Plan plan(LivingEntity body, BlockPos goal) {
		if (!body.isInWater()) return new Plan(Stroke.HOLD, Why.DRY);
		BlockPos feet = body.blockPosition();
		double surface = surfaceY(body.level(), feet);
		boolean eyesUnder = body.isEyeInFluid(FluidTags.WATER);
		if (eyesUnder) {
			if (body.getAirSupply() <= AIR_FLOOR) return new Plan(Stroke.UP, Why.LOW_AIR);
			if (!surfaceOpen(body.level(), feet)) return new Plan(Stroke.UP, Why.CAPPED);
		}
		if (goal == null) return eyesUnder
				? new Plan(Stroke.UP, Why.NOTHING_TO_DO)
				: new Plan(Stroke.HOLD, Why.BREATHING);
		int depth = (int) Math.ceil(surface - goal.getY());
		if (depth <= 1) return eyesUnder
				? new Plan(Stroke.UP, Why.AT_SURFACE)
				: new Plan(Stroke.HOLD, Why.BREATHING);
		if (canBreathe(body)) return new Plan(Stroke.DOWN, Why.CAN_BREATHE);
		if (diveFits(body.getAirSupply(), depth)) return new Plan(Stroke.DOWN, Why.AFFORDABLE);
		if (eyesUnder) {
			// Half way down. What matters now is only the way back: descend while the climb from where
			// he is still fits, climb the moment it does not.
			int depthNow = (int) Math.ceil(surface - body.getY());
			if (!returnFits(body.getAirSupply(), depthNow)) return new Plan(Stroke.UP, Why.LOW_AIR);
			return diveFits(body.getMaxAirSupply(), depth)
					? new Plan(Stroke.DOWN, Why.CONTINUE)
					: new Plan(Stroke.HOLD, Why.TOO_DEEP);
		}
		// Breathing at the surface. A full lung cannot pay for this dive, so it is not a dive he may
		// start at all: the refusal, said once. Otherwise he waits for the lung to fill — the dive
		// starts the tick the budget covers it, with no separate threshold to keep in step.
		return diveFits(body.getMaxAirSupply(), depth)
				? new Plan(Stroke.HOLD, Why.BREATHING)
				: new Plan(Stroke.HOLD, Why.TOO_DEEP);
	}

	/** Whether the game would let him breathe under water, by its own body and effect rules. */
	public static boolean canBreathe(LivingEntity body) {
		return body.canBreatheUnderwater()
				|| body.hasEffect(MobEffects.WATER_BREATHING)
				|| body.hasEffect(MobEffects.CONDUIT_POWER);
	}

	/** Ticks of air a dive to {@code depth} and back needs, at the rule's own climbing figure. */
	public static int roundTripTicks(int depth) {
		return 2 * Math.max(0, depth) * TICKS_PER_BLOCK;
	}

	/** Ticks of air the climb back from {@code depth} needs, with the floor and the margin. */
	public static int returnTicks(int depth) {
		return Math.max(0, depth) * TICKS_PER_BLOCK + AIR_FLOOR + DIVE_MARGIN;
	}

	/** Whether the air he has now pays for the whole round trip to {@code depth}. */
	public static boolean diveFits(int air, int depth) {
		return roundTripTicks(depth) + AIR_FLOOR + DIVE_MARGIN <= air;
	}

	/** Whether the air he has now pays for the climb back from {@code depth}. */
	public static boolean returnFits(int air, int depth) {
		return returnTicks(depth) <= air;
	}

	/** Whether his eye in water and his air at the floor means the next stroke is up. */
	public static boolean mustAscend(int air, boolean eyeInWater) {
		return eyeInWater && air <= AIR_FLOOR;
	}

	/** Whether a line about water may be said again: he is breathing with four fifths of a lung. */
	public static boolean cleared(int air, boolean eyeInWater) {
		return !eyeInWater && air >= AIR_CLEARED;
	}

	// ------------------------------------------------------------------
	// Reading the water around him
	// ------------------------------------------------------------------

	/** Y of the top face of the highest water block in his column, rose or not. */
	public static double surfaceY(BlockGetter level, BlockPos feet) {
		BlockPos top = topWater(level, feet);
		return top.getY() + 0.9;
	}

	/** Whether the water above him ends in air, so a climb reaches breathable space. */
	public static boolean surfaceOpen(BlockGetter level, BlockPos feet) {
		BlockPos top = topWater(level, feet);
		return level.getBlockState(top.above()).isAir();
	}

	/**
	 * The block that stops him reaching air, in the words a person would use for it: "ice", "snow",
	 * "a roof". Read from the block above the top of his water column, so the sentence he says names
	 * the thing that is actually there.
	 */
	public static String cover(BlockGetter level, BlockPos feet) {
		BlockPos top = topWater(level, feet);
		BlockState state = level.getBlockState(top.above());
		if (state.isAir()) return "nothing";
		if (state.is(Blocks.ICE) || state.is(Blocks.BLUE_ICE) || state.is(Blocks.PACKED_ICE)
				|| state.is(Blocks.FROSTED_ICE)) return "ice";
		if (state.is(Blocks.SNOW)) return "snow";
		return "a roof";
	}

	/** The highest water block in his column; his own square when the column is not water at all. */
	private static BlockPos topWater(BlockGetter level, BlockPos feet) {
		BlockPos top = feet;
		if (!level.getFluidState(top).is(FluidTags.WATER)) return top;
		for (int i = 0; i < 64; i++) {
			BlockPos above = top.above();
			if (!level.getFluidState(above).is(FluidTags.WATER)) return top;
			top = above;
		}
		return top;
	}

	/**
	 * The nearest square at his own depth whose water reaches open air, or null.
	 *
	 * <p>Bounded on purpose: a companion who searches an ocean for a hole in the ice spends his whole
	 * breath searching. Sixteen blocks is further than the floor's seven seconds can swim and still
	 * leave a stroke, and a square whose column is open is a square where the climb he is about to make
	 * ends in breath.
	 */
	public static BlockPos openWaterNear(BlockGetter level, BlockPos feet, int radius) {
		BlockPos best = null;
		double bestDistance = Double.MAX_VALUE;
		for (BlockPos probe : BlockPos.betweenClosed(
				feet.offset(-radius, 0, -radius), feet.offset(radius, 0, radius))) {
			if (!level.getFluidState(probe).is(FluidTags.WATER)) continue;
			if (!surfaceOpen(level, probe)) continue;
			double distance = probe.distSqr(feet);
			if (distance < bestDistance) {
				bestDistance = distance;
				best = probe.immutable();
			}
		}
		return best;
	}

	/** Which way the game's own bubble column is pushing him, or null when he is not in one. */
	public static Stroke columnStroke(BlockGetter level, BlockPos feet) {
		BlockState here = level.getBlockState(feet);
		if (here.is(Blocks.BUBBLE_COLUMN)) {
			return here.getValue(BubbleColumnBlock.DRAG_DOWN) ? Stroke.DOWN : Stroke.UP;
		}
		// The block above a column is where the game applies the mouth of it.
		BlockState below = level.getBlockState(feet.below());
		if (below.is(Blocks.BUBBLE_COLUMN)) {
			return below.getValue(BubbleColumnBlock.DRAG_DOWN) ? Stroke.DOWN : Stroke.UP;
		}
		return null;
	}

	/**
	 * Whether a column that is pulling him down ends in lava within {@link #LAVA_DROP} blocks of the
	 * bottom of the column — not of his own square, because the column is what carries him there.
	 */
	public static boolean dragsIntoHazard(BlockGetter level, BlockPos feet) {
		if (columnStroke(level, feet) != Stroke.DOWN) return false;
		BlockPos bottom = level.getBlockState(feet).is(Blocks.BUBBLE_COLUMN) ? feet : feet.below();
		for (int i = 0; i < 64; i++) {
			if (!level.getBlockState(bottom.below()).is(Blocks.BUBBLE_COLUMN)) break;
			bottom = bottom.below();
		}
		for (int i = 1; i <= LAVA_DROP; i++) {
			if (level.getFluidState(bottom.below(i)).is(FluidTags.LAVA)) return true;
		}
		return false;
	}

	/**
	 * The nearest square beside a downward column that he can be in and that is not the column, or
	 * null.
	 *
	 * <p>This is how a refusal is carried out: the game owns the pull, so the body has to leave
	 * sideways rather than stop it. Water or air both count — a column that ends in lava is often a
	 * column in air, and stepping out of it means falling beside it, not swimming.
	 */
	public static BlockPos columnExit(BlockGetter level, BlockPos feet, int radius) {
		BlockPos best = null;
		double bestDistance = Double.MAX_VALUE;
		for (BlockPos probe : BlockPos.betweenClosed(
				feet.offset(-radius, 0, -radius), feet.offset(radius, 0, radius))) {
			if (columnStroke(level, probe) == Stroke.DOWN) continue;
			if (level.getFluidState(probe).is(FluidTags.LAVA)) continue;
			BlockPos above = probe.above();
			if (!level.getFluidState(probe).is(FluidTags.WATER)
					&& !level.getBlockState(probe).isAir()) continue;
			// Two squares of headroom, so the step out is into a space his body fits in.
			if (!level.getBlockState(above).isAir()
					&& !level.getFluidState(above).is(FluidTags.WATER)) continue;
			double distance = probe.distSqr(feet);
			if (distance < bestDistance) {
				bestDistance = distance;
				best = probe.immutable();
			}
		}
		return best;
	}

	/** Whether his eyes are under water, by the game's own test. */
	public static boolean submerged(LivingEntity body) {
		return body.isInWater() && body.isEyeInFluid(FluidTags.WATER);
	}

	/** One line with the two numbers the rule reads, for a status readout or a failure message. */
	public static String describe(LivingEntity body) {
		int air = body.getAirSupply();
		return "air " + air + "/" + body.getMaxAirSupply()
				+ (submerged(body) ? ", eyes under" : ", breathing")
				+ (canBreathe(body) ? ", can breathe under water" : "");
	}
}
