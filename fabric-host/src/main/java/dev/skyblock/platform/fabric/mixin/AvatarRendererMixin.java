package dev.skyblock.platform.fabric.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.skyblock.platform.fabric.AvatarRenderStateExt;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.EntityRenderOverride;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin exposing player nametag formatting, visibility, scale, and nametag offset hooks.
 */
@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {

    @Inject(
        method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
        at = @At("TAIL")
    )
    private void skyblockPlatform$extractOverrides(Avatar entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
        if (state instanceof AvatarRenderStateExt ext) {
            ext.skyblockPlatform$setScale(1f, 1f, 1f);
        }
        if (entity == null || !SkyblockPlatformMod.INSTANCE.hasEntityRenderHooks()) return;
        EntityRenderOverride override = SkyblockPlatformMod.INSTANCE.dispatchEntityRenderFor(entity);
        if (override == null) return;
        if (state.nameTag != null && override.getCustomNametag() != null) {
            state.nameTag = Component.literal(override.getCustomNametag());
        }
        float sx = override.getScaleX();
        float sy = override.getScaleY();
        float sz = override.getScaleZ();
        if (state instanceof AvatarRenderStateExt ext) {
            ext.skyblockPlatform$setScale(sx, sy, sz);
        }
        if (state.nameTagAttachment != null && (sy != 1f || override.getNametagOffsetY() != 0f)) {
            Vec3 att = state.nameTagAttachment;
            state.nameTagAttachment = new Vec3(att.x, att.y * Math.abs(sy) + override.getNametagOffsetY(), att.z);
        }
    }

    @Inject(
        method = "scale(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;)V",
        at = @At("TAIL")
    )
    private void skyblockPlatform$applyScale(AvatarRenderState state, PoseStack poseStack, CallbackInfo ci) {
        if (!(state instanceof AvatarRenderStateExt ext)) return;
        float sx = ext.skyblockPlatform$getScaleX();
        float sy = ext.skyblockPlatform$getScaleY();
        float sz = ext.skyblockPlatform$getScaleZ();
        if (sx == 1f && sy == 1f && sz == 1f) return;
        if (sy < 0f) {
            poseStack.translate(0f, sy * 2f, 0f);
        }
        poseStack.scale(sx, sy, sz);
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
