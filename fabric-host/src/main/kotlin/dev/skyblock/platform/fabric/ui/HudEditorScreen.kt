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
    private var draggingHiddenScrollbar: Boolean = false
    private val renderer = HudEditorRenderer(SkyblockPlatformMod.runtime, controller)

    private fun endAllActiveDrags() {
        draggingHiddenScrollbar = false
        if (draggingContextScale) {
            draggingContextScale = false
            controller.endContextScaleDrag()
        }
        controller.endResize()
        controller.endDrag(width, height)
    }

    override fun isPauseScreen(): Boolean = false

    override fun removed() {
        endAllActiveDrags()
        controller.contextMenu = null
        controller.hiddenDrawerOpen = false
        controller.clearResetConfirm()
        SkyblockPlatformMod.runtime.saveConfigAsync()
        super.removed()
    }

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
                val clickedReset = bar.resetAllRect?.contains(mx, my) == true
                if (!clickedReset) controller.clearResetConfirm()
                when {
                    bar.snapRect.contains(mx, my) -> controller.snapEnabled = !controller.snapEnabled
                    bar.gridRect.contains(mx, my) -> controller.showGrid = !controller.showGrid
                    bar.hiddenRect.contains(mx, my) -> {
                        controller.contextMenu = null
                        controller.hiddenDrawerOpen = !controller.hiddenDrawerOpen
                    }
                    bar.profileRect.contains(mx, my) -> controller.cycleProfile()
                    bar.undoRect?.contains(mx, my) == true -> controller.undo()
                    clickedReset -> {
                        if (controller.isResetConfirmArmed()) controller.resetAllPositions()
                        else controller.armResetConfirm()
                    }
                    bar.flipRect?.contains(mx, my) == true -> controller.toggleToolbarPosition()
                    bar.doneRect.contains(mx, my) -> onDone()
                }
            }
            return true
        }
        controller.clearResetConfirm()

        // 1b. Hidden Widgets Popover hit test (supports interactive click+drag scrollbar without triggering row clicks!)
        controller.computeHiddenDrawerRect(width, height)?.let { dr ->
            if (dr.contains(mx, my)) {
                if (isLeft) {
                    val hidden = controller.hiddenWidgets()
                    val listTop = dr.y + 25
                    val footY = dr.bottom - 22
                    val listH = (footY - listTop - 2).coerceAtLeast(18)
                    val hasScrollbar = controller.hiddenDrawerMaxScroll > 0
                    if (my >= footY) {
                        controller.showAllHidden()
                        return true
                    }
                    if (hasScrollbar && mx >= dr.right - 12 && my >= listTop && my < footY) {
                        draggingHiddenScrollbar = true
                        applyHiddenScrollbarDrag(my, listTop, listH, hidden.size * 20)
                        return true
                    }
                    val rowRightLimit = if (hasScrollbar) dr.right - 12 else dr.right
                    if (mx < rowRightLimit) {
                        var ry = listTop - controller.hiddenDrawerScrollOffset
                        for (reg in hidden) {
                            if (my >= ry && my < ry + 18 && my >= listTop && my < footY) {
                                controller.showWidget(reg.widget.anchorKey)
                                return true
                            }
                            ry += 20
                        }
                    }
                }
                return true
            } else {
                controller.hiddenDrawerOpen = false
            }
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
                            controller.beginContextScaleDrag(menu.anchorKey)
                            val norm = ((mx - layout.scaleSliderRect.x) / layout.scaleSliderRect.w.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
                            controller.setScale(menu.anchorKey, 0.5 + norm * 2.5, width, height)
                        }
                        layout.providerRowRect?.contains(mx, my) == true -> {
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

    private fun applyHiddenScrollbarDrag(mouseY: Double, listTop: Int, listH: Int, contentH: Int) {
        val maxScroll = controller.hiddenDrawerMaxScroll
        if (maxScroll <= 0 || contentH <= 0) return
        val visibleFrac = ((contentH - maxScroll).toDouble() / contentH.toDouble()).coerceIn(0.14, 1.0)
        val thumbH = (listH * visibleFrac).toInt().coerceIn(18, listH)
        val travel = (listH - thumbH).coerceAtLeast(1)
        val frac = ((mouseY - listTop - thumbH / 2.0) / travel.toDouble()).coerceIn(0.0, 1.0)
        controller.hiddenDrawerScrollOffset = (frac * maxScroll).toInt().coerceIn(0, maxScroll)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (draggingHiddenScrollbar) {
            val dr = controller.computeHiddenDrawerRect(width, height) ?: return false
            val listTop = dr.y + 25
            val listH = (dr.bottom - 22 - listTop - 2).coerceAtLeast(18)
            applyHiddenScrollbarDrag(event.y(), listTop, listH, controller.hiddenWidgets().size * 20)
            return true
        }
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
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            endAllActiveDrags()
        }
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        if (controller.hiddenDrawerOpen) {
            val dr = controller.computeHiddenDrawerRect(width, height)
            if (dr != null && dr.contains(mouseX, mouseY)) {
                return controller.scrollHiddenDrawer(verticalAmount)
            }
        }
        if (controller.contextMenu == null && !controller.hiddenDrawerOpen) {
            if (controller.scaleByScroll(mouseX, mouseY, verticalAmount, width, height)) {
                return true
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()
        val ctrlDown = event.hasControlDown() || event.hasControlDownWithQuirk()
        if (key == InputConstants.KEY_ESCAPE) {
            endAllActiveDrags()
            if (controller.contextMenu != null) {
                controller.contextMenu = null
                return true
            }
            if (controller.hiddenDrawerOpen) {
                controller.hiddenDrawerOpen = false
                return true
            }
            onDone()
            return true
        }
        if (ctrlDown && key == InputConstants.KEY_Z) {
            endAllActiveDrags()
            return if (event.hasShiftDown()) controller.redo() else controller.undo()
        }
        if (ctrlDown && key == InputConstants.KEY_Y) {
            endAllActiveDrags()
            return controller.redo()
        }
        if (key == InputConstants.KEY_G) {
            controller.showGrid = !controller.showGrid
            return true
        }
        if (key == InputConstants.KEY_H || key == InputConstants.KEY_DELETE) {
            endAllActiveDrags()
            val sel = controller.selectedAnchorKey ?: return false
            controller.hideWidget(sel)
            return true
        }
        if (key == InputConstants.KEY_R) {
            endAllActiveDrags()
            val sel = controller.selectedAnchorKey ?: return false
            val reg = controller.widgets().firstOrNull { it.widget.anchorKey == sel } ?: return false
            if (!controller.anchorFor(reg, width, height).visible) return false
            controller.resetPosition(sel)
            return true
        }
        val step = if (event.hasShiftDown()) 5 else 1
        return when (key) {
            InputConstants.KEY_LEFT -> { endAllActiveDrags(); controller.nudgeSelected(-step, 0, width, height) }
            InputConstants.KEY_RIGHT -> { endAllActiveDrags(); controller.nudgeSelected(step, 0, width, height) }
            InputConstants.KEY_UP -> { endAllActiveDrags(); controller.nudgeSelected(0, -step, width, height) }
            InputConstants.KEY_DOWN -> { endAllActiveDrags(); controller.nudgeSelected(0, step, width, height) }
            else -> super.keyPressed(event)
        }
    }
}
