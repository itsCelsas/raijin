package dev.skyblock.platform.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.fabric.ui.ClickGuiScreen;
import dev.skyblock.platform.fabric.ui.HudEditorScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Event-driven zero-latency SDL3 mouse button press hook for Strata feature keybinds
 * and interactive HUD widget clicks on open non-Strata screens.
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @WrapOperation(
        method = "onButton",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/Screen;mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z"
        )
    )
    private boolean skyblockPlatform$onScreenMouseClicked(
        Screen screen,
        MouseButtonEvent event,
        boolean doubleClick,
        Operation<Boolean> original
    ) {
        if (screen != null
            && !(screen instanceof ClickGuiScreen)
            && !(screen instanceof HudEditorScreen)
            && SkyblockPlatformMod.INSTANCE.hasHudWidgets()
        ) {
            int vw = this.minecraft.getWindow().getGuiScaledWidth();
            int vh = this.minecraft.getWindow().getGuiScaledHeight();
            if (SkyblockPlatformMod.INSTANCE.dispatchHudWidgetClick(event.x(), event.y(), event.button(), vw, vh)) {
                return true;
            }
        }
        return original.call(screen, event, doubleClick);
    }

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
