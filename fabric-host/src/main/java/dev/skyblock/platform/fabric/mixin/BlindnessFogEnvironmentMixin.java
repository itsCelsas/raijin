package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.environment.BlindnessFogEnvironment;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin allowing VisualEnvironmentOverride.disableBlindnessFog to remove blindness fog.
 */
@Mixin(BlindnessFogEnvironment.class)
public abstract class BlindnessFogEnvironmentMixin {

    @Inject(method = "setupFog", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$disableBlindnessFog(
        FogData fogData,
        Camera camera,
        ClientLevel level,
        float renderDistance,
        DeltaTracker deltaTracker,
        CallbackInfo ci
    ) {
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getDisableBlindnessFog()) {
            ci.cancel();
        }
    }

    @Inject(method = "getModifiedDarkness", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$disableBlindnessDarkness(
        LivingEntity entity,
        float darkness,
        float partialTicks,
        CallbackInfoReturnable<Float> cir
    ) {
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getDisableBlindnessFog()) {
            cir.setReturnValue(0f);
        }
    }
}
