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
 * continuous 1px rounded borders, Gaussian diffused drop shadows, smooth circular sprites,
 * and continuous HSV / Alpha color picker textures using MC 26.3's native Vulkan/OpenGL
 * [DynamicTexture] + [RenderPipelines.GUI_TEXTURED] pipeline.
 */
object UiSurfaceTextureAtlas {
    private const val NS = "skyblock-platform"
    private const val RECT_TEX = 64
    private const val RECT_CORNER = 24
    private const val SHADOW_TEX = 96
    private const val SHADOW_CORNER = 36
    private const val CIRCLE_TEX = 64
    private const val HUE_W = 256
    private const val HUE_H = 8
    private const val SV_SIZE = 128
    private const val CHECKER_W = 64
    private const val CHECKER_H = 16

    private val ID_ROUNDED_FILL = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_rounded_fill")
    private val ID_ROUNDED_BORDER = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_rounded_border")
    private val ID_SOFT_SHADOW = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_soft_shadow")
    private val ID_CIRCLE = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_circle")
    private val ID_HUE_STRIP = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_hsv_hue")
    private val ID_SV_SQUARE = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_hsv_sv")
    private val ID_CHECKER = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_alpha_checker")

    private var initialized = false
    private val textures = mutableListOf<DynamicTexture>()
    private var svTexture: DynamicTexture? = null
    private var lastSvHue: Float = -999f

    fun ensureInitialized(): Boolean {
        if (initialized) return true
        val mc = try {
            Minecraft.getInstance()
        } catch (_: Throwable) {
            return false
        }
        val tm = mc.textureManager ?: return false

        register(tm, ID_ROUNDED_FILL, "strata-ui-rounded-fill", buildRoundedFillImage())
        register(tm, ID_ROUNDED_BORDER, "strata-ui-rounded-border", buildRoundedBorderImage())
        register(tm, ID_SOFT_SHADOW, "strata-ui-soft-shadow", buildSoftShadowImage())
        register(tm, ID_CIRCLE, "strata-ui-circle", buildCircleImage())
        register(tm, ID_HUE_STRIP, "strata-ui-hue", buildHueStripImage())
        register(tm, ID_CHECKER, "strata-ui-checker", buildCheckerImage())

        val svDyn = DynamicTexture({ "strata-ui-sv" }, buildSvSquareImage(212f))
        tm.register(ID_SV_SQUARE, svDyn)
        svTexture = svDyn
        textures.add(svDyn)
        lastSvHue = 212f

        initialized = true
        return true
    }

    private fun register(tm: net.minecraft.client.renderer.texture.TextureManager, id: Identifier, label: String, img: NativeImage) {
        val dyn = DynamicTexture({ label }, img)
        tm.register(id, dyn)
        textures.add(dyn)
    }

