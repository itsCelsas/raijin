package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin applying VisualEnvironmentOverride camera clip, distance, and FOV overrides.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @Inject(method = "getMaxZoom", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$noCameraClip(float distance, CallbackInfoReturnable<Float> cir) {
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getNoCameraClip()) {
            cir.setReturnValue(distance);
        }
    }

    @ModifyArg(
        method = "alignWithEntity",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getMaxZoom(F)F"),
        index = 0
    )
    private float skyblockPlatform$customCameraDistance(float originalDistance) {
        if (!SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks()) return originalDistance;
        Float custom = SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getCustomCameraDistance();
        return custom != null ? custom : originalDistance;
    }

    @Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
    private void skyblockPlatform$customFov(float partialTick, CallbackInfoReturnable<Float> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks()) return;
        Float customFov = SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getCustomFov();
        if (customFov != null) {
            cir.setReturnValue(customFov);
        }
    }
}
