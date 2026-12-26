package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.UiThemeTokens
import kotlin.math.roundToInt

/**
 * Unified 4-tier glass surface palette derived from [UiThemeTokens] and [panelOpacity].
 * Ensures translucent presets (e.g. Midnight Frost 66% or 62% opacity) visibly reveal the
 * Vulkan-blurred 3D Minecraft world while preserving WCAG AA text legibility across all surfaces.
 */
data class StrataPalette(
    val accent: Int,
    val accentFill: Int,
    val accentInk: Int,
    val accentSoft: Int,
    val accentBorder: Int,
    val shellBg: Int,
    val railBg: Int,
    val cardBg: Int,
    val cardHoverBg: Int,
    val cardEnabledBg: Int,
    val inputBg: Int,
    val popoverBg: Int,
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
    companion object {
        fun from(tokens: UiThemeTokens, panelOpacityRaw: Double, tintIntensityRaw: Double): StrataPalette {
            val opacity = panelOpacityRaw.coerceIn(0.45, 1.0)
            val tint = tintIntensityRaw.coerceIn(0.0, 1.0)
            val accent = (0xFF000000.toInt()) or (tokens.accentColor and 0x00FFFFFF)
            val (accentFill, accentInk) = ColorMath.accessibleAccentButton(accent)

            // Scale surface alpha aggressively enough below 0.85 so frosted glass visibly shows the blurred world!
            val isFrost = opacity < 0.80
            val shellAlpha = if (isFrost) {
                (opacity * 224.0).roundToInt().coerceIn(96, 210)
            } else {
                (opacity * 255.0).roundToInt().coerceIn(115, 252)
            }
            val railAlpha = if (isFrost) {
                ((opacity + 0.04) * 228.0).roundToInt().coerceIn(108, 224)
            } else {
                ((opacity + 0.04).coerceAtMost(1.0) * 255.0).roundToInt().coerceIn(128, 255)
            }
            val cardAlpha = if (isFrost) {
                ((opacity - 0.16).coerceAtLeast(0.36) * 220.0).roundToInt().coerceIn(74, 175)
            } else {
                ((opacity - 0.04).coerceAtLeast(0.42) * 255.0).roundToInt().coerceIn(108, 248)
            }
            val enabledAlpha = if (isFrost) {
                ((opacity - 0.06).coerceAtLeast(0.46) * 226.0).roundToInt().coerceIn(96, 198)
            } else {
                ((opacity + 0.02).coerceAtMost(1.0) * 255.0).roundToInt().coerceIn(124, 252)
            }

            val tintMix = tint * 0.24
            val shellRgb = UiDrawPrimitives.blendOver(0xFF0E1320.toInt(), accent, tintMix * 0.65) and 0x00FFFFFF
            val railRgb = UiDrawPrimitives.blendOver(0xFF0B0F1A.toInt(), accent, tintMix * 0.55) and 0x00FFFFFF
            val cardRgb = UiDrawPrimitives.blendOver(0xFF151C2B.toInt(), accent, tintMix * 0.70) and 0x00FFFFFF
            val cardHoverRgb = UiDrawPrimitives.blendOver(0xFF1B2438.toInt(), accent, tintMix * 0.85) and 0x00FFFFFF
            val cardEnabledRgb = UiDrawPrimitives.blendOver(0xFF1A253C.toInt(), accent, 0.16 + tintMix * 0.45) and 0x00FFFFFF
            val inputRgb = UiDrawPrimitives.blendOver(0xFF0C101B.toInt(), accent, tintMix * 0.40) and 0x00FFFFFF
            val popoverRgb = UiDrawPrimitives.blendOver(0xFF141B2B.toInt(), accent, tintMix * 0.60) and 0x00FFFFFF

            // Lighter backdrop scrim when panelOpacity is translucent so blurred world sky & geometry shine through!
            val scrimScale = ((opacity - 0.40) / 0.60).coerceIn(0.15, 1.0)
            val scrimTopA = if (isFrost) (0x0A + (0x14 * scrimScale).roundToInt()).coerceIn(0x0A, 0x22)
            else (0x18 + (0x2A * scrimScale).roundToInt()).coerceIn(0x16, 0x48)
            val scrimBotA = if (isFrost) (0x10 + (0x1C * scrimScale).roundToInt()).coerceIn(0x10, 0x2E)
            else (0x24 + (0x38 * scrimScale).roundToInt()).coerceIn(0x22, 0x60)

            return StrataPalette(
                accent = accent,
                accentFill = accentFill,
                accentInk = accentInk,
                accentSoft = UiDrawPrimitives.multiplyAlpha(accent, 0.20),
                accentBorder = UiDrawPrimitives.multiplyAlpha(accent, 0.62),
                shellBg = (shellAlpha shl 24) or shellRgb,
                railBg = (railAlpha shl 24) or railRgb,
                cardBg = (cardAlpha shl 24) or cardRgb,
                cardHoverBg = (cardAlpha.coerceAtLeast(155) shl 24) or cardHoverRgb,
                cardEnabledBg = (enabledAlpha shl 24) or cardEnabledRgb,
                inputBg = ((shellAlpha + 12).coerceAtMost(248) shl 24) or inputRgb,
                popoverBg = (0xFF shl 24) or popoverRgb, // Popovers stay crisp opaque for zero bleed-through
                borderSubtle = 0xFF28334A.toInt(),
                borderStrong = 0xFF3E4E6E.toInt(),
                textPrimary = 0xFFF8FAFC.toInt(),
                textSecondary = 0xFFB8C4DA.toInt(), // >= 8.5:1 on dark panels
                textMuted = 0xFF8E9DB8.toInt(),     // >= 5.5:1 on dark panels
                textDisabled = 0xFF75839E.toInt(),  // >= 4.0:1 on dark panels (meets >3.5:1 disabled bar)
                scrimTop = (scrimTopA shl 24) or 0x060912,
                scrimBottom = (scrimBotA shl 24) or 0x050811,
                panelOpacity = opacity,
                tintIntensity = tint,
            )
        }
    }
}

