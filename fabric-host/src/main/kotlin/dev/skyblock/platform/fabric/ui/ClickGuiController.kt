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
    FAVORITES,
    HUD,
}

enum class ThemeMaterialPreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val accentRgb: Int,
    val surfaceTint: Double,
    val panelOpacity: Double,
) {
    OBSIDIAN_GLASS("obsidian", "Obsidian Glass", "Deep cobalt glass", 0x5B9CF6, 0.22, 0.92),
    MIDNIGHT_FROST("frost", "Midnight Frost", "Translucent blur", 0x38BDF8, 0.26, 0.66),
    CARBON_OLED("carbon", "Carbon OLED", "High-contrast dark", 0xA371F7, 0.10, 0.98),
    SLATE_STUDIO("slate", "Slate Studio", "Balanced studio", 0x3FB950, 0.16, 0.88),
}

enum class KeybindFilterMode(val label: String) {
    ALL("All"),
    KEYBOARD("Keyboard"),
    MOUSE("Mouse"),
    CONFLICTS("Conflicts"),
}

data class KeybindAuditEntry(
    val moduleId: String,
    val featureId: String,
    val featureName: String,
    val fieldKey: String,
    val bindLabel: String,
    val isActionBind: Boolean,
    val keyCode: Int,
    val conflictsWith: List<String>,
)

data class CommandPaletteEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val badge: String,
    val icon: UiIcon,
    val accentArgb: Int? = null,
    val onExecute: () -> Unit,
)

data class UiToast(
    val id: Int,
    val message: String,
    val accentArgb: Int,
    val expiresAtMs: Long,
    val undoLabel: String? = null,
    val onUndo: (() -> Unit)? = null,
)

data class ConfigUndoSnapshot(
    val moduleId: String,
    val featureId: String,
    val label: String,
    val previousValues: Map<String, Any>,
)

