package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.BlockChangeEvent;
import dev.skyblock.platform.sdk.BlockPos3i;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin emitting read-only block state change observations to sandboxed modules.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {

    @Shadow
    public abstract BlockState getBlockState(BlockPos pos);

    @Inject(method = "setBlockState", at = @At("HEAD"))
    private void skyblockPlatform$onBlockChange(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
        BlockState old = this.getBlockState(pos);
        if (old == state) return;
        String oldId = BuiltInRegistries.BLOCK.getKey(old.getBlock()).toString();
        String newId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        SkyblockPlatformMod.INSTANCE.dispatchBlockChange(
            new BlockChangeEvent(new BlockPos3i(pos.getX(), pos.getY(), pos.getZ()), oldId, newId)
        );
    }
}
