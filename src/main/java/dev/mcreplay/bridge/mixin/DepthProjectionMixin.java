package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Bridge;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
//? if >=1.21.6 {
/*import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
*///?}

@Mixin(GameRenderer.class)
abstract class DepthProjectionMixin {
    //? if >=26.3 {
    /*@ModifyArg(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"), index = 0)
    private Matrix4f mcReplayBridge$projection(Matrix4f matrix) {
        if (Bridge.depthPending()) Bridge.depthProjection = new Matrix4f(matrix);
        return matrix;
    }
    *///?} else if >=26.1 {
    /*@ModifyArg(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"), index = 0)
    private Matrix4f mcReplayBridge$projection(Matrix4f matrix) {
        if (Bridge.depthPending()) Bridge.depthProjection = new Matrix4f(matrix);
        return matrix;
    }
    *///?} else if >=1.21.6 {
    /*@ModifyArg(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/PerspectiveProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"), index = 0)
    private Matrix4f mcReplayBridge$projection(Matrix4f matrix) {
        if (Bridge.depthPending()) Bridge.depthProjection = new Matrix4f(matrix);
        return matrix;
    }
    *///?}
}
