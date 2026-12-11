package dev.mcreplay.bridge.mixin;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * An entity whose head holds the camera is not drawn: the editor's first-person follow
 * puts the camera at a player's eyes, where their own model would fill the view. Vanilla
 * hides the camera entity the same way in first person.
 */
@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    //? if >=26.3 {
    /*private <E extends Entity> void mcReplayBridge$hideAroundCamera(E entity, Frustum frustum, double camX, double camY, double camZ, float partialTick, CallbackInfoReturnable<Boolean> cir) {
    *///?} else {
    private <E extends Entity> void mcReplayBridge$hideAroundCamera(E entity, Frustum frustum, double camX, double camY, double camZ, CallbackInfoReturnable<Boolean> cir) {
    //?}
        // The model is drawn at the interpolated position, up to a tick of movement away.
        double reach = 0.6 + entity.getBbWidth() * 0.5;
        if (Math.abs(entity.getEyeY() - camY) < 0.6
                && Math.hypot(entity.getX() - camX, entity.getZ() - camZ) < reach) {
            cir.setReturnValue(false);
        }
    }
}
