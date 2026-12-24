package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.ReentrancyGate;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.SoundEvent;
import dev.skyblock.platform.sdk.SoundInterceptResult;
import dev.skyblock.platform.sdk.Vec3d;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned production Mixin exposing safe sound intercept hooks to sandboxed modules.
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMixin {

    @Shadow
    public abstract SoundEngine.PlayResult play(SoundInstance sound);

    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSoundPlay(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        if (sound == null || !SkyblockPlatformMod.INSTANCE.hasSoundHooks()) return;
        ReentrancyGate gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getSoundGate();
        if (gate.isActive()) return;
        float volume = 1.0f;
        float pitch = 1.0f;
        try {
            volume = sound.getVolume();
            pitch = sound.getPitch();
        } catch (Throwable ignored) {
            // SoundInstance may not have resolved its underlying Sound yet at HEAD
        }
        SoundEvent event = new SoundEvent(
            sound.getIdentifier().toString(),
            volume,
            pitch,
            new Vec3d(sound.getX(), sound.getY(), sound.getZ())
        );
        SoundInterceptResult result = SkyblockPlatformMod.INSTANCE.dispatchSound(event);
        if (result instanceof SoundInterceptResult.Cancel) {
            cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
        } else if (result instanceof SoundInterceptResult.Modify modify) {
            SoundInstance wrapped = new SoundInstance() {
                @Override public Identifier getIdentifier() { return sound.getIdentifier(); }
                @Override public WeighedSoundEvents getOrResolve(SoundManager manager) { return sound.getOrResolve(manager); }
                @Override public Sound getSound() { return sound.getSound(); }
                @Override public WeighedSoundEvents getSoundEvent() { return sound.getSoundEvent(); }
                @Override public SoundSource getSource() { return sound.getSource(); }
                @Override public boolean isLooping() { return sound.isLooping(); }
                @Override public boolean isRelative() { return sound.isRelative(); }
                @Override public int getDelay() { return sound.getDelay(); }
                @Override public float getVolume() { return modify.getVolume(); }
                @Override public float getPitch() { return modify.getPitch(); }
                @Override public double getX() { return sound.getX(); }
                @Override public double getY() { return sound.getY(); }
                @Override public double getZ() { return sound.getZ(); }
                @Override public Attenuation getAttenuation() { return sound.getAttenuation(); }
                @Override public boolean canStartSilent() { return sound.canStartSilent(); }
                @Override public boolean canPlaySound() { return sound.canPlaySound(); }
            };
            gate.enterSuppressed();
            try {
                cir.setReturnValue(this.play(wrapped));
            } finally {
                gate.exit();
            }
        }
    }
}
