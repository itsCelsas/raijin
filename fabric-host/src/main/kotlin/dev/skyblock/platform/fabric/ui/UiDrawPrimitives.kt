package dev.skyblock.platform.fabric.ui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Resolution-independent 2D drawing surface backed by Minecraft's [GuiGraphicsExtractor]
 * or a headless test canvas.
 */
interface UiCanvas {
    val pixelDensity: Int
    fun withPhysicalPixels(block: () -> Unit)
    fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int)
    fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int)
    fun fillGradient(x: Int, y: Int, w: Int, h: Int, topArgb: Int, bottomArgb: Int) {
        if (w <= 0 || h <= 0) return
        val mid = UiDrawPrimitives.lerpArgb(topArgb, bottomArgb, 0.5)
        fillRect(x, y, w, h, mid)
    }
    fun fillRoundedSurface(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        argb: Int,
        roundTop: Boolean = true,
        roundBottom: Boolean = true,
        roundLeft: Boolean = true,
        roundRight: Boolean = true,
    ): Boolean = false

    fun strokeRoundedSurface(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        argb: Int,
        thickness: Float = 1f,
    ): Boolean = false

    fun drawGaussianShadow(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        offsetY: Float = 4f,
        spread: Float = 8f,
        maxAlpha: Int = 0x60,
    ): Boolean = false

    fun fillSmoothCircle(cx: Float, cy: Float, radius: Float, argb: Int): Boolean = false
    fun drawChevronSprite(cx: Float, cy: Float, expanded: Boolean, argb: Int): Boolean = false
    fun drawStrataLogo(x: Float, y: Float, size: Float): Boolean = false
    fun drawHsvSvSquare(x: Int, y: Int, w: Int, h: Int, hue: Float): Boolean = false
    fun drawHsvHueStrip(x: Int, y: Int, w: Int, h: Int): Boolean = false
    fun drawAlphaChecker(x: Int, y: Int, w: Int, h: Int): Boolean = false
    fun blurBackdrop() {}

    fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float = 1f, shadow: Boolean = false)
    fun drawStyledText(
        text: String,
        x: Float,
        y: Float,
        argb: Int,
        scale: Float = 1f,
        shadow: Boolean = false,
        bold: Boolean = false,
    ) = drawText(text, x, y, argb, scale, shadow)
    fun measureText(text: String, scale: Float = 1f): Int
    fun measureStyledText(text: String, scale: Float = 1f, bold: Boolean = false): Int = measureText(text, scale)
    fun lineHeight(scale: Float = 1f): Int
    fun pushScissor(x: Int, y: Int, w: Int, h: Int)
    fun popScissor()
}

/**
 * High-DPI batched UI drawing primitives delivering flagship smooth corners, circular controls,
 * subtle depth shadows, vector icons, and the Strata 3-layer isometric emblem at 240+ FPS.
 */
object UiDrawPrimitives {

    fun multiplyAlpha(argb: Int, factor: Double): Int {
        val a = (argb ushr 24) and 0xFF
        val na = (a * factor.coerceIn(0.0, 1.0)).roundToInt().coerceIn(0, 255)
        if (na == 0) return 0
        return (na shl 24) or (argb and 0x00FFFFFF)
    }

    fun lerpArgb(a: Int, b: Int, tRaw: Double): Int {
        val t = tRaw.coerceIn(0.0, 1.0)
        val aa = (a ushr 24) and 0xFF
        val ar = (a shr 16) and 0xFF
        val ag = (a shr 8) and 0xFF
        val ab = a and 0xFF
        val ba = (b ushr 24) and 0xFF
        val br = (b shr 16) and 0xFF
        val bg = (b shr 8) and 0xFF
        val bb = b and 0xFF
        val oa = (aa + (ba - aa) * t).roundToInt().coerceIn(0, 255)
        val or = (ar + (br - ar) * t).roundToInt().coerceIn(0, 255)
        val og = (ag + (bg - ag) * t).roundToInt().coerceIn(0, 255)
        val ob = (ab + (bb - ab) * t).roundToInt().coerceIn(0, 255)
        return (oa shl 24) or (or shl 16) or (og shl 8) or ob
    }

