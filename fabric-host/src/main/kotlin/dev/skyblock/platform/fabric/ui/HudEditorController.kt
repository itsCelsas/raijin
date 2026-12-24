package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.runtime.RegisteredHudWidget
import dev.skyblock.platform.sdk.HudAnchor
import kotlin.math.abs

data class SnapGuideLine(
    val vertical: Boolean,
    val position: Int,
    val accent: Boolean,
    val label: String? = null,
)

enum class ResizeCorner {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
}

data class HudContextMenuState(
    val anchorKey: String,
    val featureId: String,
    val moduleId: String,
    val displayName: String,
    val sharedCanonical: Boolean,
    val menuX: Int,
    val menuY: Int,
    var providerPickerOpen: Boolean = false,
)

data class HudProviderChoice(
    val moduleId: String,
    val displayName: String,
    val version: String,
    val active: Boolean,
)

data class HudBottomBarLayout(
    val barRect: UiRect,
    val snapRect: UiRect,
    val gridRect: UiRect,
    val hiddenRect: UiRect,
    val profileRect: UiRect,
    val undoRect: UiRect?,
    val hintRect: UiRect?,
    val doneRect: UiRect,
)

data class HudContextMenuLayout(
    val menuRect: UiRect,
    val scaleSliderRect: UiRect,
    val providerRowRect: UiRect,
    val settingsRowRect: UiRect,
    val resetRowRect: UiRect,
    val hideRowRect: UiRect,
    val providerSubmenuRect: UiRect?,
)

/**
 * Pure-logic controller for `03-hud-editor-overlay.svg`.
 * Handles widget selection, dragging, corner handle resizing, magnetic snapping,
 * right-click context menu with live provider switching, and viewport-clamped HUD layouts.
 */
