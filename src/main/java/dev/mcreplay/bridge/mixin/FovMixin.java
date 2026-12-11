package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Bridge;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
//? if >=26.1 {
/*import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
*///?} else {
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//?}

/** The editor's camera FOV replaces the option value for world rendering (not the hand). */
//? if >=26.1 {
/*@Mixin(Camera.class)
abstract class FovMixin {
    // The camera works out the world FOV once per frame; the hand has its own. Flashback
    // wraps this call and skips calculateFov during replays, so change the call's result.
    @ModifyExpressionValue(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;calculateFov(F)F"))
    private float mcReplayBridge$fov(float fov) {
        Double override = Bridge.fovOverride;
        return override != null ? override.floatValue() : fov;
    }
}
*///?} else if >=1.21.2 {
/*@Mixin(GameRenderer.class)
abstract class FovMixin {
    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void mcReplayBridge$fov(Camera camera, float partialTick, boolean useFovSetting, CallbackInfoReturnable<Float> cir) {
        Double fov = Bridge.fovOverride;
        if (fov != null && useFovSetting) cir.setReturnValue(fov.floatValue());
    }
}
*///?} else {
@Mixin(GameRenderer.class)
abstract class FovMixin {
    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void mcReplayBridge$fov(Camera camera, float partialTick, boolean useFovSetting, CallbackInfoReturnable<Double> cir) {
        Double fov = Bridge.fovOverride;
        if (fov != null && useFovSetting) cir.setReturnValue(fov);
    }
}
//?}
