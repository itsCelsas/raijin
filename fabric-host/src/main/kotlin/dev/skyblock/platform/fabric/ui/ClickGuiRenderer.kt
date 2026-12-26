package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.RegistryRelease
import kotlin.math.roundToInt

/**
 * Modular coordinator for Strata's 2040 Command Center ClickGUI.
 * Delegates all pane rendering to focused sub-renderers:
 * - [ClickGuiSidebarRenderer]
 * - [ClickGuiFeatureGridRenderer]
 * - [ClickGuiInspectorRenderer]
 * - [ClickGuiWorkspacePanesRenderer]
 * - [ClickGuiOverlaysRenderer]
 */
class ClickGuiRenderer(
    private val controller: ClickGuiController,
    private val modulesController: ModulesOverlayController,
    private val modalController: SecurityModalController,
    private val runningMcVersion: String = "26.3",
    private val onOpenHudEditor: () -> Unit = {},
    private val onInstallRelease: (RegistryRelease, String?) -> Unit = { _, _ -> },
    private val onPlaySound: (String) -> Unit = {},
    private val onToggleDevOverlay: (Boolean) -> Unit = {},
    private val onCopyText: (String) -> Unit = {},
    private val devController: DevOverlayController? = null,
) {
    internal data class ClickRegion(
        val rect: UiRect,
        val layer: UiClickLayer,
        val onLeft: () -> Unit,
        val onRight: (() -> Unit)? = null,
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
        modulesController = modulesController,
        modalController = modalController,
        devController = devController,
        runningMcVersion = runningMcVersion,
        onOpenHudEditor = onOpenHudEditor,
        onInstallRelease = onInstallRelease,
        onPlaySound = onPlaySound,
        onToggleDevOverlay = onToggleDevOverlay,
        onCopyText = onCopyText,
        clickRegions = clickRegions,
        scrollZones = scrollZones,
        searchFocusedProvider = { searchFocused },
        setSearchFocused = { searchFocused = it },
    )

    fun computeShellRect(viewportWidth: Int, viewportHeight: Int): UiRect =
        ClickGuiLayoutMath.computeShellRect(viewportWidth, viewportHeight)

    private fun currentActiveLayer(): UiClickLayer {
        if (controller.commandPaletteOpen || modalController.activeModal != null) return UiClickLayer.SECURITY_MODAL
        if (controller.capturingKeybind != null) return UiClickLayer.KEYBIND_MODAL
        return controller.activeInputLayer(modalActive = false)
    }

    private fun isPopoverLayer(layer: UiClickLayer): Boolean =
        layer == UiClickLayer.COLOR_PICKER ||
            layer == UiClickLayer.DROPDOWN_POPOVER ||
            layer == UiClickLayer.PROVIDER_POPOVER ||
            layer == UiClickLayer.PROFILE_POPOVER

    fun render(canvas: UiCanvas, viewportWidth: Int, viewportHeight: Int, mouseX: Int, mouseY: Int) {
        clickRegions.clear()
        scrollZones.clear()
        frameCtx.cachedCategoryRows.clear()
        frameCtx.pendingTooltip = null
        frameCtx.canvas = canvas
        frameCtx.viewportWidth = viewportWidth
        frameCtx.viewportHeight = viewportHeight
        frameCtx.mouseX = mouseX
        frameCtx.mouseY = mouseY
        frameCtx.activeLayer = currentActiveLayer()
        controller.layoutForViewport(viewportWidth, viewportHeight)

        val cfg = controller.runtime.currentConfig()
        val pal = StrataPalette.from(controller.runtime.currentTokens(), cfg.panelOpacity, cfg.surfaceTintIntensity)
        frameCtx.palette = pal

        // 1. Real Vulkan/OpenGL backdrop blur + translucent scrim tuned to panelOpacity
        canvas.blurBackdrop()
        canvas.fillGradient(0, 0, viewportWidth, viewportHeight, pal.scrimTop, pal.scrimBottom)

        // 2. Unified Glass Command Center Shell (seamless contiguous rail + divider + content pane)
        val shell = computeShellRect(viewportWidth, viewportHeight)
        val railW = ClickGuiLayoutMath.railWidthFor(shell.w)
        val railRect = UiRect(shell.x, shell.y, railW, shell.h)
        val contentRect = UiRect(shell.x + railW + 1, shell.y, (shell.w - railW - 1).coerceAtLeast(120), shell.h)
        frameCtx.shellRect = shell
        frameCtx.railRect = railRect
        frameCtx.contentRect = contentRect

        UiDrawPrimitives.drawSoftShadow(
            canvas,
            shell.x.toFloat(),
            shell.y.toFloat(),
            shell.w.toFloat(),
            shell.h.toFloat(),
            12f,
            offsetY = 8f,
            spread = 16f,
            maxAlpha = 0x84,
        )
        // Left navigation rail (rounded left corners only — zero scissor split seam!)
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            railRect.x.toFloat(),
            railRect.y.toFloat(),
            railRect.w.toFloat(),
            railRect.h.toFloat(),
            11f,
            pal.railBg,
            roundTop = true,
            roundBottom = true,
            roundLeft = true,
            roundRight = false,
        )
        // Contiguous 1px vertical divider between rail and content pane
        canvas.fillRect(shell.x + railW, shell.y + 1, 1, shell.h - 2, pal.borderSubtle)
        // Right main content surface (rounded right corners only)
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            contentRect.x.toFloat(),
            contentRect.y.toFloat(),
            contentRect.w.toFloat(),
            contentRect.h.toFloat(),
            11f,
            pal.shellBg,
            roundTop = true,
            roundBottom = true,
            roundLeft = false,
            roundRight = true,
        )
        // Analytical SDF-clipped top-edge specular glass sheen (zero corner overhang or hard cutoff)
        canvas.fillRoundedTopSheen(
            shell.x.toFloat(),
            shell.y.toFloat(),
            shell.w.toFloat(),
            26f,
            11f,
            0x18FFFFFF,
            roundTop = true,
            roundLeft = true,
            roundRight = true,
        )
        UiDrawPrimitives.strokeRoundedRect(
            canvas,
            shell.x.toFloat(),
            shell.y.toFloat(),
            shell.w.toFloat(),
            shell.h.toFloat(),
            11f,
            pal.borderStrong,
            1f,
        )

        // 3. Sidebar Navigation Rail (always accessible when no modal/popover blocks it)
        ClickGuiSidebarRenderer.render(frameCtx, canvas)

        // 4. Active Main Content Pane
        val inspected = controller.expandedFeatureKey
        when {
            controller.modulesOverlayOpen -> ClickGuiWorkspacePanesRenderer.renderModules(frameCtx, canvas)
            controller.devConsoleOpen -> ClickGuiWorkspacePanesRenderer.renderDevProfiler(frameCtx, canvas)
            controller.themeViewOpen -> ClickGuiWorkspacePanesRenderer.renderThemeStudio(frameCtx, canvas)
            controller.keybindsViewOpen -> ClickGuiWorkspacePanesRenderer.renderKeybinds(frameCtx, canvas)
            inspected != null -> ClickGuiInspectorRenderer.render(frameCtx, canvas, inspected.first, inspected.second)
            else -> ClickGuiFeatureGridRenderer.render(frameCtx, canvas)
        }

        // 5. Elevated Popovers, Command Palette, Modals & Toast Queue
        ClickGuiOverlaysRenderer.renderAllOverlays(frameCtx, canvas)

        // 6. Floating Smart Tooltip (drawn topmost so nothing ever clips it)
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
            )
        }
    }

    fun handleMouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        val activeLayer = currentActiveLayer()

        // Find topmost hit region in the active layer (reverse order = topmost painted element first)
        val hit = clickRegions.asReversed().firstOrNull { region ->
            region.layer == activeLayer && region.rect.contains(mouseX, mouseY)
        }

        // Clicking outside an active popover dismisses it cleanly
        if (hit == null && isPopoverLayer(activeLayer)) {
            val edit = controller.activeTextEdit
            if (edit != null) {
                if (edit.isNewProfileDraft || edit.isProfileRenameDraft || edit.isProfileImportDraft) {
                    controller.cancelTextEdit()
                } else {
                    controller.commitTextEdit()
                }
            }
            controller.closePopovers()
            return true
        }

        // Manage focus & active inline text edit cleanly BEFORE firing callbacks
        if (controller.activeTextEdit != null) {
            val keep = button == 0 && hit?.keepsActiveTextEdit == true
            val cancelOnRight = button == 1 && (hit?.cancelsActiveTextEditOnRight == true || hit?.onRight != null)
            if (cancelOnRight) {
                // Cancel WITHOUT spurious intermediate commit before right-click reset!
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

        // Clear search focus if clicking elsewhere
        if (hit == null || !hit.keepsActiveTextEdit) {
            if (activeLayer == UiClickLayer.COLUMNS) {
                // Keep search focus only when clicking inside the search box itself (which sets it back to true in onLeft)
                searchFocused = false
                controller.inspectorSearchFocused = false
                controller.keybindsSearchFocused = false
            }
            if (activeLayer == UiClickLayer.MODULES_OVERLAY) {
                modulesController.searchFocused = false
            }
        }

        if (hit == null) return false
        return when (button) {
            0 -> {
                hit.onLeft()
                true
            }
            1 -> {
                val r = hit.onRight ?: return false
                r()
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
        val activeLayer = currentActiveLayer()
        val zone = scrollZones.asReversed().firstOrNull { it.layer == activeLayer && it.rect.contains(mouseX, mouseY) }
        return zone?.onScroll?.invoke(deltaY) ?: false
    }
}
