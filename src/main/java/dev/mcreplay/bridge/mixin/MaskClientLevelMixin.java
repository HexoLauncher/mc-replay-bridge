package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Mask;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Deque;

@Mixin(ClientLevel.class)
abstract class MaskClientLevelMixin {
    @Shadow @Final private Deque<Runnable> lightUpdateQueue;

    @Inject(method = "pollLightUpdates", at = @At("HEAD"))
    private void mcReplayBridge$drainRecordedLight(CallbackInfo ci) {
        if (!Mask.hasPendingLight((ClientLevel) (Object) this)) return;
        // Install the whole recorded batch before the bridge recomputes masked light.
        Runnable task;
        while ((task = lightUpdateQueue.pollFirst()) != null) task.run();
    }

    @Inject(method = "unload", at = @At("HEAD"))
    private void mcReplayBridge$unloaded(LevelChunk chunk, CallbackInfo ci) {
        Mask.unloaded((ClientLevel) (Object) this, chunk);
    }
}
