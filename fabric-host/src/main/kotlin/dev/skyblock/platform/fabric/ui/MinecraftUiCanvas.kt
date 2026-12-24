package dev.skyblock.platform.fabric.ui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Minecraft 26.3 [UiCanvas] implementation backed by [GuiGraphicsExtractor] and [Font].
 * Scales down by `1 / pixelDensity` during vector shape calls so rounded panels, drop shadows,
 * circular swatches, checkmarks, and chevrons render at native monitor resolution.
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

    override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {
        if (text.isEmpty()) return
        if (abs(scale - 1f) < 0.005f) {
            graphics.text(font, text, x.roundToInt(), y.roundToInt(), argb, shadow)
        } else {
            graphics.pose().pushMatrix()
            graphics.pose().translate(x, y)
            graphics.pose().scale(scale, scale)
            graphics.text(font, text, 0, 0, argb, shadow)
            graphics.pose().popMatrix()
        }
    }

    override fun measureText(text: String, scale: Float): Int =
        (font.width(text) * scale).roundToInt()

    override fun lineHeight(scale: Float): Int =
        (font.lineHeight * scale).roundToInt().coerceAtLeast(6)

    override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {
        val rw = w.coerceAtLeast(0)
        val rh = h.coerceAtLeast(0)
        graphics.enableScissor(x, y, x + rw, y + rh)
    }

    override fun popScissor() {
        graphics.disableScissor()
    }

    companion object {
        fun resolveGuiScale(): Int = try {
            Minecraft.getInstance().window.guiScale.coerceIn(1, 4)
        } catch (_: Throwable) {
            2
        }
    }
}
