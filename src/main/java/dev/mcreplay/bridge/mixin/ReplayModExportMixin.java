package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Export;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.replaymod.render.FFmpegWriter", remap = false)
abstract class ReplayModExportMixin {
    @Inject(method = "close", at = @At("HEAD"))
    private void mcReplayBridge$encoding(CallbackInfo callback) {
        Export.nativeEncoding();
    }
}
