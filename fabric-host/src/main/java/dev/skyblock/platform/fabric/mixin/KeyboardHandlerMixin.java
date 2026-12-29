package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lightweight keyboard press hook for Raijin public-API mods (`handlesOwnKeybinds == false`).
 * Third-party mods like Odin and NoammAddons handle their own keybinds natively.
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "keyPress", at = @At("TAIL"))
    private void raijin$onKeyPress(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (action != 1) return;
        if (this.minecraft.gui.screen() != null || !this.minecraft.isWindowActive()) return;
        SkyblockPlatformMod.INSTANCE.dispatchEventKeybindPress(event.key());
    }
}
