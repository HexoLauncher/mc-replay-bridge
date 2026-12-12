package dev.mcreplay.bridge.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.mcreplay.bridge.BridgeMod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InputConstants.class)
abstract class MouseModeMixin {
    // Keep MouseHandler's internal state and screen transitions, but skip native cursor warps
    // and capture on both grab and release.
    //? if >=26.3 {
    /*@Inject(method = {"grabMouse", "releaseMouse"}, at = @At("HEAD"), cancellable = true)
    *///?} else {
    @Inject(method = "grabOrReleaseMouse", at = @At("HEAD"), cancellable = true)
    //?}
    private static void mcReplayBridge$leaveCursorAlone(CallbackInfo ci) {
        if (BridgeMod.hidden()) ci.cancel();
    }
}
