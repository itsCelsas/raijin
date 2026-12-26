package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.math.roundToInt

class Round6UiAndInteractionTest {

    @Test
    fun `auto scale maintains exact 2x physical density and effectiveScale caps 1_15x inside 720p viewport`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val ctrl = ClickGuiController(runtime, ModuleRegistryIndex())

        // Auto scale at Scale 2, 3, and 4 produces exact 2.0 physical px per virtual px
        assertEquals(2.0, 2 * ctrl.resolvedScale(2), 1e-6)
        assertEquals(2.0, 3 * ctrl.resolvedScale(3), 1e-6)
        assertEquals(2.0, 4 * ctrl.resolvedScale(4), 1e-6)

        // Manual 1.15x on 720p Scale 3 (427x240) must cap effectiveScale so rendered height never exceeds 240
        ctrl.setClickGuiScale(1.15)
        val effScale = ctrl.effectiveScale(427, 240, 3)
        val (vw, vh) = ctrl.effectiveViewport(427, 240, 3)
        assertTrue((vw * effScale).roundToInt() <= 427, "Rendered width must not exceed window width")
        assertTrue((vh * effScale).roundToInt() <= 240, "Rendered height must not exceed window height")
        runtime.shutdown()
    }

    @Test
    fun `sidebar rail pins all 4 workspace buttons inside shell bounds at 720p 854x480 and 7-category layouts`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        // Populate all 7 FeatureCategory tabs
        val allCatsMod = object : SkyblockModule {
            override val id = "all-cats"
            override val name = "All Cats"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = FeatureCategory.entries.map { cat ->
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "feat_${cat.name.lowercase()}",
                        name = "${cat.name} Feature",
                        canonical = false,
                        category = cat,
                        description = "Test",
                    )
                }
            }
        }
        runtime.registerInMemoryModule(allCatsMod)

        val ctrl = ClickGuiController(runtime, ModuleRegistryIndex())
        val mods = ModulesOverlayController(runtime, ModuleRegistryIndex())
        val modal = SecurityModalController("26.3")
        val renderer = ClickGuiRenderer(
            controller = ctrl,
            modulesController = mods,
            modalController = modal,
            onOpenHudEditor = {},
            onInstallRelease = { _, _ -> },
        )

        val fakeCanvas = object : UiCanvas {
            override val pixelDensity: Int = 2
            override fun withPhysicalPixels(block: () -> Unit) = block()
            override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
            override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
            override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {}
            override fun measureText(text: String, scale: Float): Int = (text.length * 5.5f * scale).roundToInt()
            override fun lineHeight(scale: Float): Int = 8
            override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
            override fun popScissor() {}
        }

        for ((vw, vh) in listOf(427 to 240, 547 to 308, 640 to 360, 821 to 462, 960 to 540)) {
            val shell = renderer.computeShellRect(vw, vh)
            renderer.render(fakeCanvas, vw, vh, 0, 0)
            // Every registered click region in the rail must fit strictly inside shell.bottom!
            val railRegions = renderer.clickRegions.filter { it.rect.x >= shell.x && it.rect.right <= shell.x + 170 }
            assertTrue(railRegions.isNotEmpty())
            val maxBottom = railRegions.maxOf { it.rect.bottom }
            assertTrue(
                maxBottom <= shell.bottom,
                "Sidebar rail overflowed shell.bottom=${shell.bottom} (maxBottom=$maxBottom) at ${vw}x${vh}",
            )
        }
        runtime.shutdown()
    }

    @Test
    fun `right-click reset cancels inline slider text edit and redo of hide does not reselect hidden widget`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val sliderField = SliderField("scale", "Scale", min = 0.5, max = 2.0, step = 0.1, defaultValue = 1.0)
        val mod = object : SkyblockModule {
            override val id = "edit-mod"
            override val name = "Edit Mod"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "f1",
                        name = "F1",
                        canonical = false,
                        category = FeatureCategory.GENERAL,
                        description = "desc",
                    )
                    override fun configSchema() = ConfigSchema(listOf(sliderField))
                }
            )
        }
        runtime.registerInMemoryModule(mod)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        runtime.enableFeature("platform-core", "hud.stats_bar")

        val ctrl = ClickGuiController(runtime, ModuleRegistryIndex())
        runtime.getFeatureConfig("edit-mod", "f1")!!.set("scale", 1.8)
        ctrl.beginSliderNumericEdit("edit-mod", "f1", sliderField)
        ctrl.activeTextEdit!!.buffer = "1.9"
        ctrl.resetFeatureField("edit-mod", "f1", "scale")
        assertNull(ctrl.activeTextEdit, "resetFeatureField must cancel activeTextEdit for that field")
        assertEquals(1.0, runtime.getFeatureConfig("edit-mod", "f1")!!.getDouble("scale", 0.0), 0.001)

        // Typing in newProfileDraft clears stale newProfileError
        ctrl.beginNewProfileEdit()
        ctrl.newProfileError = "Name exists or is reserved"
        ctrl.appendTextEditChar("A")
        assertNull(ctrl.newProfileError, "Typing in new profile box must clear stale error")

        // Redo of hideWidget must not reselect hidden anchor
        val hud = HudEditorController(runtime)
        val statsKey = hud.widgets().first().widget.anchorKey
        hud.selectedAnchorKey = statsKey
        hud.hideWidget(statsKey)
        assertNull(hud.selectedAnchorKey)
        assertTrue(hud.undo())
        assertEquals(statsKey, hud.selectedAnchorKey)
        assertTrue(hud.redo())
        assertNull(hud.selectedAnchorKey, "Redo of hide must not leave selectedAnchorKey pointing at hidden widget")
        runtime.shutdown()
    }
}
