package dev.skyblock.platform.fabric.ui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier
import kotlin.math.roundToInt

/**
 * Optical weight & family choices backed by bundled Inter (400/500/600/700) and Geist Mono (tabular numerals).
 */
enum class UiFontFamily(val id: String, val slot: Int) {
    REGULAR("reg", 0),
    MEDIUM("med", 1),
    SEMIBOLD("semi", 2),
    BOLD("bold", 3),
    MONO("mono", 4),
}

/**
 * Minecraft 26.3 [UiCanvas] implementation backed by [GuiGraphicsExtractor],
 * bundled 1x/2x/3x/4x native-DPI Inter & Geist Mono FreeType fonts,
 * real Vulkan/OpenGL backdrop blur (`blurBeforeThisStratum`),
 * super-sampled SVG vector icons, and [UiSurfaceTextureAtlas] analytical SDF surfaces.
 *
 * Supports frame-local [rebind] so callers avoid per-frame allocations and render-thread
 * caches run completely lock-free.
 */
class GuiGraphicsUiCanvas(
    private var graphics: GuiGraphicsExtractor,
    private var font: Font,
    override var pixelDensity: Int = resolveGuiScale().coerceIn(1, 4),
    private var effectivePixelScale: Float = resolveGuiScale().toFloat(),
) : UiCanvas {

    private var backdropBlurred = false

    fun rebind(
        newGraphics: GuiGraphicsExtractor,
        newFont: Font,
        newDensity: Int = resolveGuiScale().coerceIn(1, 4),
        newEffectivePixelScale: Float = newDensity.toFloat(),
    ): GuiGraphicsUiCanvas {
        graphics = newGraphics
        font = newFont
        pixelDensity = newDensity.coerceIn(1, 4)
        effectivePixelScale = newEffectivePixelScale.coerceAtLeast(0.4f)
        backdropBlurred = false
        return this
    }

    override fun withPhysicalPixels(block: () -> Unit) {
        if (pixelDensity <= 1) {
            block()
            return
        }
        val inv = 1f / pixelDensity.toFloat()
        graphics.pose().pushMatrix()
        graphics.pose().scale(inv, inv)
        try {
            block()
        } finally {
            graphics.pose().popMatrix()
        }
    }

    override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
        if (w <= 0 || h <= 0) return
        graphics.fill(x, y, x + w, y + h, argb)
    }

    override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
        if (w <= 0 || h <= 0) return
        graphics.fill(x, y, x + w, y + h, argb)
    }

    override fun fillGradient(x: Int, y: Int, w: Int, h: Int, topArgb: Int, bottomArgb: Int) {
        if (w <= 0 || h <= 0) return
        graphics.fillGradient(x, y, x + w, y + h, topArgb, bottomArgb)
    }

    override fun fillRoundedSurface(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        argb: Int,
        roundTop: Boolean,
        roundBottom: Boolean,
        roundLeft: Boolean,
        roundRight: Boolean,
    ): Boolean = UiSurfaceTextureAtlas.drawRoundedFill(
        graphics = graphics,
        x = x.roundToInt(),
        y = y.roundToInt(),
        w = w.roundToInt(),
        h = h.roundToInt(),
        radius = radius,
        argb = argb,
        roundTop = roundTop,
        roundBottom = roundBottom,
        roundLeft = roundLeft,
        roundRight = roundRight,
    )

    override fun fillRoundedTopSheen(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        argb: Int,
        roundTop: Boolean,
        roundLeft: Boolean,
        roundRight: Boolean,
    ): Boolean = UiSurfaceTextureAtlas.drawRoundedTopSheen(
        graphics = graphics,
        x = x.roundToInt(),
        y = y.roundToInt(),
        w = w.roundToInt(),
        h = h.roundToInt(),
        radius = radius,
        argb = argb,
        roundTop = roundTop,
        roundLeft = roundLeft,
        roundRight = roundRight,
    )

    override fun strokeRoundedSurface(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        argb: Int,
        thickness: Float,
    ): Boolean = UiSurfaceTextureAtlas.drawRoundedBorder(
        graphics = graphics,
        x = x.roundToInt(),
        y = y.roundToInt(),
        w = w.roundToInt(),
        h = h.roundToInt(),
        radius = radius,
        argb = argb,
    )

    override fun drawGaussianShadow(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        offsetY: Float,
        spread: Float,
        maxAlpha: Int,
    ): Boolean = UiSurfaceTextureAtlas.drawSoftShadow(
        graphics = graphics,
        x = x.roundToInt(),
        y = y.roundToInt(),
        w = w.roundToInt(),
        h = h.roundToInt(),
        radius = radius,
        spread = spread.roundToInt(),
        offsetY = offsetY.roundToInt(),
        maxAlpha = maxAlpha,
    )

    override fun fillSmoothCircle(cx: Float, cy: Float, radius: Float, argb: Int): Boolean =
        UiSurfaceTextureAtlas.drawCircle(graphics, cx, cy, radius, argb)

    override fun drawChevronSprite(cx: Float, cy: Float, expanded: Boolean, argb: Int): Boolean =
        UiSurfaceTextureAtlas.drawChevron(graphics, cx, cy, expanded, argb)

    override fun drawIcon(icon: UiIcon, x: Float, y: Float, size: Float, argb: Int): Boolean =
        UiSurfaceTextureAtlas.drawIcon(graphics, icon, x, y, size, argb)

    override fun drawVerticalCapsule(x: Float, y: Float, w: Float, h: Float, argb: Int): Boolean =
        UiSurfaceTextureAtlas.drawVerticalCapsule(graphics, x, y, w, h, argb)

    override fun drawSliderThumb(x: Float, y: Float, w: Float, h: Float, argb: Int): Boolean =
        UiSurfaceTextureAtlas.drawSliderThumb(graphics, x, y, w, h, argb)

    override fun drawAmbientGlow(cx: Float, cy: Float, radiusX: Float, radiusY: Float, argb: Int): Boolean =
        UiSurfaceTextureAtlas.drawAmbientGlow(graphics, cx, cy, radiusX, radiusY, argb)

    override fun drawHorizontalAlphaRamp(x: Int, y: Int, w: Int, h: Int, opaqueRgb: Int): Boolean =
        UiSurfaceTextureAtlas.drawHorizontalAlphaRamp(graphics, x, y, w, h, opaqueRgb)

    override fun drawRaijinLogo(x: Float, y: Float, size: Float): Boolean {
        val s = size.roundToInt().coerceAtLeast(8)
        val physPx = s * pixelDensity.coerceIn(1, 4)
        val (tex, texSize) = when {
            physPx <= 36 -> RAIJIN_MARK_32_TEXTURE to 32
            physPx <= 64 -> RAIJIN_MARK_48_TEXTURE to 48
            physPx <= 112 -> RAIJIN_MARK_96_TEXTURE to 96
            else -> RAIJIN_MARK_128_TEXTURE to 128
        }
        graphics.blit(
            RenderPipelines.GUI_TEXTURED,
            tex,
            x.roundToInt(),
            y.roundToInt(),
            0f,
            0f,
            s,
            s,
            texSize,
            texSize,
            texSize,
            texSize,
            0xFFFFFFFF.toInt(),
        )
        return true
    }

    override fun drawHsvSvSquare(x: Int, y: Int, w: Int, h: Int, hue: Float): Boolean =
        UiSurfaceTextureAtlas.drawHsvSvSquare(graphics, x, y, w, h, hue)

    override fun drawHsvHueStrip(x: Int, y: Int, w: Int, h: Int): Boolean =
        UiSurfaceTextureAtlas.drawHsvHueStrip(graphics, x, y, w, h)

    override fun drawAlphaChecker(x: Int, y: Int, w: Int, h: Int): Boolean =
        UiSurfaceTextureAtlas.drawAlphaChecker(graphics, x, y, w, h)

    override fun blurBackdrop() {
        if (backdropBlurred) return
        backdropBlurred = true
        try {
            graphics.blurBeforeThisStratum()
        } catch (_: IllegalStateException) {
            // Another mod (e.g. PolyBlur / OneConfig) already blurred this frame
        }
    }

    private fun fontTierIndex(scale: Float): Int = when {
        scale <= 0.78f -> 0 // xs (8.0pt)
        scale <= 0.88f -> 1 // sm (9.0pt)
        scale <= 0.99f -> 2 // md (10.0pt)
        scale <= 1.18f -> 3 // lg (11.5pt)
        else -> 4           // xl (14.0pt)
    }

    private fun styleKey(tier: Int, family: UiFontFamily): Int {
        val densityIdx = (pixelDensity.coerceIn(1, 4) - 1) // 0..3 for 1x..4x
        return (densityIdx * 25) + (family.slot * 5) + tier
    }

    private fun styledComponent(text: String, scale: Float, family: UiFontFamily): Component {
        val key = styleKey(fontTierIndex(scale), family)
        val caches = THREAD_LOCAL_CACHES.get()
        val cache = caches.components[key]
        return cache.getOrPut(text) {
            Component.literal(text).withStyle(FONT_STYLES[key])
        }
    }

    private fun snapCoord(v: Float): Float {
        val s = effectivePixelScale.coerceAtLeast(0.4f)
        return (v * s).roundToInt() / s
    }

    override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {
        drawFontText(text, x, y, argb, scale, shadow, UiFontFamily.REGULAR)
    }

    override fun drawStyledText(
        text: String,
        x: Float,
        y: Float,
        argb: Int,
        scale: Float,
        shadow: Boolean,
        bold: Boolean,
    ) {
        drawFontText(
            text = text,
            x = x,
            y = y,
            argb = argb,
            scale = scale,
            shadow = shadow,
            family = if (bold) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR,
        )
    }

    /**
     * Renders every glyph at an exact 1:1 FreeType physical-pixel ratio at ANY UI scale (`0.5x..1.5x`,
     * GUI scale `1..6`) via [RaijinCrispFontManager], falling back to bundled static font JSONs if unavailable.
     */
    override fun drawFontText(
        text: String,
        x: Float,
        y: Float,
        argb: Int,
        scale: Float,
        shadow: Boolean,
        family: UiFontFamily,
    ) {
        if (text.isEmpty()) return
        val tier = fontTierIndex(scale)
        val crispFont = RaijinCrispFontManager.resolveFont(font, family, tier, effectivePixelScale)
        val sx = snapCoord(x)
        val sy = snapCoord(y)
        val ix = sx.roundToInt()
        val iy = sy.roundToInt()
        val aligned = kotlin.math.abs(sx - ix) < 0.001f && kotlin.math.abs(sy - iy) < 0.001f
        if (crispFont != null) {
            if (aligned) {
                graphics.text(crispFont, text, ix, iy, argb, shadow)
            } else {
                graphics.pose().pushMatrix()
                graphics.pose().translate(sx, sy)
                graphics.text(crispFont, text, 0, 0, argb, shadow)
                graphics.pose().popMatrix()
            }
            return
        }
        val comp = styledComponent(text, scale, family)
        if (aligned) {
            graphics.text(font, comp, ix, iy, argb, shadow)
        } else {
            graphics.pose().pushMatrix()
            graphics.pose().translate(sx, sy)
            graphics.text(font, comp, 0, 0, argb, shadow)
            graphics.pose().popMatrix()
        }
    }

    override fun measureText(text: String, scale: Float): Int =
        measureFontText(text, scale, UiFontFamily.REGULAR)

    override fun measureStyledText(text: String, scale: Float, bold: Boolean): Int =
        measureFontText(text, scale, if (bold) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR)

    override fun measureFontText(text: String, scale: Float, family: UiFontFamily): Int {
        if (text.isEmpty()) return 0
        val tier = fontTierIndex(scale)
        val scaleBucket = RaijinCrispFontManager.quantizeEffectiveScale(effectivePixelScale)
        val caches = THREAD_LOCAL_CACHES.get()
        if (caches.lastScaleBucket != scaleBucket) {
            for (w in caches.crispWidths) w.clear()
            caches.lastScaleBucket = scaleBucket
        }
        val slot = (family.slot * 5) + tier
        val widthCache = caches.crispWidths[slot]
        return widthCache.getOrPut(text) {
            val crispFont = RaijinCrispFontManager.resolveFont(font, family, tier, effectivePixelScale)
            if (crispFont != null) {
                crispFont.width(text)
            } else {
                font.width(styledComponent(text, scale, family))
            }
        }
    }

    override fun lineHeight(scale: Float): Int = when (fontTierIndex(scale)) {
        0 -> 8
        1 -> 9
        2 -> 10
        3 -> 12
        else -> 14
    }

    override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {
        val rw = w.coerceAtLeast(0)
        val rh = h.coerceAtLeast(0)
        graphics.enableScissor(x, y, x + rw, y + rh)
    }

    override fun popScissor() {
        graphics.disableScissor()
    }

    private class RenderThreadTextCaches {
        var lastScaleBucket: Int = -1
        val components: Array<LinkedHashMap<String, Component>> = Array(TOTAL_STYLE_SLOTS) {
            object : LinkedHashMap<String, Component>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Component>?): Boolean = size > MAX_TEXT_CACHE
            }
        }
        val crispWidths: Array<LinkedHashMap<String, Int>> = Array(25) {
            object : LinkedHashMap<String, Int>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > MAX_TEXT_CACHE
            }
        }
    }

    companion object {
        private const val NS = "raijin"
        private const val TOTAL_STYLE_SLOTS = 4 * 5 * 5 // 4 densities x 5 families x 5 tiers = 100
        private const val MAX_TEXT_CACHE = 384

        private val RAIJIN_MARK_32_TEXTURE: Identifier = Identifier.fromNamespaceAndPath(NS, "textures/gui/raijin_mark_32.png")
        private val RAIJIN_MARK_48_TEXTURE: Identifier = Identifier.fromNamespaceAndPath(NS, "textures/gui/raijin_mark.png")
        private val RAIJIN_MARK_96_TEXTURE: Identifier = Identifier.fromNamespaceAndPath(NS, "textures/gui/raijin_mark_96.png")
        private val RAIJIN_MARK_128_TEXTURE: Identifier = Identifier.fromNamespaceAndPath(NS, "textures/gui/raijin_mark_128.png")

        private val TIER_NAMES = arrayOf("xs", "sm", "md", "lg", "xl")

        private fun fontStyle(name: String): Style = Style.EMPTY.withFont(
            FontDescription.Resource(Identifier.fromNamespaceAndPath(NS, name))
        )

        private val FONT_STYLES: Array<Style> = Array(TOTAL_STYLE_SLOTS) { slot ->
            val density = (slot / 25) + 1
            val rem = slot % 25
            val famIdx = rem / 5
            val tierIdx = rem % 5
            val famId = UiFontFamily.entries[famIdx].id
            fontStyle("raijin_${famId}_${TIER_NAMES[tierIdx]}_${density}x")
        }

        // Lock-free, thread-confined text caches for the render thread (zero monitor contention)
        private val THREAD_LOCAL_CACHES: ThreadLocal<RenderThreadTextCaches> =
            ThreadLocal.withInitial { RenderThreadTextCaches() }

        fun clearTextCaches() {
            val caches = THREAD_LOCAL_CACHES.get()
            caches.lastScaleBucket = -1
            for (c in caches.components) c.clear()
            for (w in caches.crispWidths) w.clear()
        }

        fun resolveGuiScale(): Int = try {
            Minecraft.getInstance().window.guiScale.coerceAtLeast(1)
        } catch (_: Throwable) {
            2
        }
    }
}