class HudEditorController(
    private val runtime: PlatformRuntime,
) {
    var snapEnabled: Boolean = true
    var showGrid: Boolean = false
    var hiddenDrawerOpen: Boolean = false
    var selectedAnchorKey: String? = null
    var draggingAnchorKey: String? = null
    var resizingAnchorKey: String? = null
    var resizingCorner: ResizeCorner? = null
    var contextMenu: HudContextMenuState? = null
    val activeSnapLines: MutableList<SnapGuideLine> = mutableListOf()

    private val undoStack = ArrayDeque<HudAnchor>()
    private val redoStack = ArrayDeque<HudAnchor>()
    private var dragSnapshotBefore: HudAnchor? = null
    private var resizeSnapshotBefore: HudAnchor? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private var dragOffsetX: Double = 0.0
    private var dragOffsetY: Double = 0.0
    private var resizeFixedX: Double = 0.0
    private var resizeFixedY: Double = 0.0

    fun widgets(): List<RegisteredHudWidget> = runtime.registeredHudWidgets()

    fun hiddenWidgets(): List<RegisteredHudWidget> = widgets().filter { !anchorFor(it).visible }

    fun hiddenCount(): Int = hiddenWidgets().size

    private fun pushUndoSnapshot(before: HudAnchor) {
        val current = runtime.hudAnchor(before.anchorKey)
        if (current == before) return
        undoStack.addLast(before)
        while (undoStack.size > 40) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(): Boolean {
        val prev = undoStack.removeLastOrNull() ?: return false
        val current = runtime.hudAnchor(prev.anchorKey)
        if (current != null) redoStack.addLast(current)
        runtime.updateHudAnchor(prev)
        selectedAnchorKey = prev.anchorKey
        return true
    }

    fun redo(): Boolean {
        val next = redoStack.removeLastOrNull() ?: return false
        val current = runtime.hudAnchor(next.anchorKey)
        if (current != null) undoStack.addLast(current)
        runtime.updateHudAnchor(next)
        selectedAnchorKey = next.anchorKey
        return true
    }

    fun anchorFor(
        reg: RegisteredHudWidget,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
    ): HudAnchor {
        val raw = runtime.hudAnchor(reg.widget.anchorKey) ?: HudAnchor(
            anchorKey = reg.widget.anchorKey,
            x = reg.widget.defaultX,
            y = reg.widget.defaultY,
            scale = 1.0,
            visible = true,
            sharedCanonical = reg.widget.sharedCanonical,
        )
        return if (viewportWidth > 0 && viewportHeight > 0) {
            raw.clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        } else {
            raw
        }
    }

    fun widgetRect(reg: RegisteredHudWidget, viewportWidth: Int = 0, viewportHeight: Int = 0): UiRect {
        val a = anchorFor(reg, viewportWidth, viewportHeight)
        return UiRect(
            x = a.x.toInt(),
            y = a.y.toInt(),
            w = (reg.widget.baseWidth * a.scale).toInt().coerceAtLeast(16),
            h = (reg.widget.baseHeight * a.scale).toInt().coerceAtLeast(12),
        )
    }

    fun computeBottomBarLayout(viewportWidth: Int, viewportHeight: Int): HudBottomBarLayout {
        val compact = viewportWidth <= 720 || viewportHeight <= 400
        val bh = if (compact) 28 else 32
        val bottomMargin = if (compact) 8 else 16
        val showHint = viewportWidth >= 560
        val bw = (if (showHint) 490 else 380).coerceAtMost((viewportWidth - 16).coerceAtLeast(260))
        val bx = (viewportWidth - bw) / 2
        val by = (viewportHeight - bh - bottomMargin).coerceAtLeast(8)
        val barRect = UiRect(bx, by, bw, bh)

        val emblemPad = 24
        val doneW = if (compact) 52 else 62
        val snapW = if (compact) 42 else 48
        val gridW = if (compact) 38 else 42
        val hiddenW = if (compact) 70 else 78
        val profileW = if (compact) 46 else 52
        val undoW = if (compact) 38 else 42

        val snapRect = UiRect(bx + emblemPad, by + 2, snapW, bh - 4)
        val gridRect = UiRect(snapRect.right + 1, by + 2, gridW, bh - 4)
        val hiddenRect = UiRect(gridRect.right + 1, by + 2, hiddenW, bh - 4)
        val profileRect = UiRect(hiddenRect.right + 1, by + 2, profileW, bh - 4)
        val doneRect = UiRect(bx + bw - doneW - 5, by + 4, doneW, bh - 8)
        val undoRect = if (profileRect.right + undoW + 6 < doneRect.x) {
            UiRect(profileRect.right + 1, by + 2, undoW, bh - 4)
        } else {
            null
        }
        val afterControls = undoRect?.right ?: profileRect.right
        val hintW = doneRect.x - afterControls - 8
        val hintRect = if (showHint && hintW >= 68) {
            UiRect(afterControls + 4, by + 2, hintW, bh - 4)
        } else {
            null
        }
        return HudBottomBarLayout(barRect, snapRect, gridRect, hiddenRect, profileRect, undoRect, hintRect, doneRect)
    }

    fun computeHiddenDrawerRect(viewportWidth: Int, viewportHeight: Int): UiRect? {
        if (!hiddenDrawerOpen) return null
        val bar = computeBottomBarLayout(viewportWidth, viewportHeight)
        val items = hiddenWidgets()
        val w = 186.coerceAtMost((viewportWidth - 16).coerceAtLeast(150))
        val rowH = 20
        val h = (26 + items.size.coerceAtLeast(1) * rowH + 26).coerceAtMost((bar.barRect.y - 16).coerceAtLeast(64))
        val x = bar.hiddenRect.x.coerceIn(8, (viewportWidth - w - 8).coerceAtLeast(8))
        val y = (bar.barRect.y - h - 6).coerceAtLeast(8)
        return UiRect(x, y, w, h)
    }

    fun computeContextMenuLayout(
        menu: HudContextMenuState,
        viewportWidth: Int,
        viewportHeight: Int,
    ): HudContextMenuLayout {
        val bar = computeBottomBarLayout(viewportWidth, viewportHeight)
        val mw = 184.coerceAtMost((viewportWidth - 16).coerceAtLeast(156))
        val mh = 148
        val maxY = (bar.barRect.y - mh - 6).coerceAtLeast(8)
        val mx = menu.menuX.coerceIn(8, (viewportWidth - mw - 8).coerceAtLeast(8))
        val my = menu.menuY.coerceIn(8, maxY)
        val menuRect = UiRect(mx, my, mw, mh)

        val scaleSliderRect = UiRect(mx + 8, my + 36, mw - 16, 22)
        val providerRowRect = UiRect(mx + 4, my + 64, mw - 8, 22)
        val settingsRowRect = UiRect(mx + 4, my + 88, mw - 8, 22)
        val resetRowRect = UiRect(mx + 4, my + 114, mw - 60, 24)
        val hideRowRect = UiRect(mx + mw - 54, my + 114, 50, 24)

        val subRect = if (menu.providerPickerOpen) {
            val options = providerOptionsForContextMenu(menu)
            val subW = 168.coerceAtMost((viewportWidth - 16).coerceAtLeast(130))
            val subH = (12 + options.size.coerceAtLeast(1) * 24).coerceAtMost(bar.barRect.y - 16)
            val rightX = mx + mw + 6
            val subX = if (rightX + subW <= viewportWidth - 8) rightX else (mx - subW - 6).coerceAtLeast(8)
            val subY = providerRowRect.y.coerceIn(8, (bar.barRect.y - subH - 6).coerceAtLeast(8))
            UiRect(subX, subY, subW, subH)
        } else {
            null
        }

        return HudContextMenuLayout(
            menuRect = menuRect,
            scaleSliderRect = scaleSliderRect,
            providerRowRect = providerRowRect,
            settingsRowRect = settingsRowRect,
            resetRowRect = resetRowRect,
            hideRowRect = hideRowRect,
            providerSubmenuRect = subRect,
        )
    }

    fun providerOptionsForContextMenu(menu: HudContextMenuState): List<HudProviderChoice> {
        val activeMod = runtime.activeProviderForSlot(menu.featureId)
        val installed = runtime.installedProvidersForSlot(menu.featureId)
        if (installed.isEmpty()) {
            val currentMod = runtime.getModule(menu.moduleId) ?: return emptyList()
            return listOf(
                HudProviderChoice(
                    moduleId = currentMod.manifest.id,
                    displayName = currentMod.manifest.name,
                    version = "v${currentMod.manifest.version}",
                    active = true,
                )
            )
        }
        return installed.map { mod ->
            HudProviderChoice(
                moduleId = mod.manifest.id,
                displayName = mod.manifest.name,
                version = "v${mod.manifest.version}",
                active = mod.manifest.id == activeMod,
            )
        }
    }

    fun switchContextMenuProvider(targetModuleId: String): Boolean {
        val menu = contextMenu ?: return false
        val switched = runtime.switchCanonicalProvider(menu.featureId, targetModuleId)
        if (switched) {
            contextMenu = menu.copy(moduleId = targetModuleId, providerPickerOpen = false)
        }
        return switched
    }

    fun hitTest(
        mouseX: Double,
        mouseY: Double,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
    ): RegisteredHudWidget? {
        return widgets().reversed().firstOrNull { reg ->
            val a = anchorFor(reg, viewportWidth, viewportHeight)
            if (!a.visible) return@firstOrNull false
            val w = reg.widget.baseWidth * a.scale
            val h = reg.widget.baseHeight * a.scale
            mouseX >= a.x && mouseX <= a.x + w && mouseY >= a.y && mouseY <= a.y + h
        }
    }

    fun hitTestResizeHandle(
        mouseX: Double,
        mouseY: Double,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
    ): Pair<RegisteredHudWidget, ResizeCorner>? {
        val selKey = selectedAnchorKey ?: return null
        val reg = widgets().firstOrNull { it.widget.anchorKey == selKey } ?: return null
        val a = anchorFor(reg, viewportWidth, viewportHeight)
        if (!a.visible) return null
        val x = a.x
        val y = a.y
        val w = reg.widget.baseWidth * a.scale
        val h = reg.widget.baseHeight * a.scale
        val r = 6.0

        return when {
            abs(mouseX - x) <= r && abs(mouseY - y) <= r -> reg to ResizeCorner.TOP_LEFT
            abs(mouseX - (x + w)) <= r && abs(mouseY - y) <= r -> reg to ResizeCorner.TOP_RIGHT
            abs(mouseX - x) <= r && abs(mouseY - (y + h)) <= r -> reg to ResizeCorner.BOTTOM_LEFT
            abs(mouseX - (x + w)) <= r && abs(mouseY - (y + h)) <= r -> reg to ResizeCorner.BOTTOM_RIGHT
            else -> null
        }
    }

    fun beginResize(
        mouseX: Double,
        mouseY: Double,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
    ): Boolean {
        val (reg, corner) = hitTestResizeHandle(mouseX, mouseY, viewportWidth, viewportHeight) ?: return false
        contextMenu = null
        hiddenDrawerOpen = false
        val a = anchorFor(reg, viewportWidth, viewportHeight)
        resizeSnapshotBefore = a
        val w = reg.widget.baseWidth * a.scale
        val h = reg.widget.baseHeight * a.scale
        resizingAnchorKey = a.anchorKey
        resizingCorner = corner
        resizeFixedX = when (corner) {
            ResizeCorner.TOP_LEFT, ResizeCorner.BOTTOM_LEFT -> a.x + w
            ResizeCorner.TOP_RIGHT, ResizeCorner.BOTTOM_RIGHT -> a.x
        }
        resizeFixedY = when (corner) {
            ResizeCorner.TOP_LEFT, ResizeCorner.TOP_RIGHT -> a.y + h
            ResizeCorner.BOTTOM_LEFT, ResizeCorner.BOTTOM_RIGHT -> a.y
        }
        return true
    }

    fun resizeTo(mouseX: Double, mouseY: Double, viewportWidth: Int, viewportHeight: Int) {
        val key = resizingAnchorKey ?: return
        val corner = resizingCorner ?: return
        val reg = widgets().firstOrNull { it.widget.anchorKey == key } ?: return
        val current = anchorFor(reg, viewportWidth, viewportHeight)
        val baseW = reg.widget.baseWidth.coerceAtLeast(1).toDouble()
        val baseH = reg.widget.baseHeight.coerceAtLeast(1).toDouble()

        val rawW = when (corner) {
            ResizeCorner.TOP_RIGHT, ResizeCorner.BOTTOM_RIGHT -> mouseX - resizeFixedX
            ResizeCorner.TOP_LEFT, ResizeCorner.BOTTOM_LEFT -> resizeFixedX - mouseX
        }
        val rawH = when (corner) {
            ResizeCorner.BOTTOM_LEFT, ResizeCorner.BOTTOM_RIGHT -> mouseY - resizeFixedY
            ResizeCorner.TOP_LEFT, ResizeCorner.TOP_RIGHT -> resizeFixedY - mouseY
        }

        val scaleFromW = rawW / baseW
        val scaleFromH = rawH / baseH
        val targetScale = ((scaleFromW + scaleFromH) / 2.0).coerceIn(0.5, 3.0)
        val newW = baseW * targetScale
        val newH = baseH * targetScale

        val newX = when (corner) {
            ResizeCorner.TOP_LEFT, ResizeCorner.BOTTOM_LEFT -> resizeFixedX - newW
            ResizeCorner.TOP_RIGHT, ResizeCorner.BOTTOM_RIGHT -> resizeFixedX
        }
        val newY = when (corner) {
            ResizeCorner.TOP_LEFT, ResizeCorner.TOP_RIGHT -> resizeFixedY - newH
            ResizeCorner.BOTTOM_LEFT, ResizeCorner.BOTTOM_RIGHT -> resizeFixedY
        }

        val updated = current.copy(x = newX, y = newY, scale = targetScale)
            .clamped(viewportWidth, viewportHeight, baseW, baseH)
        runtime.updateHudAnchor(updated)
    }

    fun endResize() {
        resizeSnapshotBefore?.let { pushUndoSnapshot(it) }
        resizeSnapshotBefore = null
        resizingAnchorKey = null
        resizingCorner = null
    }

    fun beginDrag(
        mouseX: Double,
        mouseY: Double,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
    ): Boolean {
        contextMenu = null
        hiddenDrawerOpen = false
        val hit = hitTest(mouseX, mouseY, viewportWidth, viewportHeight) ?: run {
            selectedAnchorKey = null
            return false
        }
        val anchor = anchorFor(hit, viewportWidth, viewportHeight)
        dragSnapshotBefore = anchor
        selectedAnchorKey = anchor.anchorKey
        draggingAnchorKey = anchor.anchorKey
        dragOffsetX = mouseX - anchor.x
        dragOffsetY = mouseY - anchor.y
        return true
    }

    fun dragTo(mouseX: Double, mouseY: Double, viewportWidth: Int, viewportHeight: Int) {
        val key = draggingAnchorKey ?: return
        val reg = widgets().firstOrNull { it.widget.anchorKey == key } ?: return
        val current = anchorFor(reg, viewportWidth, viewportHeight)
        var targetX = mouseX - dragOffsetX
        var targetY = mouseY - dragOffsetY
        val w = reg.widget.baseWidth * current.scale
        val h = reg.widget.baseHeight * current.scale

        activeSnapLines.clear()
        if (snapEnabled) {
            val snapThreshold = 6.0
            val margin = if (viewportWidth <= 720) 10.0 else 18.0
            val centerX = viewportWidth / 2.0
            val centerY = viewportHeight / 2.0

            var snappedX = false
            var snappedY = false

            when {
                abs(targetX - margin) <= snapThreshold -> {
                    targetX = margin
                    activeSnapLines.add(SnapGuideLine(vertical = true, position = margin.toInt(), accent = true, label = "${margin.toInt()}px"))
                    snappedX = true
                }
                abs((targetX + w) - (viewportWidth - margin)) <= snapThreshold -> {
                    targetX = viewportWidth - margin - w
                    activeSnapLines.add(SnapGuideLine(vertical = true, position = (viewportWidth - margin).toInt(), accent = true, label = "${margin.toInt()}px"))
                    snappedX = true
                }
                abs((targetX + w / 2.0) - centerX) <= snapThreshold -> {
                    targetX = centerX - w / 2.0
                    activeSnapLines.add(SnapGuideLine(vertical = true, position = centerX.toInt(), accent = false, label = "Center X"))
                    snappedX = true
                }
            }

            when {
                abs(targetY - margin) <= snapThreshold -> {
                    targetY = margin
                    activeSnapLines.add(SnapGuideLine(vertical = false, position = margin.toInt(), accent = true, label = "${margin.toInt()}px"))
                    snappedY = true
                }
                abs((targetY + h) - (viewportHeight - margin)) <= snapThreshold -> {
                    targetY = viewportHeight - margin - h
                    activeSnapLines.add(SnapGuideLine(vertical = false, position = (viewportHeight - margin).toInt(), accent = true, label = "${margin.toInt()}px"))
                    snappedY = true
                }
                abs((targetY + h / 2.0) - centerY) <= snapThreshold -> {
                    targetY = centerY - h / 2.0
                    activeSnapLines.add(SnapGuideLine(vertical = false, position = centerY.toInt(), accent = false, label = "Center Y"))
                    snappedY = true
                }
            }

            // Widget-to-widget magnetic edge and center snapping
            if (!snappedX || !snappedY) {
                for (other in widgets()) {
                    if (other.widget.anchorKey == key) continue
                    val oa = anchorFor(other, viewportWidth, viewportHeight)
                    if (!oa.visible) continue
                    val ow = other.widget.baseWidth * oa.scale
                    val oh = other.widget.baseHeight * oa.scale
                    val oRight = oa.x + ow
                    val oBottom = oa.y + oh
                    val oCenterX = oa.x + ow / 2.0
                    val oCenterY = oa.y + oh / 2.0

                    if (!snappedX) {
                        when {
                            abs(targetX - oa.x) <= snapThreshold -> {
                                targetX = oa.x
                                activeSnapLines.add(SnapGuideLine(vertical = true, position = oa.x.toInt(), accent = true, label = "Align L"))
                                snappedX = true
                            }
                            abs((targetX + w) - oRight) <= snapThreshold -> {
                                targetX = oRight - w
                                activeSnapLines.add(SnapGuideLine(vertical = true, position = oRight.toInt(), accent = true, label = "Align R"))
                                snappedX = true
                            }
                            abs((targetX + w / 2.0) - oCenterX) <= snapThreshold -> {
                                targetX = oCenterX - w / 2.0
                                activeSnapLines.add(SnapGuideLine(vertical = true, position = oCenterX.toInt(), accent = false, label = "Align C"))
                                snappedX = true
                            }
                        }
                    }

                    if (!snappedY) {
                        when {
                            abs(targetY - oa.y) <= snapThreshold -> {
                                targetY = oa.y
                                activeSnapLines.add(SnapGuideLine(vertical = false, position = oa.y.toInt(), accent = true, label = "Align T"))
                                snappedY = true
                            }
                            abs((targetY + h) - oBottom) <= snapThreshold -> {
                                targetY = oBottom - h
                                activeSnapLines.add(SnapGuideLine(vertical = false, position = oBottom.toInt(), accent = true, label = "Align B"))
                                snappedY = true
                            }
                            abs((targetY + h / 2.0) - oCenterY) <= snapThreshold -> {
                                targetY = oCenterY - h / 2.0
                                activeSnapLines.add(SnapGuideLine(vertical = false, position = oCenterY.toInt(), accent = false, label = "Align C"))
                                snappedY = true
                            }
                        }
                    }
                    if (snappedX && snappedY) break
                }
            }
        }

        val updated = current.copy(x = targetX, y = targetY)
            .clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
    }

    fun endDrag() {
        dragSnapshotBefore?.let { pushUndoSnapshot(it) }
        dragSnapshotBefore = null
        draggingAnchorKey = null
        activeSnapLines.clear()
    }

    fun scaleByScroll(mouseX: Double, mouseY: Double, deltaY: Double, viewportWidth: Int, viewportHeight: Int): Boolean {
        val target = hitTest(mouseX, mouseY, viewportWidth, viewportHeight)
            ?: selectedAnchorKey?.let { key -> widgets().firstOrNull { it.widget.anchorKey == key } }
            ?: return false
        val cur = anchorFor(target, viewportWidth, viewportHeight)
        val step = if (deltaY > 0.0) 0.05 else -0.05
        val nextScale = (Math.round((cur.scale + step) * 20.0) / 20.0).coerceIn(0.5, 3.0)
        if (abs(nextScale - cur.scale) < 0.001) return false
        selectedAnchorKey = cur.anchorKey
        val updated = cur.copy(scale = nextScale)
            .clamped(viewportWidth, viewportHeight, target.widget.baseWidth.toDouble(), target.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
        pushUndoSnapshot(cur)
        return true
    }

    fun nudgeSelected(dx: Int, dy: Int, viewportWidth: Int, viewportHeight: Int): Boolean {
        val key = selectedAnchorKey ?: return false
        val reg = widgets().firstOrNull { it.widget.anchorKey == key } ?: return false
        val cur = anchorFor(reg, viewportWidth, viewportHeight)
        val updated = cur.copy(x = cur.x + dx, y = cur.y + dy)
            .clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
        pushUndoSnapshot(cur)
        return true
    }

    fun openContextMenuAt(
        mouseX: Double,
        mouseY: Double,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
    ): HudContextMenuState? {
        val hit = hitTest(mouseX, mouseY, viewportWidth, viewportHeight) ?: run {
            contextMenu = null
            return null
        }
        val anchor = anchorFor(hit, viewportWidth, viewportHeight)
        selectedAnchorKey = anchor.anchorKey
        val menu = HudContextMenuState(
            anchorKey = anchor.anchorKey,
            featureId = hit.key.featureId,
            moduleId = hit.key.moduleId,
            displayName = hit.widget.displayName,
            sharedCanonical = anchor.sharedCanonical,
            menuX = mouseX.toInt() + 8,
            menuY = mouseY.toInt(),
        )
        contextMenu = menu
        return menu
    }

    fun setScale(anchorKey: String, newScale: Double, viewportWidth: Int = 0, viewportHeight: Int = 0) {
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey } ?: return
        val cur = anchorFor(reg, viewportWidth, viewportHeight)
        val next = cur.copy(scale = newScale.coerceIn(0.5, 3.0))
        val finalAnchor = if (viewportWidth > 0 && viewportHeight > 0) {
            next.clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        } else {
            next
        }
        runtime.updateHudAnchor(finalAnchor)
    }

    fun hideWidget(anchorKey: String) {
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey } ?: return
        val cur = anchorFor(reg)
        runtime.updateHudAnchor(cur.copy(visible = false))
        pushUndoSnapshot(cur)
        contextMenu = null
    }

    fun showWidget(anchorKey: String) {
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey } ?: return
        val cur = anchorFor(reg)
        runtime.updateHudAnchor(cur.copy(visible = true))
        pushUndoSnapshot(cur)
        selectedAnchorKey = anchorKey
        if (hiddenCount() == 0) hiddenDrawerOpen = false
    }

    fun showAllHidden() {
        for (reg in widgets()) {
            val cur = anchorFor(reg)
            if (!cur.visible) {
                runtime.updateHudAnchor(cur.copy(visible = true))
            }
        }
        hiddenDrawerOpen = false
    }

    fun resetPosition(anchorKey: String) {
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey }
        val before = reg?.let { anchorFor(it) }
        runtime.resetHudAnchor(anchorKey)
        before?.let { pushUndoSnapshot(it) }
        contextMenu = null
    }

    fun cycleProfile() {
        val list = runtime.availableProfiles()
        if (list.isEmpty()) return
        val idx = list.indexOf(runtime.activeProfileName)
        val next = list[(idx + 1) % list.size]
        contextMenu = null
        draggingAnchorKey = null
        resizingAnchorKey = null
        resizingCorner = null
        activeSnapLines.clear()
        runtime.switchProfile(next)
    }
}
