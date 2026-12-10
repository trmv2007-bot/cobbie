package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vocabulary is what the model is told it can do. If a verb exists but is never described, the
 * model cannot use it; if it is described but cannot be normalised, the model's phrasing is thrown
 * away. This file keeps those three lists — allowed, described, normalised — in lockstep.
 */
class ActionVocabularyTest {

	@Test
	void everyAllowedVerbIsDescribedToTheModel() {
		String described = ActionVocabulary.describe();

		for (String verb : ActionVocabulary.allowed()) {
			assertTrue(described.contains(verb), "verb \"" + verb + "\" is allowed but never described: " + described);
		}
	}

	@Test
	void everyAllowedVerbSurvivesNormalisation() {
		for (String verb : ActionVocabulary.allowed()) {
			assertEquals(verb, ActionVocabulary.normalise(verb), "a verb the model is told about must normalise to itself");
			assertEquals(verb, ActionVocabulary.normalise(verb.toUpperCase()), "case must not matter");
			assertEquals(verb, ActionVocabulary.normalise(verb.replace('-', '_')), "underscores must be tolerated");
		}
	}

	@Test
	void positionVerbsAreMarkedForThePrompt() {
		assertTrue(ActionVocabulary.describe().contains(ActionVocabulary.WALK_TO + " (needs x,y,z)"));
		assertTrue(ActionVocabulary.needsPosition(ActionVocabulary.MINE));
		assertTrue(ActionVocabulary.needsPosition(ActionVocabulary.PLACE));
		assertFalse(ActionVocabulary.needsPosition(ActionVocabulary.CHAT));
	}

	@Test
	void eatIsAWorldChangingVerb() {
		assertEquals("eat", ActionVocabulary.normalise("eat"));
		assertTrue(ActionVocabulary.isAllowed("eat"));
		assertTrue(ActionVocabulary.describe().contains("eat"));
		assertTrue(ActionVocabulary.isWorldChanging("eat"));
		assertTrue(ActionVocabulary.provesWorld("eat"));
	}

	@Test
	void inventedVerbsAreRejected() {
		assertNull(ActionVocabulary.normalise("teleport"));
		assertNull(ActionVocabulary.normalise(""));
		assertNull(ActionVocabulary.normalise(null));
		assertFalse(ActionVocabulary.isAllowed("summon"));
	}

	@Test
	void vehicleVerbsAreFirstClassWorldActions() {
		assertEquals(ActionVocabulary.DRIVE, ActionVocabulary.normalise("steer"));
		assertEquals(ActionVocabulary.STOP_VEHICLE, ActionVocabulary.normalise("brake"));
		assertEquals(ActionVocabulary.DISMOUNT, ActionVocabulary.normalise("get-off"));
		assertTrue(ActionVocabulary.needsPosition(ActionVocabulary.DRIVE));
		assertFalse(ActionVocabulary.needsPosition(ActionVocabulary.STOP_VEHICLE));
		assertFalse(ActionVocabulary.needsPosition(ActionVocabulary.DISMOUNT));
		assertTrue(ActionVocabulary.provesWorld(ActionVocabulary.DRIVE));
		assertTrue(ActionVocabulary.provesWorld(ActionVocabulary.STOP_VEHICLE));
		assertTrue(ActionVocabulary.provesWorld(ActionVocabulary.DISMOUNT));
	}

	@Test
	void gardenVerbsAreFirstClassWorldActions() {
		// "plant" and "tame" used to be aliases of use and breed: one square instead of a row, and a
		// tame that refused because it looked for two grown animals. Each is its own errand now.
		assertEquals(ActionVocabulary.PLANT, ActionVocabulary.normalise("plant"));
		assertEquals(ActionVocabulary.BONEMEAL, ActionVocabulary.normalise("bonemeal"));
		assertEquals(ActionVocabulary.SHEAR, ActionVocabulary.normalise("shear"));
		assertEquals(ActionVocabulary.LEAD, ActionVocabulary.normalise("lead"));
		assertEquals(ActionVocabulary.TIE, ActionVocabulary.normalise("tie"));
		assertEquals(ActionVocabulary.RELEASE, ActionVocabulary.normalise("release"));
		assertEquals(ActionVocabulary.TAME, ActionVocabulary.normalise("tame"));
		for (String verb : new String[] {ActionVocabulary.PLANT, ActionVocabulary.BONEMEAL,
				ActionVocabulary.SHEAR, ActionVocabulary.LEAD, ActionVocabulary.TIE,
				ActionVocabulary.RELEASE, ActionVocabulary.TAME}) {
			assertTrue(ActionVocabulary.isAllowed(verb), verb + " must be allowed");
			assertTrue(ActionVocabulary.isWorldChanging(verb), verb + " changes the world");
			assertTrue(ActionVocabulary.provesWorld(verb), verb + " owes an observation");
		}
		assertTrue(ActionVocabulary.needsPosition(ActionVocabulary.PLANT));
		assertTrue(ActionVocabulary.needsPosition(ActionVocabulary.TIE));
		assertFalse(ActionVocabulary.needsPosition(ActionVocabulary.LEAD));
	}

	@Test
	void beaconIsAFirstClassWorldAction() {
		// A beacon is not a right-click: it is a menu, a payment from the game's own tag, and a
		// pyramid the game measures. It has its own verb so the model can ask for a power by name.
		assertEquals(ActionVocabulary.BEACON, ActionVocabulary.normalise("beacon"));
		assertEquals(ActionVocabulary.BEACON, ActionVocabulary.normalise("set-beacon"));
		assertTrue(ActionVocabulary.isAllowed(ActionVocabulary.BEACON));
		assertTrue(ActionVocabulary.isWorldChanging(ActionVocabulary.BEACON));
		assertTrue(ActionVocabulary.provesWorld(ActionVocabulary.BEACON));
		assertFalse(ActionVocabulary.needsPosition(ActionVocabulary.BEACON),
				"0,0,0 means the nearest beacon, like bonemeal's nearest plant");
		assertTrue(ActionVocabulary.describe().contains(ActionVocabulary.BEACON
				+ " (x,y,z of a beacon, or 0,0,0 for the nearest one;"));
	}

	@Test
	void driveDescriptionNamesVehicleKindAndStoppingBehavior() {
		assertTrue(ActionVocabulary.describe().contains(
				ActionVocabulary.DRIVE + " (needs x,y,z; target = boat|minecart; drives there and stops)"),
				ActionVocabulary.describe());
	}
}
