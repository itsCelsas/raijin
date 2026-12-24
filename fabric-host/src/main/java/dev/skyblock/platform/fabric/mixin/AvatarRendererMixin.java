package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.EntityRenderOverride;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin exposing player nametag formatting and visibility hooks.
 */
@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {

    @Inject(
        method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
        at = @At("TAIL")
    )
    private void skyblockPlatform$rewriteNametag(Avatar entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
        if (state.nameTag == null || entity == null || !SkyblockPlatformMod.INSTANCE.hasEntityRenderHooks()) return;
        EntityRenderOverride override = SkyblockPlatformMod.INSTANCE.dispatchEntityRenderFor(entity);
        if (override != null && override.getCustomNametag() != null) {
            state.nameTag = Component.literal(override.getCustomNametag());
        }
    }

    @Inject(method = "shouldShowName(Lnet/minecraft/world/entity/Avatar;D)Z", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$hideNametag(Avatar entity, double distanceToCameraSq, CallbackInfoReturnable<Boolean> cir) {
        if (entity == null || !SkyblockPlatformMod.INSTANCE.hasEntityRenderHooks()) return;
        EntityRenderOverride override = SkyblockPlatformMod.INSTANCE.dispatchEntityRenderFor(entity);
        if (override == null) return;
        if (override.getHideNametag()) {
            cir.setReturnValue(false);
        } else if (override.getShowOwnNametag() && entity == Minecraft.getInstance().player) {
            cir.setReturnValue(true);
        }
    }
}
