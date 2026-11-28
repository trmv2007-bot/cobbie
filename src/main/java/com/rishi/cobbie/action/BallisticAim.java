package com.rishi.cobbie.action;

import net.minecraft.util.Mth;

public record BallisticAim(float yaw, float pitch) {

    private static final double DRAG = 0.99;
    private static final double ARROW_REMAINING_DISTANCE_FACTOR = 1.0 / (1.0 - DRAG);
    private static final double THROWABLE_REMAINING_DISTANCE_FACTOR = DRAG / (1.0 - DRAG);
    private static final float DEGREES_TO_RADIANS = 0.017453292F;
    private static final int MAX_SIMULATION_TICKS = 20_000;
    private static final int SEARCH_ITERATIONS = 80;
    private static final double VERTICAL_EPSILON = 1.0E-9;
    private static final double REACHABILITY_EPSILON = 1.0E-6;

    public static BallisticAim between(double dx, double dy, double dz,
                                       double speed, double gravity) {
        if (speed <= 0.0 || gravity < 0.0) {
            throw new IllegalArgumentException("speed must be positive and gravity non-negative");
        }
        if (dx == 0.0 && dy == 0.0 && dz == 0.0) {
            throw new IllegalArgumentException("target vector must not be zero");
        }

        double horizontal = Math.hypot(dx, dz);
        double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
        while (yaw < -180.0) {
            yaw += 360.0;
        }
        while (yaw > 180.0) {
            yaw -= 360.0;
        }
        if (horizontal < VERTICAL_EPSILON) {
            double pitch = dy > 0.0 ? -90.0 : 90.0;
            if (!verticalTargetReachable(dy, speed, gravity, pitch)) {
                throw new IllegalArgumentException("target is outside ballistic range");
            }
            return new BallisticAim(0.0F, (float) pitch);
        }

        double unitX = dx / horizontal;
        double unitZ = dz / horizontal;
        double optimalPitch = findHighestPitch(yaw, unitX, unitZ, horizontal, speed, gravity);
        double highestHeight = heightAtHorizontalDistance(optimalPitch, yaw, unitX, unitZ,
                horizontal, speed, gravity);
        if (highestHeight < dy - REACHABILITY_EPSILON) {
            throw new IllegalArgumentException("target is outside ballistic range");
        }

        // Search from straight down toward the apex. The first crossing is the low arc.
        double belowTargetPitch = 90.0;
        double aboveTargetPitch = optimalPitch;
        for (int iteration = 0; iteration < SEARCH_ITERATIONS; iteration++) {
            double middlePitch = (belowTargetPitch + aboveTargetPitch) / 2.0;
            double height = heightAtHorizontalDistance(middlePitch, yaw, unitX, unitZ,
                    horizontal, speed, gravity);
            if (height < dy) {
                belowTargetPitch = middlePitch;
            } else {
                aboveTargetPitch = middlePitch;
            }
        }
        return new BallisticAim((float) yaw, (float) aboveTargetPitch);
    }

    private static double findHighestPitch(double yaw, double unitX, double unitZ,
                                           double horizontal, double speed, double gravity) {
        double lowPitch = -90.0;
        double highPitch = 90.0;
        for (int iteration = 0; iteration < SEARCH_ITERATIONS; iteration++) {
            double firstPitch = lowPitch + (highPitch - lowPitch) / 3.0;
            double secondPitch = highPitch - (highPitch - lowPitch) / 3.0;
            double firstHeight = heightAtHorizontalDistance(firstPitch, yaw, unitX, unitZ,
                    horizontal, speed, gravity);
            double secondHeight = heightAtHorizontalDistance(secondPitch, yaw, unitX, unitZ,
                    horizontal, speed, gravity);
            if (firstHeight < secondHeight) {
                lowPitch = firstPitch;
            } else {
                highPitch = secondPitch;
            }
        }
        return (lowPitch + highPitch) / 2.0;
    }

    private static double heightAtHorizontalDistance(double pitch, double yaw,
                                                       double unitX, double unitZ,
                                                       double horizontal, double speed,
                                                       double gravity) {
        float pitchRadians = (float) pitch * DEGREES_TO_RADIANS;
        float yawRadians = (float) yaw * DEGREES_TO_RADIANS;
        float horizontalDirection = Mth.cos(pitchRadians);
        double velocityX = -Mth.sin(yawRadians) * horizontalDirection * speed;
        double velocityZ = Mth.cos(yawRadians) * horizontalDirection * speed;
        double horizontalSpeed = velocityX * unitX + velocityZ * unitZ;
        double velocityY = -Mth.sin(pitchRadians) * speed;
        boolean arrow = usesArrowOrdering(gravity);
        double remainingDistanceFactor = arrow
                ? ARROW_REMAINING_DISTANCE_FACTOR
                : THROWABLE_REMAINING_DISTANCE_FACTOR;

        if (horizontalSpeed <= 0.0 || horizontal > horizontalSpeed * remainingDistanceFactor) {
            return Double.NEGATIVE_INFINITY;
        }

        double positionX = 0.0;
        double positionY = 0.0;
        for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
            double previousX = positionX;
            double previousY = positionY;
            if (arrow) {
                positionX += horizontalSpeed;
                positionY += velocityY;
                horizontalSpeed *= DRAG;
                velocityY = velocityY * DRAG - gravity;
            } else {
                velocityY -= gravity;
                horizontalSpeed *= DRAG;
                velocityY *= DRAG;
                positionX += horizontalSpeed;
                positionY += velocityY;
            }

            if (positionX >= horizontal) {
                double fraction = (horizontal - previousX) / (positionX - previousX);
                return previousY + (positionY - previousY) * fraction;
            }
            if (positionX + horizontalSpeed * remainingDistanceFactor < horizontal) {
                return Double.NEGATIVE_INFINITY;
            }
        }
        return Double.NEGATIVE_INFINITY;
    }

    private static boolean verticalTargetReachable(double dy, double speed, double gravity,
                                                    double pitch) {
        float pitchRadians = (float) pitch * DEGREES_TO_RADIANS;
        double velocityY = -Mth.sin(pitchRadians) * speed;
        double positionY = 0.0;
        double extremeHeight = 0.0;
        boolean arrow = usesArrowOrdering(gravity);

        for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
            if (arrow) {
                positionY += velocityY;
                velocityY = velocityY * DRAG - gravity;
            } else {
                velocityY = (velocityY - gravity) * DRAG;
                positionY += velocityY;
            }
            extremeHeight = dy > 0.0
                    ? Math.max(extremeHeight, positionY)
                    : Math.min(extremeHeight, positionY);
        }
        return dy > 0.0
                ? extremeHeight >= dy - REACHABILITY_EPSILON
                : extremeHeight <= dy + REACHABILITY_EPSILON;
    }

    private static boolean usesArrowOrdering(double gravity) {
        // RangedItems' supported arrow/trident gravity is 0.05. Its throwable values are
        // 0.03 and 0.07 (and the firework path supplies 0.0).
        return gravity == 0.05;
    }
}
