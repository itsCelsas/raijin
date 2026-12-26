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
 * Monochrome antialiased SVG vector icons packed in `textures/gui/strata_icons.png` (8x6 grid, 48x48 cells).
 */
enum class UiIcon(val index: Int) {
    BACK(0),
    SEARCH(1),
    CLOSE(2),
    SETTINGS(3),
    RESET(4),
    KEYBIND(5),
    COPY(6),
    IMPORT(7),

    CHECK(8),
    EYE(9),
    EYE_OFF(10),
    MAGNET(11),
    GRID(12),
    UNDO(13),
    REDO(14),
    DOCK_FLIP(15),

    SHIELD_CHECK(16),
    LOCK(17),
    WARNING(18),
    STAR(19),
    STAR_FILLED(20),
    PLUS(21),
    TRASH(22),
    RELOAD(23),

    PALETTE(24),
    LAYOUT(25),
    TERMINAL(26),
    PACKAGES(27),
    COMMAND(28),
    HELP(29),
    FILTER(30),
    SPARKLES(31),

    CAT_ALL(32),
    CAT_DUNGEONS(33),
    CAT_COMBAT(34),
    CAT_SLAYERS(35),
    CAT_GENERAL(36),
    CAT_HUD(37),
    CAT_MINING(38),
    CAT_GARDEN(39),

    ALIGN_H(40),
    ALIGN_V(41),
    CHEVRON_DOWN(42),
    CHEVRON_RIGHT(43),
    USER(44),
    UNLOCK(45),
    EDIT(46),
    EXPORT(47),
}

/**
 * Procedural GPU texture atlas generating analytical SDF anti-aliased UI surfaces,
 * seamless 1px rounded borders, Gaussian diffused drop shadows, semicircular accent capsules,
 * composite slider thumbs, radial ambient glows, smooth 256px HSV/Alpha ramps, and
 * super-sampled SVG vector icon blits on MC 26.3's Vulkan/OpenGL pipeline.
 */
object UiSurfaceTextureAtlas {
    private const val NS = "skyblock-platform"
    private const val RECT_TEX = 64
    private const val RECT_CORNER = 24
    private const val SHADOW_TEX = 96
    private const val SHADOW_CORNER = 36
    private const val CIRCLE_TEX = 64
    private const val CAPSULE_W = 16
    private const val CAPSULE_H = 48
    private const val THUMB_W = 24
    private const val THUMB_H = 48
    private const val GLOW_TEX = 128
    private const val HUE_W = 256
    private const val HUE_H = 8
    private const val SV_MASK_W = 256
    private const val SV_MASK_H = 4
    private const val CHECKER_W = 64
    private const val CHECKER_H = 16
    private const val ICON_COLS = 8
    private const val ICON_ROWS = 6
    private const val ICON_CELL = 48
    private const val ICON_ATLAS_W = ICON_COLS * ICON_CELL
    private const val ICON_ATLAS_H = ICON_ROWS * ICON_CELL

    private val ID_ICONS = Identifier.fromNamespaceAndPath(NS, "textures/gui/strata_icons.png")
    private val ID_ROUNDED_FILL = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_rounded_fill")
    private val ID_GLASS_TOP_SHEEN = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_glass_top_sheen")
    private val ID_ROUNDED_BORDER = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_rounded_border")
    private val ID_ROUNDED_BORDER_SM = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_rounded_border_sm")
    private val ID_SOFT_SHADOW = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_soft_shadow")
    private val ID_CIRCLE = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_circle")
    private val ID_CAPSULE_V = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_capsule_v")
    private val ID_SLIDER_THUMB = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_slider_thumb")
    private val ID_AMBIENT_GLOW = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_ambient_glow")
    private val ID_HUE_STRIP = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_hsv_hue")
    private val ID_SV_SAT_MASK = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_hsv_sv_sat_mask")
    private val ID_CHECKER = Identifier.fromNamespaceAndPath(NS, "dynamic/ui_alpha_checker")

    private val atlasLock = Any()
    @Volatile
    private var initialized = false
    @Volatile
    private var initFailed = false
    private val registeredIds = mutableListOf<Identifier>()
    private val textures = mutableListOf<DynamicTexture>()

