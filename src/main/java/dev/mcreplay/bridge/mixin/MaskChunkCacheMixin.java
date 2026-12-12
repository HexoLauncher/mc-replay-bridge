package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Mask;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientChunkCache.class)
abstract class MaskChunkCacheMixin {
    @Inject(method = "replaceWithPacketData", at = @At("RETURN"))
    private void mcReplayBridge$loaded(CallbackInfoReturnable<LevelChunk> cir) {
        if (cir.getReturnValue() != null) Mask.loaded(cir.getReturnValue());
    }

    @Inject(method = "updateViewRadius", at = @At("RETURN"))
    private void mcReplayBridge$viewRadiusChanged(CallbackInfo ci) {
        Mask.viewRadiusChanged((ClientChunkCache) (Object) this);
    }
}
