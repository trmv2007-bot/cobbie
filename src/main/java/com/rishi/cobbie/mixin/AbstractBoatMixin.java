package com.rishi.cobbie.mixin;

import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.movement.VehicleController;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractBoat.class)
public abstract class AbstractBoatMixin {

    @Inject(method = "tick", at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/vehicle/boat/AbstractBoat;floatBoat()V",
            shift = At.Shift.AFTER))
    private void cobbie$controlOnServer(CallbackInfo callback) {
        AbstractBoat boat = (AbstractBoat) (Object) this;
        if (!(boat.level() instanceof ServerLevel)) return;
        if (!(boat.getFirstPassenger() instanceof CobbieEntity cobbie)) return;
        if (!cobbie.cobbie$controlsBoat(boat)) return;

        VehicleController.BoatInput input = cobbie.cobbie$boatInput(boat);
        boat.setInput(input.left(), input.right(), input.up(), input.down());
        ((AbstractBoatInvoker) boat).cobbie$invokeControlBoat();
    }
}