    fun release() {
        for (t in textures) {
            runCatching { t.close() }
        }
        textures.clear()
        svTexture = null
        lastSvHue = -999f
        initialized = false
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
    ): Boolean {
        if (w <= 0 || h <= 0 || ((argb ushr 24) and 0xFF) == 0) return true
        if (!ensureInitialized()) return false
        val r = radius.roundToInt().coerceIn(0, min(w, h) / 2)
        if (r <= 0 || (!roundTop && !roundBottom)) {
            graphics.fill(x, y, x + w, y + h, argb)
            return true
        }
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
        if (!ensureInitialized()) return false
        val r = radius.roundToInt().coerceIn(2, min(w, h) / 2)
        drawNineSlice(
            graphics = graphics,
            texId = ID_ROUNDED_BORDER,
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
        val d = (radius * 2f).roundToInt().coerceAtLeast(2)
        val x = (cx - d / 2f).roundToInt()
        val y = (cy - d / 2f).roundToInt()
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

    fun drawHsvSvSquare(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, hue: Float): Boolean {
        if (w <= 0 || h <= 0) return true
        if (!ensureInitialized()) return false
        val normHue = ((hue % 360f) + 360f) % 360f
        if (abs(normHue - lastSvHue) > 0.35f) {
            val tex = svTexture
            val pixels = tex?.pixels
            if (tex != null && pixels != null) {
                fillSvPixels(pixels, normHue)
                tex.upload()
                lastSvHue = normHue
            }
        }
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_SV_SQUARE,
            x, y,
            0f, 0f,
            w, h,
            SV_SIZE, SV_SIZE,
            SV_SIZE, SV_SIZE,
            0xFFFFFFFF.toInt(),
        )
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
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_CHECKER,
            x, y,
            0f, 0f,
            w, h,
            min(CHECKER_W, max(8, w)), min(CHECKER_H, max(8, h)),
            CHECKER_W, CHECKER_H,
            0xFFFFFFFF.toInt(),
        )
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
    ) {
        val cSide = sideCorner.coerceIn(0, w / 2)
        val cTop = topCorner.coerceIn(0, h / 2)
        val cBot = bottomCorner.coerceIn(0, h - cTop)
        val midW = (w - cSide * 2).coerceAtLeast(0)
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

        // Top row
        if (cTop > 0) {
            slice(x, y, cSide, cTop, 0, 0, texCorner, texCorner)
            slice(x + cSide, y, midW, cTop, texCorner, 0, texMid, texCorner)
            slice(x + w - cSide, y, cSide, cTop, texSize - texCorner, 0, texCorner, texCorner)
        }
        // Middle row
        if (midH > 0) {
            slice(x, y + cTop, cSide, midH, 0, texCorner, texCorner, texMid)
            slice(x + cSide, y + cTop, midW, midH, texCorner, texCorner, texMid, texMid)
            slice(x + w - cSide, y + cTop, cSide, midH, texSize - texCorner, texCorner, texCorner, texMid)
        }
        // Bottom row
        if (cBot > 0) {
            slice(x, y + h - cBot, cSide, cBot, 0, texSize - texCorner, texCorner, texCorner)
            slice(x + cSide, y + h - cBot, midW, cBot, texCorner, texSize - texCorner, texMid, texCorner)
            slice(x + w - cSide, y + h - cBot, cSide, cBot, texSize - texCorner, texSize - texCorner, texCorner, texCorner)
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
        val r = RECT_CORNER.toFloat() - 1.5f
        for (y in 0 until RECT_TEX) {
            for (x in 0 until RECT_TEX) {
                val d = roundedBoxSdf(x + 0.5f - half, y + 0.5f - half, half - 0.5f, half - 0.5f, r)
                val alpha = ((1f - smoothstep(-0.75f, 0.75f, d)) * 255f).roundToInt().coerceIn(0, 255)
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    private fun buildRoundedBorderImage(): NativeImage {
        val img = NativeImage(RECT_TEX, RECT_TEX, false)
        val half = RECT_TEX / 2f
        val r = RECT_CORNER.toFloat() - 1.5f
        val strokeW = 2.6f
        for (y in 0 until RECT_TEX) {
            for (x in 0 until RECT_TEX) {
                val d = roundedBoxSdf(x + 0.5f - half, y + 0.5f - half, half - 0.5f, half - 0.5f, r)
                // Crisp outer-aligned ring: inside d <= 0 and outside d >= -strokeW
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

    private fun buildSvSquareImage(hue: Float): NativeImage {
        val img = NativeImage(SV_SIZE, SV_SIZE, false)
        fillSvPixels(img, hue)
        return img
    }

    private fun fillSvPixels(img: NativeImage, hue: Float) {
        val denom = (SV_SIZE - 1).toFloat()
        for (y in 0 until SV_SIZE) {
            val v = 1f - (y.toFloat() / denom)
            for (x in 0 until SV_SIZE) {
                val s = x.toFloat() / denom
                val argb = ColorMath.hsvaToArgb(hue, s, v, 255)
                img.setPixel(x, y, argb)
            }
        }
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
