package com.rishi.cobbie.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The spawning rule as the dimension states it, not as the overworld happens to be.
 *
 * <p>Both numbers are the level's own: a square spawns when the block light is at or below the
 * dimension's ceiling (0 in the overworld, which is why one torch stops a spawn outright) and the raw
 * brightness is at or below the highest roll the game's light test can produce (7 there). The readings
 * here are the interesting corners of that pair, so a change to the rule has to change a test.
 */
class SpawnLightTest {

	@Test
	void anUnlitSurfaceSquareAtMidnightIsSpawnable() {
		// Ten thousand feet: sky light 15, the sky's darken leaves 4, no block light at all.
		assertTrue(new SpawnLight.Reading(0, 15, 4, 0, 7).canSpawn());
	}

	@Test
	void oneTorchStopsItInTheOverworld() {
		// MonsterSpawner refuses any block light above the limit, whatever the raw brightness says.
		assertFalse(new SpawnLight.Reading(14, 15, 14, 0, 7).canSpawn());
		assertFalse(new SpawnLight.Reading(1, 0, 1, 0, 7).canSpawn());
	}

	@Test
	void daylightStopsItByRawBrightness() {
		assertFalse(new SpawnLight.Reading(0, 15, 15, 0, 7).canSpawn());
	}

	@Test
	void aDimensionThatSpawnsInLightIsMeasuredByItsOwnNumbers() {
		// A limit of 15 and a light test up to 15 is a dimension where a torch changes nothing:
		// the reading must follow the dimension rather than the overworld's defaults.
		assertTrue(new SpawnLight.Reading(14, 0, 14, 15, 15).canSpawn());
		assertFalse(new SpawnLight.Reading(14, 0, 14, 0, 15).canSpawn());
	}
}
