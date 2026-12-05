package com.rishi.cobbie.presence;

/**
 * The separation limit as a behaviour, not a measurement.
 *
 * <p>0.97.0 made the limit a config field, but only the recorder read it: he could walk to the far side
 * of a cave and stay there while the instrument counted a gap. This is the other half. Past the limit
 * he comes back, and the return is a state with an end rather than a walk that may or may not be
 * interrupted:
 *
 * <ul>
 *   <li>the first tick of an episode past the limit he says one line — {@link #DRIFT_LINE} — and never
 *       repeats it for that episode;</li>
 *   <li>the ticks after it are the return: quiet, with a fresh aim at most every
 *       {@link #QUIET_RETRY_TICKS}, the same three-second shape {@link FollowSight} gives its gave-up
 *       retry — so a way that does not exist is not hammered, and an owner who walks back into reach
 *       ends the episode without being told;</li>
 *   <li>inside the limit the episode is over, silently, and a later drift may speak once more.</li>
 * </ul>
 *
 * <p><b>What outranks the return is one list, and the caller states it.</b> A fight, fire, or a retreat
 * is {@link Step#SUSPENDED}: no line, no return, the instincts own his feet. A plan the owner gave is
 * {@link Step#HOLDING}: it is finished before he comes back, because the owner's instruction outranks
 * distance. Only an opportunity he chose himself yields — the caller drops it when {@link #open()} says
 * the return is owed — because his own project must not keep him away from his owner. And a body with
 * no loaded owner chunk to walk into is {@link Step#BLIND}: nothing is said, because "coming back" is
 * not something the world currently allows.
 *
 * <p>The comparison is the recorder's: strictly more than the limit. {@code Metrics.distance} draws the
 * same line with the same {@code >}, so the behaviour and the instrument cannot disagree about what a
 * separation is.
 *
 * <p>Pure Java on purpose: this is a decision, not a world read, so the whole rule is testable without
 * a game. The entity measures the distance, states what owns his feet, and acts on the answer.
 */
public final class SeparationReturn {

	/** His wording for the return. Lower case, like every other line of his. */
	public static final String DRIFT_LINE = "i drifted too far, coming back";

	/** The quiet shape of the retry: three seconds, the number {@link FollowSight} already uses. */
	public static final long QUIET_RETRY_TICKS = 60;

	/** What has his feet this tick. */
	public enum Work {
		/** Nothing: the return is simply following. */
		NONE,
		/** A plan the owner asked for, or an action he was given: finish it before coming back. */
		OWNER_ORDER,
		/** An opportunity he chose from the shortlist: it yields to the return. */
		OWN_CHOICE
	}

	/** One tick's answer. */
	public enum Step {
		/** Inside the limit. No return is owed. */
		NEAR,
		/** Past it, but a retreat, a hazard or a fight outranks coming back. */
		SUSPENDED,
		/** Past it, but the owner's own plan is still running: finish it first. */
		HOLDING,
		/** Past it, but there is no loaded owner chunk to walk into; the sight episode owns the words. */
		BLIND,
		/** The episode has just begun: say the line once, and start back. */
		SPEAK,
		/** The episode is open and the line has been said: keep coming back, quietly. */
		RETURN
	}

	private boolean open;
	private long lastAttemptTick = -1;
	private Step last = Step.NEAR;

	/**
	 * Advance the state by one tick.
	 *
	 * @param distance     blocks to the owner
	 * @param limitBlocks  the configured limit; the recorder's own strict {@code >}
	 * @param ownerLoaded  whether the owner's chunk is loaded, so there is a world to walk into
	 * @param urgentReason why the instincts own his feet, or null when nothing urgent is running
	 * @param work         what is in flight, if anything
	 * @param tick         the entity's tick count; only differences matter
	 * @return what this tick should do about the distance
	 */
	public Step onTick(double distance, int limitBlocks, boolean ownerLoaded, String urgentReason,
			Work work, long tick) {
		last = decide(distance, limitBlocks, ownerLoaded, urgentReason, work, tick);
		return last;
	}

	private Step decide(double distance, int limitBlocks, boolean ownerLoaded, String urgentReason,
			Work work, long tick) {
		if (distance <= limitBlocks) {
			// Back inside: the episode is over, including the right to speak again next time.
			open = false;
			lastAttemptTick = -1;
			return Step.NEAR;
		}
		if (urgentReason != null && !urgentReason.isBlank()) return Step.SUSPENDED;
		if (work == Work.OWNER_ORDER) return Step.HOLDING;
		if (!ownerLoaded) return Step.BLIND;
		if (!open) {
			open = true;
			// The first aim is due on this tick — the line is the start of the walk, not a substitute for
			// it — and the next one waits the full quiet interval.
			lastAttemptTick = tick - QUIET_RETRY_TICKS;
			return Step.SPEAK;
		}
		return Step.RETURN;
	}

	/**
	 * May the return aim again this tick? Once every {@link #QUIET_RETRY_TICKS} while the episode is
	 * open, with the first aim due on the tick the line is said. A caller that aims only when this says
	 * yes cannot hammer the pathfinder at a way that does not exist.
	 */
	public boolean dueAttempt(long tick) {
		if (!open) return false;
		if (tick - lastAttemptTick < QUIET_RETRY_TICKS) return false;
		lastAttemptTick = tick;
		return true;
	}

	/** True while a return is owed: past the limit, and nothing urgent or owner-given is running. */
	public boolean open() {
		return open;
	}

	/** What the last tick decided, for a caller that has to report the state. */
	public Step last() {
		return last;
	}
}
