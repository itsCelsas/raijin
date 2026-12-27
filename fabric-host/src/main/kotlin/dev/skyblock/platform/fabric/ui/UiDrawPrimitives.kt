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

    fun fillRoundedTopSheen(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        argb: Int,
        roundTop: Boolean = true,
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
    fun drawIcon(icon: UiIcon, x: Float, y: Float, size: Float, argb: Int): Boolean = false
    fun drawVerticalCapsule(x: Float, y: Float, w: Float, h: Float, argb: Int): Boolean = false
    fun drawSliderThumb(x: Float, y: Float, w: Float, h: Float, argb: Int = 0xFFFFFFFF.toInt()): Boolean = false
    fun drawAmbientGlow(cx: Float, cy: Float, radiusX: Float, radiusY: Float, argb: Int): Boolean = false
    fun drawHorizontalAlphaRamp(x: Int, y: Int, w: Int, h: Int, opaqueRgb: Int): Boolean = false
    fun drawRaijinLogo(x: Float, y: Float, size: Float): Boolean = false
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
    fun drawFontText(
        text: String,
        x: Float,
        y: Float,
        argb: Int,
        scale: Float = 1f,
        shadow: Boolean = false,
        family: UiFontFamily = UiFontFamily.REGULAR,
    ) = drawStyledText(text, x, y, argb, scale, shadow, bold = (family == UiFontFamily.SEMIBOLD || family == UiFontFamily.BOLD))
    fun measureText(text: String, scale: Float = 1f): Int
    fun measureStyledText(text: String, scale: Float = 1f, bold: Boolean = false): Int = measureText(text, scale)
    fun measureFontText(text: String, scale: Float = 1f, family: UiFontFamily = UiFontFamily.REGULAR): Int =
        measureStyledText(text, scale, bold = (family == UiFontFamily.SEMIBOLD || family == UiFontFamily.BOLD))
    fun lineHeight(scale: Float = 1f): Int
    fun pushScissor(x: Int, y: Int, w: Int, h: Int)
    fun popScissor()
}

