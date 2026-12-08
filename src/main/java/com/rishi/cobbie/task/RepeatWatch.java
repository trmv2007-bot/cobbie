package com.rishi.cobbie.task;

import com.rishi.cobbie.action.ActionIntent;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Notices that he is doing the same thing over and over and has stopped getting anywhere.
 *
 * <h2>What it counts</h2>
 * A <b>start</b> of one verb at one target, where the previous start of that same verb and target did
 * not succeed. A start is a decision, not a retry: the runner's own retry of a step it already began is
 * left to the retry budget, so a budget of two is three attempts and still one start here. The identity is the verb, the noun and, when the intent carries one, the place: mining
 * stone at 10 64 3 and mining stone at 11 64 3 are different targets, because the second is a different
 * block and a companion is allowed to try somewhere else.
 *
 * <h2>Why failures only</h2>
 * Some verbs are <i>meant</i> to repeat — swinging at the same zombie until it dies is one action done
 * several times, not a loop — and counting starts alone would stop every fight he ever had. A repeat
 * that succeeded is progress. A repeat that failed is the shape this exists for: the runner's own retry
 * budget re-offers an identical step, and a model re-planning after a report re-issues the same one.
 *
 * <h2>The numbers, and why</h2>
 * {@link #LIMIT} = 3 starts, {@link #WINDOW_MILLIS} = 180 s. A step's own deadline is 60 s
 * ({@code CobbieEntity.STEP_DEADLINE_TICKS}), so three starts of the same action can sit at most
 * about two minutes apart even when each one burns its whole deadline before failing; 180 s therefore
 * covers the slowest honest repeat of a failing step, and is short enough that a retry three minutes
 * later is treated as a new attempt at a changed world rather than a loop. Two starts is too few — one
 * transient refusal is normal — and four is too many: the owner has watched him fail four times before
 * anything is said.
 *
 * <h2>The third start is the one that does not happen</h2>
 * He stops when he is about to start it, not after it fails: letting it run and stopping the fourth
 * spends an attempt on something the count has already decided. Three is measured in decisions — the
 * next step in a plan, or the next plan — because a single step's retries are already bounded by its
 * own budget. On a trip the streak is cleared, so the
 * guard stops one decision's runaway rather than banning the action — the owner's next instruction, or
 * the model's next plan, gets a fresh count and the same honest three tries.
 *
 * <p>No Minecraft types and no clock of its own: every method takes the time, which is what makes the
 * count, the window and the reset exact in a unit test.
 */
public final class RepeatWatch {

	/** Starts of the same verb and target that end a job. */
	public static final int LIMIT = 3;

	/** How far back the starts may be, in milliseconds. */
	public static final long WINDOW_MILLIS = 180_000L;

	/** Beyond this many remembered targets, stale entries are dropped. */
	private static final int MAX_TRACKED = 32;

	/** A start that must not happen, and how many starts of it the window already holds. */
	public record Streak(String key, int attempts) {}

	private static final class Attempts {
		int starts;
		long firstStartMillis;
		boolean lastFailed;
	}

	private final Map<String, Attempts> tracked = new HashMap<>();

	/**
	 * The identity of a step. Case and surrounding blanks are not identity: the parser hands back what
	 * the model wrote, and "Mine" and " mine " are the same intention.
	 */
	public static String key(ActionIntent intent) {
		if (intent == null) return "";
		String verb = intent.action() == null ? "" : intent.action().trim().toLowerCase(Locale.ROOT);
		String target = intent.target() == null ? "" : intent.target().trim().toLowerCase(Locale.ROOT);
		boolean placed = intent.x() != 0 || intent.y() != 0 || intent.z() != 0;
		return placed ? verb + "|" + target + "|" + intent.x() + "," + intent.y() + "," + intent.z()
				: verb + "|" + target;
	}

	/**
	 * Note that a step is about to start.
	 *
	 * @return null when it may start; a {@link Streak} when this start is the {@link #LIMIT}th inside the
	 *         window and must be refused instead
	 */
	public Streak start(String key, long nowMillis) {
		if (key == null || key.isEmpty()) return null;
		prune(nowMillis);
		Attempts a = tracked.get(key);
		if (a == null) {
			a = new Attempts();
			// The run begins at this start. Leaving this at 0 made the first failure look older than the
			// window on a wall clock, which cleared the entry and hid every loop — the unit test only
			// passed because it counted in hundreds, not epoch milliseconds.
			a.firstStartMillis = nowMillis;
			tracked.put(key, a);
		} else if (nowMillis - a.firstStartMillis > WINDOW_MILLIS || !a.lastFailed) {
			// Outside the window, or the last attempt at this target was not a failure: a new run of
			// attempts begins here rather than continuing an old one.
			a.starts = 0;
			a.firstStartMillis = nowMillis;
		}
		a.starts++;
		a.lastFailed = false;
		if (a.starts >= LIMIT) {
			tracked.remove(key);   // the stop is this run's end; the next instruction gets a fresh count
			return new Streak(key, a.starts);
		}
		return null;
	}

	/**
	 * Note how a step settled. Only a failure keeps the streak alive; a success ends it, whatever the
	 * verb, because something changed.
	 */
	public void settled(String key, boolean success, long nowMillis) {
		if (key == null || key.isEmpty()) return;
		if (success) {
			tracked.remove(key);
			return;
		}
		Attempts a = tracked.get(key);
		if (a == null) return;
		if (nowMillis - a.firstStartMillis > WINDOW_MILLIS) {
			// The attempt was still running when the window closed; its failure is not part of a run.
			tracked.remove(key);
			return;
		}
		a.lastFailed = true;
	}

	/** How many starts of this key the window currently holds. Diagnostics and tests. */
	public int starts(String key) {
		Attempts a = tracked.get(key);
		return a == null ? 0 : a.starts;
	}

	public void reset() {
		tracked.clear();
	}

	/** Forget targets whose runs are over, so a long session cannot grow this without bound. */
	private void prune(long nowMillis) {
		if (tracked.size() < MAX_TRACKED) return;
		tracked.entrySet().removeIf(e -> nowMillis - e.getValue().firstStartMillis > WINDOW_MILLIS);
	}
}
