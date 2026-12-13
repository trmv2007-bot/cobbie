package com.rishi.cobbie.opportunity;

/**
 * Whether a card's own steps can finish inside the rules that will govern them.
 *
 * <p>The assessor already proves a candidate can <b>start</b>: every family asks its first step's own
 * gate. RIS-247 was that same question asked one step too few. A {@code find} errand started beside the
 * owner and the companion's own 24-block return rule cancelled it 120-140 ticks later, eight times in
 * one measured day, because the wander aimed 26-48 blocks from the owner while the rule cancels at 24.
 * The card could start; by construction it could never finish.
 *
 * <p>This class is the second question, in arithmetic only: the runner's step ceiling, the plan's own
 * time budget, and the furthest the body would be from the owner while its steps run. The separation
 * rule compares distance to the owner with a strict {@code >}, so a step exactly on the limit is one
 * tick away from a cancellation; the check keeps a one-block guard for the body's half-block offset.
 *
 * <p><b>The exemptions are the rules that outrank the return.</b> {@code return} is the remedy for the
 * separation itself, and a {@code protect}/{@code fight} is a threat, which
 * {@link com.rishi.cobbie.presence.SeparationReturn} suspends the return for rather than cancelling the
 * plan. Every other family obeys the limit or is not offered.
 *
 * <p>Pure: no world, no entity. The assessor supplies what it read, so the boundary is exact ticks and
 * blocks in a unit test rather than a wait.
 */
public final class Completability {

	/**
	 * The wander's own minimum: {@code exploreSomewhereNearby} refuses a target under eight blocks from
	 * the body, so an errand with less room than that has nowhere to go.
	 */
	public static final int MIN_ERRAND_BLOCKS = 8;

	/** One block of room for the body's half-block offset and the strict {@code >} of the return rule. */
	public static final int SEPARATION_GUARD = 1;

	private Completability() {}

	/**
	 * How far from the owner a bounded wander may aim, or {@code -1} when no useful errand fits.
	 *
	 * <p>The walk out and the walk back both have to stay inside two rules: the separation limit around
	 * the owner, and the wander verb's own range around the body. A target within {@code radius} of the
	 * owner is at most {@code radius + distanceFromOwner} from the body, so the radius is the smaller of
	 * the two budgets. This is the number the {@code find} card uses; nothing else in the shortlist
	 * takes him away from the owner.
	 *
	 * @param separationLimit   the configured {@code separation_limit_blocks}
	 * @param navigationRange   the configured {@code navigation_range}
	 * @param explorationRadius the configured {@code exploration_radius}
	 * @param distanceFromOwner how far the body stands from the owner now
	 * @return the radius in blocks, or {@code -1} when it is below {@link #MIN_ERRAND_BLOCKS}
	 */
	public static int findRadius(int separationLimit, int navigationRange, int explorationRadius,
			double distanceFromOwner) {
		int walk = Math.max(8, Math.max(navigationRange, explorationRadius));
		int byWalk = (int) Math.floor(walk - Math.max(0.0, distanceFromOwner));
		int bySeparation = separationLimit - SEPARATION_GUARD;
		int radius = Math.min(bySeparation, byWalk);
		return radius < MIN_ERRAND_BLOCKS ? -1 : radius;
	}

	/**
	 * Whether the plan the card would start can reach its own ending.
	 *
	 * @param kind               the family, for the two rules that outrank separation
	 * @param steps              how many steps the card carries
	 * @param estimatedTicks     how long the card says it will take
	 * @param furthestFromOwner  the furthest the body would be from the owner, or a negative number
	 *                           when there is no owner in this level to measure against
	 * @param stepLimit          the runner's {@code plan_step_limit}
	 * @param timeoutTicks       the runner's {@code task_timeout_seconds} in ticks
	 * @param separationLimit    the configured {@code separation_limit_blocks}
	 * @return false when the runner or a rule would stop the plan before its last step
	 */
	public static boolean fits(Opportunity.Kind kind, int steps, int estimatedTicks,
			double furthestFromOwner, int stepLimit, int timeoutTicks, int separationLimit) {
		if (steps < 1 || steps > Math.max(1, stepLimit)) return false;
		if (estimatedTicks < 1 || estimatedTicks > Math.max(1, timeoutTicks)) return false;
		if (furthestFromOwner < 0) return true; // no owner in this level, so no return rule to obey
		if (kind == Opportunity.Kind.RETURN || kind == Opportunity.Kind.PROTECT
				|| kind == Opportunity.Kind.FIGHT) return true;
		return furthestFromOwner <= separationLimit - SEPARATION_GUARD;
	}
}
