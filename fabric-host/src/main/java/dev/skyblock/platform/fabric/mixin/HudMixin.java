package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.VanillaHudElement;
import dev.skyblock.platform.sdk.VanillaHudOverride;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned production Mixin exposing safe, hot-reloadable vanilla HUD hide/reposition hooks
 * so standard modules never ship raw Mixins.
 */
@Mixin(Hud.class)
public abstract class HudMixin {

    @Inject(method = "extractScoreboardSidebar", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onScoreboard(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.SCOREBOARD);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractBossOverlay", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onBossOverlay(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.BOSS_BAR);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractHearts", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onHearts(
        GuiGraphicsExtractor graphics,
        Player player,
        int x,
        int y,
        int lineHeight,
        int regeneratingHeartIndex,
        float maxHealth,
        int currentHealth,
        int displayHealth,
        int absorption,
        boolean blinking,
        CallbackInfo ci
    ) {
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.HEARTS);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractArmor", at = @At("HEAD"), cancellable = true)
    private static void skyblockPlatform$onArmor(
        GuiGraphicsExtractor graphics,
        Player player,
        int y,
        int heartRows,
        int rowHeight,
        int x,
        CallbackInfo ci
    ) {
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.ARMOR);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractOverlayMessage", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onActionBar(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.ACTION_BAR);
        if (override.getHide()) {
            ci.cancel();
        }
    }
}
