package dev.skyblock.platform.fabric.ui

import dev.raijin.api.CanonicalCategory
import dev.raijin.api.ColorCodeOption
import dev.raijin.api.GeneralUiTintConfig
import dev.raijin.api.RaijinApi
import dev.raijin.api.SoundOption
import dev.raijin.api.UnifiedFeature
import dev.raijin.api.UnifiedKeybindValue
import dev.raijin.api.UnifiedMod
import dev.raijin.api.UnifiedSetting
import dev.skyblock.platform.fabric.hub.AdapterReport
import dev.skyblock.platform.fabric.hub.AutoArrangeDragMode
import dev.skyblock.platform.fabric.hub.RaijinHubConfigStore
import dev.skyblock.platform.fabric.hub.SavedPanelLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class KeybindFilterMode(val label: String) {
    ALL("All"),
    KEYBOARD("Keyboard"),
    MOUSE("Mouse"),
    CONFLICTS("Conflicts"),
}

data class DropdownPanelState(
    val panelId: String,
    val title: String,
    val canonicalCategory: CanonicalCategory,
    val modAccentRgb: Int?,
    var x: Int,
    var y: Int,
    var width: Int,
    var collapsed: Boolean = false,
    var userPositioned: Boolean = false,
    var scrollOffset: Int = 0,
    var maxScroll: Int = 0,
    var zIndex: Int = 0,
)

data class PanelViewModel(
    val state: DropdownPanelState,
    val features: List<UnifiedFeature>,
    val totalFeatureCount: Int,
    val enabledFeatureCount: Int,
)

data class KeybindAuditEntry(
    val modId: String,
    val modName: String,
    val modAccentRgb: Int,
    val featureId: String,
    val featureName: String,
    val settingId: String,
    val bindLabel: String,
    val isToggleBind: Boolean,
    val keyCode: Int,
    val conflictsWith: List<String>,
    val setter: (UnifiedKeybindValue) -> Unit,
    val resetter: () -> Unit,
)

data class ActiveKeybindCapture(
    val modId: String,
    val featureId: String,
    val settingId: String,
    val featureName: String,
    val bindLabel: String,
    val getter: () -> UnifiedKeybindValue,
    val setter: (UnifiedKeybindValue) -> Unit,
    val resetter: () -> Unit,
)

data class CommandPaletteEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val modBadge: String?,
    val modAccentRgb: Int?,
    val stateBadge: String?,
    val icon: UiIcon,
    val onExecute: () -> Unit,
)

data class UiToast(
    val id: Int,
    val message: String,
    val accentArgb: Int,
    val expiresAtMs: Long,
)

data class SelectorPopoverState(
    val featureQualifiedId: String,
    val setting: UnifiedSetting.Selector,
    val anchorX: Int,
    val anchorY: Int,
    val width: Int,
    var scrollOffset: Int = 0,
    var maxScroll: Int = 0,
    val anchorTopY: Int = anchorY,
    var highlightedIndex: Int = setting.getIndex().coerceIn(0, (setting.options.size - 1).coerceAtLeast(0)),
    var visibleListHeight: Int = 120,
)

data class ColorCodePopoverState(
    val featureQualifiedId: String,
    val setting: UnifiedSetting.ColorCode,
    val anchorX: Int,
    val anchorY: Int,
)

data class SoundPopoverState(
    val featureQualifiedId: String,
    val setting: UnifiedSetting.Sound,
    val anchorX: Int,
    val anchorY: Int,
    val width: Int,
    var searchQuery: String = "",
    val searchCaret: UiCaretState = UiCaretState(),
    var scrollOffset: Int = 0,
    var maxScroll: Int = 0,
    val anchorTopY: Int = anchorY,
    var highlightedIndex: Int = 0,
    var visibleListHeight: Int = 120,
)

data class HudPickerEntry(
    val modId: String,
    val label: String,
    val subtitle: String,
    val accentRgb: Int,
    val onOpen: () -> Unit,
)

data class HudPickerPopoverState(
    val anchorX: Int,
    val anchorY: Int,
    val entries: List<HudPickerEntry>,
)

data class ActiveTextEdit(
    val ownerKey: String,
    val maxLength: Int,
    var buffer: String,
    val onCommit: (String) -> Unit,
    var caretIndex: Int = buffer.length,
    var selectAll: Boolean = false,
)

sealed interface ActiveDragTarget {
    data class PanelDrag(
        val panelId: String,
        val offsetX: Int,
        val offsetY: Int,
    ) : ActiveDragTarget

    data class NumberSliderDrag(
        val setting: UnifiedSetting.NumberSlider,
        val trackX: Int,
        val trackWidth: Int,
    ) : ActiveDragTarget

    data class RangeSliderDrag(
        val setting: UnifiedSetting.RangeSlider,
        val dragEndThumb: Boolean,
        val trackX: Int,
        val trackWidth: Int,
    ) : ActiveDragTarget

    data class ThemeSurfaceSlider(val trackX: Int, val trackWidth: Int) : ActiveDragTarget
    data class ThemeOpacitySlider(val trackX: Int, val trackWidth: Int) : ActiveDragTarget
    data class ThemeScaleSlider(val trackX: Int, val trackWidth: Int) : ActiveDragTarget
    data class ColorPickerDrag(
        val channel: ColorPickerDragChannel,
        val rect: UiRect,
    ) : ActiveDragTarget
}

/**
 * Pure-Kotlin state and interaction controller for Raijin's Unified Dropdown-Panel ClickGUI.
 *
 * Follows classic Odin / NoammAddons dropdown-column ergonomics:
 * - Draggable, collapsible vertical Category Panels with persisted positions & collapse state
 * - Left-click feature toggles live; right-click (or chevron) expands inline settings dropdown
 * - Middle-click (or keybind pill) opens Raijin's Keybind Capture Dialog
 * - Floating Raijin dock with Mod Filter pills (`All`, `Odin`, `NoammAddons`, `Raijin`, ...), live search,
 *   `Ctrl+K` Command Palette, HUD Editor jump, Unified Keybinds, Theme Studio, and Reset Layout
 */
