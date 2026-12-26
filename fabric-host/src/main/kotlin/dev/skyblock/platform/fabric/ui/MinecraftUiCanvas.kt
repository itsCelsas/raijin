package dev.skyblock.platform.fabric.ui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier
import kotlin.math.abs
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

    private fun styledComponent(text: String, bold: Boolean): Component {
        val cache = if (bold) BOLD_COMPONENT_CACHE else REGULAR_COMPONENT_CACHE
        return synchronized(cache) {
            cache.getOrPut(text) {
                Component.literal(text).withStyle(if (bold) STRATA_BOLD_STYLE else STRATA_REGULAR_STYLE)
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
        val comp = styledComponent(text, bold)
        val sx = snapCoord(x)
        val sy = snapCoord(y)
        if (abs(scale - 1f) < 0.005f) {
            graphics.text(font, comp, sx.roundToInt(), sy.roundToInt(), argb, shadow)
        } else {
            graphics.pose().pushMatrix()
            graphics.pose().translate(sx, sy)
            graphics.pose().scale(scale, scale)
            graphics.text(font, comp, 0, 0, argb, shadow)
            graphics.pose().popMatrix()
        }
    }

    override fun measureText(text: String, scale: Float): Int =
        measureStyledText(text, scale, bold = false)

    override fun measureStyledText(text: String, scale: Float, bold: Boolean): Int {
        if (text.isEmpty()) return 0
        val cache = if (bold) BOLD_WIDTH_CACHE else REGULAR_WIDTH_CACHE
        val baseWidth = synchronized(cache) {
            cache.getOrPut(text) { font.width(styledComponent(text, bold)) }
        }
        return (baseWidth * scale).roundToInt()
    }

    override fun lineHeight(scale: Float): Int =
        (9.5f * scale).roundToInt().coerceAtLeast(6)

    override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {
        val rw = w.coerceAtLeast(0)
        val rh = h.coerceAtLeast(0)
        graphics.enableScissor(x, y, x + rw, y + rh)
    }

    override fun popScissor() {
        graphics.disableScissor()
    }

    companion object {
        private val STRATA_REGULAR_STYLE: Style = Style.EMPTY.withFont(
            FontDescription.Resource(Identifier.fromNamespaceAndPath("skyblock-platform", "strata_ui"))
        )
        private val STRATA_BOLD_STYLE: Style = Style.EMPTY.withFont(
            FontDescription.Resource(Identifier.fromNamespaceAndPath("skyblock-platform", "strata_ui_bold"))
        )
        private const val MAX_TEXT_CACHE = 512
        private val REGULAR_COMPONENT_CACHE = object : LinkedHashMap<String, Component>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Component>?): Boolean = size > MAX_TEXT_CACHE
        }
        private val BOLD_COMPONENT_CACHE = object : LinkedHashMap<String, Component>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Component>?): Boolean = size > MAX_TEXT_CACHE
        }
        private val REGULAR_WIDTH_CACHE = object : LinkedHashMap<String, Int>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > MAX_TEXT_CACHE
        }
        private val BOLD_WIDTH_CACHE = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > MAX_TEXT_CACHE
        }

        fun resolveGuiScale(): Int = try {
            Minecraft.getInstance().window.guiScale.coerceIn(1, 4)
        } catch (_: Throwable) {
            2
        }
    }
}