    fun blendOver(baseArgb: Int, overlayRgb: Int, factor: Double): Int {
        val t = factor.coerceIn(0.0, 1.0)
        val a = (baseArgb ushr 24) and 0xFF
        val br = (baseArgb shr 16) and 0xFF
        val bg = (baseArgb shr 8) and 0xFF
        val bb = baseArgb and 0xFF
        val or = (overlayRgb shr 16) and 0xFF
        val og = (overlayRgb shr 8) and 0xFF
        val ob = overlayRgb and 0xFF
        val r = (br + (or - br) * t).roundToInt().coerceIn(0, 255)
        val g = (bg + (og - bg) * t).roundToInt().coerceIn(0, 255)
        val b = (bb + (ob - bb) * t).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Soft 2-tier elevation shadow (ultra-fast batched quads).
     */
    fun drawSoftShadow(
        canvas: UiCanvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        offsetY: Float = 3f,
        spread: Float = 8f,
        maxAlpha: Int = 0x62,
    ) {
        if (w <= 0f || h <= 0f) return
        if (canvas.drawGaussianShadow(x, y, w, h, radius, offsetY, spread, maxAlpha)) return
        val xi = x.roundToInt()
        val yi = y.roundToInt()
        val wi = w.roundToInt()
        val hi = h.roundToInt()
        val dy = offsetY.roundToInt().coerceIn(1, 5)
        val sp = spread.roundToInt().coerceIn(1, 5)
        val outerA = (maxAlpha * 0.30).roundToInt().coerceIn(5, 255) shl 24
        val innerA = (maxAlpha * 0.56).roundToInt().coerceIn(9, 255) shl 24
        canvas.fillRect(xi - sp, yi + dy, wi + sp * 2, hi + sp, outerA)
        canvas.fillRect(xi - 1, yi + 1, wi + 2, hi + dy, innerA)
    }

    /**
     * Smooth anti-aliased rounded rectangle (SDF 9-slice GPU texture when available,
     * falling back to physical-pixel scanlines in headless tests).
     */
    fun fillRoundedRect(
        canvas: UiCanvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        argb: Int,
        roundTop: Boolean = true,
        roundBottom: Boolean = true,
        roundLeft: Boolean = true,
        roundRight: Boolean = true,
    ) {
        if (w <= 0f || h <= 0f || ((argb ushr 24) and 0xFF) == 0) return
        if (canvas.fillRoundedSurface(x, y, w, h, radius, argb, roundTop, roundBottom, roundLeft, roundRight)) return
        val d = canvas.pixelDensity.coerceIn(1, 4)
        val px = (x * d).roundToInt()
        val py = (y * d).roundToInt()
        val pw = (w * d).roundToInt()
        val ph = (h * d).roundToInt()
        if (pw <= 0 || ph <= 0) return

        val pr = (radius * d).roundToInt().coerceIn(0, min(pw, ph) / 2).coerceAtMost(8)
        if (pr <= 1 || (!roundTop && !roundBottom)) {
            canvas.withPhysicalPixels {
                canvas.fillPhysicalRect(px, py, pw, ph, argb)
            }
            return
        }

        val topR = if (roundTop) pr else 0
        val botR = if (roundBottom) pr else 0

        canvas.withPhysicalPixels {
            val midH = ph - topR - botR
            if (midH > 0) {
                canvas.fillPhysicalRect(px, py + topR, pw, midH, argb)
            }
            if (roundTop) {
                var row = 0
                while (row < topR) {
                    val dy = topR - row - 0.5
                    val inset = (topR - sqrt(max(0.0, topR * topR - dy * dy))).roundToInt().coerceIn(0, pw / 2)
                    var run = 1
                    while (row + run < topR) {
                        val ndy = topR - (row + run) - 0.5
                        val nInset = (topR - sqrt(max(0.0, topR * topR - ndy * ndy))).roundToInt().coerceIn(0, pw / 2)
                        if (nInset != inset) break
                        run++
                    }
                    canvas.fillPhysicalRect(px + inset, py + row, (pw - inset * 2).coerceAtLeast(1), run, argb)
                    row += run
                }
            }
            if (roundBottom) {
                var row = 0
                while (row < botR) {
                    val dy = row + 0.5
                    val inset = (botR - sqrt(max(0.0, botR * botR - dy * dy))).roundToInt().coerceIn(0, pw / 2)
                    var run = 1
                    while (row + run < botR) {
                        val ndy = (row + run) + 0.5
                        val nInset = (botR - sqrt(max(0.0, botR * botR - ndy * ndy))).roundToInt().coerceIn(0, pw / 2)
                        if (nInset != inset) break
                        run++
                    }
                    canvas.fillPhysicalRect(px + inset, py + ph - botR + row, (pw - inset * 2).coerceAtLeast(1), run, argb)
                    row += run
                }
            }
        }
    }

    fun fillTopRoundedRect(canvas: UiCanvas, x: Float, y: Float, w: Float, h: Float, radius: Float, argb: Int) {
        fillRoundedRect(canvas, x, y, w, h, radius, argb, roundTop = true, roundBottom = false)
    }

    fun fillBottomRoundedRect(canvas: UiCanvas, x: Float, y: Float, w: Float, h: Float, radius: Float, argb: Int) {
        fillRoundedRect(canvas, x, y, w, h, radius, argb, roundTop = false, roundBottom = true)
    }

    /**
     * Crisp 1px-physical rounded outline border with clean corner pixels.
     */
    fun strokeRoundedRect(
        canvas: UiCanvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        argb: Int,
        thickness: Float = 1f,
    ) {
        if (w <= 0f || h <= 0f || ((argb ushr 24) and 0xFF) == 0) return
        if (canvas.strokeRoundedSurface(x, y, w, h, radius, argb, thickness)) return
        val d = canvas.pixelDensity.coerceIn(1, 4)
        val px = (x * d).roundToInt()
        val py = (y * d).roundToInt()
        val pw = (w * d).roundToInt()
        val ph = (h * d).roundToInt()
        if (pw <= 1 || ph <= 1) return

        val t = (thickness * d).roundToInt().coerceIn(1, max(1, min(pw, ph) / 4))
        val r = (radius * d).roundToInt().coerceIn(0, min(pw, ph) / 2).coerceAtMost(8)

        canvas.withPhysicalPixels {
            if (r <= 1) {
                canvas.fillPhysicalRect(px, py, pw, t, argb)
                canvas.fillPhysicalRect(px, py + ph - t, pw, t, argb)
                canvas.fillPhysicalRect(px, py + t, t, (ph - t * 2).coerceAtLeast(0), argb)
                canvas.fillPhysicalRect(px + pw - t, py + t, t, (ph - t * 2).coerceAtLeast(0), argb)
                return@withPhysicalPixels
            }
            val inset = min(r, max(1, d))
            canvas.fillPhysicalRect(px + inset, py, (pw - inset * 2).coerceAtLeast(1), t, argb)
            canvas.fillPhysicalRect(px + inset, py + ph - t, (pw - inset * 2).coerceAtLeast(1), t, argb)
            canvas.fillPhysicalRect(px, py + inset, t, (ph - inset * 2).coerceAtLeast(1), argb)
            canvas.fillPhysicalRect(px + pw - t, py + inset, t, (ph - inset * 2).coerceAtLeast(1), argb)
        }
    }

    /**
     * Smooth high-DPI filled circle rendered in physical pixels.
     */
    fun fillCircle(canvas: UiCanvas, cx: Float, cy: Float, radius: Float, argb: Int) {
        if (radius <= 0f || ((argb ushr 24) and 0xFF) == 0) return
        if (canvas.fillSmoothCircle(cx, cy, radius, argb)) return
        val diameter = radius * 2f
        fillRoundedRect(canvas, cx - radius, cy - radius, diameter, diameter, radius, argb)
    }

    fun strokeCircle(canvas: UiCanvas, cx: Float, cy: Float, radius: Float, argb: Int, thickness: Float = 1f) {
        val diameter = radius * 2f
        strokeRoundedRect(canvas, cx - radius, cy - radius, diameter, diameter, radius, argb, thickness)
    }

    /**
     * Modern capsule toggle switch (OneConfig / Linear style) with smooth pill track & circular thumb.
     */
    fun drawToggleSwitch(
        canvas: UiCanvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        enabled: Boolean,
        accentArgb: Int,
        hovered: Boolean = false,
        offTrackArgb: Int = 0xFF282F40.toInt(),
        offBorderArgb: Int = 0xFF424C63.toInt(),
    ) {
        val r = h / 2f
        val trackBg = when {
            enabled && hovered -> blendOver(accentArgb, 0xFFFFFF, 0.16)
            enabled -> accentArgb
            hovered -> blendOver(offTrackArgb, 0xFFFFFF, 0.10)
            else -> offTrackArgb
        }
        fillRoundedRect(canvas, x, y, w, h, r, trackBg)
        if (!enabled) {
            strokeRoundedRect(canvas, x, y, w, h, r, offBorderArgb, 1f)
        }
        val knobR = ((h - 4f) / 2f).coerceAtLeast(2.2f)
        val knobCx = if (enabled) x + w - r else x + r
        val knobCy = y + r
        fillCircle(canvas, knobCx, knobCy, knobR, if (enabled) 0xFFFFFFFF.toInt() else 0xFFC8D0DE.toInt())
    }

    /**
     * Draws the Strata 3-layer isometric brand emblem (derived from assets/icon.svg)
     * in 10 batched physical-pixel quads so it stays crisp and ultra-fast.
     */
    fun drawStrataEmblem(canvas: UiCanvas, x: Float, y: Float, size: Float) {
        if (canvas.drawStrataLogo(x, y, size)) return
        val d = canvas.pixelDensity.coerceIn(1, 4)
        val px = (x * d).roundToInt()
        val py = (y * d).roundToInt()
        val ps = (size * d).roundToInt().coerceAtLeast(10)
        val cx = px + ps / 2
        val slabH = max(2, (ps * 0.16f).roundToInt())
        val baseW = (ps * 0.84f).roundToInt().coerceAtLeast(8)
        val midW = (ps * 0.84f).roundToInt().coerceAtLeast(8)
        val topW = (ps * 0.76f).roundToInt().coerceAtLeast(6)

        canvas.withPhysicalPixels {
            // Bottom stratum (Version Adapter Foundation - slate)
            val y3 = py + (ps * 0.72f).roundToInt()
            canvas.fillPhysicalRect(cx - baseW / 2, y3, baseW / 2, slabH, 0xFF2B3548.toInt())
            canvas.fillPhysicalRect(cx, y3, baseW - baseW / 2, slabH, 0xFF42506A.toInt())
            canvas.fillPhysicalRect(cx - baseW / 2 + 2, y3 - 1, (baseW - 4).coerceAtLeast(2), 1, 0xFF4E5E7C.toInt())

            // Middle stratum (Host Core + Sandbox Boundary - cobalt)
            val y2 = py + (ps * 0.46f).roundToInt()
            canvas.fillPhysicalRect(cx - midW / 2, y2, midW / 2, slabH, 0xFF2A4D82.toInt())
            canvas.fillPhysicalRect(cx, y2, midW - midW / 2, slabH, 0xFF487EC9.toInt())
            canvas.fillPhysicalRect(cx - midW / 2 + 2, y2 - 1, (midW - 4).coerceAtLeast(2), 1, 0xFF609BE8.toInt())

            // Top stratum (Sandboxed Module Slot Block - luminous Strata blue)
            val y1 = py + (ps * 0.18f).roundToInt()
            canvas.fillPhysicalRect(cx - topW / 2, y1 + slabH / 2, topW / 2, slabH, 0xFF3264B6.toInt())
            canvas.fillPhysicalRect(cx, y1 + slabH / 2, topW - topW / 2, slabH, 0xFF5B9CF6.toInt())
            canvas.fillPhysicalRect(cx - topW / 2 + 2, y1, (topW - 4).coerceAtLeast(4), max(2, slabH / 2 + 1), 0xFF8CC2FF.toInt())
            // Recessed luminous center tile on top face
            val coreW = max(3, (topW * 0.42f).roundToInt())
            canvas.fillPhysicalRect(cx - coreW / 2, y1 + 1, coreW, max(1, slabH / 2), 0xF0EAF4FF.toInt())
        }
    }

    /**
     * Crisp anti-aliased SDF chevron pointing down (expanded=true) or right (expanded=false),
     * with a continuous connected-pixel fallback for headless canvases.
     */
    fun drawChevron(canvas: UiCanvas, cx: Float, cy: Float, expanded: Boolean, argb: Int) {
        if (canvas.drawChevronSprite(cx, cy, expanded, argb)) return
        val d = canvas.pixelDensity.coerceIn(1, 4)
        val x = (cx * d).roundToInt()
        val y = (cy * d).roundToInt()
        val halfSpan = max(2, (2.2f * d).roundToInt())
        val thick = max(1, (0.9f * d).roundToInt())
        canvas.withPhysicalPixels {
            if (expanded) {
                for (i in 0..halfSpan) {
                    canvas.fillPhysicalRect(x - halfSpan + i, y - halfSpan / 2 + i, thick, thick, argb)
                    canvas.fillPhysicalRect(x + halfSpan - i, y - halfSpan / 2 + i, thick, thick, argb)
                }
            } else {
                for (i in 0..halfSpan) {
                    canvas.fillPhysicalRect(x - halfSpan / 2 + i, y - halfSpan + i, thick, thick, argb)
                    canvas.fillPhysicalRect(x - halfSpan / 2 + i, y + halfSpan - i, thick, thick, argb)
                }
            }
        }
    }

    /**
     * Crisp vector magnifying glass icon for search inputs (7 batched quads).
     */
    fun drawSearchIcon(canvas: UiCanvas, cx: Float, cy: Float, argb: Int) {
        strokeCircle(canvas, cx - 1f, cy - 1f, 2.8f, argb, 0.85f)
        val d = canvas.pixelDensity.coerceIn(1, 4)
        val sx = ((cx + 1.2f) * d).roundToInt()
        val sy = ((cy + 1.2f) * d).roundToInt()
        val step = max(1, (0.9f * d).roundToInt())
        canvas.withPhysicalPixels {
            canvas.fillPhysicalRect(sx, sy, step, step, argb)
            canvas.fillPhysicalRect(sx + step, sy + step, step, step, argb)
            canvas.fillPhysicalRect(sx + step * 2, sy + step * 2, step, step, argb)
        }
    }

    fun drawCheckmark(canvas: UiCanvas, boxX: Float, boxY: Float, boxSize: Float, argb: Int = 0xFFFFFFFF.toInt()) {
        val d = canvas.pixelDensity.coerceIn(1, 4)
        val x = (boxX * d).roundToInt()
        val y = (boxY * d).roundToInt()
        val s = (boxSize * d).roundToInt().coerceAtLeast(6)
        val mx = x + (s * 0.42f).roundToInt()
        val my = y + (s * 0.68f).roundToInt()
        val t = max(1, (s * 0.14f).roundToInt())
        val leftLen = max(2, (s * 0.22f).roundToInt())
        val rightLen = max(3, (s * 0.36f).roundToInt())
        canvas.withPhysicalPixels {
            for (i in 0..leftLen) {
                canvas.fillPhysicalRect(mx - i, my - i, t, t, argb)
            }
            for (i in 0..rightLen) {
                canvas.fillPhysicalRect(mx + i, my - i, t, t, argb)
            }
        }
    }

    fun drawCloseIcon(canvas: UiCanvas, cx: Float, cy: Float, halfSize: Float, argb: Int) {
        val d = canvas.pixelDensity.coerceIn(1, 4)
        val x = (cx * d).roundToInt()
        val y = (cy * d).roundToInt()
        val r = (halfSize * d).roundToInt().coerceIn(2, 10)
        val t = max(1, d / 2)
        canvas.withPhysicalPixels {
            for (i in -r..r) {
                canvas.fillPhysicalRect(x + i, y + i, t, t, argb)
                canvas.fillPhysicalRect(x + i, y - i, t, t, argb)
            }
        }
    }

    fun drawHorizontalDivider(canvas: UiCanvas, x: Int, y: Int, w: Int, argb: Int) {
        if (w <= 0) return
        val d = canvas.pixelDensity.coerceIn(1, 4)
        canvas.withPhysicalPixels {
            canvas.fillPhysicalRect(x * d, y * d, w * d, max(1, d / 2), argb)
        }
    }

    fun drawVerticalDivider(canvas: UiCanvas, x: Int, y: Int, h: Int, argb: Int) {
        if (h <= 0) return
        val d = canvas.pixelDensity.coerceIn(1, 4)
        canvas.withPhysicalPixels {
            canvas.fillPhysicalRect(x * d, y * d, max(1, d / 2), h * d, argb)
        }
    }

    fun drawDashedLine(
        canvas: UiCanvas,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        argb: Int,
        dashLen: Int = 3,
        gapLen: Int = 4,
    ) {
        val step = (dashLen + gapLen).coerceAtLeast(2)
        if (x1 == x2) {
            var y = min(y1, y2)
            val end = max(y1, y2)
            while (y < end) {
                canvas.fillRect(x1, y, 1, min(dashLen, end - y), argb)
                y += step
            }
        } else {
            var x = min(x1, x2)
            val end = max(x1, x2)
            while (x < end) {
                canvas.fillRect(x, y1, min(dashLen, end - x), 1, argb)
                x += step
            }
        }
    }

    fun drawDashedRoundedRect(
        canvas: UiCanvas,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        argb: Int,
        dashLen: Int = 3,
        gapLen: Int = 3,
    ) {
        drawDashedLine(canvas, x + 1, y, x + w - 1, y, argb, dashLen, gapLen)
        drawDashedLine(canvas, x + 1, y + h - 1, x + w - 1, y + h - 1, argb, dashLen, gapLen)
        drawDashedLine(canvas, x, y + 1, x, y + h - 1, argb, dashLen, gapLen)
        drawDashedLine(canvas, x + w - 1, y + 1, x + w - 1, y + h - 1, argb, dashLen, gapLen)
    }

    fun drawScrollbar(
        canvas: UiCanvas,
        x: Int,
        y: Int,
        trackHeight: Int,
        scrollOffset: Int,
        maxScroll: Int,
        contentHeight: Int,
        accentArgb: Int,
    ) {
        if (maxScroll <= 0 || trackHeight <= 10 || contentHeight <= 0) return
        fillRoundedRect(canvas, x.toFloat(), y.toFloat(), 4f, trackHeight.toFloat(), 2f, 0x1EFFFFFF)
        val visibleFraction = ((contentHeight - maxScroll).toFloat() / contentHeight.toFloat()).coerceIn(0.14f, 1.0f)
        val thumbH = (trackHeight * visibleFraction).roundToInt().coerceIn(18, trackHeight)
        val scrollFraction = (scrollOffset.toFloat() / maxScroll.toFloat()).coerceIn(0f, 1f)
        val thumbY = y + ((trackHeight - thumbH) * scrollFraction).roundToInt()
        fillRoundedRect(canvas, x.toFloat(), thumbY.toFloat(), 4f, thumbH.toFloat(), 2f, multiplyAlpha(accentArgb, 0.85))
    }

    /**
     * Shared centered action button primitive so every button label across Strata is mathematically
     * centered horizontally and vertically regardless of font width.
     */
    fun drawActionButton(
        canvas: UiCanvas,
        rect: UiRect,
        label: String,
        bgArgb: Int,
        borderArgb: Int,
        textArgb: Int,
        radius: Float = 5f,
        scale: Float = 0.80f,
        bold: Boolean = false,
        drawBorder: Boolean = true,
    ) {
        fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), radius, bgArgb)
        if (drawBorder && ((borderArgb ushr 24) and 0xFF) > 0) {
            strokeRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), radius, borderArgb, 1f)
        }
        val availW = (rect.w - 8).coerceAtLeast(8)
        val clipped = UiTextUtils.truncate(label, availW) { canvas.measureStyledText(it, scale, bold) }
        val textW = canvas.measureStyledText(clipped, scale, bold)
        val tx = rect.x + (rect.w - textW) / 2f
        val ty = rect.y + (rect.h - canvas.lineHeight(scale)) / 2f
        canvas.drawStyledText(clipped, tx, ty, textArgb, scale, shadow = false, bold = bold)
    }

    /**
     * Draws truncated text with inline query match highlighting (subtle accent pill + bright accent text).
     */
    fun drawTextTruncatedHighlighted(
        canvas: UiCanvas,
        text: String,
        query: String,
        x: Float,
        y: Float,
        maxWidth: Int,
        argb: Int,
        highlightArgb: Int,
        scale: Float = 1f,
        bold: Boolean = false,
    ): String {
        val clipped = UiTextUtils.truncate(text, maxWidth) { canvas.measureStyledText(it, scale, bold) }
        if (clipped.isEmpty()) return clipped
        val q = query.trim()
        if (q.isEmpty()) {
            canvas.drawStyledText(clipped, x, y, argb, scale, shadow = false, bold = bold)
            return clipped
        }
        val idx = clipped.indexOf(q, ignoreCase = true)
        if (idx < 0) {
            canvas.drawStyledText(clipped, x, y, argb, scale, shadow = false, bold = bold)
            return clipped
        }
        val before = clipped.substring(0, idx)
        val match = clipped.substring(idx, (idx + q.length).coerceAtMost(clipped.length))
        val after = clipped.substring((idx + q.length).coerceAtMost(clipped.length))
        val beforeW = if (before.isEmpty()) 0 else canvas.measureStyledText(before, scale, bold)
        val matchW = canvas.measureStyledText(match, scale, bold = true)
        val lh = canvas.lineHeight(scale)
        val leftPad = if (before.isNotEmpty() && !before.last().isWhitespace()) 1.5f else 0f
        val matchX = x + beforeW + leftPad
        fillRoundedRect(
            canvas,
            matchX - 1.5f,
            y - 1f,
            matchW + 3f,
            lh + 2f,
            2.5f,
            multiplyAlpha(highlightArgb, 0.24),
        )
        if (before.isNotEmpty()) {
            canvas.drawStyledText(before, x, y, argb, scale, shadow = false, bold = bold)
        }
        canvas.drawStyledText(match, matchX, y, blendOver(highlightArgb, 0xFFFFFF, 0.35), scale, shadow = false, bold = true)
        if (after.isNotEmpty()) {
            // Advance past the highlight pill right edge so commas/parentheses NEVER collide inside the pill!
            val afterGap = 2.5f
            val afterX = matchX + matchW + afterGap
            val remainingW = (maxWidth - (afterX - x).roundToInt()).coerceAtLeast(0)
            if (remainingW > 0) {
                drawTextTruncated(canvas, after, afterX, y, remainingW, argb, scale, shadow = false, bold = bold)
            }
        }
        return clipped
    }

    fun drawTextTruncated(
        canvas: UiCanvas,
        text: String,
        x: Float,
        y: Float,
        maxWidth: Int,
        argb: Int,
        scale: Float = 1f,
        shadow: Boolean = false,
        bold: Boolean = false,
    ): String {
        val clipped = UiTextUtils.truncate(text, maxWidth) { canvas.measureStyledText(it, scale, bold) }
        if (clipped.isNotEmpty()) {
            canvas.drawStyledText(clipped, x, y, argb, scale, shadow, bold)
        }
        return clipped
    }

    /**
     * Renders an elevated floating tooltip card positioned cleanly outside any hovered column/panel
     * so it never obscures the settings underneath the cursor.
     */
    fun drawTooltip(
        canvas: UiCanvas,
        title: String,
        subtitle: String?,
        bodyLines: List<String>,
        hint: String?,
        mouseX: Int,
        mouseY: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        accentArgb: Int,
        avoidRect: UiRect? = null,
    ) {
        val titleScale = 0.92f
        val bodyScale = 0.82f
        val padX = 10
        val padY = 8
        val maxContentW = 228.coerceAtMost((viewportWidth - 32).coerceAtLeast(130))

        val wrappedBody = bodyLines.flatMap { line ->
            UiTextUtils.wrapLines(line, maxContentW, { canvas.measureText(it, bodyScale) }, maxLines = 6)
        }
        var contentW = canvas.measureStyledText(title, titleScale, bold = true).coerceAtMost(maxContentW)
        if (!subtitle.isNullOrEmpty()) {
            contentW = max(contentW, canvas.measureText(subtitle, bodyScale).coerceAtMost(maxContentW))
        }
        for (line in wrappedBody) {
            contentW = max(contentW, canvas.measureText(line, bodyScale))
        }
        if (!hint.isNullOrEmpty()) {
            contentW = max(contentW, canvas.measureText(hint, bodyScale).coerceAtMost(maxContentW))
        }

        val lineHTitle = canvas.lineHeight(titleScale) + 3
        val lineHBody = canvas.lineHeight(bodyScale) + 3
        var totalH = padY * 2 + lineHTitle
        if (!subtitle.isNullOrEmpty()) totalH += lineHBody
        if (wrappedBody.isNotEmpty()) totalH += 4 + wrappedBody.size * lineHBody
        if (!hint.isNullOrEmpty()) totalH += 6 + lineHBody

        val boxW = (contentW + padX * 2 + 4).coerceIn(112, maxContentW + padX * 2 + 4)
        var tx: Int
        var ty: Int
        if (avoidRect != null) {
            val rightCandidate = avoidRect.right + 10
            val leftCandidate = avoidRect.x - boxW - 10
            val belowCandidate = avoidRect.bottom + 8
            val aboveCandidate = avoidRect.y - totalH - 8
            when {
                rightCandidate + boxW <= viewportWidth - 8 -> {
                    tx = rightCandidate
                    ty = (mouseY - 6).coerceIn(8, (viewportHeight - totalH - 8).coerceAtLeast(8))
                }
                leftCandidate >= 8 -> {
                    tx = leftCandidate
                    ty = (mouseY - 6).coerceIn(8, (viewportHeight - totalH - 8).coerceAtLeast(8))
                }
                belowCandidate + totalH <= viewportHeight - 8 -> {
                    tx = mouseX.coerceIn(8, (viewportWidth - boxW - 8).coerceAtLeast(8))
                    ty = belowCandidate
                }
                aboveCandidate >= 8 -> {
                    tx = mouseX.coerceIn(8, (viewportWidth - boxW - 8).coerceAtLeast(8))
                    ty = aboveCandidate
                }
                else -> {
                    tx = (mouseX + 14).coerceIn(8, (viewportWidth - boxW - 8).coerceAtLeast(8))
                    ty = (mouseY - 6).coerceIn(8, (viewportHeight - totalH - 8).coerceAtLeast(8))
                }
            }
        } else {
            tx = mouseX + 14
            if (tx + boxW > viewportWidth - 8) tx = (mouseX - boxW - 12).coerceAtLeast(8)
            ty = (mouseY - 6).coerceIn(8, (viewportHeight - totalH - 8).coerceAtLeast(8))
        }

        drawSoftShadow(canvas, tx.toFloat(), ty.toFloat(), boxW.toFloat(), totalH.toFloat(), 7f, offsetY = 5f, spread = 10f, maxAlpha = 0x8A)
        fillRoundedRect(canvas, tx.toFloat(), ty.toFloat(), boxW.toFloat(), totalH.toFloat(), 7f, 0xFF1B2232.toInt())
        strokeRoundedRect(canvas, tx.toFloat(), ty.toFloat(), boxW.toFloat(), totalH.toFloat(), 7f, 0xFF3E4B66.toInt(), 1f)
        fillRoundedRect(canvas, (tx + 1).toFloat(), (ty + 6).toFloat(), 2.5f, (totalH - 12).coerceAtLeast(6).toFloat(), 1.25f, accentArgb)

        var cy = ty + padY
        drawTextTruncated(canvas, title, (tx + padX + 2).toFloat(), cy.toFloat(), boxW - padX * 2 - 2, 0xFFF8FAFC.toInt(), titleScale, shadow = false, bold = true)
        cy += lineHTitle
        if (!subtitle.isNullOrEmpty()) {
            drawTextTruncated(canvas, subtitle, (tx + padX + 2).toFloat(), cy.toFloat(), boxW - padX * 2 - 2, accentArgb, bodyScale)
            cy += lineHBody
        }
        if (wrappedBody.isNotEmpty()) {
            cy += 4
            for (line in wrappedBody) {
                canvas.drawText(line, (tx + padX + 2).toFloat(), cy.toFloat(), 0xFFC5CEE0.toInt(), bodyScale)
                cy += lineHBody
            }
        }
        if (!hint.isNullOrEmpty()) {
            cy += 4
            drawHorizontalDivider(canvas, tx + padX, cy - 1, boxW - padX * 2, 0xFF2B3448.toInt())
            cy += 3
            drawTextTruncated(canvas, hint, (tx + padX + 2).toFloat(), cy.toFloat(), boxW - padX * 2 - 2, 0xFF8C98B0.toInt(), bodyScale)
        }
    }
}
