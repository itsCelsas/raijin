package dev.skyblock.platform.fabric.hub

import dev.raijin.api.CanonicalCategory
import dev.raijin.api.GeneralUiTintConfig
import dev.raijin.api.UnifiedMod
import dev.raijin.api.raijinMod
import dev.skyblock.platform.fabric.ui.UiMotionEngine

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
        accentRgb = 0xD9A05B,
        badgeCode = "RJ",
        handlesOwnKeybinds = false,
    ) {
        onSave { configStore.saveAsync() }
        quickAction("raijin:theme", "Settings", "Accent color, opacity, and UI scale", onOpenTheme)
        quickAction("raijin:keybinds", "Keybinds", "View and rebind keys across all mods", onOpenKeybinds)
        quickAction("raijin:reset_layout", "Reset Layout", "Reset panel positions", onResetLayout)

        category("Hub", CanonicalCategory.GENERAL, id = "raijin_hub", order = 5) {
            feature(
                id = "clickgui_hub",
                name = "ClickGUI",
                description = "Panel layout, opacity, and UI preferences.",
                alwaysActive = true,
            ) {
                toggle(
                    id = "merge_all_categories",
                    name = "Merge Categories",
                    defaultValue = true,
                    get = { configStore.mergeCategoriesInAllView },
                    set = { configStore.mergeCategoriesInAllView = it },
                    description = "Combine matching categories across mods in the All view.",
                )
                toggle(
                    id = "show_dev_features",
                    name = "Show Dev Modules",
                    defaultValue = false,
                    get = { configStore.showDevFeatures },
                    set = { configStore.showDevFeatures = it },
                    description = "Include developer and debug features from installed mods.",
                )
                toggle(
                    id = "reduced_motion",
                    name = "Instant Animations",
                    defaultValue = false,
                    get = { configStore.reducedMotion },
                    set = {
                        configStore.reducedMotion = it
                        UiMotionEngine.reducedMotion = it
                        configStore.saveAsync()
                    },
                    description = "Disable dropdown expand and collapse animations.",
                )
                slider(
                    id = "panel_opacity",
                    name = "Panel Opacity",
                    defaultValue = 0.94,
                    range = 0.50..1.00,
                    step = 0.02,
                    unitSuffix = "",
                    get = { configStore.currentConfig().panelOpacity },
                    set = { v -> configStore.updateTint(configStore.currentConfig().copy(panelOpacity = v.coerceIn(0.50, 1.0))) },
                    description = "Background opacity of panels.",
                )
                slider(
                    id = "surface_tint",
                    name = "Surface Tint",
                    defaultValue = 0.0,
                    range = 0.0..1.0,
                    step = 0.02,
                    unitSuffix = "",
                    get = { configStore.currentConfig().surfaceTintIntensity },
                    set = { v -> configStore.updateTint(configStore.currentConfig().copy(surfaceTintIntensity = v.coerceIn(0.0, 1.0))) },
                    description = "Optional accent color tint on panel surfaces.",
                )
                color(
                    id = "accent_color",
                    name = "Accent Color",
                    defaultArgb = 0xFF000000.toInt() or GeneralUiTintConfig.DEFAULT_ACCENT_RGB,
                    getArgb = { 0xFF000000.toInt() or (configStore.currentConfig().accentRgb and 0x00FFFFFF) },
                    setArgb = { argb -> configStore.updateTint(configStore.currentConfig().copy(accentRgb = argb and 0x00FFFFFF)) },
                    allowAlpha = false,
                    description = "Primary accent color.",
                )
                action(
                    id = "reset_panel_layout",
                    name = "Reset Layout",
                    buttonLabel = "Reset",
                    description = "Reset panel positions to defaults.",
                    invoke = onResetLayout,
                )
            }
        }
    }
}
