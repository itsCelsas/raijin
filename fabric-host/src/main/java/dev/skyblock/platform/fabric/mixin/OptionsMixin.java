package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.CameraType;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Host-owned Mixin allowing VisualEnvironmentHooks to skip the third-person front camera.
 */
@Mixin(Options.class)
public abstract class OptionsMixin {

    @ModifyVariable(method = "setCameraType", at = @At("HEAD"), argsOnly = true)
    private CameraType skyblockPlatform$skipFrontCamera(CameraType cameraType) {
        if (cameraType == CameraType.THIRD_PERSON_FRONT &&
            SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getDisableFrontCamera()) {
            return CameraType.FIRST_PERSON;
        }
        return cameraType;
    }
}
