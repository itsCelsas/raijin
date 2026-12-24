package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.BossBarSnapshot;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Host-owned Mixin allowing sandboxed BossBarHooks to rewrite rendered boss bar titles.
 */
@Mixin(BossHealthOverlay.class)
public abstract class BossHealthOverlayMixin {

    @Redirect(
        method = "extractRenderState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/LerpingBossEvent;getName()Lnet/minecraft/network/chat/Component;"
        )
    )
    private Component skyblockPlatform$rewriteBossBarName(LerpingBossEvent event) {
        Component original = event.getName();
        if (original == null || !SkyblockPlatformMod.INSTANCE.hasBossBarHooks()) {
            return original;
        }
        BossBarSnapshot snap = new BossBarSnapshot(
            event.getId().toString(),
            original.getString(),
            event.getProgress()
        );
        String rewritten = SkyblockPlatformMod.INSTANCE.dispatchBossBar(snap);
        return rewritten != null ? Component.literal(rewritten) : original;
    }
}
