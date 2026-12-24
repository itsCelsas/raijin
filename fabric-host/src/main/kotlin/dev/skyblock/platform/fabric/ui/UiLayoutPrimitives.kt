package dev.skyblock.platform.fabric.ui

/**
 * Pure-Kotlin UI geometry rectangle used across testable layout controllers and screen renderers.
 */
data class UiRect(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h
    val centerX: Int get() = x + w / 2
    val centerY: Int get() = y + h / 2

    fun contains(mx: Double, my: Double): Boolean =
        mx >= x && mx < x + w && my >= y && my < y + h

    fun clampedTo(
        viewportWidth: Int,
        viewportHeight: Int,
        margin: Int = 8,
        bottomReserve: Int = margin,
    ): UiRect {
        val clampedW = w.coerceAtMost((viewportWidth - margin * 2).coerceAtLeast(1))
        val clampedH = h.coerceAtMost((viewportHeight - margin - bottomReserve).coerceAtLeast(1))
        val maxX = (viewportWidth - clampedW - margin).coerceAtLeast(margin)
        val maxY = (viewportHeight - clampedH - bottomReserve).coerceAtLeast(margin)
        return UiRect(
            x = x.coerceIn(margin, maxX),
            y = y.coerceIn(margin, maxY),
            w = clampedW,
            h = clampedH,
        )
    }
}

/**
 * Exclusive top-most input layer so overlays/modals never leak clicks to underlying columns.
 */
enum class UiClickLayer {
    COLUMNS,
    PROVIDER_POPOVER,
    MODULES_OVERLAY,
    SECURITY_MODAL,
}

/**
 * Compact Odin/Noamm-inspired density metrics across logical GUI viewports.
 */
data class UiDensityProfile(
    val compact: Boolean,
    val margin: Int,
    val topMargin: Int,
    val gap: Int,
    val headerHeight: Int,
    val rowHeight: Int,
    val settingRowHeight: Int,
    val sliderRowHeight: Int,
    val dockHeight: Int,
    val dockBottomMargin: Int,
    val panelRadius: Float,
    val controlRadius: Float,
    val textScale: Float,
    val metaTextScale: Float,
) {
    fun workspaceBottom(viewportHeight: Int): Int =
        (viewportHeight - dockHeight - dockBottomMargin - 8).coerceAtLeast(topMargin + headerHeight + 16)

    companion object {
        fun forViewport(viewportWidth: Int, viewportHeight: Int): UiDensityProfile = when {
            viewportWidth <= 720 || viewportHeight <= 400 -> UiDensityProfile(
                compact = true,
                margin = 10,
                topMargin = 10,
                gap = 8,
                headerHeight = 20,
                rowHeight = 17,
                settingRowHeight = 16,
                sliderRowHeight = 18,
                dockHeight = 22,
                dockBottomMargin = 8,
                panelRadius = 2f,
                controlRadius = 2f,
                textScale = 0.84f,
                metaTextScale = 0.74f,
            )
            viewportWidth <= 1040 || viewportHeight <= 580 -> UiDensityProfile(
                compact = true,
                margin = 14,
                topMargin = 16,
                gap = 10,
                headerHeight = 22,
                rowHeight = 18,
                settingRowHeight = 17,
                sliderRowHeight = 20,
                dockHeight = 24,
                dockBottomMargin = 12,
                panelRadius = 2f,
                controlRadius = 2f,
                textScale = 0.90f,
                metaTextScale = 0.78f,
            )
            else -> UiDensityProfile(
                compact = false,
                margin = 20,
                topMargin = 22,
                gap = 12,
                headerHeight = 24,
                rowHeight = 20,
                settingRowHeight = 19,
                sliderRowHeight = 22,
                dockHeight = 26,
                dockBottomMargin = 16,
                panelRadius = 3f,
                controlRadius = 2f,
                textScale = 0.96f,
                metaTextScale = 0.82f,
            )
        }
    }
}

/**
 * Pure-Kotlin text truncation, wrapping, and key name formatting utilities.
 */
object UiTextUtils {
    fun truncate(text: String, maxWidth: Int, measureWidth: (String) -> Int): String {
        if (maxWidth <= 0 || text.isEmpty()) return ""
        if (measureWidth(text) <= maxWidth) return text
        val ellipsis = "..."
        val ellW = measureWidth(ellipsis)
        if (ellW >= maxWidth) {
            return if (measureWidth(".") <= maxWidth) "." else ""
        }
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            val candidate = text.substring(0, mid) + ellipsis
            if (measureWidth(candidate) <= maxWidth) lo = mid else hi = mid - 1
        }
        return text.substring(0, lo).trimEnd() + ellipsis
    }

    fun wrapLines(text: String, maxWidth: Int, measureWidth: (String) -> Int, maxLines: Int = 3): List<String> {
        if (text.isEmpty() || maxWidth <= 0 || maxLines <= 0) return emptyList()
        if (measureWidth(text) <= maxWidth) return listOf(text)

        val result = mutableListOf<String>()
        val words = text.split(" ")
        val current = StringBuilder()

        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (measureWidth(candidate) <= maxWidth) {
                if (current.isNotEmpty()) current.append(' ')
                current.append(word)
            } else {
                if (current.isNotEmpty()) {
                    result.add(current.toString())
                    current.clear()
                    if (result.size >= maxLines - 1) {
                        val remaining = words.drop(words.indexOf(word)).joinToString(" ")
                        result.add(truncate(remaining, maxWidth, measureWidth))
                        return result
                    }
                }
                if (measureWidth(word) > maxWidth) {
                    result.add(truncate(word, maxWidth, measureWidth))
                    if (result.size >= maxLines) return result
                } else {
                    current.append(word)
                }
            }
        }
        if (current.isNotEmpty() && result.size < maxLines) {
            result.add(truncate(current.toString(), maxWidth, measureWidth))
        }
        return result
    }

    fun formatKeyCode(keyCode: Int): String = when (keyCode) {
        in Int.MIN_VALUE..0 -> "None"
        32 -> "Space"
        39 -> "'"
        44 -> ","
        45 -> "-"
        46 -> "."
        47 -> "/"
        in 48..57 -> ('0' + (keyCode - 48)).toString()
        59 -> ";"
        61 -> "="
        in 65..90 -> ('A' + (keyCode - 65)).toString()
        91 -> "["
        92 -> "\\"
        93 -> "]"
        96 -> "`"
        256 -> "Esc"
        257 -> "Enter"
        258 -> "Tab"
        259 -> "Bksp"
        260 -> "Ins"
        261 -> "Del"
        262 -> "Right"
        263 -> "Left"
        264 -> "Down"
        265 -> "Up"
        266 -> "PgUp"
        267 -> "PgDn"
        268 -> "Home"
        269 -> "End"
        in 290..314 -> "F${keyCode - 289}"
        340 -> "LShift"
        341 -> "LCtrl"
        342 -> "LAlt"
        344 -> "RShift"
        345 -> "RCtrl"
        346 -> "RAlt"
        else -> "Key$keyCode"
    }
}
