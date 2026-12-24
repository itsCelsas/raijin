package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin applying riding input delay fix (MC-206540) and nausea spin suppression.
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {

    @Shadow
    public ClientInput input;

    @Shadow
    private float spinningEffectTime;

    @Inject(method = "rideTick", at = @At("HEAD"))
    private void skyblockPlatform$fixRidingInputDelay(CallbackInfo ci) {
        if (this.input != null &&
            SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getFixRidingInputDelay()) {
            this.input.tick();
        }
    }

    @Inject(method = "tickSpinningEffect", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$disableNauseaSpin(CallbackInfo ci) {
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getDisableNausea()) {
            this.spinningEffectTime = 0f;
            ci.cancel();
        }
    }
}
