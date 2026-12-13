package com.rishi.cobbie.opportunity;

import java.util.EnumMap;

/**
 * What a rule-cancelled card leaves behind: one mark per family, and a bounded memory.
 *
 * <p>RIS-247 measured the same {@code find} card offered eight times in one day and cancelled by the
 * companion's own return rule eight times. Bounding the card removes the known trap; this is the other
 * half of the lesson. If a plan started from the shortlist is cancelled by a rule after it starts, the
 * assessor must not offer that family again in the same situation for a stated cooldown. Eight
 * identical starts are the evidence that nothing was learning from a recall.
 *
 * <p><b>What is remembered:</b> the card's kind, the owner's block position when the rule cancelled it,
 * and the tick the cooldown ends. <b>How long:</b> {@link #COOLDOWN_TICKS} — five minutes at twenty
 * ticks a second. <b>What makes it the same situation:</b> the owner still within
 * {@code separation_limit_blocks} of the remembered position. An owner who walks to a new place is a
 * new situation, and the same card may be offered there.
 *
 * <p><b>Bounded:</b> an {@link EnumMap} keyed by kind holds at most one mark per family (twelve), an
 * expired mark is dropped on read, and the map never grows with time. The state lives on the body, not
 * in a static map, so a companion who dies does not leave a cooldown behind for his next body — the
 * same rule the cadence follows.
 *
 * <p>Pure: no world, no entity. The ticks are exact, so the expiry is a unit test rather than a wait.
 */
public final class RuleCooldowns {

	/** How long a card a rule cancelled is withheld, in ticks: five minutes at twenty a second. */
	public static final long COOLDOWN_TICKS = 6000L;

	/** One mark per family; the bound is the key space, not a trim loop. */
	public static final int MAX_MARKS = Opportunity.Kind.values().length;

	/** Where and until when one family is withheld. */
	public record Mark(int ownerX, int ownerZ, long until) {
		public long remaining(long now) {
			return Math.max(0L, until - now);
		}
	}

	private final EnumMap<Opportunity.Kind, Mark> marks = new EnumMap<>(Opportunity.Kind.class);

	/** A plan of this kind was cancelled by a rule: withhold the family here for the cooldown. */
	public void cancelled(Opportunity.Kind kind, int ownerX, int ownerZ, long now) {
		if (kind == null) return;
		forgetExpired(now);
		marks.put(kind, new Mark(ownerX, ownerZ, now + COOLDOWN_TICKS));
	}

	/** The live mark for this family, or null when there is none or it has expired. */
	public Mark mark(Opportunity.Kind kind, long now) {
		if (kind == null) return null;
		Mark mark = marks.get(kind);
		if (mark == null) return null;
		if (now >= mark.until()) {
			marks.remove(kind);
			return null;
		}
		return mark;
	}

	/**
	 * Whether this family is still withheld at the owner's current square.
	 *
	 * @param samePlaceBlocks how far the owner may move before it is a different situation; the
	 *                        assessor passes {@code separation_limit_blocks}
	 */
	public boolean holds(Opportunity.Kind kind, int ownerX, int ownerZ, long now, int samePlaceBlocks) {
		Mark mark = mark(kind, now);
		if (mark == null) return false;
		long dx = (long) ownerX - mark.ownerX();
		long dz = (long) ownerZ - mark.ownerZ();
		long radius = Math.max(0, samePlaceBlocks);
		return dx * dx + dz * dz <= radius * radius;
	}

	public int size() {
		return marks.size();
	}

	private void forgetExpired(long now) {
		marks.entrySet().removeIf(entry -> now >= entry.getValue().until());
	}
}
