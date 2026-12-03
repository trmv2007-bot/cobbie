package com.rishi.cobbie.presence;

/**
 * What following does when he cannot get to his owner.
 *
 * <p>Two reasons produce the same fingerprint — no path, no movement, no words: the owner's chunk is not
 * loaded (nothing to walk into), and the pathfinder keeps refusing (a way that does not exist). Both used to be
 * a bare {@code return} in the follow loop: nothing asked for, nothing said, retried on a timer forever, which
 * is a companion looping in silence, and silence is the failure this project keeps removing — the same reason
 * the wake-up line exists.
 *
 * <p>So the wait is bounded and named, one episode at a time:
 * <ul>
 *   <li>the first tick of an episode he says one line — {@link #UNSEEN_LINE} — and never repeats it for that
 *       episode;</li>
 *   <li>inside the deadline he waits, because a chunk that is loading is not a chunk that is gone and a path
 *       that was refused once may exist on the next attempt;</li>
 *   <li>past the deadline the state is {@link Step#GAVE_UP}: the fast retries stop, so the pathfinder is not
 *       hammered at nothing, and he stays quiet;</li>
 *   <li>when the owner's chunk is back, or a path is found, the episode ends and following resumes on the same
 *       tick, with the state cleared so a later disappearance is a new episode and may speak once more.</li>
 * </ul>
 *
 * <p>Pure Java on purpose: this is a decision, not a world read, so the whole boundary is testable without a
 * game. The entity supplies one reason and one tick count and acts on the answer.
 */
public final class FollowSight {

	/** His wording when he cannot see where they are. Lower case, like every other line of his. */
	public static final String UNSEEN_LINE = "i can't see where you are from here";

	/** How long a chunk, or a refused path, has to last before he stops trying so hard. Ten seconds is generous. */
	public static final long DEFAULT_DEADLINE_TICKS = 200;

	/** Why he cannot act on the follow this tick. Only {@link #VISIBLE} means "follow normally". */
	public enum Sight {
		/** The owner is in a loaded chunk and the last attempt found a way: follow. */
		VISIBLE,
		/** The owner's chunk is not loaded, so there is nothing to path into. */
		UNLOADED,
		/** The owner is here and the pathfinder has refused, repeatedly: no way exists from here. */
		UNREACHABLE
	}

	/** One tick's answer. */
	public enum Step {
		/** Following normally. */
		VISIBLE,
		/** The episode has just begun: say the line, once for this episode. */
		SPEAK,
		/** Cannot get to them, inside the deadline: wait and keep trying. */
		WAITING,
		/** Cannot get to them past the deadline: stop trying so hard, and stay quiet. */
		GAVE_UP
	}

	private final long deadlineTicks;
	private long hiddenSince = -1;
	private Step last = Step.VISIBLE;

	public FollowSight() {
		this(DEFAULT_DEADLINE_TICKS);
	}

	public FollowSight(long deadlineTicks) {
		this.deadlineTicks = Math.max(1, deadlineTicks);
	}

	/**
	 * Advance the state by one tick.
	 *
	 * @param sight why he cannot follow this tick, or {@link Sight#VISIBLE}
	 * @param tick  the entity's own tick count; only differences matter
	 * @return what this tick should do
	 */
	public Step onTick(Sight sight, long tick) {
		if (sight == Sight.VISIBLE) {
			// Back in reach: the episode is over, including the right to say the line again next time.
			hiddenSince = -1;
			last = Step.VISIBLE;
			return last;
		}
		if (hiddenSince < 0) {
			hiddenSince = tick;
			last = Step.SPEAK;
			return last;
		}
		last = tick - hiddenSince >= deadlineTicks ? Step.GAVE_UP : Step.WAITING;
		return last;
	}

	/** What the last tick decided, for a caller that has to report the state. */
	public Step last() {
		return last;
	}

	/** True while he has given up: out of reach, past the deadline, and no longer trying so hard. */
	public boolean gaveUp() {
		return last == Step.GAVE_UP;
	}
}
