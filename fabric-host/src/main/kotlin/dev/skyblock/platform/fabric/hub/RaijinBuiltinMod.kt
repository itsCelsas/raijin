package dev.skyblock.platform.fabric.hub

import dev.raijin.api.CanonicalCategory
import dev.raijin.api.GeneralUiTintConfig
import dev.raijin.api.UnifiedMod
import dev.raijin.api.raijinMod

/**
 * Built-in Raijin Hub settings module registered directly through the public [raijinMod] DSL.
 * Ensures Raijin always provides hub configuration controls even when no external mods are installed.
 */
object RaijinBuiltinMod {
    const val MOD_ID: String = "raijin"

    fun create(
        configStore: RaijinHubConfigStore,
        onResetLayout: () -> Unit,
        onOpenTheme: () -> Unit,
        onOpenKeybinds: () -> Unit,
    ): UnifiedMod = raijinMod(
        id = MOD_ID,
        name = "Raijin",
        version = "1.0.0",
        description = "Unified ClickGUI Hub preferences and layout controls.",
        accentRgb = GeneralUiTintConfig.DEFAULT_ACCENT_RGB,
        badgeCode = "RJ",
        handlesOwnKeybinds = false,
    ) {
        onSave { configStore.saveAsync() }
        quickAction("raijin:theme", "Theme & Scale Studio", "Customize accent color, glass opacity, and UI scale", onOpenTheme)
        quickAction("raijin:keybinds", "Unified Keybinds", "Inspect and rebind keys across all mods", onOpenKeybinds)
        quickAction("raijin:reset_layout", "Reset Panel Positions", "Restore all dropdown panels to clean columns", onResetLayout)

        category("Hub", CanonicalCategory.GENERAL, id = "raijin_hub", order = 5) {
            feature(
                id = "clickgui_hub",
                name = "ClickGUI Hub",
                description = "Configure Raijin's unified dropdown panels, multi-mod merging, and motion.",
                alwaysActive = true,
            ) {
                toggle(
                    id = "merge_all_categories",
                    name = "Merge Categories in All View",
                    defaultValue = true,
                    get = { configStore.mergeCategoriesInAllView },
                    set = { configStore.mergeCategoriesInAllView = it },
                    description = "Combine matching categories from Odin, NoammAddons, and future mods when viewing All.",
                )
                toggle(
                    id = "show_dev_features",
                    name = "Show Dev Features",
                    defaultValue = false,
                    get = { configStore.showDevFeatures },
                    set = { configStore.showDevFeatures = it },
                    description = "Include developer and debug features from installed mods.",
                )
                toggle(
                    id = "reduced_motion",
                    name = "Reduced Motion",
                    defaultValue = false,
                    get = { configStore.reducedMotion },
                    set = { configStore.reducedMotion = it },
                    description = "Disable spring animations for instant dropdown expand and collapse.",
                )
                slider(
                    id = "panel_opacity",
                    name = "Glass Opacity",
                    defaultValue = 0.92,
                    range = 0.50..1.00,
                    step = 0.02,
                    unitSuffix = "",
                    get = { configStore.currentConfig().panelOpacity },
                    set = { v -> configStore.updateTint(configStore.currentConfig().copy(panelOpacity = v.coerceIn(0.50, 1.0))) },
                    description = "Adjust translucent frosted glass opacity over the blurred world.",
                )
                slider(
                    id = "surface_tint",
                    name = "Surface Tint",
                    defaultValue = 0.22,
                    range = 0.0..1.0,
                    step = 0.02,
                    unitSuffix = "",
                    get = { configStore.currentConfig().surfaceTintIntensity },
                    set = { v -> configStore.updateTint(configStore.currentConfig().copy(surfaceTintIntensity = v.coerceIn(0.0, 1.0))) },
                    description = "How strongly the accent color tints dark glass panels.",
                )
                color(
                    id = "accent_color",
                    name = "Accent Color",
                    defaultArgb = 0xFF5B9CF6.toInt(),
                    getArgb = { 0xFF000000.toInt() or (configStore.currentConfig().accentRgb and 0x00FFFFFF) },
                    setArgb = { argb -> configStore.updateTint(configStore.currentConfig().copy(accentRgb = argb and 0x00FFFFFF)) },
                    allowAlpha = false,
                    description = "Primary accent color across Raijin panels, toggles, and active indicators.",
                )
                action(
                    id = "reset_panel_layout",
                    name = "Reset Panel Positions",
                    buttonLabel = "Reset Layout",
                    description = "Snap all category panels back into clean columns.",
                    invoke = onResetLayout,
                )
            }
        }
    }
}
