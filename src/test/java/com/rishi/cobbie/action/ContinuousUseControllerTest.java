package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ContinuousUseControllerTest {

    @Test
    void solvedPitchIsConvertedToActorPitchBeforeVanillaLaunchOffset() {
        assertEquals(-10.0F, ContinuousUseController.bodyPitch(-30.0F, -20.0F), 0.0F);
        assertEquals(-30.0F, ContinuousUseController.bodyPitch(-30.0F, 0.0F), 0.0F);
    }
}
