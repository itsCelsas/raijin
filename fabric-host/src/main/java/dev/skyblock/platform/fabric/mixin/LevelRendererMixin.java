package dev.skyblock.platform.fabric.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin allowing VisualEnvironmentHooks to hide the default vanilla block outline.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {

    @Inject(method = "submitBlockOutline", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$hideBlockOutline(
        PoseStack poseStack,
        SubmitNodeCollector collector,
        LevelRenderState state,
        CallbackInfo ci
    ) {
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getHideDefaultBlockOutline()) {
            ci.cancel();
        }
    }
}
