package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.SoundEvent;
import dev.skyblock.platform.sdk.SoundInterceptResult;
import dev.skyblock.platform.sdk.Vec3d;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned production Mixin exposing safe sound intercept hooks to sandboxed modules.
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMixin {

    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSoundPlay(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        if (sound == null || !SkyblockPlatformMod.INSTANCE.hasSoundHooks()) return;
        if (SkyblockPlatformMod.INSTANCE.getMixinBridge().getSoundGate().isActive()) return;
        SoundEvent event = new SoundEvent(
            sound.getIdentifier().toString(),
            1.0f,
            1.0f,
            new Vec3d(sound.getX(), sound.getY(), sound.getZ())
        );
        SoundInterceptResult result = SkyblockPlatformMod.INSTANCE.dispatchSound(event);
        if (result instanceof SoundInterceptResult.Cancel) {
            cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
        }
    }
}
