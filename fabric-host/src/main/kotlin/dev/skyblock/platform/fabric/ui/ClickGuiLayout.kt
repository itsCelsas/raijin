package dev.skyblock.platform.fabric.ui

import dev.raijin.api.CanonicalCategory
import dev.raijin.api.UiThemeTokens
import kotlin.math.roundToInt

/**
 * Unified glass surface palette derived from [UiThemeTokens] and [panelOpacity].
 */
data class RaijinPalette(
    val accent: Int,
    val accentFill: Int,
    val accentInk: Int,
    val accentSoft: Int,
    val accentBorder: Int,
    val panelBg: Int,
    val headerBg: Int,
    val rowBg: Int,
    val rowHoverBg: Int,
    val rowEnabledBg: Int,
    val dropdownBodyBg: Int,
    val inputBg: Int,
    val popoverBg: Int,
    val dockBg: Int,
    val borderSubtle: Int,
    val borderStrong: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textMuted: Int,
    val textDisabled: Int,
    val scrimTop: Int,
    val scrimBottom: Int,
    val panelOpacity: Double,
    val tintIntensity: Double,
) {
    // Compatibility aliases used by shared dialog primitives (KeybindCaptureDialog, etc.)
    val cardHoverBg: Int get() = rowHoverBg
    val cardBg: Int get() = rowBg
    val cardEnabledBg: Int get() = rowEnabledBg

    companion object {
        const val SCRIM_TOP_ARGB: Int = 0x3408080A
        const val SCRIM_BOTTOM_ARGB: Int = 0x46060608

        fun from(tokens: UiThemeTokens, panelOpacityRaw: Double, tintIntensityRaw: Double): RaijinPalette {
            val opacity = panelOpacityRaw.coerceIn(0.45, 1.0)
            val tint = tintIntensityRaw.coerceIn(0.0, 1.0)
            val accent = (0xFF000000.toInt()) or (tokens.accentColor and 0x00FFFFFF)
            val (accentFill, accentInk) = ColorMath.accessibleAccentButton(accent)

            val panelAlpha = (opacity * 246.0).roundToInt().coerceIn(112, 246)
            val headerAlpha = (panelAlpha + 8).coerceIn(124, 252)
            val rowAlpha = panelAlpha
            val enabledAlpha = (panelAlpha + 4).coerceIn(118, 250)
            val dropAlpha = (panelAlpha + 6).coerceIn(118, 250)

            // True neutral charcoal base (tint only applies if user explicitly raises surfaceTintIntensity)
            val tintMix = tint * 0.16
            val panelRgb = UiDrawPrimitives.blendOver(0xFF141417.toInt(), accent, tintMix) and 0x00FFFFFF
            val headerRgb = UiDrawPrimitives.blendOver(0xFF1B1B1F.toInt(), accent, tintMix) and 0x00FFFFFF
            val rowRgb = UiDrawPrimitives.blendOver(0xFF141417.toInt(), accent, tintMix) and 0x00FFFFFF
            val rowHoverRgb = UiDrawPrimitives.blendOver(0xFF202026.toInt(), accent, tintMix) and 0x00FFFFFF
            val rowEnabledRgb = UiDrawPrimitives.blendOver(0xFF1C1E26.toInt(), accent, 0.14 + tintMix) and 0x00FFFFFF
            val dropRgb = UiDrawPrimitives.blendOver(0xFF101013.toInt(), accent, tintMix * 0.5) and 0x00FFFFFF
            val inputRgb = UiDrawPrimitives.blendOver(0xFF0E0E11.toInt(), accent, tintMix * 0.4) and 0x00FFFFFF
            val popoverRgb = UiDrawPrimitives.blendOver(0xFF16161A.toInt(), accent, tintMix) and 0x00FFFFFF
            val dockRgb = UiDrawPrimitives.blendOver(0xFF151519.toInt(), accent, tintMix) and 0x00FFFFFF

            return RaijinPalette(
                accent = accent,
                accentFill = accentFill,
                accentInk = accentInk,
                accentSoft = UiDrawPrimitives.multiplyAlpha(accent, 0.20),
                accentBorder = UiDrawPrimitives.multiplyAlpha(accent, 0.58),
                panelBg = (panelAlpha shl 24) or panelRgb,
                headerBg = (headerAlpha shl 24) or headerRgb,
                rowBg = (rowAlpha shl 24) or rowRgb,
                rowHoverBg = (rowAlpha.coerceAtLeast(180) shl 24) or rowHoverRgb,
                rowEnabledBg = (enabledAlpha shl 24) or rowEnabledRgb,
                dropdownBodyBg = (dropAlpha shl 24) or dropRgb,
                inputBg = ((panelAlpha + 6).coerceAtMost(248) shl 24) or inputRgb,
                popoverBg = (0xF8 shl 24) or popoverRgb,
                dockBg = (headerAlpha.coerceAtLeast(225) shl 24) or dockRgb,
                borderSubtle = 0xFF282830.toInt(),
                borderStrong = 0xFF3C3C48.toInt(),
                textPrimary = 0xFFECECEF.toInt(),
                textSecondary = 0xFFB2B2BE.toInt(),
                textMuted = 0xFF8C8C9A.toInt(),
                textDisabled = 0xFF686876.toInt(),
                scrimTop = SCRIM_TOP_ARGB,
                scrimBottom = SCRIM_BOTTOM_ARGB,
                panelOpacity = opacity,
                tintIntensity = tint,
            )
        }
    }
}

