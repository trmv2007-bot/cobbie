package com.rishi.cobbie.action;

public record BallisticAim(float yaw, float pitch) {

    public static BallisticAim between(double dx, double dy, double dz,
                                       double speed, double gravity) {
        if (speed <= 0.0 || gravity < 0.0) {
            throw new IllegalArgumentException("speed must be positive and gravity non-negative");
        }
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
        if (horizontal < 1.0E-9) {
            return new BallisticAim(0.0F, (float) (dy >= 0.0 ? -90.0 : 90.0));
        }
        double pitch;
        if (gravity == 0.0) {
            pitch = -Math.toDegrees(Math.atan2(dy, horizontal));
        } else {
            double speedSquared = speed * speed;
            double discriminant = speedSquared * speedSquared
                    - gravity * (gravity * horizontal * horizontal + 2.0 * dy * speedSquared);
            if (discriminant < 0.0) {
                throw new IllegalArgumentException("target is outside ballistic range");
            }
            double tangent = (speedSquared - Math.sqrt(discriminant)) / (gravity * horizontal);
            pitch = -Math.toDegrees(Math.atan(tangent));
        }
        return new BallisticAim((float) yaw, (float) pitch);
    }
}
