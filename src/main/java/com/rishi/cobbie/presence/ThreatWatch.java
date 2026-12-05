package com.rishi.cobbie.presence;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Something is coming for the owner and they have not seen it: one line, naming it and the side it is on.
 *
 * <p>This is the half of presence a player cannot do for themselves. A person watching their own screen
 * sees what is in front of them; what is behind them, or through the wall they just walked past, is
 * exactly the information a companion standing elsewhere has and they do not.
 *
 * <p><b>Both questions are read, never guessed.</b> Whether they can see it is the game's own
 * {@code hasLineOfSight} <em>and</em> the owner's own look vector — a zombie 15 blocks away on open
 * ground is "visible" to the game and completely unseen by a player facing the other way, so both halves
 * are needed. {@link #VIEW_COS} is the only number here that is ours: sixty degrees either side of the
 * look, which is wider than any field-of-view setting (70 degrees vertical is about 51 degrees
 * horizontally at 16:9) so a monster at the edge of the screen still counts as seen, and a person
 * looking straight down at the block they are mining counts as looking down.
 *
 * <p><b>Once per threat.</b> The ledger is a set of entity ids: a zombie that stays behind the owner for
 * a minute is one warning, not sixty. It is bounded rather than saved — it exists to stop a repeat, and
 * a body that has warned 128 different things has bigger problems than one repeated line.
 *
 * <p>Pure numbers in, one sentence out: the entity does the two world reads and says the words, so all
 * of the arithmetic is testable without a game.
 */
public final class ThreatWatch {

	/** Further than this from the owner, a hostile is not "closing on them" yet. */
	public static final double REACH = 16.0;

	/** Cos 60 degrees: the half-angle of a person's attention. Wider than any FOV, narrower than 90. */
	public static final double VIEW_COS = 0.5;

	/** Cos 60 degrees forward: inside this the threat is "ahead of you" (only said when sight is blocked). */
	private static final double FRONT_COS = 0.5;

	/** Cos 120 degrees: past this it is "behind you" rather than to one side. */
	private static final double BEHIND_COS = -0.5;

	/** Past this many remembered threats the ledger is dropped: it is an anti-repeat, not a record. */
	private static final int LEDGER_CAP = 128;

	private final Set<UUID> warned = new HashSet<>();

	/**
	 * The line to say about this threat, or null when nothing is owed.
	 *
	 * @param id                  the threat's own identity, which is what "once" is counted against
	 * @param name                what the game calls it
	 * @param look                the owner's own view vector, components of {@code getViewVector}
	 * @param toward              from the owner's eyes to the threat's eyes, unnormalised
	 * @param ownerHasLineOfSight the game's own answer for this pair
	 */
	public String lineFor(UUID id, String name,
			double lookX, double lookY, double lookZ,
			double towardX, double towardY, double towardZ,
			boolean ownerHasLineOfSight) {
		if (id == null) return null;
		if (ownerSees(lookX, lookY, lookZ, towardX, towardY, towardZ, ownerHasLineOfSight)) return null;
		if (warned.contains(id)) return null;
		if (warned.size() >= LEDGER_CAP) warned.clear();
		warned.add(id);
		return line(name, direction(lookX, lookZ, towardX, towardZ));
	}

	/** Whether the owner's eyes are already on it: the game's line of sight and their own look vector. */
	public static boolean ownerSees(double lookX, double lookY, double lookZ,
			double towardX, double towardY, double towardZ, boolean ownerHasLineOfSight) {
		return ownerHasLineOfSight && inView(lookX, lookY, lookZ, towardX, towardY, towardZ);
	}

	/** Inside the cone of attention. A threat exactly on top of them counts as seen. */
	public static boolean inView(double lookX, double lookY, double lookZ,
			double towardX, double towardY, double towardZ) {
		double length = Math.sqrt(towardX * towardX + towardY * towardY + towardZ * towardZ);
		if (length < 1.0E-4) return true;
		double lookLength = Math.sqrt(lookX * lookX + lookY * lookY + lookZ * lookZ);
		if (lookLength < 1.0E-4) return false;
		double dot = (lookX * towardX + lookY * towardY + lookZ * towardZ) / (lookLength * length);
		return dot >= VIEW_COS;
	}

	/**
	 * Which side of the owner it is on, in the words a person would use.
	 *
	 * <p>The look vector is flattened to the ground plane because "behind you" is a fact about where they
	 * are facing, not about whether they are looking up at the time. Looking straight down — mining, which
	 * is the case this feature was asked for — has no ground-plane direction at all, so the honest answer
	 * there is that it is close, not that it is on a particular side.
	 */
	public static String direction(double lookX, double lookZ, double towardX, double towardZ) {
		double flatTo = Math.sqrt(towardX * towardX + towardZ * towardZ);
		if (flatTo < 1.0E-3) return "right on top of you";
		double flatLook = Math.sqrt(lookX * lookX + lookZ * lookZ);
		if (flatLook < 1.0E-3) return "close by";
		double forwardX = lookX / flatLook;
		double forwardZ = lookZ / flatLook;
		double targetX = towardX / flatTo;
		double targetZ = towardZ / flatTo;
		double along = forwardX * targetX + forwardZ * targetZ;
		if (along >= FRONT_COS) return "ahead of you";
		if (along <= BEHIND_COS) return "behind you";
		// The owner's right, for a forward of (x, z): turning a quarter turn clockwise is (-z, x).
		double side = -forwardZ * targetX + forwardX * targetZ;
		return side >= 0 ? "on your right" : "on your left";
	}

	/** The sentence itself: one line, no coordinates, and the thing named the way the game names it. */
	public static String line(String name, String direction) {
		String what = name == null ? "" : name.replaceAll("[\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim()
				.toLowerCase(Locale.ROOT);
		if (what.isEmpty()) what = "something";
		String article = "aeiou".indexOf(what.charAt(0)) >= 0 ? "an " : "a ";
		return article + what + " " + direction;
	}
}
