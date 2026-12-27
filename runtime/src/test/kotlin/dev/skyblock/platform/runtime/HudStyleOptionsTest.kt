package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.UiThemeTokens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class HudStyleOptionsTest {

    private data class RecordedStyleCall(
        val anchorKey: String,
        val displayName: String,
        val baseWidth: Int,
        val baseHeight: Int,
        val useInterFont: Boolean,
        val surfaceMode: ResolvedHudSurfaceMode,
    )

    private class RecordingStyledHudContext(
        override val theme: UiThemeTokens,
    ) : HudRenderContext2D, HudStyledRenderContext {
        override val viewportWidth: Int = 960
        override val viewportHeight: Int = 540
        val began = mutableListOf<RecordedStyleCall>()
        var endedCount: Int = 0

        override fun beginHudWidgetStyle(
            anchorKey: String,
            displayName: String,
            baseWidth: Int,
            baseHeight: Int,
            useInterFont: Boolean,
            surfaceMode: ResolvedHudSurfaceMode,
        ) {
            began.add(RecordedStyleCall(anchorKey, displayName, baseWidth, baseHeight, useInterFont, surfaceMode))
        }

        override fun endHudWidgetStyle() {
            endedCount++
        }

        override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) {}
        override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {}
        override fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int) {}
        override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) {}
        override fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean) {}
        override fun textWidth(text: String): Int = text.length * 6
        override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) {}
        override fun drawTexture(textureId: String, x: Int, y: Int, width: Int, height: Int, u0: Float, v0: Float, u1: Float, v1: Float) {}
        override fun pushScissor(x: Int, y: Int, width: Int, height: Int) {}
        override fun popScissor() {}
        override fun pushMatrix() {}
        override fun popMatrix() {}
        override fun translate(dx: Float, dy: Float) {}
        override fun scale(sx: Float, sy: Float) {}
    }

    private fun sampleHudModule(throwInStats: Boolean = false): SkyblockModule = object : SkyblockModule {
        override val id: String = "style-test-mod"
        override val name: String = "Style Test Mod"
        override val version: String = "1.0.0"
        override fun features(): List<SkyblockFeature> = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "hud.stats",
                    canonical = false,
                    name = "Stats",
                    description = "Stats HUD",
                    category = FeatureCategory.ECONOMY_HUD,
                    hudAnchors = listOf("hud.stats.main"),
                )
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "hud.stats.main"
                        override val displayName = "Stats Bar"
                        override val defaultX = 16.0
                        override val defaultY = 12.0
                        override val baseWidth = 180
                        override val baseHeight = 28
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {
                            if (throwInStats) error("simulated hud crash")
                            ctx.drawText("14,200 HP", 8, 8, 0xFFFFFFFF.toInt())
                        }
                    })
                }
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.map",
                    canonical = true,
                    name = "Dungeon Map",
                    description = "Map HUD",
                    category = FeatureCategory.DUNGEONS,
                    hudAnchors = listOf("dungeon.map.main"),
                )
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "dungeon.map.main"
                        override val displayName = "Dungeon Map"
                        override val defaultX = 18.0
                        override val defaultY = 50.0
                        override val baseWidth = 164
                        override val baseHeight = 186
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {
                            ctx.fillRoundedRect(0, 0, baseWidth, baseHeight, 5, ctx.theme.hudSurfaceTint)
                        }
                    })
                }
            },
        )
    }

    @Test
    fun `map widget detector matches maps without false positives`() {
        assertTrue(HudStyleResolver.isMapHudWidget("dungeon.map.main", "Dungeon Map"))
        assertTrue(HudStyleResolver.isMapHudWidget("hub_map", "Hub Overlay"))
        assertTrue(HudStyleResolver.isMapHudWidget("custom.overlay", "Minimap"))
        assertFalse(HudStyleResolver.isMapHudWidget("hud.stats_bar.main", "Stats Bar"))
        assertFalse(HudStyleResolver.isMapHudWidget("hud.keymap", "Keymap Viewer"))
        assertFalse(HudStyleResolver.isMapHudWidget("hud.bitmap", "Bitmap Font"))
    }

    @Test
    fun `per-HUD font and surface overrides work independently from global options and persist`(@TempDir dir: Path) {
        val rt1 = PlatformRuntime(dir)
        assertTrue(rt1.globalUseRaijinHudFont)
        assertFalse(rt1.globalInvisibleHudBackgrounds)
        assertTrue(rt1.globalMapBorderOnInvisible)

        // Global Inter ON, override Stats to Pack Font
        rt1.setHudFontMode("hud.stats.main", HudFontMode.PACK)
        assertFalse(rt1.resolveHudUseInterFont("hud.stats.main"))
        assertTrue(rt1.resolveHudUseInterFont("dungeon.map.main"))

        // Global Inter OFF, override Map to Inter Font while Stats stays Pack
        rt1.globalUseRaijinHudFont = false
        rt1.setHudFontMode("dungeon.map.main", HudFontMode.INTER)
        assertTrue(rt1.resolveHudUseInterFont("dungeon.map.main"))
        assertFalse(rt1.resolveHudUseInterFont("hud.stats.main"))
        assertFalse(rt1.resolveHudUseInterFont("hud.other.main"))

        // Global Invisible HUD Backgrounds ON -> normal HUDs invisible, map gets border
        rt1.globalInvisibleHudBackgrounds = true
        assertEquals(ResolvedHudSurfaceMode.INVISIBLE, rt1.resolveHudSurfaceMode("hud.stats.main", "Stats Bar"))
        assertEquals(ResolvedHudSurfaceMode.BORDER, rt1.resolveHudSurfaceMode("dungeon.map.main", "Dungeon Map"))

        // Turning off global map border makes map invisible unless explicitly overridden
        rt1.globalMapBorderOnInvisible = false
        assertEquals(ResolvedHudSurfaceMode.INVISIBLE, rt1.resolveHudSurfaceMode("dungeon.map.main", "Dungeon Map"))
        rt1.setHudSurfaceMode("dungeon.map.main", HudSurfaceMode.BORDER)
        rt1.setHudSurfaceMode("hud.stats.main", HudSurfaceMode.CARD)
        assertEquals(ResolvedHudSurfaceMode.BORDER, rt1.resolveHudSurfaceMode("dungeon.map.main", "Dungeon Map"))
        assertEquals(ResolvedHudSurfaceMode.CARD, rt1.resolveHudSurfaceMode("hud.stats.main", "Stats Bar"))

        assertTrue(rt1.saveConfig())
        rt1.shutdown()

        val rt2 = PlatformRuntime(dir)
        assertFalse(rt2.globalUseRaijinHudFont)
        assertTrue(rt2.globalInvisibleHudBackgrounds)
        assertFalse(rt2.globalMapBorderOnInvisible)
        assertEquals(HudFontMode.INTER, rt2.hudFontMode("dungeon.map.main"))
        assertEquals(HudFontMode.PACK, rt2.hudFontMode("hud.stats.main"))
        assertEquals(HudSurfaceMode.BORDER, rt2.hudSurfaceMode("dungeon.map.main"))
        assertEquals(HudSurfaceMode.CARD, rt2.hudSurfaceMode("hud.stats.main"))
        rt2.shutdown()
    }

    @Test
    fun `renderHudWidgets scopes per-widget font and surface and cleans up even on crash`(@TempDir dir: Path) {
        val rt = PlatformRuntime(dir)
        rt.registerInMemoryModule(sampleHudModule(throwInStats = true), ModuleChannel.LOCAL_DEV)
        rt.enableFeature("style-test-mod", "hud.stats")
        rt.enableFeature("style-test-mod", "dungeon.map")

        rt.globalUseRaijinHudFont = true
        rt.globalInvisibleHudBackgrounds = true
        rt.globalMapBorderOnInvisible = true
        rt.setHudFontMode("hud.stats.main", HudFontMode.PACK)

        val ctx = RecordingStyledHudContext(rt.currentTokens())
        rt.renderHudWidgets(ctx, previewMode = true)

        assertEquals(2, ctx.began.size)
        assertEquals(2, ctx.endedCount, "endHudWidgetStyle must run even when a widget throws")
        val statsCall = ctx.began.first { it.anchorKey == "hud.stats.main" }
        assertFalse(statsCall.useInterFont)
        assertEquals(ResolvedHudSurfaceMode.INVISIBLE, statsCall.surfaceMode)

        val mapCall = ctx.began.first { it.anchorKey == "dungeon.map.main" }
        assertTrue(mapCall.useInterFont)
        assertEquals(ResolvedHudSurfaceMode.BORDER, mapCall.surfaceMode)
        rt.shutdown()
    }

    @Test
    fun `profile rename, duplicate, delete, and share code preserve per-HUD style overrides`(@TempDir dir: Path) {
        val rt = PlatformRuntime(dir)
        assertTrue(rt.createProfile("Dungeons", copyFromCurrent = false))
        rt.switchProfile("Dungeons")
        rt.setHudFontMode("dungeon.map.main", HudFontMode.PACK)
        rt.setHudSurfaceMode("dungeon.map.main", HudSurfaceMode.BORDER)

        // Rename preserves overrides
        assertTrue(rt.renameProfile("Dungeons", "M7Run"))
        assertEquals(HudFontMode.PACK, rt.hudFontMode("dungeon.map.main"))
        assertEquals(HudSurfaceMode.BORDER, rt.hudSurfaceMode("dungeon.map.main"))

        // Duplicate copies overrides
        assertTrue(rt.duplicateProfile("M7Run", "M7Copy"))
        rt.switchProfile("M7Copy")
        assertEquals(HudFontMode.PACK, rt.hudFontMode("dungeon.map.main"))
        assertEquals(HudSurfaceMode.BORDER, rt.hudSurfaceMode("dungeon.map.main"))

        // Share code export/import preserves overrides
        val shareCode = rt.exportProfileShareCode("M7Copy")!!
        val imported = rt.importProfileShareCode(shareCode, "ImportedRun")
        assertTrue(imported.isSuccess)
        rt.switchProfile("ImportedRun")
        assertEquals(HudFontMode.PACK, rt.hudFontMode("dungeon.map.main"))
        assertEquals(HudSurfaceMode.BORDER, rt.hudSurfaceMode("dungeon.map.main"))

        // Delete removes preferences cleanly
        assertTrue(rt.deleteProfile("M7Copy"))
        assertEquals(null, rt.getUiPreference("${PlatformRuntime.HUD_STYLE_PREFIX}M7Copy.dungeon.map.main.font"))
        rt.shutdown()
    }
}
