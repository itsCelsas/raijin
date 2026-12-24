package dev.skyblock.platform.fabric.ui

import com.mojang.blaze3d.platform.InputConstants
import dev.skyblock.platform.fabric.SkyblockPlatformMod
import dev.skyblock.platform.fabric.StrataBrand
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

/**
 * Unobstructed Unified HUD Editor screen implementing `03-hud-editor-overlay.svg`.
 */
class HudEditorScreen(
    private val controller: HudEditorController,
    private val onDone: () -> Unit,
    private val onOpenSettingsFor: (String, String) -> Unit,
) : Screen(Component.literal(StrataBrand.HUD_EDITOR_TITLE)) {

    private var draggingContextScale: Boolean = false
    private val renderer = HudEditorRenderer(SkyblockPlatformMod.runtime, controller)

    override fun isPauseScreen(): Boolean = false

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        if (controller.resizingAnchorKey != null) {
            controller.resizeTo(mouseX.toDouble(), mouseY.toDouble(), width, height)
        } else if (controller.draggingAnchorKey != null) {
            controller.dragTo(mouseX.toDouble(), mouseY.toDouble(), width, height)
        }

        val tokens = SkyblockPlatformMod.runtime.currentTokens()
        val font = Minecraft.getInstance().font

        // Render live HUD widgets at their shared viewport-clamped anchors in preview mode
        val hudCtx = SkyblockPlatformMod.versionAdapter.createHudContext(graphics, tokens)
        SkyblockPlatformMod.runtime.renderHudWidgets(hudCtx, previewMode = true)

        // Render SVG-faithful HUD editor overlays, handles, context menu, and bottom bar
        val canvas = GuiGraphicsUiCanvas(graphics, font)
        renderer.render(canvas, width, height, mouseX, mouseY)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = event.x()
        val my = event.y()
        val isLeft = event.button() == InputConstants.MOUSE_BUTTON_LEFT
        val isRight = event.button() == InputConstants.MOUSE_BUTTON_RIGHT

        // 1. Bottom bar hit test (shared layout with renderer!)
        val bar = controller.computeBottomBarLayout(width, height)
        if (bar.barRect.contains(mx, my)) {
            if (isLeft) {
                when {
                    bar.snapRect.contains(mx, my) -> controller.snapEnabled = !controller.snapEnabled
                    bar.hiddenRect.contains(mx, my) -> controller.showAllHidden()
                    bar.profileRect.contains(mx, my) -> controller.cycleProfile()
                    bar.doneRect.contains(mx, my) -> onDone()
                }
            }
            return true
        }

        // 2. Context menu & provider submenu hit test (blocks click-through to widgets beneath)
        controller.contextMenu?.let { menu ->
            val layout = controller.computeContextMenuLayout(menu, width, height)

            // Provider picker submenu
            layout.providerSubmenuRect?.let { sub ->
                if (sub.contains(mx, my)) {
                    if (isLeft) {
                        val choices = controller.providerOptionsForContextMenu(menu)
                        var sy = sub.y + 6
                        for (choice in choices) {
                            val cRect = UiRect(sub.x + 5, sy, sub.w - 10, 22)
                            if (cRect.contains(mx, my)) {
                                controller.switchContextMenuProvider(choice.moduleId)
                                return true
                            }
                            sy += 24
                        }
                    }
                    return true
                }
            }

            if (layout.menuRect.contains(mx, my)) {
                if (isLeft) {
                    when {
                        layout.scaleSliderRect.contains(mx, my) -> {
                            draggingContextScale = true
                            val norm = ((mx - layout.scaleSliderRect.x) / layout.scaleSliderRect.w.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
                            controller.setScale(menu.anchorKey, 0.5 + norm * 2.5, width, height)
                        }
                        layout.providerRowRect.contains(mx, my) -> {
                            menu.providerPickerOpen = !menu.providerPickerOpen
                        }
                        layout.settingsRowRect.contains(mx, my) -> {
                            controller.contextMenu = null
                            onOpenSettingsFor(menu.moduleId, menu.featureId)
                        }
                        layout.resetRowRect.contains(mx, my) -> {
                            controller.resetPosition(menu.anchorKey)
                        }
                        layout.hideRowRect.contains(mx, my) -> {
                            controller.hideWidget(menu.anchorKey)
                        }
                    }
                }
                return true
            }
        }

        // 3. Corner resize handles on selected widget (left-click)
        if (isLeft && controller.beginResize(mx, my, width, height)) {
            return true
        }

        // 4. Right-click context menu or left-click widget drag
        return when {
            isRight -> controller.openContextMenuAt(mx, my, width, height) != null
            isLeft -> controller.beginDrag(mx, my, width, height)
            else -> false
        }
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (draggingContextScale) {
            val menu = controller.contextMenu ?: return false
            val layout = controller.computeContextMenuLayout(menu, width, height)
            val norm = ((event.x() - layout.scaleSliderRect.x) / layout.scaleSliderRect.w.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
            controller.setScale(menu.anchorKey, 0.5 + norm * 2.5, width, height)
            return true
        }
        if (controller.resizingAnchorKey != null) {
            controller.resizeTo(event.x(), event.y(), width, height)
            return true
        }
        if (controller.draggingAnchorKey != null) {
            controller.dragTo(event.x(), event.y(), width, height)
            return true
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        draggingContextScale = false
        controller.endResize()
        controller.endDrag()
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()
        if (key == InputConstants.KEY_ESCAPE) {
            if (controller.contextMenu != null) {
                controller.contextMenu = null
                return true
            }
            onDone()
            return true
        }
        val step = if (event.hasShiftDown()) 5 else 1
        return when (key) {
            InputConstants.KEY_LEFT -> controller.nudgeSelected(-step, 0, width, height)
            InputConstants.KEY_RIGHT -> controller.nudgeSelected(step, 0, width, height)
            InputConstants.KEY_UP -> controller.nudgeSelected(0, -step, width, height)
            InputConstants.KEY_DOWN -> controller.nudgeSelected(0, step, width, height)
            else -> super.keyPressed(event)
        }
    }
}
