package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Bridge;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    //? if >=26.2 && <26.3 {
    /*@org.spongepowered.asm.mixin.injection.Redirect(method = "<init>", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/glfw/GLFW;glfwShowWindow(J)V"))
    private void mcReplayBridge$showWindow(long window) {
        if (!dev.mcreplay.bridge.BridgeMod.hidden()) org.lwjgl.glfw.GLFW.glfwShowWindow(window);
    }
    *///?}

    /** The main render target holds the finished frame (HUD hidden) just before presenting. */
    //? if >=26.3 {
    /*@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V"))
    *///?} else if >=26.2 {
    /*@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;submit()V"))
    *///?} else if >=26.1 {
    /*@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;flipFrame(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
    *///?} else if >=1.21.2 {
    /*@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;updateDisplay(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
    *///?} else {
    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;updateDisplay()V"))
    //?}
    private void mcReplayBridge$capture(boolean tick, CallbackInfo ci) {
        Bridge.onFrameRendered((Minecraft) (Object) this);
    }
}
