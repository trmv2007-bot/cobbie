package com.rishi.cobbie.action;

import net.minecraft.util.Mth;

import java.util.Objects;

public record BallisticAim(float yaw, float pitch) {

    private static final float DEGREES_TO_RADIANS = 0.017453292F;
    private static final int MAX_SIMULATION_TICKS = 20_000;
    private static final int SEARCH_ITERATIONS = 80;
    private static final double VERTICAL_EPSILON = 1.0E-9;
    private static final double REACHABILITY_EPSILON = 1.0E-6;

    public enum UpdateOrder {
        MOVE_DRAG_GRAVITY,
        GRAVITY_DRAG_MOVE,
        MOVE_ONLY
    }

    /**
     * Explicit air-motion model transcribed from Minecraft 26.3 bytecode.
     * Gravity alone cannot identify a projectile: arrows and splash potions both
     * use 0.05, but their per-tick update orders differ.
     */
    public record MotionProfile(double gravity, double drag, UpdateOrder updateOrder) {

        public MotionProfile {
            if (!Double.isFinite(gravity) || gravity < 0.0) {
                throw new IllegalArgumentException("gravity must be finite and non-negative");
            }
            if (!Double.isFinite(drag) || drag <= 0.0 || drag > 1.0) {
                throw new IllegalArgumentException("drag must be finite and in (0, 1]");
            }
            Objects.requireNonNull(updateOrder, "updateOrder");
        }

        public static MotionProfile arrow() {
            return new MotionProfile(0.05, 0.99, UpdateOrder.MOVE_DRAG_GRAVITY);
        }

        public static MotionProfile throwable(double gravity) {
            return new MotionProfile(gravity, 0.99, UpdateOrder.GRAVITY_DRAG_MOVE);
        }

        public static MotionProfile firework() {
            return new MotionProfile(0.0, 1.0, UpdateOrder.MOVE_ONLY);
        }
    }

    public static BallisticAim between(double dx, double dy, double dz,
                                       double speed, MotionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (!Double.isFinite(speed) || speed <= 0.0) {
            throw new IllegalArgumentException("speed must be finite and positive");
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
            if (!verticalTargetReachable(dy, speed, profile, pitch)) {
                throw new IllegalArgumentException("target is outside ballistic range");
            }
            return new BallisticAim(0.0F, (float) pitch);
        }

        double unitX = dx / horizontal;
        double unitZ = dz / horizontal;
        double optimalPitch = findHighestPitch(yaw, unitX, unitZ, horizontal, speed, profile);
        double highestHeight = heightAtHorizontalDistance(optimalPitch, yaw, unitX, unitZ,
                horizontal, speed, profile);
        if (highestHeight < dy - REACHABILITY_EPSILON) {
            throw new IllegalArgumentException("target is outside ballistic range");
        }

        // Search from straight down toward the apex. The first crossing is the low arc.
        double belowTargetPitch = 90.0;
        double aboveTargetPitch = optimalPitch;
        for (int iteration = 0; iteration < SEARCH_ITERATIONS; iteration++) {
            double middlePitch = (belowTargetPitch + aboveTargetPitch) / 2.0;
            double height = heightAtHorizontalDistance(middlePitch, yaw, unitX, unitZ,
                    horizontal, speed, profile);
            if (height < dy) {
                belowTargetPitch = middlePitch;
            } else {
                aboveTargetPitch = middlePitch;
            }
        }
        return new BallisticAim((float) yaw, (float) aboveTargetPitch);
    }

    private static double findHighestPitch(double yaw, double unitX, double unitZ,
                                           double horizontal, double speed,
                                           MotionProfile profile) {
        double lowPitch = -90.0;
        double highPitch = 90.0;
        for (int iteration = 0; iteration < SEARCH_ITERATIONS; iteration++) {
            double firstPitch = lowPitch + (highPitch - lowPitch) / 3.0;
            double secondPitch = highPitch - (highPitch - lowPitch) / 3.0;
            double firstHeight = heightAtHorizontalDistance(firstPitch, yaw, unitX, unitZ,
                    horizontal, speed, profile);
            double secondHeight = heightAtHorizontalDistance(secondPitch, yaw, unitX, unitZ,
                    horizontal, speed, profile);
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
                                                       MotionProfile profile) {
        float pitchRadians = (float) pitch * DEGREES_TO_RADIANS;
        float yawRadians = (float) yaw * DEGREES_TO_RADIANS;
        float horizontalDirection = Mth.cos(pitchRadians);
        double velocityX = -Mth.sin(yawRadians) * horizontalDirection * speed;
        double velocityZ = Mth.cos(yawRadians) * horizontalDirection * speed;
        double horizontalSpeed = velocityX * unitX + velocityZ * unitZ;
        double velocityY = -Mth.sin(pitchRadians) * speed;

        if (horizontalSpeed <= 0.0) {
            return Double.NEGATIVE_INFINITY;
        }

        double positionX = 0.0;
        double positionY = 0.0;
        for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
            double previousX = positionX;
            double previousY = positionY;
            switch (profile.updateOrder()) {
                case MOVE_DRAG_GRAVITY -> {
                    positionX += horizontalSpeed;
                    positionY += velocityY;
                    horizontalSpeed *= profile.drag();
                    velocityY = velocityY * profile.drag() - profile.gravity();
                }
                case GRAVITY_DRAG_MOVE -> {
                    velocityY -= profile.gravity();
                    horizontalSpeed *= profile.drag();
                    velocityY *= profile.drag();
                    positionX += horizontalSpeed;
                    positionY += velocityY;
                }
                case MOVE_ONLY -> {
                    positionX += horizontalSpeed;
                    positionY += velocityY;
                }
            }

            if (positionX >= horizontal) {
                double fraction = (horizontal - previousX) / (positionX - previousX);
                return previousY + (positionY - previousY) * fraction;
            }
        }
        return Double.NEGATIVE_INFINITY;
    }

    private static boolean verticalTargetReachable(double dy, double speed,
                                                    MotionProfile profile, double pitch) {
        float pitchRadians = (float) pitch * DEGREES_TO_RADIANS;
        double velocityY = -Mth.sin(pitchRadians) * speed;
        double positionY = 0.0;
        double extremeHeight = 0.0;

        for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
            switch (profile.updateOrder()) {
                case MOVE_DRAG_GRAVITY -> {
                    positionY += velocityY;
                    velocityY = velocityY * profile.drag() - profile.gravity();
                }
                case GRAVITY_DRAG_MOVE -> {
                    velocityY = (velocityY - profile.gravity()) * profile.drag();
                    positionY += velocityY;
                }
                case MOVE_ONLY -> positionY += velocityY;
            }
            extremeHeight = dy > 0.0
                    ? Math.max(extremeHeight, positionY)
                    : Math.min(extremeHeight, positionY);
        }
        return dy > 0.0
                ? extremeHeight >= dy - REACHABILITY_EPSILON
                : extremeHeight <= dy + REACHABILITY_EPSILON;
    }
}
