package dev.mcreplay.bridge.mixin;

import dev.mcreplay.bridge.Mask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class MaskLevelChunkMixin {
    @Inject(method = "setBlockState", at = @At("HEAD"), cancellable = true)
    //? if >=1.21.4 {
    /*private void mcReplayBridge$update(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
    *///?} else {
    private void mcReplayBridge$update(BlockPos pos, BlockState state, boolean moving, CallbackInfoReturnable<BlockState> cir) {
    //?}
        if (Mask.update((LevelChunk) (Object) this, pos, state)) cir.setReturnValue(null);
    }
}
