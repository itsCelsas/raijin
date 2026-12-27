package dev.skyblock.platform.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.skyblock.platform.fabric.HostMixinBridge;
import dev.skyblock.platform.fabric.LivingEntityRenderStateExt;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.EntityRenderOverride;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin wiring EntityRenderOverride.tintColor and EntityRenderOverride.opacity
 * for all LivingEntityRenderer subclasses without breaking AvatarRendererMixin or EntityRendererMixin.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin<T extends LivingEntity, S extends LivingEntityRenderState> {

    @Shadow
    public abstract Identifier getTextureLocation(S state);

    @Inject(
        method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V",
        at = @At("TAIL")
    )
    private void skyblockPlatform$extractTintAndOpacity(T entity, S state, float partialTicks, CallbackInfo ci) {
        if (!(state instanceof LivingEntityRenderStateExt ext)) return;
        ext.skyblockPlatform$setTintColor(null);
        ext.skyblockPlatform$setOpacity(1f);
        if (entity == null || !SkyblockPlatformMod.INSTANCE.hasEntityRenderHooks()) return;
        EntityRenderOverride override = SkyblockPlatformMod.INSTANCE.dispatchEntityRenderFor(entity);
        if (override == null) return;
        ext.skyblockPlatform$setTintColor(override.getTintColor());
        Float opacity = override.getOpacity();
        if (opacity != null) {
            ext.skyblockPlatform$setOpacity(Math.max(0f, Math.min(1f, opacity)));
        }
    }

    @ModifyExpressionValue(
        method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;getRenderType(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;ZZZ)Lnet/minecraft/client/renderer/rendertype/RenderType;"
        )
    )
    private RenderType skyblockPlatform$applyTranslucentRenderType(
        RenderType original,
        @Local(argsOnly = true) S state
    ) {
        if (original == null || !(state instanceof LivingEntityRenderStateExt ext)) {
            return original;
        }
        if (HostMixinBridge.shouldUseTranslucentEntityRenderType(
            ext.skyblockPlatform$getTintColor(),
            ext.skyblockPlatform$getOpacity()
        )) {
            Identifier texture = this.getTextureLocation(state);
            if (texture != null) {
                return RenderTypes.entityTranslucentCull(texture);
            }
        }
        return original;
    }

    @ModifyExpressionValue(
        method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/ARGB;multiply(II)I"
        )
    )
    private int skyblockPlatform$applyTintAndOpacity(
        int originalTint,
        @Local(argsOnly = true) S state
    ) {
        if (!(state instanceof LivingEntityRenderStateExt ext)) {
            return originalTint;
        }
        return HostMixinBridge.combineEntityTintAndOpacity(
            originalTint,
            ext.skyblockPlatform$getTintColor(),
            ext.skyblockPlatform$getOpacity()
        );
    }
}