/**
 * High-DPI batched UI drawing primitives delivering flagship smooth corners, circular controls,
 * subtle depth shadows, vector icons, and the Raijin 3-layer isometric emblem at 240+ FPS.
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
     * Layered glass surface: SDF rounded fill + SDF-clipped top specular sheen (strictly inside
     * the rounded contour so zero pixels ever float above or bleed outside corners) + SDF border.
     */
    fun drawGlassSurface(
        canvas: UiCanvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        bgArgb: Int,
        borderArgb: Int,
        sheenAlpha: Int = 0x10,
        rimAlpha: Int = 0x1E,
        roundTop: Boolean = true,
        roundBottom: Boolean = true,
        roundLeft: Boolean = true,
        roundRight: Boolean = true,
    ) {
        fillRoundedRect(canvas, x, y, w, h, radius, bgArgb, roundTop, roundBottom, roundLeft, roundRight)
        val combinedAlpha = max(sheenAlpha, (rimAlpha * 2) / 3).coerceIn(0, 0x30)
        if (combinedAlpha > 0 && h >= 12f && w >= 12f) {
            val sheenH = (h * 0.48f).coerceIn(8f, 36f)
            val sheenCol = (combinedAlpha shl 24) or 0xFFFFFF
            canvas.fillRoundedTopSheen(x, y, w, sheenH, radius, sheenCol, roundTop, roundLeft, roundRight)
        }
        if (((borderArgb ushr 24) and 0xFF) > 0) {
            strokeRoundedRect(canvas, x, y, w, h, radius, borderArgb, 1f)
        }
    }

    /**
     * Semicircular-endcap vertical accent bar (zero 90-degree corners inside rounded cards).
     */
    fun drawAccentBar(canvas: UiCanvas, x: Float, y: Float, w: Float, h: Float, argb: Int) {
        if (w <= 0f || h <= 0f || ((argb ushr 24) and 0xFF) == 0) return
        if (canvas.drawVerticalCapsule(x, y, w, h, argb)) return
        fillRoundedRect(canvas, x, y, w, h, w / 2f, argb)
    }

    /**
     * Smooth vector icon helper with graceful fallback for headless test canvases.
     */
    fun drawIcon(canvas: UiCanvas, icon: UiIcon, x: Float, y: Float, size: Float, argb: Int) {
        if (canvas.drawIcon(icon, x, y, size, argb)) return
        when (icon) {
            UiIcon.CHEVRON_DOWN -> drawChevron(canvas, x + size / 2f, y + size / 2f, true, argb)
            UiIcon.CHEVRON_RIGHT -> drawChevron(canvas, x + size / 2f, y + size / 2f, false, argb)
            else -> fillCircle(canvas, x + size / 2f, y + size / 2f, size * 0.35f, argb)
        }
    }

    /**
     * Modern capsule toggle switch with damped spring thumb glide & smooth color interpolation.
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
        animKey: String? = null,
    ) {
        val target = if (enabled) 1f else 0f
        val t = if (animKey != null) UiMotionEngine.animate(animKey, target, rate = 22f) else target
        val r = h / 2f
        val baseOff = if (hovered) blendOver(offTrackArgb, 0xFFFFFF, 0.10) else offTrackArgb
        val baseOn = if (hovered) blendOver(accentArgb, 0xFFFFFF, 0.14) else accentArgb
        val trackBg = lerpArgb(baseOff, baseOn, t.toDouble())
        fillRoundedRect(canvas, x, y, w, h, r, trackBg)
        if (t < 0.92f) {
            strokeRoundedRect(canvas, x, y, w, h, r, multiplyAlpha(offBorderArgb, (1f - t).toDouble()), 1f)
        }
        val knobR = ((h - 4f) / 2f).coerceAtLeast(2.2f)
        val knobCx = (x + r) + ((w - r * 2f) * t)
        val knobCy = y + r
        val knobCol = lerpArgb(0xFFC8D0DE.toInt(), 0xFFFFFFFF.toInt(), t.toDouble())
        fillCircle(canvas, knobCx, knobCy, knobR, knobCol)
    }

    /**
     * Draws the Raijin cracked-R and golden thunderbolt emblem (derived from assets/icon.svg).
     * Uses the pre-rendered high-DPI texture on MinecraftUiCanvas and falls back to physical-pixel
     * quads on headless canvases.
     */
    fun drawRaijinEmblem(canvas: UiCanvas, x: Float, y: Float, size: Float) {
        if (canvas.drawRaijinLogo(x, y, size)) return
        val d = canvas.pixelDensity.coerceIn(1, 4)
        val px = (x * d).roundToInt()
        val py = (y * d).roundToInt()
        val ps = (size * d).roundToInt().coerceAtLeast(12)
        val stroke = max(2, (ps * 0.14f).roundToInt())
        val letterTop = py + (ps * 0.34f).roundToInt()
        val letterBot = py + (ps * 0.92f).roundToInt()
        val letterH = (letterBot - letterTop).coerceAtLeast(8)
        val leftX = px + (ps * 0.14f).roundToInt()
        val midBarY = letterTop + (letterH * 0.44f).roundToInt()
        val rightX = px + (ps * 0.86f).roundToInt()
        val gapLeft = px + (ps * 0.48f).roundToInt()
        val gapRight = px + (ps * 0.64f).roundToInt()
        val silverBright = 0xFFF2F5FB.toInt()
        val silverMid = 0xFFB8C6DB.toInt()
        val amber = 0xFFFFD13B.toInt()
        val amberHot = 0xFFFFF8D6.toInt()
        val amberRim = 0xFFFFE57F.toInt()

        canvas.withPhysicalPixels {
            canvas.fillPhysicalRect(leftX, letterTop, stroke, letterH, silverMid)
            canvas.fillPhysicalRect(leftX, letterTop, (gapLeft - leftX).coerceAtLeast(stroke), stroke, silverBright)
            canvas.fillPhysicalRect(leftX, midBarY, (gapLeft - leftX - 1).coerceAtLeast(stroke), max(2, stroke - 1), silverBright)
            canvas.fillPhysicalRect(gapLeft - 1, letterTop, 1, stroke, amberRim)
            canvas.fillPhysicalRect(gapLeft - 2, midBarY, 1, max(2, stroke - 1), amberRim)

            val bowW = (rightX - gapRight).coerceAtLeast(stroke)
            canvas.fillPhysicalRect(gapRight, letterTop, max(2, bowW - 1), stroke, silverBright)
            canvas.fillPhysicalRect(rightX - stroke, letterTop + 1, stroke, (midBarY - letterTop + stroke - 1).coerceAtLeast(stroke), silverBright)
            canvas.fillPhysicalRect(gapRight, midBarY, max(2, bowW - 1), max(2, stroke - 1), silverMid)
            canvas.fillPhysicalRect(gapRight, letterTop, 1, stroke, amberRim)
            val legSteps = max(2, (letterBot - (midBarY + stroke)).coerceAtLeast(2))
            for (i in 0 until legSteps) {
                val t = i.toFloat() / max(1, legSteps - 1)
                val lx = (gapRight - 1 + t * (rightX - stroke - gapRight + 1)).roundToInt()
                canvas.fillPhysicalRect(lx, midBarY + stroke + i, stroke, 1, silverMid)
            }

            val boltW = max(2, (ps * 0.13f).roundToInt())
            val boltTopY = py + (ps * 0.04f).roundToInt()
            val boltMidY = py + (ps * 0.30f).roundToInt()
            val boltTipY = py + (ps * 0.62f).roundToInt()
            val b1x = px + (ps * 0.64f).roundToInt()
            val b2x = px + (ps * 0.54f).roundToInt()
            val b3x = px + (ps * 0.58f).roundToInt()
            canvas.fillPhysicalRect(b1x, boltTopY, boltW, max(2, (boltMidY - boltTopY) / 2 + 1), amberHot)
            canvas.fillPhysicalRect(b2x, boltTopY + (boltMidY - boltTopY) / 2, boltW + 1, max(2, (boltMidY - boltTopY) / 2 + 1), amber)
            canvas.fillPhysicalRect(b3x, boltMidY, boltW, max(2, (boltTipY - boltMidY) / 2 + 1), amberHot)
            canvas.fillPhysicalRect(b2x + 1, boltMidY + (boltTipY - boltMidY) / 2, max(1, boltW - 1), max(2, (boltTipY - boltMidY) / 2 + 1), amber)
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
     * Antialiased vector magnifying glass icon (backed by SVG sprite atlas).
     */
    fun drawSearchIcon(canvas: UiCanvas, cx: Float, cy: Float, argb: Int) {
        if (canvas.drawIcon(UiIcon.SEARCH, cx - 5.5f, cy - 5.5f, 11f, argb)) return
        strokeCircle(canvas, cx - 1f, cy - 1f, 2.8f, argb, 0.85f)
    }

    fun drawCheckmark(canvas: UiCanvas, boxX: Float, boxY: Float, boxSize: Float, argb: Int = 0xFFFFFFFF.toInt()) {
        val pad = (boxSize * 0.14f).coerceAtLeast(1f)
        if (canvas.drawIcon(UiIcon.CHECK, boxX + pad, boxY + pad, (boxSize - pad * 2f).coerceAtLeast(7f), argb)) return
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
            for (i in 0..leftLen) canvas.fillPhysicalRect(mx - i, my - i, t, t, argb)
            for (i in 0..rightLen) canvas.fillPhysicalRect(mx + i, my - i, t, t, argb)
        }
    }

    fun drawCloseIcon(canvas: UiCanvas, cx: Float, cy: Float, halfSize: Float, argb: Int) {
        val sz = (halfSize * 2.5f).coerceAtLeast(8f)
        if (canvas.drawIcon(UiIcon.CLOSE, cx - sz / 2f, cy - sz / 2f, sz, argb)) return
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

    /**
     * Compact telemetry sparkline bar/area graph for live frame-time and per-feature latency visualization.
     * Supports dynamic auto-scaling ([autoScaleFloor]) and optional dashed target reference lines (e.g. 16.67ms).
     */
    fun drawSparkline(
        canvas: UiCanvas,
        rect: UiRect,
        samples: FloatArray,
        maxScale: Float,
        lineArgb: Int,
        warnThreshold: Float = Float.MAX_VALUE,
        warnArgb: Int = 0xFFF59E0B.toInt(),
        critThreshold: Float = Float.MAX_VALUE,
        critArgb: Int = 0xFFF85149.toInt(),
        autoScaleFloor: Float? = null,
        referenceLineValue: Float? = null,
        referenceLineLabel: String? = null,
    ) {
        if (rect.w <= 4 || rect.h <= 4 || samples.isEmpty()) return
        // Subtle chart baseline for visual grounding
        canvas.fillRect(rect.x, rect.bottom - 1, rect.w, 1, 0x24FFFFFF)

        val n = samples.size
        val observedPeak = samples.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        val cap = if (autoScaleFloor != null) {
            max(observedPeak * 1.18f, autoScaleFloor).coerceAtLeast(0.02f)
        } else {
            max(maxScale, observedPeak).coerceAtLeast(0.05f)
        }
        val slotW = rect.w.toFloat() / n.coerceAtLeast(1).toFloat()
        for (i in 0 until n) {
            val v = samples[i].coerceAtLeast(0f)
            val norm = (v / cap).coerceIn(0.08f, 1f)
            val bh = (rect.h * norm).roundToInt().coerceIn(2, rect.h)
            val col = when {
                v >= critThreshold -> critArgb
                v >= warnThreshold -> warnArgb
                else -> lineArgb
            }
            val bx0 = rect.x + (i * slotW).roundToInt()
            val bx1 = rect.x + ((i + 1) * slotW).roundToInt()
            val gap = if (bx1 - bx0 >= 3) 1 else 0
            val bw = (bx1 - bx0 - gap).coerceAtLeast(1).coerceAtMost((rect.right - bx0).coerceAtLeast(1))
            val by = rect.bottom - bh
            canvas.fillGradient(bx0, by, bw, bh, col, multiplyAlpha(col, 0.25))
            canvas.fillRect(bx0, by, bw, 1, blendOver(col, 0xFFFFFF, 0.30))
        }

        // Optional dashed reference line (for example 16.67ms 60 FPS frame budget)
        if (referenceLineValue != null && referenceLineValue in 0.01f..cap) {
            val refNorm = (referenceLineValue / cap).coerceIn(0.05f, 0.95f)
            val refY = rect.bottom - (rect.h * refNorm).roundToInt()
            var dx = rect.x
            while (dx < rect.right) {
                val segW = min(3, rect.right - dx)
                canvas.fillRect(dx, refY, segW, 1, 0x88F59E0B.toInt())
                dx += 6
            }
            if (!referenceLineLabel.isNullOrBlank() && rect.w >= 64) {
                val lw = canvas.measureFontText(referenceLineLabel, 0.62f, UiFontFamily.MONO)
                val ly = (refY - 8).coerceIn(rect.y, rect.bottom - 9)
                drawMonoText(canvas, referenceLineLabel, (rect.right - lw - 2).toFloat(), ly.toFloat(), 0xCCFDE68A.toInt(), 0.62f)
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
        val minThumb = 18.coerceAtMost(trackHeight.coerceAtLeast(4))
        val thumbH = (trackHeight * visibleFraction).roundToInt().coerceIn(minThumb, trackHeight)
        val scrollFraction = (scrollOffset.toFloat() / maxScroll.toFloat()).coerceIn(0f, 1f)
        val thumbY = y + ((trackHeight - thumbH) * scrollFraction).roundToInt()
        fillRoundedRect(canvas, x.toFloat(), thumbY.toFloat(), 4f, thumbH.toFloat(), 2f, multiplyAlpha(accentArgb, 0.85))
    }

    /**
     * Shared centered action button primitive with optional vector icon and WCAG-safe rendering.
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
        icon: UiIcon? = null,
        family: UiFontFamily = if (bold) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM,
    ) {
        fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), radius, bgArgb)
        if (drawBorder && ((borderArgb ushr 24) and 0xFF) > 0) {
            strokeRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), radius, borderArgb, 1f)
        }
        val iconSz = if (icon != null && rect.w >= 26) 9.5f else 0f
        val iconGap = if (iconSz > 0f && label.isNotEmpty()) 4f else 0f
        val availW = (rect.w - 8 - (iconSz + iconGap).roundToInt()).coerceAtLeast(8)
        val clipped = if (label.isNotEmpty()) {
            UiTextUtils.truncate(label, availW) { canvas.measureFontText(it, scale, family) }
        } else {
            ""
        }
        val textW = if (clipped.isNotEmpty()) canvas.measureFontText(clipped, scale, family) else 0
        val totalW = iconSz + iconGap + textW
        val startX = rect.x + (rect.w - totalW) / 2f
        if (icon != null && iconSz > 0f) {
            drawIcon(canvas, icon, startX, rect.y + (rect.h - iconSz) / 2f, iconSz, textArgb)
        }
        if (clipped.isNotEmpty()) {
            val ty = rect.y + (rect.h - canvas.lineHeight(scale)) / 2f
            canvas.drawFontText(clipped, startX + iconSz + iconGap, ty, textArgb, scale, shadow = false, family = family)
        }
    }

    /**
     * Primary accent CTA button guaranteed to meet >= 4.5:1 WCAG AA contrast on ANY custom HSV accent.
     */
    fun drawAccessibleAccentButton(
        canvas: UiCanvas,
        rect: UiRect,
        label: String,
        accentArgb: Int,
        hovered: Boolean = false,
        radius: Float = 5f,
        scale: Float = 0.80f,
        icon: UiIcon? = null,
    ) {
        val (baseFill, ink) = ColorMath.accessibleAccentButton(accentArgb)
        val fill = if (hovered) blendOver(baseFill, if (ink == 0xFFFFFFFF.toInt()) 0xFFFFFF else 0x000000, 0.10) else baseFill
        drawActionButton(
            canvas = canvas,
            rect = rect,
            label = label,
            bgArgb = fill,
            borderArgb = multiplyAlpha(blendOver(fill, 0xFFFFFF, 0.25), 0.45),
            textArgb = ink,
            radius = radius,
            scale = scale,
            bold = true,
            drawBorder = true,
            icon = icon,
            family = UiFontFamily.SEMIBOLD,
        )
    }

    fun drawMonoText(
        canvas: UiCanvas,
        text: String,
        x: Float,
        y: Float,
        argb: Int,
        scale: Float = 0.80f,
        maxWidth: Int = Int.MAX_VALUE,
    ) {
        val out = if (maxWidth < Int.MAX_VALUE) {
            UiTextUtils.truncate(text, maxWidth) { canvas.measureFontText(it, scale, UiFontFamily.MONO) }
        } else {
            text
        }
        if (out.isNotEmpty()) {
            canvas.drawFontText(out, x, y, argb, scale, shadow = false, family = UiFontFamily.MONO)
        }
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
            contentW = max(contentW, measureTooltipHintWidth(canvas, hint, bodyScale).coerceAtMost(maxContentW))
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
        drawGlassSurface(canvas, tx.toFloat(), ty.toFloat(), boxW.toFloat(), totalH.toFloat(), 7f, 0xFF1B2232.toInt(), 0xFF3E4B66.toInt(), sheenAlpha = 0x10, rimAlpha = 0x22)
        drawAccentBar(canvas, (tx + 2).toFloat(), (ty + 6).toFloat(), 2.5f, (totalH - 12).coerceAtLeast(6).toFloat(), accentArgb)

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
            drawTooltipHint(canvas, hint, (tx + padX + 2).toFloat(), cy.toFloat(), boxW - padX * 2 - 2, 0xFF8C98B0.toInt(), accentArgb, bodyScale)
        }
    }

    private data class HintToken(val mouseCode: Int?, val text: String)

    private fun tokenizeTooltipHint(hint: String): List<HintToken> {
        val parts = hint.split(" · ")
        val out = ArrayList<HintToken>(parts.size * 2)
        for ((idx, rawPart) in parts.withIndex()) {
            if (idx > 0) out.add(HintToken(null, " · "))
            val part = rawPart.trim()
            val mouseCode = when {
                part.startsWith("L-Click", ignoreCase = true) -> -101
                part.startsWith("R-Click", ignoreCase = true) -> -103
                part.startsWith("M-Click", ignoreCase = true) -> -102
                else -> null
            }
            out.add(HintToken(mouseCode, part))
        }
        return out
    }

    private fun measureTooltipHintWidth(canvas: UiCanvas, hint: String, scale: Float): Int {
        val tokens = tokenizeTooltipHint(hint)
        if (tokens.none { it.mouseCode != null }) return canvas.measureText(hint, scale)
        var total = 0
        for (tok in tokens) {
            if (tok.mouseCode != null) total += 10
            total += canvas.measureText(tok.text, scale)
        }
        return total
    }

    private fun drawTooltipHint(
        canvas: UiCanvas,
        hint: String,
        x: Float,
        y: Float,
        maxWidth: Int,
        textArgb: Int,
        accentArgb: Int,
        scale: Float,
    ) {
        val tokens = tokenizeTooltipHint(hint)
        if (tokens.none { it.mouseCode != null }) {
            drawTextTruncated(canvas, hint, x, y, maxWidth, textArgb, scale)
            return
        }
        val glyphW = 6.5f
        val glyphH = 9f
        val glyphGap = 3.5f
        val lineH = canvas.lineHeight(scale)
        var cx = x
        val maxX = x + maxWidth
        for (tok in tokens) {
            if (tok.mouseCode != null) {
                if (cx + glyphW + glyphGap > maxX) break
                val gy = y + (lineH - glyphH) / 2f
                drawMiniMouseGlyph(canvas, cx, gy, glyphW, glyphH, textArgb, accentArgb, tok.mouseCode)
                cx += glyphW + glyphGap
            }
            val remaining = (maxX - cx).toInt()
            if (remaining <= 0) break
            val clipped = UiTextUtils.truncate(tok.text, remaining) { canvas.measureText(it, scale) }
            if (clipped.isNotEmpty()) {
                canvas.drawText(clipped, cx, y, textArgb, scale)
                cx += canvas.measureText(clipped, scale)
            }
        }
    }

    /**
     * Crisp custom-drawn mini gaming mouse glyph for mouse keybind chips (`LMB`, `RMB`, `MMB`, `M4`, `M5`).
     * Highlights the specific bound button zone in [highlightArgb] so mouse binds are recognizable at a glance.
     */
    fun drawMiniMouseGlyph(
        canvas: UiCanvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        outlineArgb: Int,
        highlightArgb: Int,
        boundCode: Int = 0,
    ) {
        val radius = (w * 0.46f).coerceAtLeast(2.2f)
        val splitY = (y + h * 0.44f).roundToInt()
        val midX = (x + w / 2f).roundToInt()

        // Base shell fill + crisp outline
        fillRoundedRect(canvas, x, y, w, h, radius, multiplyAlpha(outlineArgb, 0.14))

        // Highlight specific active button zone inside the mini glyph
        val topH = (splitY - y).coerceAtLeast(2f)
        when (boundCode) {
            -101 -> fillRoundedRect(canvas, x + 0.8f, y + 0.8f, (w / 2f - 0.8f).coerceAtLeast(1.5f), topH, radius * 0.7f, highlightArgb, roundTop = true, roundBottom = false, roundLeft = true, roundRight = false)
            -103 -> fillRoundedRect(canvas, x + w / 2f, y + 0.8f, (w / 2f - 0.8f).coerceAtLeast(1.5f), topH, radius * 0.7f, highlightArgb, roundTop = true, roundBottom = false, roundLeft = false, roundRight = true)
            -104 -> fillRoundedRect(canvas, x - 1.2f, y + h * 0.50f, 1.8f, (h * 0.24f).coerceAtLeast(2f), 0.8f, highlightArgb)
            -105 -> fillRoundedRect(canvas, x - 1.2f, y + h * 0.28f, 1.8f, (h * 0.24f).coerceAtLeast(2f), 0.8f, highlightArgb)
        }

        strokeRoundedRect(canvas, x, y, w, h, radius, outlineArgb, 1f)
        // Top button seam + center divider
        canvas.fillRect((x + 1f).roundToInt(), splitY, (w - 2f).roundToInt().coerceAtLeast(1), 1, multiplyAlpha(outlineArgb, 0.55))
        canvas.fillRect(midX, (y + 1f).roundToInt(), 1, (splitY - y.roundToInt()).coerceAtLeast(1), multiplyAlpha(outlineArgb, 0.55))

        // Scroll wheel pip
        val wheelCol = if (boundCode == -102) highlightArgb else outlineArgb
        val wheelW = if (boundCode == -102) 2.2f else 1.4f
        val wheelH = (h * 0.24f).coerceAtLeast(2.2f)
        fillRoundedRect(canvas, x + (w - wheelW) / 2f, y + h * 0.18f, wheelW, wheelH, 0.8f, wheelCol)
    }

    /**
     * Tactile keycap / mouse-pill chip used across Keybinds pane, feature cards, inspector drawers, and the Keybind modal.
     */
    fun drawKeybindChip(
        canvas: UiCanvas,
        rect: UiRect,
        keyCode: Int,
        pal: RaijinPalette,
        hovered: Boolean = false,
        capturing: Boolean = false,
        conflict: Boolean = false,
        prefix: String? = null,
        textScale: Float = 0.76f,
        compact: Boolean = false,
    ) {
        val isMouse = UiTextUtils.isMouseKeyCode(keyCode)
        val isBound = UiTextUtils.isBoundKeyCode(keyCode)
        val label = when {
            capturing -> "Listening..."
            !isBound -> if (prefix != null) "${prefix}None" else "Unbound"
            prefix != null -> "$prefix${UiTextUtils.formatKeybindChipLabel(keyCode)}"
            else -> UiTextUtils.formatKeybindChipLabel(keyCode)
        }
        val radius = if (isMouse) (rect.h / 2f).coerceAtMost(6.5f) else if (compact) 3.5f else 4.5f

        val bg = when {
            capturing -> pal.accentSoft
            conflict -> 0x2DF85149
            !isBound -> if (hovered) pal.cardHoverBg else multiplyAlpha(pal.inputBg, 0.72)
            isMouse -> if (hovered) multiplyAlpha(pal.accent, 0.24) else multiplyAlpha(pal.accent, 0.14)
            else -> if (hovered) pal.cardHoverBg else pal.inputBg
        }
        val border = when {
            capturing -> pal.accent
            conflict -> 0xE6F85149.toInt()
            hovered -> pal.accentBorder
            isMouse -> multiplyAlpha(pal.accent, 0.58)
            isBound -> pal.borderStrong
            else -> pal.borderSubtle
        }
        val textCol = when {
            capturing -> pal.accent
            conflict -> 0xFFFCA5A5.toInt()
            !isBound -> pal.textMuted
            isMouse -> pal.textPrimary
            else -> pal.textPrimary
        }

        // Subtle physical keycap bottom bevel for bound keyboard keys
        if (isBound && !isMouse && !compact && !capturing) {
            fillRoundedRect(canvas, rect.x.toFloat(), (rect.y + 1).toFloat(), rect.w.toFloat(), rect.h.toFloat(), radius, 0x5504070E)
        }
        fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), radius, bg)
        if (isBound && !compact && !conflict) {
            // Subtle top specular lip for keycap / pill tactility
            canvas.fillRect(rect.x + 3, rect.y + 1, (rect.w - 6).coerceAtLeast(2), 1, 0x18FFFFFF)
        }
        strokeRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), radius, border, 1f)

        val textY = rect.y + (rect.h - canvas.lineHeight(textScale)) / 2f
        val showMouseGlyph = isMouse && !capturing
        val glyphW = if (compact) 6.5f else 8f
        val glyphH = if (compact) 8.5f else 10.5f
        val glyphGap = if (compact) 3.5f else 4.5f

        val rawTextW = canvas.measureFontText(label, textScale, UiFontFamily.MONO)
        if (showMouseGlyph && rect.w >= glyphW + 14) {
            val availText = (rect.w - glyphW - glyphGap - 8f).roundToInt().coerceAtLeast(10)
            val clip = UiTextUtils.truncate(label, availText) { canvas.measureFontText(it, textScale, UiFontFamily.MONO) }
            val clipW = canvas.measureFontText(clip, textScale, UiFontFamily.MONO)
            val totalW = glyphW + glyphGap + clipW
            val startX = rect.x + (rect.w - totalW) / 2f
            val glyphCol = if (conflict) 0xFFFCA5A5.toInt() else pal.textSecondary
            val hlCol = if (conflict) 0xFFF87171.toInt() else pal.accent
            drawMiniMouseGlyph(canvas, startX, rect.y + (rect.h - glyphH) / 2f, glyphW, glyphH, glyphCol, hlCol, keyCode)
            drawMonoText(canvas, clip, startX + glyphW + glyphGap, textY, textCol, textScale)
        } else {
            val availText = (rect.w - 8).coerceAtLeast(10)
            val clip = UiTextUtils.truncate(label, availText) { canvas.measureFontText(it, textScale, UiFontFamily.MONO) }
            val clipW = canvas.measureFontText(clip, textScale, UiFontFamily.MONO)
            drawMonoText(canvas, clip, rect.x + (rect.w - clipW) / 2f, textY, textCol, textScale)
        }
    }
}
