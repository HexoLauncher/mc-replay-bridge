package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Export;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class ExportGameRendererMixin {
    // Newer versions extract world render state after update and before render.
    //? if >=26.1 {
    /*@Inject(method = "update", at = @At("HEAD"))
    *///?} else {
    @Inject(method = "render", at = @At("HEAD"))
    //?}
    private void mcReplayBridge$beforePreviewFrame(CallbackInfo callback) {
        Export.updatePreviewMask();
    }
}
