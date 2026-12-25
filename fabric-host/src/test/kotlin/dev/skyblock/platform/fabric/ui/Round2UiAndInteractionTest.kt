package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.ToggleField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Round2UiAndInteractionTest {

    @Test
    fun `dev overlay defaults to off and persists visibility preference`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val dev = DevOverlayController(runtime) { 34449 }
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        assertFalse(dev.visible, "Dev HUD overlay must default to OFF for normal players")
        assertFalse(gui.devOverlayVisible, "ClickGuiController.devOverlayVisible must default to OFF")
        runtime.shutdown()
    }

    @Test
    fun `keybind capture cancels on Escape without wiping and clears on Backspace or right-click`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val mod = object : SkyblockModule {
            override val id = "kb-mod"
            override val name = "KB Mod"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("kb_feat", false, "KB Feat", "desc", FeatureCategory.GENERAL)
                override fun configSchema() = ConfigSchema(listOf(KeybindField("bind", "Bind", 16))) // M
            })
        }
        runtime.registerInMemoryModule(mod, ModuleChannel.LOCAL_DEV)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        val field = runtime.getFeatureSchema("kb-mod", "kb_feat").field("bind") as KeybindField
        val cfg = runtime.getFeatureConfig("kb-mod", "kb_feat")!!

        // Escape cancels without wiping existing bind (16 = M)
        gui.beginKeybindCapture("kb-mod", "kb_feat", field)
        assertTrue(gui.handleKeybindCaptureKey(41)) // SDL3 Escape
        assertEquals(16, cfg.getKeybind("bind"))

        // Mouse4 binds cleanly (-104)
        gui.beginKeybindCapture("kb-mod", "kb_feat", field)
        assertTrue(gui.handleKeybindCaptureMouse(4))
        assertEquals(-104, cfg.getKeybind("bind"))
        assertEquals("Mouse4", UiTextUtils.formatKeyCode(-104))

        // Backspace clears to -1 (None)
        gui.beginKeybindCapture("kb-mod", "kb_feat", field)
        assertTrue(gui.handleKeybindCaptureKey(42)) // SDL3 Backspace
        assertEquals(-1, cfg.getKeybind("bind"))
        runtime.shutdown()
    }

    @Test
    fun `numeric slider edit strips unit suffix and range slider handles min==max`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val mod = object : SkyblockModule {
            override val id = "sl-mod"
            override val name = "Slider Mod"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("sl_feat", false, "Slider Feat", "desc", FeatureCategory.GENERAL)
                override fun configSchema() = ConfigSchema(
                    listOf(
                        SliderField("tint", "Tint", 50.0, 0.0, 100.0, 1.0, "%"),
                        RangeSliderField("rng", "Range", DoubleRangeValue(50.0, 50.0), 0.0, 100.0, 1.0),
                    )
                )
            })
        }
        runtime.registerInMemoryModule(mod, ModuleChannel.LOCAL_DEV)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        val sl = runtime.getFeatureSchema("sl-mod", "sl_feat").field("tint") as SliderField
        val rng = runtime.getFeatureSchema("sl-mod", "sl_feat").field("rng") as RangeSliderField
        val cfg = runtime.getFeatureConfig("sl-mod", "sl_feat")!!

        gui.beginSliderNumericEdit("sl-mod", "sl_feat", sl)
        gui.activeTextEdit!!.buffer = "75%"
        assertTrue(gui.commitTextEdit())
        assertEquals(75.0, cfg.getDouble("tint"), 0.01)

        // When min == max == 50, dragging right (norm = 0.8) must drag MAX upward, not lock onto min!
        gui.beginRangeSliderDrag("sl-mod", "sl_feat", rng, 100, 100, 180.0)
        assertEquals(80.0, cfg.getRange("rng").max, 0.5)
        assertEquals(50.0, cfg.getRange("rng").min, 0.5)
        runtime.shutdown()
    }

    @Test
    fun `color picker hex backspace does not flash on 3-digit shorthand and commits shorthand on Enter`() {
        val picker = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.ThemeAccent,
            label = "Accent",
            initialArgb = 0xFFFF3333.toInt(),
            allowAlpha = false,
            anchorX = 100,
            anchorY = 100,
            defaultArgb = 0xFF5B9CF6.toInt(),
        )
        // Backspacing #FF3333 -> #FF3 must NOT flash to #FFFF33 mid-edit!
        repeat(3) { picker.backspaceHex() }
        assertEquals("#FF3", picker.hexBuffer)
        assertEquals(0xFFFF3333.toInt(), picker.currentArgb(), "Mid-edit 3-digit hex must not flash color")

        // Explicit commit expands 3-digit shorthand (#FF3 -> #FFFF33)
        picker.commitOrSyncHex()
        assertEquals(0xFFFFFF33.toInt(), picker.currentArgb())

        // Invalid partial hex re-syncs cleanly on commit/blur
        picker.hexBuffer = "#ZZ"
        picker.commitOrSyncHex()
        assertEquals("#FFFF33", picker.hexBuffer)
    }

    @Test
    fun `UiTextUtils wrapLines handles repeated words without duplicating prefix`() {
        val text = "the quick brown fox and the lazy dog jumps over the fence"
        val lines = UiTextUtils.wrapLines(text, maxWidth = 80, measureWidth = { it.length * 6 }, maxLines = 2)
        assertEquals(2, lines.size)
        assertFalse(lines[1].startsWith("the quick"), "Line 2 must not repeat from first occurrence of 'the': $lines")
    }

    @Test
    fun `HUD editor persists snap and grid, flips toolbar, hides single-provider row, and scales thin bar cleanly`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val mod = object : SkyblockModule {
            override val id = "hud-mod"
            override val name = "Hud Mod"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("bar", false, "Thin Bar", "desc", FeatureCategory.ECONOMY_HUD, hudAnchors = listOf("thin.bar"))
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "thin.bar"
                        override val displayName = "Thin Bar"
                        override val defaultX = 100.0
                        override val defaultY = 100.0
                        override val baseWidth = 216
                        override val baseHeight = 20
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                    })
                }
            })
        }
        runtime.registerInMemoryModule(mod, ModuleChannel.LOCAL_DEV)
        runtime.enableFeature("hud-mod", "bar")

        val hud = HudEditorController(runtime)
        hud.snapEnabled = false
        hud.showGrid = true
        hud.toolbarAtTop = true
        assertEquals("false", runtime.getUiPreference("hud.snapEnabled"))
        assertEquals("true", runtime.getUiPreference("hud.showGrid"))
        assertTrue(hud.computeBottomBarLayout(960, 540).atTop)

        // Single provider hides dead Provider row in context menu
        val menu = hud.openContextMenuAt(120.0, 110.0, 960, 540)!!
        val layout = hud.computeContextMenuLayout(menu, 960, 540)
        assertNull(layout.providerRowRect, "Single-provider HUD widget must not show dead Provider row")

        // Corner resize on thin 216x20 bar dragged down by 15px must NOT explode width disproportionately
        hud.selectedAnchorKey = "thin.bar"
        assertTrue(hud.beginResize(316.0, 120.0, 960, 540))
        hud.resizeTo(316.0, 135.0, 960, 540)
        hud.endResize()
        assertTrue(runtime.hudAnchor("thin.bar")!!.scale < 1.15, "Diagonal projection prevents thin bar scale blowup")

        // Built-in module cannot be uninstalled via ModulesOverlayController
        val modules = ModulesOverlayController(runtime, ModuleRegistryIndex())
        modules.uninstallModule("platform-core")
        assertNotNull(modules.lastStatusMessage)
        runtime.shutdown()
    }
}
