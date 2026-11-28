package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BallisticAimTest {

    @Test
    void levelArrowTargetUsesTheLowArc() {
        BallisticAim aim = BallisticAim.between(10.0, 0.0, 0.0, 3.0, 0.05);

        assertEquals(-90.0F, aim.yaw(), 0.001F);
        assertEquals(-1.592369F, aim.pitch(), 0.001F);
    }

    @Test
    void pearlAndHigherTargetUseTheirOwnSpeedAndGravity() {
        BallisticAim pearl = BallisticAim.between(6.0, 0.0, 0.0, 1.5, 0.03);
        BallisticAim higher = BallisticAim.between(10.0, 3.0, 0.0, 3.0, 0.05);

        assertEquals(-2.294283F, pearl.pitch(), 0.001F);
        assertEquals(-18.305134F, higher.pitch(), 0.001F);
    }

    @Test
    void zeroGravityIsAStraightLineAndUnreachableTargetsFail() {
        BallisticAim straight = BallisticAim.between(10.0, 2.0, 0.0, 3.0, 0.0);
        assertEquals((float) -Math.toDegrees(Math.atan2(2.0, 10.0)), straight.pitch(), 0.001F);
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(100.0, 0.0, 0.0, 1.0, 0.05));
    }
}
