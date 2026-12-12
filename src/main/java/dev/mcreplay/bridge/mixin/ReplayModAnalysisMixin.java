package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.ReplayModCacheHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * Coordinates atomic staging of {@code quickModeCache.bin} and {@code quickModeCacheIndex.bin}
 * around {@code RandomAccessReplay.analyseReplay} so interrupting indexing (e.g. {@code /close})
 * never leaves a truncated cache on disk.
 */
@Pseudo
@Mixin(targets = "com.replaymod.replaystudio.rar.RandomAccessReplay", remap = false)
abstract class ReplayModAnalysisMixin {
    @Inject(method = "analyseReplay", at = @At("HEAD"), require = 0)
    private void mcReplayBridge$beginAnalysis(Consumer<Double> progress, CallbackInfo ci) {
        ReplayModCacheHelper.beginAnalysis();
    }

    @Inject(
        method = "analyseReplay",
        at = @At(
            value = "INVOKE",
            target = "Lcom/replaymod/replaystudio/rar/analyse/ReplayAnalyzer;analyse(Lcom/replaymod/replaystudio/io/ReplayInputStream;Ljava/util/function/IntConsumer;)V",
            shift = At.Shift.AFTER
        ),
        require = 0
    )
    private void mcReplayBridge$markAnalysisComplete(Consumer<Double> progress, CallbackInfo ci) {
        ReplayModCacheHelper.markAnalysisComplete();
    }

    @Inject(method = "analyseReplay", at = @At("RETURN"), require = 0)
    private void mcReplayBridge$commitAnalysis(Consumer<Double> progress, CallbackInfo ci) {
        ReplayModCacheHelper.commitAnalysis();
    }
}
