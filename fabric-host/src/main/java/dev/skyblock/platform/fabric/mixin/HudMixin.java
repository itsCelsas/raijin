package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.ReentrancyGate;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser;
import dev.skyblock.platform.sdk.ChatInterceptResult;
import dev.skyblock.platform.sdk.TitleEvent;
import dev.skyblock.platform.sdk.TitleKind;
import dev.skyblock.platform.sdk.VanillaHudElement;
import dev.skyblock.platform.sdk.VanillaHudOverride;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned production Mixin exposing safe, hot-reloadable vanilla HUD hide/reposition
 * and title/subtitle/action-bar intercept hooks.
 */
@Mixin(Hud.class)
public abstract class HudMixin {

    @Shadow
    public abstract void setTitle(Component title);

    @Shadow
    public abstract void setSubtitle(Component subtitle);

    @Shadow
    public abstract void setOverlayMessage(Component message, boolean animateColor);

    @Inject(method = "extractScoreboardSidebar", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onScoreboard(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.SCOREBOARD);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractBossOverlay", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onBossOverlay(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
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
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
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
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.ARMOR);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractFood", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onFood(GuiGraphicsExtractor graphics, Player player, int y, int x, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.FOOD);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractOverlayMessage", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onActionBar(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.ACTION_BAR);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractTabList", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onTabList(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.PLAYER_TAB_LIST);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractSelectedItemName", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSelectedItemName(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.HOTBAR_TOOLTIP);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractPortalOverlay", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onPortalOverlay(GuiGraphicsExtractor graphics, float alpha, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasVanillaHudHooks()) return;
        VanillaHudOverride override = SkyblockPlatformMod.INSTANCE.dispatchVanillaHud(VanillaHudElement.PORTAL_OVERLAY);
        if (override.getHide()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractConfusionOverlay", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onConfusionOverlay(GuiGraphicsExtractor graphics, float alpha, CallbackInfo ci) {
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getDisableNausea()) {
            ci.cancel();
        }
    }

    @Inject(method = "setTitle", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSetTitle(Component title, CallbackInfo ci) {
        if (title == null || !SkyblockPlatformMod.INSTANCE.hasTitleHooks()) return;
        ReentrancyGate gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getTitleGate();
        if (gate.isActive()) return;
        String formatted = FabricSkyblockStateParser.INSTANCE.toLegacyFormattedString(title);
        ChatInterceptResult res = SkyblockPlatformMod.INSTANCE.dispatchTitle(new TitleEvent(TitleKind.TITLE, title.getString(), formatted));
        if (res instanceof ChatInterceptResult.Cancel) {
            ci.cancel();
        } else if (res instanceof ChatInterceptResult.Rewrite rewrite) {
            ci.cancel();
            gate.enterSuppressed();
            try {
                this.setTitle(Component.literal(rewrite.getReplacementText()));
            } finally {
                gate.exit();
            }
        }
    }

    @Inject(method = "setSubtitle", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSetSubtitle(Component subtitle, CallbackInfo ci) {
        if (subtitle == null || !SkyblockPlatformMod.INSTANCE.hasTitleHooks()) return;
        ReentrancyGate gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getTitleGate();
        if (gate.isActive()) return;
        String formatted = FabricSkyblockStateParser.INSTANCE.toLegacyFormattedString(subtitle);
        ChatInterceptResult res = SkyblockPlatformMod.INSTANCE.dispatchTitle(new TitleEvent(TitleKind.SUBTITLE, subtitle.getString(), formatted));
        if (res instanceof ChatInterceptResult.Cancel) {
            ci.cancel();
        } else if (res instanceof ChatInterceptResult.Rewrite rewrite) {
            ci.cancel();
            gate.enterSuppressed();
            try {
                this.setSubtitle(Component.literal(rewrite.getReplacementText()));
            } finally {
                gate.exit();
            }
        }
    }

    @Inject(method = "setOverlayMessage", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSetOverlayMessage(Component message, boolean animateColor, CallbackInfo ci) {
        if (message == null) return;
        ReentrancyGate gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getTitleGate();
        if (gate.isActive()) return;
        String text = message.getString();
        FabricSkyblockStateParser.INSTANCE.updateActionBar(text);
        if (!SkyblockPlatformMod.INSTANCE.hasTitleHooks()) return;
        String formatted = FabricSkyblockStateParser.INSTANCE.toLegacyFormattedString(message);
        ChatInterceptResult res = SkyblockPlatformMod.INSTANCE.dispatchTitle(new TitleEvent(TitleKind.ACTION_BAR, text, formatted));
        if (res instanceof ChatInterceptResult.Cancel) {
            ci.cancel();
        } else if (res instanceof ChatInterceptResult.Rewrite rewrite) {
            ci.cancel();
            gate.enterSuppressed();
            try {
                this.setOverlayMessage(Component.literal(rewrite.getReplacementText()), animateColor);
            } finally {
                gate.exit();
            }
        }
    }
}
