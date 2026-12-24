package dev.skyblock.platform.fabric.mixin;

import com.mojang.blaze3d.audio.Channel;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL10;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin centering positional OpenAL audio when VisualEnvironmentOverride.monoAudio is enabled.
 */
@Mixin(Channel.class)
public abstract class ChannelMixin {

    @Shadow
    @Final
    private int source;

    @Inject(method = "setSelfPosition", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$applyMonoAudio(Vec3 pos, CallbackInfo ci) {
        if (pos == null || !SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks()) return;
        if (!SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getMonoAudio()) return;
        Vec3 listenerPos = Minecraft.getInstance().getSoundManager().getListenerTransform().position();
        double distance = pos.distanceTo(listenerPos);
        AL10.alSourcefv(this.source, AL10.AL_POSITION, new float[]{0f, 0f, (float) -distance});
        ci.cancel();
    }
}
