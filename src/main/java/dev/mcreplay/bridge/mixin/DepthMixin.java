package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Bridge;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class DepthMixin {
    //? if >=26.2 {
    /*@Inject(method = "render", at = @At("RETURN"))
    *///?} else {
    @Inject(method = "renderLevel", at = @At("RETURN"))
    //?}
    private void mcReplayBridge$depth(CallbackInfo ci) { Bridge.onLevelRendered(); }
}
