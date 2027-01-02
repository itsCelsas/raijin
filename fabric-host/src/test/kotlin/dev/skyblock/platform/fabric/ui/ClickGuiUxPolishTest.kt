package dev.skyblock.platform.fabric.ui

import dev.raijin.api.CanonicalCategory
import dev.raijin.api.RaijinApi
import dev.raijin.api.SoundOption
import dev.raijin.api.UnifiedKeybindValue
import dev.raijin.api.UnifiedSetting
import dev.raijin.api.raijinMod
import dev.skyblock.platform.fabric.hub.RaijinHubConfigStore
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ClickGuiUxPolishTest {

    private class HeadlessMeasureCanvas : UiCanvas {
        override val pixelDensity: Int = 1
        val drawnTexts = mutableListOf<String>()
        override fun withPhysicalPixels(block: () -> Unit) = block()
        override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
        override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
        override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {
            drawnTexts.add(text)
        }
        override fun drawFontText(
            text: String,
            x: Float,
            y: Float,
            argb: Int,
            scale: Float,
            shadow: Boolean,
            family: UiFontFamily,
        ) {
            drawnTexts.add(text)
        }
        override fun measureText(text: String, scale: Float): Int = (text.length * 6 * scale).toInt().coerceAtLeast(1)
        override fun measureFontText(text: String, scale: Float, family: UiFontFamily): Int =
            (text.length * 6 * scale).toInt().coerceAtLeast(1)
        override fun lineHeight(scale: Float): Int = (10 * scale).toInt().coerceAtLeast(7)
        override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
        override fun popScissor() {}
    }

    @AfterEach
    fun cleanup() {
        RaijinApi.clearAll()
        UiMotionEngine.clear()
    }

    @Test
    fun `masonry auto-arrange places wrapped panels into shortest column without overlapping expanded panels`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        val mod = raijinMod("masonrymod", "MasonryMod", "1.0.0", accentRgb = 0x7AA2F7) {
            category("Dungeon", CanonicalCategory.DUNGEONS) {
                feature("map", "Dungeon Map") {
                    enabled({ true }, {})
                    toggle("t1", "Heads", true, { true }, {})
                    toggle("t2", "Names", true, { true }, {})
                    toggle("t3", "Score", true, { true }, {})
                    toggle("t4", "Checks", true, { true }, {})
                    slider("scale", "Map Scale", 1.2, 0.5..3.0, 0.1, "x", { 1.2 }, {})
                }
                feature("leap", "Leap Menu") { enabled({ false }, {}) }
            }
            category("Render", CanonicalCategory.RENDER_VISUAL) {
                feature("wp", "Waypoints") { enabled({ true }, {}) }
            }
            category("Nether", CanonicalCategory.NETHER_KUUDRA) {
                feature("kuudra", "Kuudra Display") { enabled({ true }, {}) }
            }
        }
        RaijinApi.registerMod(mod)

        val controller = ClickGuiController(store)
        controller.reducedMotion = true
        controller.expandedFeatures.add("masonrymod:map")

        // 480x270 fits 2 columns of 146px panels; Dungeon (expanded) is tall, Render is short.
        // Nether must stack under Render (col 1) and must NOT overlap Dungeon (col 0).
        val panels = controller.buildPanelViewModels(480, 270)
        val dungeon = panels.first { it.state.title == "Dungeon" }.state
        val render = panels.first { it.state.title == "Render" }.state
        val nether = panels.first { it.state.title == "Nether" }.state

        assertEquals(render.x, nether.x, "Wrapped third panel should align with the shorter second column")
        val renderBaseBottom = render.y + ClickGuiPanelRenderer.HEADER_H + ClickGuiPanelRenderer.FEATURE_ROW_H
        assertTrue(nether.y >= renderBaseBottom + 6, "Nether panel (${nether.y}) should sit cleanly below Render ($renderBaseBottom)")
        assertTrue(
            nether.x >= dungeon.x + dungeon.width || nether.x + nether.width <= dungeon.x,
            "Nether panel must not horizontally overlap Dungeon panel",
        )

        // Even if every column is stacked and Render grows very tall, Render must scroll cleanly above Nether
        val renderer = ClickGuiRenderer(controller)
        val canvas = HeadlessMeasureCanvas()
        renderer.render(canvas, 480, 270, 0, 0)
        assertTrue(nether.y >= render.y + ClickGuiPanelRenderer.HEADER_H + ClickGuiPanelRenderer.FEATURE_ROW_H)
        store.shutdown()
    }

    @Test
    fun `selector and sound popovers support keyboard up-down navigation and enter confirmation`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        var selectedIdx = 0
        val selector = UnifiedSetting.Selector(
            id = "mode",
            name = "Mode",
            options = listOf("Classic", "Modern", "Minimal"),
            defaultIndex = 0,
            getIndex = { selectedIdx },
            setIndex = { selectedIdx = it },
        )
        var selectedSound = "minecraft:s1"
        val sounds = listOf(
            SoundOption("minecraft:s1", "XP Orb"),
            SoundOption("minecraft:s2", "Note Pling"),
            SoundOption("minecraft:s3", "Anvil Land"),
        )
        var previewed = 0
        val soundSetting = UnifiedSetting.Sound(
            id = "alert",
            name = "Alert",
            defaultSoundId = "minecraft:s1",
            getSoundId = { selectedSound },
            setSoundId = { selectedSound = it },
            availableSounds = { sounds },
            playPreview = { previewed++ },
        )

        val controller = ClickGuiController(store)
        controller.selectorPopover = SelectorPopoverState(
            featureQualifiedId = "test:feat",
            setting = selector,
            anchorX = 100,
            anchorY = 80,
            width = 120,
        )

        // Move down twice (0 -> 1 -> 2), confirm with Enter
        assertTrue(controller.moveSelectorHighlight(1))
        assertTrue(controller.moveSelectorHighlight(1))
        assertTrue(controller.confirmHighlightedSelector())
        assertEquals(2, selectedIdx)
        assertNull(controller.selectorPopover)

        // Sound popover: filter to "Note" / "Anvil" via query, navigate and confirm
        controller.soundPopover = SoundPopoverState(
            featureQualifiedId = "test:feat",
            setting = soundSetting,
            anchorX = 100,
            anchorY = 80,
            width = 160,
        )
        assertTrue(controller.moveSoundHighlight(1))
        assertTrue(controller.confirmHighlightedSound())
        assertEquals("minecraft:s2", selectedSound)
        assertEquals(1, previewed)
        assertNull(controller.soundPopover)
        store.shutdown()
    }

    @Test
    fun `color picker layout includes live preview swatch and syncs hex caret on alpha drag and delete-forward`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        var colorArgb = 0xFF7AA2F7.toInt()
        val colorSetting = UnifiedSetting.Color(
            id = "col",
            name = "Color",
            allowAlpha = true,
            defaultArgb = 0xFF7AA2F7.toInt(),
            getArgb = { colorArgb },
            setArgb = { colorArgb = it },
        )
        val controller = ClickGuiController(store)
        controller.openColorPicker("test", "feat", colorSetting, 200, 120, 100)
        val picker = controller.colorPickerPopover!!

        val layout = picker.computeLayout(960, 540, 502, emptyList())
        assertTrue(layout.previewSwatchRect.w >= 14 && layout.previewSwatchRect.h >= 14)
        assertTrue(layout.previewSwatchRect.right <= layout.hexBoxRect.x)

        // Alpha drag keeps hexCaret synced to end of hexBuffer
        picker.hexCaret.caretIndex = 1
        picker.applyAlphaDrag(layout.alphaBarRect!!.x + layout.alphaBarRect.w * 0.5, layout.alphaBarRect)
        assertEquals(picker.hexBuffer.length, picker.hexCaret.caretIndex)

        // Delete-forward updates color live when buffer becomes valid 8-digit hex
        picker.hexFocused = true
        picker.hexBuffer = "#FF1122334"
        picker.hexCaret.caretIndex = 9
        controller.deleteForwardColorPickerHex()
        assertEquals("#FF112233", picker.hexBuffer)
        assertEquals(0xFF112233.toInt(), colorArgb)
        store.shutdown()
    }

    @Test
    fun `number slider formats values cleanly based on step precision`() {
        assertEquals("1.2x", ClickGuiSettingRenderer.formatSliderValue(1.2000001, step = 0.1, isInteger = false, unitSuffix = "x"))
        assertEquals("2.50", ClickGuiSettingRenderer.formatSliderValue(2.5, step = 0.05, isInteger = false, unitSuffix = ""))
        assertEquals("80ms", ClickGuiSettingRenderer.formatSliderValue(80.0, step = 10.0, isInteger = true, unitSuffix = "ms"))
        assertEquals("0.0s", ClickGuiSettingRenderer.formatSliderValue(-0.0001, step = 0.1, isInteger = false, unitSuffix = "s"))
    }

    @Test
    fun `panel hover works in empty dock gaps and ignores clicks only over actual dock pills`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        val mod = raijinMod("m1", "Odin", "1.0.0", accentRgb = 0x9D7CD8) {
            category("Dungeon", CanonicalCategory.DUNGEONS) {
                for (i in 1..25) {
                    feature("f$i", "Feature $i") { enabled({ false }, {}) }
                }
            }
        }
        RaijinApi.registerMod(mod)

        val controller = ClickGuiController(store)
        controller.reducedMotion = true
        val renderer = ClickGuiRenderer(controller)
        val canvas = HeadlessMeasureCanvas()

        // First render to discover actual pill rects
        renderer.render(canvas, 960, 540, 0, 0)
        val dockY = ClickGuiDockRenderer.computeDockRect(960, 540).y
        val pills = renderer.clickRegions
            .filter { it.layer == UiClickLayer.PANELS && it.rect.y == dockY && it.rect.h == 26 }
            .map { it.rect }
            .distinct()
            .sortedBy { it.x }
        assertEquals(3, pills.size)

        // Position a panel right behind the gap between pill 0 and pill 1, and hover in that gap
        controller.autoArrangePanels = false
        val panel = controller.buildPanelViewModels(960, 540).first().state
        panel.userPositioned = true
        val gapX = (pills[0].right + pills[1].x) / 2
        panel.x = gapX - 20
        panel.y = dockY - 80

        renderer.render(canvas, 960, 540, gapX, dockY - 20)
        assertFalse(controller.activeInputLayer() != UiClickLayer.PANELS)
        // Hovering directly over a dock pill must suppress panel hover; hovering above dock must allow it
        renderer.render(canvas, 960, 540, pills[0].centerX, pills[0].centerY)
        assertNull(renderer.lastHoveredPanelIdForTest())
        renderer.render(canvas, 960, 540, panel.x + 20, panel.y + 10)
        assertEquals(panel.panelId, renderer.lastHoveredPanelIdForTest())
        store.shutdown()
    }

    @Test
    fun `cycleModFilter cycles visible mods cleanly in both directions`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        RaijinApi.registerMod(raijinMod("odin", "Odin") { category("C") { feature("f1", "F1") {} } })
        RaijinApi.registerMod(raijinMod("noammaddons", "NoammAddons") { category("C") { feature("f2", "F2") {} } })
        RaijinApi.registerMod(raijinMod("celaddons", "CelAddons") { category("C") { feature("f3", "F3") {} } })

        val controller = ClickGuiController(store)
        assertEquals("odin", controller.resolvedModFilter())
        controller.cycleModFilter(1)
        assertEquals("noammaddons", controller.resolvedModFilter())
        controller.cycleModFilter(1)
        assertEquals("celaddons", controller.resolvedModFilter())
        controller.cycleModFilter(1)
        assertEquals("odin", controller.resolvedModFilter())
        controller.cycleModFilter(-1)
        assertEquals("celaddons", controller.resolvedModFilter())
        store.shutdown()
    }

    @Test
    fun `dock omits empty switcher pill when no mods are registered`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        val controller = ClickGuiController(store)
        controller.reducedMotion = true
        val renderer = ClickGuiRenderer(controller)
        val canvas = HeadlessMeasureCanvas()

        renderer.render(canvas, 960, 540, 0, 0)
        val dockY = ClickGuiDockRenderer.computeDockRect(960, 540).y
        val dockShells = renderer.clickRegions
            .filter { it.layer == UiClickLayer.PANELS && it.rect.y == dockY && it.rect.h == 26 }
            .map { it.rect }
            .distinct()
        assertEquals(2, dockShells.size, "Only search and action pills should render when 0 mods are registered")
        assertTrue(canvas.drawnTexts.any { it.contains("No mods registered") })
        store.shutdown()
    }
}
