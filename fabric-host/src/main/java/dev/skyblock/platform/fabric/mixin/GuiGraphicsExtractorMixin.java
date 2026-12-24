package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin allowing VisualEnvironmentHooks to hide item cooldown overlays.
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class GuiGraphicsExtractorMixin {

    @Inject(method = "itemCooldown", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$hideItemCooldown(ItemStack stack, int x, int y, CallbackInfo ci) {
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getHideItemCooldowns()) {
            ci.cancel();
        }
    }
}
