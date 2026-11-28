package com.rishi.cobbie.action;

import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class BallisticAimTest {

    private static final double DRAG = 0.99;
    private static final int MAX_TICKS = 20_000;
    // Vanilla's sin/cos lookup table quantizes the launch direction. This tolerance is
    // a small fraction of a hitbox and far below the legacy multi-block miss.
    private static final double POSITION_TOLERANCE = 0.05;

    @Test
    void fullPowerArrowHitsTwentyBlocksWithVanillaTickOrdering() {
        assertTrajectoryHit(20.0, 0.0, 0.0, 3.0, 0.05);
    }

    @Test
    void pearlAndHigherArrowTargetsUseTheirOwnSpeedAndGravity() {
        assertTrajectoryHit(6.0, 0.0, 0.0, 1.5, 0.03);
        assertTrajectoryHit(10.0, 3.0, 0.0, 3.0, 0.05);
    }

    @Test
    void zeroGravityIsAStraightLineAndUnreachableTargetsFail() {
        BallisticAim straight = BallisticAim.between(10.0, 2.0, 0.0, 3.0, 0.0);

        assertEquals((float) -Math.toDegrees(Math.atan2(2.0, 10.0)), straight.pitch(), 0.001F);
        assertHeightAtHorizontalTarget(straight, 10.0, 2.0, 0.0, 3.0, 0.0);
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(100.0, 0.0, 0.0, 1.0, 0.05));
    }

    @Test
    void reachableVerticalUpwardTargetIsNotAutomaticallyRejected() {
        BallisticAim aim = BallisticAim.between(0.0, 10.0, 0.0, 3.0, 0.05);
        Simulation trajectory = new Simulation(aim, 3.0);

        assertEquals(-90.0F, aim.pitch(), 0.001F);
        assertTrue(trajectory.maxHeight(0.05) >= 10.0,
                "vertical launch must reach the target under vanilla drag and gravity");
    }

    @Test
    void unreachableVerticalUpwardTargetIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(0.0, 400.0, 0.0, 3.0, 0.05));
    }

    @Test
    void reachableVerticalDownwardTargetUsesAReachableSolution() {
        BallisticAim aim = BallisticAim.between(0.0, -10.0, 0.0, 3.0, 0.05);
        Simulation trajectory = new Simulation(aim, 3.0);

        assertEquals(90.0F, aim.pitch(), 0.001F);
        assertTrue(trajectory.minHeight(0.05) <= -10.0,
                "vertical launch must reach the lower target under vanilla drag and gravity");
    }

    @Test
    void zeroVectorIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(0.0, 0.0, 0.0, 3.0, 0.05));
    }

    @Test
    void yawQuadrantsAimAndHitInTheRequestedDirection() {
        assertYawHit(10.0, 10.0, -45.0F);
        assertYawHit(-10.0, 10.0, 45.0F);
        assertYawHit(-10.0, -10.0, 135.0F);
        assertYawHit(10.0, -10.0, -135.0F);
    }

    @Test
    void invalidSpeedOrGravityIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(10.0, 0.0, 0.0, 0.0, 0.05));
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(10.0, 0.0, 0.0, 3.0, -0.05));
    }

    private static void assertYawHit(double dx, double dz, float expectedYaw) {
        BallisticAim aim = BallisticAim.between(dx, 0.0, dz, 3.0, 0.05);

        assertEquals(expectedYaw, aim.yaw(), 0.001F);
        assertTrajectoryHit(aim, dx, 0.0, dz, 3.0, 0.05);
    }

    private static void assertTrajectoryHit(double dx, double dy, double dz,
                                            double speed, double gravity) {
        assertTrajectoryHit(BallisticAim.between(dx, dy, dz, speed, gravity),
                dx, dy, dz, speed, gravity);
    }

    private static void assertTrajectoryHit(BallisticAim aim, double dx, double dy, double dz,
                                            double speed, double gravity) {
        Simulation trajectory = new Simulation(aim, speed);
        double targetHorizontal = Math.hypot(dx, dz);

        for (int tick = 1; tick <= MAX_TICKS; tick++) {
            double previousX = trajectory.x;
            double previousY = trajectory.y;
            double previousZ = trajectory.z;
            trajectory.tick(gravity);

            boolean crossesTargetHeight = (previousY < dy && trajectory.y >= dy)
                    || (previousY > dy && trajectory.y <= dy);
            if (crossesTargetHeight) {
                double fraction = (previousY - dy) / (previousY - trajectory.y);
                double crossingX = previousX + (trajectory.x - previousX) * fraction;
                double crossingZ = previousZ + (trajectory.z - previousZ) * fraction;
                assertEquals(targetHorizontal, Math.hypot(crossingX, crossingZ),
                        POSITION_TOLERANCE,
                        () -> "aim=" + aim + ", speed=" + speed + ", gravity=" + gravity
                                + "; projectile must cross the target height at the requested range");
                return;
            }
        }
        fail("projectile never crossed the target height");
    }

    private static void assertHeightAtHorizontalTarget(BallisticAim aim,
                                                       double dx, double dy, double dz,
                                                       double speed, double gravity) {
        Simulation trajectory = new Simulation(aim, speed);
        double targetHorizontal = Math.hypot(dx, dz);
        double unitX = dx / targetHorizontal;
        double unitZ = dz / targetHorizontal;
        double previousProgress = 0.0;
        double previousY = 0.0;
        double previousLateral = 0.0;

        for (int tick = 1; tick <= MAX_TICKS; tick++) {
            trajectory.tick(gravity);
            double progress = trajectory.x * unitX + trajectory.z * unitZ;
            if (progress >= targetHorizontal) {
                double fraction = (targetHorizontal - previousProgress)
                        / (progress - previousProgress);
                double height = previousY + (trajectory.y - previousY) * fraction;
                double lateral = previousLateral
                        + (trajectory.lateralDistance(unitX, unitZ) - previousLateral) * fraction;
                assertEquals(dy, height, POSITION_TOLERANCE);
                assertEquals(0.0, lateral, POSITION_TOLERANCE);
                return;
            }
            previousProgress = progress;
            previousY = trajectory.y;
            previousLateral = trajectory.lateralDistance(unitX, unitZ);
        }
        fail("projectile never reached the target's horizontal range");
    }

    /**
     * Independent 26.3 motion oracle. Arrows move, apply 0.99 drag, then gravity;
     * throwables apply gravity, 0.99 drag, then move.
     */
    private static final class Simulation {
        private double x;
        private double y;
        private double z;
        private double vx;
        private double vy;
        private double vz;

        private Simulation(BallisticAim aim, double speed) {
            float yawRadians = aim.yaw() * 0.017453292F;
            float pitchRadians = aim.pitch() * 0.017453292F;
            float horizontalDirection = Mth.cos(pitchRadians);
            vx = -Mth.sin(yawRadians) * horizontalDirection * speed;
            vy = -Mth.sin(pitchRadians) * speed;
            vz = Mth.cos(yawRadians) * horizontalDirection * speed;
        }

        private void tick(double gravity) {
            if (isArrow(gravity)) {
                x += vx;
                y += vy;
                z += vz;
                vx *= DRAG;
                vy *= DRAG;
                vz *= DRAG;
                vy -= gravity;
            } else {
                vy -= gravity;
                vx *= DRAG;
                vy *= DRAG;
                vz *= DRAG;
                x += vx;
                y += vy;
                z += vz;
            }
        }

        private double maxHeight(double gravity) {
            double max = y;
            for (int tick = 0; tick < MAX_TICKS; tick++) {
                tick(gravity);
                max = Math.max(max, y);
            }
            return max;
        }

        private double minHeight(double gravity) {
            double min = y;
            for (int tick = 0; tick < MAX_TICKS; tick++) {
                tick(gravity);
                min = Math.min(min, y);
            }
            return min;
        }

        private double lateralDistance(double unitX, double unitZ) {
            double along = x * unitX + z * unitZ;
            return Math.hypot(x - along * unitX, z - along * unitZ);
        }

        private static boolean isArrow(double gravity) {
            return gravity == 0.05;
        }
    }
}
