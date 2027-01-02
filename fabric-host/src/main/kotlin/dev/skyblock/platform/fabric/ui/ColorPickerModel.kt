package dev.skyblock.platform.fabric.ui

import dev.raijin.api.UnifiedSetting
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class HsvaColor(
    val hue: Float,        // 0f..360f
    val saturation: Float, // 0f..1f
    val value: Float,      // 0f..1f
    val alpha: Int,        // 0..255
)

object ColorMath {

    fun argbToHsva(argb: Int): HsvaColor {
        val a = (argb ushr 24) and 0xFF
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f

        val cMax = max(r, max(g, b))
        val cMin = min(r, min(g, b))
        val delta = cMax - cMin

        val hue = when {
            delta <= 1e-6f -> 0f
            cMax == r -> 60f * (((g - b) / delta) % 6f)
            cMax == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val sat = if (cMax <= 1e-6f) 0f else delta / cMax
        return HsvaColor(hue, sat.coerceIn(0f, 1f), cMax.coerceIn(0f, 1f), a)
    }

    fun hsvaToArgb(hue: Float, saturation: Float, value: Float, alpha: Int = 255): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val s = saturation.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)
        val a = alpha.coerceIn(0, 255)

        val c = v * s
        val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
        val m = v - c
        val (rf, gf, bf) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((rf + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((gf + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((bf + m) * 255f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * WCAG 2.1 relative luminance in [0.0, 1.0].
     */
    fun relativeLuminance(argb: Int): Double {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = lin((argb shr 16) and 0xFF)
        val g = lin((argb shr 8) and 0xFF)
        val b = lin(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /**
     * WCAG 2.1 contrast ratio between two opaque colors in [1.0, 21.0].
     */
    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    /**
     * Picks the highest-contrast accessible foreground ink (`#090D16` or `#FFFFFF`) for any background color.
     */
    fun accessibleInkOn(bgArgb: Int): Int {
        val darkInk = 0xFF090D16.toInt()
        val lightInk = 0xFFFFFFFF.toInt()
        return if (contrastRatio(darkInk, bgArgb) >= contrastRatio(lightInk, bgArgb)) darkInk else lightInk
    }

    /**
     * Returns a `(fillArgb, inkArgb)` pair for filled primary accent buttons that is guaranteed to meet
     * at least WCAG AA 4.5:1 contrast across ALL preset and custom HSV accents.
     */
    fun accessibleAccentButton(accentArgb: Int): Pair<Int, Int> {
        val opaque = (0xFF000000.toInt()) or (accentArgb and 0x00FFFFFF)
        val ink = accessibleInkOn(opaque)
        if (contrastRatio(ink, opaque) >= 4.5) return opaque to ink
        // Mid-luminance accent where neither pure dark nor pure white hits 4.5:1: gently shift value
        val hsv = argbToHsva(opaque)
        val darkened = hsvaToArgb(hsv.hue, hsv.saturation, (hsv.value * 0.62f).coerceIn(0.18f, 0.55f), 255)
        if (contrastRatio(0xFFFFFFFF.toInt(), darkened) >= 4.5) return darkened to 0xFFFFFFFF.toInt()
        val lightened = hsvaToArgb(hsv.hue, (hsv.saturation * 0.75f).coerceIn(0f, 1f), 0.86f, 255)
        return lightened to 0xFF090D16.toInt()
    }

    fun formatHex(argb: Int, includeAlpha: Boolean): String = if (includeAlpha) {
        String.format("#%08X", argb)
    } else {
        String.format("#%06X", argb and 0x00FFFFFF)
    }

    fun parseHex(raw: String, allowAlpha: Boolean, fallbackAlpha: Int = 255, allowShorthand: Boolean = true): Int? {
        val clean = raw.trim().removePrefix("#").uppercase()
        if (clean.isEmpty() || !clean.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return when (clean.length) {
            3 -> {
                if (!allowShorthand) return null
                val r = clean[0].digitToInt(16) * 17
                val g = clean[1].digitToInt(16) * 17
                val b = clean[2].digitToInt(16) * 17
                ((fallbackAlpha and 0xFF) shl 24) or (r shl 16) or (g shl 8) or b
            }
            6 -> {
                val rgb = clean.toIntOrNull(16) ?: return null
                ((fallbackAlpha and 0xFF) shl 24) or (rgb and 0x00FFFFFF)
            }
            8 -> {
                val argb = clean.toLongOrNull(16)?.toInt() ?: return null
                if (allowAlpha) argb else (0xFF000000.toInt() or (argb and 0x00FFFFFF))
            }
            else -> null
        }
    }
}

sealed interface ColorPickerTarget {
    data class SettingColor(
        val modId: String,
        val featureId: String,
        val setting: UnifiedSetting.Color,
    ) : ColorPickerTarget

    data object ThemeAccent : ColorPickerTarget
}

enum class ColorPickerDragChannel {
    SV_BOX,
    HUE_BAR,
    ALPHA_BAR,
}

data class ColorPickerLayout(
    val popoverRect: UiRect,
    val svBoxRect: UiRect,
    val hueBarRect: UiRect,
    val alphaBarRect: UiRect?,
    val previewSwatchRect: UiRect,
    val hexBoxRect: UiRect,
    val copyBtnRect: UiRect,
    val resetBtnRect: UiRect,
    val swatchRects: List<Pair<UiRect, Int>>,
    val savedPresetsLabelY: Int,
    val addPresetBtnRect: UiRect,
    val savedPresetRects: List<Pair<UiRect, Int>> = emptyList(),
)

class ColorPickerPopoverState(
    val target: ColorPickerTarget,
    val label: String,
    val allowAlpha: Boolean,
    val defaultArgb: Int,
    var anchorX: Int,
    var anchorY: Int,
    var hue: Float,
    var saturation: Float,
    var value: Float,
    var alpha: Int,
    var hexBuffer: String,
    var hexFocused: Boolean = false,
    val hexCaret: UiCaretState = UiCaretState(caretIndex = hexBuffer.length),
    var activeChannel: ColorPickerDragChannel? = null,
    var copiedUntilMs: Long = 0L,
    var anchorFlipLeftX: Int? = null,
) {
    fun currentArgb(): Int = ColorMath.hsvaToArgb(hue, saturation, value, if (allowAlpha) alpha else 255)

    fun setFromArgb(argb: Int) {
        val h = ColorMath.argbToHsva(argb)
        if (h.saturation > 0.001f) hue = h.hue
        saturation = h.saturation
        value = h.value
        alpha = if (allowAlpha) h.alpha else 255
        hexBuffer = ColorMath.formatHex(currentArgb(), allowAlpha)
        hexCaret.syncToEnd(hexBuffer)
    }

    fun applySvDrag(mouseX: Double, mouseY: Double, svRect: UiRect): Int {
        saturation = ((mouseX - svRect.x) / svRect.w.coerceAtLeast(1).toDouble()).toFloat().coerceIn(0f, 1f)
        value = (1.0 - (mouseY - svRect.y) / svRect.h.coerceAtLeast(1).toDouble()).toFloat().coerceIn(0f, 1f)
        val argb = currentArgb()
        hexBuffer = ColorMath.formatHex(argb, allowAlpha)
        hexCaret.syncToEnd(hexBuffer)
        return argb
    }

    fun applyHueDrag(mouseX: Double, hueRect: UiRect): Int {
        val norm = ((mouseX - hueRect.x) / hueRect.w.coerceAtLeast(1).toDouble()).toFloat().coerceIn(0f, 0.999f)
        hue = norm * 360f
        val argb = currentArgb()
        hexBuffer = ColorMath.formatHex(argb, allowAlpha)
        hexCaret.syncToEnd(hexBuffer)
        return argb
    }

    fun applyAlphaDrag(mouseX: Double, alphaRect: UiRect): Int {
        val norm = ((mouseX - alphaRect.x) / alphaRect.w.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
        alpha = (norm * 255.0).roundToInt().coerceIn(0, 255)
        val argb = currentArgb()
        hexBuffer = ColorMath.formatHex(argb, allowAlpha)
        hexCaret.syncToEnd(hexBuffer)
        return argb
    }

    fun appendHexChar(ch: String): Int? {
        val sb = StringBuilder()
        var hasHash = hexBuffer.contains('#')
        for (c in ch) {
            if (c == '#') {
                if (!hasHash && hexBuffer.isEmpty() && sb.isEmpty()) {
                    sb.append('#')
                    hasHash = true
                }
            } else if (c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F') {
                sb.append(c.uppercaseChar())
            }
        }
        val clean = sb.toString()
        if (clean.isEmpty()) return null
        val digitLimit = if (allowAlpha) 8 else 6
        val maxLen = if (hexBuffer.startsWith("#") || clean.startsWith("#")) digitLimit + 1 else digitLimit
        val remaining = (maxLen - hexBuffer.length).coerceAtLeast(0)
        if (remaining > 0) {
            hexBuffer += clean.take(remaining)
        }
        // Only apply 6/8-digit hex live while typing; 3-digit shorthand commits on Enter/blur so backspacing never flashes!
        return ColorMath.parseHex(hexBuffer, allowAlpha, alpha, allowShorthand = false)?.also { parsed ->
            val h = ColorMath.argbToHsva(parsed)
            if (h.saturation > 0.001f) hue = h.hue
            saturation = h.saturation
            value = h.value
            alpha = if (allowAlpha) h.alpha else 255
        }
    }

    fun backspaceHex(): Int? {
        if (hexBuffer.isNotEmpty()) {
            hexBuffer = hexBuffer.dropLast(1)
        }
        return ColorMath.parseHex(hexBuffer, allowAlpha, alpha, allowShorthand = false)?.also { parsed ->
            val h = ColorMath.argbToHsva(parsed)
            if (h.saturation > 0.001f) hue = h.hue
            saturation = h.saturation
            value = h.value
            alpha = if (allowAlpha) h.alpha else 255
        }
    }

    fun commitOrSyncHex(): Int? {
        hexFocused = false
        val parsed = ColorMath.parseHex(hexBuffer, allowAlpha, alpha, allowShorthand = true)
        if (parsed != null) {
            setFromArgb(parsed)
            return currentArgb()
        }
        hexBuffer = ColorMath.formatHex(currentArgb(), allowAlpha)
        return null
    }

    fun tryPasteHex(clip: String): Int? {
        val parsed = ColorMath.parseHex(clip, allowAlpha, alpha, allowShorthand = true) ?: return null
        setFromArgb(parsed)
        return currentArgb()
    }

    fun computeLayout(
        viewportWidth: Int,
        viewportHeight: Int,
        dockTopY: Int,
        savedPresets: List<Int> = emptyList(),
    ): ColorPickerLayout {
        val w = min(224, (viewportWidth - 16).coerceAtLeast(180))
        val pad = 10
        val innerW = w - pad * 2
        val headerH = 22
        val svHueGap = if (viewportHeight >= 285) 10 else 7
        val hueH = 12
        val alphaH = if (allowAlpha) 12 else 0
        val alphaGap = if (allowAlpha) 8 else 0
        val hexRowH = 20
        val swatchRowH = 14

        val savedGap = 4
        val savedSize = 14
        val slotsPerRow = ((innerW + savedGap) / (savedSize + savedGap)).coerceAtLeast(4)
        val shownSaved = savedPresets.take((slotsPerRow * 2) - 1)
        val totalSavedSlots = 1 + shownSaved.size // slot 0 is the '+' add button
        val savedRows = ((totalSavedSlots + slotsPerRow - 1) / slotsPerRow).coerceIn(1, 2)
        val savedHeaderH = 11
        val savedSectionH = 8 + savedHeaderH + savedRows * savedSize + (savedRows - 1) * savedGap

        val fixedH = headerH + 6 + svHueGap + hueH + alphaGap + alphaH + 8 + hexRowH + 8 + swatchRowH + savedSectionH + pad
        val maxAllowedH = (dockTopY - 12).coerceAtMost(viewportHeight - 12).coerceAtLeast(164)
        val svH = (maxAllowedH - fixedH).coerceIn(48, 96)
        val h = fixedH + svH

        val maxX = (viewportWidth - w - 8).coerceAtLeast(8)
        val maxY = (min(dockTopY, viewportHeight) - h - 6).coerceAtLeast(6)
        val preferredX = if (anchorX + w > viewportWidth - 8 && anchorFlipLeftX != null) {
            anchorFlipLeftX!! - w - 8
        } else {
            anchorX
        }
        val x = preferredX.coerceIn(8, maxX)
        val y = anchorY.coerceIn(6, maxY)
        val popRect = UiRect(x, y, w, h)

        val innerX = x + pad
        val svY = y + headerH + 6
        val svRect = UiRect(innerX, svY, innerW, svH)

        val hueY = svRect.bottom + svHueGap
        val hueRect = UiRect(innerX, hueY, innerW, hueH)

        val alphaRect = if (allowAlpha) {
            UiRect(innerX, hueRect.bottom + alphaGap, innerW, alphaH)
        } else {
            null
        }

        val hexY = (alphaRect?.bottom ?: hueRect.bottom) + 8
        val previewSize = hexRowH
        val previewRect = UiRect(innerX, hexY, previewSize, hexRowH)
        val resetW = 34
        val copyW = 38
        val hexX = previewRect.right + 4
        val hexW = (innerX + innerW - hexX - resetW - copyW - 8).coerceAtLeast(52)
        val hexRect = UiRect(hexX, hexY, hexW, hexRowH)
        val copyRect = UiRect(hexRect.right + 4, hexY, copyW, hexRowH)
        val resetRect = UiRect(copyRect.right + 4, hexY, resetW, hexRowH)

        val swY = hexRect.bottom + 8
        val swCount = PRESET_SWATCHES.size
        val swGap = 4
        val swSize = ((innerW - swGap * (swCount - 1)) / swCount).coerceIn(10, swatchRowH)
        val totalSwW = swSize * swCount + swGap * (swCount - 1)
        val swStartX = innerX + (innerW - totalSwW) / 2
        val swatches = PRESET_SWATCHES.mapIndexed { idx, rgb ->
            val sx = swStartX + idx * (swSize + swGap)
            UiRect(sx, swY, swSize, swSize) to (0xFF000000.toInt() or (rgb and 0x00FFFFFF))
        }

        val savedLabelY = swY + swatchRowH + 8
        val savedGridY = savedLabelY + savedHeaderH
        val addBtnRect = UiRect(innerX, savedGridY, savedSize, savedSize)
        val savedRects = shownSaved.mapIndexed { idx, col ->
            val slot = idx + 1
            val colIdx = slot % slotsPerRow
            val rowIdx = slot / slotsPerRow
            val sx = innerX + colIdx * (savedSize + savedGap)
            val sy = savedGridY + rowIdx * (savedSize + savedGap)
            UiRect(sx, sy, savedSize, savedSize) to col
        }

        return ColorPickerLayout(
            popoverRect = popRect,
            svBoxRect = svRect,
            hueBarRect = hueRect,
            alphaBarRect = alphaRect,
            previewSwatchRect = previewRect,
            hexBoxRect = hexRect,
            copyBtnRect = copyRect,
            resetBtnRect = resetRect,
            swatchRects = swatches,
            savedPresetsLabelY = savedLabelY,
            addPresetBtnRect = addBtnRect,
            savedPresetRects = savedRects,
        )
    }

    companion object {
        val PRESET_SWATCHES: List<Int> = listOf(
            0x7AA2F7,
            0x5DA9E9,
            0x9D7CD8,
            0x73C991,
            0xD9A05B,
            0xE06C75,
            0x56B6C2,
            0xC678DD,
            0xECECEF,
            0x9496A1,
            0x2B2B32,
        )

        fun forArgb(
            target: ColorPickerTarget,
            label: String,
            initialArgb: Int,
            allowAlpha: Boolean,
            anchorX: Int,
            anchorY: Int,
            defaultArgb: Int = initialArgb,
        ): ColorPickerPopoverState {
            val h = ColorMath.argbToHsva(initialArgb)
            return ColorPickerPopoverState(
                target = target,
                label = label,
                allowAlpha = allowAlpha,
                defaultArgb = defaultArgb,
                anchorX = anchorX,
                anchorY = anchorY,
                hue = h.hue,
                saturation = h.saturation,
                value = h.value,
                alpha = if (allowAlpha) h.alpha else 255,
                hexBuffer = ColorMath.formatHex(initialArgb, allowAlpha),
            )
        }
    }
}
