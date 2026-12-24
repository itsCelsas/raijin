package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin exposing vanilla tab list display entry rewrite hooks.
 */
@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabOverlayMixin {

    @Inject(method = "getNameForDisplay", at = @At("RETURN"), cancellable = true)
    private void skyblockPlatform$rewriteTabListName(PlayerInfo info, CallbackInfoReturnable<Component> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasTabListEntryHooks()) return;
        if (SkyblockPlatformMod.INSTANCE.getMixinBridge().getTabListGate().isActive()) return;
        Component original = cir.getReturnValue();
        if (original == null) return;
        String raw = original.getString();
        String rewritten = SkyblockPlatformMod.INSTANCE.dispatchTabListEntry(raw);
        if (!rewritten.equals(raw)) {
            cir.setReturnValue(Component.literal(rewritten));
        }
    }
}