/**
 * Shared caret & select-all state for all editable single-line inputs (main search, inspector search,
 * keybinds search, modules search, Command Palette, and Color Picker hex input).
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

/**
 * Shared responsive chip-wrapping layout helper used identically for BOTH measuring card heights
 * and placing chip rects so Theme Studio, Modules Browser, and Inspector headers NEVER drift or clip.
 */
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

    fun computeShellRect(viewportWidth: Int, viewportHeight: Int): UiRect {
        val compact = viewportWidth <= 560 || viewportHeight <= 340
        val marginX = if (compact) 6 else 18
        val marginY = if (compact) 6 else 16
        val maxW = (viewportWidth - marginX * 2).coerceAtLeast(280)
        val maxH = (viewportHeight - marginY * 2).coerceAtLeast(200)
        val w = 912.coerceAtMost(maxW)
        val h = 508.coerceAtMost(maxH)
        val x = ((viewportWidth - w) / 2).coerceAtLeast(marginX)
        val y = ((viewportHeight - h) / 2).coerceAtLeast(marginY)
        return UiRect(x, y, w, h)
    }

    fun railWidthFor(shellW: Int): Int = when {
        shellW < 420 -> 112
        shellW < 640 -> 138
        else -> 166
    }

    fun iconForCategory(category: FeatureCategory): UiIcon = when (category) {
        FeatureCategory.DUNGEONS -> UiIcon.CAT_DUNGEONS
        FeatureCategory.KUUDRA -> UiIcon.CAT_COMBAT
        FeatureCategory.SLAYERS -> UiIcon.CAT_SLAYERS
        FeatureCategory.ECONOMY_HUD -> UiIcon.CAT_HUD
        FeatureCategory.FARMING -> UiIcon.CAT_GARDEN
        FeatureCategory.MINING -> UiIcon.CAT_MINING
        FeatureCategory.GENERAL -> UiIcon.CAT_GENERAL
    }

    /**
     * Renders an inline text buffer with real caret positioning and visible `Ctrl+A` selection highlight.
     */
    fun drawEditableText(
        canvas: UiCanvas,
        rect: UiRect,
        text: String,
        caretIndex: Int,
        selectAll: Boolean,
        focused: Boolean,
        placeholder: String,
        palette: StrataPalette,
        scale: Float = 0.80f,
        family: UiFontFamily = UiFontFamily.MEDIUM,
        padLeft: Int = 7,
        padRight: Int = 7,
    ) {
        val availW = (rect.w - padLeft - padRight).coerceAtLeast(16)
        val ty = rect.y + (rect.h - canvas.lineHeight(scale)) / 2f
        val tx = (rect.x + padLeft).toFloat()
        if (text.isEmpty()) {
            if (placeholder.isNotEmpty()) {
                val clip = UiTextUtils.truncate(placeholder, availW) { canvas.measureFontText(it, scale, UiFontFamily.REGULAR) }
                canvas.drawFontText(clip, tx, ty, palette.textDisabled, scale, shadow = false, family = UiFontFamily.REGULAR)
            }
            if (focused && (System.currentTimeMillis() / 520L) % 2L == 0L) {
                canvas.fillRect(rect.x + padLeft, rect.y + 4, 1, (rect.h - 8).coerceAtLeast(6), palette.accent)
            }
            return
        }
        val clampedCaret = caretIndex.coerceIn(0, text.length)
        val fullW = canvas.measureFontText(text, scale, family)
        // If text exceeds box width, show tail around caret cleanly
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
            canvas.fillRect(caretX, rect.y + 4, 1, (rect.h - 8).coerceAtLeast(6), palette.accent)
        }
    }
}

