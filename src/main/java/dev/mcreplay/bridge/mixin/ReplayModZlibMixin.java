package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.ReplayModCacheHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Reuses a thread-local {@link Deflater} and {@link Inflater} inside ReplayStudio's
 * {@code Utils.writeCompressedPacket} and {@code Utils.readCompressedPacket} instead of
 * allocating a new native zlib stream per packet without calling {@code end()}.
 */
@Pseudo
@Mixin(targets = "com.replaymod.replaystudio.util.Utils", remap = false)
abstract class ReplayModZlibMixin {
    @Redirect(
        method = "writeCompressedPacket",
        at = @At(value = "NEW", target = "()Ljava/util/zip/Deflater;"),
        require = 0
    )
    private static Deflater mcReplayBridge$reuseDeflater() {
        return ReplayModCacheHelper.borrowDeflater();
    }

    @Redirect(
        method = "readCompressedPacket",
        at = @At(value = "NEW", target = "()Ljava/util/zip/Inflater;"),
        require = 0
    )
    private static Inflater mcReplayBridge$reuseInflater() {
        return ReplayModCacheHelper.borrowInflater();
    }
}
