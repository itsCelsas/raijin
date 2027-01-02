package dev.skyblock.platform.fabric.ui

/**
 * Coordinator for Raijin's Unified Dropdown-Panel ClickGUI.
 *
 * Renders:
 * 1. Vulkan/OpenGL backdrop blur + translucent dark scrim
 * 2. Classic draggable, collapsible vertical Category Panels with inline feature settings dropdowns
 * 3. Floating bottom-center Raijin Command Dock (mod filters, live search, Ctrl+K, HUD, Keybinds, Theme, Reset)
 * 4. Elevated popovers, modals, Command Palette, Keybind Capture Dialog, and Toasts
 * 5. Floating smart hover tooltip
 */
class ClickGuiRenderer(
    private val controller: ClickGuiController,
    private val onPlaySound: (String) -> Unit = {},
    private val onCopyText: (String) -> Unit = {},
) {
    internal data class ClickRegion(
        val rect: UiRect,
        val layer: UiClickLayer,
        val onLeft: () -> Unit,
        val onRight: (() -> Unit)? = null,
        val onMiddle: (() -> Unit)? = null,
        val keepsActiveTextEdit: Boolean = false,
        val cancelsActiveTextEditOnRight: Boolean = false,
    )

    internal data class ScrollZone(
        val rect: UiRect,
        val layer: UiClickLayer,
        val onScroll: (Double) -> Boolean,
    )

    internal data class PendingTooltip(
        val title: String,
        val subtitle: String?,
        val bodyLines: List<String>,
        val hint: String?,
        val avoidRect: UiRect?,
    )

    internal val clickRegions = mutableListOf<ClickRegion>()
    private val scrollZones = mutableListOf<ScrollZone>()

    var searchFocused: Boolean = false

    private val frameCtx = ClickGuiFrameContext(
        controller = controller,
        onPlaySound = onPlaySound,
        onCopyText = onCopyText,
        clickRegions = clickRegions,
        scrollZones = scrollZones,
        searchFocusedProvider = { searchFocused },
        setSearchFocused = { searchFocused = it },
    )

    private fun isPopoverLayer(layer: UiClickLayer): Boolean =
        layer == UiClickLayer.COLOR_PICKER ||
            layer == UiClickLayer.DROPDOWN_POPOVER ||
            layer == UiClickLayer.COLOR_CODE_POPOVER ||
            layer == UiClickLayer.SOUND_POPOVER ||
            layer == UiClickLayer.HUD_PICKER_POPOVER

    fun render(canvas: UiCanvas, viewportWidth: Int, viewportHeight: Int, mouseX: Int, mouseY: Int) {
        UiMotionEngine.reducedMotion = controller.reducedMotion
        clickRegions.clear()
        scrollZones.clear()
        frameCtx.pendingTooltip = null
        frameCtx.viewportWidth = viewportWidth
        frameCtx.viewportHeight = viewportHeight
        frameCtx.mouseX = mouseX
        frameCtx.mouseY = mouseY
        frameCtx.activeLayer = controller.activeInputLayer()

        val cfg = controller.configStore.currentConfig()
        val pal = RaijinPalette.from(controller.configStore.currentTokens(), cfg.panelOpacity, cfg.surfaceTintIntensity)
        frameCtx.palette = pal

        // Measure the exact 3-pill dock layout first so panel height caps and dock-gap hover checks are pixel-exact
        ClickGuiDockRenderer.measureAndSync(frameCtx, canvas)

        // 1. Real backdrop blur + dark scrim
        canvas.blurBackdrop()
        canvas.fillGradient(0, 0, viewportWidth, viewportHeight, pal.scrimTop, pal.scrimBottom)

        // 2. Draggable, Collapsible Category Dropdown Panels
        val panels = controller.buildPanelViewModels(viewportWidth, viewportHeight, dockTopOverride = frameCtx.dockRect.y)
        ClickGuiPanelRenderer.renderAllPanels(frameCtx, canvas, panels)

        // 3. Floating Bottom Raijin Command Dock (drawn above panels so it's always reachable)
        ClickGuiDockRenderer.render(frameCtx, canvas)

        // 4. Elevated Popovers, Modals, Command Palette, Keybind Capture Dialog & Toasts
        ClickGuiOverlaysRenderer.renderAllOverlays(frameCtx, canvas)

        // 5. Smart Floating Tooltip (topmost)
        frameCtx.pendingTooltip?.let { tip ->
            UiDrawPrimitives.drawTooltip(
                canvas = canvas,
                title = tip.title,
                subtitle = tip.subtitle,
                bodyLines = tip.bodyLines,
                hint = tip.hint,
                mouseX = mouseX,
                mouseY = mouseY,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                accentArgb = pal.accent,
                avoidRect = tip.avoidRect,
                bottomLimitY = frameCtx.dockRect.y - 6,
            )
        }
    }

    internal fun lastHoveredPanelIdForTest(): String? = frameCtx.hoveredPanelId

    fun handleMouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        val activeLayer = controller.activeInputLayer()
        val hit = clickRegions.asReversed().firstOrNull { region ->
            region.layer == activeLayer && region.rect.contains(mouseX, mouseY)
        }

        if (hit == null && isPopoverLayer(activeLayer)) {
            if (controller.activeTextEdit != null) controller.commitTextEdit()
            if (activeLayer == UiClickLayer.COLOR_PICKER) controller.closeColorPicker()
            controller.closePopovers()
            return true
        }

        if (controller.activeTextEdit != null) {
            val keep = button == UiInputMapping.LOGICAL_LEFT && hit?.keepsActiveTextEdit == true
            val cancelOnRight = button == UiInputMapping.LOGICAL_RIGHT && (hit?.cancelsActiveTextEditOnRight == true || hit?.onRight != null)
            if (cancelOnRight) {
                controller.cancelTextEdit()
            } else if (!keep) {
                controller.commitTextEdit()
            }
        }
        controller.colorPickerPopover?.let { picker ->
            if (picker.hexFocused && (hit == null || hit.layer != UiClickLayer.COLOR_PICKER)) {
                controller.commitColorPickerHex()
            }
        }

        if (hit == null || !hit.keepsActiveTextEdit) {
            if (activeLayer == UiClickLayer.PANELS) searchFocused = false
            if (activeLayer == UiClickLayer.KEYBINDS_MODAL) controller.keybindsSearchFocused = false
        }

        if (hit == null) return false
        return when (button) {
            UiInputMapping.LOGICAL_LEFT -> {
                hit.onLeft()
                true
            }
            UiInputMapping.LOGICAL_RIGHT -> {
                val r = hit.onRight ?: return false
                r()
                true
            }
            UiInputMapping.LOGICAL_MIDDLE -> {
                val m = hit.onMiddle ?: return false
                m()
                true
            }
            else -> false
        }
    }

    fun handleMouseDragged(mouseX: Double, mouseY: Double, viewportWidth: Int, viewportHeight: Int): Boolean =
        controller.updateActiveDrag(mouseX, mouseY, viewportWidth, viewportHeight)

    fun handleMouseReleased() {
        controller.endActiveDrag()
    }

    fun handleMouseScrolled(mouseX: Double, mouseY: Double, deltaY: Double): Boolean {
        val activeLayer = controller.activeInputLayer()
        val zone = scrollZones.asReversed().firstOrNull { it.layer == activeLayer && it.rect.contains(mouseX, mouseY) }
        return zone?.onScroll?.invoke(deltaY) ?: false
    }
}
