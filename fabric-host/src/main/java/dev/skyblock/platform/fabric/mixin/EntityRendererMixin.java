package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.EntityRenderOverride;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin allowing sandboxed entity render hooks to hide entities cleanly.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin<T extends Entity> {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onShouldRender(
        T entity,
        Frustum frustum,
        double camX,
        double camY,
        double camZ,
        float partialTicks,
        CallbackInfoReturnable<Boolean> cir
    ) {
        if (entity == null || !SkyblockPlatformMod.INSTANCE.hasEntityRenderHooks()) return;
        EntityRenderOverride override = SkyblockPlatformMod.INSTANCE.dispatchEntityRenderFor(entity);
        if (override != null && override.getHidden()) {
            cir.setReturnValue(false);
        }
    }
}
