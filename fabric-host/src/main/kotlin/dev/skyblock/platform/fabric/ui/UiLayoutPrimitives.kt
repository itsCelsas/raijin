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
    PANELS,
    DROPDOWN_POPOVER,
    COLOR_PICKER,
    COLOR_CODE_POPOVER,
    SOUND_POPOVER,
    HUD_PICKER_POPOVER,
    THEME_MODAL,
    KEYBINDS_MODAL,
    KEYBIND_MODAL,
    COMMAND_PALETTE,
}

/**
 * Spacious, legible flagship density metrics across logical GUI viewports.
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
                headerHeight = 22,
                rowHeight = 19,
                settingRowHeight = 18,
                sliderRowHeight = 20,
                dockHeight = 24,
                dockBottomMargin = 8,
                panelRadius = 4f,
                controlRadius = 2.5f,
                textScale = 0.84f,
                metaTextScale = 0.74f,
            )
            viewportWidth <= 1040 || viewportHeight <= 580 -> UiDensityProfile(
                compact = true,
                margin = 14,
                topMargin = 16,
                gap = 10,
                headerHeight = 25,
                rowHeight = 21,
                settingRowHeight = 19,
                sliderRowHeight = 22,
                dockHeight = 28,
                dockBottomMargin = 12,
                panelRadius = 5f,
                controlRadius = 3f,
                textScale = 0.90f,
                metaTextScale = 0.78f,
            )
            else -> UiDensityProfile(
                compact = false,
                margin = 20,
                topMargin = 20,
                gap = 12,
                headerHeight = 27,
                rowHeight = 22,
                settingRowHeight = 21,
                sliderRowHeight = 24,
                dockHeight = 30,
                dockBottomMargin = 16,
                panelRadius = 6f,
                controlRadius = 3f,
                textScale = 0.96f,
                metaTextScale = 0.82f,
            )
        }
    }
}

/**
 * Normalizes Minecraft 26.3 SDL3 mouse button constants (`MOUSE_BUTTON_LEFT=1`,
 * `MOUSE_BUTTON_MIDDLE=2`, `MOUSE_BUTTON_RIGHT=3`) into renderer logical indices
 * (`0` = left, `1` = right, `2` = middle).
 */
object UiInputMapping {
    const val SDL_MOUSE_LEFT = 1
    const val SDL_MOUSE_MIDDLE = 2
    const val SDL_MOUSE_RIGHT = 3

    const val LOGICAL_LEFT = 0
    const val LOGICAL_RIGHT = 1
    const val LOGICAL_MIDDLE = 2

    fun normalizeSdlMouseButton(sdlButton: Int): Int = when (sdlButton) {
        SDL_MOUSE_LEFT -> LOGICAL_LEFT
        SDL_MOUSE_RIGHT -> LOGICAL_RIGHT
        SDL_MOUSE_MIDDLE -> LOGICAL_MIDDLE
        else -> -1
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
        return text.substring(0, lo).trimEnd { it == ' ' || it == '.' } + ellipsis
    }