data class CatalogFeatureRow(
    val featureId: String,
    val displayName: String,
    val canonical: Boolean,
    val installedModuleId: String?,
    val providerLabel: String,
    val enabled: Boolean,
    val keybindLabel: String?,
    val keybindCode: Int = -1,
    val commitSha: String?,
    val hasHudAnchor: Boolean,
    val description: String = "",
    val hasSettings: Boolean = false,
    val matchedByNestedField: Boolean = false,
    val matchedFieldLabels: List<String> = emptyList(),
    val category: FeatureCategory = FeatureCategory.GENERAL,
    val searchMatchSnippet: String? = null,
    val inactiveCanonicalProvider: Boolean = false,
    val favorite: Boolean = false,
    val matchedKeybindBadge: String? = null,
    val keybindConflicts: List<String> = emptyList(),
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
    val isProfileRenameDraft: Boolean = false,
    val renameTargetProfile: String? = null,
    val isProfileImportDraft: Boolean = false,
    var caretIndex: Int = buffer.length,
    var selectAll: Boolean = false,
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
    val searchCaret: UiCaretState = UiCaretState()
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
    var pendingConflictKeyCode: Int? = null
        private set
    var pendingConflictTargets: List<String> = emptyList()
        private set
    var keybindsFilter: KeybindFilterMode = KeybindFilterMode.ALL
    var expandedMultiCheckboxKey: Triple<String, String, String>? = null
    var expandedStringListKey: Triple<String, String, String>? = null

    var modulesOverlayOpen: Boolean = false
    var devConsoleOpen: Boolean = false
    var themeViewOpen: Boolean = false
    var keybindsViewOpen: Boolean = false
    var profilePopoverOpen: Boolean = false
    var commandPaletteOpen: Boolean = false
    var commandPaletteQuery: String = ""
    val commandPaletteCaret: UiCaretState = UiCaretState()
    var commandPaletteSelectedIdx: Int = 0
    var inspectorSearchQuery: String = ""
    val inspectorSearchCaret: UiCaretState = UiCaretState()
    var inspectorSearchFocused: Boolean = false
    var keybindsSearchQuery: String = ""
    val keybindsSearchCaret: UiCaretState = UiCaretState()
    var keybindsSearchFocused: Boolean = false
    var focusedCardIndex: Int = -1
    var pendingConfirmDeleteProfile: String? = null
    var pendingConfirmDeleteProfileExpiresAtMs: Long = 0L
    var pendingConfirmResetFeature: Pair<String, String>? = null
    var pendingConfirmResetExpiresAtMs: Long = 0L
    var newProfileError: String? = null
    var devOverlayVisible: Boolean = runtime.getUiPreference("dev.hudOverlayVisible")?.toBooleanStrictOrNull() ?: false
    var reducedMotion: Boolean = (runtime.getUiPreference("ui.reducedMotion") == "true").also { UiMotionEngine.reducedMotion = it }
    var useRaijinHudFont: Boolean
        get() = runtime.globalUseRaijinHudFont
        set(value) {
            runtime.globalUseRaijinHudFont = value
            dev.skyblock.platform.fabric.adapter.FabricHudRenderContext2D.useRaijinHudFont = value
        }
    var invisibleHudBackgrounds: Boolean
        get() = runtime.globalInvisibleHudBackgrounds
        set(value) {
            runtime.globalInvisibleHudBackgrounds = value
        }
    var mapBorderOnInvisible: Boolean
        get() = runtime.globalMapBorderOnInvisible
        set(value) {
            runtime.globalMapBorderOnInvisible = value
        }
    var activeThemePresetId: String = runtime.getUiPreference("theme.preset") ?: ThemeMaterialPreset.OBSIDIAN_GLASS.id

    init {
        dev.skyblock.platform.fabric.adapter.FabricHudRenderContext2D.useRaijinHudFont = runtime.globalUseRaijinHudFont
    }
    val recentColors: MutableList<Int> = loadRecentColors()

    private val configUndoStack = ArrayDeque<ConfigUndoSnapshot>()
    private val toastQueue = mutableListOf<UiToast>()
    private var toastSeq = 0

    private fun loadRecentColors(): MutableList<Int> {
        val raw = runtime.getUiPreference("colorpicker.recent") ?: return mutableListOf()
        return raw.split(',')
            .mapNotNull { it.trim().toLongOrNull(16)?.toInt() }
            .distinct()
            .take(8)
            .toMutableList()
    }

    fun recordRecentColor(argb: Int) {
        recentColors.remove(argb)
        recentColors.add(0, argb)
        while (recentColors.size > 8) recentColors.removeAt(recentColors.lastIndex)
        runtime.setUiPreference("colorpicker.recent", recentColors.joinToString(",") { String.format("%08X", it) })
    }

    fun showToast(
        message: String,
        accentArgb: Int = runtime.currentTokens().accentColor,
        durationMs: Long = 3500L,
        undoLabel: String? = null,
        onUndo: (() -> Unit)? = null,
    ) {
        val now = System.currentTimeMillis()
        toastQueue.removeAll { it.expiresAtMs <= now || it.message == message }
        if (message.startsWith("Applied ") && message.endsWith(" preset")) {
            toastQueue.removeAll { it.message.startsWith("Applied ") && it.message.endsWith(" preset") }
        }
        toastQueue.add(UiToast(++toastSeq, message, accentArgb, now + durationMs, undoLabel, onUndo))
        while (toastQueue.size > 2) toastQueue.removeAt(0)
    }

    fun activeToasts(nowMs: Long = System.currentTimeMillis()): List<UiToast> {
        toastQueue.removeAll { it.expiresAtMs <= nowMs }
        return toastQueue.toList()
    }

    fun dismissToast(id: Int) {
        toastQueue.removeAll { it.id == id }
    }

    fun armConfirmResetFeature(moduleId: String, featureId: String, nowMs: Long = System.currentTimeMillis()) {
        pendingConfirmResetFeature = moduleId to featureId
        pendingConfirmResetExpiresAtMs = nowMs + 4000L
    }

    fun isConfirmResetFeatureArmed(moduleId: String, featureId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (pendingConfirmResetExpiresAtMs > 0L && nowMs > pendingConfirmResetExpiresAtMs) {
            pendingConfirmResetFeature = null
            pendingConfirmResetExpiresAtMs = 0L
        }
        return pendingConfirmResetFeature == (moduleId to featureId)
    }

    fun clearPendingResetFeature() {
        pendingConfirmResetFeature = null
        pendingConfirmResetExpiresAtMs = 0L
    }

    fun pushConfigUndoSnapshot(moduleId: String, featureId: String, label: String) {
        val cfg = runtime.getFeatureConfig(moduleId, featureId) ?: return
        configUndoStack.addLast(ConfigUndoSnapshot(moduleId, featureId, label, cfg.snapshot()))
        while (configUndoStack.size > 30) configUndoStack.removeFirst()
    }

    fun canUndoConfig(): Boolean = configUndoStack.isNotEmpty()

    fun undoLastConfigChange(): Boolean {
        val snap = configUndoStack.removeLastOrNull() ?: return false
        val cfg = runtime.getFeatureConfig(snap.moduleId, snap.featureId) ?: return false
        val schema = runtime.getFeatureSchema(snap.moduleId, snap.featureId)
        for (field in schema.fields) {
            val prev = snap.previousValues[field.key]
            if (prev != null) {
                cfg.set(field.key, prev)
            } else {
                val def = field.defaultValue
                if (def != null && def != Unit) cfg.set(field.key, def)
            }
        }
        val prevToggle = snap.previousValues[FEATURE_TOGGLE_KEYBIND_CONFIG_KEY]
        if (prevToggle is Int) {
            cfg.set(FEATURE_TOGGLE_KEYBIND_CONFIG_KEY, prevToggle)
        } else {
            cfg.set(FEATURE_TOGGLE_KEYBIND_CONFIG_KEY, PlatformRuntime.UNSET_KEYBIND_SENTINEL)
        }
        showToast("Undid ${snap.label}", 0xFF3FB950.toInt())
        return true
    }

    fun toggleReducedMotion() {
        reducedMotion = !reducedMotion
        UiMotionEngine.reducedMotion = reducedMotion
        runtime.setUiPreference("ui.reducedMotion", reducedMotion.toString())
        showToast(if (reducedMotion) "Reduced Motion enabled" else "Smooth Motion enabled")
    }

    fun toggleRaijinHudFont() {
        useRaijinHudFont = !useRaijinHudFont
        runtime.globalUseRaijinHudFont = useRaijinHudFont
        dev.skyblock.platform.fabric.adapter.FabricHudRenderContext2D.useRaijinHudFont = useRaijinHudFont
        showToast(if (useRaijinHudFont) "HUD Font: Raijin Inter" else "HUD Font: Texture Pack")
    }

    fun toggleInvisibleHudBackgrounds() {
        invisibleHudBackgrounds = !invisibleHudBackgrounds
        runtime.globalInvisibleHudBackgrounds = invisibleHudBackgrounds
        showToast(if (invisibleHudBackgrounds) "HUD Backgrounds: Invisible" else "HUD Backgrounds: Glass Cards")
    }

    fun toggleMapBorderOnInvisible() {
        mapBorderOnInvisible = !mapBorderOnInvisible
        runtime.globalMapBorderOnInvisible = mapBorderOnInvisible
        showToast(if (mapBorderOnInvisible) "Map HUD Border: Enabled" else "Map HUD Border: Hidden")
    }

    fun applyThemePreset(preset: ThemeMaterialPreset) {
        activeThemePresetId = preset.id
        runtime.setUiPreference("theme.preset", preset.id)
        val cur = runtime.currentConfig()
        runtime.updateUiTint(
            cur.copy(
                accentRgb = preset.accentRgb,
                surfaceTintIntensity = preset.surfaceTint,
                panelOpacity = preset.panelOpacity,
            )
        )
        showToast("Applied ${preset.label} preset", 0xFF000000.toInt() or preset.accentRgb)
    }

    fun openCommandPalette() {
        endActiveDrag()
        closePopovers()
        cancelTransientEditors()
        commandPaletteOpen = true
        commandPaletteQuery = ""
        commandPaletteSelectedIdx = 0
    }

    fun closeCommandPalette() {
        commandPaletteOpen = false
        commandPaletteQuery = ""
        commandPaletteSelectedIdx = 0
    }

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
    var keybindsScrollOffset: Int = 0
    var keybindsMaxScroll: Int = 0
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

    private fun normalizedBaseScale(mcGuiScale: Int): Double = when (mcGuiScale.coerceAtLeast(1)) {
        1 -> 1.0
        2 -> 1.0
        3 -> 2.0 / 3.0
        else -> (2.0 / mcGuiScale.toDouble()).coerceIn(0.45, 0.72)
    }

    fun resolvedScale(mcGuiScale: Int = 2): Double {
        // Normalize across Minecraft GUI scales 2, 3, and 4 so neither Auto nor 1.0x ever explodes
        // into an oversized single-column window at Scale 3 or 4.
        val base = normalizedBaseScale(mcGuiScale)
        return if (autoScale) {
            base
        } else {
            (base * clickGuiScale.coerceIn(0.55, 1.25)).coerceIn(0.42, 1.25)
        }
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
        keybindsViewOpen = false
        profilePopoverOpen = false
        commandPaletteOpen = false
        expandedFeatureKey = moduleId to featureId
        inspectorScrollOffset = 0
        inspectorSearchQuery = ""
        inspectorSearchFocused = false
        clearPendingResetFeature()
    }

    fun focusModuleFeatures(moduleId: String) {
        endActiveDrag()
        closePopovers()
        cancelTransientEditors()
        modulesOverlayOpen = false
        devConsoleOpen = false
        themeViewOpen = false
        keybindsViewOpen = false
        profilePopoverOpen = false
        commandPaletteOpen = false
        searchQuery = ""
        selectedCategory = null
        featureFilter = FeatureListFilter.ALL
        moduleFilterId = moduleId
        expandedFeatureKey = null
        mainScrollOffset = 0
        focusedCardIndex = -1
        val mod = runtime.getModule(moduleId)
        if (mod != null && mod.featuresById.size == 1) {
            val fid = mod.featuresById.keys.first()
            expandedFeatureKey = moduleId to fid
            inspectorScrollOffset = 0
            moduleFilterId = null
        }
    }

    private fun searchRelevanceRank(row: CatalogFeatureRow, queryLower: String): Int {
        val title = row.displayName.lowercase()
        if (title.startsWith(queryLower)) return 0
        if (title.split(' ', '-', '_', '/').any { it.startsWith(queryLower) }) return 1
        if (title.contains(queryLower)) return 2
        if (row.description.lowercase().contains(queryLower)) return 3
        if (row.matchedFieldLabels.isNotEmpty() || row.matchedKeybindBadge != null) return 4
        if (row.featureId.lowercase().contains(queryLower)) return 5
        if (row.category.displayName.lowercase().contains(queryLower)) return 6
        return 7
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
        val filtered = all.filter { row ->
            val catOk = selectedCategory == null || row.category == selectedCategory
            val filterOk = when (featureFilter) {
                FeatureListFilter.ALL -> true
                FeatureListFilter.ENABLED -> row.enabled
                FeatureListFilter.FAVORITES -> row.favorite
                FeatureListFilter.HUD -> row.hasHudAnchor
            }
            catOk && filterOk
        }
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) return filtered
        return filtered.sortedWith(
            compareBy<CatalogFeatureRow> { searchRelevanceRank(it, q) }
                .thenBy { it.displayName.lowercase() }
        )
    }

    fun scrollKeybinds(deltaSteps: Double): Boolean {
        if (keybindsMaxScroll <= 0) return false
        val stepPx = (-deltaSteps * 22.0).roundToInt()
        val before = keybindsScrollOffset
        keybindsScrollOffset = (keybindsScrollOffset + stepPx).coerceIn(0, keybindsMaxScroll)
        return keybindsScrollOffset != before
    }

    fun cleanDisplayName(raw: String): String {
        val parenIdx = raw.indexOf(" (")
        return if (parenIdx >= 6 && raw.length > 26 && raw.endsWith(")")) {
            raw.substring(0, parenIdx).trim()
        } else {
            raw.trim()
        }
    }

    fun cleanDescription(rawName: String, rawDesc: String): String {
        val base = rawDesc.trim()
        val parenIdx = rawName.indexOf(" (")
        if (parenIdx >= 6 && rawName.length > 26 && rawName.endsWith(")")) {
            val inner = rawName.substring(parenIdx + 2, rawName.length - 1).trim()
            if (base.isEmpty()) return inner
            if (!base.contains(inner, ignoreCase = true)) return "$base ($inner)"
        }
        return base
    }

    fun toggleFavorite(row: CatalogFeatureRow): Boolean {
        val modId = row.installedModuleId ?: return false
        val nowFav = runtime.toggleFavoriteFeature(modId, row.featureId)
        showToast(if (nowFav) "Pinned ${row.displayName} to Favorites" else "Removed ${row.displayName} from Favorites")
        return nowFav
    }

    fun isFieldModified(moduleId: String, featureId: String, field: dev.skyblock.platform.sdk.ConfigField<*>): Boolean {
        val cfg = runtime.getFeatureConfig(moduleId, featureId) ?: return false
        val def = if (field is KeybindField) {
            PlatformRuntime.normalizeLegacyKeybindDefault(field.label, field.defaultValue)
        } else {
            field.defaultValue
        }
        if (def == null || def == Unit) return false
        val cur = cfg.snapshot()[field.key] ?: return false
        return cur != def
    }

    fun allKeybindEntries(): List<KeybindAuditEntry> {
        val raw = mutableListOf<KeybindAuditEntry>()
        for (mod in runtime.loadedModules()) {
            for (feature in mod.featuresById.values) {
                val fid = feature.descriptor.id
                val canonical = CanonicalSlots.find(fid)
                if (canonical != null && runtime.activeProviderForSlot(canonical.id) != mod.manifest.id) continue
                val fName = cleanDisplayName(canonical?.displayName ?: feature.descriptor.name)
                val cfg = runtime.getFeatureConfig(mod.manifest.id, fid)
                val schema = runtime.getFeatureSchema(mod.manifest.id, fid)
                val kbFields = schema.fields.filterIsInstance<KeybindField>()

                // 1. Feature toggle bind (shared canonical helper with Inspector & runtime dispatch!)
                val toggleCode = runtime.resolveFeatureToggleKeyCode(mod.manifest.id, fid)
                if (toggleCode > 0 || toggleCode in -108..-101) {
                    raw.add(
                        KeybindAuditEntry(
                            moduleId = mod.manifest.id,
                            featureId = fid,
                            featureName = fName,
                            fieldKey = FEATURE_TOGGLE_KEYBIND_CONFIG_KEY,
                            bindLabel = "Toggle Feature",
                            isActionBind = false,
                            keyCode = toggleCode,
                            conflictsWith = emptyList(),
                        )
                    )
                }

                // 2. Explicit action KeybindFields (normalized to canonical SDL3 scancodes & clean display labels)
                for (kf in kbFields) {
                    val canonicalDefault = PlatformRuntime.normalizeLegacyKeybindDefault(kf.label, kf.defaultValue)
                    val code = cfg?.getKeybind(kf.key, canonicalDefault) ?: canonicalDefault
                    raw.add(
                        KeybindAuditEntry(
                            moduleId = mod.manifest.id,
                            featureId = fid,
                            featureName = fName,
                            fieldKey = kf.key,
                            bindLabel = PlatformRuntime.cleanKeybindLabel(kf.label),
                            isActionBind = true,
                            keyCode = code,
                            conflictsWith = emptyList(),
                        )
                    )
                }
            }
        }
        val byCode = raw.filter { it.keyCode > 0 || it.keyCode in -108..-101 }.groupBy { it.keyCode }
        return raw.map { entry ->
            val peers = byCode[entry.keyCode].orEmpty()
                .filter { it.moduleId != entry.moduleId || it.featureId != entry.featureId || it.fieldKey != entry.fieldKey }
                .map { if (it.isActionBind) "${it.featureName} (${it.bindLabel})" else it.featureName }
                .distinct()
            entry.copy(conflictsWith = peers)
        }
    }

    fun keybindConflictCount(): Int = allKeybindEntries().count { it.conflictsWith.isNotEmpty() }

    fun commandPaletteItems(
        onOpenHudEditor: () -> Unit,
        devController: DevOverlayController?,
    ): List<CommandPaletteEntry> {
        val q = commandPaletteQuery.trim().lowercase()
        val items = mutableListOf<CommandPaletteEntry>()

        // Workspace views & quick actions
        val actions = listOf(
            CommandPaletteEntry("act:hud", "Open HUD Editor", "Position, snap, and scale live HUD widgets", "View", UiIcon.LAYOUT) {
                closeCommandPalette(); onOpenHudEditor()
            },
            CommandPaletteEntry("act:theme", "Open Theme & Scale Studio", "Material presets, accent color, opacity, HUD font", "View", UiIcon.PALETTE) {
                closeCommandPalette(); modulesOverlayOpen = false; devConsoleOpen = false; keybindsViewOpen = false; expandedFeatureKey = null; themeViewOpen = true
            },
            CommandPaletteEntry("act:keybinds", "Open Global Keybinds", "Audit all bindings and resolve conflicts", "View", UiIcon.KEYBIND) {
                closeCommandPalette(); modulesOverlayOpen = false; devConsoleOpen = false; themeViewOpen = false; expandedFeatureKey = null; keybindsViewOpen = true
            },
            CommandPaletteEntry("act:modules", "Open Modules Manager", "Installed modules, permissions, and registry", "View", UiIcon.PACKAGES) {
                closeCommandPalette(); devConsoleOpen = false; themeViewOpen = false; keybindsViewOpen = false; expandedFeatureKey = null; modulesOverlayOpen = true
            },
            CommandPaletteEntry("act:dev", "Open Dev & Profiler", "Live FPS sparkline, feature timings, diagnostics", "View", UiIcon.TERMINAL) {
                closeCommandPalette(); modulesOverlayOpen = false; themeViewOpen = false; keybindsViewOpen = false; expandedFeatureKey = null; devConsoleOpen = true
            },
            CommandPaletteEntry("act:reload", "Hot Reload Active Dev Module", "Compile-safe sandboxed module reload", "Action", UiIcon.RELOAD) {
                closeCommandPalette()
                val ok = devController?.reloadActiveDevModule() == true
                showToast(devController?.lastConsoleStatus ?: if (ok) "Reloaded active module" else "No reloadable module found")
            },
            CommandPaletteEntry("act:save", "Save Raijin Config Now", "Flush all profiles and settings to disk", "Action", UiIcon.CHECK) {
                closeCommandPalette(); runtime.saveConfigAsync(); showToast("Saved raijin-config.json", 0xFF3FB950.toInt())
            },
            CommandPaletteEntry("act:motion", if (reducedMotion) "Enable Smooth Motion" else "Enable Reduced Motion", "Toggle spring UI transitions", "Action", UiIcon.SPARKLES) {
                closeCommandPalette(); toggleReducedMotion()
            },
            CommandPaletteEntry(
                "act:hud_font",
                if (useRaijinHudFont) "Use Texture Pack HUD Font" else "Use Raijin Inter HUD Font",
                "Switch global HUD typography between Inter and resource pack font",
                "HUD",
                UiIcon.CAT_HUD,
            ) {
                closeCommandPalette(); toggleRaijinHudFont()
            },
            CommandPaletteEntry(
                "act:hud_bg",
                if (invisibleHudBackgrounds) "Show HUD Card Backgrounds" else "Hide HUD Card Backgrounds (Invisible)",
                "Toggle invisible HUD backgrounds across all widgets",
                "HUD",
                UiIcon.LAYOUT,
            ) {
                closeCommandPalette(); toggleInvisibleHudBackgrounds()
            },
            CommandPaletteEntry(
                "act:hud_map_border",
                if (mapBorderOnInvisible) "Hide Map Border on Invisible HUDs" else "Keep Map Border on Invisible HUDs",
                "Outline map HUD widgets when backgrounds are invisible",
                "HUD",
                UiIcon.LAYOUT,
            ) {
                closeCommandPalette(); toggleMapBorderOnInvisible()
            },
        )
        for (a in actions) {
            if (q.isEmpty() || a.title.lowercase().contains(q) || a.subtitle.lowercase().contains(q) || a.badge.lowercase().contains(q)) {
                items.add(a)
            }
        }

        // Profiles
        for (profile in runtime.availableProfiles()) {
            val active = profile == runtime.activeProfileName
            if (q.isEmpty() || profile.lowercase().contains(q) || "profile".contains(q)) {
                items.add(
                    CommandPaletteEntry(
                        id = "prof:$profile",
                        title = "Switch Profile: $profile",
                        subtitle = "${runtime.profileEnabledCount(profile)} enabled features${if (active) " · Active" else ""}",
                        badge = "Profile",
                        icon = UiIcon.USER,
                    ) {
                        closeCommandPalette()
                        runtime.switchProfile(profile)
                        showToast("Switched to profile $profile")
                    }
                )
            }
        }

        // Features (inspect or toggle)
        for (cat in FeatureCategory.entries) {
            for (row in rowsForCategory(cat)) {
                val modId = row.installedModuleId ?: continue
                val matchFeature = q.isEmpty() ||
                    row.displayName.lowercase().contains(q) ||
                    row.description.lowercase().contains(q) ||
                    (row.keybindLabel?.lowercase()?.contains(q) == true) ||
                    row.featureId.lowercase().contains(q)
                if (matchFeature) {
                    items.add(
                        CommandPaletteEntry(
                            id = "feat:$modId:${row.featureId}",
                            title = row.displayName,
                            subtitle = "${cat.displayName} · ${if (row.enabled) "ON" else "OFF"}${row.keybindLabel?.let { " · $it" } ?: ""}",
                            badge = if (row.enabled) "ON" else "Feature",
                            icon = UiIcon.SETTINGS,
                            accentArgb = if (row.enabled) 0xFF3FB950.toInt() else null,
                        ) {
                            closeCommandPalette()
                            openFeatureInspector(modId, row.featureId)
                        }
                    )
                }
                if (q.length >= 2) {
                    val schema = runtime.getFeatureSchema(modId, row.featureId)
                    for (field in schema.fields) {
                        if (field.label.lowercase().contains(q) || field.key.lowercase().contains(q)) {
                            items.add(
                                CommandPaletteEntry(
                                    id = "field:$modId:${row.featureId}:${field.key}",
                                    title = "${row.displayName} / ${field.label}",
                                    subtitle = field.description.ifBlank { "Open setting in ${row.displayName}" },
                                    badge = "Setting",
                                    icon = UiIcon.FILTER,
                                ) {
                                    closeCommandPalette()
                                    openFeatureInspector(modId, row.featureId)
                                    inspectorSearchQuery = field.label
                                }
                            )
                        }
                    }
                }
            }
        }

        return items.take(24)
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
                keybindCode = liveKeybindCode(moduleId, fid, feature.descriptor.defaultKeybind),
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
        capturingKeybind != null -> UiClickLayer.KEYBIND_MODAL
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

    fun liveKeybindCode(moduleId: String?, featureId: String, defaultBind: String? = null): Int {
        if (moduleId != null) {
            val cfg = runtime.getFeatureConfig(moduleId, featureId)
            val customToggle = cfg?.getKeybind(FEATURE_TOGGLE_KEYBIND_CONFIG_KEY, -9999)
            if (customToggle != null && customToggle != -9999) {
                return customToggle
            }
            val schema = runtime.getFeatureSchema(moduleId, featureId)
            val kbField = schema.fields.filterIsInstance<KeybindField>().firstOrNull()
            if (kbField != null) {
                val canonicalDefault = PlatformRuntime.normalizeLegacyKeybindDefault(kbField.label, kbField.defaultValue)
                return cfg?.getKeybind(kbField.key, canonicalDefault) ?: canonicalDefault
            }
        }
        return PlatformRuntime.parseDefaultKeybindName(defaultBind)
    }

    fun liveKeybindLabel(moduleId: String?, featureId: String, defaultBind: String? = null): String? {
        val code = liveKeybindCode(moduleId, featureId, defaultBind)
        if (UiTextUtils.isBoundKeyCode(code)) {
            return UiTextUtils.formatKeybindChipLabel(code)
        }
        return null
    }

    fun primaryKeybindConfigKey(moduleId: String, featureId: String): String =
        FEATURE_TOGGLE_KEYBIND_CONFIG_KEY

    fun beginFeatureToggleKeybindCapture(moduleId: String, featureId: String) {
        activeTextEdit = null
        clearPendingConflict()
        capturingKeybind = Triple(moduleId, featureId, FEATURE_TOGGLE_KEYBIND_CONFIG_KEY)
    }

    fun beginKeybindCaptureByKey(moduleId: String, featureId: String, fieldKey: String) {
        activeTextEdit = null
        clearPendingConflict()
        capturingKeybind = Triple(moduleId, featureId, fieldKey)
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

    private fun matchingKeybindLabel(moduleId: String?, featureId: String, keybindLabel: String?, query: String): String? {
        if (query.isEmpty()) return null
        val q = query.trim().lowercase()
        val stripped = q.removePrefix("key ").removePrefix("key:").trim()
        fun matchesKeyName(label: String): Boolean {
            val l = label.lowercase()
            return l.contains(q) || ("key $l").contains(q) || (stripped.isNotEmpty() && l == stripped)
        }
        if (!keybindLabel.isNullOrBlank() && matchesKeyName(keybindLabel)) {
            return "Key: $keybindLabel"
        }
        if (moduleId != null) {
            val cfg = runtime.getFeatureConfig(moduleId, featureId)
            val schema = runtime.getFeatureSchema(moduleId, featureId)
            for (kf in schema.fields.filterIsInstance<KeybindField>()) {
                val code = cfg?.getKeybind(kf.key, kf.defaultValue) ?: kf.defaultValue
                val formatted = UiTextUtils.formatKeyCode(code)
                if (formatted != "None" && matchesKeyName(formatted)) {
                    return "Key: $formatted"
                }
            }
        }
        return null
    }

    private fun matchingFieldLabels(moduleId: String, featureId: String): List<String> {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val schema = runtime.getFeatureSchema(moduleId, featureId)
        val cfg = runtime.getFeatureConfig(moduleId, featureId)
        val out = mutableListOf<String>()
        for (field in schema.fields) {
            val kbMatch = field is KeybindField && run {
                val code = cfg?.getKeybind(field.key, field.defaultValue) ?: field.defaultValue
                val formatted = UiTextUtils.formatKeyCode(code)
                formatted != "None" && (formatted.lowercase().contains(q) || "key ${formatted.lowercase()}".contains(q))
            }
            if (kbMatch ||
                field.label.lowercase().contains(q) ||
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
        val favs = runtime.favoriteFeatures()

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
            val rawName = slot.displayName
            val rawDesc = modRecord?.featuresById?.get(slot.id)?.descriptor?.description.orEmpty().ifBlank { slot.description }
            val displayName = cleanDisplayName(rawName)
            val featureDesc = cleanDescription(rawName, rawDesc)
            val hasSettings = activeModId != null && (
                runtime.getFeatureSchema(activeModId, slot.id).fields.isNotEmpty() ||
                    availableProviderCount(slot.id) > 1 ||
                    slot.sharedHudAnchors.isNotEmpty()
                )
            val matchedLabels = if (activeModId != null && query.isNotEmpty()) matchingFieldLabels(activeModId, slot.id) else emptyList()
            val kbBadge = matchingKeybindLabel(activeModId, slot.id, keybind, query)
            val row = CatalogFeatureRow(
                featureId = slot.id,
                displayName = displayName,
                canonical = true,
                installedModuleId = activeModId,
                providerLabel = modRecord?.manifest?.name?.substringBefore(' ') ?: "+ Get",
                enabled = enabled,
                keybindLabel = keybind,
                keybindCode = liveKeybindCode(activeModId, slot.id, modRecord?.featuresById?.get(slot.id)?.descriptor?.defaultKeybind),
                commitSha = modRecord?.commitSha,
                hasHudAnchor = slot.sharedHudAnchors.isNotEmpty(),
                description = featureDesc,
                hasSettings = hasSettings,
                matchedByNestedField = matchedLabels.isNotEmpty(),
                matchedFieldLabels = matchedLabels,
                category = category,
                searchMatchSnippet = buildSearchSnippet(displayName, featureDesc, slot.id, query),
                favorite = activeModId != null && "$activeModId:${slot.id}" in favs,
                matchedKeybindBadge = kbBadge,
            )
            if (matchesSearch(row, query) || matchedLabels.isNotEmpty() || kbBadge != null) {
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
                val keybind = liveKeybindLabel(mod.manifest.id, feature.descriptor.id, feature.descriptor.defaultKeybind)
                val displayName = cleanDisplayName(feature.descriptor.name)
                val desc = cleanDescription(feature.descriptor.name, feature.descriptor.description)
                val matchedLabels = if (query.isNotEmpty()) matchingFieldLabels(mod.manifest.id, feature.descriptor.id) else emptyList()
                val kbBadge = matchingKeybindLabel(mod.manifest.id, feature.descriptor.id, keybind, query)
                val row = CatalogFeatureRow(
                    featureId = feature.descriptor.id,
                    displayName = displayName,
                    canonical = false,
                    installedModuleId = mod.manifest.id,
                    providerLabel = mod.manifest.name.substringBefore(' '),
                    enabled = enabled,
                    keybindLabel = keybind,
                    keybindCode = liveKeybindCode(mod.manifest.id, feature.descriptor.id, feature.descriptor.defaultKeybind),
                    commitSha = mod.commitSha,
                    hasHudAnchor = feature.descriptor.hudAnchors.isNotEmpty(),
                    description = desc,
                    hasSettings = hasSettings,
                    matchedByNestedField = matchedLabels.isNotEmpty(),
                    matchedFieldLabels = matchedLabels,
                    category = category,
                    searchMatchSnippet = buildSearchSnippet(displayName, desc, feature.descriptor.id, query),
                    favorite = "${mod.manifest.id}:${feature.descriptor.id}" in favs,
                    matchedKeybindBadge = kbBadge,
                )
                if (matchesSearch(row, query) || matchedLabels.isNotEmpty() || kbBadge != null) {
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
        colorPickerPopover?.let { recordRecentColor(it.currentArgb()) }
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
        (picker.target as? ColorPickerTarget.FeatureColor)?.let { t ->
            pushConfigUndoSnapshot(t.moduleId, t.featureId, t.field.label)
        }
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
        val maxDigits = if (picker.allowAlpha) 8 else 6
        val hexDigits = ch.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
        if (hexDigits.isEmpty()) return true
        val prev = picker.hexBuffer
        val body = prev.removePrefix("#")
        val hadHash = prev.startsWith("#")
        val bodyCaret = (picker.hexCaret.caretIndex - if (hadHash) 1 else 0).coerceIn(0, body.length)
        picker.hexCaret.caretIndex = bodyCaret
        val nextBody = picker.hexCaret.insert(body, hexDigits, maxLength = maxDigits)
        picker.hexBuffer = "#$nextBody"
        picker.hexCaret.caretIndex = nextBody.length.coerceAtMost(picker.hexCaret.caretIndex) + 1
        // Do not expand 3-digit shorthand mid-typing; commit expands shorthand on Enter/blur
        val parsed = ColorMath.parseHex(picker.hexBuffer, picker.allowAlpha, picker.alpha, allowShorthand = false)
        if (parsed != null) {
            picker.setFromArgb(parsed)
            picker.hexBuffer = "#$nextBody"
            picker.hexCaret.caretIndex = (picker.hexCaret.caretIndex).coerceIn(1, picker.hexBuffer.length)
            (picker.target as? ColorPickerTarget.FeatureColor)?.let { t ->
                pushConfigUndoSnapshot(t.moduleId, t.featureId, t.field.label)
            }
            applyColorPickerArgb(parsed)
        }
        return true
    }

    fun backspaceColorPickerHex(deleteAll: Boolean = false): Boolean {
        val picker = colorPickerPopover ?: return false
        if (!picker.hexFocused) return false
        if (deleteAll || picker.hexCaret.selectAll) {
            picker.hexBuffer = "#"
            picker.hexCaret.caretIndex = 1
            picker.hexCaret.selectAll = false
            return true
        }
        val body = picker.hexBuffer.removePrefix("#")
        val hadHash = picker.hexBuffer.startsWith("#")
        val bodyCaret = (picker.hexCaret.caretIndex - if (hadHash) 1 else 0).coerceIn(0, body.length)
        picker.hexCaret.caretIndex = bodyCaret
        val nextBody = picker.hexCaret.backspace(body)
        picker.hexBuffer = "#$nextBody"
        picker.hexCaret.caretIndex = picker.hexCaret.caretIndex + 1
        val parsed = ColorMath.parseHex(picker.hexBuffer, picker.allowAlpha, picker.alpha, allowShorthand = false)
        if (parsed != null) {
            (picker.target as? ColorPickerTarget.FeatureColor)?.let { t ->
                pushConfigUndoSnapshot(t.moduleId, t.featureId, t.field.label)
            }
            applyColorPickerArgb(parsed)
        }
        return true
    }

    fun deleteForwardColorPickerHex(): Boolean {
        val picker = colorPickerPopover ?: return false
        if (!picker.hexFocused) return false
        if (picker.hexCaret.selectAll) return backspaceColorPickerHex(deleteAll = true)
        val body = picker.hexBuffer.removePrefix("#")
        val hadHash = picker.hexBuffer.startsWith("#")
        val bodyCaret = (picker.hexCaret.caretIndex - if (hadHash) 1 else 0).coerceIn(0, body.length)
        picker.hexCaret.caretIndex = bodyCaret
        val nextBody = picker.hexCaret.deleteForward(body)
        picker.hexBuffer = "#$nextBody"
        picker.hexCaret.caretIndex = picker.hexCaret.caretIndex + 1
        val parsed = ColorMath.parseHex(picker.hexBuffer, picker.allowAlpha, picker.alpha, allowShorthand = false)
        if (parsed != null) {
            (picker.target as? ColorPickerTarget.FeatureColor)?.let { t ->
                pushConfigUndoSnapshot(t.moduleId, t.featureId, t.field.label)
            }
            applyColorPickerArgb(parsed)
        }
        return true
    }

    fun commitColorPickerHex(): Boolean {
        val picker = colorPickerPopover ?: return false
        val parsed = picker.commitOrSyncHex()
        picker.hexCaret.syncToEnd(picker.hexBuffer)
        if (parsed != null) {
            (picker.target as? ColorPickerTarget.FeatureColor)?.let { t ->
                pushConfigUndoSnapshot(t.moduleId, t.featureId, t.field.label)
            }
            applyColorPickerArgb(parsed)
        }
        return true
    }

    fun pasteColorPickerHex(clip: String): Boolean {
        val picker = colorPickerPopover ?: return false
        val parsed = picker.tryPasteHex(clip) ?: return false
        picker.hexCaret.syncToEnd(picker.hexBuffer)
        (picker.target as? ColorPickerTarget.FeatureColor)?.let { t ->
            pushConfigUndoSnapshot(t.moduleId, t.featureId, t.field.label)
        }
        applyColorPickerArgb(parsed)
        return true
    }

    fun resetColorPickerToDefault() {
        val picker = colorPickerPopover ?: return
        (picker.target as? ColorPickerTarget.FeatureColor)?.let { t ->
            pushConfigUndoSnapshot(t.moduleId, t.featureId, t.field.label)
        }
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
            val cfg = runtime.getFeatureConfig(pop.moduleId, pop.featureId) ?: return
            if (cfg.getString(pop.field.key, pop.field.defaultValue) != option) {
                pushConfigUndoSnapshot(pop.moduleId, pop.featureId, pop.field.label)
                cfg.set(pop.field.key, option)
            }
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
        val cfg = runtime.getFeatureConfig(moduleId, featureId) ?: return false
        val before = cfg.snapshot()
        val ok = runtime.resetFeatureConfigKey(moduleId, featureId, fieldKey)
        if (ok && cfg.snapshot() != before) {
            configUndoStack.addLast(ConfigUndoSnapshot(moduleId, featureId, "field reset", before))
            while (configUndoStack.size > 30) configUndoStack.removeFirst()
            showToast("Reset setting to default", undoLabel = "Undo") { undoLastConfigChange() }
        }
        return ok
    }

    fun resetAllFeatureFields(moduleId: String, featureId: String): Int {
        activeTextEdit?.let { edit ->
            if (edit.moduleId == moduleId && edit.featureId == featureId) {
                cancelTextEdit()
            }
        }
        val cfg = runtime.getFeatureConfig(moduleId, featureId) ?: return 0
        val before = cfg.snapshot()
        clearPendingResetFeature()
        val count = runtime.resetFeatureConfig(moduleId, featureId)
        if (count > 0 && cfg.snapshot() != before) {
            configUndoStack.addLast(ConfigUndoSnapshot(moduleId, featureId, "feature reset", before))
            while (configUndoStack.size > 30) configUndoStack.removeFirst()
            showToast("Reset $count settings to default", undoLabel = "Undo") { undoLastConfigChange() }
        }
        return count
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
        pushConfigUndoSnapshot(moduleId, featureId, field.label)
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
        pushConfigUndoSnapshot(moduleId, featureId, field.label)
        val current = config.getString(field.key, field.defaultValue)
        val idx = field.options.indexOf(current).coerceAtLeast(0)
        val delta = if (backward) -1 else 1
        val nextIdx = (idx + delta + field.options.size) % field.options.size
        config.set(field.key, field.options[nextIdx])
    }

    fun cycleColorField(moduleId: String, featureId: String, field: ColorField, backward: Boolean = false) {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        pushConfigUndoSnapshot(moduleId, featureId, field.label)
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
        pushConfigUndoSnapshot(moduleId, featureId, field.label)
        val current = config.getStringSet(field.key, field.defaultValue).toMutableSet()
        if (!current.add(option)) {
            current.remove(option)
        }
        config.set(field.key, current.toSet())
    }

    fun toggleAllMultiCheckbox(moduleId: String, featureId: String, field: MultiCheckboxField) {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        pushConfigUndoSnapshot(moduleId, featureId, field.label)
        val selected = config.getStringSet(field.key, field.defaultValue)
        val next = if (selected.size == field.options.size) emptySet() else field.options.toSet()
        config.set(field.key, next)
    }

    fun cycleSoundField(moduleId: String, featureId: String, field: SoundField, backward: Boolean = false): String {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return field.defaultValue
        pushConfigUndoSnapshot(moduleId, featureId, field.label)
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
        if (edit.selectAll) {
            edit.buffer = ""
            edit.caretIndex = 0
            edit.selectAll = false
        }
        val remaining = (edit.maxLength - edit.buffer.length).coerceAtLeast(0)
        if (remaining <= 0) return true
        val insert = filtered.take(remaining)
        val pos = edit.caretIndex.coerceIn(0, edit.buffer.length)
        edit.buffer = edit.buffer.substring(0, pos) + insert + edit.buffer.substring(pos)
        edit.caretIndex = pos + insert.length
        if (edit.isNewProfileDraft || edit.isProfileRenameDraft || edit.isProfileImportDraft) newProfileError = null
        return true
    }

    fun backspaceTextEdit(): Boolean {
        val edit = activeTextEdit ?: return false
        if (edit.selectAll) {
            return clearTextEditBuffer()
        }
        val pos = edit.caretIndex.coerceIn(0, edit.buffer.length)
        if (pos > 0) {
            edit.buffer = edit.buffer.substring(0, pos - 1) + edit.buffer.substring(pos)
            edit.caretIndex = pos - 1
        }
        if (edit.isNewProfileDraft || edit.isProfileRenameDraft || edit.isProfileImportDraft) newProfileError = null
        return true
    }

    fun deleteForwardTextEdit(): Boolean {
        val edit = activeTextEdit ?: return false
        if (edit.selectAll) {
            return clearTextEditBuffer()
        }
        val pos = edit.caretIndex.coerceIn(0, edit.buffer.length)
        if (pos < edit.buffer.length) {
            edit.buffer = edit.buffer.substring(0, pos) + edit.buffer.substring(pos + 1)
        }
        if (edit.isNewProfileDraft || edit.isProfileRenameDraft || edit.isProfileImportDraft) newProfileError = null
        return true
    }

    fun clearTextEditBuffer(): Boolean {
        val edit = activeTextEdit ?: return false
        edit.buffer = ""
        edit.caretIndex = 0
        edit.selectAll = false
        if (edit.isNewProfileDraft || edit.isProfileRenameDraft || edit.isProfileImportDraft) newProfileError = null
        return true
    }

    fun moveTextEditCaret(delta: Int): Boolean {
        val edit = activeTextEdit ?: return false
        edit.selectAll = false
        edit.caretIndex = (edit.caretIndex + delta).coerceIn(0, edit.buffer.length)
        return true
    }

    fun moveTextEditCaretToEdge(end: Boolean): Boolean {
        val edit = activeTextEdit ?: return false
        edit.selectAll = false
        edit.caretIndex = if (end) edit.buffer.length else 0
        return true
    }

    fun selectAllTextEdit(): Boolean {
        val edit = activeTextEdit ?: return false
        edit.selectAll = edit.buffer.isNotEmpty()
        edit.caretIndex = edit.buffer.length
        return true
    }

    fun beginNewProfileEdit() {
        capturingKeybind = null
        clearPendingDeleteProfile()
        newProfileError = null
        activeTextEdit = ActiveTextEdit(
            moduleId = "_raijin",
            featureId = "_profile",
            fieldKey = "_new_profile",
            maxLength = 24,
            buffer = "",
            isNewProfileDraft = true,
        )
    }

    fun beginRenameProfileEdit(profileName: String) {
        capturingKeybind = null
        clearPendingDeleteProfile()
        newProfileError = null
        activeTextEdit = ActiveTextEdit(
            moduleId = "_raijin",
            featureId = "_profile",
            fieldKey = "_rename_profile",
            maxLength = 24,
            buffer = profileName,
            isProfileRenameDraft = true,
            renameTargetProfile = profileName,
        )
    }

    fun beginImportProfileEdit() {
        capturingKeybind = null
        clearPendingDeleteProfile()
        newProfileError = null
        activeTextEdit = ActiveTextEdit(
            moduleId = "_raijin",
            featureId = "_profile",
            fieldKey = "_import_profile",
            maxLength = 65536,
            buffer = "",
            isProfileImportDraft = true,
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
                showToast("Created profile $name", 0xFF3FB950.toInt())
            } else {
                newProfileError = "Name exists or is reserved"
            }
            return true
        }
        if (edit.isProfileRenameDraft) {
            val oldName = edit.renameTargetProfile ?: return true
            val newName = edit.buffer.trim()
            if (newName.isEmpty()) {
                newProfileError = "Enter a new name"
                return true
            }
            if (runtime.renameProfile(oldName, newName)) {
                newProfileError = null
                activeTextEdit = null
                showToast("Renamed $oldName to $newName", 0xFF3FB950.toInt())
            } else {
                newProfileError = "Name exists or is reserved"
            }
            return true
        }
        if (edit.isProfileImportDraft) {
            val code = edit.buffer.trim()
            val targetName = runtime.nextAvailableImportedProfileName()
            val res = runtime.importProfileShareCode(code, targetName)
            if (res.isSuccess) {
                newProfileError = null
                activeTextEdit = null
                profilePopoverOpen = false
                showToast("Imported profile ${res.getOrNull()}", 0xFF3FB950.toInt())
            } else {
                newProfileError = res.exceptionOrNull()?.message ?: "Invalid share code"
            }
            return true
        }
        val config = runtime.getFeatureConfig(edit.moduleId, edit.featureId)
        if (config != null) {
            when {
                edit.isNumericSlider -> {
                    val field = runtime.getFeatureSchema(edit.moduleId, edit.featureId).field(edit.fieldKey) as? SliderField
                    var rawText = edit.buffer.trim()
                    if (field != null && field.unitSuffix.isNotEmpty()) {
                        val suffix = field.unitSuffix.trim()
                        if (rawText.endsWith(field.unitSuffix, ignoreCase = true)) {
                            rawText = rawText.dropLast(field.unitSuffix.length).trim()
                        } else if (suffix.isNotEmpty() && rawText.endsWith(suffix, ignoreCase = true)) {
                            rawText = rawText.dropLast(suffix.length).trim()
                        }
                    }
                    val cleaned = rawText
                        .removeSuffix("%")
                        .removeSuffix("ms")
                        .removeSuffix("px")
                        .removeSuffix("x")
                        .removeSuffix("m")
                        .removeSuffix("s")
                        .removeSuffix("k")
                        .trim()
                    val parsed = cleaned.toDoubleOrNull()
                    if (parsed != null && field != null) {
                        val clamped = field.clamp(parsed)
                        if (config.getDouble(edit.fieldKey, field.defaultValue) != clamped) {
                            pushConfigUndoSnapshot(edit.moduleId, edit.featureId, field.label)
                            config.set(edit.fieldKey, clamped)
                        }
                    }
                }
                edit.isStringListDraft -> {
                    val trimmed = edit.buffer.trim()
                    if (trimmed.isNotEmpty()) {
                        val schema = runtime.getFeatureSchema(edit.moduleId, edit.featureId)
                        val listField = schema.field(edit.fieldKey) as? StringListField
                        pushConfigUndoSnapshot(edit.moduleId, edit.featureId, listField?.label ?: edit.fieldKey)
                        val current = config.getStringList(edit.fieldKey, listField?.defaultValue ?: emptyList())
                        config.set(edit.fieldKey, current + trimmed)
                    }
                }
                else -> {
                    if (config.getString(edit.fieldKey, "") != edit.buffer) {
                        val label = runtime.getFeatureSchema(edit.moduleId, edit.featureId).field(edit.fieldKey)?.label ?: edit.fieldKey
                        pushConfigUndoSnapshot(edit.moduleId, edit.featureId, label)
                        config.set(edit.fieldKey, edit.buffer)
                    }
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
        pushConfigUndoSnapshot(moduleId, featureId, field.label)
        val current = config.getStringList(field.key, field.defaultValue)
        config.set(field.key, current + trimmed)
    }

    fun removeStringListItem(moduleId: String, featureId: String, field: StringListField, index: Int) {
        val config = runtime.getFeatureConfig(moduleId, featureId) ?: return
        val current = config.getStringList(field.key, field.defaultValue).toMutableList()
        if (index in current.indices) {
            pushConfigUndoSnapshot(moduleId, featureId, field.label)
            current.removeAt(index)
            config.set(field.key, current.toList())
        }
    }

    private fun clearPendingConflict() {
        pendingConflictKeyCode = null
        pendingConflictTargets = emptyList()
    }

    fun beginKeybindCapture(moduleId: String, featureId: String, field: KeybindField) {
        activeTextEdit = null
        clearPendingConflict()
        capturingKeybind = Triple(moduleId, featureId, field.key)
    }

    fun isCapturingKeybind(moduleId: String, featureId: String, fieldKey: String): Boolean =
        capturingKeybind == Triple(moduleId, featureId, fieldKey)

    fun conflictsForKeybind(
        moduleId: String,
        featureId: String,
        fieldKey: String,
        candidateCode: Int,
    ): List<String> {
        if (!UiTextUtils.isBoundKeyCode(candidateCode)) return emptyList()
        return allKeybindEntries()
            .filter {
                it.keyCode == candidateCode &&
                    (it.moduleId != moduleId || it.featureId != featureId || it.fieldKey != fieldKey)
            }
            .map { if (it.isActionBind) "${it.featureName} (${it.bindLabel})" else it.featureName }
            .distinct()
    }

    fun keybindCaptureModal(): KeybindCaptureModalState? {
        val cap = capturingKeybind ?: return null
        val (moduleId, featureId, fieldKey) = cap
        val mod = runtime.getModule(moduleId)
        val feature = mod?.featuresById?.get(featureId)
        val canonical = CanonicalSlots.find(featureId)
        val featureName = cleanDisplayName(canonical?.displayName ?: feature?.descriptor?.name ?: featureId)
        val isToggle = fieldKey == FEATURE_TOGGLE_KEYBIND_CONFIG_KEY
        val schema = runtime.getFeatureSchema(moduleId, featureId)
        val kbField = if (!isToggle) schema.field(fieldKey) as? KeybindField else null
        val bindLabel = when {
            isToggle -> "Toggle Feature"
            kbField != null -> PlatformRuntime.cleanKeybindLabel(kbField.label)
            else -> fieldKey
        }
        val currentCode = if (isToggle) {
            runtime.resolveFeatureToggleKeyCode(moduleId, featureId)
        } else {
            val canonicalDefault = kbField?.let { PlatformRuntime.normalizeLegacyKeybindDefault(it.label, it.defaultValue) } ?: -1
            runtime.getFeatureConfig(moduleId, featureId)?.getKeybind(fieldKey, canonicalDefault) ?: canonicalDefault
        }
        val currentConflicts = conflictsForKeybind(moduleId, featureId, fieldKey, currentCode)
        return KeybindCaptureModalState(
            moduleId = moduleId,
            featureId = featureId,
            fieldKey = fieldKey,
            featureName = featureName,
            bindLabel = bindLabel,
            currentKeyCode = currentCode,
            currentConflicts = currentConflicts,
            pendingConflictKeyCode = pendingConflictKeyCode,
            pendingConflictTargets = pendingConflictTargets,
        )
    }

    fun captureKeybindCode(encodedCode: Int, forceConflict: Boolean = false): Boolean {
        val cap = capturingKeybind ?: return false
        val (moduleId, featureId, fieldKey) = cap
        if (!forceConflict && UiTextUtils.isBoundKeyCode(encodedCode)) {
            val conflicts = conflictsForKeybind(moduleId, featureId, fieldKey, encodedCode)
            if (conflicts.isNotEmpty() && pendingConflictKeyCode != encodedCode) {
                pendingConflictKeyCode = encodedCode
                pendingConflictTargets = conflicts
                return true
            }
        }
        val config = runtime.getFeatureConfig(moduleId, featureId)
        if (config != null) {
            pushConfigUndoSnapshot(moduleId, featureId, "keybind")
            config.set(fieldKey, encodedCode)
            val fName = cleanDisplayName(
                CanonicalSlots.find(featureId)?.displayName
                    ?: runtime.getModule(moduleId)?.featuresById?.get(featureId)?.descriptor?.name
                    ?: featureId
            )
            val label = if (UiTextUtils.isBoundKeyCode(encodedCode)) {
                "Bound $fName to ${UiTextUtils.formatKeybindChipLabel(encodedCode)}"
            } else {
                "Cleared keybind for $fName"
            }
            showToast(label, undoLabel = "Undo") { undoLastConfigChange() }
        }
        clearPendingConflict()
        capturingKeybind = null
        return true
    }

    fun confirmConflictingKeybind(): Boolean {
        val pending = pendingConflictKeyCode ?: return false
        return captureKeybindCode(pending, forceConflict = true)
    }

    fun clearCapturingKeybind(): Boolean = captureKeybindCode(-1, forceConflict = true)

    fun cancelKeybindCapture() {
        clearPendingConflict()
        capturingKeybind = null
    }

    fun handleKeybindCaptureKey(keyCode: Int): Boolean {
        if (capturingKeybind == null) return false
        // Canonical SDL3 Escape (41) cancels capture without modifying existing bind
        if (keyCode == 41) {
            cancelKeybindCapture()
            return true
        }
        // Enter confirms a staged conflict when one is active
        if ((keyCode == 40 || keyCode == 88) && pendingConflictKeyCode != null) {
            return confirmConflictingKeybind()
        }
        // Canonical SDL3 Backspace (42) or Delete (76) clears keybind to None (-1)
        if (keyCode == 42 || keyCode == 76) {
            return clearCapturingKeybind()
        }
        return captureKeybindCode(keyCode)
    }

    fun handleKeybindCaptureMouse(sdlButton: Int): Boolean {
        if (capturingKeybind == null) return false
        if (sdlButton == UiInputMapping.SDL_MOUSE_LEFT) {
            cancelKeybindCapture()
            return true
        }
        if (sdlButton == UiInputMapping.SDL_MOUSE_RIGHT) {
            return captureKeybindCode(-103)
        }
        if (sdlButton in 2..8) {
            return captureKeybindCode(-100 - sdlButton)
        }
        return false
    }

    fun cancelTransientEditors() {
        activeTextEdit = null
        cancelKeybindCapture()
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
        const val FEATURE_TOGGLE_KEYBIND_CONFIG_KEY: String = "_raijin_toggle_keybind"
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