/**
 * Shared frame state passed from [ClickGuiRenderer] to focused pane renderers so every pane
 * contributes its hit regions, scroll zones, and hover tooltips cleanly with zero monolith coupling.
 */
internal class ClickGuiFrameContext(
    val controller: ClickGuiController,
    val modulesController: ModulesOverlayController,
    val modalController: SecurityModalController,
    val devController: DevOverlayController?,
    val runningMcVersion: String,
    val onOpenHudEditor: () -> Unit,
    val onInstallRelease: (dev.skyblock.platform.registry.RegistryRelease, String?) -> Unit,
    val onPlaySound: (String) -> Unit,
    val onToggleDevOverlay: (Boolean) -> Unit,
    val onCopyText: (String) -> Unit,
    val clickRegions: MutableList<ClickGuiRenderer.ClickRegion>,
    val scrollZones: MutableList<ClickGuiRenderer.ScrollZone>,
    var searchFocusedProvider: () -> Boolean,
    var setSearchFocused: (Boolean) -> Unit,
) {
    var canvas: UiCanvas? = null
    var viewportWidth: Int = 960
    var viewportHeight: Int = 540
    var mouseX: Int = 0
    var mouseY: Int = 0
    var shellRect: UiRect = UiRect(0, 0, 960, 540)
    var railRect: UiRect = UiRect(0, 0, 166, 540)
    var contentRect: UiRect = UiRect(166, 0, 794, 540)
    var profileBtnRect: UiRect = UiRect(0, 0, 140, 24)
    var palette: StrataPalette = StrataPalette.from(controller.runtime.currentTokens(), 0.92, 0.20)
    var pendingTooltip: ClickGuiRenderer.PendingTooltip? = null
    var activeLayer: UiClickLayer = UiClickLayer.COLUMNS

    // Cached per-frame category row counts so sidebar & header don't recompute rowsForCategory multiple times!
    val cachedCategoryRows = HashMap<FeatureCategory, List<CatalogFeatureRow>>(8)

    fun rowsForCategoryCached(cat: FeatureCategory): List<CatalogFeatureRow> =
        cachedCategoryRows.getOrPut(cat) { controller.rowsForCategory(cat) }

    fun addClick(
        rect: UiRect,
        layer: UiClickLayer,
        onLeft: () -> Unit,
        onRight: (() -> Unit)? = null,
        keepsActiveTextEdit: Boolean = false,
        cancelsActiveTextEditOnRight: Boolean = false,
    ) {
        clickRegions.add(
            ClickGuiRenderer.ClickRegion(
                rect = rect,
                layer = layer,
                onLeft = onLeft,
                onRight = onRight,
                keepsActiveTextEdit = keepsActiveTextEdit,
                cancelsActiveTextEditOnRight = cancelsActiveTextEditOnRight,
            )
        )
    }

    fun addScroll(rect: UiRect, layer: UiClickLayer, onScroll: (Double) -> Boolean) {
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
}
