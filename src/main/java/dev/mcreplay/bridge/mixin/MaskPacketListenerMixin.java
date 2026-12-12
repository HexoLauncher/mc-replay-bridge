package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Mask;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

@Mixin(ClientPacketListener.class)
abstract class MaskPacketListenerMixin {
    @Shadow private ClientLevel level;

    @Inject(method = "applyLightData", at = @At("RETURN"))
    //? if >=1.21.4 {
    /*private void mcReplayBridge$recordedLight(int x, int z, ClientboundLightUpdatePacketData data, boolean fromChunk, CallbackInfo ci) {
    *///?} else {
    private void mcReplayBridge$recordedLight(int x, int z, ClientboundLightUpdatePacketData data, CallbackInfo ci) {
    //?}
        Mask.recordedLight(level, x, z);
    }

    @Redirect(method = "handleBlockEntityData", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntityType;)Ljava/util/Optional;"))
    private <T extends BlockEntity> Optional<T> mcReplayBridge$hiddenEntity(ClientLevel client, BlockPos pos, BlockEntityType<T> type) {
        BlockEntity hidden = Mask.hiddenEntity(client, pos);
        if (hidden != null && hidden.getType() == type) {
            @SuppressWarnings("unchecked") T entity = (T) hidden;
            return Optional.of(entity);
        }
        return client.getBlockEntity(pos, type);
    }
}
