package dev.skyblock.platform.fabric.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.VanillaHudElement;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin allowing sandboxed HUD and visual environment hooks to hide fire, water, and block overlays.
 */
@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererMixin {

    @Inject(method = "submitFire", at = @At("HEAD"), cancellable = true)
    private static void skyblockPlatform$hideFire(PoseStack poseStack, SubmitNodeCollector collector, TextureAtlasSprite sprite, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        if (SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.FIRE_OVERLAY).getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "submitWater", at = @At("HEAD"), cancellable = true)
    private static void skyblockPlatform$hideWater(PlayerRenderState.WaterOverlay overlay, PoseStack poseStack, SubmitNodeCollector collector, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        if (SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.WATER_OVERLAY).getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "submitBlockSprite", at = @At("HEAD"), cancellable = true)
    private static void skyblockPlatform$hideBlockOverlay(
        Identifier sprite,
        float u0,
        float u1,
        float v0,
        float v1,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        int color,
        CallbackInfo ci
    ) {
        if (SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.BLOCK_OVERLAY).getHide()) {
            ci.cancel();
            return;
        }
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getHideBlockOverlay()) {
            ci.cancel();
        }
    }
}
