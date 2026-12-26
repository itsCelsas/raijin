package dev.skyblock.platform.fabric.ui

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Procedural GPU texture atlas generating analytical SDF anti-aliased UI surfaces,
 * continuous 1px rounded borders (small & large radius tiers), Gaussian diffused drop shadows,
 * smooth circular sprites, and zero-upload GPU HSV / tiled Alpha checker textures using
 * MC 26.3's native Vulkan/OpenGL [DynamicTexture] + [RenderPipelines.GUI_TEXTURED] pipeline.
 */
object UiSurfaceTextureAtlas {
    private const val NS = "skyblock-platform"
    private const val RECT_TEX = 64
    private const val RECT_CORNER = 24
    private const val SHADOW_TEX = 96
    private const val SHADOW_CORNER = 36
    private const val CIRCLE_TEX = 64
    private const val CHEVRON_TEX = 32
    private const val HUE_W = 256
    private const val HUE_H = 8
    private const val SV_MASK_W = 128
    private const val SV_MASK_H = 4
    private const val CHECKER_W = 64
    private const val CHECKER_H = 16

    private val ID_ROUNDED_FILL = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_rounded_fill")
    private val ID_ROUNDED_BORDER = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_rounded_border")
    private val ID_ROUNDED_BORDER_SM = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_rounded_border_sm")
    private val ID_SOFT_SHADOW = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_soft_shadow")
    private val ID_CIRCLE = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_circle")
    private val ID_CHEVRON_DOWN = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_chevron_down")
    private val ID_CHEVRON_RIGHT = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_chevron_right")
    private val ID_HUE_STRIP = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_hsv_hue")
    private val ID_SV_SAT_MASK = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_hsv_sv_sat_mask")
    private val ID_CHECKER = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_alpha_checker")

    private var initialized = false
    @Volatile
    private var initFailed = false
    private val registeredIds = mutableListOf<Identifier>()
    private val textures = mutableListOf<DynamicTexture>()

    fun ensureInitialized(): Boolean {
        if (initialized) return true
        if (initFailed) return false
        val mc = try {
            Minecraft.getInstance()
        } catch (_: Throwable) {
            return false
        }
        val tm = try {
            mc.textureManager
        } catch (_: NullPointerException) {
            return false
        }

        try {
            register(tm, ID_ROUNDED_FILL, "strata-ui-rounded-fill", buildRoundedFillImage())
            register(tm, ID_ROUNDED_BORDER, "strata-ui-rounded-border", buildRoundedBorderImage(strokeW = 2.4f))
            register(tm, ID_ROUNDED_BORDER_SM, "strata-ui-rounded-border-sm", buildRoundedBorderImage(strokeW = 3.8f))
            register(tm, ID_SOFT_SHADOW, "strata-ui-soft-shadow", buildSoftShadowImage())
            register(tm, ID_CIRCLE, "strata-ui-circle", buildCircleImage())
            register(tm, ID_CHEVRON_DOWN, "strata-ui-chevron-down", buildChevronImage(down = true))
            register(tm, ID_CHEVRON_RIGHT, "strata-ui-chevron-right", buildChevronImage(down = false))
            register(tm, ID_HUE_STRIP, "strata-ui-hue", buildHueStripImage())
            register(tm, ID_SV_SAT_MASK, "strata-ui-sv-sat-mask", buildSvSatMaskImage())
            register(tm, ID_CHECKER, "strata-ui-checker", buildCheckerImage())
            initialized = true
            return true
        } catch (_: Throwable) {
            release(mc)
            initFailed = true
            return false
        }
    }

    private fun register(
        tm: net.minecraft.client.renderer.texture.TextureManager,
        id: Identifier,
        label: String,
        img: NativeImage,
    ) {
        var dyn: DynamicTexture? = null
        try {
            dyn = DynamicTexture({ label }, img)
            tm.register(id, dyn)
            registeredIds.add(id)
            textures.add(dyn)
        } catch (t: Throwable) {
            if (dyn != null) {
                try {
                    dyn.close()
                } catch (_: Throwable) {
                }
            } else {
                try {
                    img.close()
                } catch (_: Throwable) {
                }
            }
            throw t
        }
    }