/**
 * Shared caret and select-all state for editable single-line text boxes.
 */
class UiCaretState(
    var caretIndex: Int = 0,
    var selectAll: Boolean = false,
) {
    fun clamp(text: String): Int {
        caretIndex = caretIndex.coerceIn(0, text.length)
        return caretIndex
    }

    fun syncToEnd(text: String) {
        caretIndex = text.length
        selectAll = false
    }

    fun insert(text: String, chunk: String, maxLength: Int = 256): String {
        val clean = chunk.filter { !it.isISOControl() }
        if (clean.isEmpty()) return text
        val base = if (selectAll) {
            caretIndex = 0
            selectAll = false
            ""
        } else {
            text
        }
        val rem = (maxLength - base.length).coerceAtLeast(0)
        if (rem <= 0) return base
        val ins = clean.take(rem)
        val pos = caretIndex.coerceIn(0, base.length)
        val updated = base.substring(0, pos) + ins + base.substring(pos)
        caretIndex = pos + ins.length
        return updated
    }

    fun backspace(text: String, deleteAll: Boolean = false): String {
        if (deleteAll || selectAll) {
            caretIndex = 0
            selectAll = false
            return ""
        }
        val pos = caretIndex.coerceIn(0, text.length)
        if (pos <= 0) return text
        val updated = text.substring(0, pos - 1) + text.substring(pos)
        caretIndex = pos - 1
        return updated
    }

    fun deleteForward(text: String): String {
        if (selectAll) {
            caretIndex = 0
            selectAll = false
            return ""
        }
        val pos = caretIndex.coerceIn(0, text.length)
        if (pos >= text.length) return text
        return text.substring(0, pos) + text.substring(pos + 1)
    }

    fun move(text: String, delta: Int) {
        selectAll = false
        caretIndex = (caretIndex.coerceIn(0, text.length) + delta).coerceIn(0, text.length)
    }

    fun moveToEdge(text: String, end: Boolean) {
        selectAll = false
        caretIndex = if (end) text.length else 0
    }

    fun armSelectAll(text: String) {
        selectAll = text.isNotEmpty()
        caretIndex = text.length
    }
}

object ClickGuiLayoutMath {
    data class WrappedItem(val index: Int, val rect: UiRect)
    data class WrappedResult(val items: List<WrappedItem>, val totalHeight: Int, val rowCount: Int)

    fun layoutWrappedChips(
        startX: Int,
        startY: Int,
        maxWidth: Int,
        itemWidths: List<Int>,
        rowHeight: Int,
        gapX: Int = 6,
        gapY: Int = 6,
    ): WrappedResult {
        if (itemWidths.isEmpty()) return WrappedResult(emptyList(), 0, 0)
        val out = ArrayList<WrappedItem>(itemWidths.size)
        var cx = startX
        var cy = startY
        var rows = 1
        val limitX = startX + maxWidth.coerceAtLeast(24)
        for ((idx, rawW) in itemWidths.withIndex()) {
            val w = rawW.coerceAtMost(maxWidth.coerceAtLeast(24))
            if (cx > startX && cx + w > limitX) {
                cx = startX
                cy += rowHeight + gapY
                rows++
            }
            out.add(WrappedItem(idx, UiRect(cx, cy, w, rowHeight)))
            cx += w + gapX
        }
        val totalH = rows * rowHeight + (rows - 1) * gapY
        return WrappedResult(out, totalH, rows)
    }

