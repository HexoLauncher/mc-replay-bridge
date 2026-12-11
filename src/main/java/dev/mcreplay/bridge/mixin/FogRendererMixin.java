package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Bridge;
import net.minecraft.client.Camera;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
//? if >=26.1 {
/*import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?} else if >=1.21.6 {
/*import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
*///?} else if >=1.21.2 {
/*import net.minecraft.client.renderer.FogParameters;
import net.minecraft.client.renderer.FogRenderer;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?} else {
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.FogRenderer;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//?}

@Mixin(FogRenderer.class)
abstract class FogRendererMixin {
    /**
     * With fog off, terrain fog starts far beyond any render distance. Start and end stay
     * apart so shaders that divide by (end - start), such as Sodium's, keep a finite value.
     * Sky fog and underwater/lava fog are left alone.
     */
    //? if >=26.4 {
    /*@Inject(method = "setupFog", at = @At("RETURN"))
    private void mcReplayBridge$noFog(Camera camera, int renderDistance, DeltaTracker deltaTracker, float darkness,
                                      ClientLevel level, boolean fogDisabled, CallbackInfoReturnable<FogData> cir) {
        if (Bridge.fogEnabled || camera.getFogType() != FogType.NONE) return;
        // Render-distance fog and the atmospheric kind (rain, the nether) both move out.
        FogData fog = cir.getReturnValue();
        fog.renderDistanceStart = fog.environmentalStart = 1.0e6F;
        fog.renderDistanceEnd = fog.environmentalEnd = 2.0e6F;
    }
    *///?} else if >=26.1 {
    /*@Inject(method = "setupFog", at = @At("RETURN"))
    private void mcReplayBridge$noFog(Camera camera, int renderDistance, DeltaTracker deltaTracker, float darkness,
                                      ClientLevel level, CallbackInfoReturnable<FogData> cir) {
        if (Bridge.fogEnabled || camera.getFluidInCamera() != FogType.NONE) return;
        // Render-distance fog and the atmospheric kind (rain, the nether) both move out.
        FogData fog = cir.getReturnValue();
        fog.renderDistanceStart = fog.environmentalStart = 1.0e6F;
        fog.renderDistanceEnd = fog.environmentalEnd = 2.0e6F;
    }
    *///?} else if >=1.21.6 {
    /*@ModifyArgs(method = "setupFog",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/fog/FogRenderer;updateBuffer(Ljava/nio/ByteBuffer;ILorg/joml/Vector4f;FFFFFF)V"))
    private void mcReplayBridge$noFog(Args args) {
        if (Bridge.fogEnabled) return;
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        if (camera.getFluidInCamera() != FogType.NONE) return;
        args.set(3, 1.0e6F);
        args.set(4, 2.0e6F);
        args.set(5, 1.0e6F);
        args.set(6, 2.0e6F);
    }
    *///?} else if >=1.21.2 {
    /*@Inject(method = "setupFog", at = @At("RETURN"), cancellable = true)
    private static void mcReplayBridge$noFog(Camera camera, FogRenderer.FogMode mode, Vector4f color,
                                             float farPlaneDistance, boolean thickFog, float partialTick,
                                             CallbackInfoReturnable<FogParameters> cir) {
        if (Bridge.fogEnabled || mode != FogRenderer.FogMode.FOG_TERRAIN) return;
        if (camera.getFluidInCamera() != FogType.NONE) return;
        FogParameters fog = cir.getReturnValue();
        cir.setReturnValue(new FogParameters(1.0e6F, 2.0e6F, fog.shape(), fog.red(), fog.green(), fog.blue(), fog.alpha()));
    }
    *///?} else {
    @Inject(method = "setupFog", at = @At("TAIL"))
    private static void mcReplayBridge$noFog(Camera camera, FogRenderer.FogMode mode, float farPlaneDistance,
                                             boolean thickFog, float partialTick, CallbackInfo ci) {
        if (Bridge.fogEnabled || mode != FogRenderer.FogMode.FOG_TERRAIN) return;
        if (camera.getFluidInCamera() != FogType.NONE) return;
        RenderSystem.setShaderFogStart(1.0e6F);
        RenderSystem.setShaderFogEnd(2.0e6F);
    }
    //?}
}
