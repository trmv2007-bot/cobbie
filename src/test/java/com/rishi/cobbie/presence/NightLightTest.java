package com.rishi.cobbie.presence;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The two numbers that keep him from carpeting the ground, as exact ticks.
 *
 * <p>The cap is counted against the game's own day counter, so these are nights and ticks rather than
 * sleeps: one torch per {@link NightLight#COOLDOWN_TICKS}, four a night, and the fifth night's first
 * torch is allowed again.
 */
class NightLightTest {

	@Test
	void theCooldownHoldsOffTheSecondTorch() {
		NightLight light = new NightLight();
		assertTrue(light.mayPlace(0, 12));
		light.placed(0, 12);
		assertFalse(light.mayPlace(199, 12), "a torch 199 ticks after the last is the carpet, not the light");
		assertTrue(light.mayPlace(NightLight.COOLDOWN_TICKS, 12));
	}

	@Test
	void fourTorchesANightAndNoMore() {
		NightLight light = new NightLight();
		for (int i = 0; i < NightLight.PER_NIGHT; i++) {
			long at = (long) i * NightLight.COOLDOWN_TICKS;
			assertTrue(light.mayPlace(at, 12), "torch " + (i + 1) + " of the night should be allowed");
			light.placed(at, 12);
		}
		assertEquals(NightLight.PER_NIGHT, light.placedTonight());
		// The cooldown alone would allow these; the cap is what refuses them.
		assertFalse(light.mayPlace(100_000, 12), "the fifth torch of the night is the cap's job to refuse");
		assertFalse(light.mayPlace(11_999, 12));
	}

	@Test
	void aNewNightStartsClean() {
		NightLight light = new NightLight();
		for (int i = 0; i < NightLight.PER_NIGHT; i++) {
			light.placed((long) i * NightLight.COOLDOWN_TICKS, 12);
		}
		assertFalse(light.mayPlace(5000, 12));
		assertTrue(light.mayPlace(5000, 13), "a new night is a fresh night's torches");
		assertEquals(0, light.placedTonight());
	}

	@Test
	void aLongSilenceDoesNotBuyExtraTorches() {
		NightLight light = new NightLight();
		for (int i = 0; i < NightLight.PER_NIGHT; i++) {
			light.placed((long) i * NightLight.COOLDOWN_TICKS, 12);
		}
		// A day's length later, still the same night by the counter's reckoning: the cap is the cap.
		assertFalse(light.mayPlace(23_000, 12));
	}
}
