package com.rishi.cobbie.movement;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VehicleControllerTest {

    @Test
    void southHeadingPaddlesForwardWithoutTurning() {
        VehicleController.BoatInput input = VehicleController.boatInput(
                new Vec3(0.0, 64.0, 0.0), new Vec3(0.0, 64.0, 10.0), 0.0f);

        assertEquals(new VehicleController.BoatInput(false, false, true, false), input);
    }

    @Test
    void eastHeadingTurnsLeftBeforeApplyingForwardThrust() {
        VehicleController.BoatInput input = VehicleController.boatInput(
                new Vec3(0.0, 64.0, 0.0), new Vec3(10.0, 64.0, 0.0), 0.0f);

        assertEquals(new VehicleController.BoatInput(true, false, false, false), input);
    }

    @Test
    void westHeadingTurnsRightBeforeApplyingForwardThrust() {
        VehicleController.BoatInput input = VehicleController.boatInput(
                new Vec3(0.0, 64.0, 0.0), new Vec3(-10.0, 64.0, 0.0), 0.0f);

        assertEquals(new VehicleController.BoatInput(false, true, false, false), input);
    }

    @Test
    void minecartIntentIsNormalizedWorldSpaceNotLocalForward() {
        Vec3 input = VehicleController.minecartInput(
                new Vec3(2.0, 64.0, 3.0), new Vec3(12.0, 64.0, 3.0));

        assertEquals(new Vec3(1.0, 0.0, 0.0), input);
    }

    @Test
    void coincidentMinecartTargetDoesNotInventANudge() {
        Vec3 at = new Vec3(2.0, 64.0, 3.0);

        assertEquals(Vec3.ZERO, VehicleController.minecartInput(at, at));
    }
}
