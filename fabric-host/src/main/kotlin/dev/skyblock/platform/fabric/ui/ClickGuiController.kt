package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.SoundField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TextField
import kotlin.math.abs
import kotlin.math.roundToInt

data class ColumnLayoutState(
    val category: FeatureCategory,
    var x: Int,
    var y: Int,
    var width: Int,
    var collapsed: Boolean = false,
    var maxHeight: Int = 528,
    var scrollOffset: Int = 0,
    var maxScroll: Int = 0,
    var userPositioned: Boolean = false,
)

enum class FeatureListFilter {
    ALL,
    ENABLED,
    HUD,
}

data class CatalogFeatureRow(
    val featureId: String,
    val displayName: String,
    val canonical: Boolean,
    val installedModuleId: String?,
    val providerLabel: String,
    val enabled: Boolean,
    val keybindLabel: String?,
    val commitSha: String?,
    val hasHudAnchor: Boolean,
    val description: String = "",
    val hasSettings: Boolean = false,
    val matchedByNestedField: Boolean = false,
    val matchedFieldLabels: List<String> = emptyList(),
    val category: FeatureCategory = FeatureCategory.GENERAL,
    val searchMatchSnippet: String? = null,
    val inactiveCanonicalProvider: Boolean = false,
)

data class DropdownPopoverState(
    val moduleId: String,
    val featureId: String,
    val field: DropdownField,
    val anchorX: Int,
    val anchorY: Int,
    val width: Int,
    var scrollOffset: Int = 0,
    var maxScroll: Int = 0,
    var anchorFlipLeftX: Int? = null,
)

data class ProviderOption(
    val moduleId: String,
    val displayName: String,
    val version: String,
    val installed: Boolean,
    val active: Boolean,
    val verifiedOidc: Boolean,
)

data class ProviderSwapPopover(
    val canonicalSlotId: String,
    val anchorX: Int,
    val anchorY: Int,
    val options: List<ProviderOption>,
)

data class ActiveTextEdit(
    val moduleId: String,
    val featureId: String,
    val fieldKey: String,
    val maxLength: Int,
    var buffer: String,
    val isStringListDraft: Boolean = false,
    val isNumericSlider: Boolean = false,
    val isNewProfileDraft: Boolean = false,
)

sealed interface ActiveDragTarget {
    data class ColumnDrag(val category: FeatureCategory) : ActiveDragTarget
    data class FeatureSlider(
        val moduleId: String,
        val featureId: String,
        val field: SliderField,
        val trackX: Int,
        val trackWidth: Int,
    ) : ActiveDragTarget
    data class FeatureRangeSlider(
        val moduleId: String,
        val featureId: String,
        val field: RangeSliderField,
        val dragMaxThumb: Boolean,
        val trackX: Int,
        val trackWidth: Int,
    ) : ActiveDragTarget
    data class ThemeSurfaceSlider(val trackX: Int, val trackWidth: Int) : ActiveDragTarget
    data class ThemeOpacitySlider(val trackX: Int, val trackWidth: Int) : ActiveDragTarget
    data class ColorPickerDrag(
        val channel: ColorPickerDragChannel,
        val rect: UiRect,
    ) : ActiveDragTarget
    data class ScrollbarDrag(
        val trackY: Int,
        val trackH: Int,
        val thumbH: Int,
        val maxScroll: Int,
        val onSetOffset: (Int) -> Unit,
    ) : ActiveDragTarget
}

/**
 * Pure-logic state and responsive layout controller for the floating ClickGUI.
 * Follows Odin / NoammAddons interaction conventions:
 * - Left-drag column header to move, right-click header to collapse/expand
 * - Left-click feature row to toggle, right-click feature row to expand/collapse settings
 * - Auto-normalizes scale across Minecraft GUI scales (2, 3, 4) for crisp compact columns
 */
