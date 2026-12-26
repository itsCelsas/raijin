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
 * Minecraft 26.3 [UiCanvas] implementation backed by [GuiGraphicsExtractor],
 * bundled FreeType Roboto UI fonts (6x oversampled vector glyphs),
 * real Vulkan/OpenGL backdrop blur (`blurBeforeThisStratum`), and
 * [UiSurfaceTextureAtlas] analytical SDF anti-aliased 9-slice surfaces & Gaussian shadows.
 */
class GuiGraphicsUiCanvas(
    private val graphics: GuiGraphicsExtractor,
    private val font: Font,
    override val pixelDensity: Int = resolveGuiScale(),
) : UiCanvas {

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

    override fun drawStrataLogo(x: Float, y: Float, size: Float): Boolean {
        val s = size.roundToInt().coerceAtLeast(8)
        val physPx = s * pixelDensity.coerceIn(1, 4)
        val use32 = physPx <= 36
        val tex = if (use32) STRATA_MARK_32_TEXTURE else STRATA_MARK_TEXTURE
        val texSize = if (use32) 32 else 48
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

    private var backdropBlurred = false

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
        scale <= 0.77f -> 0 // xs (7.5pt @ 2x = 15px, 7pt @ 3x = 21px)
        scale <= 0.86f -> 1 // sm (8.5pt @ 2x = 17px, 8pt @ 3x = 24px)
        scale <= 0.98f -> 2 // md (9.5pt @ 2x = 19px, 9pt @ 3x = 27px)
        else -> 3           // lg (11.0pt @ 2x = 22px, 10.5pt @ 3x = 31.5px)
    }

    private fun styleKey(tier: Int, bold: Boolean): Int {
        val densityBucket = if (pixelDensity >= 3) 1 else 0
        return (densityBucket shl 3) or ((if (bold) 1 else 0) shl 2) or tier
    }

    private fun styledComponent(text: String, scale: Float, bold: Boolean): Component {
        val key = styleKey(fontTierIndex(scale), bold)
        val cache = COMPONENT_CACHES[key]
        val style = FONT_STYLES[key]
        return synchronized(cache) {
            cache.getOrPut(text) {
                Component.literal(text).withStyle(style)
            }
        }
    }

    private fun snapCoord(v: Float): Float {
        val d = pixelDensity.coerceIn(1, 4).toFloat()
        return (v * d).roundToInt() / d
    }

    override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {
        drawStyledText(text, x, y, argb, scale, shadow, bold = false)
    }

    /**
     * Renders every glyph at an exact 1:1 FreeType physical-pixel ratio using discrete native-DPI font
     * tiers and ZERO matrix scaling (`pose.scale` is never applied to text), eliminating nearest-neighbor
     * decimation and uneven stroke widths across all UI scales.
     */
    override fun drawStyledText(
        text: String,
        x: Float,
        y: Float,
        argb: Int,
        scale: Float,
        shadow: Boolean,
        bold: Boolean,
    ) {
        if (text.isEmpty()) return
        val comp = styledComponent(text, scale, bold)
        val sx = snapCoord(x)
        val sy = snapCoord(y)
        val ix = sx.roundToInt()
        val iy = sy.roundToInt()
        if (kotlin.math.abs(sx - ix) < 0.001f && kotlin.math.abs(sy - iy) < 0.001f) {
            graphics.text(font, comp, ix, iy, argb, shadow)
        } else {
            graphics.pose().pushMatrix()
            graphics.pose().translate(sx, sy)
            graphics.text(font, comp, 0, 0, argb, shadow)
            graphics.pose().popMatrix()
        }
    }

    override fun measureText(text: String, scale: Float): Int =
        measureStyledText(text, scale, bold = false)

    override fun measureStyledText(text: String, scale: Float, bold: Boolean): Int {
        if (text.isEmpty()) return 0
        val key = styleKey(fontTierIndex(scale), bold)
        val cache = WIDTH_CACHES[key]
        return synchronized(cache) {
            cache.getOrPut(text) { font.width(styledComponent(text, scale, bold)) }
        }
    }

    override fun lineHeight(scale: Float): Int = when (fontTierIndex(scale)) {
        0 -> 7
        1 -> 8
        2 -> 9
        else -> 11
    }

    override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {
        val rw = w.coerceAtLeast(0)
        val rh = h.coerceAtLeast(0)
        graphics.enableScissor(x, y, x + rw, y + rh)
    }

    override fun popScissor() {
        graphics.disableScissor()
    }

    companion object {
        private const val NS = "skyblock-platform"
        private val STRATA_MARK_TEXTURE: Identifier = Identifier.fromNamespaceAndPath(NS, "textures/gui/strata_mark.png")
        private val STRATA_MARK_32_TEXTURE: Identifier = Identifier.fromNamespaceAndPath(NS, "textures/gui/strata_mark_32.png")
        private const val MAX_TEXT_CACHE = 384

        private fun fontStyle(name: String): Style = Style.EMPTY.withFont(
            FontDescription.Resource(Identifier.fromNamespaceAndPath(NS, name))
        )

        // Indexed by (densityBucket << 3) | (bold << 2) | tier (16 exact native-DPI FreeType styles)
        private val FONT_STYLES: Array<Style> = arrayOf(
            // 2x regular (xs, sm, md, lg)
            fontStyle("strata_ui_xs"),
            fontStyle("strata_ui_sm"),
            fontStyle("strata_ui_md"),
            fontStyle("strata_ui_lg"),
            // 2x bold (xs, sm, md, lg)
            fontStyle("strata_ui_xs_bold"),
            fontStyle("strata_ui_sm_bold"),
            fontStyle("strata_ui_md_bold"),
            fontStyle("strata_ui_lg_bold"),
            // 3x regular (xs, sm, md, lg)
            fontStyle("strata_ui_xs_3x"),
            fontStyle("strata_ui_sm_3x"),
            fontStyle("strata_ui_md_3x"),
            fontStyle("strata_ui_lg_3x"),
            // 3x bold (xs, sm, md, lg)
            fontStyle("strata_ui_xs_3x_bold"),
            fontStyle("strata_ui_sm_3x_bold"),
            fontStyle("strata_ui_md_3x_bold"),
            fontStyle("strata_ui_lg_3x_bold"),
        )

        private val COMPONENT_CACHES: Array<LinkedHashMap<String, Component>> = Array(16) {
            object : LinkedHashMap<String, Component>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Component>?): Boolean = size > MAX_TEXT_CACHE
            }
        }

        private val WIDTH_CACHES: Array<LinkedHashMap<String, Int>> = Array(16) {
            object : LinkedHashMap<String, Int>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > MAX_TEXT_CACHE
            }
        }

        fun resolveGuiScale(): Int = try {
            Minecraft.getInstance().window.guiScale.coerceIn(1, 4)
        } catch (_: Throwable) {
            2
        }
    }
}