class ClickGuiController(
    val configStore: RaijinHubConfigStore,
    val api: RaijinApi = RaijinApi,
    val adapterReportsProvider: () -> List<AdapterReport> = { emptyList() },
) {
    private val panelsByFilter = HashMap<String, MutableList<DropdownPanelState>>()
    private var zCounter: Int = 1

    var activeModFilter: String
        get() = configStore.activeModFilter
        set(value) {
            configStore.activeModFilter = value
        }

    var searchQuery: String = ""
    val searchCaret: UiCaretState = UiCaretState()

    val expandedFeatures: MutableSet<String> = LinkedHashSet()
    val expandedMultiCheckboxes: MutableSet<String> = LinkedHashSet()
    val expandedListEditors: MutableSet<String> = LinkedHashSet()
    val expandedMapEditors: MutableSet<String> = LinkedHashSet()

    var activeDrag: ActiveDragTarget? = null
        private set
    var activeTextEdit: ActiveTextEdit? = null
        private set

    var selectorPopover: SelectorPopoverState? = null
    var colorPickerPopover: ColorPickerPopoverState? = null
    var colorCodePopover: ColorCodePopoverState? = null
    var soundPopover: SoundPopoverState? = null
    var hudPickerPopover: HudPickerPopoverState? = null

    var commandPaletteOpen: Boolean = false
    var commandPaletteQuery: String = ""
    val commandPaletteCaret: UiCaretState = UiCaretState()
    var commandPaletteSelectedIdx: Int = 0
    var commandPaletteScrollOffset: Int = 0

    var keybindsModalOpen: Boolean = false
    var keybindsFilter: KeybindFilterMode = KeybindFilterMode.ALL
    var keybindsSearchQuery: String = ""
    val keybindsSearchCaret: UiCaretState = UiCaretState()
    var keybindsSearchFocused: Boolean = false
    var keybindsScrollOffset: Int = 0
    var keybindsMaxScroll: Int = 0

    var themeModalOpen: Boolean = false
    var themeScrollOffset: Int = 0
    var themeMaxScroll: Int = 0

    var capturingKeybind: ActiveKeybindCapture? = null
        private set
    var pendingConflictKeyCode: Int? = null
        private set
    var pendingConflictTargets: List<String> = emptyList()
        private set

    var reducedMotion: Boolean
        get() = configStore.reducedMotion
        set(value) {
            configStore.reducedMotion = value
            UiMotionEngine.reducedMotion = value
            configStore.saveAsync()
        }

    var autoArrangePanels: Boolean
        get() = configStore.autoArrangePanels
        set(value) {
            if (configStore.autoArrangePanels == value) return
            if (!value) {
                snapshotCurrentFilterPanels()
            }
            configStore.autoArrangePanels = value
            lastViewportW = -1
            lastViewportH = -1
            configStore.saveAsync()
        }

    var autoArrangeDragMode: AutoArrangeDragMode
        get() = configStore.autoArrangeDragMode
        set(value) {
            if (configStore.autoArrangeDragMode == value) return
            configStore.autoArrangeDragMode = value
            configStore.saveAsync()
        }

    val autoScale: Boolean
        get() = configStore.autoScale

    val clickGuiScale: Double
        get() = configStore.clickGuiScale

    /**
     * Live scale preview while dragging the ClickGUI scale slider so the modal does not
     * resize underneath the cursor mid-drag; committed on mouse release.
     */
    var pendingScalePreview: Double? = null
        private set

    private val toastQueue = mutableListOf<UiToast>()
    private var toastSeq = 0
    private var lastViewportW = -1
    private var lastViewportH = -1

    init {
        UiMotionEngine.reducedMotion = configStore.reducedMotion
    }

    fun showToast(
        message: String,
        accentArgb: Int = configStore.currentTokens().accentColor,
        durationMs: Long = 3200L,
    ) {
        val now = System.currentTimeMillis()
        toastQueue.removeAll { it.expiresAtMs <= now || it.message == message }
        toastQueue.add(UiToast(++toastSeq, message, accentArgb, now + durationMs))
        while (toastQueue.size > 2) toastQueue.removeAt(0)
    }

    fun activeToasts(nowMs: Long = System.currentTimeMillis()): List<UiToast> {
        toastQueue.removeAll { it.expiresAtMs <= nowMs }
        return toastQueue.toList()
    }

    fun activeInputLayer(): UiClickLayer = when {
        commandPaletteOpen -> UiClickLayer.COMMAND_PALETTE
        capturingKeybind != null -> UiClickLayer.KEYBIND_MODAL
        colorPickerPopover != null -> UiClickLayer.COLOR_PICKER
        colorCodePopover != null -> UiClickLayer.COLOR_CODE_POPOVER
        soundPopover != null -> UiClickLayer.SOUND_POPOVER
        selectorPopover != null -> UiClickLayer.DROPDOWN_POPOVER
        hudPickerPopover != null -> UiClickLayer.HUD_PICKER_POPOVER
        keybindsModalOpen -> UiClickLayer.KEYBINDS_MODAL
        themeModalOpen -> UiClickLayer.THEME_MODAL
        else -> UiClickLayer.PANELS
    }

    fun closePopovers() {
        selectorPopover = null
        colorPickerPopover = null
        colorCodePopover = null
        soundPopover = null
        hudPickerPopover = null
    }

    fun closeAllOverlays() {
        closePopovers()
        commandPaletteOpen = false
        keybindsModalOpen = false
        themeModalOpen = false
        cancelKeybindCapture()
        cancelTextEdit()
    }

    fun selectModFilter(modId: String) {
        endActiveDrag()
        closePopovers()
        cancelTextEdit()
        searchQuery = ""
        searchCaret.syncToEnd("")
        activeModFilter = modId
        lastViewportW = -1
        lastViewportH = -1
    }

    fun cycleModFilter(delta: Int) {
        val visible = visibleMods()
        if (visible.size <= 1) return
        val current = resolvedModFilter()
        val idx = visible.indexOfFirst { it.id == current }.coerceAtLeast(0)
        val nextIdx = ((idx + delta) % visible.size + visible.size) % visible.size
        selectModFilter(visible[nextIdx].id)
    }

    fun availableMods(): List<UnifiedMod> = api.mods()

    /**
     * External / user-facing mods shown in the mod switcher (excludes built-in Raijin hub mod
     * when other mods are registered).
     */
    fun visibleMods(): List<UnifiedMod> {
        val all = availableMods()
        val nonBuiltin = all.filter { it.id != dev.skyblock.platform.fabric.hub.RaijinBuiltinMod.MOD_ID }
        return if (nonBuiltin.isNotEmpty()) nonBuiltin else all
    }

    /**
     * Ensures [activeModFilter] always resolves to a concrete registered mod (no combined "All" tab).
     */
    fun resolvedModFilter(): String {
        val visible = visibleMods()
        val current = activeModFilter
        if (current != RaijinHubConfigStore.MOD_FILTER_ALL && visible.any { it.id == current }) {
            return current
        }
        return visible.firstOrNull()?.id ?: ""
    }

    fun isShowingMultipleMods(): Boolean =
        searchQuery.isNotBlank() && visibleMods().size > 1

    fun buildPanelViewModels(
        viewportWidth: Int,
        viewportHeight: Int,
        dockTopOverride: Int? = null,
    ): List<PanelViewModel> {
        val filter = resolvedModFilter()
        val includeDev = configStore.showDevFeatures
        val q = searchQuery.trim().lowercase()
        val searching = q.isNotEmpty()

        data class RawGroup(
            val panelId: String,
            val title: String,
            val canonical: CanonicalCategory,
            val order: Int,
            val modAccentRgb: Int?,
            val allFeatures: List<UnifiedFeature>,
        )

        val groups = mutableListOf<RawGroup>()
        if (searching) {
            // Combine across all mods only while searching
            val byCanon = LinkedHashMap<CanonicalCategory, MutableList<UnifiedFeature>>()
            for (mod in visibleMods()) {
                for (cat in mod.categories()) {
                    for (feat in cat.features()) {
                        if (!includeDev && feat.isDev) continue
                        byCanon.getOrPut(feat.canonicalCategory) { mutableListOf() }.add(feat)
                    }
                }
            }
            for ((canon, feats) in byCanon.entries.sortedBy { it.key.defaultOrder }) {
                if (feats.isEmpty()) continue
                groups.add(
                    RawGroup(
                        panelId = "search:${canon.name.lowercase()}",
                        title = canon.displayName,
                        canonical = canon,
                        order = canon.defaultOrder,
                        modAccentRgb = null,
                        allFeatures = feats.sortedWith(compareBy<UnifiedFeature> { it.name.lowercase() }.thenBy { it.modName.lowercase() }),
                    )
                )
            }
        } else {
            val mod = api.getMod(filter)
            if (mod != null) {
                for (cat in mod.categories()) {
                    val feats = cat.features().filter { includeDev || !it.isDev }
                    if (feats.isEmpty()) continue
                    groups.add(
                        RawGroup(
                            panelId = "mod:${mod.id}:${cat.id}",
                            title = cat.name,
                            canonical = cat.canonicalGroup,
                            order = cat.order,
                            modAccentRgb = mod.accentRgb,
                            allFeatures = feats,
                        )
                    )
                }
            }
        }

        val stateBucket = if (searching) SEARCH_PANEL_BUCKET else filter
        val stateList = panelsByFilter.getOrPut(stateBucket) { mutableListOf() }
        val existingById = stateList.associateBy { it.panelId }
        val updatedStates = mutableListOf<DropdownPanelState>()
        val panelW = panelWidthFor(viewportWidth)

        for (group in groups) {
            val existing = existingById[group.panelId]
            val st = if (existing != null) {
                existing.width = panelW
                existing
            } else {
                val persistKey = "$filter::${group.panelId}"
                val saved = if (searching) null else configStore.panelLayouts[persistKey]
                DropdownPanelState(
                    panelId = group.panelId,
                    title = group.title,
                    canonicalCategory = group.canonical,
                    modAccentRgb = group.modAccentRgb,
                    x = saved?.x ?: 16,
                    y = saved?.y ?: 16,
                    width = panelW,
                    collapsed = saved?.collapsed ?: false,
                    userPositioned = saved?.userPositioned ?: false,
                    zIndex = ++zCounter,
                )
            }
            updatedStates.add(st)
        }
        stateList.clear()
        stateList.addAll(updatedStates)

        val groupById = groups.associateBy { it.panelId }
        val activeStates = if (searching) {
            stateList.filter { st ->
                val g = groupById[st.panelId] ?: return@filter false
                g.allFeatures.any { matchesFeatureSearch(it, q) }
            }
        } else {
            stateList
        }
        val estimatedHeights = HashMap<String, Int>(activeStates.size)
        for (st in activeStates) {
            val g = groupById[st.panelId] ?: continue
            val matched = if (q.isEmpty()) g.allFeatures else g.allFeatures.filter { matchesFeatureSearch(it, q) }
            val collapsed = st.collapsed && !searching
            val bodyH = if (collapsed) {
                0
            } else {
                matched.sumOf { feat ->
                    ClickGuiPanelRenderer.FEATURE_ROW_H +
                        if (isFeatureExpanded(feat)) ClickGuiSettingRenderer.measureExpandedHeight(this, feat) else 0
                }
            }
            estimatedHeights[st.panelId] = ClickGuiPanelRenderer.HEADER_H + bodyH
        }
        layoutPanels(
            panels = activeStates,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            forceAutoArrange = searching,
            dockTopOverride = dockTopOverride,
            estimatedHeights = estimatedHeights,
        )

        val vms = mutableListOf<PanelViewModel>()
        for (st in activeStates.sortedBy { it.zIndex }) {
            val g = groupById[st.panelId] ?: continue
            val matched = if (q.isEmpty()) {
                g.allFeatures
            } else {
                g.allFeatures.filter { matchesFeatureSearch(it, q) }
            }
            if (searching && matched.isEmpty()) continue
            vms.add(
                PanelViewModel(
                    state = st,
                    features = matched,
                    totalFeatureCount = g.allFeatures.size,
                    enabledFeatureCount = g.allFeatures.count { it.isEnabled() },
                )
            )
        }
        return vms
    }

    fun matchesFeatureSearch(feature: UnifiedFeature, queryLower: String): Boolean {
        if (queryLower.isEmpty()) return true
        if (feature.name.lowercase().contains(queryLower)) return true
        if (feature.description.lowercase().contains(queryLower)) return true
        if (feature.modName.lowercase().contains(queryLower)) return true
        if (feature.categoryName.lowercase().contains(queryLower)) return true
        val toggleKb = feature.toggleKeybind?.invoke()
        if (toggleKb != null && toggleKb.isBound) {
            val lbl = UiTextUtils.formatKeybindChipLabel(toggleKb.encodedCode).lowercase()
            if (lbl.contains(queryLower)) return true
        }
        for (s in feature.settings()) {
            if (s.name.lowercase().contains(queryLower) || s.description.lowercase().contains(queryLower)) {
                return true
            }
        }
        return false
    }

    private fun panelWidthFor(viewportWidth: Int): Int = when {
        viewportWidth < 460 -> 136
        viewportWidth < 720 -> 146
        else -> 156
    }

    private fun layoutPanels(
        panels: List<DropdownPanelState>,
        viewportWidth: Int,
        viewportHeight: Int,
        forceAutoArrange: Boolean = false,
        dockTopOverride: Int? = null,
        estimatedHeights: Map<String, Int> = emptyMap(),
    ) {
        if (panels.isEmpty()) return
        val marginX = 14
        val topY = 14
        val gapX = 10
        val gapY = 10
        val dockTop = dockTopOverride ?: ClickGuiDockRenderer.computeDockRect(viewportWidth, viewportHeight).y
        val panelW = panelWidthFor(viewportWidth)
        val availW = (viewportWidth - marginX * 2).coerceAtLeast(panelW)
        val colsPerRow = max(1, (availW + gapX) / (panelW + gapX))

        val autoActive = forceAutoArrange || autoArrangePanels
        val panelsToArrange = if (autoActive) panels else panels.filter { !it.userPositioned }
        val maxY = (dockTop - 10 - ClickGuiPanelRenderer.HEADER_H - ClickGuiPanelRenderer.FEATURE_ROW_H).coerceAtLeast(8)
        if (panelsToArrange.isNotEmpty()) {
            val cols = min(colsPerRow, panelsToArrange.size).coerceAtLeast(1)
            val rowW = cols * panelW + (cols - 1) * gapX
            val startX = ((viewportWidth - rowW) / 2).coerceAtLeast(marginX)

            if (panelsToArrange.size <= cols) {
                for ((idx, panel) in panelsToArrange.withIndex()) {
                    panel.width = panelW
                    panel.x = startX + idx * (panelW + gapX)
                    panel.y = topY
                    if (!autoActive) {
                        panel.userPositioned = true
                    }
                }
            } else {
                // Column-aligned masonry stacking: first row fills columns left-to-right,
                // wrapped panels stack cleanly into the shortest column with zero overlap.
                val colBottom = IntArray(cols) { topY }
                val maxColHeight = (dockTop - 10 - topY).coerceAtLeast(ClickGuiPanelRenderer.HEADER_H + ClickGuiPanelRenderer.FEATURE_ROW_H)
                for ((idx, panel) in panelsToArrange.withIndex()) {
                    val col = if (idx < cols) {
                        idx
                    } else {
                        var best = 0
                        for (c in 1 until cols) {
                            if (colBottom[c] < colBottom[best]) best = c
                        }
                        best
                    }
                    val py = colBottom[col].coerceIn(topY, maxY)
                    panel.width = panelW
                    panel.x = startX + col * (panelW + gapX)
                    panel.y = py
                    val estH = (estimatedHeights[panel.panelId] ?: (ClickGuiPanelRenderer.HEADER_H + ClickGuiPanelRenderer.FEATURE_ROW_H * 4))
                        .coerceIn(ClickGuiPanelRenderer.HEADER_H, maxColHeight)
                    colBottom[col] = py + estH + gapY
                    if (!autoActive) {
                        panel.userPositioned = true
                    }
                }
            }
        }

        // Clamp ALL panels (including user-positioned ones) safely inside viewport bounds
        val maxX = (viewportWidth - panelW - 8).coerceAtLeast(8)
        for (panel in panels) {
            panel.width = panelW
            panel.x = panel.x.coerceIn(8, maxX)
            panel.y = panel.y.coerceIn(8, maxY)
        }
        lastViewportW = viewportWidth
        lastViewportH = viewportHeight
    }

    private fun snapshotCurrentFilterPanels() {
        val filter = resolvedModFilter()
        val panels = panelsByFilter[filter].orEmpty()
        for (p in panels) {
            p.userPositioned = true
            persistPanelState(p)
        }
    }

    fun persistPanelState(panel: DropdownPanelState) {
        if (panel.panelId.startsWith("search:")) return
        val key = "${resolvedModFilter()}::${panel.panelId}"
        configStore.panelLayouts[key] = SavedPanelLayout(
            x = panel.x,
            y = panel.y,
            collapsed = panel.collapsed,
            userPositioned = panel.userPositioned,
        )
    }

    fun resetPanelLayout() {
        val filter = resolvedModFilter()
        val list = panelsByFilter[filter]
        if (list != null) {
            for (p in list) {
                p.userPositioned = false
                p.collapsed = false
                p.scrollOffset = 0
                configStore.panelLayouts.remove("$filter::${p.panelId}")
            }
        }
        configStore.panelLayouts.keys.removeIf { it.startsWith("$filter::") }
        lastViewportW = -1
        lastViewportH = -1
        configStore.saveAsync()
        showToast("Reset panel positions")
    }

    fun bringPanelToFront(panel: DropdownPanelState) {
        panel.zIndex = ++zCounter
    }

    fun togglePanelCollapsed(panel: DropdownPanelState) {
        panel.collapsed = !panel.collapsed
        bringPanelToFront(panel)
        persistPanelState(panel)
    }

    fun beginPanelDrag(panel: DropdownPanelState, mouseX: Double, mouseY: Double) {
        closePopovers()
        cancelTextEdit()
        bringPanelToFront(panel)
        val isSearchPanel = panel.panelId.startsWith("search:")
        if (!isSearchPanel && autoArrangePanels) {
            when (autoArrangeDragMode) {
                AutoArrangeDragMode.DISABLE_DRAGGING -> return
                AutoArrangeDragMode.TURN_OFF_AUTO_ARRANGE -> {
                    snapshotCurrentFilterPanels()
                    configStore.autoArrangePanels = false
                    configStore.saveAsync()
                }
            }
        }
        panel.userPositioned = true
        activeDrag = ActiveDragTarget.PanelDrag(
            panelId = panel.panelId,
            offsetX = (mouseX - panel.x).roundToInt(),
            offsetY = (mouseY - panel.y).roundToInt(),
        )
    }

    fun scrollPanel(panel: DropdownPanelState, deltaSteps: Double): Boolean {
        if (panel.maxScroll <= 0) return false
        val stepPx = (-deltaSteps * 20.0).roundToInt()
        val before = panel.scrollOffset
        panel.scrollOffset = (panel.scrollOffset + stepPx).coerceIn(0, panel.maxScroll)
        return panel.scrollOffset != before
    }

    fun isFeatureExpanded(feature: UnifiedFeature): Boolean =
        expandedFeatures.contains(feature.qualifiedId)

    fun toggleFeatureExpanded(feature: UnifiedFeature) {
        val key = feature.qualifiedId
        if (expandedFeatures.contains(key)) {
            expandedFeatures.remove(key)
        } else {
            expandedFeatures.add(key)
        }
    }

    fun expandAndFocusFeature(feature: UnifiedFeature) {
        closeAllOverlays()
        searchQuery = ""
        searchCaret.syncToEnd("")
        activeModFilter = feature.modId
        expandedFeatures.add(feature.qualifiedId)
        val panels = panelsByFilter[resolvedModFilter()].orEmpty()
        val matchingPanel = panels.firstOrNull {
            it.panelId.endsWith(":${feature.categoryId}") || it.canonicalCategory == feature.canonicalCategory
        }
        if (matchingPanel != null) {
            matchingPanel.collapsed = false
            bringPanelToFront(matchingPanel)
            persistPanelState(matchingPanel)
        }
    }

    // =========================================================================
    // SLIDER, RANGE SLIDER, COLOR PICKER & DRAG HANDLING
    // =========================================================================

    fun beginNumberSliderDrag(setting: UnifiedSetting.NumberSlider, trackX: Int, trackWidth: Int, mouseX: Double) {
        closePopovers()
        cancelTextEdit()
        activeDrag = ActiveDragTarget.NumberSliderDrag(setting, trackX, trackWidth)
        applyNumberSliderAt(setting, trackX, trackWidth, mouseX)
    }

    private fun applyNumberSliderAt(setting: UnifiedSetting.NumberSlider, trackX: Int, trackWidth: Int, mouseX: Double) {
        val norm = ((mouseX - trackX) / trackWidth.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
        val raw = setting.min + norm * (setting.max - setting.min)
        val step = setting.step.coerceAtLeast(1e-6)
        val snapped = (kotlin.math.round((raw - setting.min) / step) * step + setting.min).coerceIn(setting.min, setting.max)
        setting.set(snapped)
    }

    fun beginRangeSliderDrag(setting: UnifiedSetting.RangeSlider, trackX: Int, trackWidth: Int, mouseX: Double) {
        closePopovers()
        cancelTextEdit()
        val span = (setting.max - setting.min).coerceAtLeast(1e-9)
        val xStart = trackX + ((setting.getStart() - setting.min) / span) * trackWidth
        val xEnd = trackX + ((setting.getEnd() - setting.min) / span) * trackWidth
        val dragEnd = abs(mouseX - xEnd) < abs(mouseX - xStart)
        activeDrag = ActiveDragTarget.RangeSliderDrag(setting, dragEnd, trackX, trackWidth)
        applyRangeSliderAt(setting, dragEnd, trackX, trackWidth, mouseX)
    }

    private fun applyRangeSliderAt(
        setting: UnifiedSetting.RangeSlider,
        dragEndThumb: Boolean,
        trackX: Int,
        trackWidth: Int,
        mouseX: Double,
    ) {
        val norm = ((mouseX - trackX) / trackWidth.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
        val raw = setting.min + norm * (setting.max - setting.min)
        val step = setting.step.coerceAtLeast(1e-6)
        val snapped = (kotlin.math.round((raw - setting.min) / step) * step + setting.min).coerceIn(setting.min, setting.max)
        val curStart = setting.getStart()
        val curEnd = setting.getEnd()
        if (dragEndThumb) {
            setting.setRange(curStart, snapped.coerceAtLeast(curStart))
        } else {
            setting.setRange(snapped.coerceAtMost(curEnd), curEnd)
        }
    }

    fun beginThemeSurfaceSliderDrag(trackX: Int, trackWidth: Int, mouseX: Double) {
        activeDrag = ActiveDragTarget.ThemeSurfaceSlider(trackX, trackWidth)
        updateThemeSurfaceAt(trackX, trackWidth, mouseX)
    }

    private fun updateThemeSurfaceAt(trackX: Int, trackWidth: Int, mouseX: Double) {
        val norm = ((mouseX - trackX) / trackWidth.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
        configStore.updateTint(configStore.currentConfig().copy(surfaceTintIntensity = norm))
    }

    fun beginThemeOpacitySliderDrag(trackX: Int, trackWidth: Int, mouseX: Double) {
        activeDrag = ActiveDragTarget.ThemeOpacitySlider(trackX, trackWidth)
        updateThemeOpacityAt(trackX, trackWidth, mouseX)
    }

    private fun updateThemeOpacityAt(trackX: Int, trackWidth: Int, mouseX: Double) {
        val norm = ((mouseX - trackX) / trackWidth.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
        val opacity = (0.50 + norm * 0.50).coerceIn(0.50, 1.0)
        configStore.updateTint(configStore.currentConfig().copy(panelOpacity = opacity))
    }

    fun resetThemeOpacity() {
        configStore.updateTint(configStore.currentConfig().copy(panelOpacity = GeneralUiTintConfig().panelOpacity))
    }

    fun moveSelectorHighlight(delta: Int, jumpEdge: Int? = null): Boolean {
        val pop = selectorPopover ?: return false
        val size = pop.setting.options.size
        if (size <= 0) return false
        pop.highlightedIndex = when {
            jumpEdge != null && jumpEdge < 0 -> 0
            jumpEdge != null && jumpEdge > 0 -> size - 1
            else -> ((pop.highlightedIndex + delta) % size + size) % size
        }
        val rowH = 19
        val itemTop = pop.highlightedIndex * rowH
        val itemBot = itemTop + rowH
        val visH = pop.visibleListHeight.coerceAtLeast(rowH)
        if (itemTop < pop.scrollOffset) {
            pop.scrollOffset = itemTop.coerceIn(0, pop.maxScroll)
        } else if (itemBot > pop.scrollOffset + visH) {
            pop.scrollOffset = (itemBot - visH).coerceIn(0, pop.maxScroll)
        }
        return true
    }

    fun confirmHighlightedSelector(): Boolean {
        val pop = selectorPopover ?: return false
        val size = pop.setting.options.size
        if (size <= 0) return false
        val idx = pop.highlightedIndex.coerceIn(0, size - 1)
        pop.setting.setIndex(idx)
        selectorPopover = null
        return true
    }

    fun filteredSoundsFor(pop: SoundPopoverState): List<SoundOption> {
        val all = pop.setting.availableSounds()
        val q = pop.searchQuery.trim().lowercase()
        return if (q.isEmpty()) all else all.filter {
            it.displayName.lowercase().contains(q) || it.id.lowercase().contains(q)
        }
    }

    fun moveSoundHighlight(delta: Int, jumpEdge: Int? = null): Boolean {
        val pop = soundPopover ?: return false
        val filtered = filteredSoundsFor(pop)
        if (filtered.isEmpty()) return false
        pop.highlightedIndex = when {
            jumpEdge != null && jumpEdge < 0 -> 0
            jumpEdge != null && jumpEdge > 0 -> filtered.lastIndex
            else -> ((pop.highlightedIndex + delta) % filtered.size + filtered.size) % filtered.size
        }
        val rowH = 19
        val itemTop = pop.highlightedIndex * rowH
        val itemBot = itemTop + rowH
        val visH = pop.visibleListHeight.coerceAtLeast(rowH)
        if (itemTop < pop.scrollOffset) {
            pop.scrollOffset = itemTop.coerceIn(0, pop.maxScroll)
        } else if (itemBot > pop.scrollOffset + visH) {
            pop.scrollOffset = (itemBot - visH).coerceIn(0, pop.maxScroll)
        }
        return true
    }

    fun confirmHighlightedSound(onPlaySound: (String) -> Unit = {}): Boolean {
        val pop = soundPopover ?: return false
        val filtered = filteredSoundsFor(pop)
        if (filtered.isEmpty()) return false
        val opt = filtered[pop.highlightedIndex.coerceIn(0, filtered.lastIndex)]
        pop.setting.setSoundId(opt.id)
        pop.setting.playPreview?.invoke() ?: onPlaySound(opt.id)
        soundPopover = null
        return true
    }

    fun beginThemeScaleSliderDrag(trackX: Int, trackWidth: Int, mouseX: Double) {
        activeDrag = ActiveDragTarget.ThemeScaleSlider(trackX, trackWidth)
        updateThemeScaleAt(trackX, trackWidth, mouseX)
    }

    private fun updateThemeScaleAt(trackX: Int, trackWidth: Int, mouseX: Double) {
        val norm = ((mouseX - trackX) / trackWidth.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
        val raw = SCALE_MIN + norm * (SCALE_MAX - SCALE_MIN)
        val snapped = (kotlin.math.round(raw / SCALE_STEP) * SCALE_STEP).coerceIn(SCALE_MIN, SCALE_MAX)
        pendingScalePreview = snapped
    }

    fun saveCurrentColorPreset() {
        val picker = colorPickerPopover ?: return
        val argb = picker.currentArgb()
        val added = configStore.addColorPreset(argb)
        showToast(if (added) "Saved color preset" else "Updated color preset", argb)
    }

    fun removeColorPreset(argb: Int) {
        if (configStore.removeColorPreset(argb)) {
            showToast("Removed color preset")
        }
    }

    fun openColorPicker(modId: String, featureId: String, setting: UnifiedSetting.Color, anchorX: Int, anchorY: Int, flipLeftX: Int) {
        closePopovers()
        cancelTextEdit()
        colorPickerPopover = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.SettingColor(modId, featureId, setting),
            label = setting.name,
            initialArgb = setting.getArgb(),
            allowAlpha = setting.allowAlpha,
            anchorX = anchorX,
            anchorY = anchorY,
            defaultArgb = setting.defaultArgb,
        ).also { it.anchorFlipLeftX = flipLeftX }
    }

    fun openThemeAccentPicker(anchorX: Int, anchorY: Int, flipLeftX: Int? = null) {
        closePopovers()
        cancelTextEdit()
        val cur = 0xFF000000.toInt() or (configStore.currentConfig().accentRgb and 0x00FFFFFF)
        colorPickerPopover = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.ThemeAccent,
            label = "Raijin Accent Color",
            initialArgb = cur,
            allowAlpha = false,
            anchorX = anchorX,
            anchorY = anchorY,
            defaultArgb = 0xFF000000.toInt() or GeneralUiTintConfig.DEFAULT_ACCENT_RGB,
        ).also { it.anchorFlipLeftX = flipLeftX }
    }

    fun beginColorPickerDrag(channel: ColorPickerDragChannel, rect: UiRect, mouseX: Double, mouseY: Double) {
        val picker = colorPickerPopover ?: return
        picker.hexFocused = false
        picker.activeChannel = channel
        activeDrag = ActiveDragTarget.ColorPickerDrag(channel, rect)
        applyColorPickerDrag(picker, channel, rect, mouseX, mouseY)
    }

    private fun applyColorPickerDrag(
        picker: ColorPickerPopoverState,
        channel: ColorPickerDragChannel,
        rect: UiRect,
        mouseX: Double,
        mouseY: Double,
    ) {
        val argb = when (channel) {
            ColorPickerDragChannel.SV_BOX -> picker.applySvDrag(mouseX, mouseY, rect)
            ColorPickerDragChannel.HUE_BAR -> picker.applyHueDrag(mouseX, rect)
            ColorPickerDragChannel.ALPHA_BAR -> picker.applyAlphaDrag(mouseX, rect)
        }
        applyColorPickerArgb(argb)
    }

    fun applyColorPickerArgb(argb: Int) {
        val picker = colorPickerPopover ?: return
        when (val t = picker.target) {
            is ColorPickerTarget.SettingColor -> t.setting.setArgb(argb)
            ColorPickerTarget.ThemeAccent -> {
                configStore.updateTint(configStore.currentConfig().copy(accentRgb = argb and 0x00FFFFFF))
            }
        }
    }

    fun closeColorPicker() {
        val picker = colorPickerPopover ?: return
        configStore.recordRecentColor(picker.currentArgb())
        colorPickerPopover = null
    }

    fun resetColorPickerToDefault() {
        val picker = colorPickerPopover ?: return
        picker.setFromArgb(picker.defaultArgb)
        applyColorPickerArgb(picker.currentArgb())
    }

    fun appendColorPickerHexChar(ch: String): Boolean {
        val picker = colorPickerPopover ?: return false
        if (!picker.hexFocused) return false
        val clean = ch.filter { it == '#' || it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.uppercase()
        if (clean.isEmpty()) return true
        val maxLen = if (picker.allowAlpha) 9 else 7
        picker.hexBuffer = picker.hexCaret.insert(picker.hexBuffer, clean, maxLen)
        ColorMath.parseHex(picker.hexBuffer, picker.allowAlpha, picker.alpha, allowShorthand = false)?.let { parsed ->
            val h = ColorMath.argbToHsva(parsed)
            if (h.saturation > 0.001f) picker.hue = h.hue
            picker.saturation = h.saturation
            picker.value = h.value
            picker.alpha = if (picker.allowAlpha) h.alpha else 255
            applyColorPickerArgb(picker.currentArgb())
        }
        return true
    }

    fun backspaceColorPickerHex(deleteAll: Boolean = false) {
        val picker = colorPickerPopover ?: return
        picker.hexBuffer = picker.hexCaret.backspace(picker.hexBuffer, deleteAll)
        ColorMath.parseHex(picker.hexBuffer, picker.allowAlpha, picker.alpha, allowShorthand = false)?.let { parsed ->
            val h = ColorMath.argbToHsva(parsed)
            if (h.saturation > 0.001f) picker.hue = h.hue
            picker.saturation = h.saturation
            picker.value = h.value
            picker.alpha = if (picker.allowAlpha) h.alpha else 255
            applyColorPickerArgb(picker.currentArgb())
        }
    }

    fun deleteForwardColorPickerHex() {
        val picker = colorPickerPopover ?: return
        picker.hexBuffer = picker.hexCaret.deleteForward(picker.hexBuffer)
        ColorMath.parseHex(picker.hexBuffer, picker.allowAlpha, picker.alpha, allowShorthand = false)?.let { parsed ->
            val h = ColorMath.argbToHsva(parsed)
            if (h.saturation > 0.001f) picker.hue = h.hue
            picker.saturation = h.saturation
            picker.value = h.value
            picker.alpha = if (picker.allowAlpha) h.alpha else 255
            applyColorPickerArgb(picker.currentArgb())
        }
    }

    fun commitColorPickerHex() {
        val picker = colorPickerPopover ?: return
        picker.commitOrSyncHex()?.let { applyColorPickerArgb(it) }
    }

    fun pasteColorPickerHex(clip: String) {
        val picker = colorPickerPopover ?: return
        picker.tryPasteHex(clip)?.let { applyColorPickerArgb(it) }
    }

    fun updateActiveDrag(mouseX: Double, mouseY: Double, viewportWidth: Int, viewportHeight: Int): Boolean {
        val drag = activeDrag ?: return false
        when (drag) {
            is ActiveDragTarget.PanelDrag -> {
                val bucket = if (searchQuery.isNotBlank()) SEARCH_PANEL_BUCKET else resolvedModFilter()
                val panel = panelsByFilter[bucket]?.firstOrNull { it.panelId == drag.panelId } ?: return false
                val dockTop = ClickGuiDockRenderer.computeDockRect(viewportWidth, viewportHeight).y
                val maxX = (viewportWidth - panel.width - 8).coerceAtLeast(8)
                val maxY = (dockTop - 10 - ClickGuiPanelRenderer.HEADER_H - ClickGuiPanelRenderer.FEATURE_ROW_H).coerceAtLeast(8)
                panel.x = (mouseX.roundToInt() - drag.offsetX).coerceIn(8, maxX)
                panel.y = (mouseY.roundToInt() - drag.offsetY).coerceIn(8, maxY)
                return true
            }
            is ActiveDragTarget.NumberSliderDrag -> {
                applyNumberSliderAt(drag.setting, drag.trackX, drag.trackWidth, mouseX)
                return true
            }
            is ActiveDragTarget.RangeSliderDrag -> {
                applyRangeSliderAt(drag.setting, drag.dragEndThumb, drag.trackX, drag.trackWidth, mouseX)
                return true
            }
            is ActiveDragTarget.ThemeSurfaceSlider -> {
                updateThemeSurfaceAt(drag.trackX, drag.trackWidth, mouseX)
                return true
            }
            is ActiveDragTarget.ThemeOpacitySlider -> {
                updateThemeOpacityAt(drag.trackX, drag.trackWidth, mouseX)
                return true
            }
            is ActiveDragTarget.ThemeScaleSlider -> {
                updateThemeScaleAt(drag.trackX, drag.trackWidth, mouseX)
                return true
            }
            is ActiveDragTarget.ColorPickerDrag -> {
                val picker = colorPickerPopover ?: return false
                applyColorPickerDrag(picker, drag.channel, drag.rect, mouseX, mouseY)
                return true
            }
        }
    }

    fun endActiveDrag() {
        val drag = activeDrag
        activeDrag = null
        if (drag is ActiveDragTarget.PanelDrag) {
            val bucket = if (searchQuery.isNotBlank()) SEARCH_PANEL_BUCKET else resolvedModFilter()
            panelsByFilter[bucket]?.firstOrNull { it.panelId == drag.panelId }?.let {
                persistPanelState(it)
            }
        } else if (drag is ActiveDragTarget.ThemeScaleSlider) {
            val preview = pendingScalePreview
            pendingScalePreview = null
            if (preview != null) {
                setClickGuiScale(preview)
            }
        }
        colorPickerPopover?.activeChannel = null
    }

    // =========================================================================
    // INLINE TEXT EDITING
    // =========================================================================

    fun beginInlineTextEdit(ownerKey: String, initialValue: String, maxLength: Int, onCommit: (String) -> Unit) {
        closePopovers()
        activeTextEdit = ActiveTextEdit(
            ownerKey = ownerKey,
            maxLength = maxLength,
            buffer = initialValue,
            onCommit = onCommit,
            caretIndex = initialValue.length,
            selectAll = false,
        )
    }

    fun appendTextEditChar(ch: String): Boolean {
        val ed = activeTextEdit ?: return false
        val clean = ch.filter { !it.isISOControl() }
        if (clean.isEmpty()) return true
        if (ed.selectAll) {
            ed.buffer = ""
            ed.caretIndex = 0
            ed.selectAll = false
        }
        val rem = (ed.maxLength - ed.buffer.length).coerceAtLeast(0)
        if (rem > 0) {
            val ins = clean.take(rem)
            val pos = ed.caretIndex.coerceIn(0, ed.buffer.length)
            ed.buffer = ed.buffer.substring(0, pos) + ins + ed.buffer.substring(pos)
            ed.caretIndex = pos + ins.length
        }
        return true
    }

    fun backspaceTextEdit() {
        val ed = activeTextEdit ?: return
        if (ed.selectAll) {
            ed.buffer = ""
            ed.caretIndex = 0
            ed.selectAll = false
            return
        }
        val pos = ed.caretIndex.coerceIn(0, ed.buffer.length)
        if (pos > 0) {
            ed.buffer = ed.buffer.substring(0, pos - 1) + ed.buffer.substring(pos)
            ed.caretIndex = pos - 1
        }
    }

    fun deleteForwardTextEdit() {
        val ed = activeTextEdit ?: return
        if (ed.selectAll) {
            ed.buffer = ""
            ed.caretIndex = 0
            ed.selectAll = false
            return
        }
        val pos = ed.caretIndex.coerceIn(0, ed.buffer.length)
        if (pos < ed.buffer.length) {
            ed.buffer = ed.buffer.substring(0, pos) + ed.buffer.substring(pos + 1)
        }
    }

    fun clearTextEditBuffer() {
        val ed = activeTextEdit ?: return
        ed.buffer = ""
        ed.caretIndex = 0
        ed.selectAll = false
    }

    fun selectAllTextEdit() {
        val ed = activeTextEdit ?: return
        ed.selectAll = ed.buffer.isNotEmpty()
        ed.caretIndex = ed.buffer.length
    }

    fun moveTextEditCaret(delta: Int) {
        val ed = activeTextEdit ?: return
        ed.selectAll = false
        ed.caretIndex = (ed.caretIndex + delta).coerceIn(0, ed.buffer.length)
    }

    fun moveTextEditCaretToEdge(end: Boolean) {
        val ed = activeTextEdit ?: return
        ed.selectAll = false
        ed.caretIndex = if (end) ed.buffer.length else 0
    }

    fun commitTextEdit() {
        val ed = activeTextEdit ?: return
        activeTextEdit = null
        try {
            ed.onCommit(ed.buffer)
        } catch (_: Throwable) {
        }
    }

    fun cancelTextEdit() {
        activeTextEdit = null
    }

    // =========================================================================
    // KEYBIND CAPTURE DIALOG & CROSS-MOD KEYBIND AUDIT
    // =========================================================================

    fun allKeybindEntries(): List<KeybindAuditEntry> {
        val includeDev = configStore.showDevFeatures
        val raw = mutableListOf<KeybindAuditEntry>()
        for (mod in availableMods()) {
            for (cat in mod.categories()) {
                for (feat in cat.features()) {
                    if (!includeDev && feat.isDev) continue
                    var addedToggleFromSetting = false
                    for (s in feat.settings()) {
                        if (s is UnifiedSetting.Keybind) {
                            val kb = s.getKeybind()
                            if (s.isFeatureToggle) addedToggleFromSetting = true
                            raw.add(
                                KeybindAuditEntry(
                                    modId = mod.id,
                                    modName = mod.name,
                                    modAccentRgb = mod.accentRgb,
                                    featureId = feat.id,
                                    featureName = feat.name,
                                    settingId = s.id,
                                    bindLabel = if (s.isFeatureToggle) "Toggle Feature" else s.name,
                                    isToggleBind = s.isFeatureToggle,
                                    keyCode = kb.encodedCode,
                                    conflictsWith = emptyList(),
                                    setter = s.setKeybind,
                                    resetter = s.reset,
                                )
                            )
                        }
                    }
                    val tGet = feat.toggleKeybind
                    val tSet = feat.setToggleKeybind
                    if (!addedToggleFromSetting && tGet != null && tSet != null) {
                        val kb = tGet() ?: UnifiedKeybindValue.UNBOUND
                        raw.add(
                            KeybindAuditEntry(
                                modId = mod.id,
                                modName = mod.name,
                                modAccentRgb = mod.accentRgb,
                                featureId = feat.id,
                                featureName = feat.name,
                                settingId = FEATURE_TOGGLE_KEYBIND_ID,
                                bindLabel = "Toggle Feature",
                                isToggleBind = true,
                                keyCode = kb.encodedCode,
                                conflictsWith = emptyList(),
                                setter = { v -> tSet(v) },
                                resetter = { tSet(UnifiedKeybindValue.UNBOUND) },
                            )
                        )
                    }
                }
            }
        }
        val byCode = raw.filter { UiTextUtils.isBoundKeyCode(it.keyCode) }.groupBy { it.keyCode }
        return raw.map { entry ->
            val peers = byCode[entry.keyCode].orEmpty()
                .filter { it.modId != entry.modId || it.featureId != entry.featureId || it.settingId != entry.settingId }
                .map { "[${it.modName}] ${it.featureName}" + if (it.isToggleBind) "" else " (${it.bindLabel})" }
                .distinct()
            entry.copy(conflictsWith = peers)
        }
    }

    fun keybindConflictCount(): Int = allKeybindEntries().count { it.conflictsWith.isNotEmpty() }

    fun conflictsForKeybind(modId: String, featureId: String, settingId: String, code: Int): List<String> {
        if (!UiTextUtils.isBoundKeyCode(code)) return emptyList()
        return allKeybindEntries()
            .filter {
                it.keyCode == code &&
                    (it.modId != modId || it.featureId != featureId || it.settingId != settingId)
            }
            .map { "[${it.modName}] ${it.featureName}" + if (it.isToggleBind) "" else " (${it.bindLabel})" }
            .distinct()
    }

    fun beginFeatureToggleKeybindCapture(feature: UnifiedFeature) {
        val getFn = feature.toggleKeybind ?: return
        val setFn = feature.setToggleKeybind ?: return
        val matchingSetting = feature.settings().filterIsInstance<UnifiedSetting.Keybind>().firstOrNull { it.isFeatureToggle }
        beginKeybindCapture(
            ActiveKeybindCapture(
                modId = feature.modId,
                featureId = feature.id,
                settingId = matchingSetting?.id ?: FEATURE_TOGGLE_KEYBIND_ID,
                featureName = "${feature.name} (${feature.modName})",
                bindLabel = "Toggle Feature",
                getter = { getFn() ?: UnifiedKeybindValue.UNBOUND },
                setter = setFn,
                resetter = { setFn(UnifiedKeybindValue.UNBOUND) },
            )
        )
    }

    fun beginSettingKeybindCapture(feature: UnifiedFeature, setting: UnifiedSetting.Keybind) {
        beginKeybindCapture(
            ActiveKeybindCapture(
                modId = feature.modId,
                featureId = feature.id,
                settingId = setting.id,
                featureName = "${feature.name} (${feature.modName})",
                bindLabel = if (setting.isFeatureToggle) "Toggle Feature" else setting.name,
                getter = setting.getKeybind,
                setter = setting.setKeybind,
                resetter = setting.reset,
            )
        )
    }

    fun beginAuditKeybindCapture(entry: KeybindAuditEntry) {
        beginKeybindCapture(
            ActiveKeybindCapture(
                modId = entry.modId,
                featureId = entry.featureId,
                settingId = entry.settingId,
                featureName = "${entry.featureName} (${entry.modName})",
                bindLabel = entry.bindLabel,
                getter = { UnifiedKeybindValue.fromEncoded(entry.keyCode) },
                setter = entry.setter,
                resetter = entry.resetter,
            )
        )
    }

    private fun beginKeybindCapture(capture: ActiveKeybindCapture) {
        endActiveDrag()
        closePopovers()
        cancelTextEdit()
        capturingKeybind = capture
        pendingConflictKeyCode = null
        pendingConflictTargets = emptyList()
    }

    fun keybindCaptureModal(): KeybindCaptureModalState? {
        val cap = capturingKeybind ?: return null
        val curCode = cap.getter().encodedCode
        return KeybindCaptureModalState(
            moduleId = cap.modId,
            featureId = cap.featureId,
            fieldKey = cap.settingId,
            featureName = cap.featureName,
            bindLabel = cap.bindLabel,
            currentKeyCode = curCode,
            currentConflicts = conflictsForKeybind(cap.modId, cap.featureId, cap.settingId, curCode),
            pendingConflictKeyCode = pendingConflictKeyCode,
            pendingConflictTargets = pendingConflictTargets,
        )
    }

    fun handleKeybindCaptureKey(sdlKeyCode: Int): Boolean {
        val cap = capturingKeybind ?: return false
        return when (sdlKeyCode) {
            41 -> { // ESCAPE cancels
                cancelKeybindCapture()
                true
            }
            42, 76 -> { // BACKSPACE / DELETE clears bind
                clearCapturingKeybind()
                true
            }
            else -> captureKeybindCode(sdlKeyCode)
        }
    }

    fun handleKeybindCaptureMouse(sdlMouseButton: Int): Boolean {
        if (capturingKeybind == null) return false
        if (sdlMouseButton !in 1..8) return false
        return captureKeybindCode(-100 - sdlMouseButton)
    }

    fun captureKeybindCode(encodedCode: Int): Boolean {
        val cap = capturingKeybind ?: return false
        val conflicts = conflictsForKeybind(cap.modId, cap.featureId, cap.settingId, encodedCode)
        if (conflicts.isNotEmpty() && pendingConflictKeyCode != encodedCode) {
            pendingConflictKeyCode = encodedCode
            pendingConflictTargets = conflicts
            return true
        }
        cap.setter(UnifiedKeybindValue.fromEncoded(encodedCode))
        capturingKeybind = null
        pendingConflictKeyCode = null
        pendingConflictTargets = emptyList()
        showToast("Bound ${cap.bindLabel} to ${UiTextUtils.formatKeybindChipLabel(encodedCode)}")
        return true
    }

    fun confirmConflictingKeybind() {
        val cap = capturingKeybind ?: return
        val code = pendingConflictKeyCode ?: return
        cap.setter(UnifiedKeybindValue.fromEncoded(code))
        capturingKeybind = null
        pendingConflictKeyCode = null
        pendingConflictTargets = emptyList()
        showToast("Bound ${cap.bindLabel} to ${UiTextUtils.formatKeybindChipLabel(code)}", 0xFFF59E0B.toInt())
    }

    fun clearCapturingKeybind() {
        val cap = capturingKeybind ?: return
        cap.setter(UnifiedKeybindValue.UNBOUND)
        capturingKeybind = null
        pendingConflictKeyCode = null
        pendingConflictTargets = emptyList()
        showToast("Cleared keybind")
    }

    fun cancelKeybindCapture() {
        capturingKeybind = null
        pendingConflictKeyCode = null
        pendingConflictTargets = emptyList()
    }

    // =========================================================================
    // HUD PICKER, COMMAND PALETTE, THEME STUDIO & SCALE
    // =========================================================================

    fun hudEditorEntries(): List<HudPickerEntry> {
        val out = mutableListOf<HudPickerEntry>()
        for (mod in availableMods()) {
            val openHud = mod.openHudEditor
            if (openHud != null) {
                out.add(
                    HudPickerEntry(
                        modId = mod.id,
                        label = "${mod.name} HUD Editor",
                        subtitle = "Position and scale ${mod.name} HUD elements",
                        accentRgb = mod.accentRgb,
                        onOpen = openHud,
                    )
                )
            }
        }
        return out
    }

    fun openHudActionOrPicker(anchorX: Int, anchorY: Int) {
        val entries = hudEditorEntries()
        when {
            entries.isEmpty() -> showToast("No mod HUD editors installed", 0xFFF59E0B.toInt())
            entries.size == 1 -> {
                saveAll()
                entries.first().onOpen()
            }
            else -> {
                closePopovers()
                hudPickerPopover = HudPickerPopoverState(anchorX, anchorY, entries)
            }
        }
    }

    fun openCommandPalette() {
        endActiveDrag()
        closePopovers()
        cancelTextEdit()
        keybindsModalOpen = false
        themeModalOpen = false
        commandPaletteOpen = true
        commandPaletteQuery = ""
        commandPaletteCaret.syncToEnd("")
        commandPaletteSelectedIdx = 0
        commandPaletteScrollOffset = 0
    }

    fun closeCommandPalette() {
        commandPaletteOpen = false
        commandPaletteQuery = ""
        commandPaletteSelectedIdx = 0
        commandPaletteScrollOffset = 0
    }

    fun scrollCommandPalette(delta: Double, totalItems: Int, maxVisible: Int): Boolean {
        val maxOff = (totalItems - maxVisible).coerceAtLeast(0)
        if (maxOff <= 0) return false
        val step = if (delta < 0) 1 else -1
        val before = commandPaletteScrollOffset
        commandPaletteScrollOffset = (commandPaletteScrollOffset + step).coerceIn(0, maxOff)
        return commandPaletteScrollOffset != before
    }

    fun commandPaletteItems(): List<CommandPaletteEntry> {
        val q = commandPaletteQuery.trim().lowercase()
        val items = mutableListOf<CommandPaletteEntry>()

        // Quick Hub actions
        items.add(
            CommandPaletteEntry("act:theme", "Settings", "Accent color, opacity, scale", "Hub", null, null, UiIcon.PALETTE) {
                closeCommandPalette(); themeModalOpen = true
            }
        )
        items.add(
            CommandPaletteEntry("act:keybinds", "Keybinds", "View and rebind keys", "Hub", null, null, UiIcon.KEYBIND) {
                closeCommandPalette(); keybindsModalOpen = true
            }
        )
        items.add(
            CommandPaletteEntry("act:reset_layout", "Reset Layout", "Reset panel positions", "Hub", null, null, UiIcon.RESET) {
                closeCommandPalette(); resetPanelLayout()
            }
        )
        items.add(
            CommandPaletteEntry("act:save", "Save Configs", "Save Raijin and mod configs", "Hub", null, null, UiIcon.CHECK) {
                closeCommandPalette(); saveAll(); showToast("Saved configs", 0xFF73C991.toInt())
            }
        )

        // Mod switcher & mod quick actions (HUD editors, native GUIs)
        for (mod in visibleMods()) {
            items.add(
                CommandPaletteEntry("filter:${mod.id}", "Switch to ${mod.name}", "Open ${mod.name} ClickGUI panels", mod.badgeCode, mod.accentRgb, null, UiIcon.FILTER) {
                    closeCommandPalette(); selectModFilter(mod.id)
                }
            )
            for (action in mod.quickActions()) {
                items.add(
                    CommandPaletteEntry("modact:${action.id}", action.label, action.description, mod.badgeCode, mod.accentRgb, null, UiIcon.LAYOUT) {
                        closeCommandPalette(); saveAll(); action.invoke()
                    }
                )
            }
        }

        // All features across all mods
        val includeDev = configStore.showDevFeatures
        for (mod in availableMods()) {
            for (cat in mod.categories()) {
                for (feat in cat.features()) {
                    if (!includeDev && feat.isDev) continue
                    val on = feat.isEnabled()
                    items.add(
                        CommandPaletteEntry(
                            id = "feat:${feat.qualifiedId}",
                            title = feat.name,
                            subtitle = "${mod.name} · ${feat.categoryName}" + if (feat.description.isNotBlank()) " · ${feat.description}" else "",
                            modBadge = mod.badgeCode,
                            modAccentRgb = mod.accentRgb,
                            stateBadge = if (on) "ON" else null,
                            icon = ClickGuiLayoutMath.iconForCanonicalCategory(feat.canonicalCategory),
                            onExecute = { expandAndFocusFeature(feat) },
                        )
                    )
                }
            }
        }

        if (q.isEmpty()) return items.take(24)
        return items.filter {
            it.title.lowercase().contains(q) ||
                it.subtitle.lowercase().contains(q) ||
                (it.modBadge?.lowercase()?.contains(q) == true)
        }.sortedBy { entry ->
            val t = entry.title.lowercase()
            when {
                t.startsWith(q) -> 0
                t.contains(q) -> 1
                else -> 2
            }
        }.take(24)
    }

    fun selectAccentColor(rgb: Int) {
        configStore.updateTint(configStore.currentConfig().copy(accentRgb = rgb and 0x00FFFFFF))
    }

    fun setAutoScale() {
        pendingScalePreview = null
        configStore.autoScale = true
        configStore.saveAsync()
    }

    fun setClickGuiScale(scale: Double) {
        pendingScalePreview = null
        configStore.autoScale = false
        configStore.clickGuiScale = scale.coerceIn(SCALE_MIN, SCALE_MAX)
        configStore.saveAsync()
    }

    private fun normalizedBaseScale(mcGuiScale: Int): Double = when (mcGuiScale.coerceAtLeast(1)) {
        1 -> 1.0
        2 -> 1.0
        3 -> 2.0 / 3.0
        else -> (2.0 / mcGuiScale.toDouble()).coerceIn(0.45, 0.72)
    }

    fun effectiveScale(rawWidth: Int, rawHeight: Int, mcGuiScale: Int = 2): Double {
        val base = normalizedBaseScale(mcGuiScale)
        val desired = if (autoScale) base else (base * clickGuiScale.coerceIn(SCALE_MIN, SCALE_MAX)).coerceIn(0.40, SCALE_MAX)
        if (rawWidth <= 0 || rawHeight <= 0) return desired
        val maxAllowed = min(rawWidth.toDouble() / 320.0, rawHeight.toDouble() / 240.0).coerceAtLeast(0.45)
        return desired.coerceAtMost(maxAllowed)
    }

    fun effectiveViewport(rawWidth: Int, rawHeight: Int, mcGuiScale: Int = 2): Pair<Int, Int> {
        val sc = effectiveScale(rawWidth, rawHeight, mcGuiScale)
        return max(320, (rawWidth / sc).roundToInt()) to max(240, (rawHeight / sc).roundToInt())
    }

    fun toVirtualCoord(rawCoord: Double, rawWidth: Int, rawHeight: Int, mcGuiScale: Int = 2): Double {
        val sc = effectiveScale(rawWidth, rawHeight, mcGuiScale)
        return rawCoord / sc
    }

    fun scrollKeybinds(delta: Double): Boolean {
        if (keybindsMaxScroll <= 0) return false
        val before = keybindsScrollOffset
        keybindsScrollOffset = (keybindsScrollOffset + (-delta * 22.0).roundToInt()).coerceIn(0, keybindsMaxScroll)
        return keybindsScrollOffset != before
    }

    fun scrollTheme(delta: Double): Boolean {
        if (themeMaxScroll <= 0) return false
        val before = themeScrollOffset
        themeScrollOffset = (themeScrollOffset + (-delta * 22.0).roundToInt()).coerceIn(0, themeMaxScroll)
        return themeScrollOffset != before
    }

    fun saveAll() {
        configStore.saveAsync()
        api.saveAll()
    }

    companion object {
        const val FEATURE_TOGGLE_KEYBIND_ID: String = "__toggle_keybind__"
        private const val SEARCH_PANEL_BUCKET: String = "__search__"
        const val SCALE_MIN: Double = RaijinHubConfigStore.MIN_SCALE
        const val SCALE_MAX: Double = RaijinHubConfigStore.MAX_SCALE
        const val SCALE_STEP: Double = 0.05
        val SCALE_PRESETS: List<Double> = listOf(0.75, 0.90, 1.00, 1.15)
    }
}