    fun iconForCanonicalCategory(cat: CanonicalCategory): UiIcon = when (cat) {
        CanonicalCategory.DUNGEONS -> UiIcon.CAT_DUNGEONS
        CanonicalCategory.FLOOR7_BOSS -> UiIcon.CAT_COMBAT
        CanonicalCategory.SKYBLOCK -> UiIcon.CAT_GARDEN
        CanonicalCategory.RENDER_VISUAL -> UiIcon.CAT_HUD
        CanonicalCategory.NETHER_KUUDRA -> UiIcon.CAT_SLAYERS
        CanonicalCategory.GENERAL -> UiIcon.CAT_GENERAL
        CanonicalCategory.MISC -> UiIcon.CAT_ALL
        CanonicalCategory.DEV -> UiIcon.TERMINAL
    }

    fun drawEditableText(
        canvas: UiCanvas,
        rect: UiRect,
        text: String,
        caretIndex: Int,
        selectAll: Boolean,
        focused: Boolean,
        placeholder: String,
        palette: RaijinPalette,
        scale: Float = 0.78f,
        family: UiFontFamily = UiFontFamily.MEDIUM,
        padLeft: Int = 6,
        padRight: Int = 6,
    ) {
        val availW = (rect.w - padLeft - padRight).coerceAtLeast(16)
        val ty = rect.y + (rect.h - canvas.lineHeight(scale)) / 2f
        val tx = (rect.x + padLeft).toFloat()
        val caretPadY = if (rect.h <= 14) 2 else 4
        val caretH = (rect.h - caretPadY * 2).coerceAtLeast(4)
        if (text.isEmpty()) {
            if (placeholder.isNotEmpty()) {
                val clip = UiTextUtils.truncate(placeholder, availW) { canvas.measureFontText(it, scale, UiFontFamily.REGULAR) }
                canvas.drawFontText(clip, tx, ty, palette.textMuted, scale, shadow = false, family = UiFontFamily.REGULAR)
            }
            if (focused && (System.currentTimeMillis() / 520L) % 2L == 0L) {
                canvas.fillRect(rect.x + padLeft, rect.y + caretPadY, 1, caretH, palette.accent)
            }
            return
        }
        val clampedCaret = caretIndex.coerceIn(0, text.length)
        val fullW = canvas.measureFontText(text, scale, family)
        val visibleText: String
        val visibleCaretIdx: Int
        if (fullW <= availW) {
            visibleText = text
            visibleCaretIdx = clampedCaret
        } else {
            var start = (clampedCaret - 1).coerceAtLeast(0)
            while (start > 0 && canvas.measureFontText(text.substring(start - 1, clampedCaret), scale, family) < availW - 14) {
                start--
            }
            var end = clampedCaret
            while (end < text.length && canvas.measureFontText(text.substring(start, end + 1), scale, family) <= availW) {
                end++
            }
            visibleText = text.substring(start, end)
            visibleCaretIdx = (clampedCaret - start).coerceIn(0, visibleText.length)
        }
        val textW = canvas.measureFontText(visibleText, scale, family)
        if (focused && selectAll) {
            UiDrawPrimitives.fillRoundedRect(
                canvas,
                tx - 1f,
                ty - 1f,
                (textW + 2).coerceAtMost(availW).toFloat(),
                (canvas.lineHeight(scale) + 2).toFloat(),
                2.5f,
                UiDrawPrimitives.multiplyAlpha(palette.accent, 0.34),
            )
        }
        canvas.drawFontText(visibleText, tx, ty, palette.textPrimary, scale, shadow = false, family = family)
        if (focused && !selectAll && (System.currentTimeMillis() / 520L) % 2L == 0L) {
            val prefixW = canvas.measureFontText(visibleText.substring(0, visibleCaretIdx), scale, family)
            val caretX = (rect.x + padLeft + prefixW).coerceAtMost(rect.right - padRight)
            canvas.fillRect(caretX, rect.y + caretPadY, 1, caretH, palette.accent)
        }
    }