    fun ensureInitialized(): Boolean {
        if (initialized) return true
        if (initFailed) return false
        synchronized(atlasLock) {
            if (initialized) return true
            if (initFailed) return false
            val mc = try {
                Minecraft.getInstance()
            } catch (_: Throwable) {
                return false
            }
            val tm = try {
                mc.textureManager
            } catch (_: Throwable) {
                null
            } ?: return false

            try {
                register(tm, ID_ROUNDED_FILL, "strata-ui-rounded-fill", buildRoundedFillImage())
                register(tm, ID_GLASS_TOP_SHEEN, "strata-ui-glass-top-sheen", buildRoundedTopSheenImage())
                register(tm, ID_ROUNDED_BORDER, "strata-ui-rounded-border", buildRoundedBorderImage(strokeW = 2.6f))
                register(tm, ID_ROUNDED_BORDER_SM, "strata-ui-rounded-border-sm", buildRoundedBorderImage(strokeW = 3.5f))
                register(tm, ID_SOFT_SHADOW, "strata-ui-soft-shadow", buildSoftShadowImage())
                register(tm, ID_CIRCLE, "strata-ui-circle", buildCircleImage())
                register(tm, ID_CAPSULE_V, "strata-ui-capsule-v", buildVerticalCapsuleImage())
                register(tm, ID_SLIDER_THUMB, "strata-ui-slider-thumb", buildCompositeThumbImage())
                register(tm, ID_AMBIENT_GLOW, "strata-ui-ambient-glow", buildAmbientGlowImage())
                register(tm, ID_HUE_STRIP, "strata-ui-hue", buildHueStripImage())
                register(tm, ID_SV_SAT_MASK, "strata-ui-sv-sat-mask", buildSvSatMaskImage())
                register(tm, ID_CHECKER, "strata-ui-checker", buildCheckerImage())
                initialized = true
                return true
            } catch (_: Throwable) {
                releaseInternal(mc)
                initFailed = true
                return false
            }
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
                runCatching { dyn.close() }
            } else {
                runCatching { img.close() }
            }
            throw t
        }
    }

    fun release(mc: Minecraft? = null) {
        synchronized(atlasLock) {
            releaseInternal(mc)
        }
    }

    private fun releaseInternal(mc: Minecraft?) {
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

    fun drawIcon(
        graphics: GuiGraphicsExtractor,
        icon: UiIcon,
        x: Float,
        y: Float,
        size: Float,
        argb: Int,
    ): Boolean {
        if (size <= 0f || ((argb ushr 24) and 0xFF) == 0) return true
        val col = icon.index % ICON_COLS
        val row = icon.index / ICON_COLS
        val u = (col * ICON_CELL).toFloat()
        val v = (row * ICON_CELL).toFloat()
        val s = size.roundToInt().coerceAtLeast(6)
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_ICONS,
            x.roundToInt(),
            y.roundToInt(),
            u,
            v,
            s,
            s,
            ICON_CELL,
            ICON_CELL,
            ICON_ATLAS_W,
            ICON_ATLAS_H,
            argb,
        )
        return true
    }

    fun drawVerticalCapsule(
        graphics: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        argb: Int,
    ): Boolean {
        if (w <= 0f || h <= 0f || ((argb ushr 24) and 0xFF) == 0) return true
        if (!ensureInitialized()) return false
        val iw = w.roundToInt().coerceAtLeast(2)
        val ih = h.roundToInt().coerceAtLeast(4)
        val ix = x.roundToInt()
        val iy = y.roundToInt()
        val capH = min(iw, ih / 2).coerceAtLeast(1)
        val midH = (ih - capH * 2).coerceAtLeast(0)
        val texCap = CAPSULE_W / 2
        val texMid = CAPSULE_H - texCap * 2
        graphics.blit(RenderPipelines.GUI_TEXTURED, ID_CAPSULE_V, ix, iy, 0f, 0f, iw, capH, CAPSULE_W, texCap, CAPSULE_W, CAPSULE_H, argb)
        if (midH > 0) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, ID_CAPSULE_V, ix, iy + capH, 0f, texCap.toFloat(), iw, midH, CAPSULE_W, texMid, CAPSULE_W, CAPSULE_H, argb)
        }
        graphics.blit(RenderPipelines.GUI_TEXTURED, ID_CAPSULE_V, ix, iy + ih - capH, 0f, (CAPSULE_H - texCap).toFloat(), iw, capH, CAPSULE_W, texCap, CAPSULE_W, CAPSULE_H, argb)
        return true
    }

    fun drawSliderThumb(
        graphics: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        argb: Int = 0xFFFFFFFF.toInt(),
    ): Boolean {
        if (w <= 0f || h <= 0f) return true
        if (!ensureInitialized()) return false
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_SLIDER_THUMB,
            x.roundToInt(),
            y.roundToInt(),
            0f,
            0f,
            w.roundToInt().coerceAtLeast(4),
            h.roundToInt().coerceAtLeast(8),
            THUMB_W,
            THUMB_H,
            THUMB_W,
            THUMB_H,
            argb,
        )
        return true
    }

    fun drawAmbientGlow(
        graphics: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        radiusX: Float,
        radiusY: Float,
        argb: Int,
    ): Boolean {
        if (radiusX <= 0f || radiusY <= 0f || ((argb ushr 24) and 0xFF) == 0) return true
        if (!ensureInitialized()) return false
        val w = (radiusX * 2f).roundToInt().coerceAtLeast(2)
        val h = (radiusY * 2f).roundToInt().coerceAtLeast(2)
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_AMBIENT_GLOW,
            (cx - radiusX).roundToInt(),
            (cy - radiusY).roundToInt(),
            0f,
            0f,
            w,
            h,
            GLOW_TEX,
            GLOW_TEX,
            GLOW_TEX,
            GLOW_TEX,
            argb,
        )
        return true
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
        // Thin vertical accent bars use smooth SDF semicircular capsules instead of sharp 90-degree rects!
        if (w in 2..4 && h >= 6 && roundTop && roundBottom && roundLeft && roundRight && radius >= 0.8f) {
            return drawVerticalCapsule(graphics, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), argb)
        }
        if (min(w, h) <= 3 || radius <= 1.2f || (!roundTop && !roundBottom) || (!roundLeft && !roundRight)) {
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

    fun drawRoundedTopSheen(
        graphics: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        radius: Float,
        argb: Int,
        roundTop: Boolean = true,
        roundLeft: Boolean = true,
        roundRight: Boolean = true,
    ): Boolean {
        if (w <= 2 || h <= 2 || ((argb ushr 24) and 0xFF) == 0) return true
        if (!ensureInitialized()) return false
        val r = radius.roundToInt().coerceIn(1, min(w, h) / 2)
        drawNineSlice(
            graphics = graphics,
            texId = ID_GLASS_TOP_SHEEN,
            texSize = RECT_TEX,
            texCorner = RECT_CORNER,
            x = x,
            y = y,
            w = w,
            h = h,
            topCorner = if (roundTop) r else 0,
            bottomCorner = 0,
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
        val sp = spread.coerceIn(2, 20)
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
        val size = 9f
        return drawIcon(
            graphics = graphics,
            icon = if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT,
            x = cx - size / 2f,
            y = cy - size / 2f,
            size = size,
            argb = argb,
        )
    }

    /**
     * Exact zero-upload GPU HSV Saturation-Value square with 256px horizontal alpha mask (zero vertical banding).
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

    /**
     * Continuous zero-banding GPU horizontal alpha ramp tinted with [opaqueRgb] over any background.
     */
    fun drawHorizontalAlphaRamp(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, opaqueRgb: Int): Boolean {
        if (w <= 0 || h <= 0) return true
        if (!ensureInitialized()) return false
        val tint = (0xFF000000.toInt()) or (opaqueRgb and 0x00FFFFFF)
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            ID_SV_SAT_MASK,
            x, y,
            0f, 0f,
            w, h,
            SV_MASK_W, SV_MASK_H,
            SV_MASK_W, SV_MASK_H,
            tint,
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

    /**
     * Exact SDF-clipped glass top sheen: fades smoothly downward from the inner top edge and
     * clips cleanly to the rounded corner curve so zero pixels ever float above or bleed outside.
     */
    private fun buildRoundedTopSheenImage(): NativeImage {
        val img = NativeImage(RECT_TEX, RECT_TEX, false)
        val half = RECT_TEX / 2f
        val r = RECT_CORNER.toFloat() - 2f
        for (y in 0 until RECT_TEX) {
            // Smooth continuous top-down specular falloff with zero discrete step dip near corners
            val vNorm = (y + 0.5f) / RECT_TEX.toFloat()
            val grad = (1f - smoothstep(0.0f, 0.88f, vNorm)) * 0.72f
            val rimDelta = (y + 0.5f - 2.5f) / 1.8f
            val innerRim = kotlin.math.exp(-(rimDelta * rimDelta)) * 0.28f
            val intensity = (grad + innerRim).coerceIn(0f, 1f)
            for (x in 0 until RECT_TEX) {
                val d = roundedBoxSdf(x + 0.5f - half, y + 0.5f - half, half - 1.5f, half - 1.5f, (r - 1f).coerceAtLeast(1f))
                val mask = 1f - smoothstep(-0.75f, 0.75f, d)
                val alpha = (mask * intensity * 255f).roundToInt().coerceIn(0, 255)
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    /**
     * Uniform-alpha SDF rounded border: computes identical perpendicular stroke distance across
     * straight edges and curved corners so 9-slice joins have zero brightness seam.
     */
    private fun buildRoundedBorderImage(strokeW: Float): NativeImage {
        val img = NativeImage(RECT_TEX, RECT_TEX, false)
        val half = RECT_TEX / 2f
        val r = RECT_CORNER.toFloat() - 2f
        val aa = 0.85f
        for (y in 0 until RECT_TEX) {
            for (x in 0 until RECT_TEX) {
                val d = roundedBoxSdf(x + 0.5f - half, y + 0.5f - half, half - 0.5f, half - 0.5f, r)
                val outer = 1f - smoothstep(-aa, aa, d)
                val inner = smoothstep(-strokeW - aa, -strokeW + aa, d)
                val alpha = ((outer * inner) * 255f).roundToInt().coerceIn(0, 255)
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    private fun buildVerticalCapsuleImage(): NativeImage {
        val img = NativeImage(CAPSULE_W, CAPSULE_H, false)
        val cx = CAPSULE_W / 2f
        val cy = CAPSULE_H / 2f
        val r = cx - 1f
        val halfH = cy - 1f
        for (y in 0 until CAPSULE_H) {
            for (x in 0 until CAPSULE_W) {
                val d = roundedBoxSdf(x + 0.5f - cx, y + 0.5f - cy, r, halfH, r)
                val alpha = ((1f - smoothstep(-0.8f, 0.8f, d)) * 255f).roundToInt().coerceIn(0, 255)
                img.setPixel(x, y, (alpha shl 24) or 0x00FFFFFF)
            }
        }
        return img
    }

    /**
     * Single-sprite SDF pill thumb with crisp dark outer ring + solid white interior and zero corner bleed.
     */
    private fun buildCompositeThumbImage(): NativeImage {
        val img = NativeImage(THUMB_W, THUMB_H, false)
        val cx = THUMB_W / 2f
        val cy = THUMB_H / 2f
        val halfW = cx - 1.5f
        val halfH = cy - 1.5f
        val r = halfW
        for (y in 0 until THUMB_H) {
            for (x in 0 until THUMB_W) {
                val d = roundedBoxSdf(x + 0.5f - cx, y + 0.5f - cy, halfW, halfH, r)
                val outerAlpha = 1f - smoothstep(-0.9f, 0.9f, d)
                if (outerAlpha <= 0.004f) {
                    img.setPixel(x, y, 0)
                } else {
                    // Inner fill is bright white, outer 3.2px rim is dark slate for crisp separation on any hue
                    val rimT = smoothstep(-4.0f, -2.4f, d)
                    val lum = (255f * (1f - rimT) + 14f * rimT).roundToInt().coerceIn(0, 255)
                    val a = (outerAlpha * 255f).roundToInt().coerceIn(0, 255)
                    img.setPixel(x, y, (a shl 24) or (lum shl 16) or (lum shl 8) or lum)
                }
            }
        }
        return img
    }

    private fun buildAmbientGlowImage(): NativeImage {
        val img = NativeImage(GLOW_TEX, GLOW_TEX, false)
        val half = GLOW_TEX / 2f
        for (y in 0 until GLOW_TEX) {
            for (x in 0 until GLOW_TEX) {
                val nx = (x + 0.5f - half) / half
                val ny = (y + 0.5f - half) / half
                val dist2 = nx * nx + ny * ny
                val a = if (dist2 >= 1f) {
                    0
                } else {
                    val falloff = exp(-dist2 * 3.8).toFloat() * (1f - smoothstep(0.65f, 1.0f, kotlin.math.sqrt(dist2)))
                    (falloff * 255f).roundToInt().coerceIn(0, 255)
                }
                img.setPixel(x, y, (a shl 24) or 0x00FFFFFF)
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
