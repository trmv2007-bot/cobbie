package com.rishi.cobbie.presence;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The warning's two questions and its one-per-threat rule, in plain numbers.
 *
 * <p>What this pins is the pair that a naive implementation gets wrong in the direction that matters:
 * <b>line of sight alone calls a zombie behind you "seen"</b> (it is 15 blocks across open ground), and
 * <b>the look vector alone calls a zombie through a wall "seen"</b> (it is dead ahead). Each is measured
 * separately here, and then together, because the shipped rule is the conjunction.
 */
class ThreatWatchTest {

	private static final UUID ZOMBIE = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID SKELETON = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

	@Test
	void aThreatInFrontIsAlreadySeen() {
		// Facing east, zombie six blocks east, nothing between them.
		assertTrue(ThreatWatch.inView(1, 0, 0, 6, 0, 0));
		assertTrue(ThreatWatch.ownerSees(1, 0, 0, 6, 0, 0, true));
		assertNull(new ThreatWatch().lineFor(ZOMBIE, "Zombie", 1, 0, 0, 6, 0, 0, true),
				"an owner already facing the zombie must get no warning");
	}

	@Test
	void aThreatBehindIsUnseenEvenWithOpenGroundBetween() {
		// The game's line of sight is clear the whole way, and the owner is facing the other direction:
		// this is exactly the pair of answers that has to be read together.
		assertTrue(ThreatWatch.ownerSees(1, 0, 0, 6, 0, 0, true));
		assertFalse(ThreatWatch.inView(1, 0, 0, -6, 0, 0));
		String line = new ThreatWatch().lineFor(ZOMBIE, "Zombie", 1, 0, 0, -6, 0, 0, true);
		assertEquals("a zombie behind you", line);
	}

	@Test
	void aWallMakesItUnseenEvenStraightAhead() {
		assertFalse(ThreatWatch.ownerSees(1, 0, 0, 6, 0, 0, false));
		assertEquals("a zombie ahead of you",
				new ThreatWatch().lineFor(ZOMBIE, "Zombie", 1, 0, 0, 6, 0, 0, false));
	}

	@Test
	void theSideIsTheOwnersOwnRightHand() {
		// Facing east: south (+Z) is on the owner's right, north (-Z) on their left.
		assertEquals("on your right", ThreatWatch.direction(1, 0, 0, 5));
		assertEquals("on your left", ThreatWatch.direction(1, 0, 0, -5));
		// Facing south, east is on their left — the same handedness read the other way round.
		assertEquals("on your left", ThreatWatch.direction(0, 1, 5, 0));
		// Forty-five degrees off the nose is still ahead, not to a side.
		assertEquals("ahead of you", ThreatWatch.direction(1, 0, 5, 5));
	}

	@Test
	void lookingStraightDownIsCloseByRatherThanASide() {
		// Mining: the eyes point at the block, so the ground plane has no forward direction at all.
		assertFalse(ThreatWatch.inView(0, -1, 0, 6, 0, 0), "a zombie six blocks away is not in view downward");
		assertEquals("close by", ThreatWatch.direction(0, 0, 6, 0));
		assertEquals("right on top of you", ThreatWatch.direction(1, 0, 0, 0));
	}

	@Test
	void theLineIsSaidOncePerThreatAndNotOncePerTick() {
		ThreatWatch watch = new ThreatWatch();
		assertNotNull(watch.lineFor(ZOMBIE, "Zombie", 1, 0, 0, -6, 0, 0, true));
		for (int tick = 0; tick < 200; tick++) {
			assertNull(watch.lineFor(ZOMBIE, "Zombie", 1, 0, 0, -6, 0, 0, true),
					"the same zombie must not be warned about twice (tick " + tick + ")");
		}
		// A second threat is a second warning: "once" is counted per threat, not per moment.
		assertEquals("a skeleton behind you",
				watch.lineFor(SKELETON, "Skeleton", 1, 0, 0, -6, 0, 0, true));
	}

	@Test
	void theSentenceNamesWhatTheGameNames() {
		assertEquals("a zombie behind you", ThreatWatch.line("Zombie", "behind you"));
		assertEquals("an enderman close by", ThreatWatch.line("Enderman", "close by"));
		assertEquals("a zombified piglin on your left",
				ThreatWatch.line("  Zombified   Piglin ", "on your left"));
	}
}
