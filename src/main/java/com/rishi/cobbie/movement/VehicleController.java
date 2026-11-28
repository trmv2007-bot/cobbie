package com.rishi.cobbie.movement;

import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.phys.Vec3;

import java.util.Objects;
import java.util.UUID;

/** Server-side command state for the one vehicle Cobbie is driving. */
public final class VehicleController {

    public record BoatInput(boolean left, boolean right, boolean up, boolean down) {
        public static BoatInput none() {
            return new BoatInput(false, false, false, false);
        }
    }

    public enum StartStatus { STARTED, ALREADY_THERE, REFUSED }

    public record Start(StartStatus status, String message) {}

    public record Observation(UUID vehicleId, Vec3 position, Vec3 velocity,
                              float yaw, double distanceToTarget) {}

    public record Tick(boolean settled, String failure, Observation observation) {}

    private static final double ARRIVE_BLOCKS = 1.5;
    private static final double STOP_SPEED = 0.01;
    private static final double TURN_DEADBAND_DEGREES = 6.0;
    private static final double FORWARD_TURN_LIMIT_DEGREES = 75.0;
    private static final double PROGRESS_EPSILON = 0.05;
    private static final int STALL_TICKS = 200;

    private final CobbieEntity cobbie;
    private Entity vehicle;
    private Vec3 destination;
    private boolean braking;
    private int lastProgressTick;
    private double bestDistance = Double.MAX_VALUE;

    public VehicleController(CobbieEntity cobbie) {
        this.cobbie = Objects.requireNonNull(cobbie, "cobbie");
    }

    public Start start(Entity candidate, Vec3 target) {
        if (target == null || !Double.isFinite(target.x) || !Double.isFinite(target.y)
                || !Double.isFinite(target.z)) {
            return refused("that destination is not a real place");
        }
        String refusal = validate(candidate);
        if (refusal != null) return refused(refusal);

        double distance = horizontalDistance(candidate.position(), target);
        if (distance <= ARRIVE_BLOCKS
                && candidate.getDeltaMovement().horizontalDistance() <= STOP_SPEED) {
            return new Start(StartStatus.ALREADY_THERE, "already there and stopped");
        }

        reset();
        vehicle = candidate;
        destination = new Vec3(target.x, target.y, target.z);
        braking = false;
        bestDistance = distance;
        lastProgressTick = cobbie.tickCount;
        return new Start(StartStatus.STARTED, "driving");
    }

    public Start startStop(Entity candidate) {
        String refusal = validate(candidate);
        if (refusal != null) return refused(refusal);

        reset();
        vehicle = candidate;
        destination = null;
        braking = true;
        bestDistance = 0.0;
        lastProgressTick = cobbie.tickCount;
        return new Start(StartStatus.STARTED, "stopping");
    }

    public Tick tick() {
        if (vehicle == null) {
            return new Tick(true, "I lost track of the vehicle", null);
        }

        String refusal = validate(vehicle);
        if (refusal != null) {
            Observation seen = observe(0.0);
            reset();
            return new Tick(true, refusal, seen);
        }

        if (braking) {
            brakeNow();
            Observation stopped = observe(0.0);
            if (stopped.velocity().horizontalDistance() <= STOP_SPEED) {
                reset();
                return new Tick(true, null, stopped);
            }
            return new Tick(false, null, stopped);
        }

        if (destination == null) {
            Observation seen = observe(0.0);
            reset();
            return new Tick(true, "I lost track of where I was driving", seen);
        }

        double distance = horizontalDistance(vehicle.position(), destination);
        if (distance < bestDistance - PROGRESS_EPSILON) {
            bestDistance = distance;
            lastProgressTick = cobbie.tickCount;
        }

        if (cobbie.tickCount - lastProgressTick > STALL_TICKS) {
            Observation seen = observe(distance);
            reset();
            return new Tick(true, "the vehicle stopped making progress", seen);
        }

        if (distance <= ARRIVE_BLOCKS) {
            destination = null;
            braking = true;
            brakeNow();
            return new Tick(false, null, observe(0.0));
        }

        return new Tick(false, null, observe(distance));
    }

