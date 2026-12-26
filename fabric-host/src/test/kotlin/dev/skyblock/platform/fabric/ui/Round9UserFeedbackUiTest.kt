package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.UiThemeTokens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Round9UserFeedbackUiTest {

    @Test
    fun `search sorts title matches ahead of description and category matches`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val mod = object : SkyblockModule {
            override val id = "search-order"
            override val name = "Search Order"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = "dungeon.terminals", canonical = false, name = "Terminal Solvers", description = "F7/M7 terminals", category = FeatureCategory.DUNGEONS)
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = "dungeon.starred", canonical = false, name = "Starred Mobs", description = "Highlights starred dungeon mobs", category = FeatureCategory.DUNGEONS)
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = "dungeon.profit", canonical = false, name = "Dungeon Chest Profit", description = "Reward chest profit", category = FeatureCategory.DUNGEONS)
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = "dungeon.map", canonical = true, name = "Dungeon Map", description = "Live map", category = FeatureCategory.DUNGEONS)
                },
            )
        }
        runtime.registerInMemoryModule(mod)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        gui.searchQuery = "dungeon"
        val names = gui.activeCatalogRows().map { it.displayName }
        assertEquals(listOf("Dungeon Chest Profit", "Dungeon Map", "Starred Mobs", "Terminal Solvers"), names)
        runtime.shutdown()
    }

    @Test
    fun `Scale 3 manual 1_0x normalizes to sleek size instead of oversized single-column layout`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        gui.setClickGuiScale(1.0)
        // At 1920x1080 GUI Scale 3 (raw 640x360), 1.0x must resolve to 2/3 so virtual width is 960 (2-column sleek layout)
        val (vw, vh) = gui.effectiveViewport(640, 360, mcGuiScale = 3)
        assertEquals(960, vw)
        assertEquals(540, vh)
        runtime.shutdown()
    }

    @Test
    fun `Stats Bar dynamically shrinks baseWidth when stats are disabled and Scoreboard hides mock lines outside preview`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        runtime.enableFeature("platform-core", "hud.stats_bar")
        runtime.enableFeature("platform-core", "hud.scoreboard_theme")

        val statsWidget = runtime.registeredHudWidgets().first { it.widget.anchorKey == "hud.stats_bar.main" }.widget
        assertEquals(236, statsWidget.baseWidth)
        runtime.getFeatureConfig("platform-core", "hud.stats_bar")!!.set("show_right", false)
        assertEquals(160, statsWidget.baseWidth)
        runtime.getFeatureConfig("platform-core", "hud.stats_bar")!!.set("show_mid", false)
        assertEquals(84, statsWidget.baseWidth)

        // Scoreboard must render nothing in live mode when scoreboard lines are empty, and render preview in previewMode
        val sbWidget = runtime.registeredHudWidgets().first { it.widget.anchorKey == "hud.scoreboard.main" }.widget
        var drawCalls = 0
        val spyCtx = object : HudRenderContext2D {
            override val viewportWidth = 960
            override val viewportHeight = 540
            override val theme: UiThemeTokens = runtime.currentTokens()
            override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) { drawCalls++ }
            override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) { drawCalls++ }
            override fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int) { drawCalls++ }
            override fun drawHorizontalGradientRect(x: Int, y: Int, width: Int, height: Int, leftArgb: Int, rightArgb: Int) { drawCalls++ }
            override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) { drawCalls++ }
            override fun drawCircle(centerX: Float, centerY: Float, radius: Float, argb: Int) { drawCalls++ }
            override fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, argb: Int, thickness: Float) { drawCalls++ }
            override fun drawAnnularSegment(centerX: Float, centerY: Float, innerRadius: Float, outerRadius: Float, startAngleRad: Double, endAngleRad: Double, argb: Int) { drawCalls++ }
            override fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean) { drawCalls++ }
            override fun textWidth(text: String): Int = text.length * 6
            override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) { drawCalls++ }
            override fun drawTexture(textureId: String, x: Int, y: Int, width: Int, height: Int, u0: Float, v0: Float, u1: Float, v1: Float) { drawCalls++ }
            override fun pushScissor(x: Int, y: Int, width: Int, height: Int) {}
            override fun popScissor() {}
            override fun pushMatrix() {}
            override fun popMatrix() {}
            override fun translate(dx: Float, dy: Float) {}
            override fun scale(sx: Float, sy: Float) {}
        }
        sbWidget.render(spyCtx, previewMode = false)
        assertEquals(0, drawCalls, "Scoreboard must not draw fake M7 lines when live outside SkyBlock")
        sbWidget.render(spyCtx, previewMode = true)
        assertTrue(drawCalls > 0, "Scoreboard must draw preview in HUD Editor previewMode")
        assertEquals(120, sbWidget.baseHeight, "Scoreboard height must tighten to 5 preview lines with zero dead space")
        runtime.shutdown()
    }

    @Test
    fun `Color Picker live hex typing ignores 3-char shorthand until commit`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val field = ColorField("tint", "Tint", 0xFF112233.toInt(), allowAlpha = false)
        val mod = object : SkyblockModule {
            override val id = "col-mod"
            override val name = "Col Mod"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = "col.f", canonical = false, name = "Col", description = "Test", category = FeatureCategory.GENERAL)
                    override fun configSchema() = ConfigSchema(listOf(field))
                }
            )
        }
        runtime.registerInMemoryModule(mod)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        gui.openColorPicker("col-mod", "col.f", field, 100, 100)
        val picker = gui.colorPickerPopover!!
        picker.hexFocused = true
        gui.backspaceColorPickerHex(deleteAll = true)
        // Typing 3 hex digits must NOT flash #FF0000 or mutate config mid-typing
        gui.appendColorPickerHexChar("F")
        gui.appendColorPickerHexChar("0")
        gui.appendColorPickerHexChar("0")
        assertEquals(0xFF112233.toInt(), runtime.getFeatureConfig("col-mod", "col.f")!!.getColor("tint"))
        assertFalse(gui.canUndoConfig(), "No spurious undo snapshot should be pushed on 3rd hex digit")
        // Finishing 6 digits applies cleanly
        gui.appendColorPickerHexChar("0")
        gui.appendColorPickerHexChar("AA")
        assertEquals(0xFFF000AA.toInt(), runtime.getFeatureConfig("col-mod", "col.f")!!.getColor("tint"))
        assertTrue(gui.canUndoConfig())
        runtime.shutdown()
    }
}
