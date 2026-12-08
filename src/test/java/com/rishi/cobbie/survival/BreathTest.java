package com.rishi.cobbie.survival;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The arithmetic of the water rule: what one breath pays for, when the climb starts, and when a line
 * may be said again.
 *
 * <p>Nothing here needs a world, because nothing here is about a world: the budget is a multiplication,
 * and the two thresholds are numbers. The half that reads water — the surface column, the lid above it,
 * the nearest hole in the ice, a bubble column at his square — is proved in game by
 * {@code CobbieOxygenTest}, {@code CobbieAscentTest}, {@code CobbieSurfaceRefusalTest},
 * {@code CobbieBubbleColumnTest} and {@code CobbieRiverPathTest}, because that half is a question about
 * what the world holds and a unit test cannot answer it.
 */
class BreathTest {

    @Test
    void oneBreathBuysADiveAndTheClimbBackButNotOneBlockMore() {
        assertTrue(Breath.diveFits(300, Breath.MAX_DIVE),
                "a full lung must pay for the deepest dive the rule advertises");
        assertFalse(Breath.diveFits(300, Breath.MAX_DIVE + 1),
                "one block past it must not be affordable, or the constant is a lie");
    }

    @Test
    void theRoundTripIsTwiceTheDescent() {
        assertEquals(6 * Breath.TICKS_PER_BLOCK, Breath.roundTripTicks(3),
                "three blocks down and back is six blocks of stroke");
        assertEquals(Breath.roundTripTicks(4), Breath.roundTripTicks(3) + 2 * Breath.TICKS_PER_BLOCK,
                "each block down and back costs the same as the last");
    }

    @Test
    void goingDeeperNeverCostsLess() {
        assertTrue(Breath.diveFits(300, 4));
        assertFalse(Breath.diveFits(Breath.AIR_FLOOR + Breath.DIVE_MARGIN, 1),
                "at the floor there is nothing left to spend going down");
        assertTrue(Breath.returnFits(300, 10), "coming up from ten blocks is a single climb");
        assertFalse(Breath.returnFits(100, 10), "a hundred ticks does not climb ten blocks and land");
    }

    @Test
    void theClimbStartsAtTheStatedFloorAndOnlyWithTheEyesUnder() {
        assertTrue(Breath.mustAscend(Breath.AIR_FLOOR, true));
        assertTrue(Breath.mustAscend(Breath.AIR_FLOOR - 1, true), "below the floor is past it");
        assertFalse(Breath.mustAscend(Breath.AIR_FLOOR + 1, true), "one tick above the floor is not it yet");
        assertFalse(Breath.mustAscend(0, false), "eyes in air are breathing whatever the counter says");
    }

    @Test
    void aLineAboutWaterIsClearedOnlyByABreath() {
        assertTrue(Breath.cleared(Breath.AIR_CLEARED, false));
        assertFalse(Breath.cleared(Breath.AIR_CLEARED, true), "under water nothing is cleared");
        assertFalse(Breath.cleared(Breath.AIR_CLEARED - 1, false), "a partial lung is not a cleared episode");
    }

    @Test
    void theFloorPaysForTheClimbFromTheDeepestDiveItAllows() {
        assertTrue(Breath.AIR_FLOOR >= Breath.MAX_DIVE * Breath.TICKS_PER_BLOCK,
                "a floor that cannot pay for the climb out of its own deepest dive is a drowning");
    }
}
