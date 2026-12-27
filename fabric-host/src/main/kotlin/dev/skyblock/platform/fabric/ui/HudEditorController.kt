package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.runtime.HudFontMode
import dev.skyblock.platform.runtime.HudSurfaceMode
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.runtime.RegisteredHudWidget
import dev.skyblock.platform.runtime.ResolvedHudSurfaceMode
import dev.skyblock.platform.sdk.HudAnchor
import kotlin.math.abs
import kotlin.math.roundToInt

data class SnapGuideLine(
    val vertical: Boolean,
    val position: Int,
    val accent: Boolean,
    val label: String? = null,
)

data class DistanceCallout(
    val x1: Int,
    val y1: Int,
    val x2: Int,
    val y2: Int,
    val pixels: Int,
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
    val resetAllRect: UiRect?,
    val flipRect: UiRect?,
    val hintRect: UiRect?,
    val doneRect: UiRect,
    val atTop: Boolean = false,
    val redoRect: UiRect? = null,
    val helpRect: UiRect? = null,
    val showBrandLabel: Boolean = true,
)

data class HudSelectedInspectorLayout(
    val anchorKey: String,
    val moduleId: String,
    val featureId: String,
    val displayName: String,
    val pillRect: UiRect,
    val centerHRect: UiRect,
    val centerVRect: UiRect,
    val settingsRect: UiRect,
)

data class HudContextMenuLayout(
    val menuRect: UiRect,
    val scaleSliderRect: UiRect,
    val centerHRowRect: UiRect,
    val centerVRowRect: UiRect,
    val fontRowRect: UiRect,
    val surfaceRowRect: UiRect,
    val providerRowRect: UiRect?,
    val settingsRowRect: UiRect,
    val resetRowRect: UiRect,
    val hideRowRect: UiRect,
    val providerSubmenuRect: UiRect?,
)

/**
 * Pure-logic controller for Raijin's 2040 Spatial HUD Studio.
 * Handles magnetic edge/center/widget/grid snapping, 9-point relative viewport anchoring,
 * Figma-style distance callouts, coalesced undo/redo, selected widget alignment bar,
 * right-click context menu with live provider switching, and responsive zero-collision toolbar layout.
 */
