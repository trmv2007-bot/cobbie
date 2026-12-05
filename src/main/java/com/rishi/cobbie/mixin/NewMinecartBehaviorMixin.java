package com.rishi.cobbie.mixin;

import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NewMinecartBehavior.class)
public abstract class NewMinecartBehaviorMixin {

    @Unique
    private AbstractMinecart cobbie$cart;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void cobbie$captureCart(AbstractMinecart cart, CallbackInfo callback) {
        cobbie$cart = cart;
    }

    @Inject(method = "calculatePlayerInputSpeed", at = @At("HEAD"), cancellable = true)
    private void cobbie$supplyServerIntent(Vec3 speed, CallbackInfoReturnable<Vec3> callback) {
        if (!(cobbie$cart.level() instanceof ServerLevel)) return;
        if (!(cobbie$cart.getFirstPassenger() instanceof CobbieEntity cobbie)) return;
        if (!cobbie.cobbie$controlsMinecart(cobbie$cart)) return;
        callback.setReturnValue(cobbie.cobbie$minecartInput(cobbie$cart));
    }
}
