package dev.mcreplay.bridge.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? if >=26.4 {
/*@Mixin(net.minecraft.client.renderer.GameRenderer.class)
abstract class DepthReadbackMixin {}
*///?} else if >=26.3 {
/*import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import org.spongepowered.asm.mixin.injection.At;

// 26.3 GlCommandEncoder.copyTextureToBuffer calls glReadBuffer(GL_NONE) on the shared readFbo
// for depth textures and never restores GL_COLOR_ATTACHMENT0, breaking all later color readbacks
// (Screenshot.takeScreenshot) with GL_INVALID_OPERATION ("No color buffer") and all-black output.
// Fixed upstream in 26.4 by removing the _glReadBuffer(0) call.
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlCommandEncoder")
abstract class DepthReadbackMixin {
    @WrapWithCondition(
            method = "copyTextureToBuffer(Lcom/mojang/renderpearl/api/textures/GpuTexture;Lcom/mojang/renderpearl/api/buffers/GpuBuffer;JLjava/lang/Runnable;IIIII)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;_glReadBuffer(I)V")
    )
    private boolean mcReplayBridge$keepColorReadBuffer(int mode) {
        return mode != 0;
    }
}
*///?} else if >=1.21.11 {
/*import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.buffers.GpuBuffer;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.21.11-26.2 copyTextureToBuffer attaches every texture as COLOR_ATTACHMENT0, even DEPTH32.
// Keep the renderer's fenced readback, correcting the attachment only for our depth copy.
@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder")
abstract class DepthReadbackMixin {
    @Unique private boolean mcReplayBridge$depthRead;
    @Inject(method = "copyTextureToBuffer(Lcom/mojang/blaze3d/textures/GpuTexture;Lcom/mojang/blaze3d/buffers/GpuBuffer;JLjava/lang/Runnable;IIIII)V", at = @At("HEAD"))
    private void mcReplayBridge$begin(GpuTexture texture, GpuBuffer buffer, long offset, Runnable done,
                                    int mip, int x, int y, int width, int height, CallbackInfo ci) {
        mcReplayBridge$depthRead = "bridge depth".equals(texture.getLabel()) && texture.getFormat().hasDepthAspect();
    }
    @ModifyArgs(method = "copyTextureToBuffer(Lcom/mojang/blaze3d/textures/GpuTexture;Lcom/mojang/blaze3d/buffers/GpuBuffer;JLjava/lang/Runnable;IIIII)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/DirectStateAccess;bindFrameBufferTextures(IIIII)V"))
    private void mcReplayBridge$attachment(Args args) {
        if (mcReplayBridge$depthRead) { int id = args.get(1); args.set(1, 0); args.set(2, id); }
    }
}
*///?} else if >=1.21.5 {
/*import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.buffers.GpuBuffer;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.21.5-1.21.10 copyTextureToBuffer attaches every texture as COLOR_ATTACHMENT0, even DEPTH32.
// Keep the renderer's fenced readback, correcting the attachment only for our depth copy.
@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder")
abstract class DepthReadbackMixin {
    @Unique private boolean mcReplayBridge$depthRead;
    @Inject(method = "copyTextureToBuffer(Lcom/mojang/blaze3d/textures/GpuTexture;Lcom/mojang/blaze3d/buffers/GpuBuffer;ILjava/lang/Runnable;IIIII)V", at = @At("HEAD"))
    private void mcReplayBridge$begin(GpuTexture texture, GpuBuffer buffer, int offset, Runnable done,
                                    int mip, int x, int y, int width, int height, CallbackInfo ci) {
        mcReplayBridge$depthRead = "bridge depth".equals(texture.getLabel()) && texture.getFormat().hasDepthAspect();
    }
    @ModifyArgs(method = "copyTextureToBuffer(Lcom/mojang/blaze3d/textures/GpuTexture;Lcom/mojang/blaze3d/buffers/GpuBuffer;ILjava/lang/Runnable;IIIII)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/DirectStateAccess;bindFrameBufferTextures(IIIII)V"))
    private void mcReplayBridge$attachment(Args args) {
        if (mcReplayBridge$depthRead) { int id = args.get(1); args.set(1, 0); args.set(2, id); }
    }
}
*///?} else {
@Mixin(net.minecraft.client.renderer.GameRenderer.class)
abstract class DepthReadbackMixin {}
//?}
