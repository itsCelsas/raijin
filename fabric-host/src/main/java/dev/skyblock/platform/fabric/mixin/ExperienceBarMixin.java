package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.VanillaHudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.contextualbar.ExperienceBar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin allowing sandboxed HUD hooks to hide the vanilla XP bar.
 */
@Mixin(ExperienceBar.class)
public abstract class ExperienceBarMixin {

    @Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$hideXpBg(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        if (SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.XP_BAR).getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$hideXpState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        if (SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.XP_BAR).getHide()) {
            ci.cancel();
        }
    }
}
