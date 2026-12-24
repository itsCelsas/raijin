package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin allowing VisualEnvironmentHooks to hide the vanilla recipe book button.
 */
@Mixin(AbstractRecipeBookScreen.class)
public abstract class AbstractRecipeBookScreenMixin {

    @Inject(method = "initButton", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$hideRecipeBookButton(CallbackInfo ci) {
        if (SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks() &&
            SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getHideRecipeBook()) {
            ci.cancel();
        }
    }
}
