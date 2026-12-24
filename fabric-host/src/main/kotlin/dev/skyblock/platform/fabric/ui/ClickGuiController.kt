package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.LifecycleState

data class ColumnLayoutState(
    val category: FeatureCategory,
    var x: Int,
    var y: Int,
    val width: Int,
    var collapsed: Boolean = false,
)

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

/**
 * Pure-logic state controller for `01-feature-catalog-clickgui.svg`.
 */
class ClickGuiController(
    val runtime: PlatformRuntime,
    val registry: ModuleRegistryIndex,
) {
    val columns: MutableList<ColumnLayoutState> = mutableListOf(
        ColumnLayoutState(FeatureCategory.DUNGEONS, x = 44, y = 42, width = 232, collapsed = false),
        ColumnLayoutState(FeatureCategory.KUUDRA, x = 294, y = 42, width = 222, collapsed = false),
        ColumnLayoutState(FeatureCategory.SLAYERS, x = 534, y = 42, width = 222, collapsed = false),
        ColumnLayoutState(FeatureCategory.ECONOMY_HUD, x = 774, y = 42, width = 222, collapsed = false),
        ColumnLayoutState(FeatureCategory.FARMING, x = 1014, y = 42, width = 222, collapsed = true),
        ColumnLayoutState(FeatureCategory.MINING, x = 1014, y = 84, width = 222, collapsed = true),
        ColumnLayoutState(FeatureCategory.GENERAL, x = 1014, y = 126, width = 222, collapsed = false),
    )

    var searchQuery: String = ""
    var expandedFeatureKey: Pair<String, String>? = null
    var clickGuiThemeExpanded: Boolean = true
    var providerPopover: ProviderSwapPopover? = null
    var draggingColumn: FeatureCategory? = null
    private var dragOffsetX: Int = 0
    private var dragOffsetY: Int = 0

    var modulesOverlayOpen: Boolean = false
    var devOverlayVisible: Boolean = true

    fun rowsForCategory(category: FeatureCategory): List<CatalogFeatureRow> {
        if (category == FeatureCategory.GENERAL) return emptyList()
        val rows = linkedMapOf<String, CatalogFeatureRow>()
        val query = searchQuery.trim().lowercase()

        // 1. Canonical slots in this category
        for (slot in CanonicalSlots.byCategory(category)) {
            val activeModId = runtime.activeProviderForSlot(slot.id)
            val modRecord = activeModId?.let { runtime.getModule(it) }
            val enabled = if (activeModId != null) {
                runtime.featureState(activeModId, slot.id) == LifecycleState.ENABLED
            } else {
                false
            }
            val keybind = modRecord?.featuresById?.get(slot.id)?.descriptor?.defaultKeybind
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
            )
            if (matchesSearch(row, query)) {
                rows[slot.id] = row
            }
        }

        // 2. Installed custom (non-canonical) features in this category
        for (mod in runtime.loadedModules()) {
            for (feature in mod.featuresById.values) {
                if (feature.descriptor.canonical) continue
                if (feature.descriptor.category != category) continue
                val enabled = runtime.featureState(mod.manifest.id, feature.descriptor.id) == LifecycleState.ENABLED
                val row = CatalogFeatureRow(
                    featureId = feature.descriptor.id,
                    displayName = feature.descriptor.name,
                    canonical = false,
                    installedModuleId = mod.manifest.id,
                    providerLabel = mod.manifest.name.substringBefore(' '),
                    enabled = enabled,
                    keybindLabel = feature.descriptor.defaultKeybind,
                    commitSha = mod.commitSha,
                    hasHudAnchor = feature.descriptor.hudAnchors.isNotEmpty(),
                )
                if (matchesSearch(row, query)) {
                    rows["${mod.manifest.id}:${feature.descriptor.id}"] = row
                }
            }
        }

        return rows.values.toList()
    }

    private fun matchesSearch(row: CatalogFeatureRow, query: String): Boolean {
        if (query.isEmpty()) return true
        return row.displayName.lowercase().contains(query) ||
            row.featureId.lowercase().contains(query) ||
            row.providerLabel.lowercase().contains(query)
    }

    fun leftClickFeature(row: CatalogFeatureRow): RegistryRelease? {
        providerPopover = null
        val modId = row.installedModuleId
        if (modId != null) {
            runtime.toggleFeature(modId, row.featureId)
            return null
        }
        // Uninstalled canonical slot: return first verified Git registry release for permission prompt
        return registry.providersForSlot(row.featureId, includeAlpha = false).firstOrNull()
    }

    fun rightClickFeature(row: CatalogFeatureRow) {
        providerPopover = null
        val modId = row.installedModuleId ?: return
        val key = modId to row.featureId
        expandedFeatureKey = if (expandedFeatureKey == key) null else key
    }

    fun openProviderSwap(canonicalSlotId: String, anchorX: Int, anchorY: Int) {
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

    fun startDraggingColumn(category: FeatureCategory, mouseX: Int, mouseY: Int) {
        val col = columns.firstOrNull { it.category == category } ?: return
        draggingColumn = category
        dragOffsetX = mouseX - col.x
        dragOffsetY = mouseY - col.y
    }

    fun dragColumnTo(mouseX: Int, mouseY: Int, viewportWidth: Int, viewportHeight: Int) {
        val active = draggingColumn ?: return
        val col = columns.firstOrNull { it.category == active } ?: return
        col.x = (mouseX - dragOffsetX).coerceIn(8, (viewportWidth - col.width - 8).coerceAtLeast(8))
        col.y = (mouseY - dragOffsetY).coerceIn(8, (viewportHeight - 44).coerceAtLeast(8))
    }

    fun stopDraggingColumn() {
        draggingColumn = null
    }

    fun toggleColumnCollapsed(category: FeatureCategory) {
        columns.firstOrNull { it.category == category }?.let { it.collapsed = !it.collapsed }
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
        runtime.updateUiTint(cur.copy(panelOpacity = value.coerceIn(0.25, 1.0)))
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
}
