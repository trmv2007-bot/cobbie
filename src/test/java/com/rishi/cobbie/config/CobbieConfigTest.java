package com.rishi.cobbie.config;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The separation limit's config arithmetic, without a game.
 *
 * <p>The number used to be the constant {@code Metrics.SEPARATION_LIMIT = 24}. It is a config field
 * now, and the two cases that decide whether that change is safe are the two here: a config that has
 * never heard of the field must still get 24, and a config that names a number must get that number.
 * Nothing else about the field needs a world to check.
 */
class CobbieConfigTest {

    @Test
    void theSeparationLimitDefaultsToTwentyFourBlocks() {
        assertEquals(24, CobbieConfig.separationLimitFrom(new JsonObject()),
                "an older config file has no separation_limit_blocks, so 24 must still be the number");
        assertEquals(24, CobbieConfig.DEFAULT_SEPARATION_LIMIT);
    }

    @Test
    void theSeparationLimitTakesTheConfiguredValue() {
        JsonObject root = new JsonObject();
        root.addProperty("separation_limit_blocks", 32);
        assertEquals(32, CobbieConfig.separationLimitFrom(root));
    }

    @Test
    void thePlanBudgetIsSixtySecondsForAFreshConfig() {
        // A file with no read_timeout at all: the shipped plan budget, not a silent zero.
        assertEquals(60, CobbieConfig.planTimeoutFrom(new JsonObject(), 30));
        assertEquals(60, CobbieConfig.planTimeoutFrom(new JsonObject(), 150));
    }

    @Test
    void aPreSplitReadTimeoutBecomesThePlanBudget() {
        // 0.143.0 wrote one read_timeout. It becomes the longest of the three budgets rather than
        // being ignored, so a slow local install keeps the room it had tuned.
        JsonObject old = new JsonObject();
        old.addProperty("read_timeout", 150);
        assertEquals(150, CobbieConfig.planTimeoutFrom(old, 150));
    }

    @Test
    void anExplicitPlanTimeoutWinsOverTheLegacyKey() {
        JsonObject root = new JsonObject();
        root.addProperty("read_timeout", 150);
        root.addProperty("plan_timeout", 60);
        assertEquals(60, CobbieConfig.planTimeoutFrom(root, 150));
    }

    @Test
    void anOutOfRangePlanTimeoutIsClampedNotAccepted() {
        JsonObject tiny = new JsonObject();
        tiny.addProperty("plan_timeout", 1);
        assertEquals(5, CobbieConfig.planTimeoutFrom(tiny, 45));

        JsonObject huge = new JsonObject();
        huge.addProperty("plan_timeout", 5000);
        assertEquals(600, CobbieConfig.planTimeoutFrom(huge, 45));
    }

    @Test
    void anOutOfRangeSeparationLimitIsClampedToTheMovementRange() {
        JsonObject tooSmall = new JsonObject();
        tooSmall.addProperty("separation_limit_blocks", 1);
        assertEquals(4, CobbieConfig.separationLimitFrom(tooSmall));

        JsonObject tooLarge = new JsonObject();
        tooLarge.addProperty("separation_limit_blocks", 4096);
        assertEquals(256, CobbieConfig.separationLimitFrom(tooLarge));
    }
}
