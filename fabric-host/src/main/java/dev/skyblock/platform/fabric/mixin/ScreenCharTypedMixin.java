package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.ContainerInputDispatchBridge;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.GuiKeyScrollEvent;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cooperative @Inject on KeyboardHandler.charTyped for container character typing
 * (avoids Mixin method override collisions on Screen / AbstractContainerScreen).
 */
@Mixin(KeyboardHandler.class)
public abstract class ScreenCharTypedMixin {

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onContainerCharTyped(long windowHandle, CharacterEvent event, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerInputHooks() && !SkyblockPlatformMod.INSTANCE.hasGuiInputHooks()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Screen screen = mc.gui.screen();
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) return;
        if (!(containerScreen instanceof ContainerInputDispatchBridge bridge)) return;

        String chars = event.codepointAsString();
        Character ch = chars.isEmpty() ? null : chars.charAt(0);
        GuiKeyScrollEvent sdkEvent = new GuiKeyScrollEvent(
            containerScreen.getTitle().getString(),
            null,
            0.0,
            ch,
            null,
            0.0,
            0.0,
            mc.hasControlDown(),
            false
        );
        if (bridge.skyblockPlatform$dispatchContainerInput(sdkEvent)) {
            ci.cancel();
        }
    }
}
