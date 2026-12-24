package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.SkyblockPlatformMod
import dev.skyblock.platform.sdk.UiThemeTokens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import com.mojang.blaze3d.platform.InputConstants

/**
 * Unobstructed Unified HUD Editor screen implementing `03-hud-editor-overlay.svg`.
 */
class HudEditorScreen(
    private val controller: HudEditorController,
    private val onDone: () -> Unit,
    private val onOpenSettingsFor: (String, String) -> Unit,
) : Screen(Component.literal("SkyBlock Platform HUD Editor")) {

    private var draggingContextScale: Boolean = false

    override fun isPauseScreen(): Boolean = false

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        val tokens = SkyblockPlatformMod.runtime.currentTokens()
        val font = Minecraft.getInstance().font

        // Render live HUD widgets at their shared anchors in preview mode
        val hudCtx = SkyblockPlatformMod.versionAdapter.createHudContext(graphics, tokens)
        SkyblockPlatformMod.runtime.renderHudWidgets(hudCtx, previewMode = true)

        // Draw magnetic snap guide lines while dragging
        for (line in controller.activeSnapLines) {
            val color = if (line.accent) tokens.hudSelectionOutline else 0x44FFFFFF
            if (line.vertical) {
                graphics.fill(line.position, 0, line.position + 1, height, color)
            } else {
                graphics.fill(0, line.position, width, line.position + 1, color)
            }
        }

        // Draw selection outlines & 4 tiny corner handles over widgets
        for (reg in controller.widgets()) {
            val anchor = controller.anchorFor(reg)
            if (!anchor.visible) continue
            val x = anchor.x.toInt()
            val y = anchor.y.toInt()
            val w = (reg.widget.baseWidth * anchor.scale).toInt()
            val h = (reg.widget.baseHeight * anchor.scale).toInt()
            val selected = controller.selectedAnchorKey == anchor.anchorKey
            val border = if (selected) tokens.hudSelectionOutline else 0xAA424959.toInt()
            graphics.outline(x, y, w, h, border)

            if (selected) {
                drawCornerHandle(graphics, x - 3, y - 3, tokens.hudSelectionOutline)
                drawCornerHandle(graphics, x + w - 3, y - 3, tokens.hudSelectionOutline)
                drawCornerHandle(graphics, x - 3, y + h - 3, tokens.hudSelectionOutline)
                drawCornerHandle(graphics, x + w - 3, y + h - 3, tokens.hudSelectionOutline)
            }
        }

        // Right-click context menu at cursor
        controller.contextMenu?.let { menu ->
            renderContextMenu(graphics, font, menu, tokens)
        }

        // Minimal 32px bottom bar
        renderBottomBar(graphics, font, tokens)
    }

    private fun drawCornerHandle(g: GuiGraphicsExtractor, x: Int, y: Int, border: Int) {
        g.fill(x, y, x + 6, y + 6, 0xFFFFFFFF.toInt())
        g.outline(x, y, 6, 6, border)
    }

    private fun renderContextMenu(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        menu: HudContextMenuState,
        tokens: UiThemeTokens,
    ) {
        val mw = 184
        val mh = 148
        val mx = menu.menuX.coerceAtMost(width - mw - 10)
        val my = menu.menuY.coerceAtMost(height - mh - 50)
        val anchor = SkyblockPlatformMod.runtime.hudAnchor(menu.anchorKey)

        g.fill(mx, my, mx + mw, my + mh, 0xF513151A.toInt())
        g.outline(mx, my, mw, mh, 0xFF282D3A.toInt())
        g.text(font, menu.displayName, mx + 12, my + 12, 0xFFF2F5FA.toInt(), false)
        if (menu.sharedCanonical) {
            g.text(font, "shared", mx + mw - 12 - font.width("shared"), my + 12, 0xFF676F80.toInt(), false)
        }
        g.fill(mx, my + 28, mx + mw, my + 29, 0xFF20242E.toInt())

        // Inline fill-bar Scale slider
        val scale = anchor?.scale ?: 1.0
        val norm = ((scale - 0.5) / 2.5).coerceIn(0.0, 1.0)
        val sx = mx + 8
        val sy = my + 36
        val sw = mw - 16
        g.fill(sx, sy, sx + sw, sy + 22, 0xFF1A1D26.toInt())
        g.fill(sx, sy, sx + (sw * norm).toInt(), sy + 22, tokens.sliderFillColor)
        g.text(font, "Scale", sx + 8, sy + 7, 0xFFDCE1EA.toInt(), false)
        val scText = String.format("%.2fx", scale)
        g.text(font, scText, sx + sw - 8 - font.width(scText), sy + 7, 0xFFF2F5FA.toInt(), false)

        // Context actions
        g.text(font, "Provider", mx + 12, my + 72, 0xFFDCE1EA.toInt(), false)
        val provName = SkyblockPlatformMod.runtime.getModule(menu.moduleId)?.manifest?.name?.substringBefore(' ') ?: menu.moduleId
        g.text(font, "$provName >", mx + mw - 12 - font.width("$provName >"), my + 72, tokens.accentColor, false)

        g.text(font, "Open Settings", mx + 12, my + 96, 0xFFDCE1EA.toInt(), false)
        g.text(font, "Reset Position", mx + 12, my + 120, 0xFF828A9C.toInt(), false)
        g.text(font, "Hide", mx + mw - 12 - font.width("Hide"), my + 120, 0xFF676F80.toInt(), false)
    }

    private fun renderBottomBar(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        tokens: UiThemeTokens,
    ) {
        val bw = 392
        val bh = 32
        val bx = (width - bw) / 2
        val by = height - 48

        g.fill(bx, by, bx + bw, by + bh, tokens.panelBackground)
        g.outline(bx, by, bw, bh, tokens.panelBorder)

        g.text(font, "Snap", bx + 14, by + 12, if (controller.snapEnabled) tokens.accentColor else 0xFF676F80.toInt(), false)
        g.text(font, "Hidden (${controller.hiddenCount()})", bx + 64, by + 12, 0xFF828A9C.toInt(), false)
        g.text(font, "${SkyblockPlatformMod.runtime.activeProfileName} v", bx + 150, by + 12, 0xFFC7CEDB.toInt(), false)
        g.text(font, "R-Click to edit", bx + 206, by + 12, 0xFF676F80.toInt(), false)

        g.fill(bx + bw - 74, by + 5, bx + bw - 8, by + 27, tokens.accentColor)
        g.text(font, "Done", bx + bw - 54, by + 12, 0xFFFFFFFF.toInt(), false)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = event.x()
        val my = event.y()

        // Bottom bar hit test
        val bw = 392
        val bh = 32
        val bx = (width - bw) / 2
        val by = height - 48
        if (mx >= bx && mx <= bx + bw && my >= by && my <= by + bh) {
            when {
                mx < bx + 56 -> controller.snapEnabled = !controller.snapEnabled
                mx < bx + 140 -> controller.showAllHidden()
                mx >= bx + bw - 74 -> onDone()
            }
            return true
        }

        // Context menu hit test
        controller.contextMenu?.let { menu ->
            val mw = 184
            val mh = 148
            val rx = menu.menuX.coerceAtMost(width - mw - 10)
            val ry = menu.menuY.coerceAtMost(height - mh - 50)
            if (mx >= rx && mx <= rx + mw && my >= ry && my <= ry + mh) {
                when {
                    my in (ry + 34.0)..(ry + 60.0) -> {
                        draggingContextScale = true
                        val norm = ((mx - (rx + 8)) / (mw - 16).toDouble()).coerceIn(0.0, 1.0)
                        controller.setScale(menu.anchorKey, 0.5 + norm * 2.5)
                    }
                    my in (ry + 88.0)..(ry + 110.0) -> {
                        onOpenSettingsFor(menu.moduleId, menu.featureId)
                    }
                    my >= ry + 112.0 -> {
                        if (mx > rx + mw - 56) controller.hideWidget(menu.anchorKey)
                        else controller.resetPosition(menu.anchorKey)
                    }
                }
                return true
            }
        }

        return if (event.button() == 1) {
            controller.openContextMenuAt(mx, my) != null
        } else {
            controller.beginDrag(mx, my)
        }
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (draggingContextScale) {
            val menu = controller.contextMenu ?: return false
            val mw = 184
            val rx = menu.menuX.coerceAtMost(width - mw - 10)
            val norm = ((event.x() - (rx + 8)) / (mw - 16).toDouble()).coerceIn(0.0, 1.0)
            controller.setScale(menu.anchorKey, 0.5 + norm * 2.5)
            return true
        }
        controller.dragTo(event.x(), event.y(), width, height)
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        draggingContextScale = false
        controller.endDrag()
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            onDone()
            return true
        }
        return super.keyPressed(event)
    }
}
