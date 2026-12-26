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
 * Event-driven zero-latency keyboard press hook for Strata feature keybinds (no 20Hz tick polling delay or dropped taps).
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "keyPress", at = @At("TAIL"))
    private void strata$onKeyPress(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (action != 1) return; // 1 = PRESS (ignore RELEASE=0 and REPEAT=2)
        if (this.minecraft.gui.screen() != null || !this.minecraft.isWindowActive()) return;
        SkyblockPlatformMod.INSTANCE.dispatchEventKeybindPress(event.key());
    }
}
