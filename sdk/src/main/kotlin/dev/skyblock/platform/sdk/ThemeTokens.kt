package dev.skyblock.platform.sdk

/**
 * Player-configurable General -> ClickGUI Theme settings matching the ClickGUI mockup.
 */
data class GeneralUiTintConfig(
    val accentRgb: Int = DEFAULT_ACCENT_RGB,
    val surfaceTintIntensity: Double = 0.18,
    val panelOpacity: Double = 0.96,
    val tintModuleHuds: Boolean = true,
) {
    init {
        require(surfaceTintIntensity in 0.0..1.0) { "surfaceTintIntensity must be in 0..1" }
        require(panelOpacity in 0.25..1.0) { "panelOpacity must be in 0.25..1" }
    }

    fun toTokens(): UiThemeTokens {
        val accent = accentRgb and 0x00FFFFFF
        val basePanel = blendRgb(0x121317, accent, surfaceTintIntensity * 0.22)
        val headerSurface = blendRgb(0x171920, accent, surfaceTintIntensity * 0.28)
        val activeRowSurface = blendRgb(0x182030, accent, 0.16 + surfaceTintIntensity * 0.20)
        val expandedBodySurface = blendRgb(0x0E0F13, accent, surfaceTintIntensity * 0.12)
        val borderRgb = blendRgb(0x252832, accent, surfaceTintIntensity * 0.35)
        val alphaByte = (panelOpacity * 255.0).toInt().coerceIn(0, 255)

        return UiThemeTokens(
            accentColor = withAlpha(accent, 0xFF),
            accentSoftColor = withAlpha(accent, 0x3D),
            panelBackground = withAlpha(basePanel, alphaByte),
            headerBackground = withAlpha(headerSurface, alphaByte),
            activeRowBackground = withAlpha(activeRowSurface, 0xF5),
            expandedBodyBackground = withAlpha(expandedBodySurface, alphaByte),
            panelBorder = withAlpha(borderRgb, 0xFF),
            hudSelectionOutline = withAlpha(accent, 0xFF),
            sliderFillColor = withAlpha(accent, 0x38),
            sliderEdgeColor = withAlpha(accent, 0xFF),
            surfaceTintIntensity = surfaceTintIntensity,
            panelOpacity = panelOpacity,
            tintModuleHuds = tintModuleHuds,
            hudAccentOrNeutral = if (tintModuleHuds) withAlpha(accent, 0xFF) else 0xFF5B9CF6.toInt(),
            hudSurfaceTint = if (tintModuleHuds) withAlpha(blendRgb(0x0C0E14, accent, surfaceTintIntensity * 0.30), 0xE0) else 0xE00C0E14.toInt(),
        )
    }

    companion object {
        const val DEFAULT_ACCENT_RGB: Int = 0x5B9CF6
        val PRESET_SWATCHES: List<Int> = listOf(
            0x5B9CF6, // Platform Blue
            0xA371F7, // Violet
            0x3FB950, // Emerald
            0xF59E0B, // Amber
            0xF472B6, // Rose
        )

        fun withAlpha(rgb: Int, alpha: Int): Int =
            ((alpha and 0xFF) shl 24) or (rgb and 0x00FFFFFF)

        fun blendRgb(baseRgb: Int, tintRgb: Int, factor: Double): Int {
            val t = factor.coerceIn(0.0, 1.0)
            val br = (baseRgb shr 16) and 0xFF
            val bg = (baseRgb shr 8) and 0xFF
            val bb = baseRgb and 0xFF
            val tr = (tintRgb shr 16) and 0xFF
            val tg = (tintRgb shr 8) and 0xFF
            val tb = tintRgb and 0xFF
            val r = (br + (tr - br) * t).toInt().coerceIn(0, 255)
            val g = (bg + (tg - bg) * t).toInt().coerceIn(0, 255)
            val b = (bb + (tb - bb) * t).toInt().coerceIn(0, 255)
            return (r shl 16) or (g shl 8) or b
        }
    }
}

/**
 * Resolved ARGB theme tokens exposed to both the ClickGUI and sandboxed modules.
 * Semantic safety colors stay reserved and are never overridden by UI tint.
 */
data class UiThemeTokens(
    val accentColor: Int,
    val accentSoftColor: Int,
    val panelBackground: Int,
    val headerBackground: Int,
    val activeRowBackground: Int,
    val expandedBodyBackground: Int,
    val panelBorder: Int,
    val hudSelectionOutline: Int,
    val sliderFillColor: Int,
    val sliderEdgeColor: Int,
    val surfaceTintIntensity: Double,
    val panelOpacity: Double,
    val tintModuleHuds: Boolean,
    val hudAccentOrNeutral: Int,
    val hudSurfaceTint: Int,
) {
    // Reserved immutable semantic safety colors
    val semanticVerifiedGreen: Int = SEMANTIC_VERIFIED_GREEN
    val semanticSandboxWarningAmber: Int = SEMANTIC_SANDBOX_WARNING_AMBER
    val semanticAlphaDangerRed: Int = SEMANTIC_ALPHA_DANGER_RED
    val semanticCrashRed: Int = SEMANTIC_CRASH_RED

    companion object {
        const val SEMANTIC_VERIFIED_GREEN: Int = 0xFF3FB950.toInt()
        const val SEMANTIC_SANDBOX_WARNING_AMBER: Int = 0xFFD29922.toInt()
        const val SEMANTIC_ALPHA_DANGER_RED: Int = 0xFFDA3633.toInt()
        const val SEMANTIC_CRASH_RED: Int = 0xFFF85149.toInt()
    }
}

/**
 * Read-only provider for the current UI theme tint configuration and resolved tokens.
 */
interface ThemeTintProvider {
    fun currentConfig(): GeneralUiTintConfig
    fun currentTokens(): UiThemeTokens
}
