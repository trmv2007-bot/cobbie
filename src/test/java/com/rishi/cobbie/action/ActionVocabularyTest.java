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
	void driveDescriptionNamesVehicleKindAndStoppingBehavior() {
		assertTrue(ActionVocabulary.describe().contains(
				ActionVocabulary.DRIVE + " (needs x,y,z; target = boat|minecart; drives there and stops)"),
				ActionVocabulary.describe());
	}
}
