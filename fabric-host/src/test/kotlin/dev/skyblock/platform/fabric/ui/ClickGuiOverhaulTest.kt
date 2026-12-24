package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.ToggleField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ClickGuiOverhaulTest {

    private fun heavyModule(): SkyblockModule = object : SkyblockModule {
        override val id = "noamm-like"
        override val name = "NoammAddons"
        override val version = "2.1.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "noamm.visual_qol",
                    canonical = false,
                    name = "Visual & General QoL",
                    description = "Etherwarp target highlight, Gyro circle, and Dark Mode.",
                    category = FeatureCategory.GENERAL,
                )
                override fun configSchema() = ConfigSchema(
                    listOf(
                        ToggleField("etherwarp_highlight", "Etherwarp Target Highlight", true, description = "Draws 3D box at Etherwarp landing block"),
                        ColorField("etherwarp_color", "Etherwarp Valid Color", 0x805B9CF6.toInt(), allowAlpha = true, description = "Color when teleport is valid"),
                        SliderField("gyro_radius", "Gyro Radius", 10.0, 2.0, 20.0, 0.5, "m", description = "Radius of Gyrokinetic Wand ring"),
                        DropdownField("render_style", "Render Style", listOf("Filled", "Outline", "Both"), "Both", description = "3D highlight mode"),
                    )
                )
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.chest_profit",
                    canonical = true,
                    name = "Dungeon Chest Profit",
                    description = "Croesus top-2 chest highlighting and reroll guard.",
                    category = FeatureCategory.DUNGEONS,
                )
                override fun configSchema() = ConfigSchema(
                    listOf(
                        ToggleField("croesus_highlight", "Croesus Highlight", true),
                        SliderField("min_profit", "Min Profit", 500.0, 0.0, 5000.0, 50.0, "k"),
                    )
                )
            },
        )
    }

    @Test
    fun `deep search matches descriptions and nested config fields and reports matching field keys`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("deep-search"))
        runtime.registerInMemoryModule(heavyModule(), ModuleChannel.LOCAL_DEV)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())

        // Search a config field label that is NOT in the feature name
        gui.searchQuery = "gyro"
        val generalRows = gui.rowsForCategory(FeatureCategory.GENERAL)
        assertEquals(1, generalRows.size)
        assertEquals("noamm.visual_qol", generalRows.first().featureId)
        assertEquals(0, gui.rowsForCategory(FeatureCategory.DUNGEONS).size)
        assertTrue("gyro_radius" in gui.matchingFieldKeys("noamm-like", "noamm.visual_qol"))
        assertEquals(1, gui.totalSearchMatchCount())

        // Search a word in feature description
        gui.searchQuery = "croesus"
        assertEquals(1, gui.rowsForCategory(FeatureCategory.DUNGEONS).size)
        assertEquals("dungeon.chest_profit", gui.rowsForCategory(FeatureCategory.DUNGEONS).first().featureId)

        // Jump to first match expands the matched feature
        assertTrue(gui.expandFirstSearchMatch())
        assertEquals("noamm-like" to "dungeon.chest_profit", gui.expandedFeatureKey)
    }

    @Test
    fun `color picker popover edits feature ColorField with HSV, alpha, and hex input`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("color-picker"))
        runtime.registerInMemoryModule(heavyModule(), ModuleChannel.LOCAL_DEV)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        val field = runtime.getFeatureSchema("noamm-like", "noamm.visual_qol").field("etherwarp_color") as ColorField

        gui.openColorPicker("noamm-like", "noamm.visual_qol", field, 220, 120)
        assertNotNull(gui.colorPickerPopover)
        assertEquals(UiClickLayer.COLOR_PICKER, gui.activeInputLayer(modalActive = false))

        // Type exact ARGB hex code
        gui.colorPickerPopover!!.hexFocused = true
        gui.colorPickerPopover!!.hexBuffer = ""
        for (ch in "#CCFF8800") {
            assertTrue(gui.appendColorPickerHexChar(ch.toString()))
        }
        val cfg = runtime.getFeatureConfig("noamm-like", "noamm.visual_qol")!!
        assertEquals(0xCCFF8800.toInt(), cfg.getColor("etherwarp_color"))

        // Reset color restores default
        gui.resetColorPickerToDefault()
        assertEquals(field.defaultValue, cfg.getColor("etherwarp_color"))
        gui.closeColorPicker()
        assertNull(gui.colorPickerPopover)
    }

    @Test
    fun `slider supports direct numeric text editing and reset-to-default`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("slider-edit"))
        runtime.registerInMemoryModule(heavyModule(), ModuleChannel.LOCAL_DEV)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        val field = runtime.getFeatureSchema("noamm-like", "noamm.visual_qol").field("gyro_radius") as SliderField
        val cfg = runtime.getFeatureConfig("noamm-like", "noamm.visual_qol")!!

        gui.beginSliderNumericEdit("noamm-like", "noamm.visual_qol", field)
        assertNotNull(gui.activeTextEdit)
        gui.activeTextEdit!!.buffer = "14.5"
        assertTrue(gui.commitTextEdit())
        assertEquals(14.5, cfg.getDouble("gyro_radius"), 0.001)

        // Out-of-bounds typed value is clamped to field bounds
        gui.beginSliderNumericEdit("noamm-like", "noamm.visual_qol", field)
        gui.activeTextEdit!!.buffer = "999"
        gui.commitTextEdit()
        assertEquals(20.0, cfg.getDouble("gyro_radius"), 0.001)

        // Reset restores default
        assertTrue(gui.resetFeatureField("noamm-like", "noamm.visual_qol", "gyro_radius"))
        assertEquals(10.0, cfg.getDouble("gyro_radius"), 0.001)
    }

    @Test
    fun `dropdown popover opens cleanly, blocks column layer, and selects option`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("dropdown-pop"))
        runtime.registerInMemoryModule(heavyModule(), ModuleChannel.LOCAL_DEV)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        val field = runtime.getFeatureSchema("noamm-like", "noamm.visual_qol").field("render_style") as DropdownField
        val cfg = runtime.getFeatureConfig("noamm-like", "noamm.visual_qol")!!

        gui.openDropdownPopover("noamm-like", "noamm.visual_qol", field, 200, 140, 140)
        assertNotNull(gui.dropdownPopover)
        assertEquals(UiClickLayer.DROPDOWN_POPOVER, gui.activeInputLayer(modalActive = false))

        gui.selectDropdownOption("Outline")
        assertNull(gui.dropdownPopover)
        assertEquals("Outline", cfg.getString("render_style"))
        assertFalse(gui.dropdownPopover != null)
    }
}