class ClickGuiController(
    val runtime: PlatformRuntime,
    val registry: ModuleRegistryIndex,
) {
    val columns: MutableList<ColumnLayoutState> = mutableListOf(
        ColumnLayoutState(FeatureCategory.DUNGEONS, x = 44, y = 42, width = 148, collapsed = false),
        ColumnLayoutState(FeatureCategory.KUUDRA, x = 204, y = 42, width = 148, collapsed = false),
        ColumnLayoutState(FeatureCategory.SLAYERS, x = 364, y = 42, width = 148, collapsed = false),
        ColumnLayoutState(FeatureCategory.ECONOMY_HUD, x = 524, y = 42, width = 148, collapsed = false),
        ColumnLayoutState(FeatureCategory.FARMING, x = 684, y = 42, width = 148, collapsed = false),
        ColumnLayoutState(FeatureCategory.MINING, x = 844, y = 42, width = 148, collapsed = false),
        ColumnLayoutState(FeatureCategory.GENERAL, x = 1004, y = 42, width = 148, collapsed = false),
    )

    var searchQuery: String = ""
    var expandedFeatureKey: Pair<String, String>? = null
    var clickGuiThemeExpanded: Boolean = false
    var providerPopover: ProviderSwapPopover? = null
    var colorPickerPopover: ColorPickerPopoverState? = null
    var dropdownPopover: DropdownPopoverState? = null
    var draggingColumn: FeatureCategory? = null
    private var dragOffsetX: Int = 0
    private var dragOffsetY: Int = 0

    var activeDrag: ActiveDragTarget? = null
        private set

    var activeTextEdit: ActiveTextEdit? = null
        private set
    var capturingKeybind: Triple<String, String, String>? = null
        private set
    var expandedMultiCheckboxKey: Triple<String, String, String>? = null
    var expandedStringListKey: Triple<String, String, String>? = null

    var modulesOverlayOpen: Boolean = false
    var devConsoleOpen: Boolean = false
    var themeViewOpen: Boolean = false
    var profilePopoverOpen: Boolean = false
    var pendingConfirmDeleteProfile: String? = null
    var pendingConfirmDeleteProfileExpiresAtMs: Long = 0L
    var newProfileError: String? = null
    var devOverlayVisible: Boolean = runtime.getUiPreference("dev.hudOverlayVisible")?.toBooleanStrictOrNull() ?: false

    fun armConfirmDeleteProfile(profileName: String, nowMs: Long = System.currentTimeMillis()) {
        pendingConfirmDeleteProfile = profileName
        pendingConfirmDeleteProfileExpiresAtMs = nowMs + 4000L
    }

    fun isConfirmDeleteProfileArmed(profileName: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (pendingConfirmDeleteProfileExpiresAtMs > 0L && nowMs > pendingConfirmDeleteProfileExpiresAtMs) {
            clearPendingDeleteProfile()
        }
        return pendingConfirmDeleteProfile == profileName
    }

    fun clearPendingDeleteProfile() {
        pendingConfirmDeleteProfile = null
        pendingConfirmDeleteProfileExpiresAtMs = 0L
    }

    // Flagship Command Window navigation state
    var selectedCategory: FeatureCategory? = null
    var featureFilter: FeatureListFilter = FeatureListFilter.ALL
    var moduleFilterId: String? = null
    var mainScrollOffset: Int = 0
    var mainMaxScroll: Int = 0
    var sidebarScrollOffset: Int = 0
    var sidebarMaxScroll: Int = 0
    var inspectorScrollOffset: Int = 0
    var inspectorMaxScroll: Int = 0
    var themeScrollOffset: Int = 0
    var themeMaxScroll: Int = 0
    var profilePopoverScrollOffset: Int = 0
    var profilePopoverMaxScroll: Int = 0

    var autoScale: Boolean = runtime.getUiPreference("clickgui.autoScale")?.toBooleanStrictOrNull() ?: true
        private set
    var clickGuiScale: Double = runtime.getUiPreference("clickgui.scale")?.toDoubleOrNull()?.coerceIn(0.55, 1.25) ?: 1.0
        private set

    private var lastLayoutWidth: Int = -1
    private var lastLayoutHeight: Int = -1
    private var lastVisibleCategoryMask: Int = -1

    init {
        restoreColumnPreferences()
    }

    private fun restoreColumnPreferences() {
        for (col in columns) {
            val key = "clickgui.col.${col.category.name}"
            val raw = runtime.getUiPreference(key) ?: continue
            val parts = raw.split(',')
            if (parts.size >= 4) {
                val x = parts[0].toIntOrNull() ?: continue
                val y = parts[1].toIntOrNull() ?: continue
                val collapsed = parts[2].toBooleanStrictOrNull() ?: false
                val userPos = parts[3].toBooleanStrictOrNull() ?: false
                col.x = x
                col.y = y
                col.collapsed = collapsed
                col.userPositioned = userPos
            }
        }
    }

    fun persistColumnPreferences() {
        for (col in columns) {
            runtime.setUiPreference(
                "clickgui.col.${col.category.name}",
                "${col.x},${col.y},${col.collapsed},${col.userPositioned}",
            )
        }
    }

    fun column(category: FeatureCategory): ColumnLayoutState? =
        columns.firstOrNull { it.category == category }

    fun resolvedScale(mcGuiScale: Int = 2): Double = if (autoScale) {
        // Auto-normalize to exact integer 2.0 physical px/virtual px across Scale 2, 3, and 4
        // so native-DPI 2x FreeType fonts map 1.000:1 to physical monitor pixels with zero aliasing!
        when (mcGuiScale.coerceAtLeast(1)) {
            1 -> 1.0
            2 -> 1.0
            3 -> 2.0 / 3.0
            else -> (2.0 / mcGuiScale.toDouble()).coerceIn(0.45, 0.72)
        }
    } else {
        clickGuiScale.coerceIn(0.55, 1.25)
    }

    /**
     * Effective scale capped so the rendered virtual surface NEVER exceeds the real screen bounds
     * (e.g. when a player selects 1.15x on 720p/Scale 3 or 1080p/Scale 4).
     */
    fun effectiveScale(rawWidth: Int, rawHeight: Int, mcGuiScale: Int = 2): Double {
        val base = resolvedScale(mcGuiScale)
        if (rawWidth <= 0 || rawHeight <= 0) return base
        val maxScaleW = rawWidth.toDouble() / 320.0
        val maxScaleH = rawHeight.toDouble() / 240.0
        val maxAllowed = minOf(maxScaleW, maxScaleH).coerceAtLeast(0.45)
        return base.coerceAtMost(maxAllowed)
    }

    fun openFeatureInspector(moduleId: String, featureId: String) {
        endActiveDrag()
        closePopovers()
        cancelTransientEditors()
        modulesOverlayOpen = false
        devConsoleOpen = false
        themeViewOpen = false
        profilePopoverOpen = false
        expandedFeatureKey = moduleId to featureId
        inspectorScrollOffset = 0
    }

    fun focusModuleFeatures(moduleId: String) {
        endActiveDrag()
        closePopovers()
        cancelTransientEditors()
        modulesOverlayOpen = false
        devConsoleOpen = false
        themeViewOpen = false
        profilePopoverOpen = false
        searchQuery = ""
        selectedCategory = null
        featureFilter = FeatureListFilter.ALL
        moduleFilterId = moduleId
        expandedFeatureKey = null
        mainScrollOffset = 0
        // If the module only has 1 feature (like OdinMap Port), open its inspector directly
        val mod = runtime.getModule(moduleId)
        if (mod != null && mod.featuresById.size == 1) {
            val fid = mod.featuresById.keys.first()
            expandedFeatureKey = moduleId to fid
            inspectorScrollOffset = 0
            moduleFilterId = null
        }
    }

    fun activeCatalogRows(): List<CatalogFeatureRow> {
        val modIdFilter = moduleFilterId
        val all = if (modIdFilter != null) {
            rowsForModule(modIdFilter)
        } else {
            val categories = if (selectedCategory != null) {
                listOf(selectedCategory!!)
            } else {
                FeatureCategory.entries
            }
            buildList {
                for (cat in categories) {
                    addAll(rowsForCategory(cat))
                }
            }
        }
        return all.filter { row ->
            val catOk = selectedCategory == null || row.category == selectedCategory
            val filterOk = when (featureFilter) {
                FeatureListFilter.ALL -> true
                FeatureListFilter.ENABLED -> row.enabled
                FeatureListFilter.HUD -> row.hasHudAnchor
            }
            catOk && filterOk
        }
    }

    private fun rowsForModule(moduleId: String): List<CatalogFeatureRow> {
        val mod = runtime.getModule(moduleId) ?: return emptyList()
        val query = searchQuery.trim().lowercase()
        val out = mutableListOf<CatalogFeatureRow>()
        for (feature in mod.featuresById.values) {
            val fid = feature.descriptor.id
            val canonicalSlot = CanonicalSlots.find(fid)
            val isCanonical = feature.descriptor.canonical || canonicalSlot != null
            val activeProvider = if (canonicalSlot != null) runtime.activeProviderForSlot(canonicalSlot.id) else null
            val inactiveCanonical = canonicalSlot != null && activeProvider != null && activeProvider != moduleId
            val enabled = runtime.featureState(moduleId, fid) == LifecycleState.ENABLED
            val displayName = canonicalSlot?.displayName ?: feature.descriptor.name
            val desc = feature.descriptor.description.ifBlank { canonicalSlot?.description.orEmpty() }
            val hasSettings = runtime.getFeatureSchema(moduleId, fid).fields.isNotEmpty() ||
                feature.descriptor.hudAnchors.isNotEmpty() ||
                (canonicalSlot != null && availableProviderCount(canonicalSlot.id) > 1)
            val matchedLabels = if (query.isNotEmpty()) matchingFieldLabels(moduleId, fid) else emptyList()
            val row = CatalogFeatureRow(
                featureId = fid,
                displayName = displayName,
                canonical = isCanonical,
                installedModuleId = moduleId,
                providerLabel = mod.manifest.name.substringBefore(' '),
                enabled = enabled,
                keybindLabel = liveKeybindLabel(moduleId, fid, feature.descriptor.defaultKeybind),
                commitSha = mod.commitSha,
                hasHudAnchor = feature.descriptor.hudAnchors.isNotEmpty() || (canonicalSlot?.sharedHudAnchors?.isNotEmpty() == true),
                description = desc,
                hasSettings = hasSettings,
                matchedByNestedField = matchedLabels.isNotEmpty(),
                matchedFieldLabels = matchedLabels,
                category = feature.descriptor.category,
                searchMatchSnippet = buildSearchSnippet(displayName, desc, fid, query),
                inactiveCanonicalProvider = inactiveCanonical,
            )
            if (matchesSearch(row, query) || matchedLabels.isNotEmpty()) {
                out.add(row)
            }
        }
        return out
    }

    fun scrollMain(deltaSteps: Double): Boolean {
        if (mainMaxScroll <= 0) return false
        val stepPx = (-deltaSteps * 24.0).roundToInt()
        val before = mainScrollOffset
        mainScrollOffset = (mainScrollOffset + stepPx).coerceIn(0, mainMaxScroll)
        return mainScrollOffset != before
    }

    fun scrollSidebar(deltaSteps: Double): Boolean {
        if (sidebarMaxScroll <= 0) return false
        val stepPx = (-deltaSteps * 20.0).roundToInt()
        val before = sidebarScrollOffset
        sidebarScrollOffset = (sidebarScrollOffset + stepPx).coerceIn(0, sidebarMaxScroll)
        return sidebarScrollOffset != before
    }

    fun scrollInspector(deltaSteps: Double): Boolean {
        if (inspectorMaxScroll <= 0) return false
        val stepPx = (-deltaSteps * 24.0).roundToInt()
        val before = inspectorScrollOffset
        inspectorScrollOffset = (inspectorScrollOffset + stepPx).coerceIn(0, inspectorMaxScroll)
        return inspectorScrollOffset != before
    }

    fun scrollTheme(deltaSteps: Double): Boolean {
        if (themeMaxScroll <= 0) return false
        val stepPx = (-deltaSteps * 24.0).roundToInt()
        val before = themeScrollOffset
        themeScrollOffset = (themeScrollOffset + stepPx).coerceIn(0, themeMaxScroll)
        return themeScrollOffset != before
    }

    fun scrollProfilePopover(deltaSteps: Double): Boolean {
        if (profilePopoverMaxScroll <= 0) return false
        val stepPx = (-deltaSteps * 20.0).roundToInt()
        val before = profilePopoverScrollOffset
        profilePopoverScrollOffset = (profilePopoverScrollOffset + stepPx).coerceIn(0, profilePopoverMaxScroll)
        return profilePopoverScrollOffset != before
    }

    fun scrollDropdown(deltaSteps: Double): Boolean {
        val drop = dropdownPopover ?: return false
        if (drop.maxScroll <= 0) return false
        val stepPx = (-deltaSteps * 18.0).roundToInt()
        val before = drop.scrollOffset
        drop.scrollOffset = (drop.scrollOffset + stepPx).coerceIn(0, drop.maxScroll)
        return drop.scrollOffset != before
    }

    fun resetUiState(viewportWidth: Int = 960, viewportHeight: Int = 540) {
        endActiveDrag()
        closePopovers()
        cancelTransientEditors()
        setAutoScale()
        searchQuery = ""
        selectedCategory = null
        featureFilter = FeatureListFilter.ALL
        moduleFilterId = null
        expandedFeatureKey = null
        themeViewOpen = false
        modulesOverlayOpen = false
        devConsoleOpen = false
        mainScrollOffset = 0
        inspectorScrollOffset = 0
        themeScrollOffset = 0
        resetLayout(viewportWidth, viewportHeight)
    }

    fun scaleDisplayLabel(): String = if (autoScale) "Auto" else String.format("%.2fx", clickGuiScale)

    fun setClickGuiScale(scale: Double) {
        autoScale = false
        clickGuiScale = scale.coerceIn(0.55, 1.25)
        runtime.setUiPreference("clickgui.autoScale", "false")
        runtime.setUiPreference("clickgui.scale", String.format("%.2f", clickGuiScale))
        invalidateLayout()
    }

    fun setAutoScale() {
        autoScale = true
        runtime.setUiPreference("clickgui.autoScale", "true")
        invalidateLayout()
    }

    fun cycleClickGuiScale() {
        if (autoScale) {
            setClickGuiScale(SCALE_PRESETS.first())
            return
        }
        val next = SCALE_PRESETS.firstOrNull { it > clickGuiScale + 0.01 }
        if (next == null) {
            setAutoScale()
        } else {
            setClickGuiScale(next)
        }
    }

    fun effectiveViewport(rawWidth: Int, rawHeight: Int, mcGuiScale: Int = 2): Pair<Int, Int> {
        val s = effectiveScale(rawWidth, rawHeight, mcGuiScale)
        val vw = (rawWidth / s).roundToInt().coerceAtLeast(320)
        val vh = (rawHeight / s).roundToInt().coerceAtLeast(240)
        return vw to vh
    }

    fun toVirtualCoord(rawCoord: Double, mcGuiScale: Int = 2): Double =
        rawCoord / resolvedScale(mcGuiScale)

    fun toVirtualCoord(rawCoord: Double, rawWidth: Int, rawHeight: Int, mcGuiScale: Int = 2): Double =
        rawCoord / effectiveScale(rawWidth, rawHeight, mcGuiScale)

    fun activeInputLayer(modalActive: Boolean): UiClickLayer = when {
        modalActive -> UiClickLayer.SECURITY_MODAL
        profilePopoverOpen -> UiClickLayer.PROFILE_POPOVER
        providerPopover != null -> UiClickLayer.PROVIDER_POPOVER
        colorPickerPopover != null -> UiClickLayer.COLOR_PICKER
        dropdownPopover != null -> UiClickLayer.DROPDOWN_POPOVER
        modulesOverlayOpen -> UiClickLayer.MODULES_OVERLAY
        devConsoleOpen -> UiClickLayer.DEV_CONSOLE
        else -> UiClickLayer.COLUMNS
    }

    /**
     * Returns categories that currently have at least one real feature (or General).
     * Eliminates empty columns and dead unclickable rows.
     */
    fun visibleColumns(): List<ColumnLayoutState> {
        val active = columns.filter { col ->
            col.category == FeatureCategory.GENERAL || rowsForCategory(col.category).isNotEmpty()
        }
        return if (active.isEmpty()) listOfNotNull(column(FeatureCategory.GENERAL)) else active
    }

    fun availableProviderCount(canonicalSlotId: String): Int {
        val ids = linkedSetOf<String>()
        runtime.installedProvidersForSlot(canonicalSlotId).forEach { ids.add(it.manifest.id) }
        registry.providersForSlot(canonicalSlotId, includeAlpha = false).forEach { ids.add(it.manifest.id) }
        return ids.size
    }

    fun computeDockBounds(viewportWidth: Int, viewportHeight: Int): UiRect {
        val density = UiDensityProfile.forViewport(viewportWidth, viewportHeight)
        val dockW = 468.coerceAtMost((viewportWidth - density.margin * 2).coerceAtLeast(280))
        val dx = (viewportWidth - dockW) / 2
        val dy = viewportHeight - density.dockHeight - density.dockBottomMargin
        return UiRect(dx, dy, dockW, density.dockHeight)
    }

    private fun invalidateLayout() {
        lastLayoutWidth = -1
        lastLayoutHeight = -1
    }

    fun layoutForViewport(viewportWidth: Int, viewportHeight: Int, force: Boolean = false) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return
        val visMask = visibleColumns().fold(0) { acc, c -> acc or (1 shl c.category.ordinal) }
        if (!force && lastLayoutWidth == viewportWidth && lastLayoutHeight == viewportHeight && lastVisibleCategoryMask == visMask) {
            return
        }
        lastLayoutWidth = viewportWidth
        lastLayoutHeight = viewportHeight
        lastVisibleCategoryMask = visMask

        val density = UiDensityProfile.forViewport(viewportWidth, viewportHeight)
        val dockRect = computeDockBounds(viewportWidth, viewportHeight)
        val workspaceBottom = (dockRect.y - 8).coerceAtLeast(density.topMargin + density.headerHeight + 24)
        val topY = density.topMargin
        val margin = density.margin
        val gap = density.gap

        val hasAnyUserPos = !force && columns.any { it.userPositioned }
        if (hasAnyUserPos) {
            for (col in columns) {
                col.width = col.width.coerceIn(116, (viewportWidth - margin * 2).coerceAtLeast(116))
                col.x = col.x.coerceIn(margin, (viewportWidth - col.width - margin).coerceAtLeast(margin))
                col.y = col.y.coerceIn(topY, (workspaceBottom - density.headerHeight).coerceAtLeast(topY))
                col.maxHeight = (workspaceBottom - col.y).coerceAtLeast(density.headerHeight)
                col.scrollOffset = col.scrollOffset.coerceIn(0, col.maxScroll)
            }
            return
        }

        // Lay out all columns cleanly (single sleek Odin/Noamm top row whenever viewport permits,
        // or neat compact rows on very narrow manual 1.0x viewports)
        val ordered = listOf(
            FeatureCategory.GENERAL,
            FeatureCategory.DUNGEONS,
            FeatureCategory.KUUDRA,
            FeatureCategory.SLAYERS,
            FeatureCategory.ECONOMY_HUD,
            FeatureCategory.FARMING,
            FeatureCategory.MINING,
        )
        val visSet = visibleColumns().map { it.category }.toSet()
        val activeOrdered = ordered.filter { it in visSet }
        val hiddenOrdered = ordered.filter { it !in visSet }

        val count = activeOrdered.size.coerceAtLeast(1)
        val preferredW = if (viewportWidth >= 1120) 186 else if (viewportWidth >= 880) 172 else 148
        val maxColsInOneRow = ((viewportWidth - margin * 2 + gap) / (122 + gap)).coerceAtLeast(2)

        if (count <= maxColsInOneRow) {
            val colW = ((viewportWidth - margin * 2 - gap * (count - 1)) / count).coerceIn(122, preferredW)
            val totalW = colW * count + gap * (count - 1)
            val startX = ((viewportWidth - totalW) / 2).coerceAtLeast(margin)
            val fullH = (workspaceBottom - topY).coerceAtLeast(density.headerHeight)
            activeOrdered.forEachIndexed { idx, cat ->
                placeDefault(cat, startX + idx * (colW + gap), topY, colW, fullH, collapsed = false)
            }
        } else {
            val colsAcross = maxColsInOneRow.coerceAtMost(4)
            val colW = ((viewportWidth - margin * 2 - gap * (colsAcross - 1)) / colsAcross).coerceIn(116, preferredW)
            val totalW = colW * colsAcross + gap * (colsAcross - 1)
            val startX = ((viewportWidth - totalW) / 2).coerceAtLeast(margin)
            val numRows = (count + colsAcross - 1) / colsAcross
            val usableH = (workspaceBottom - topY).coerceAtLeast(density.headerHeight * numRows + gap)
            val rowH = ((usableH - gap * (numRows - 1)) / numRows).coerceAtLeast(density.headerHeight)

            activeOrdered.forEachIndexed { idx, cat ->
                val r = idx / colsAcross
                val c = idx % colsAcross
                val cy = topY + r * (rowH + gap)
                val maxH = (workspaceBottom - cy).coerceAtMost(rowH).coerceAtLeast(density.headerHeight)
                placeDefault(cat, startX + c * (colW + gap), cy, colW, maxH, collapsed = false)
            }
        }

        // Keep non-visible categories neatly parked inside bounds too (for tests / future module loads)
        val hiddenColsAcross = maxColsInOneRow.coerceIn(2, 7)
        val hiddenW = ((viewportWidth - margin * 2 - gap * (hiddenColsAcross - 1)) / hiddenColsAcross).coerceIn(116, preferredW)
        hiddenOrdered.forEachIndexed { idx, cat ->
            val cx = (margin + (idx % hiddenColsAcross) * (hiddenW + gap))
                .coerceIn(margin, (viewportWidth - hiddenW - margin).coerceAtLeast(margin))
            val cy = (topY + (idx / hiddenColsAcross) * (density.headerHeight + gap))
                .coerceIn(topY, (workspaceBottom - density.headerHeight).coerceAtLeast(topY))
            placeDefault(cat, cx, cy, hiddenW, density.headerHeight, collapsed = true)
        }
    }

    private fun placeDefault(
        category: FeatureCategory,
        x: Int,
        y: Int,
        width: Int,
        maxHeight: Int,
        collapsed: Boolean,
    ) {
        val col = column(category) ?: return
        col.x = x
        col.y = y
        col.width = width
        col.maxHeight = maxHeight
        col.collapsed = collapsed
        col.scrollOffset = 0
        col.userPositioned = false
    }

    fun resetLayout(viewportWidth: Int, viewportHeight: Int) {
        for (col in columns) {
            col.userPositioned = false
            col.scrollOffset = 0
        }
        invalidateLayout()
        layoutForViewport(viewportWidth, viewportHeight, force = true)
    }

    fun bringColumnToFront(category: FeatureCategory) {
        val idx = columns.indexOfFirst { it.category == category }
        if (idx >= 0 && idx < columns.lastIndex) {
            val col = columns.removeAt(idx)
            columns.add(col)
        }
    }

    fun updateColumnScrollBounds(category: FeatureCategory, contentHeight: Int, viewportBodyHeight: Int) {
        val col = column(category) ?: return
        col.maxScroll = (contentHeight - viewportBodyHeight).coerceAtLeast(0)
        col.scrollOffset = col.scrollOffset.coerceIn(0, col.maxScroll)
    }

    fun scrollColumn(category: FeatureCategory, deltaSteps: Double): Boolean {
        val col = column(category) ?: return false
        if (col.maxScroll <= 0) return false
        val stepPx = (-deltaSteps * 18.0).roundToInt()
        val before = col.scrollOffset
        col.scrollOffset = (col.scrollOffset + stepPx).coerceIn(0, col.maxScroll)
        return col.scrollOffset != before
    }

    fun liveKeybindLabel(moduleId: String?, featureId: String, defaultBind: String? = null): String? {
        if (moduleId != null) {
            val cfg = runtime.getFeatureConfig(moduleId, featureId)
            val schema = runtime.getFeatureSchema(moduleId, featureId)
            val kbField = schema.fields.filterIsInstance<KeybindField>().firstOrNull()
            if (kbField != null) {
                val code = cfg?.getKeybind(kbField.key, kbField.defaultValue) ?: kbField.defaultValue
                val formatted = UiTextUtils.formatKeyCode(code)
                return if (formatted == "None") null else formatted
            }
            val customToggle = cfg?.getKeybind(FEATURE_TOGGLE_KEYBIND_CONFIG_KEY, -9999)
            if (customToggle != null && customToggle != -9999) {
                val formatted = UiTextUtils.formatKeyCode(customToggle)
                return if (formatted == "None") null else formatted
            }
        }
        return defaultBind?.takeIf { it.isNotBlank() }
    }

    fun primaryKeybindConfigKey(moduleId: String, featureId: String): String {
        val schema = runtime.getFeatureSchema(moduleId, featureId)
        val kbField = schema.fields.filterIsInstance<KeybindField>().firstOrNull()
        return kbField?.key ?: FEATURE_TOGGLE_KEYBIND_CONFIG_KEY
    }

    fun beginFeatureToggleKeybindCapture(moduleId: String, featureId: String) {
        activeTextEdit = null
        capturingKeybind = Triple(moduleId, featureId, primaryKeybindConfigKey(moduleId, featureId))
    }

    private fun buildSearchSnippet(displayName: String, description: String, featureId: String, query: String): String? {
        if (query.isEmpty()) return null
        if (displayName.lowercase().contains(query)) return null
        val descIdx = description.lowercase().indexOf(query)
        if (descIdx >= 0) {
            // If match appears far along in description (likely past truncation), surface a whole-word contextual snippet
            if (descIdx >= 38) {
                var start = (descIdx - 14).coerceAtLeast(0)
                if (start > 0 && !description[start - 1].isWhitespace()) {
                    val prevSpace = description.lastIndexOf(' ', start - 1)
                    val nextSpace = description.indexOf(' ', start)
                    start = when {
                        prevSpace >= 0 && descIdx - (prevSpace + 1) <= 22 -> prevSpace + 1
                        nextSpace in (start + 1) until descIdx -> nextSpace + 1
                        else -> descIdx
                    }
                }
                var end = (descIdx + query.length + 20).coerceAtMost(description.length)
                if (end < description.length && !description[end].isWhitespace()) {
                    val nextSpace = description.indexOf(' ', end)
                    val prevSpace = description.lastIndexOf(' ', end - 1)
                    end = when {
                        nextSpace in (end + 1)..(end + 12) -> nextSpace
                        prevSpace > descIdx + query.length -> prevSpace
                        else -> end
                    }
                }
                val prefix = if (start > 0) "..." else ""
                val suffix = if (end < description.length) "..." else ""
                return "$prefix${description.substring(start, end).trim()}$suffix"
            }
            return null
        }
        if (featureId.lowercase().contains(query)) {
            return "ID: $featureId"
        }
        return null
    }

    private fun matchingFieldLabels(moduleId: String, featureId: String): List<String> {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val schema = runtime.getFeatureSchema(moduleId, featureId)
        val out = mutableListOf<String>()
        for (field in schema.fields) {
            if (field.label.lowercase().contains(q) ||
                field.key.lowercase().contains(q) ||
                field.description.lowercase().contains(q)
            ) {
                out.add(field.label)
            }
        }
        return out
    }

    fun rowsForCategory(category: FeatureCategory): List<CatalogFeatureRow> {
        val rows = linkedMapOf<String, CatalogFeatureRow>()
        val query = searchQuery.trim().lowercase()

        // 1. Canonical slots that are EITHER installed OR actually available in the registry
        for (slot in CanonicalSlots.byCategory(category)) {
            val activeModId = runtime.activeProviderForSlot(slot.id)
            val hasRegistryRelease = activeModId == null && registry.providersForSlot(slot.id, includeAlpha = false).isNotEmpty()
            if (activeModId == null && !hasRegistryRelease) continue

            val modRecord = activeModId?.let { runtime.getModule(it) }
            val enabled = if (activeModId != null) {
                runtime.featureState(activeModId, slot.id) == LifecycleState.ENABLED
            } else {
                false
            }
            val keybind = liveKeybindLabel(activeModId, slot.id, modRecord?.featuresById?.get(slot.id)?.descriptor?.defaultKeybind)
            val featureDesc = modRecord?.featuresById?.get(slot.id)?.descriptor?.description.orEmpty().ifBlank { slot.description }
            val hasSettings = activeModId != null && (
                runtime.getFeatureSchema(activeModId, slot.id).fields.isNotEmpty() ||
                    availableProviderCount(slot.id) > 1 ||
                    slot.sharedHudAnchors.isNotEmpty()
                )
            val matchedLabels = if (activeModId != null && query.isNotEmpty()) matchingFieldLabels(activeModId, slot.id) else emptyList()
            val row = CatalogFeatureRow(
                featureId = slot.id,
                displayName = slot.displayName,
                canonical = true,
                installedModuleId = activeModId,
                providerLabel = modRecord?.manifest?.name?.substringBefore(' ') ?: "+ Get",
                enabled = enabled,
                keybindLabel = keybind,
                commitSha = modRecord?.commitSha,
                hasHudAnchor = slot.sharedHudAnchors.isNotEmpty(),
                description = featureDesc,
                hasSettings = hasSettings,
                matchedByNestedField = matchedLabels.isNotEmpty(),
                matchedFieldLabels = matchedLabels,
                category = category,
                searchMatchSnippet = buildSearchSnippet(slot.displayName, featureDesc, slot.id, query),
            )
            if (matchesSearch(row, query) || matchedLabels.isNotEmpty()) {
                rows[slot.id] = row
            }
        }

        // 2. Installed custom (non-canonical) features in this category
        for (mod in runtime.loadedModules()) {
            for (feature in mod.featuresById.values) {
                if (feature.descriptor.canonical) continue
                if (feature.descriptor.category != category) continue
                val enabled = runtime.featureState(mod.manifest.id, feature.descriptor.id) == LifecycleState.ENABLED
                val hasSettings = runtime.getFeatureSchema(mod.manifest.id, feature.descriptor.id).fields.isNotEmpty() ||
                    feature.descriptor.hudAnchors.isNotEmpty()
                val matchedLabels = if (query.isNotEmpty()) matchingFieldLabels(mod.manifest.id, feature.descriptor.id) else emptyList()
                val row = CatalogFeatureRow(
                    featureId = feature.descriptor.id,
                    displayName = feature.descriptor.name,
                    canonical = false,
                    installedModuleId = mod.manifest.id,
                    providerLabel = mod.manifest.name.substringBefore(' '),
                    enabled = enabled,
                    keybindLabel = liveKeybindLabel(mod.manifest.id, feature.descriptor.id, feature.descriptor.defaultKeybind),
                    commitSha = mod.commitSha,
                    hasHudAnchor = feature.descriptor.hudAnchors.isNotEmpty(),
                    description = feature.descriptor.description,
                    hasSettings = hasSettings,
                    matchedByNestedField = matchedLabels.isNotEmpty(),
                    matchedFieldLabels = matchedLabels,
                    category = category,
                    searchMatchSnippet = buildSearchSnippet(feature.descriptor.name, feature.descriptor.description, feature.descriptor.id, query),
                )
                if (matchesSearch(row, query) || matchedLabels.isNotEmpty()) {
                    rows["${mod.manifest.id}:${feature.descriptor.id}"] = row
                }
            }
        }

        return rows.values.toList()
    }

    fun matchingFieldKeys(moduleId: String, featureId: String): Set<String> {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) return emptySet()
        val schema = runtime.getFeatureSchema(moduleId, featureId)
        val out = linkedSetOf<String>()
        for (field in schema.fields) {
            if (field.label.lowercase().contains(q) ||
                field.key.lowercase().contains(q) ||
                field.description.lowercase().contains(q)
            ) {
                out.add(field.key)
            }
        }
        return out
    }

    fun totalSearchMatchCount(): Int {
        if (searchQuery.trim().isEmpty()) return 0
        return FeatureCategory.entries.sumOf { rowsForCategory(it).size }
    }

    fun totalCatalogSlotCount(): Int =
        FeatureCategory.entries.sumOf { cat ->
            val canonicalCount = CanonicalSlots.byCategory(cat).count { slot ->
                runtime.activeProviderForSlot(slot.id) != null ||
                    registry.providersForSlot(slot.id, includeAlpha = false).isNotEmpty()
            }
            val customCount = runtime.loadedModules().sumOf { mod ->
                mod.featuresById.values.count { !it.descriptor.canonical && it.descriptor.category == cat }
            }
            canonicalCount + customCount
        }

    fun expandFirstSearchMatch(): Boolean {
        if (searchQuery.trim().isEmpty()) return false
        val match = activeCatalogRows().firstOrNull { it.installedModuleId != null } ?: return false
        openFeatureInspector(match.installedModuleId!!, match.featureId)
        return true
    }

    private fun matchesSearch(row: CatalogFeatureRow, query: String): Boolean {
        if (query.isEmpty()) return true
        return row.displayName.lowercase().contains(query) ||
            row.featureId.lowercase().contains(query) ||
            row.providerLabel.lowercase().contains(query) ||
            row.description.lowercase().contains(query)
    }

    fun leftClickFeature(row: CatalogFeatureRow): RegistryRelease? {
        closePopovers()
        cancelTransientEditors()
        val modId = row.installedModuleId
        if (modId != null) {
            runtime.toggleFeature(modId, row.featureId)
            return null
        }
        return registry.providersForSlot(row.featureId, includeAlpha = false).firstOrNull()
    }

    fun rightClickFeature(row: CatalogFeatureRow) {
        closePopovers()
        cancelTransientEditors()
        val modId = row.installedModuleId ?: return
        val key = modId to row.featureId
        expandedFeatureKey = if (expandedFeatureKey == key) null else key
    }

    fun closePopovers() {
        providerPopover = null
        colorPickerPopover = null
        dropdownPopover = null
        profilePopoverOpen = false
        clearPendingDeleteProfile()
        newProfileError = null
    }

    // --- Interactive Color Picker Popover ---

    fun openColorPicker(
        moduleId: String,
        featureId: String,
        field: ColorField,
        anchorX: Int,
        anchorY: Int,
        anchorFlipLeftX: Int? = null,
    ) {
        providerPopover = null
        dropdownPopover = null
        profilePopoverOpen = false
        cancelTransientEditors()
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val current = config.getColor(field.key, field.defaultValue)
        colorPickerPopover = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.FeatureColor(moduleId, featureId, field),
            label = field.label,
            initialArgb = current,
            allowAlpha = field.allowAlpha,
            anchorX = anchorX,
            anchorY = anchorY,
            defaultArgb = field.defaultValue,
        ).also { it.anchorFlipLeftX = anchorFlipLeftX }
    }

    fun openThemeAccentPicker(anchorX: Int, anchorY: Int) {
        providerPopover = null
        dropdownPopover = null
        cancelTransientEditors()
        val cur = runtime.currentConfig()
        val argb = 0xFF000000.toInt() or (cur.accentRgb and 0x00FFFFFF)
        colorPickerPopover = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.ThemeAccent,
            label = "UI Accent",
            initialArgb = argb,
            allowAlpha = false,
            anchorX = anchorX,
            anchorY = anchorY,
            defaultArgb = 0xFF000000.toInt() or dev.skyblock.platform.sdk.GeneralUiTintConfig.DEFAULT_ACCENT_RGB,
        )
    }

    fun closeColorPicker() {
        colorPickerPopover = null
        if (activeDrag is ActiveDragTarget.ColorPickerDrag) {
            activeDrag = null
        }
    }

    fun applyColorPickerArgb(argb: Int) {
        val picker = colorPickerPopover ?: return
        when (val t = picker.target) {
            is ColorPickerTarget.FeatureColor -> {
                runtime.getFeatureConfig(t.moduleId, t.featureId)?.set(t.field.key, argb)
            }
            ColorPickerTarget.ThemeAccent -> {
                selectAccentColor(argb and 0x00FFFFFF)
            }
        }
    }

    fun beginColorPickerDrag(channel: ColorPickerDragChannel, rect: UiRect, mouseX: Double, mouseY: Double) {
        val picker = colorPickerPopover ?: return
        picker.hexFocused = false
        picker.activeChannel = channel
        activeDrag = ActiveDragTarget.ColorPickerDrag(channel, rect)
        val argb = when (channel) {
            ColorPickerDragChannel.SV_BOX -> picker.applySvDrag(mouseX, mouseY, rect)
            ColorPickerDragChannel.HUE_BAR -> picker.applyHueDrag(mouseX, rect)
            ColorPickerDragChannel.ALPHA_BAR -> picker.applyAlphaDrag(mouseX, rect)
        }
        applyColorPickerArgb(argb)
    }

    fun appendColorPickerHexChar(ch: String): Boolean {
        val picker = colorPickerPopover ?: return false
        if (!picker.hexFocused) return false
        val parsed = picker.appendHexChar(ch)
        if (parsed != null) applyColorPickerArgb(parsed)
        return true
    }

    fun backspaceColorPickerHex(): Boolean {
        val picker = colorPickerPopover ?: return false
        if (!picker.hexFocused) return false
        val parsed = picker.backspaceHex()
        if (parsed != null) applyColorPickerArgb(parsed)
        return true
    }

    fun commitColorPickerHex(): Boolean {
        val picker = colorPickerPopover ?: return false
        val parsed = picker.commitOrSyncHex()
        if (parsed != null) applyColorPickerArgb(parsed)
        return true
    }

    fun pasteColorPickerHex(clip: String): Boolean {
        val picker = colorPickerPopover ?: return false
        val parsed = picker.tryPasteHex(clip) ?: return false
        applyColorPickerArgb(parsed)
        return true
    }

    fun resetColorPickerToDefault() {
        val picker = colorPickerPopover ?: return
        picker.setFromArgb(picker.defaultArgb)
        applyColorPickerArgb(picker.defaultArgb)
    }

    // --- Interactive Dropdown Popover ---

    fun openDropdownPopover(
        moduleId: String,
        featureId: String,
        field: DropdownField,
        anchorX: Int,
        anchorY: Int,
        width: Int,
        anchorFlipLeftX: Int? = null,
    ) {
        providerPopover = null
        colorPickerPopover = null
        profilePopoverOpen = false
        cancelTransientEditors()
        dropdownPopover = DropdownPopoverState(moduleId, featureId, field, anchorX, anchorY, width, anchorFlipLeftX = anchorFlipLeftX)
    }

    fun selectDropdownOption(option: String) {
        val pop = dropdownPopover ?: return
        dropdownPopover = null
        if (option in pop.field.options) {
            runtime.getFeatureConfig(pop.moduleId, pop.featureId)?.set(pop.field.key, option)
        }
    }

    // --- Direct Numeric Slider Edit & Reset ---

    fun beginSliderNumericEdit(moduleId: String, featureId: String, field: SliderField) {
        capturingKeybind = null
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val cur = config.getDouble(field.key, field.defaultValue)
        val formatted = if (field.step >= 1.0) cur.roundToInt().toString() else String.format("%.2f", cur).trimEnd('0').trimEnd('.')
        activeTextEdit = ActiveTextEdit(
            moduleId = moduleId,
            featureId = featureId,
            fieldKey = field.key,
            maxLength = 12,
            buffer = formatted,
            isStringListDraft = false,
            isNumericSlider = true,
        )
    }

    fun resetFeatureField(moduleId: String, featureId: String, fieldKey: String): Boolean {
        activeTextEdit?.let { edit ->
            if (edit.moduleId == moduleId && edit.featureId == featureId && edit.fieldKey == fieldKey) {
                cancelTextEdit()
            }
        }
        return runtime.resetFeatureConfigKey(moduleId, featureId, fieldKey)
    }

    fun resetAllFeatureFields(moduleId: String, featureId: String): Int {
        activeTextEdit?.let { edit ->
            if (edit.moduleId == moduleId && edit.featureId == featureId) {
                cancelTextEdit()
            }
        }
        return runtime.resetFeatureConfig(moduleId, featureId)
    }

    fun openProviderSwap(canonicalSlotId: String, anchorX: Int, anchorY: Int) {
        cancelTransientEditors()
        val activeMod = runtime.activeProviderForSlot(canonicalSlotId)
        val options = linkedMapOf<String, ProviderOption>()

        for (installed in runtime.installedProvidersForSlot(canonicalSlotId)) {
            options[installed.manifest.id] = ProviderOption(
                moduleId = installed.manifest.id,
                displayName = installed.manifest.name,
                version = "v${installed.manifest.version}",
                installed = true,
                active = installed.manifest.id == activeMod,
                verifiedOidc = installed.channel != dev.skyblock.platform.registry.ModuleChannel.ALPHA_MIXIN,
            )
        }
        for (rel in registry.providersForSlot(canonicalSlotId, includeAlpha = false)) {
            if (rel.manifest.id !in options) {
                options[rel.manifest.id] = ProviderOption(
                    moduleId = rel.manifest.id,
                    displayName = rel.manifest.name,
                    version = "v${rel.manifest.version}",
                    installed = false,
                    active = false,
                    verifiedOidc = true,
                )
            }
        }

        providerPopover = ProviderSwapPopover(
            canonicalSlotId = canonicalSlotId,
            anchorX = anchorX,
            anchorY = anchorY,
            options = options.values.toList(),
        )
    }

    fun selectProviderOption(option: ProviderOption): RegistryRelease? {
        val popover = providerPopover ?: return null
        providerPopover = null
        if (option.installed) {
            runtime.switchCanonicalProvider(popover.canonicalSlotId, option.moduleId)
            if (expandedFeatureKey?.second == popover.canonicalSlotId) {
                expandedFeatureKey = option.moduleId to popover.canonicalSlotId
            }
            return null
        }
        return registry.get(option.moduleId)
    }

    // --- Column Dragging & Z-Order ---

    fun startDraggingColumn(category: FeatureCategory, mouseX: Int, mouseY: Int) {
        bringColumnToFront(category)
        val col = column(category) ?: return
        draggingColumn = category
        activeDrag = ActiveDragTarget.ColumnDrag(category)
        dragOffsetX = mouseX - col.x
        dragOffsetY = mouseY - col.y
    }

    fun dragColumnTo(mouseX: Int, mouseY: Int, viewportWidth: Int, viewportHeight: Int) {
        val active = draggingColumn ?: return
        val col = column(active) ?: return
        val density = UiDensityProfile.forViewport(viewportWidth, viewportHeight)
        val dock = computeDockBounds(viewportWidth, viewportHeight)
        val maxY = (dock.y - density.headerHeight - 6).coerceAtLeast(8)
        col.x = (mouseX - dragOffsetX).coerceIn(6, (viewportWidth - col.width - 6).coerceAtLeast(6))
        col.y = (mouseY - dragOffsetY).coerceIn(6, maxY)
        col.maxHeight = (dock.y - 6 - col.y).coerceAtLeast(density.headerHeight)
        col.userPositioned = true
    }

    fun stopDraggingColumn() {
        val wasDragging = draggingColumn != null
        draggingColumn = null
        if (activeDrag is ActiveDragTarget.ColumnDrag) {
            activeDrag = null
        }
        if (wasDragging) persistColumnPreferences()
    }

    fun toggleColumnCollapsed(category: FeatureCategory) {
        bringColumnToFront(category)
        column(category)?.let {
            it.collapsed = !it.collapsed
            if (it.collapsed) it.scrollOffset = 0
        }
        persistColumnPreferences()
    }

    // --- Active Slider / RangeSlider / Theme Slider Dragging ---

    fun beginFeatureSliderDrag(
        moduleId: String,
        featureId: String,
        field: SliderField,
        trackX: Int,
        trackWidth: Int,
        mouseX: Double,
    ) {
        cancelTransientEditors()
        val target = ActiveDragTarget.FeatureSlider(moduleId, featureId, field, trackX, trackWidth.coerceAtLeast(1))
        activeDrag = target
        applySliderNormalized(target, normalizedFor(mouseX, trackX, trackWidth))
    }

    fun beginRangeSliderDrag(
        moduleId: String,
        featureId: String,
        field: RangeSliderField,
        trackX: Int,
        trackWidth: Int,
        mouseX: Double,
    ) {
        cancelTransientEditors()
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val current = config.getRange(field.key, field.defaultValue)
        val norm = normalizedFor(mouseX, trackX, trackWidth)
        val span = (field.max - field.min).coerceAtLeast(1e-9)
        val minNorm = ((current.min - field.min) / span).coerceIn(0.0, 1.0)
        val maxNorm = ((current.max - field.min) / span).coerceIn(0.0, 1.0)
        val dragMax = if (abs(maxNorm - minNorm) < 1e-6) norm >= maxNorm else abs(norm - maxNorm) < abs(norm - minNorm)
        val target = ActiveDragTarget.FeatureRangeSlider(moduleId, featureId, field, dragMax, trackX, trackWidth.coerceAtLeast(1))
        activeDrag = target
        applyRangeNormalized(target, norm)
    }

    fun beginThemeSurfaceSliderDrag(trackX: Int, trackWidth: Int, mouseX: Double) {
        cancelTransientEditors()
        val target = ActiveDragTarget.ThemeSurfaceSlider(trackX, trackWidth.coerceAtLeast(1))
        activeDrag = target
        setSurfaceTintIntensity(normalizedFor(mouseX, trackX, trackWidth))
    }

    fun beginThemeOpacitySliderDrag(trackX: Int, trackWidth: Int, mouseX: Double) {
        cancelTransientEditors()
        val target = ActiveDragTarget.ThemeOpacitySlider(trackX, trackWidth.coerceAtLeast(1))
        activeDrag = target
        setPanelOpacity(0.55 + normalizedFor(mouseX, trackX, trackWidth) * 0.45)
    }

    fun beginScrollbarDrag(
        trackY: Int,
        trackH: Int,
        thumbH: Int,
        maxScroll: Int,
        mouseY: Double,
        onSetOffset: (Int) -> Unit,
    ) {
        if (maxScroll <= 0 || trackH <= 0) return
        val target = ActiveDragTarget.ScrollbarDrag(trackY, trackH, thumbH.coerceAtMost(trackH), maxScroll, onSetOffset)
        activeDrag = target
        applyScrollbarDrag(target, mouseY)
    }

    private fun applyScrollbarDrag(target: ActiveDragTarget.ScrollbarDrag, mouseY: Double) {
        val travel = (target.trackH - target.thumbH).coerceAtLeast(1)
        val frac = ((mouseY - target.trackY - target.thumbH / 2.0) / travel.toDouble()).coerceIn(0.0, 1.0)
        target.onSetOffset((frac * target.maxScroll).roundToInt().coerceIn(0, target.maxScroll))
    }

    fun updateActiveDrag(mouseX: Double, mouseY: Double, viewportWidth: Int, viewportHeight: Int): Boolean {
        val target = activeDrag ?: return false
        when (target) {
            is ActiveDragTarget.ColumnDrag -> dragColumnTo(mouseX.toInt(), mouseY.toInt(), viewportWidth, viewportHeight)
            is ActiveDragTarget.FeatureSlider -> applySliderNormalized(target, normalizedFor(mouseX, target.trackX, target.trackWidth))
            is ActiveDragTarget.FeatureRangeSlider -> applyRangeNormalized(target, normalizedFor(mouseX, target.trackX, target.trackWidth))
            is ActiveDragTarget.ThemeSurfaceSlider -> setSurfaceTintIntensity(normalizedFor(mouseX, target.trackX, target.trackWidth))
            is ActiveDragTarget.ThemeOpacitySlider -> setPanelOpacity(0.55 + normalizedFor(mouseX, target.trackX, target.trackWidth) * 0.45)
            is ActiveDragTarget.ScrollbarDrag -> applyScrollbarDrag(target, mouseY)
            is ActiveDragTarget.ColorPickerDrag -> {
                val picker = colorPickerPopover ?: return false
                val argb = when (target.channel) {
                    ColorPickerDragChannel.SV_BOX -> picker.applySvDrag(mouseX, mouseY, target.rect)
                    ColorPickerDragChannel.HUE_BAR -> picker.applyHueDrag(mouseX, target.rect)
                    ColorPickerDragChannel.ALPHA_BAR -> picker.applyAlphaDrag(mouseX, target.rect)
                }
                applyColorPickerArgb(argb)
            }
        }
        return true
    }

    fun endActiveDrag() {
        draggingColumn = null
        activeDrag = null
    }

    private fun normalizedFor(mouseX: Double, trackX: Int, trackWidth: Int): Double =
        ((mouseX - trackX) / trackWidth.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)

    private fun applySliderNormalized(target: ActiveDragTarget.FeatureSlider, norm: Double) {
        val config = runtime.getFeatureConfig(target.moduleId, target.featureId) ?: return
        val field = target.field
        val raw = field.min + norm.coerceIn(0.0, 1.0) * (field.max - field.min)
        val stepped = Math.round(raw / field.step) * field.step
        config.set(field.key, field.clamp(stepped))
    }

    private fun applyRangeNormalized(target: ActiveDragTarget.FeatureRangeSlider, norm: Double) {
        val config = runtime.getFeatureConfig(target.moduleId, target.featureId) ?: return
        val field = target.field
        val cur = config.getRange(field.key, field.defaultValue)
        val raw = field.min + norm.coerceIn(0.0, 1.0) * (field.max - field.min)
        val stepped = (Math.round(raw / field.step) * field.step).coerceIn(field.min, field.max)
        val updated = if (target.dragMaxThumb) {
            DoubleRangeValue(cur.min, stepped.coerceAtLeast(cur.min))
        } else {
            DoubleRangeValue(stepped.coerceAtMost(cur.max), cur.max)
        }
        config.set(field.key, field.clamp(updated))
    }

    // --- Interactive Config Field Helpers ---

    fun cycleDropdownField(moduleId: String, featureId: String, field: DropdownField, backward: Boolean = false) {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val current = config.getString(field.key, field.defaultValue)
        val idx = field.options.indexOf(current).coerceAtLeast(0)
        val delta = if (backward) -1 else 1
        val nextIdx = (idx + delta + field.options.size) % field.options.size
        config.set(field.key, field.options[nextIdx])
    }

    fun cycleColorField(moduleId: String, featureId: String, field: ColorField, backward: Boolean = false) {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val current = config.getColor(field.key, field.defaultValue)
        val palette = COLOR_FIELD_PALETTE
        val idx = palette.indexOf(current)
        val nextIdx = if (idx < 0) 0 else (idx + (if (backward) -1 else 1) + palette.size) % palette.size
        config.set(field.key, palette[nextIdx])
    }

    fun toggleMultiCheckboxExpanded(moduleId: String, featureId: String, fieldKey: String) {
        val key = Triple(moduleId, featureId, fieldKey)
        expandedMultiCheckboxKey = if (expandedMultiCheckboxKey == key) null else key
    }

    fun toggleMultiCheckboxOption(moduleId: String, featureId: String, field: MultiCheckboxField, option: String) {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val current = config.getStringSet(field.key, field.defaultValue).toMutableSet()
        if (!current.add(option)) {
            current.remove(option)
        }
        config.set(field.key, current.toSet())
    }

    fun toggleAllMultiCheckbox(moduleId: String, featureId: String, field: MultiCheckboxField) {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val selected = config.getStringSet(field.key, field.defaultValue)
        val next = if (selected.size == field.options.size) emptySet() else field.options.toSet()
        config.set(field.key, next)
    }

    fun cycleSoundField(moduleId: String, featureId: String, field: SoundField, backward: Boolean = false): String {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return field.defaultValue
        val current = config.getString(field.key, field.defaultValue)
        val choices = buildList {
            addAll(SOUND_PRESETS)
            if (field.defaultValue !in this) add(field.defaultValue)
            if (current !in this) add(current)
        }
        val idx = choices.indexOf(current).coerceAtLeast(0)
        val next = choices[(idx + (if (backward) -1 else 1) + choices.size) % choices.size]
        config.set(field.key, next)
        return next
    }

    fun beginTextFieldEdit(moduleId: String, featureId: String, field: TextField) {
        capturingKeybind = null
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        activeTextEdit = ActiveTextEdit(
            moduleId = moduleId,
            featureId = featureId,
            fieldKey = field.key,
            maxLength = field.maxLength.coerceAtLeast(1),
            buffer = config.getString(field.key, field.defaultValue),
            isStringListDraft = false,
        )
    }

    fun beginStringListDraftEdit(moduleId: String, featureId: String, field: StringListField) {
        capturingKeybind = null
        expandedStringListKey = Triple(moduleId, featureId, field.key)
        activeTextEdit = ActiveTextEdit(
            moduleId = moduleId,
            featureId = featureId,
            fieldKey = field.key,
            maxLength = 64,
            buffer = "",
            isStringListDraft = true,
        )
    }

    fun appendTextEditChar(str: String): Boolean {
        val edit = activeTextEdit ?: return false
        val filtered = if (edit.isNumericSlider) {
            str.filter { it in '0'..'9' || it == '.' || it == '-' }
        } else {
            str.filter { !it.isISOControl() }
        }
        if (filtered.isEmpty()) return false
        val remaining = (edit.maxLength - edit.buffer.length).coerceAtLeast(0)
        if (remaining <= 0) return true
        edit.buffer += filtered.take(remaining)
        if (edit.isNewProfileDraft) newProfileError = null
        return true
    }

    fun backspaceTextEdit(): Boolean {
        val edit = activeTextEdit ?: return false
        if (edit.buffer.isNotEmpty()) {
            edit.buffer = edit.buffer.dropLast(1)
        }
        if (edit.isNewProfileDraft) newProfileError = null
        return true
    }

    fun beginNewProfileEdit() {
        capturingKeybind = null
        clearPendingDeleteProfile()
        newProfileError = null
        activeTextEdit = ActiveTextEdit(
            moduleId = "_strata",
            featureId = "_profile",
            fieldKey = "_new_profile",
            maxLength = 24,
            buffer = "",
            isNewProfileDraft = true,
        )
    }

    fun commitTextEdit(): Boolean {
        val edit = activeTextEdit ?: return false
        if (edit.isNewProfileDraft) {
            val name = edit.buffer.trim()
            if (name.isEmpty()) {
                newProfileError = "Enter a profile name"
                return true
            }
            if (runtime.createProfile(name, copyFromCurrent = true)) {
                runtime.switchProfile(name)
                newProfileError = null
                profilePopoverOpen = false
                activeTextEdit = null
            } else {
                newProfileError = "Name exists or is reserved"
            }
            return true
        }
        val config = runtime.getFeatureConfig(edit.moduleId, edit.featureId)
        if (config != null) {
            when {
                edit.isNumericSlider -> {
                    val cleaned = edit.buffer.trim()
                        .removeSuffix("%")
                        .removeSuffix("ms")
                        .removeSuffix("px")
                        .removeSuffix("x")
                        .removeSuffix("m")
                        .removeSuffix("s")
                        .removeSuffix("k")
                        .trim()
                    val parsed = cleaned.toDoubleOrNull()
                    if (parsed != null) {
                        val field = runtime.getFeatureSchema(edit.moduleId, edit.featureId).field(edit.fieldKey) as? SliderField
                        if (field != null) {
                            config.set(edit.fieldKey, field.clamp(parsed))
                        }
                    }
                }
                edit.isStringListDraft -> {
                    val trimmed = edit.buffer.trim()
                    if (trimmed.isNotEmpty()) {
                        val schema = runtime.getFeatureSchema(edit.moduleId, edit.featureId)
                        val listField = schema.field(edit.fieldKey) as? StringListField
                        val current = config.getStringList(edit.fieldKey, listField?.defaultValue ?: emptyList())
                        config.set(edit.fieldKey, current + trimmed)
                    }
                }
                else -> {
                    config.set(edit.fieldKey, edit.buffer)
                }
            }
        }
        activeTextEdit = null
        return true
    }

    fun cancelTextEdit() {
        activeTextEdit = null
        newProfileError = null
    }

    fun toggleStringListExpanded(moduleId: String, featureId: String, fieldKey: String) {
        val key = Triple(moduleId, featureId, fieldKey)
        expandedStringListKey = if (expandedStringListKey == key) null else key
    }

    fun addStringListItem(moduleId: String, featureId: String, field: StringListField, item: String) {
        val trimmed = item.trim()
        if (trimmed.isEmpty()) return
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val current = config.getStringList(field.key, field.defaultValue)
        config.set(field.key, current + trimmed)
    }

    fun removeStringListItem(moduleId: String, featureId: String, field: StringListField, index: Int) {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val current = config.getStringList(field.key, field.defaultValue).toMutableList()
        if (index in current.indices) {
            current.removeAt(index)
            config.set(field.key, current.toList())
        }
    }

    fun beginKeybindCapture(moduleId: String, featureId: String, field: KeybindField) {
        activeTextEdit = null
        capturingKeybind = Triple(moduleId, featureId, field.key)
    }

    fun isCapturingKeybind(moduleId: String, featureId: String, fieldKey: String): Boolean =
        capturingKeybind == Triple(moduleId, featureId, fieldKey)

    fun handleKeybindCaptureKey(keyCode: Int): Boolean {
        val cap = capturingKeybind ?: return false
        // Escape cancels capture WITHOUT modifying existing bind!
        val isEscape = keyCode == 41 || keyCode == 256
        if (isEscape) {
            capturingKeybind = null
            return true
        }
        val config = runtime.getFeatureConfig(cap.first, cap.second)
        if (config != null) {
            // Backspace (42/259) or Delete (76/261) explicitly clears keybind to None (-1)
            val isClearKey = keyCode == 42 || keyCode == 76 || keyCode == 259 || keyCode == 261
            val value = if (isClearKey) -1 else keyCode
            config.set(cap.third, value)
        }
        capturingKeybind = null
        return true
    }

    fun handleKeybindCaptureMouse(sdlButton: Int): Boolean {
        val cap = capturingKeybind ?: return false
        // Ignore left-click (1) so clicking elsewhere doesn't bind Left Mouse; support Middle (2), Mouse4 (4), Mouse5 (5), etc.
        if (sdlButton == UiInputMapping.SDL_MOUSE_LEFT) {
            capturingKeybind = null
            return true
        }
        if (sdlButton == UiInputMapping.SDL_MOUSE_RIGHT) {
            // Right-click clears the bind cleanly
            runtime.getFeatureConfig(cap.first, cap.second)?.set(cap.third, -1)
            capturingKeybind = null
            return true
        }
        val encoded = -100 - sdlButton
        runtime.getFeatureConfig(cap.first, cap.second)?.set(cap.third, encoded)
        capturingKeybind = null
        return true
    }

    fun cancelTransientEditors() {
        activeTextEdit = null
        capturingKeybind = null
    }

    // --- General -> ClickGUI Theme controls ---

    fun selectAccentColor(rgb: Int) {
        val cur = runtime.currentConfig()
        runtime.updateUiTint(cur.copy(accentRgb = rgb and 0x00FFFFFF))
    }

    fun setSurfaceTintIntensity(value: Double) {
        val cur = runtime.currentConfig()
        runtime.updateUiTint(cur.copy(surfaceTintIntensity = value.coerceIn(0.0, 1.0)))
    }

    fun setPanelOpacity(value: Double) {
        val cur = runtime.currentConfig()
        runtime.updateUiTint(cur.copy(panelOpacity = value.coerceIn(0.55, 1.0)))
    }

    fun toggleTintModuleHuds() {
        val cur = runtime.currentConfig()
        runtime.updateUiTint(cur.copy(tintModuleHuds = !cur.tintModuleHuds))
    }

    fun cycleProfile() {
        val list = runtime.availableProfiles()
        if (list.isEmpty()) return
        val idx = list.indexOf(runtime.activeProfileName)
        val next = list[(idx + 1) % list.size]
        runtime.switchProfile(next)
    }

    companion object {
        const val FEATURE_TOGGLE_KEYBIND_CONFIG_KEY: String = "_strata_toggle_keybind"
        val SCALE_PRESETS: List<Double> = listOf(0.65, 0.75, 0.85, 1.0, 1.15)
        val SOUND_PRESETS: List<String> = listOf(
            "minecraft:entity.experience_orb.pickup",
            "minecraft:block.note_block.pling",
            "minecraft:block.note_block.harp",
            "minecraft:entity.arrow.hit_player",
            "minecraft:block.anvil.land",
            "minecraft:ui.button.click",
        )
        val COLOR_FIELD_PALETTE: List<Int> = listOf(
            0xFF5B9CF6.toInt(),
            0xFFA371F7.toInt(),
            0xFF3FB950.toInt(),
            0xFFF59E0B.toInt(),
            0xFFF472B6.toInt(),
            0xFFF85149.toInt(),
            0xFF22D3EE.toInt(),
            0xFFFFFFFF.toInt(),
        )
    }
}
