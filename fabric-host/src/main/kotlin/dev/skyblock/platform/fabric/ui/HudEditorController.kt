package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.runtime.RegisteredHudWidget
import dev.skyblock.platform.sdk.HudAnchor
import kotlin.math.abs

data class SnapGuideLine(
    val vertical: Boolean,
    val position: Int,
    val accent: Boolean,
)

data class HudContextMenuState(
    val anchorKey: String,
    val featureId: String,
    val moduleId: String,
    val displayName: String,
    val sharedCanonical: Boolean,
    val menuX: Int,
    val menuY: Int,
)

/**
 * Pure-logic controller for `03-hud-editor-overlay.svg`.
 * Handles widget selection, dragging, magnetic edge/center snapping, right-click context menu,
 * inline scale adjustment, hide/reset, and shared canonical anchor updates.
 */
class HudEditorController(
    private val runtime: PlatformRuntime,
) {
    var snapEnabled: Boolean = true
    var selectedAnchorKey: String? = null
    var draggingAnchorKey: String? = null
    var contextMenu: HudContextMenuState? = null
    val activeSnapLines: MutableList<SnapGuideLine> = mutableListOf()

    private var dragOffsetX: Double = 0.0
    private var dragOffsetY: Double = 0.0

    fun widgets(): List<RegisteredHudWidget> = runtime.registeredHudWidgets()

    fun hiddenCount(): Int = widgets().count { w ->
        val a = anchorFor(w)
        !a.visible
    }

    fun anchorFor(reg: RegisteredHudWidget): HudAnchor =
        runtime.hudAnchor(reg.widget.anchorKey) ?: HudAnchor(
            anchorKey = reg.widget.anchorKey,
            x = reg.widget.defaultX,
            y = reg.widget.defaultY,
            scale = 1.0,
            visible = true,
            sharedCanonical = reg.widget.sharedCanonical,
        )

    fun hitTest(mouseX: Double, mouseY: Double): RegisteredHudWidget? {
        return widgets().reversed().firstOrNull { reg ->
            val a = anchorFor(reg)
            if (!a.visible) return@firstOrNull false
            val w = reg.widget.baseWidth * a.scale
            val h = reg.widget.baseHeight * a.scale
            mouseX >= a.x && mouseX <= a.x + w && mouseY >= a.y && mouseY <= a.y + h
        }
    }

    fun beginDrag(mouseX: Double, mouseY: Double): Boolean {
        contextMenu = null
        val hit = hitTest(mouseX, mouseY) ?: run {
            selectedAnchorKey = null
            return false
        }
        val anchor = anchorFor(hit)
        selectedAnchorKey = anchor.anchorKey
        draggingAnchorKey = anchor.anchorKey
        dragOffsetX = mouseX - anchor.x
        dragOffsetY = mouseY - anchor.y
        return true
    }

    fun dragTo(mouseX: Double, mouseY: Double, viewportWidth: Int, viewportHeight: Int) {
        val key = draggingAnchorKey ?: return
        val reg = widgets().firstOrNull { it.widget.anchorKey == key } ?: return
        val current = anchorFor(reg)
        var targetX = mouseX - dragOffsetX
        var targetY = mouseY - dragOffsetY
        val w = reg.widget.baseWidth * current.scale
        val h = reg.widget.baseHeight * current.scale

        activeSnapLines.clear()
        if (snapEnabled) {
            val snapThreshold = 6.0
            val margin = 18.0
            val centerX = viewportWidth / 2.0
            val centerY = viewportHeight / 2.0

            // Horizontal snap targets: left margin, right margin, center
            when {
                abs(targetX - margin) <= snapThreshold -> {
                    targetX = margin
                    activeSnapLines.add(SnapGuideLine(vertical = true, position = margin.toInt(), accent = true))
                }
                abs((targetX + w) - (viewportWidth - margin)) <= snapThreshold -> {
                    targetX = viewportWidth - margin - w
                    activeSnapLines.add(SnapGuideLine(vertical = true, position = (viewportWidth - margin).toInt(), accent = true))
                }
                abs((targetX + w / 2.0) - centerX) <= snapThreshold -> {
                    targetX = centerX - w / 2.0
                    activeSnapLines.add(SnapGuideLine(vertical = true, position = centerX.toInt(), accent = false))
                }
            }

            // Vertical snap targets: top margin, bottom margin, center
            when {
                abs(targetY - margin) <= snapThreshold -> {
                    targetY = margin
                    activeSnapLines.add(SnapGuideLine(vertical = false, position = margin.toInt(), accent = true))
                }
                abs((targetY + h) - (viewportHeight - margin)) <= snapThreshold -> {
                    targetY = viewportHeight - margin - h
                    activeSnapLines.add(SnapGuideLine(vertical = false, position = (viewportHeight - margin).toInt(), accent = true))
                }
                abs((targetY + h / 2.0) - centerY) <= snapThreshold -> {
                    targetY = centerY - h / 2.0
                    activeSnapLines.add(SnapGuideLine(vertical = false, position = centerY.toInt(), accent = false))
                }
            }
        }

        val updated = current.copy(x = targetX, y = targetY)
            .clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
    }

    fun endDrag() {
        draggingAnchorKey = null
        activeSnapLines.clear()
    }

    fun openContextMenuAt(mouseX: Double, mouseY: Double): HudContextMenuState? {
        val hit = hitTest(mouseX, mouseY) ?: run {
            contextMenu = null
            return null
        }
        val anchor = anchorFor(hit)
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

    fun setScale(anchorKey: String, newScale: Double) {
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey } ?: return
        val cur = anchorFor(reg)
        runtime.updateHudAnchor(cur.copy(scale = newScale.coerceIn(0.5, 3.0)))
    }

    fun hideWidget(anchorKey: String) {
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey } ?: return
        val cur = anchorFor(reg)
        runtime.updateHudAnchor(cur.copy(visible = false))
        contextMenu = null
    }

    fun showAllHidden() {
        for (reg in widgets()) {
            val cur = anchorFor(reg)
            if (!cur.visible) {
                runtime.updateHudAnchor(cur.copy(visible = true))
            }
        }
    }

    fun resetPosition(anchorKey: String) {
        runtime.resetHudAnchor(anchorKey)
        contextMenu = null
    }
}