    fun release(mc: Minecraft? = null) {
        val client = mc ?: runCatching { Minecraft.getInstance() }.getOrNull()
        val tm = client?.textureManager
        if (tm != null) {
            for (id in registeredIds) {
                runCatching { tm.release(id) }
            }
        } else {
            for (t in textures) {
                runCatching { t.close() }
            }
        }
        registeredIds.clear()
        textures.clear()
        initialized = false
        initFailed = false
    }

    fun drawRoundedFill(
        graphics: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        radius: Float,
        argb: Int,
        roundTop: Boolean = true,
        roundBottom: Boolean = true,
        roundLeft: Boolean = true,
        roundRight: Boolean = true,
    ): Boolean {
        if (w <= 0 || h <= 0 || ((argb ushr 24) and 0xFF) == 0) return true
        // Fast path for thin accents, dividers, and scrollbars where corners are sub-pixel
        if (min(w, h) <= 4 || radius <= 1.2f || (!roundTop && !roundBottom) || (!roundLeft && !roundRight)) {
            graphics.fill(x, y, x + w, y + h, argb)
            return true
        }
        if (!ensureInitialized()) return false
        val r = radius.roundToInt().coerceIn(1, min(w, h) / 2)
        drawNineSlice(
            graphics = graphics,
            texId = ID_ROUNDED_FILL,
            texSize = RECT_TEX,
            texCorner = RECT_CORNER,
            x = x,
            y = y,
            w = w,
            h = h,
            topCorner = if (roundTop) r else 0,
            bottomCorner = if (roundBottom) r else 0,
            sideCorner = r,
            argb = argb,
            drawCenter = true,
            leftCorner = if (roundLeft) r else 0,
            rightCorner = if (roundRight) r else 0,
        )
        return true
    }

    fun drawRoundedBorder(
        graphics: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        radius: Float,
        argb: Int,
    ): Boolean {
        if (w <= 1 || h <= 1 || ((argb ushr 24) and 0xFF) == 0) return true
        if (min(w, h) <= 4 || radius <= 1.2f) {
            graphics.fill(x, y, x + w, y + 1, argb)
            graphics.fill(x, y + h - 1, x + w, y + h, argb)
            graphics.fill(x, y + 1, x + 1, y + h - 1, argb)
            graphics.fill(x + w - 1, y + 1, x + w, y + h - 1, argb)
            return true
        }
        if (!ensureInitialized()) return false
        val r = radius.roundToInt().coerceIn(2, min(w, h) / 2)
        val texId = if (r <= 5) ID_ROUNDED_BORDER_SM else ID_ROUNDED_BORDER
        drawNineSlice(
            graphics = graphics,
            texId = texId,
            texSize = RECT_TEX,
            texCorner = RECT_CORNER,
            x = x,
            y = y,
            w = w,
            h = h,
            topCorner = r,
            bottomCorner = r,
            sideCorner = r,
            argb = argb,
            drawCenter = false,
        )
        return true
    }

    fun drawSoftShadow(
        graphics: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        radius: Float,
        spread: Int,
        offsetY: Int,
        maxAlpha: Int,
    ): Boolean {
        if (w <= 0 || h <= 0 || maxAlpha <= 0) return true
        if (!ensureInitialized()) return false
        val sp = spread.coerceIn(2, 18)
        val sx = x - sp
        val sy = y - sp + offsetY
        val sw = w + sp * 2
        val sh = h + sp * 2
        val corner = (radius.roundToInt() + sp).coerceIn(4, min(sw, sh) / 2)
        val argb = (maxAlpha.coerceIn(0, 255) shl 24) or 0x000000
        drawNineSlice(
            graphics = graphics,
            texId = ID_SOFT_SHADOW,
            texSize = SHADOW_TEX,
            texCorner = SHADOW_CORNER,
            x = sx,
            y = sy,
            w = sw,
            h = sh,
            topCorner = corner,
            bottomCorner = corner,
            sideCorner = corner,
            argb = argb,
            drawCenter = true,
        )
        return true
    }

