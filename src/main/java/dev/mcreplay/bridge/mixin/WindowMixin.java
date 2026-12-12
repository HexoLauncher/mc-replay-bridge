package dev.mcreplay.bridge.mixin;

import com.mojang.blaze3d.platform.Window;
import dev.mcreplay.bridge.BridgeMod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? if >=26.3 {
/*import org.lwjgl.sdl.SDLVideo;
*///?} else {
import org.lwjgl.glfw.GLFW;
//?}

@Mixin(Window.class)
abstract class WindowMixin {
    //? if >=26.3 {
    /*@ModifyArg(method = "createWindow", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/device/GpuBackend;createWindow(Ljava/lang/String;IIJ)J"), index = 3)
    private long mcReplayBridge$windowFlags(long flags) {
        return BridgeMod.hidden() ? flags | SDLVideo.SDL_WINDOW_HIDDEN : flags;
    }
    *///?} else {
    //? if >=26.1 {
    /*@ModifyArg(method = "createGlfwWindow", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J"), index = 3)
    private static long mcReplayBridge$prepareWindow(long monitor) {
    *///?} else {
    @ModifyArg(method = "<init>", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J"), index = 3)
    private long mcReplayBridge$prepareWindow(long monitor) {
    //?}
        if (BridgeMod.hidden()) {
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
            // GLFW ignores visibility hints for fullscreen windows.
            return 0;
        }
        return monitor;
    }
    //?}

    //? if >=26.4 {
    /*@Inject(method = "show", at = @At("HEAD"), cancellable = true)
    private void mcReplayBridge$keepHidden(CallbackInfo ci) {
        if (BridgeMod.hidden()) ci.cancel();
    }
    *///?}

    @Inject(method = "setMode", at = @At("HEAD"), cancellable = true)
    private void mcReplayBridge$keepWindowed(CallbackInfo ci) {
        if (BridgeMod.hidden()) ci.cancel();
    }
}
