package dev.raijin.api

/**
 * Player-configurable Raijin ClickGUI theme settings.
 */
data class GeneralUiTintConfig(
    val accentRgb: Int = DEFAULT_ACCENT_RGB,
    val surfaceTintIntensity: Double = 0.0,
    val panelOpacity: Double = 0.94,
) {
    init {
        require(surfaceTintIntensity in 0.0..1.0) { "surfaceTintIntensity must be in 0..1" }
        require(panelOpacity in 0.45..1.0) { "panelOpacity must be in 0.45..1.0" }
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
            sliderFillColor = withAlpha(accent, 0x38),
            sliderEdgeColor = withAlpha(accent, 0xFF),
            surfaceTintIntensity = surfaceTintIntensity,
            panelOpacity = panelOpacity,
        )
    }

    companion object {
        const val DEFAULT_ACCENT_RGB: Int = 0x7AA2F7
        val PRESET_SWATCHES: List<Int> = listOf(
            0x7AA2F7,
            0x9D7CD8,
            0x5DA9E9,
            0x73C991,
            0xE0A458,
            0xE06C75,
            0xC0CAF5,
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
 * Resolved ARGB theme tokens exposed to Raijin's ClickGUI and registered mods.
 */
data class UiThemeTokens(
    val accentColor: Int,
    val accentSoftColor: Int,
    val panelBackground: Int,
    val headerBackground: Int,
    val activeRowBackground: Int,
    val expandedBodyBackground: Int,
    val panelBorder: Int,
    val sliderFillColor: Int,
    val sliderEdgeColor: Int,
    val surfaceTintIntensity: Double,
    val panelOpacity: Double,
) {
    val semanticSuccessGreen: Int = SEMANTIC_SUCCESS_GREEN
    val semanticWarningAmber: Int = SEMANTIC_WARNING_AMBER
    val semanticDangerRed: Int = SEMANTIC_DANGER_RED

    companion object {
        const val SEMANTIC_SUCCESS_GREEN: Int = 0xFF3FB950.toInt()
        const val SEMANTIC_WARNING_AMBER: Int = 0xFFF59E0B.toInt()
        const val SEMANTIC_DANGER_RED: Int = 0xFFF85149.toInt()
    }
}

/**
 * Read-only provider for the active Raijin UI theme tint configuration and resolved tokens.
 */
interface ThemeTintProvider {
    fun currentConfig(): GeneralUiTintConfig
    fun currentTokens(): UiThemeTokens
}
