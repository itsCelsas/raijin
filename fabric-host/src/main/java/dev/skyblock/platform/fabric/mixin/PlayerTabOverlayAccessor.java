package dev.skyblock.platform.fabric.mixin;

import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Accessor exposing tab list header and footer components for the SkyBlock state parser.
 */
@Mixin(PlayerTabOverlay.class)
public interface PlayerTabOverlayAccessor {
    @Accessor("header")
    @Nullable
    Component skyblockPlatform$getHeader();

    @Accessor("footer")
    @Nullable
    Component skyblockPlatform$getFooter();
}
