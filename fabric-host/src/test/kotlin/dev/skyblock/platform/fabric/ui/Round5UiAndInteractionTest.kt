package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.runtime.PlatformRuntime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Round5UiAndInteractionTest {

    @Test
    fun `hiding selected HUD widget clears selection and blocks ghost scale or nudge`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        runtime.enableFeature("platform-core", "hud.stats_bar")

        val hud = HudEditorController(runtime)
        val statsReg = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }
        val before = hud.anchorFor(statsReg, 960, 540)

        hud.selectedAnchorKey = statsReg.widget.anchorKey
        hud.hideWidget(statsReg.widget.anchorKey)
        assertNull(hud.selectedAnchorKey, "Hiding the selected widget must clear selectedAnchorKey")

        // Even if selectedAnchorKey were somehow pointed at a hidden widget, scroll & nudge must refuse to mutate it
        hud.selectedAnchorKey = statsReg.widget.anchorKey
        assertFalse(hud.scaleByScroll(10.0, 10.0, 1.0, 960, 540))
        assertFalse(hud.nudgeSelected(5, 5, 960, 540))
        val after = hud.anchorFor(statsReg, 960, 540)
        assertEquals(before.x, after.x, 0.01)
        assertEquals(before.scale, after.scale, 0.01)
        runtime.shutdown()
    }

    @Test
    fun `ColorPickerModel caps hex buffer at 6 digits without hash and 7 chars with hash`() {
        val picker = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.ThemeAccent,
            label = "Accent",
            initialArgb = 0xFF5B9CF6.toInt(),
            allowAlpha = false,
            anchorX = 10,
            anchorY = 10,
        )
        picker.hexBuffer = ""
        picker.appendHexChar("FF00AA9")
        assertEquals("FF00AA", picker.hexBuffer, "Without '#', 6-digit RGB hex must cap at 6 chars")

        picker.hexBuffer = "#"
        picker.appendHexChar("FF00AA9")
        assertEquals("#FF00AA", picker.hexBuffer, "With '#', 6-digit RGB hex must cap at 7 chars")
    }

    @Test
    fun `search highlight pill leaves horizontal clearance before trailing punctuation`() {
        val drawnTexts = mutableListOf<Pair<String, Float>>()
        var pillRight = 0f
        val fakeCanvas = object : UiCanvas {
            override val pixelDensity: Int = 1
            override fun withPhysicalPixels(block: () -> Unit) = block()
            override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
            override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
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
            ): Boolean {
                pillRight = x + w
                return true
            }
            override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {
                drawnTexts.add(text to x)
            }
            override fun measureText(text: String, scale: Float): Int = text.length * 6
            override fun measureStyledText(text: String, scale: Float, bold: Boolean): Int = text.length * (if (bold) 7 else 6)
            override fun lineHeight(scale: Float): Int = 9
            override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
            override fun popScissor() {}
        }

        UiDrawPrimitives.drawTextTruncatedHighlighted(
            canvas = fakeCanvas,
            text = "Interactive Grid, Map, and Wheel",
            query = "map",
            x = 10f,
            y = 10f,
            maxWidth = 300,
            argb = 0xFFCCCCCC.toInt(),
            highlightArgb = 0xFF5B9CF6.toInt(),
            scale = 1f,
            bold = false,
        )

        val commaEntry = drawnTexts.firstOrNull { it.first.startsWith(",") }
        assertTrue(commaEntry != null, "Trailing ', and Wheel' segment must be drawn")
        assertTrue(
            commaEntry!!.second >= pillRight,
            "Trailing comma x=${commaEntry.second} must sit strictly outside highlight pill right=$pillRight",
        )
    }
}
