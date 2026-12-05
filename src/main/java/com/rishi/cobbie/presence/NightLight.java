package com.rishi.cobbie.presence;

import net.minecraft.world.level.Level;

/**
 * The two numbers that keep him from carpeting the ground with torches.
 *
 * <p>Lighting what is dark is the second thing a companion can do that a player cannot do for themselves
 * while their hands are full, and it has exactly one failure mode: doing it everywhere. So the behaviour
 * is bounded twice, and both bounds are here rather than buried in the entity:
 *
 * <ul>
 *   <li><b>a cooldown</b> of {@link #COOLDOWN_TICKS} — twenty seconds between unprompted torches, which
 *       is long enough that the owner sees where the light came from;</li>
 *   <li><b>a cap</b> of {@link #PER_NIGHT} — a night's worth of light, counted against the game's own
 *       day counter so a night that starts at dusk really is one night, and underground (where a night
 *       never visibly comes) is still one counter per day.</li>
 * </ul>
 *
 * <p>The day is {@code getOverworldClockTime() / 24000}: the overworld's own clock, which keeps running
 * in every dimension, so the cap cannot be bypassed by walking through a portal. State is per body and
 * lives in the entity, so a companion who dies does not leave a spent cap behind for the next one.
 *
 * <p>Pure arithmetic over long ticks, so the tests are exact numbers rather than sleeps.
 */
public final class NightLight {

	/** Twenty seconds between unprompted torches. */
	public static final int COOLDOWN_TICKS = 200;

	/** How many unprompted torches one night is worth. */
	public static final int PER_NIGHT = 4;

	private long night = Long.MIN_VALUE;
	private int placed;
	private long lastPlacedAt = Long.MIN_VALUE / 4;

	/** Which of the game's days this tick falls in: the counter the cap is spent against. */
	public static long nightOf(Level level) {
		return level == null ? 0L : level.getOverworldClockTime() / 24000L;
	}

	/** Whether another unprompted torch is allowed right now. */
	public boolean mayPlace(long now, long night) {
		roll(night);
		return placed < PER_NIGHT && now - lastPlacedAt >= COOLDOWN_TICKS;
	}

	/**
	 * Count one. Called when he sets out to light something rather than when the torch lands, so a night
	 * cannot be spent retrying the same refused placement: what the cap bounds is how often he decides
	 * the dark is his to fix.
	 */
	public void placed(long now, long night) {
		roll(night);
		placed++;
		lastPlacedAt = now;
	}

	/** Torches counted against the night that was last asked about, for a log line or a test. */
	public int placedTonight() {
		return placed;
	}

	private void roll(long night) {
		if (night == this.night) return;
		this.night = night;
		placed = 0;
	}
}