    fun drawCircle(
        graphics: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        radius: Float,
        argb: Int,
    ): Boolean {
        if (radius <= 0f || ((argb ushr 24) and 0xFF) == 0) return true
        if (!ensureInitialized()) return false
        // Even diameter ensures concentric outer/inner circles share the exact same center pixel
        val d = (radius.roundToInt() * 2).coerceAtLeast(2)
        val x = cx.roundToInt() - d / 2
        val y = cy.roundToInt() - d / 2
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_CIRCLE,
            x, y,
            0f, 0f,
            d, d,
            CIRCLE_TEX, CIRCLE_TEX,
            CIRCLE_TEX, CIRCLE_TEX,
            argb,
        )
        return true
    }

    fun drawChevron(
        graphics: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        expanded: Boolean,
        argb: Int,
    ): Boolean {
        if (((argb ushr 24) and 0xFF) == 0) return true
        if (!ensureInitialized()) return false
        val size = 8
        val x = cx.roundToInt() - size / 2
        val y = cy.roundToInt() - size / 2
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            if (expanded) ID_CHEVRON_DOWN else ID_CHEVRON_RIGHT,
            x, y,
            0f, 0f,
            size, size,
            CHEVRON_TEX, CHEVRON_TEX,
            CHEVRON_TEX, CHEVRON_TEX,
            argb,
        )
        return true
    }

    /**
     * Exact zero-upload GPU HSV Saturation-Value square:
     * 1) Solid white base (s = 0, v = 1)
     * 2) Static horizontal alpha ramp tinted with pure hue (lerps white -> pureHue across X)
     * 3) Vertical black alpha gradient (multiplies by v = 1 -> 0 across Y)
     * Supports unlimited simultaneous color pickers with different hues and zero per-frame texture uploads.
     */
    fun drawHsvSvSquare(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, hue: Float): Boolean {
        if (w <= 0 || h <= 0) return true
        if (!ensureInitialized()) return false
        val normHue = ((hue % 360f) + 360f) % 360f
        val pureHueArgb = ColorMath.hsvaToArgb(normHue, 1f, 1f, 255)
        graphics.fill(x, y, x + w, y + h, 0xFFFFFFFF.toInt())
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_SV_SAT_MASK,
            x, y,
            0f, 0f,
            w, h,
            SV_MASK_W, SV_MASK_H,
            SV_MASK_W, SV_MASK_H,
            pureHueArgb,
        )
        graphics.fillGradient(x, y, x + w, y + h, 0x00000000, 0xFF000000.toInt())
        return true
    }

    fun drawHsvHueStrip(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0) return true
        if (!ensureInitialized()) return false
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_HUE_STRIP,
            x, y,
            0f, 0f,
            w, h,
            HUE_W, HUE_H,
            HUE_W, HUE_H,
            0xFFFFFFFF.toInt(),
        )
        return true
    }

    fun drawAlphaChecker(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0) return true
        if (!ensureInitialized()) return false
        var drawnY = 0
        while (drawnY < h) {
            val chunkH = min(CHECKER_H, h - drawnY)
            var drawnX = 0
            while (drawnX < w) {
                val chunkW = min(CHECKER_W, w - drawnX)
                graphics.blit(
                    RenderPipelines.GUI_TEXTURED,
                    ID_CHECKER,
                    x + drawnX, y + drawnY,
                    0f, 0f,
                    chunkW, chunkH,
                    chunkW, chunkH,
                    CHECKER_W, CHECKER_H,
                    0xFFFFFFFF.toInt(),
                )
                drawnX += chunkW
            }
            drawnY += chunkH
        }
        return true
    }

    private fun drawNineSlice(
        graphics: GuiGraphicsExtractor,
        texId: Identifier,
        texSize: Int,
        texCorner: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        topCorner: Int,
        bottomCorner: Int,
        sideCorner: Int,
        argb: Int,
        drawCenter: Boolean,
        leftCorner: Int = sideCorner,
        rightCorner: Int = sideCorner,
    ) {
        val rawLeft = leftCorner.coerceIn(0, w / 2)
        val rawRight = rightCorner.coerceIn(0, w - rawLeft)
        val rawTop = topCorner.coerceIn(0, h / 2)
        val rawBot = bottomCorner.coerceIn(0, h - rawTop)
        // Keep corners uniform when drawing borders so rounded corners never stretch asymmetrically
        val minSide = min(rawLeft, rawRight)
        val cLeft = if (!drawCenter && rawTop > 0 && rawBot > 0) min(rawLeft, min(rawTop, rawBot)) else rawLeft
        val cRight = if (!drawCenter && rawTop > 0 && rawBot > 0) min(rawRight, min(rawTop, rawBot)) else rawRight
        val cTop = if (!drawCenter && rawTop > 0) min(rawTop, minSide) else rawTop
        val cBot = if (!drawCenter && rawBot > 0) min(rawBot, minSide) else rawBot

        val midW = (w - cLeft - cRight).coerceAtLeast(0)
        val midH = (h - cTop - cBot).coerceAtLeast(0)
        val texMid = texSize - texCorner * 2

        fun slice(dx: Int, dy: Int, dw: Int, dh: Int, u: Int, v: Int, uw: Int, vh: Int) {
            if (dw <= 0 || dh <= 0 || uw <= 0 || vh <= 0) return
            graphics.blit(
                RenderPipelines.GUI_TEXTURED,
                texId,
                dx, dy,
                u.toFloat(), v.toFloat(),
                dw, dh,
                uw, vh,
                texSize, texSize,
                argb,
            )
        }

        if (cTop > 0) {
            if (cLeft > 0) slice(x, y, cLeft, cTop, 0, 0, texCorner, texCorner)
            slice(x + cLeft, y, midW, cTop, texCorner, 0, texMid, texCorner)
            if (cRight > 0) slice(x + w - cRight, y, cRight, cTop, texSize - texCorner, 0, texCorner, texCorner)
        }
        if (midH > 0) {
            if (cLeft > 0) slice(x, y + cTop, cLeft, midH, 0, texCorner, texCorner, texMid)
            if (drawCenter) {
                slice(x + cLeft, y + cTop, midW, midH, texCorner, texCorner, texMid, texMid)
            }
            if (cRight > 0) slice(x + w - cRight, y + cTop, cRight, midH, texSize - texCorner, texCorner, texCorner, texMid)
        }
        if (cBot > 0) {
            if (cLeft > 0) slice(x, y + h - cBot, cLeft, cBot, 0, texSize - texCorner, texCorner, texCorner)
            slice(x + cLeft, y + h - cBot, midW, cBot, texCorner, texSize - texCorner, texMid, texCorner)
            if (cRight > 0) slice(x + w - cRight, y + h - cBot, cRight, cBot, texSize - texCorner, texSize - texCorner, texCorner, texCorner)
        }
    }

    private fun roundedBoxSdf(px: Float, py: Float, halfW: Float, halfH: Float, radius: Float): Float {
        val qx = abs(px) - (halfW - radius)
        val qy = abs(py) - (halfH - radius)
        return hypot(max(qx, 0f).toDouble(), max(qy, 0f).toDouble()).toFloat() + min(max(qx, qy), 0f) - radius
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun buildRoundedFillImage(): NativeImage {
        val img = NativeImage(RECT_TEX, RECT_TEX, false)
        val half = RECT_TEX / 2f
        val r = RECT_CORNER.toFloat() - 2f
        for (y in 0 until RECT_TEX) {
            for (x in 0 until RECT_TEX) {
                val inCornerZone = (x < RECT_CORNER || x >= RECT_TEX - RECT_CORNER) &&
                    (y < RECT_CORNER || y >= RECT_TEX - RECT_CORNER)
                val alpha = if (!inCornerZone) {
                    255
                } else {
                    val d = roundedBoxSdf(x + 0.5f - half, y + 0.5f - half, half + 0.25f, half + 0.25f, r)
                    ((1f - smoothstep(-0.75f, 0.75f, d)) * 255f).roundToInt().coerceIn(0, 255)
                }
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    private fun distToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val abx = bx - ax
        val aby = by - ay
        val denom = abx * abx + aby * aby
        val t = if (denom > 1e-6f) (((px - ax) * abx + (py - ay) * aby) / denom).coerceIn(0f, 1f) else 0f
        return hypot((px - (ax + t * abx)).toDouble(), (py - (ay + t * aby)).toDouble()).toFloat()
    }

    private fun buildChevronImage(down: Boolean): NativeImage {
        val img = NativeImage(CHEVRON_TEX, CHEVRON_TEX, false)
        val strokeHalf = 2.6f
        val aa = 1.4f
        for (y in 0 until CHEVRON_TEX) {
            for (x in 0 until CHEVRON_TEX) {
                val px = x + 0.5f
                val py = y + 0.5f
                val d = if (down) {
                    min(
                        distToSegment(px, py, 6.5f, 11.5f, 16.0f, 21.0f),
                        distToSegment(px, py, 16.0f, 21.0f, 25.5f, 11.5f),
                    )
                } else {
                    min(
                        distToSegment(px, py, 11.5f, 6.5f, 21.0f, 16.0f),
                        distToSegment(px, py, 21.0f, 16.0f, 11.5f, 25.5f),
                    )
                }
                val alpha = ((1f - smoothstep(strokeHalf - aa, strokeHalf + aa, d)) * 255f).roundToInt().coerceIn(0, 255)
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    private fun buildRoundedBorderImage(strokeW: Float): NativeImage {
        val img = NativeImage(RECT_TEX, RECT_TEX, false)
        val half = RECT_TEX / 2f
        val r = RECT_CORNER.toFloat() - 1.5f
        for (y in 0 until RECT_TEX) {
            for (x in 0 until RECT_TEX) {
                val d = roundedBoxSdf(x + 0.5f - half, y + 0.5f - half, half - 0.5f, half - 0.5f, r)
                val outer = 1f - smoothstep(-0.6f, 0.7f, d)
                val inner = smoothstep(-strokeW - 0.7f, -strokeW + 0.6f, d)
                val alpha = ((outer * inner) * 255f).roundToInt().coerceIn(0, 255)
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    private fun buildSoftShadowImage(): NativeImage {
        val img = NativeImage(SHADOW_TEX, SHADOW_TEX, false)
        val half = SHADOW_TEX / 2f
        val inset = 22f
        val innerHalf = half - inset
        val r = 14f
        val sigma = 9.5f
        for (y in 0 until SHADOW_TEX) {
            for (x in 0 until SHADOW_TEX) {
                val d = roundedBoxSdf(x + 0.5f - half, y + 0.5f - half, innerHalf, innerHalf, r)
                val falloff = if (d <= 0f) {
                    1f
                } else {
                    exp(-(d * d) / (2f * sigma * sigma)).toFloat()
                }
                val edgeFade = 1f - smoothstep(inset - 4f, inset, d)
                val alpha = ((falloff * edgeFade) * 255f).roundToInt().coerceIn(0, 255)
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    private fun buildCircleImage(): NativeImage {
        val img = NativeImage(CIRCLE_TEX, CIRCLE_TEX, false)
        val half = CIRCLE_TEX / 2f
        val r = half - 1.5f
        for (y in 0 until CIRCLE_TEX) {
            for (x in 0 until CIRCLE_TEX) {
                val dist = hypot((x + 0.5f - half).toDouble(), (y + 0.5f - half).toDouble()).toFloat()
                val alpha = ((1f - smoothstep(r - 1.0f, r + 1.0f, dist)) * 255f).roundToInt().coerceIn(0, 255)
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    private fun buildHueStripImage(): NativeImage {
        val img = NativeImage(HUE_W, HUE_H, false)
        for (x in 0 until HUE_W) {
            val hue = (x.toFloat() / (HUE_W - 1).toFloat()) * 360f
            val argb = ColorMath.hsvaToArgb(hue, 1f, 1f, 255)
            for (y in 0 until HUE_H) {
                img.setPixel(x, y, argb)
            }
        }
        return img
    }

    private fun buildSvSatMaskImage(): NativeImage {
        val img = NativeImage(SV_MASK_W, SV_MASK_H, false)
        val denom = (SV_MASK_W - 1).toFloat()
        for (x in 0 until SV_MASK_W) {
            val alpha = ((x.toFloat() / denom) * 255f).roundToInt().coerceIn(0, 255)
            val argb = (alpha shl 24) or 0x00FFFFFF
            for (y in 0 until SV_MASK_H) {
                img.setPixel(x, y, argb)
            }
        }
        return img
    }

    private fun buildCheckerImage(): NativeImage {
        val img = NativeImage(CHECKER_W, CHECKER_H, false)
        val light = 0xFF3E4556.toInt()
        val dark = 0xFF232836.toInt()
        for (y in 0 until CHECKER_H) {
            for (x in 0 until CHECKER_W) {
                val cell = ((x / 4) + (y / 4)) and 1
                img.setPixel(x, y, if (cell == 0) light else dark)
            }
        }
        return img
    }
}
