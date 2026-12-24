package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.SkyblockPlatformMod
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor

/**
 * Live in-game Dev Overlay implementing `05-dev-console-crash-isolation.svg`.
 * Renders while gameplay stays running:
 * - Top-Right floating ClickGUI Dev Column (module name, reload ms, sandbox status, feature health)
 * - Bottom-Left compact Dev Diagnostics terminal above chat (crash stack trace + sandbox violations)
 */
class DevHudOverlay(
    private val controller: DevOverlayController,
) {
    private val renderer = DevOverlayRenderer(controller)

    fun render(graphics: GuiGraphicsExtractor, deltaTracker: DeltaTracker) {
        if (!controller.visible) return
        val mc = Minecraft.getInstance()
        val canvas = GuiGraphicsUiCanvas(graphics, mc.font)
        renderer.render(
            canvas = canvas,
            viewportWidth = graphics.guiWidth(),
            viewportHeight = graphics.guiHeight(),
            tokens = SkyblockPlatformMod.runtime.currentTokens(),
        )
    }
}
