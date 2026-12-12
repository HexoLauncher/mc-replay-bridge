package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.ReplayModCacheHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Buffers writes in front of {@code GZIPOutputStream} in {@code ZipReplayFile.writeCache}
 * and redirects quick-mode cache files to atomic staging paths while analysis is running.
 */
@Pseudo
@Mixin(targets = "com.replaymod.replaystudio.replay.ZipReplayFile", remap = false)
abstract class ReplayModCacheMixin {
    @Shadow
    private File cache;

    @Inject(method = "writeCache", at = @At("HEAD"), cancellable = true, require = 0)
    private void mcReplayBridge$writeCache(String entry, CallbackInfoReturnable<OutputStream> cir) throws IOException {
        if (this.cache == null) return;
        cir.setReturnValue(ReplayModCacheHelper.openCacheOutput(this.cache, entry));
    }
}
