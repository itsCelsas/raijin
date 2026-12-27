package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.LivingEntityRenderStateExt;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(LivingEntityRenderState.class)
public abstract class LivingEntityRenderStateMixin implements LivingEntityRenderStateExt {
    @Unique private Integer skyblockPlatform$tintColor = null;
    @Unique private float skyblockPlatform$opacity = 1f;

    @Override
    public Integer skyblockPlatform$getTintColor() {
        return skyblockPlatform$tintColor;
    }

    @Override
    public void skyblockPlatform$setTintColor(Integer tintColor) {
        skyblockPlatform$tintColor = tintColor;
    }

    @Override
    public float skyblockPlatform$getOpacity() {
        return skyblockPlatform$opacity;
    }

    @Override
    public void skyblockPlatform$setOpacity(float opacity) {
        skyblockPlatform$opacity = opacity;
    }
}