    public void reset() {
        Entity old = vehicle;
        vehicle = null;
        destination = null;
        braking = false;
        bestDistance = Double.MAX_VALUE;

        if (old instanceof AbstractBoat boat && boat.getFirstPassenger() == cobbie) {
            boat.setInput(BoatInput.none().left(), BoatInput.none().right(),
                    BoatInput.none().up(), BoatInput.none().down());
            boat.setPaddleState(false, false);
            Vec3 motion = boat.getDeltaMovement();
            boat.setDeltaMovement(0.0, motion.y, 0.0);
        } else if (old instanceof AbstractMinecart cart && cart.getFirstPassenger() == cobbie) {
            cart.getBehavior().setDeltaMovement(Vec3.ZERO);
        }
    }

    public boolean controls(Entity candidate) {
        return candidate != null && candidate == vehicle
                && cobbie.level() instanceof ServerLevel
                && candidate.getFirstPassenger() == cobbie;
    }

    public boolean isActive() {
        return vehicle != null;
    }

    public BoatInput boatInput(AbstractBoat boat) {
        if (!controls(boat) || braking || destination == null) return BoatInput.none();
        return boatInput(boat.position(), destination, boat.getYRot());
    }

    public Vec3 minecartInput(AbstractMinecart cart) {
        if (!controls(cart) || braking || destination == null) return Vec3.ZERO;
        return minecartInput(cart.position(), destination);
    }

    static BoatInput boatInput(Vec3 position, Vec3 destination, float yaw) {
        Vec3 delta = destination.subtract(position);
        if (delta.horizontalDistance() <= ARRIVE_BLOCKS) return BoatInput.none();

        double desiredYaw = Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0;
        double error = Mth.wrapDegrees((float) (desiredYaw - yaw));
        boolean left = error < -TURN_DEADBAND_DEGREES;
        boolean right = error > TURN_DEADBAND_DEGREES;
        boolean up = Math.abs(error) < FORWARD_TURN_LIMIT_DEGREES;
        return new BoatInput(left, right, up, false);
    }

    static Vec3 minecartInput(Vec3 position, Vec3 destination) {
        Vec3 delta = destination.subtract(position).horizontal();
        return delta.lengthSqr() < 1.0E-9 ? Vec3.ZERO : delta.normalize();
    }

    private String validate(Entity candidate) {
        if (!(cobbie.level() instanceof ServerLevel)) return "no server world";
        if (!(candidate instanceof AbstractBoat) && !(candidate instanceof AbstractMinecart)) {
            return "that is not a boat or minecart";
        }
        if (candidate.level() != cobbie.level()) return "that vehicle is in another world";
        if (!candidate.isAlive() || candidate.isRemoved()) return "that vehicle is not here any more";
        if (candidate.getFirstPassenger() != cobbie) return "I am not in the driving seat";
        if (candidate instanceof AbstractMinecart cart
                && !(cart.getBehavior() instanceof NewMinecartBehavior)) {
            return "this world uses legacy minecart movement, so I cannot steer it";
        }
        return null;
    }

    private void brakeNow() {
        if (vehicle instanceof AbstractBoat boat && boat.getFirstPassenger() == cobbie) {
            boat.setInput(BoatInput.none().left(), BoatInput.none().right(),
                    BoatInput.none().up(), BoatInput.none().down());
            boat.setPaddleState(false, false);
            Vec3 motion = boat.getDeltaMovement();
            boat.setDeltaMovement(0.0, motion.y, 0.0);
        } else if (vehicle instanceof AbstractMinecart cart && cart.getFirstPassenger() == cobbie) {
            cart.getBehavior().setDeltaMovement(Vec3.ZERO);
        }
    }

    private Observation observe(double distance) {
        return new Observation(vehicle.getUUID(), vehicle.position(), vehicle.getDeltaMovement(),
                vehicle.getYRot(), distance);
    }

    private static Start refused(String message) {
        return new Start(StartStatus.REFUSED, message);
    }

    private static double horizontalDistance(Vec3 first, Vec3 second) {
        return Math.hypot(first.x - second.x, first.z - second.z);
    }
}
