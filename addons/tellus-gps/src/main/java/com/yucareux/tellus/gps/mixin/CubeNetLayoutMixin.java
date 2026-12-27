package com.yucareux.tellus.gps.mixin;

import com.yucareux.tellus.gps.TellusGpsClient;
import com.yucareux.tellus.network.CubeNetLayoutPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes Tellus' accepted layout without replacing its network receiver. */
@Pseudo
@Mixin(targets = "com.yucareux.tellus.client.CubeNetUnfoldClient", remap = false)
public abstract class CubeNetLayoutMixin {
    @Inject(method = "configure", at = @At("HEAD"), remap = false)
    private static void tellusGps$layout(CubeNetLayoutPayload payload, CallbackInfo callback) {
        TellusGpsClient.acceptLayout(payload.faceSize(), payload.apronBlocks());
    }
}
