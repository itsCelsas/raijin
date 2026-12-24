package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.AvatarRenderStateExt;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(AvatarRenderState.class)
public abstract class AvatarRenderStateMixin implements AvatarRenderStateExt {
    @Unique private float skyblockPlatform$scaleX = 1f;
    @Unique private float skyblockPlatform$scaleY = 1f;
    @Unique private float skyblockPlatform$scaleZ = 1f;

    @Override public float skyblockPlatform$getScaleX() { return skyblockPlatform$scaleX; }
    @Override public float skyblockPlatform$getScaleY() { return skyblockPlatform$scaleY; }
    @Override public float skyblockPlatform$getScaleZ() { return skyblockPlatform$scaleZ; }
    @Override public void skyblockPlatform$setScale(float x, float y, float z) {
        skyblockPlatform$scaleX = x;
        skyblockPlatform$scaleY = y;
        skyblockPlatform$scaleZ = z;
    }
}