class HudEditorController(
    private val runtime: PlatformRuntime,
) {
    var snapEnabled: Boolean = runtime.getUiPreference("hud.snapEnabled")?.toBooleanStrictOrNull() ?: true
        set(value) {
            field = value
            runtime.setUiPreference("hud.snapEnabled", value.toString())
        }
    var showGrid: Boolean = runtime.getUiPreference("hud.showGrid")?.toBooleanStrictOrNull() ?: false
        set(value) {
            field = value
            runtime.setUiPreference("hud.showGrid", value.toString())
        }
    var toolbarAtTop: Boolean = runtime.getUiPreference("hud.toolbarAtTop")?.toBooleanStrictOrNull() ?: false
        set(value) {
            field = value
            runtime.setUiPreference("hud.toolbarAtTop", value.toString())
        }
    var hiddenDrawerOpen: Boolean = false
    var shortcutsHelpOpen: Boolean = false
    var selectedAnchorKey: String? = null
    var draggingAnchorKey: String? = null
    var resizingAnchorKey: String? = null
    var resizingCorner: ResizeCorner? = null
    var contextMenu: HudContextMenuState? = null
    val activeSnapLines: MutableList<SnapGuideLine> = mutableListOf()
    val activeDistanceCallouts: MutableList<DistanceCallout> = mutableListOf()

    private data class HudUndoEntry(
        val anchor: HudAnchor,
        val relAnchor: String?,
        val fontMode: HudFontMode,
        val surfaceMode: HudSurfaceMode,
    )

    private val undoStack = ArrayDeque<List<HudUndoEntry>>()
    private val redoStack = ArrayDeque<List<HudUndoEntry>>()
    private var undoProfileName: String = runtime.activeProfileName
    private var dragSnapshotBefore: HudUndoEntry? = null
    private var resizeSnapshotBefore: HudUndoEntry? = null
    private var contextScaleSnapshotBefore: HudUndoEntry? = null
    private var autoFlippedToTop: Boolean = false
    private var manualBottomOverride: Boolean = false
    private var lastCoalesceKind: String? = null
    private var lastCoalesceKey: String? = null
    private var lastCoalesceTimeMs: Long = 0L

    var pendingResetConfirmUntilMs: Long = 0L
    var hiddenDrawerScrollOffset: Int = 0
    var hiddenDrawerMaxScroll: Int = 0

    private fun clearCoalesce() {
        lastCoalesceKind = null
        lastCoalesceKey = null
        lastCoalesceTimeMs = 0L
    }

    private fun ensureUndoProfileMatches() {
        val current = runtime.activeProfileName
        if (current != undoProfileName) {
            undoProfileName = current
            undoStack.clear()
            redoStack.clear()
            clearCoalesce()
            contextMenu = null
            shortcutsHelpOpen = false
            draggingAnchorKey = null
            resizingAnchorKey = null
            resizingCorner = null
            activeSnapLines.clear()
            activeDistanceCallouts.clear()
            clearResetConfirm()
        }
    }

    val canUndo: Boolean
        get() {
            ensureUndoProfileMatches()
            return undoStack.isNotEmpty()
        }

    val canRedo: Boolean
        get() {
            ensureUndoProfileMatches()
            return redoStack.isNotEmpty()
        }

    fun isResetConfirmArmed(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (pendingResetConfirmUntilMs > 0L && nowMs > pendingResetConfirmUntilMs) {
            pendingResetConfirmUntilMs = 0L
        }
        return pendingResetConfirmUntilMs > nowMs
    }

    fun armResetConfirm(nowMs: Long = System.currentTimeMillis()) {
        pendingResetConfirmUntilMs = nowMs + 4000L
    }

    fun clearResetConfirm() {
        pendingResetConfirmUntilMs = 0L
    }

    fun scrollHiddenDrawer(deltaSteps: Double): Boolean {
        if (hiddenDrawerMaxScroll <= 0) return false
        val stepPx = (-deltaSteps * 20.0).toInt()
        val before = hiddenDrawerScrollOffset
        hiddenDrawerScrollOffset = (hiddenDrawerScrollOffset + stepPx).coerceIn(0, hiddenDrawerMaxScroll)
        return hiddenDrawerScrollOffset != before
    }

    private var dragOffsetX: Double = 0.0
    private var dragOffsetY: Double = 0.0
    private var resizeFixedX: Double = 0.0
    private var resizeFixedY: Double = 0.0

    fun widgets(): List<RegisteredHudWidget> = runtime.registeredHudWidgets()

    fun hiddenWidgets(): List<RegisteredHudWidget> = widgets().filter { !anchorFor(it).visible }

    fun hiddenCount(): Int = hiddenWidgets().size

    private fun captureUndoEntry(anchor: HudAnchor): HudUndoEntry =
        HudUndoEntry(
            anchor = anchor,
            relAnchor = runtime.getUiPreference(relPrefKey(anchor.anchorKey)),
            fontMode = runtime.hudFontMode(anchor.anchorKey),
            surfaceMode = runtime.hudSurfaceMode(anchor.anchorKey),
        )

    private fun restoreRelativeAnchor(anchorKey: String, encoded: String?) {
        if (encoded == null) {
            clearRelativeAnchor(anchorKey)
        } else {
            runtime.setUiPreference(relPrefKey(anchorKey), encoded)
        }
    }

    private fun pushUndoSnapshot(before: HudUndoEntry, coalesceKind: String? = null, nowMs: Long = System.currentTimeMillis()) {
        val current = runtime.hudAnchor(before.anchor.anchorKey)
        val currentRel = runtime.getUiPreference(relPrefKey(before.anchor.anchorKey))
        val currentFont = runtime.hudFontMode(before.anchor.anchorKey)
        val currentSurface = runtime.hudSurfaceMode(before.anchor.anchorKey)
        if (current == before.anchor &&
            currentRel == before.relAnchor &&
            currentFont == before.fontMode &&
            currentSurface == before.surfaceMode
        ) return
        ensureUndoProfileMatches()
        if (coalesceKind != null &&
            lastCoalesceKind == coalesceKind &&
            lastCoalesceKey == before.anchor.anchorKey &&
            (nowMs - lastCoalesceTimeMs) <= 600L &&
            undoStack.isNotEmpty()
        ) {
            lastCoalesceTimeMs = nowMs
            redoStack.clear()
            return
        }
        pushUndoBatch(listOf(before))
        if (coalesceKind != null) {
            lastCoalesceKind = coalesceKind
            lastCoalesceKey = before.anchor.anchorKey
            lastCoalesceTimeMs = nowMs
        } else {
            clearCoalesce()
        }
    }

    private fun pushUndoBatch(beforeBatch: List<HudUndoEntry>) {
        ensureUndoProfileMatches()
        if (beforeBatch.isEmpty()) return
        undoStack.addLast(beforeBatch)
        while (undoStack.size > 40) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(): Boolean {
        ensureUndoProfileMatches()
        clearCoalesce()
        val batch = undoStack.removeLastOrNull() ?: return false
        val redoBatch = batch.mapNotNull { prev ->
            runtime.hudAnchor(prev.anchor.anchorKey)?.let { captureUndoEntry(it) }
        }
        if (redoBatch.isNotEmpty()) redoStack.addLast(redoBatch)
        for (prev in batch) {
            runtime.updateHudAnchor(prev.anchor)
            restoreRelativeAnchor(prev.anchor.anchorKey, prev.relAnchor)
            runtime.setHudFontMode(prev.anchor.anchorKey, prev.fontMode)
            runtime.setHudSurfaceMode(prev.anchor.anchorKey, prev.surfaceMode)
        }
        selectedAnchorKey = batch.firstOrNull { it.anchor.visible }?.anchor?.anchorKey
        return true
    }

    fun redo(): Boolean {
        ensureUndoProfileMatches()
        clearCoalesce()
        val batch = redoStack.removeLastOrNull() ?: return false
        val undoBatch = batch.mapNotNull { next ->
            runtime.hudAnchor(next.anchor.anchorKey)?.let { captureUndoEntry(it) }
        }
        if (undoBatch.isNotEmpty()) undoStack.addLast(undoBatch)
        for (next in batch) {
            runtime.updateHudAnchor(next.anchor)
            restoreRelativeAnchor(next.anchor.anchorKey, next.relAnchor)
            runtime.setHudFontMode(next.anchor.anchorKey, next.fontMode)
            runtime.setHudSurfaceMode(next.anchor.anchorKey, next.surfaceMode)
        }
        selectedAnchorKey = batch.firstOrNull { it.anchor.visible }?.anchor?.anchorKey
        return true
    }

    // -------------------------------------------------------------------------
    // 9-Point Relative Edge Anchoring (survives 720p/1080p/1440p & GUI Scale changes)
    // -------------------------------------------------------------------------

    private fun relPrefKey(anchorKey: String): String = runtime.relativeHudAnchorPrefKey(anchorKey)

    private fun saveRelativeAnchor(reg: RegisteredHudWidget, anchor: HudAnchor, vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0) return
        val clampedScale = anchor.scale.coerceIn(0.5, 3.0)
        val w = reg.widget.baseWidth * clampedScale
        val h = reg.widget.baseHeight * clampedScale
        val cx = anchor.x + w / 2.0
        val cy = anchor.y + h / 2.0

        val modeX: String
        val valX: Double
        when {
            abs(cx - vw / 2.0) <= vw * 0.08 -> {
                modeX = "C"
                valX = cx - vw / 2.0
            }
            cx > vw * 0.62 -> {
                modeX = "R"
                valX = vw - (anchor.x + w)
            }
            else -> {
                modeX = "L"
                valX = anchor.x
            }
        }
        val modeY: String
        val valY: Double
        when {
            abs(cy - vh / 2.0) <= vh * 0.08 -> {
                modeY = "M"
                valY = cy - vh / 2.0
            }
            cy > vh * 0.62 -> {
                modeY = "B"
                valY = vh - (anchor.y + h)
            }
            else -> {
                modeY = "T"
                valY = anchor.y
            }
        }
        val encoded = "$modeX:$modeY:${valX.roundToInt()}:${valY.roundToInt()}:$vw:$vh"
        runtime.setUiPreference(relPrefKey(anchor.anchorKey), encoded)
    }

    private fun clearRelativeAnchor(anchorKey: String) {
        runtime.removeUiPreference(relPrefKey(anchorKey))
    }

    fun anchorFor(
        reg: RegisteredHudWidget,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
    ): HudAnchor = runtime.resolveEffectiveHudAnchor(reg, viewportWidth, viewportHeight)

    fun widgetRect(reg: RegisteredHudWidget, viewportWidth: Int = 0, viewportHeight: Int = 0): UiRect {
        val a = anchorFor(reg, viewportWidth, viewportHeight)
        return UiRect(
            x = a.x.roundToInt(),
            y = a.y.roundToInt(),
            w = (reg.widget.baseWidth * a.scale).roundToInt().coerceAtLeast(16),
            h = (reg.widget.baseHeight * a.scale).roundToInt().coerceAtLeast(12),
        )
    }

    fun isToolbarAtTop(): Boolean = toolbarAtTop || (autoFlippedToTop && !manualBottomOverride)

    fun toggleToolbarPosition() {
        if (isToolbarAtTop()) {
            toolbarAtTop = false
            autoFlippedToTop = false
            manualBottomOverride = true
        } else {
            toolbarAtTop = true
            manualBottomOverride = false
        }
    }

    /**
     * Sleek, compact floating Studio dock with grouped icon toggles, compact profile chip,
     * ghost history/utility buttons, and a clear cobalt Done CTA.
     * Clears the vanilla hotbar when docked at bottom on normal viewports and guarantees
     * zero collisions down to `285x160`.
     */
    fun computeBottomBarLayout(viewportWidth: Int, viewportHeight: Int): HudBottomBarLayout {
        val ultraNarrow = viewportWidth < 360
        val compact = viewportWidth <= 720 || viewportHeight <= 400
        val bh = if (ultraNarrow) 26 else if (compact) 30 else 32
        val edgeMargin = if (ultraNarrow) 5 else if (compact) 8 else 12
        val atTop = isToolbarAtTop()

        val showBrand = viewportWidth >= 780
        val emblemPad = when {
            showBrand -> 84
            ultraNarrow -> 22
            else -> 26
        }
        val segGap = 2
        val gap = if (ultraNarrow) 2 else 3
        val groupGap = if (ultraNarrow) 5 else 10

        val iconW = if (ultraNarrow) 18 else 22
        val snapW = iconW
        val gridW = iconW
        val hiddenW = if (ultraNarrow) 28 else 34
        val doneW = if (ultraNarrow) 38 else if (compact) 46 else 52
        val undoW = iconW
        val redoW = iconW
        val resetW = if (isResetConfirmArmed()) (if (ultraNarrow) 42 else 52) else iconW
        val helpW = if (ultraNarrow) 18 else 20
        val flipW = iconW

        val maxBarW = (viewportWidth - edgeMargin * 2).coerceAtLeast(220.coerceAtMost(viewportWidth - 4))
        val idealProfileW = if (ultraNarrow) 46 else if (compact) 62 else 74
        val idealFullW = emblemPad + snapW + segGap + gridW + groupGap + hiddenW + gap + idealProfileW +
            groupGap + undoW + gap + redoW + gap + resetW + gap + helpW + gap + flipW + groupGap + doneW + 6
        val bw = idealFullW.coerceAtMost(maxBarW)
        val bx = ((viewportWidth - bw) / 2).coerceAtLeast(2)
        // Dock cleanly above the 22px vanilla hotbar on normal screens so it never obscures the hotbar
        val bottomClearance = if (viewportHeight >= 300) 26 else edgeMargin
        var by = if (atTop) edgeMargin else (viewportHeight - bh - bottomClearance).coerceAtLeast(4)

        if (atTop) {
            val maxOverlapBottom = widgets().mapNotNull { reg ->
                val a = anchorFor(reg, viewportWidth, viewportHeight)
                if (!a.visible) return@mapNotNull null
                val wr = widgetRect(reg, viewportWidth, viewportHeight)
                val horizOverlap = bx < wr.right && (bx + bw) > wr.x
                val vertOverlap = by < wr.bottom && (by + bh) > wr.y
                if (horizOverlap && vertOverlap && wr.bottom < viewportHeight / 3) wr.bottom else null
            }.maxOrNull()
            if (maxOverlapBottom != null) {
                by = (maxOverlapBottom + 6).coerceAtMost((viewportHeight - bh - edgeMargin).coerceAtLeast(4))
            }
        }
        val barRect = UiRect(bx, by, bw, bh)

        val btnH = (bh - 8).coerceAtLeast(16)
        val btnY = by + (bh - btnH) / 2
        val doneRect = UiRect(barRect.right - doneW - 6, btnY, doneW, btnH)
        val rightLimit = doneRect.x - groupGap

        var cx = bx + emblemPad
        val coreIdeal = snapW + segGap + gridW + groupGap + hiddenW + gap + idealProfileW
        val coreBudget = (rightLimit - cx).coerceAtLeast(80)
        val shrink = if (coreIdeal > coreBudget) coreBudget.toDouble() / coreIdeal.toDouble() else 1.0

        val aSnapW = (snapW * shrink).roundToInt().coerceAtLeast(16)
        val aGridW = (gridW * shrink).roundToInt().coerceAtLeast(16)
        val aHiddenW = (hiddenW * shrink).roundToInt().coerceAtLeast(22)
        val aProfileW = (rightLimit - (cx + aSnapW + segGap + aGridW + groupGap + aHiddenW + gap))
            .coerceIn(22, idealProfileW)

        val snapRect = UiRect(cx, btnY, aSnapW, btnH); cx = snapRect.right + segGap
        val gridRect = UiRect(cx, btnY, aGridW, btnH); cx = gridRect.right + groupGap
        val hiddenRect = UiRect(cx, btnY, aHiddenW, btnH); cx = hiddenRect.right + gap
        val profileRect = UiRect(cx, btnY, aProfileW, btnH); cx = profileRect.right + groupGap

        val undoRect = if (cx + undoW <= rightLimit) {
            UiRect(cx, btnY, undoW, btnH).also { cx = it.right + gap }
        } else null
        val redoRect = if (cx + redoW <= rightLimit) {
            UiRect(cx, btnY, redoW, btnH).also { cx = it.right + gap }
        } else null
        val resetAllRect = if (cx + resetW <= rightLimit) {
            UiRect(cx, btnY, resetW, btnH).also { cx = it.right + gap }
        } else null
        val helpRect = if (cx + helpW <= rightLimit) {
            UiRect(cx, btnY, helpW, btnH).also { cx = it.right + gap }
        } else null
        val flipRect = if (cx + flipW <= rightLimit) {
            UiRect(cx, btnY, flipW, btnH)
        } else null

        return HudBottomBarLayout(
            barRect = barRect,
            snapRect = snapRect,
            gridRect = gridRect,
            hiddenRect = hiddenRect,
            profileRect = profileRect,
            undoRect = undoRect,
            resetAllRect = resetAllRect,
            flipRect = flipRect,
            hintRect = null,
            doneRect = doneRect,
            atTop = atTop,
            redoRect = redoRect,
            helpRect = helpRect,
            showBrandLabel = showBrand,
        )
    }

    /**
     * Floating Selected Widget Inspector Pill (coordinate/scale readout + Center H / Center V / Settings actions).
     */
    fun computeSelectedInspectorPill(viewportWidth: Int, viewportHeight: Int): HudSelectedInspectorLayout? {
        if (contextMenu != null || hiddenDrawerOpen || shortcutsHelpOpen) return null
        val selKey = selectedAnchorKey ?: return null
        val reg = widgets().firstOrNull { it.widget.anchorKey == selKey } ?: return null
        val anchor = anchorFor(reg, viewportWidth, viewportHeight)
        if (!anchor.visible) return null
        val rect = widgetRect(reg, viewportWidth, viewportHeight)
        val bar = computeBottomBarLayout(viewportWidth, viewportHeight)

        val btnW = 18
        val btnH = 16
        val btnGap = 3
        val actionsW = btnW * 3 + btnGap * 2 + 8
        val textW = 148
        val pillW = (textW + actionsW).coerceAtMost((viewportWidth - 12).coerceAtLeast(140))
        val pillH = 22

        val px = rect.x.coerceIn(6, (viewportWidth - pillW - 6).coerceAtLeast(6))
        val aboveY = rect.y - pillH - 6
        val belowY = rect.bottom + 6
        val barTopMin = if (bar.atTop) bar.barRect.bottom + 4 else 6
        val barBotMax = if (bar.atTop) viewportHeight - pillH - 6 else bar.barRect.y - pillH - 6
        val py = when {
            aboveY >= barTopMin && aboveY <= barBotMax -> aboveY
            belowY >= barTopMin && belowY <= barBotMax -> belowY
            else -> aboveY.coerceIn(6, (viewportHeight - pillH - 6).coerceAtLeast(6))
        }
        val pillRect = UiRect(px, py, pillW, pillH)
        val by = py + (pillH - btnH) / 2
        val settingsRect = UiRect(pillRect.right - 4 - btnW, by, btnW, btnH)
        val centerVRect = UiRect(settingsRect.x - btnGap - btnW, by, btnW, btnH)
        val centerHRect = UiRect(centerVRect.x - btnGap - btnW, by, btnW, btnH)

        return HudSelectedInspectorLayout(
            anchorKey = anchor.anchorKey,
            moduleId = reg.key.moduleId,
            featureId = reg.key.featureId,
            displayName = reg.widget.displayName,
            pillRect = pillRect,
            centerHRect = centerHRect,
            centerVRect = centerVRect,
            settingsRect = settingsRect,
        )
    }

    fun computeShortcutsHelpRect(viewportWidth: Int, viewportHeight: Int): UiRect? {
        if (!shortcutsHelpOpen) return null
        val bar = computeBottomBarLayout(viewportWidth, viewportHeight)
        val w = 232.coerceAtMost((viewportWidth - 12).coerceAtLeast(160))
        val availH = if (bar.atTop) (viewportHeight - bar.barRect.bottom - 12) else (bar.barRect.y - 12)
        val h = 148.coerceAtMost(availH.coerceAtLeast(48)).coerceAtMost((viewportHeight - 12).coerceAtLeast(48))
        val anchorX = bar.helpRect?.right ?: bar.barRect.right
        val x = (anchorX - w).coerceIn(6, (viewportWidth - w - 6).coerceAtLeast(6))
        val rawY = if (bar.atTop) (bar.barRect.bottom + 6) else (bar.barRect.y - h - 6)
        val y = rawY.coerceIn(6, (viewportHeight - h - 6).coerceAtLeast(6))
        return UiRect(x, y, w, h)
    }

    fun alignSelectedCenterHorizontal(viewportWidth: Int, viewportHeight: Int): Boolean {
        val key = selectedAnchorKey ?: return false
        val reg = widgets().firstOrNull { it.widget.anchorKey == key } ?: return false
        val cur = anchorFor(reg, viewportWidth, viewportHeight)
        if (!cur.visible) return false
        val beforeEntry = captureUndoEntry(cur)
        val w = reg.widget.baseWidth * cur.scale
        val updated = cur.copy(x = (viewportWidth - w) / 2.0)
            .clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
        saveRelativeAnchor(reg, updated, viewportWidth, viewportHeight)
        pushUndoSnapshot(beforeEntry)
        return true
    }

    fun alignSelectedCenterVertical(viewportWidth: Int, viewportHeight: Int): Boolean {
        val key = selectedAnchorKey ?: return false
        val reg = widgets().firstOrNull { it.widget.anchorKey == key } ?: return false
        val cur = anchorFor(reg, viewportWidth, viewportHeight)
        if (!cur.visible) return false
        val beforeEntry = captureUndoEntry(cur)
        val h = reg.widget.baseHeight * cur.scale
        val updated = cur.copy(y = (viewportHeight - h) / 2.0)
            .clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
        saveRelativeAnchor(reg, updated, viewportWidth, viewportHeight)
        pushUndoSnapshot(beforeEntry)
        return true
    }

    fun computeHiddenDrawerRect(viewportWidth: Int, viewportHeight: Int): UiRect? {
        if (!hiddenDrawerOpen) return null
        val bar = computeBottomBarLayout(viewportWidth, viewportHeight)
        val items = hiddenWidgets()
        val w = 194.coerceAtMost((viewportWidth - 16).coerceAtLeast(150))
        val rowH = 20
        val maxAvailH = if (bar.atTop) (viewportHeight - bar.barRect.bottom - 16) else (bar.barRect.y - 16)
        val h = (26 + items.size.coerceAtLeast(1) * rowH + 26).coerceAtMost(maxAvailH.coerceAtLeast(64))
        val x = bar.hiddenRect.x.coerceIn(8, (viewportWidth - w - 8).coerceAtLeast(8))
        val y = if (bar.atTop) (bar.barRect.bottom + 6) else (bar.barRect.y - h - 6).coerceAtLeast(8)
        return UiRect(x, y, w, h)
    }

    fun computeContextMenuLayout(
        menu: HudContextMenuState,
        viewportWidth: Int,
        viewportHeight: Int,
    ): HudContextMenuLayout {
        val bar = computeBottomBarLayout(viewportWidth, viewportHeight)
        val hasMultiProviders = providerOptionsForContextMenu(menu).size > 1
        val mw = 198.coerceAtMost((viewportWidth - 16).coerceAtLeast(156))
        val mh = if (hasMultiProviders) 216 else 192
        val minY = if (bar.atTop) bar.barRect.bottom + 6 else 8
        val maxY = (if (bar.atTop) viewportHeight - mh - 8 else bar.barRect.y - mh - 6).coerceAtLeast(minY)
        val mx = menu.menuX.coerceIn(8, (viewportWidth - mw - 8).coerceAtLeast(8))
        val my = menu.menuY.coerceIn(minY, maxY)
        val menuRect = UiRect(mx, my, mw, mh)

        val scaleSliderRect = UiRect(mx + 8, my + 34, mw - 16, 22)
        val alignBtnW = (mw - 20) / 2
        val centerHRowRect = UiRect(mx + 8, my + 61, alignBtnW, 20)
        val centerVRowRect = UiRect(centerHRowRect.right + 4, my + 61, mw - 16 - alignBtnW - 4, 20)

        var rowY = my + 86
        val fontRowRect = UiRect(mx + 4, rowY, mw - 8, 20); rowY += 22
        val surfaceRowRect = UiRect(mx + 4, rowY, mw - 8, 20); rowY += 23
        val providerRowRect = if (hasMultiProviders) {
            UiRect(mx + 4, rowY, mw - 8, 22).also { rowY += 24 }
        } else null
        val settingsRowRect = UiRect(mx + 4, rowY, mw - 8, 22); rowY += 25
        val resetRowRect = UiRect(mx + 4, rowY, mw - 62, 24)
        val hideRowRect = UiRect(mx + mw - 56, rowY, 52, 24)

        val subRect = if (menu.providerPickerOpen && providerRowRect != null) {
            val options = providerOptionsForContextMenu(menu)
            val subW = 168.coerceAtMost((viewportWidth - 16).coerceAtLeast(130))
            val subH = (12 + options.size.coerceAtLeast(1) * 24).coerceAtMost((viewportHeight - 24).coerceAtLeast(40))
            val rightX = mx + mw + 6
            val subX = if (rightX + subW <= viewportWidth - 8) rightX else (mx - subW - 6).coerceAtLeast(8)
            val subY = providerRowRect.y.coerceIn(minY, (viewportHeight - subH - 8).coerceAtLeast(minY))
            UiRect(subX, subY, subW, subH)
        } else {
            null
        }

        return HudContextMenuLayout(
            menuRect = menuRect,
            scaleSliderRect = scaleSliderRect,
            centerHRowRect = centerHRowRect,
            centerVRowRect = centerVRowRect,
            fontRowRect = fontRowRect,
            surfaceRowRect = surfaceRowRect,
            providerRowRect = providerRowRect,
            settingsRowRect = settingsRowRect,
            resetRowRect = resetRowRect,
            hideRowRect = hideRowRect,
            providerSubmenuRect = subRect,
        )
    }

    fun cycleWidgetFontMode(anchorKey: String): HudFontMode {
        clearCoalesce()
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey }
        val anchor = reg?.let { anchorFor(it) } ?: runtime.hudAnchor(anchorKey)
        val before = anchor?.let { captureUndoEntry(it) }
        val next = runtime.hudFontMode(anchorKey).next()
        runtime.setHudFontMode(anchorKey, next)
        if (before != null) {
            if (runtime.hudAnchor(anchorKey) == null) runtime.updateHudAnchor(before.anchor)
            pushUndoSnapshot(before)
        }
        return next
    }

    fun cycleWidgetSurfaceMode(anchorKey: String): HudSurfaceMode {
        clearCoalesce()
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey }
        val anchor = reg?.let { anchorFor(it) } ?: runtime.hudAnchor(anchorKey)
        val before = anchor?.let { captureUndoEntry(it) }
        val next = runtime.hudSurfaceMode(anchorKey).next()
        runtime.setHudSurfaceMode(anchorKey, next)
        if (before != null) {
            if (runtime.hudAnchor(anchorKey) == null) runtime.updateHudAnchor(before.anchor)
            pushUndoSnapshot(before)
        }
        return next
    }

    fun widgetFontBadge(anchorKey: String): Pair<String, Boolean> {
        val mode = runtime.hudFontMode(anchorKey)
        if (mode != HudFontMode.GLOBAL) return mode.label to true
        val resolved = if (runtime.resolveHudUseInterFont(anchorKey)) "Inter" else "Pack"
        return "Global ($resolved)" to false
    }

    fun widgetSurfaceBadge(anchorKey: String, displayName: String): Pair<String, Boolean> {
        val mode = runtime.hudSurfaceMode(anchorKey)
        if (mode != HudSurfaceMode.GLOBAL) return mode.label to true
        val resolved = when (runtime.resolveHudSurfaceMode(anchorKey, displayName)) {
            ResolvedHudSurfaceMode.CARD -> "Card"
            ResolvedHudSurfaceMode.BORDER -> "Border"
            ResolvedHudSurfaceMode.INVISIBLE -> "None"
        }
        return "Global ($resolved)" to false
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
        shortcutsHelpOpen = false
        clearCoalesce()
        val a = anchorFor(reg, viewportWidth, viewportHeight)
        resizeSnapshotBefore = captureUndoEntry(a)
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

        val denom = (baseW * baseW + baseH * baseH).coerceAtLeast(1.0)
        val targetScale = ((rawW * baseW + rawH * baseH) / denom).coerceIn(0.5, 3.0)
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
        saveRelativeAnchor(reg, updated, viewportWidth, viewportHeight)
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
        shortcutsHelpOpen = false
        clearCoalesce()
        // Do NOT clear manualBottomOverride on an empty-canvas click — only clear when a widget is actually dragged!
        val hit = hitTest(mouseX, mouseY, viewportWidth, viewportHeight) ?: run {
            selectedAnchorKey = null
            return false
        }
        val anchor = anchorFor(hit, viewportWidth, viewportHeight)
        dragSnapshotBefore = captureUndoEntry(anchor)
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
        if (!current.visible) return
        var targetX = mouseX - dragOffsetX
        var targetY = mouseY - dragOffsetY
        val w = reg.widget.baseWidth * current.scale
        val h = reg.widget.baseHeight * current.scale
        if (targetY + h > viewportHeight - 60) {
            manualBottomOverride = false
        }

        activeSnapLines.clear()
        activeDistanceCallouts.clear()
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

            // Grid-line snapping whenever Grid overlay is visible and Snap is enabled!
            if (showGrid) {
                val step = if (viewportWidth <= 720 || viewportHeight <= 400) 24.0 else 32.0
                if (!snappedX) {
                    val nearestGx = (targetX / step).roundToInt() * step
                    if (abs(targetX - nearestGx) <= snapThreshold) {
                        targetX = nearestGx
                        activeSnapLines.add(SnapGuideLine(vertical = true, position = nearestGx.toInt(), accent = false, label = "Grid"))
                    }
                }
                if (!snappedY) {
                    val nearestGy = (targetY / step).roundToInt() * step
                    if (abs(targetY - nearestGy) <= snapThreshold) {
                        targetY = nearestGy
                        activeSnapLines.add(SnapGuideLine(vertical = false, position = nearestGy.toInt(), accent = false, label = "Grid"))
                    }
                }
            }
        }

        val updated = current.copy(x = targetX, y = targetY)
            .clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
        saveRelativeAnchor(reg, updated, viewportWidth, viewportHeight)

        // Compute Figma-style pixel-distance callouts to nearest viewport edges
        val ix = updated.x.roundToInt()
        val iy = updated.y.roundToInt()
        val iw = w.roundToInt()
        val ih = h.roundToInt()
        val midY = iy + ih / 2
        val midX = ix + iw / 2
        val distLeft = ix
        val distRight = (viewportWidth - (ix + iw)).coerceAtLeast(0)
        if (distLeft <= distRight && distLeft in 4..140) {
            activeDistanceCallouts.add(DistanceCallout(0, midY, ix, midY, distLeft))
        } else if (distRight in 4..140) {
            activeDistanceCallouts.add(DistanceCallout(ix + iw, midY, viewportWidth, midY, distRight))
        }
        val distTop = iy
        val distBottom = (viewportHeight - (iy + ih)).coerceAtLeast(0)
        if (distTop <= distBottom && distTop in 4..140) {
            activeDistanceCallouts.add(DistanceCallout(midX, 0, midX, iy, distTop))
        } else if (distBottom in 4..140) {
            activeDistanceCallouts.add(DistanceCallout(midX, iy + ih, midX, viewportHeight, distBottom))
        }

        // Auto-dodge bottom toolbar to top when dragging a widget into the bottom 60px hotbar zone
        autoFlippedToTop = !toolbarAtTop && !manualBottomOverride && (updated.y + h > viewportHeight - 60)
    }

    fun endDrag(viewportWidth: Int = 0, viewportHeight: Int = 0) {
        dragSnapshotBefore?.let { pushUndoSnapshot(it) }
        dragSnapshotBefore = null
        draggingAnchorKey = null
        activeSnapLines.clear()
        activeDistanceCallouts.clear()
        autoFlippedToTop = if (!toolbarAtTop && !manualBottomOverride && viewportHeight > 0) {
            widgets().any { reg ->
                val a = anchorFor(reg, viewportWidth, viewportHeight)
                a.visible && (a.y + reg.widget.baseHeight * a.scale > viewportHeight - 54)
            }
        } else {
            false
        }
    }

    fun beginContextScaleDrag(anchorKey: String) {
        clearCoalesce()
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey } ?: return
        contextScaleSnapshotBefore = captureUndoEntry(anchorFor(reg))
    }

    fun endContextScaleDrag() {
        contextScaleSnapshotBefore?.let { pushUndoSnapshot(it) }
        contextScaleSnapshotBefore = null
    }

    fun resetAllPositions() {
        clearCoalesce()
        val beforeBatch = mutableListOf<HudUndoEntry>()
        for (reg in widgets()) {
            beforeBatch.add(captureUndoEntry(anchorFor(reg)))
            runtime.resetHudAnchor(reg.widget.anchorKey)
            clearRelativeAnchor(reg.widget.anchorKey)
        }
        pushUndoBatch(beforeBatch)
        clearResetConfirm()
        autoFlippedToTop = false
        manualBottomOverride = false
        contextMenu = null
        shortcutsHelpOpen = false
    }

    fun scaleByScroll(
        mouseX: Double,
        mouseY: Double,
        deltaY: Double,
        viewportWidth: Int,
        viewportHeight: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val target = hitTest(mouseX, mouseY, viewportWidth, viewportHeight)
            ?: selectedAnchorKey?.let { key ->
                widgets().firstOrNull { it.widget.anchorKey == key && anchorFor(it, viewportWidth, viewportHeight).visible }
            }
            ?: return false
        val cur = anchorFor(target, viewportWidth, viewportHeight)
        if (!cur.visible) return false
        val beforeEntry = captureUndoEntry(cur)
        val step = if (deltaY > 0.0) 0.05 else -0.05
        val nextScale = (Math.round((cur.scale + step) * 20.0) / 20.0).coerceIn(0.5, 3.0)
        if (abs(nextScale - cur.scale) < 0.001) return false
        selectedAnchorKey = cur.anchorKey
        val updated = cur.copy(scale = nextScale)
            .clamped(viewportWidth, viewportHeight, target.widget.baseWidth.toDouble(), target.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
        saveRelativeAnchor(target, updated, viewportWidth, viewportHeight)
        pushUndoSnapshot(beforeEntry, coalesceKind = "scroll_scale", nowMs = nowMs)
        return true
    }

    fun nudgeSelected(
        dx: Int,
        dy: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val key = selectedAnchorKey ?: return false
        val reg = widgets().firstOrNull { it.widget.anchorKey == key } ?: return false
        val cur = anchorFor(reg, viewportWidth, viewportHeight)
        if (!cur.visible) return false
        val beforeEntry = captureUndoEntry(cur)
        val updated = cur.copy(x = cur.x + dx, y = cur.y + dy)
            .clamped(viewportWidth, viewportHeight, reg.widget.baseWidth.toDouble(), reg.widget.baseHeight.toDouble())
        runtime.updateHudAnchor(updated)
        saveRelativeAnchor(reg, updated, viewportWidth, viewportHeight)
        pushUndoSnapshot(beforeEntry, coalesceKind = "nudge", nowMs = nowMs)
        return true
    }

    fun openContextMenuAt(
        mouseX: Double,
        mouseY: Double,
        viewportWidth: Int = 0,
        viewportHeight: Int = 0,
    ): HudContextMenuState? {
        shortcutsHelpOpen = false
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
        if (viewportWidth > 0 && viewportHeight > 0) {
            saveRelativeAnchor(reg, finalAnchor, viewportWidth, viewportHeight)
        }
    }

    fun hideWidget(anchorKey: String) {
        clearCoalesce()
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey } ?: return
        val cur = anchorFor(reg)
        val beforeEntry = captureUndoEntry(cur)
        runtime.updateHudAnchor(cur.copy(visible = false))
        pushUndoSnapshot(beforeEntry)
        if (selectedAnchorKey == anchorKey) {
            selectedAnchorKey = null
        }
        contextMenu = null
    }

    fun showWidget(anchorKey: String) {
        clearCoalesce()
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey } ?: return
        val cur = anchorFor(reg)
        val beforeEntry = captureUndoEntry(cur)
        runtime.updateHudAnchor(cur.copy(visible = true))
        pushUndoSnapshot(beforeEntry)
        selectedAnchorKey = anchorKey
        if (hiddenCount() == 0) hiddenDrawerOpen = false
    }

    fun showAllHidden() {
        clearCoalesce()
        val beforeBatch = mutableListOf<HudUndoEntry>()
        for (reg in widgets()) {
            val cur = anchorFor(reg)
            if (!cur.visible) {
                beforeBatch.add(captureUndoEntry(cur))
                runtime.updateHudAnchor(cur.copy(visible = true))
            }
        }
        pushUndoBatch(beforeBatch)
        hiddenDrawerScrollOffset = 0
        hiddenDrawerOpen = false
    }

    fun resetPosition(anchorKey: String) {
        clearCoalesce()
        val reg = widgets().firstOrNull { it.widget.anchorKey == anchorKey }
        val before = reg?.let { captureUndoEntry(anchorFor(it)) }
        runtime.resetHudAnchor(anchorKey)
        clearRelativeAnchor(anchorKey)
        before?.let { pushUndoSnapshot(it) }
        contextMenu = null
    }

    fun cycleProfile() {
        val list = runtime.availableProfiles()
        if (list.isEmpty()) return
        val idx = list.indexOf(runtime.activeProfileName)
        val next = list[(idx + 1) % list.size]
        clearCoalesce()
        contextMenu = null
        shortcutsHelpOpen = false
        draggingAnchorKey = null
        resizingAnchorKey = null
        resizingCorner = null
        activeSnapLines.clear()
        activeDistanceCallouts.clear()
        undoStack.clear()
        redoStack.clear()
        clearResetConfirm()
        runtime.switchProfile(next)
        undoProfileName = runtime.activeProfileName
    }
}
