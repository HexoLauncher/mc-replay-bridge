package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Export;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.moulberry.flashback.exporting.ExportJob", remap = false)
abstract class FlashbackExportMixin {
    /** Apply the selection before Flashback waits for terrain and captures the frame. */
    @Inject(method = "doExport", at = @At(value = "INVOKE",
            target = "Lcom/moulberry/flashback/exporting/PerfectFrames;waitUntilFrameReady()V"))
    private void mcReplayBridge$beforeFrame(CallbackInfo callback) {
        Export.beforeFlashbackFrame();
    }

    /** Return Flashback's existing cancellation signal so the exporter still closes its writer. */
    //? if (>=1.21.5 && <26.1) || >=26.2 {
    /*@Inject(method = "finishFrameNormal", at = @At("RETURN"), cancellable = true)
    *///?} else {
    @Inject(method = "finishFrame", at = @At("RETURN"), cancellable = true)
    //?}
    private void mcReplayBridge$cancel(CallbackInfoReturnable<Boolean> callback) {
        if (Export.finishFlashbackFrame(callback.getReturnValueZ())) callback.setReturnValue(true);
    }

    @Inject(method = "doExport", at = @At("RETURN"))
    private void mcReplayBridge$encoding(CallbackInfo callback) {
        Export.nativeEncoding();
    }
}