    fun drawThinScrollbar(
        canvas: UiCanvas,
        x: Int,
        topY: Int,
        trackHeight: Int,
        visibleHeight: Int,
        totalHeight: Int,
        scrollOffset: Int,
        maxScroll: Int,
        accentArgb: Int = 0x66FFFFFF,
    ) {
        if (maxScroll <= 0 || trackHeight < 8 || totalHeight <= 0) return
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), topY.toFloat(), 2f, trackHeight.toFloat(), 1f, 0x16FFFFFF)
        val minThumb = kotlin.math.min(14, trackHeight)
        val thumbH = ((visibleHeight.toFloat() / totalHeight.coerceAtLeast(1)) * trackHeight)
            .roundToInt()
            .coerceIn(minThumb, trackHeight)
        val travel = (trackHeight - thumbH).coerceAtLeast(0)
        val thumbY = topY + ((scrollOffset.toFloat() / maxScroll.coerceAtLeast(1)) * travel).roundToInt()
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), thumbY.toFloat(), 2f, thumbH.toFloat(), 1f, accentArgb)
    }
}

/**
 * Shared frame state passed from [ClickGuiRenderer] to panel, setting, dock, and overlay renderers.
 */
internal class ClickGuiFrameContext(
    val controller: ClickGuiController,
    val onPlaySound: (String) -> Unit,
    val onCopyText: (String) -> Unit,
    val clickRegions: MutableList<ClickGuiRenderer.ClickRegion>,
    val scrollZones: MutableList<ClickGuiRenderer.ScrollZone>,
    var searchFocusedProvider: () -> Boolean,
    var setSearchFocused: (Boolean) -> Unit,
) {
    var viewportWidth: Int = 960
    var viewportHeight: Int = 540
    var mouseX: Int = 0
    var mouseY: Int = 0
    var dockRect: UiRect = UiRect(0, 500, 960, 26)
    var dockPillRects: List<UiRect> = emptyList()
    var hudBtnRect: UiRect = UiRect(0, 500, 44, 24)
    var hoveredPanelId: String? = null
    var palette: RaijinPalette = RaijinPalette.from(controller.configStore.currentTokens(), 0.92, 0.22)
    var pendingTooltip: ClickGuiRenderer.PendingTooltip? = null
    var activeLayer: UiClickLayer = UiClickLayer.PANELS

    fun addClick(
        rect: UiRect,
        layer: UiClickLayer,
        onLeft: () -> Unit,
        onRight: (() -> Unit)? = null,
        onMiddle: (() -> Unit)? = null,
        keepsActiveTextEdit: Boolean = false,
        cancelsActiveTextEditOnRight: Boolean = false,
    ) {
        if (rect.w <= 0 || rect.h <= 0) return
        clickRegions.add(
            ClickGuiRenderer.ClickRegion(
                rect = rect,
                layer = layer,
                onLeft = onLeft,
                onRight = onRight,
                onMiddle = onMiddle,
                keepsActiveTextEdit = keepsActiveTextEdit,
                cancelsActiveTextEditOnRight = cancelsActiveTextEditOnRight,
            )
        )
    }

    fun addScroll(rect: UiRect, layer: UiClickLayer, onScroll: (Double) -> Boolean) {
        if (rect.w <= 0 || rect.h <= 0) return
        scrollZones.add(ClickGuiRenderer.ScrollZone(rect, layer, onScroll))
    }

    fun requestTooltip(
        title: String,
        subtitle: String?,
        bodyLines: List<String>,
        hint: String?,
        avoidRect: UiRect?,
    ) {
        pendingTooltip = ClickGuiRenderer.PendingTooltip(title, subtitle, bodyLines, hint, avoidRect)
    }

    fun hoveredInLayer(rect: UiRect, layer: UiClickLayer): Boolean =
        activeLayer == layer && rect.contains(mouseX.toDouble(), mouseY.toDouble())

    fun isOverDockPills(x: Double = mouseX.toDouble(), y: Double = mouseY.toDouble()): Boolean =
        dockPillRects.any { it.contains(x, y) }

    fun hoveredInPanel(panelId: String, rect: UiRect): Boolean =
        activeLayer == UiClickLayer.PANELS && hoveredPanelId == panelId && rect.contains(mouseX.toDouble(), mouseY.toDouble())
}
