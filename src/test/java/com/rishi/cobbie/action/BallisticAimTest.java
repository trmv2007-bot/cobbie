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

    /** Explicit 26.3 bytecode profiles; never inferred from a gravity value. */
    private enum Motion { ARROW, THROWABLE, FIREWORK }

    @Test
    void fullPowerArrowHitsTwentyBlocksWithVanillaTickOrdering() {
        assertTrajectoryHit(20.0, 0.0, 0.0, 3.0, 0.05, Motion.ARROW,
                BallisticAim.MotionProfile.arrow());
    }

    @Test
    void pearlAndHigherArrowTargetsUseTheirOwnSpeedAndGravity() {
        assertTrajectoryHit(6.0, 0.0, 0.0, 1.5, 0.03, Motion.THROWABLE,
                BallisticAim.MotionProfile.throwable(0.03));
        assertTrajectoryHit(10.0, 3.0, 0.0, 3.0, 0.05, Motion.ARROW,
                BallisticAim.MotionProfile.arrow());
    }

    @Test
    void splashPotionUsesThrowableOrderingWithDefaultGravity() {
        assertTrajectoryHit(3.0, 0.5, 0.0, 0.5, 0.05, Motion.THROWABLE,
                BallisticAim.MotionProfile.throwable(0.05));
    }

    @Test
    void experienceBottleUsesThrowableOrderingWithItsOwnGravity() {
        assertTrajectoryHit(4.0, 0.5, 0.0, 0.7, 0.07, Motion.THROWABLE,
                BallisticAim.MotionProfile.throwable(0.07));
    }

    @Test
    void angledFireworkKeepsConstantVelocityWithoutDrag() {
        BallisticAim.MotionProfile firework = BallisticAim.MotionProfile.firework();
        assertTrajectoryHit(12.0, 3.0, 0.0, 1.6, 0.0, Motion.FIREWORK, firework);
        // A dragged projectile cannot reach this range at 1.6 blocks/tick; an angled
        // firework keeps its initial velocity and can.
        assertTrajectoryHit(200.0, 100.0, 0.0, 1.6, 0.0, Motion.FIREWORK, firework);
    }

    @Test
    void zeroGravityIsAStraightLineAndUnreachableArrowTargetsFail() {
        BallisticAim.MotionProfile firework = BallisticAim.MotionProfile.firework();
        BallisticAim straight = BallisticAim.between(10.0, 2.0, 0.0, 3.0, firework);

        assertEquals((float) -Math.toDegrees(Math.atan2(2.0, 10.0)), straight.pitch(), 0.001F);
        assertHeightAtHorizontalTarget(straight, 10.0, 2.0, 0.0, 3.0, 0.0,
                Motion.FIREWORK);
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(100.0, 0.0, 0.0, 1.0,
                        BallisticAim.MotionProfile.arrow()));
    }

    @Test
    void reachableVerticalUpwardTargetIsNotAutomaticallyRejected() {
        BallisticAim aim = BallisticAim.between(0.0, 10.0, 0.0, 3.0,
                BallisticAim.MotionProfile.arrow());
        Simulation trajectory = new Simulation(aim, 3.0);

        assertEquals(-90.0F, aim.pitch(), 0.001F);
        assertTrue(trajectory.maxHeight(0.05, Motion.ARROW) >= 10.0,
                "vertical launch must reach the target under vanilla drag and gravity");
    }

    @Test
    void unreachableVerticalUpwardTargetIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(0.0, 400.0, 0.0, 3.0,
                        BallisticAim.MotionProfile.arrow()));
    }

    @Test
    void reachableVerticalDownwardTargetUsesAReachableSolution() {
        BallisticAim aim = BallisticAim.between(0.0, -10.0, 0.0, 3.0,
                BallisticAim.MotionProfile.arrow());
        Simulation trajectory = new Simulation(aim, 3.0);

        assertEquals(90.0F, aim.pitch(), 0.001F);
        assertTrue(trajectory.minHeight(0.05, Motion.ARROW) <= -10.0,
                "vertical launch must reach the lower target under vanilla drag and gravity");
    }

    @Test
    void zeroVectorIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(0.0, 0.0, 0.0, 3.0,
                        BallisticAim.MotionProfile.arrow()));
    }

    @Test
    void yawQuadrantsAimAndHitInTheRequestedDirection() {
        assertYawHit(10.0, 10.0, -45.0F);
        assertYawHit(-10.0, 10.0, 45.0F);
        assertYawHit(-10.0, -10.0, 135.0F);
        assertYawHit(10.0, -10.0, -135.0F);
    }

    @Test
    void invalidSpeedGravityOrProfileIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.between(10.0, 0.0, 0.0, 0.0,
                        BallisticAim.MotionProfile.arrow()));
        assertThrows(IllegalArgumentException.class,
                () -> BallisticAim.MotionProfile.throwable(-0.05));
        assertThrows(NullPointerException.class,
                () -> BallisticAim.between(10.0, 0.0, 0.0, 3.0, null));
    }

    private static void assertYawHit(double dx, double dz, float expectedYaw) {
        BallisticAim.MotionProfile arrow = BallisticAim.MotionProfile.arrow();
        BallisticAim aim = BallisticAim.between(dx, 0.0, dz, 3.0, arrow);

        assertEquals(expectedYaw, aim.yaw(), 0.001F);
        assertTrajectoryHit(aim, dx, 0.0, dz, 3.0, 0.05, Motion.ARROW);
    }

    private static void assertTrajectoryHit(double dx, double dy, double dz,
                                            double speed, double gravity, Motion motion,
                                            BallisticAim.MotionProfile profile) {
        assertTrajectoryHit(BallisticAim.between(dx, dy, dz, speed, profile),
                dx, dy, dz, speed, gravity, motion);
    }

    private static void assertTrajectoryHit(BallisticAim aim, double dx, double dy, double dz,
                                            double speed, double gravity, Motion motion) {
        Simulation trajectory = new Simulation(aim, speed);
        double targetHorizontal = Math.hypot(dx, dz);
        double closestCrossing = Double.POSITIVE_INFINITY;

        for (int tick = 1; tick <= MAX_TICKS; tick++) {
            double previousX = trajectory.x;
            double previousY = trajectory.y;
            double previousZ = trajectory.z;
            trajectory.tick(gravity, motion);

            boolean crossesTargetHeight = (previousY < dy && trajectory.y >= dy)
                    || (previousY > dy && trajectory.y <= dy);
            if (crossesTargetHeight) {
                double fraction = (previousY - dy) / (previousY - trajectory.y);
                double crossingX = previousX + (trajectory.x - previousX) * fraction;
                double crossingZ = previousZ + (trajectory.z - previousZ) * fraction;
                double crossingRange = Math.hypot(crossingX, crossingZ);
                closestCrossing = Math.min(closestCrossing, crossingRange);
                if (Math.abs(crossingRange - targetHorizontal) <= POSITION_TOLERANCE) {
                    return;
                }
            }
        }
        if (closestCrossing == Double.POSITIVE_INFINITY) {
            fail("projectile never crossed the target height");
        }
        assertEquals(targetHorizontal, closestCrossing, POSITION_TOLERANCE,
                () -> "aim=" + aim + ", speed=" + speed + ", gravity=" + gravity
                        + ", motion=" + motion
                        + "; projectile must cross the target height at the requested range");
    }

    private static void assertHeightAtHorizontalTarget(BallisticAim aim,
                                                       double dx, double dy, double dz,
                                                       double speed, double gravity, Motion motion) {
        Simulation trajectory = new Simulation(aim, speed);
        double targetHorizontal = Math.hypot(dx, dz);
        double unitX = dx / targetHorizontal;
        double unitZ = dz / targetHorizontal;
        double previousProgress = 0.0;
        double previousY = 0.0;
        double previousLateral = 0.0;

        for (int tick = 1; tick <= MAX_TICKS; tick++) {
            trajectory.tick(gravity, motion);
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
     * Independent 26.3 motion oracle transcribed from bytecode: arrows move, apply
     * 0.99 drag, then gravity; throwables apply gravity, 0.99 drag, then move;
     * angled fireworks only move at their initial velocity.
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

        private void tick(double gravity, Motion motion) {
            switch (motion) {
                case ARROW -> {
                    x += vx;
                    y += vy;
                    z += vz;
                    vx *= DRAG;
                    vy *= DRAG;
                    vz *= DRAG;
                    vy -= gravity;
                }
                case THROWABLE -> {
                    vy -= gravity;
                    vx *= DRAG;
                    vy *= DRAG;
                    vz *= DRAG;
                    x += vx;
                    y += vy;
                    z += vz;
                }
                case FIREWORK -> {
                    x += vx;
                    y += vy;
                    z += vz;
                }
            }
        }

        private double maxHeight(double gravity, Motion motion) {
            double max = y;
            for (int tick = 0; tick < MAX_TICKS; tick++) {
                tick(gravity, motion);
                max = Math.max(max, y);
            }
            return max;
        }

        private double minHeight(double gravity, Motion motion) {
            double min = y;
            for (int tick = 0; tick < MAX_TICKS; tick++) {
                tick(gravity, motion);
                min = Math.min(min, y);
            }
            return min;
        }

        private double lateralDistance(double unitX, double unitZ) {
            double along = x * unitX + z * unitZ;
            return Math.hypot(x - along * unitX, z - along * unitZ);
        }
    }
}