    fun wrapLines(text: String, maxWidth: Int, measureWidth: (String) -> Int, maxLines: Int = 3): List<String> {
        if (text.isEmpty() || maxWidth <= 0 || maxLines <= 0) return emptyList()
        if (measureWidth(text) <= maxWidth) return listOf(text)

        val result = mutableListOf<String>()
        val words = text.split(" ")
        val current = StringBuilder()

        for ((idx, word) in words.withIndex()) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (measureWidth(candidate) <= maxWidth) {
                if (current.isNotEmpty()) current.append(' ')
                current.append(word)
            } else {
                if (current.isNotEmpty()) {
                    result.add(current.toString())
                    current.clear()
                    if (result.size >= maxLines - 1) {
                        val remaining = words.drop(idx).joinToString(" ")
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

    /**
     * Returns true when [keyCode] is an encoded SDL3 mouse button (`-101..-108`).
     */
    fun isMouseKeyCode(keyCode: Int): Boolean = keyCode in -108..-101

    /**
     * Returns true when [keyCode] represents any active keyboard or mouse bind.
     */
    fun isBoundKeyCode(keyCode: Int): Boolean = keyCode > 0 || isMouseKeyCode(keyCode)

    /**
     * Concise pill label for mouse binds (`LMB`, `RMB`, `MMB`, `M4`, `M5`, ...).
     */
    fun formatMouseChipLabel(keyCode: Int): String = when (keyCode) {
        -101 -> "LMB"
        -102 -> "MMB"
        -103 -> "RMB"
        -104 -> "M4"
        -105 -> "M5"
        -106 -> "M6"
        -107 -> "M7"
        -108 -> "M8"
        else -> formatKeyCode(keyCode)
    }

    /**
     * Descriptive mouse button name shown in the Keybind Capture Dialog.
     */
    fun formatMouseLongLabel(keyCode: Int): String = when (keyCode) {
        -101 -> "Left Click (M1)"
        -102 -> "Middle Click (M3)"
        -103 -> "Right Click (M2)"
        -104 -> "Mouse 4 (Back)"
        -105 -> "Mouse 5 (Forward)"
        -106 -> "Mouse 6"
        -107 -> "Mouse 7"
        -108 -> "Mouse 8"
        else -> formatKeyCode(keyCode)
    }

    /**
     * Tactile chip label used in keycap / mouse-pill badges across ClickGUI.
     */
    fun formatKeybindChipLabel(keyCode: Int): String = when {
        isMouseKeyCode(keyCode) -> formatMouseChipLabel(keyCode)
        keyCode > 0 -> formatKeyCode(keyCode)
        else -> "None"
    }

    /**
     * Formats Minecraft 26.3 SDL3 (`InputConstants` / USB HID scancode) key codes.
     */
    fun formatKeyCode(keyCode: Int): String = when (keyCode) {
        -101 -> "LClick"
        -102 -> "Middle"
        -103 -> "RClick"
        -104 -> "Mouse4"
        -105 -> "Mouse5"
        -106 -> "Mouse6"
        -107 -> "Mouse7"
        -108 -> "Mouse8"
        in Int.MIN_VALUE..0 -> "None"
        in 4..29 -> ('A' + (keyCode - 4)).toString()
        in 30..38 -> ('1' + (keyCode - 30)).toString()
        39 -> "0"
        40 -> "Enter"
        41 -> "Esc"
        42 -> "Bksp"
        43 -> "Tab"
        44 -> "Space"
        45 -> "-"
        46 -> "="
        47 -> "["
        48 -> "]"
        49 -> "\\"
        51 -> ";"
        52 -> "'"
        53 -> "`"
        54 -> ","
        55 -> "."
        56 -> "/"
        57 -> "CapsLock"
        in 58..69 -> "F${keyCode - 57}"
        70 -> "PrtSc"
        71 -> "ScrLk"
        72 -> "Pause"
        73 -> "Ins"
        74 -> "Home"
        75 -> "PgUp"
        76 -> "Del"
        77 -> "End"
        78 -> "PgDn"
        79 -> "Right"
        80 -> "Left"
        81 -> "Down"
        82 -> "Up"
        83 -> "NumLock"
        84 -> "Num/"
        85 -> "Num*"
        86 -> "Num-"
        87 -> "Num+"
        88 -> "NumEnter"
        in 89..97 -> "Num${keyCode - 88}"
        98 -> "Num0"
        99 -> "Num."
        in 104..115 -> "F${keyCode - 91}"
        224 -> "LCtrl"
        225 -> "LShift"
        226 -> "LAlt"
        227 -> "LSuper"
        228 -> "RCtrl"
        229 -> "RShift"
        230 -> "RAlt"
        231 -> "RSuper"
        else -> "Key$keyCode"
    }
}
