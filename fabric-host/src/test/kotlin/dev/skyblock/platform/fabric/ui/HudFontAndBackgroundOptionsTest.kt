package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.fabric.adapter.HudSurfaceDrawPolicy
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.runtime.HudFontMode
import dev.skyblock.platform.runtime.HudSurfaceMode
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.runtime.ResolvedHudSurfaceMode
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class HudFontAndBackgroundOptionsTest {

    @Test
    fun `HudSurfaceDrawPolicy suppresses card fills and borders cleanly while preserving map rooms and bars`() {
        val tokens = GeneralUiTintConfig().toTokens()

        // Standard module hudSurfaceTint card fill is suppressed
        assertTrue(
            HudSurfaceDrawPolicy.isWidgetBackgroundFill(
                x = 0, y = 0, width = 164, height = 186,
                argb = tokens.hudSurfaceTint, theme = tokens,
                widgetBaseWidth = 164, widgetBaseHeight = 186,
            )
        )
        // Hardcoded dark full-widget card fill is suppressed
        assertTrue(
            HudSurfaceDrawPolicy.isWidgetBackgroundFill(
                x = 0, y = 0, width = 164, height = 186,
                argb = 0xAA0A0F18.toInt(), theme = tokens,
                widgetBaseWidth = 164, widgetBaseHeight = 186,
            )
        )
        // Colored dungeon map room inside map widget is NOT suppressed
        assertFalse(
            HudSurfaceDrawPolicy.isWidgetBackgroundFill(
                x = 14, y = 14, width = 22, height = 22,
                argb = 0xFF3FB950.toInt(), theme = tokens,
                widgetBaseWidth = 164, widgetBaseHeight = 186,
            )
        )
        // Darkened uncleared dungeon room (small) is NOT suppressed
        assertFalse(
            HudSurfaceDrawPolicy.isWidgetBackgroundFill(
                x = 40, y = 40, width = 22, height = 22,
                argb = 0xFF282D35.toInt(), theme = tokens,
                widgetBaseWidth = 164, widgetBaseHeight = 186,
            )
        )
        // Thin progress bar track is NOT suppressed
        assertFalse(
            HudSurfaceDrawPolicy.isWidgetBackgroundFill(
                x = 11, y = 22, width = 62, height = 2,
                argb = 0x24FFFFFF, theme = tokens,
                widgetBaseWidth = 220, widgetBaseHeight = 28,
            )
        )
        // Card outline detection
        assertTrue(
            HudSurfaceDrawPolicy.isWidgetBorderOutline(
                x = 0, y = 0, width = 164, height = 186,
                argb = tokens.panelBorder, theme = tokens,
                widgetBaseWidth = 164, widgetBaseHeight = 186,
            )
        )
        assertTrue(
            HudSurfaceDrawPolicy.isWidgetBorderOutline(
                x = 0, y = 0, width = 164, height = 186,
                argb = tokens.hudAccentOrNeutral, theme = tokens,
                widgetBaseWidth = 164, widgetBaseHeight = 186,
            )
        )
        assertFalse(
            HudSurfaceDrawPolicy.isWidgetBorderOutline(
                x = 14, y = 14, width = 22, height = 22,
                argb = 0xFFFF5555.toInt(), theme = tokens,
                widgetBaseWidth = 164, widgetBaseHeight = 186,
            )
        )
    }

    @Test
    fun `HUD Editor context menu cycles per-widget font and surface with undo redo and zero clipping`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val mod = object : SkyblockModule {
            override val id = "map-test-mod"
            override val name = "Map Test Mod"
            override val version = "1.0.0"
            override fun features() = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "dungeon.map",
                        canonical = true,
                        name = "Dungeon Map",
                        description = "Map",
                        category = FeatureCategory.DUNGEONS,
                        hudAnchors = listOf("dungeon.map.main"),
                    )
                    override fun onEnable(context: FeatureContext) {
                        context.registerHudWidget(object : HudWidget {
                            override val anchorKey = "dungeon.map.main"
                            override val displayName = "Dungeon Map"
                            override val defaultX = 20.0
                            override val defaultY = 20.0
                            override val baseWidth = 164
                            override val baseHeight = 186
                            override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                        })
                    }
                }
            )
        }
        runtime.registerInMemoryModule(mod, ModuleChannel.LOCAL_DEV)
        runtime.enableFeature("map-test-mod", "dungeon.map")

        val hud = HudEditorController(runtime)
        val menu = hud.openContextMenuAt(80.0, 80.0, 640, 360)
        assertNotNull(menu)
        val layout = hud.computeContextMenuLayout(menu!!, 640, 360)
        val bar = hud.computeBottomBarLayout(640, 360)
        assertTrue(layout.menuRect.bottom <= bar.barRect.y, "Context menu must fit above bottom bar at 640x360")
        assertTrue(layout.fontRowRect.w > 0 && layout.surfaceRowRect.w > 0)

        // Cycle Font: Global -> Inter -> Pack -> Global
        assertEquals(HudFontMode.GLOBAL, runtime.hudFontMode("dungeon.map.main"))
        hud.cycleWidgetFontMode("dungeon.map.main")
        assertEquals(HudFontMode.INTER, runtime.hudFontMode("dungeon.map.main"))
        hud.cycleWidgetFontMode("dungeon.map.main")
        assertEquals(HudFontMode.PACK, runtime.hudFontMode("dungeon.map.main"))

        // Undo reverts Pack -> Inter
        assertTrue(hud.undo())
        assertEquals(HudFontMode.INTER, runtime.hudFontMode("dungeon.map.main"))
        assertTrue(hud.redo())
        assertEquals(HudFontMode.PACK, runtime.hudFontMode("dungeon.map.main"))

        // Cycle Surface: Global -> Card -> Border -> None -> Global
        assertEquals(HudSurfaceMode.GLOBAL, runtime.hudSurfaceMode("dungeon.map.main"))
        hud.cycleWidgetSurfaceMode("dungeon.map.main")
        assertEquals(HudSurfaceMode.CARD, runtime.hudSurfaceMode("dungeon.map.main"))
        hud.cycleWidgetSurfaceMode("dungeon.map.main")
        assertEquals(HudSurfaceMode.BORDER, runtime.hudSurfaceMode("dungeon.map.main"))
        hud.cycleWidgetSurfaceMode("dungeon.map.main")
        assertEquals(HudSurfaceMode.INVISIBLE, runtime.hudSurfaceMode("dungeon.map.main"))
        hud.cycleWidgetSurfaceMode("dungeon.map.main")
        assertEquals(HudSurfaceMode.GLOBAL, runtime.hudSurfaceMode("dungeon.map.main"))
        runtime.shutdown()
    }

    @Test
    fun `Theme Studio toggles global HUD font, invisible backgrounds, and map border cleanly`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("raijin-core", "hud.stats_bar")

        val gui = ClickGuiController(runtime, registry)
        assertTrue(gui.useRaijinHudFont)
        assertFalse(gui.invisibleHudBackgrounds)
        assertTrue(gui.mapBorderOnInvisible)

        gui.toggleRaijinHudFont()
        assertFalse(gui.useRaijinHudFont)
        assertFalse(runtime.globalUseRaijinHudFont)

        gui.toggleInvisibleHudBackgrounds()
        assertTrue(gui.invisibleHudBackgrounds)
        assertTrue(runtime.globalInvisibleHudBackgrounds)
        assertEquals(ResolvedHudSurfaceMode.INVISIBLE, runtime.resolveHudSurfaceMode("hud.stats_bar.main", "Stats Bar"))
        assertEquals(ResolvedHudSurfaceMode.BORDER, runtime.resolveHudSurfaceMode("dungeon.map.main", "Dungeon Map"))

        gui.toggleMapBorderOnInvisible()
        assertFalse(gui.mapBorderOnInvisible)
        assertFalse(runtime.globalMapBorderOnInvisible)
        assertEquals(ResolvedHudSurfaceMode.INVISIBLE, runtime.resolveHudSurfaceMode("dungeon.map.main", "Dungeon Map"))

        // Command palette exposes quick toggles
        gui.commandPaletteQuery = "invisible"
        val items = gui.commandPaletteItems(onOpenHudEditor = {}, devController = null)
        assertTrue(items.any { it.id == "act:hud_bg" }, "Expected Command Palette action for invisible HUD backgrounds")

        // Render Theme Studio and HUD Editor context menu onto spy canvas to verify labels and zero errors
        val drawnLabels = mutableListOf<String>()
        val spyCanvas = object : UiCanvas {
            override val pixelDensity: Int = 2
            override fun withPhysicalPixels(block: () -> Unit) = block()
            override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
            override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
            override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {
                drawnLabels.add(text)
            }
            override fun drawFontText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean, family: UiFontFamily) {
                drawnLabels.add(text)
            }
            override fun measureText(text: String, scale: Float): Int = (text.length * 6 * scale).toInt()
            override fun measureFontText(text: String, scale: Float, family: UiFontFamily): Int = (text.length * 6 * scale).toInt()
            override fun lineHeight(scale: Float): Int = (9 * scale).toInt().coerceAtLeast(6)
            override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
            override fun popScissor() {}
        }

        gui.themeViewOpen = true
        val modulesCtrl = ModulesOverlayController(runtime, registry)
        val modalCtrl = SecurityModalController("26.3")
        val clickRenderer = ClickGuiRenderer(gui, modulesCtrl, modalCtrl)
        // Render Theme Studio scrolled down so HUD Styling card is visible
        clickRenderer.render(spyCanvas, 960, 540, 200, 200)
        gui.themeScrollOffset = gui.themeMaxScroll
        clickRenderer.render(spyCanvas, 960, 540, 200, 200)
        assertTrue(drawnLabels.any { it.contains("HUD Styling") }, "Expected HUD Styling card in Theme Studio, saw: $drawnLabels")
        assertTrue(drawnLabels.any { it.contains("Invisible HUD Backgrounds") }, "Expected Invisible HUD Backgrounds toggle")
        assertTrue(drawnLabels.any { it.contains("Keep Map HUD Border") }, "Expected Keep Map HUD Border toggle")

        drawnLabels.clear()
        val hud = HudEditorController(runtime)
        val statsReg = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }
        val r = hud.widgetRect(statsReg, 960, 540)
        assertNotNull(hud.openContextMenuAt(r.centerX.toDouble(), r.centerY.toDouble(), 960, 540))
        val hudRenderer = HudEditorRenderer(runtime, hud)
        hudRenderer.render(spyCanvas, 960, 540, r.centerX, r.centerY)
        assertTrue(drawnLabels.any { it == "Font" }, "Expected Font row in HUD context menu")
        assertTrue(drawnLabels.any { it == "Background" }, "Expected Background row in HUD context menu")
        assertTrue(drawnLabels.any { it == "Global (Pack)" }, "Expected resolved Global (Pack) font badge, saw: $drawnLabels")
        assertTrue(drawnLabels.any { it == "Global (None)" }, "Expected resolved Global (None) surface badge, saw: $drawnLabels")

        runtime.shutdown()
    }
}
