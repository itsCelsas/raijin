package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser;
import dev.skyblock.platform.sdk.EntityRenderOverride;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin exposing entity outline glow color and client-side visibility hooks.
 */
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Inject(method = "isCurrentlyGlowing", at = @At("RETURN"), cancellable = true)
    private void skyblockPlatform$onGlowing(CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValue()) return;
        Entity self = (Entity) (Object) this;
        EntityRenderOverride override = SkyblockPlatformMod.INSTANCE.dispatchEntityRender(
            FabricSkyblockStateParser.INSTANCE.parseEntity(self)
        );
        if (override != null && override.getOutlineGlowColor() != null) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onTeamColor(CallbackInfoReturnable<Integer> cir) {
        Entity self = (Entity) (Object) this;
        EntityRenderOverride override = SkyblockPlatformMod.INSTANCE.dispatchEntityRender(
            FabricSkyblockStateParser.INSTANCE.parseEntity(self)
        );
        if (override != null && override.getOutlineGlowColor() != null) {
            cir.setReturnValue(override.getOutlineGlowColor() & 0x00FFFFFF);
        }
    }

    @Inject(method = "isInvisible", at = @At("RETURN"), cancellable = true)
    private void skyblockPlatform$onInvisible(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) return;
        Entity self = (Entity) (Object) this;
        EntityRenderOverride override = SkyblockPlatformMod.INSTANCE.dispatchEntityRender(
            FabricSkyblockStateParser.INSTANCE.parseEntity(self)
        );
        if (override != null && override.getForceVisible()) {
            cir.setReturnValue(false);
        }
    }
}
