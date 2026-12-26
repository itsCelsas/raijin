package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Event-driven zero-latency SDL3 mouse button press hook for Strata feature keybinds.
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "onButton", at = @At("TAIL"))
    private void strata$onMouseButton(long window, MouseButtonInfo buttonInfo, int action, CallbackInfo ci) {
        if (action != 1) return; // 1 = PRESS
        if (this.minecraft.gui.screen() != null || !this.minecraft.isWindowActive()) return;
        int btn = buttonInfo.button();
        if (btn >= 1 && btn <= 8) {
            SkyblockPlatformMod.INSTANCE.dispatchEventKeybindPress(-100 - btn);
        }
    }
}
