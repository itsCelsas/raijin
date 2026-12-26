package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TextField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Round8UiAndErgonomicsTest {

    private fun testModule(): SkyblockModule = object : SkyblockModule {
        override val id = "r8-test-mod"
        override val name = "Round 8 Test Mod"
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.map",
                    canonical = true,
                    name = "Dungeon Map",
                    description = "Live Catacombs map with room indicators.",
                    category = FeatureCategory.DUNGEONS,
                    defaultKeybind = "M",
                    hudAnchors = listOf("hud.r8.map"),
                )
                override fun configSchema() = ConfigSchema(
                    listOf(
                        SliderField("range", "Scan Range", 24.0, 4.0, 64.0, 1.0, " blocks"),
                        DropdownField("style", "Map Style", listOf("Classic", "Modern", "Minimal"), "Classic"),
                        TextField("prefix", "Prefix", "MAP"),
                        ColorField("bg", "Background", 0xAA101624.toInt(), allowAlpha = true),
                        StringListField("whitelist", "Whitelist", (1..8).map { "Item $it" }),
                        KeybindField("legacy_action", "Protect Hovered Item Key (L=76)", 76),
                    )
                )
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "hud.r8.map"
                        override val displayName = "Dungeon Map"
                        override val defaultX = 20.0
                        override val defaultY = 20.0
                        override val baseWidth = 100
                        override val baseHeight = 100
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) = Unit
                    })
                }
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.secrets",
                    canonical = false,
                    name = "Secret Waypoints",
                    description = "Shows dungeon secret waypoints.",
                    category = FeatureCategory.DUNGEONS,
                    defaultKeybind = "K",
                )
            },
        )
    }

    @Test
    fun `Inspector undo covers dropdown, slider numeric custom suffix, text, string list, and skips no-op resets`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(testModule(), ModuleChannel.STANDARD_VERIFIED)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        val cfg = runtime.getFeatureConfig("r8-test-mod", "dungeon.map")!!

        // No-op reset on already-default field must NOT push an undo snapshot
        assertFalse(gui.canUndoConfig())
        gui.resetFeatureField("r8-test-mod", "dungeon.map", "style")
        assertFalse(gui.canUndoConfig(), "No-op reset on default field must not push empty undo entry")

        // Dropdown change -> undo restores "Classic"
        val styleField = runtime.getFeatureSchema("r8-test-mod", "dungeon.map").field("style") as DropdownField
        gui.openDropdownPopover("r8-test-mod", "dungeon.map", styleField, 100, 100, 120)
        gui.selectDropdownOption("Modern")
        assertEquals("Modern", cfg.getString("style", "Classic"))
        assertTrue(gui.canUndoConfig())
        assertTrue(gui.undoLastConfigChange())
        assertEquals("Classic", cfg.getString("style", "Classic"))

        // Numeric slider with custom suffix " blocks" parses cleanly and pushes undo
        val rangeField = runtime.getFeatureSchema("r8-test-mod", "dungeon.map").field("range") as SliderField
        gui.beginSliderNumericEdit("r8-test-mod", "dungeon.map", rangeField)
        gui.clearTextEditBuffer()
        gui.appendTextEditChar("48 blocks")
        // Note: appendTextEditChar filters numeric chars on slider; simulate direct buffer with suffix
        gui.activeTextEdit!!.buffer = "48 blocks"
        assertTrue(gui.commitTextEdit())
        assertEquals(48.0, cfg.getDouble("range", 24.0))
        assertTrue(gui.undoLastConfigChange())
        assertEquals(24.0, cfg.getDouble("range", 24.0))

        // StringList add/remove pushes undo
        val listField = runtime.getFeatureSchema("r8-test-mod", "dungeon.map").field("whitelist") as StringListField
        gui.removeStringListItem("r8-test-mod", "dungeon.map", listField, 7)
        assertEquals(7, cfg.getStringList("whitelist", emptyList()).size)
        assertTrue(gui.undoLastConfigChange())
        assertEquals(8, cfg.getStringList("whitelist", emptyList()).size)

        // Canonical keybind labels and default toggle keybind parity
        val entries = gui.allKeybindEntries()
        val legacyEntry = entries.firstOrNull { it.fieldKey == "legacy_action" }
        assertNotNull(legacyEntry)
        assertEquals("Protect Hovered Item Key", legacyEntry!!.bindLabel)
        assertEquals(15, legacyEntry.keyCode, "Legacy L=76 must render as SDL3 L=15")
        assertEquals(14, runtime.resolveFeatureToggleKeyCode("r8-test-mod", "dungeon.secrets"), "Default K must resolve to SDL3 14")
        runtime.shutdown()
    }

    @Test
    fun `HudEditor undo and redo preserve 9-point relative anchors`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(testModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("r8-test-mod", "dungeon.map")
        val hud = HudEditorController(runtime)

        hud.selectedAnchorKey = "hud.r8.map"
        assertTrue(hud.nudgeSelected(10, 0, 960, 540, nowMs = 1000L))
        val relAfterFirst = runtime.getUiPreference("hud.rel.Default.hud.r8.map")
        assertNotNull(relAfterFirst)

        assertTrue(hud.nudgeSelected(100, 200, 960, 540, nowMs = 5000L))
        val relAfterSecond = runtime.getUiPreference("hud.rel.Default.hud.r8.map")
        assertNotNull(relAfterSecond)

        assertTrue(hud.undo())
        assertEquals(relAfterFirst, runtime.getUiPreference("hud.rel.Default.hud.r8.map"), "Undo must restore prior relative anchor")

        assertTrue(hud.redo())
        assertEquals(relAfterSecond, runtime.getUiPreference("hud.rel.Default.hud.r8.map"), "Redo must restore redone relative anchor")
        runtime.shutdown()
    }

    @Test
    fun `UiCaretState handles cursor movement, insert, deleteForward, backspace, and selectAll`() {
        val caret = UiCaretState()
        var text = ""
        text = caret.insert(text, "dungeon")
        assertEquals("dungeon", text)
        assertEquals(7, caret.caretIndex)

        caret.move(text, -3)
        assertEquals(4, caret.caretIndex)
        text = caret.insert(text, "X")
        assertEquals("dungXeon", text)
        assertEquals(5, caret.caretIndex)

        text = caret.deleteForward(text)
        assertEquals("dungXon", text)

        caret.moveToEdge(text, end = false)
        assertEquals(0, caret.caretIndex)
        text = caret.deleteForward(text)
        assertEquals("ungXon", text)

        caret.armSelectAll(text)
        assertTrue(caret.selectAll)
        text = caret.insert(text, "map")
        assertEquals("map", text)
        assertFalse(caret.selectAll)
        assertEquals(3, caret.caretIndex)
    }
}
