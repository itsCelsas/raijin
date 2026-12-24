package dev.skyblock.platform.fabric.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColorPickerAndPrimitivesTest {

    @Test
    fun `hsva and argb conversions round-trip accurately across primaries, grays, and alpha`() {
        val samples = listOf(
            0xFF5B9CF6.toInt(),
            0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),
            0xFF0000FF.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF000000.toInt(),
            0x80A371F7.toInt(),
            0x33F59E0B.toInt(),
        )
        for (argb in samples) {
            val hsva = ColorMath.argbToHsva(argb)
            val roundTrip = ColorMath.hsvaToArgb(hsva.hue, hsva.saturation, hsva.value, hsva.alpha)
            val origA = (argb ushr 24) and 0xFF
            val rtA = (roundTrip ushr 24) and 0xFF
            val origR = (argb shr 16) and 0xFF
            val rtR = (roundTrip shr 16) and 0xFF
            val origG = (argb shr 8) and 0xFF
            val rtG = (roundTrip shr 8) and 0xFF
            val origB = argb and 0xFF
            val rtB = roundTrip and 0xFF
            assertEquals(origA, rtA, "Alpha mismatch for 0x${Integer.toHexString(argb)}")
            assertTrue(kotlin.math.abs(origR - rtR) <= 2, "R mismatch for 0x${Integer.toHexString(argb)}: $origR vs $rtR")
            assertTrue(kotlin.math.abs(origG - rtG) <= 2, "G mismatch for 0x${Integer.toHexString(argb)}: $origG vs $rtG")
            assertTrue(kotlin.math.abs(origB - rtB) <= 2, "B mismatch for 0x${Integer.toHexString(argb)}: $origB vs $rtB")
        }
    }

    @Test
    fun `hex parser and formatter handle 6-digit, 8-digit, and 3-digit shorthand hex codes`() {
        assertEquals("#5B9CF6", ColorMath.formatHex(0xFF5B9CF6.toInt(), includeAlpha = false))
        assertEquals("#805B9CF6", ColorMath.formatHex(0x805B9CF6.toInt(), includeAlpha = true))

        assertEquals(0xFF5B9CF6.toInt(), ColorMath.parseHex("#5B9CF6", allowAlpha = false))
        assertEquals(0xFF5B9CF6.toInt(), ColorMath.parseHex("5b9cf6", allowAlpha = false))
        assertEquals(0x805B9CF6.toInt(), ColorMath.parseHex("#805B9CF6", allowAlpha = true))
        assertEquals(0xFFFF00AA.toInt(), ColorMath.parseHex("#F0A", allowAlpha = false))
        assertNull(ColorMath.parseHex("#ZZZZZZ", allowAlpha = false))
        assertNull(ColorMath.parseHex("", allowAlpha = false))
    }

    @Test
    fun `color picker popover clamps cleanly inside viewport and updates hsva from drag coordinates`() {
        val state = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.ThemeAccent,
            label = "Accent Color",
            initialArgb = 0xFF5B9CF6.toInt(),
            allowAlpha = true,
            anchorX = 920,
            anchorY = 480,
        )

        val layout = state.computeLayout(viewportWidth = 960, viewportHeight = 540, dockTopY = 500)
        assertTrue(layout.popoverRect.x >= 8 && layout.popoverRect.right <= 952, "Popover overflowed X: ${layout.popoverRect}")
        assertTrue(layout.popoverRect.y >= 8 && layout.popoverRect.bottom <= 496, "Popover overflowed Y: ${layout.popoverRect}")
        assertNotNull(layout.alphaBarRect)

        // Drag to top-right of SV box (full saturation & full brightness)
        state.applySvDrag(layout.svBoxRect.right.toDouble(), layout.svBoxRect.y.toDouble(), layout.svBoxRect)
        assertEquals(1.0f, state.saturation, 0.01f)
        assertEquals(1.0f, state.value, 0.01f)

        // Drag Hue to 0 (pure red)
        state.applyHueDrag(layout.hueBarRect.x.toDouble(), layout.hueBarRect)
        assertEquals(0.0f, state.hue, 0.01f)
        assertEquals(0xFFFF0000.toInt(), state.currentArgb())

        // Drag Alpha to midpoint (~128)
        state.applyAlphaDrag(layout.alphaBarRect!!.centerX.toDouble(), layout.alphaBarRect!!)
        val alpha = (state.currentArgb() ushr 24) and 0xFF
        assertTrue(alpha in 120..136, "Expected ~128 alpha, got $alpha")
    }
}
