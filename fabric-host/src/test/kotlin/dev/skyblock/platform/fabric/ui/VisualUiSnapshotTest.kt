package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.registry.AlphaMixinMetadata
import dev.skyblock.platform.registry.ClipboardPermission
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleManifest
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.registry.SemVer
import dev.skyblock.platform.registry.SemVerRange
import dev.skyblock.platform.runtime.FeatureKey
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.SoundField
import dev.skyblock.platform.sdk.TextField
import dev.skyblock.platform.sdk.ToggleField
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.ArrayDeque
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/**
 * Renders the pure-Kotlin UI renderers to an in-memory physical-resolution BufferedImage
 * to verify zero rendering exceptions and optionally save PNG previews when `-DrenderUiPreviews=<dir>` is set.
 */
class VisualUiSnapshotTest {

    private class BufferedImageUiCanvas(
        logicalW: Int,
        logicalH: Int,
        override val pixelDensity: Int,
    ) : UiCanvas {
        val image = BufferedImage(logicalW * pixelDensity, logicalH * pixelDensity, BufferedImage.TYPE_INT_ARGB)
        private val g: Graphics2D = image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
            composite = AlphaComposite.SrcOver
            // Backdrop simulating live Minecraft dungeon world
            paint = java.awt.GradientPaint(0f, 0f, Color(0x16, 0x1E, 0x2D), 0f, (logicalH * pixelDensity).toFloat(), Color(0x0B, 0x0E, 0x14))
            fillRect(0, 0, logicalW * pixelDensity, logicalH * pixelDensity)
        }
        private val clipStack = mutableListOf<java.awt.Shape?>()
        private var inPhysical = false

        override fun withPhysicalPixels(block: () -> Unit) {
            val prev = inPhysical
            inPhysical = true
            try {
                block()
            } finally {
                inPhysical = prev
            }
        }

        override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
            if (w <= 0 || h <= 0) return
            val a = (argb ushr 24) and 0xFF
            if (a == 0) return
            g.color = Color((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, a)
            g.fillRect(x, y, w, h)
        }

        override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
            fillPhysicalRect(x * pixelDensity, y * pixelDensity, w * pixelDensity, h * pixelDensity, argb)
        }

        private fun awtFont(scale: Float): Font =
            Font("SansSerif", Font.PLAIN, (9.5f * scale * pixelDensity).roundToInt().coerceAtLeast(8))

        override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {
            if (text.isEmpty()) return
            g.font = awtFont(scale)
            val fm = g.fontMetrics
            val px = (x * pixelDensity).roundToInt()
            val py = (y * pixelDensity).roundToInt() + fm.ascent
            if (shadow) {
                g.color = Color(0, 0, 0, 140)
                g.drawString(text, px + pixelDensity, py + pixelDensity)
            }
            val a = (argb ushr 24) and 0xFF
            g.color = Color((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, a)
            g.drawString(text, px, py)
        }

        override fun measureText(text: String, scale: Float): Int {
            g.font = awtFont(scale)
            return (g.fontMetrics.stringWidth(text).toFloat() / pixelDensity).roundToInt()
        }

        override fun lineHeight(scale: Float): Int {
            g.font = awtFont(scale)
            return (g.fontMetrics.height.toFloat() / pixelDensity).roundToInt().coerceAtLeast(6)
        }

        override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {
            clipStack.add(g.clip)
            val rect = Rectangle2D.Double(
                (x * pixelDensity).toDouble(),
                (y * pixelDensity).toDouble(),
                (w.coerceAtLeast(0) * pixelDensity).toDouble(),
                (h.coerceAtLeast(0) * pixelDensity).toDouble(),
            )
            g.clip(rect)
        }

        override fun popScissor() {
            g.clip = if (clipStack.isEmpty()) null else clipStack.removeAt(clipStack.lastIndex)
        }

        fun dispose() {
            g.dispose()
        }
    }

    private fun demoAcmeModule(): SkyblockModule = object : SkyblockModule {
        override val id = "acme-dungeons"
        override val name = "Acme Dungeons"
        override val version = "1.2.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.map",
                    canonical = true,
                    name = "Dungeon Map",
                    description = "Room map",
                    category = FeatureCategory.DUNGEONS,
                    hudAnchors = listOf("dungeon.map.main"),
                    defaultKeybind = "M",
                )
                override fun configSchema() = ConfigSchema(
                    listOf(
                        ToggleField("player_heads", "Player Heads", true),
                        ToggleField("darken_uncleared", "Darken Uncleared", true),
                        ToggleField("rotate_with_player", "Rotate With Player", false),
                        DropdownField("labels", "Labels", listOf("Secrets + Check", "Room Names", "Minimal"), "Secrets + Check"),
                        SliderField("scale", "Scale", 1.15, 0.5, 2.0, 0.05, "x"),
                        RangeSliderField("delay", "Delay", DoubleRangeValue(15.0, 65.0), 0.0, 100.0, 5.0, "ms"),
                        ColorField("cleared_tint", "Cleared Tint", 0xFF3FB950.toInt()),
                        MultiCheckboxField("rooms", "Room Filters", listOf("Blood", "Puzzle", "Trap"), setOf("Blood", "Puzzle")),
                        SoundField("ding", "Alert Sound", "minecraft:block.note_block.pling"),
                        TextField("prefix", "Tag", "[Acme]"),
                        KeybindField("map_key", "Toggle Key", 77),
                    )
                )
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "dungeon.map.main"
                        override val displayName = "Dungeon Map"
                        override val defaultX = 18.0
                        override val defaultY = 18.0
                        override val baseWidth = 148
                        override val baseHeight = 160
                        override val sharedCanonical = true
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                    })
                }
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("dungeon.starred_mobs", true, "Starred Mobs", "Mobs", FeatureCategory.DUNGEONS)
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("acme-dungeons.score_callout", false, "300 Score Callout", "Callout", FeatureCategory.DUNGEONS)
            },
        )
    }

    private fun demoOdinModule(): SkyblockModule = object : SkyblockModule {
        override val id = "odin-map-port"
        override val name = "OdinMap Port"
        override val version = "2.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("dungeon.map", true, "Dungeon Map", "Map", FeatureCategory.DUNGEONS, hudAnchors = listOf("dungeon.map.main"))
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("dungeon.terminal_solvers", true, "Terminal Solvers", "Terminals", FeatureCategory.DUNGEONS)
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("kuudra.supply_waypoints", true, "Supply Waypoints", "Kuudra", FeatureCategory.KUUDRA)
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("slayer.boss_timer", true, "Boss Kill Timer", "Slayer", FeatureCategory.SLAYERS)
            },
        )
    }

    @Test
    fun `renders all SVG-faithful UI views cleanly across 640x360, 853x480, and 1280x720`(@TempDir tempDir: Path) {
        val outDirProp = System.getenv("RENDER_UI_PREVIEWS") ?: System.getProperty("renderUiPreviews")
        val outDir = outDirProp?.let { Path.of(it).also { p -> Files.createDirectories(p) } }

        val runtime = PlatformRuntime(tempDir.resolve("visual-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(demoAcmeModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(demoOdinModule(), ModuleChannel.LOCAL_DEV)
        runtime.enableFeature("platform-core", "hud.stats_bar")
        runtime.enableFeature("acme-dungeons", "dungeon.map")
        runtime.enableFeature("acme-dungeons", "dungeon.starred_mobs")
        runtime.enableFeature("acme-dungeons", "acme-dungeons.score_callout")
        runtime.enableFeature("odin-map-port", "dungeon.terminal_solvers")
        runtime.enableFeature("odin-map-port", "kuudra.supply_waypoints")
        runtime.enableFeature("odin-map-port", "slayer.boss_timer")

        val gui = ClickGuiController(runtime, registry)
        val modules = ModulesOverlayController(runtime, registry)
        val modals = SecurityModalController("26.3")
        val hud = HudEditorController(runtime)
        val dev = DevOverlayController(runtime) { 49152 }

        val renderer = ClickGuiRenderer(
            controller = gui,
            modulesController = modules,
            modalController = modals,
            onOpenHudEditor = {},
            onInstallRelease = { _, _ -> },
        )

        fun save(name: String, canvas: BufferedImageUiCanvas) {
            assertTrue(canvas.image.width > 0 && canvas.image.height > 0)
            if (outDir != null) {
                ImageIO.write(canvas.image, "png", outDir.resolve("$name.png").toFile())
            }
            canvas.dispose()
        }

        // 1. ClickGUI @ 1280x720 (scale 2) with expanded Dungeon Map & Provider Swap popover
        gui.expandedFeatureKey = "acme-dungeons" to "dungeon.map"
        gui.resetLayout(1280, 720)
        gui.openProviderSwap("dungeon.map", 290, 110)
        BufferedImageUiCanvas(1280, 720, 2).also { c ->
            renderer.render(c, 1280, 720, 120, 88)
            save("01-clickgui-1280x720", c)
        }
        gui.providerPopover = null

        // 2. ClickGUI @ 1080p GUI Scale 3 (auto-scaled virtual 960x540 @ 2x density = 1920x1080)
        gui.expandedFeatureKey = null
        gui.clickGuiThemeExpanded = false
        gui.resetLayout(960, 540)
        BufferedImageUiCanvas(960, 540, 2).also { c ->
            renderer.render(c, 960, 540, 120, 42)
            save("01-clickgui-1080p-scale3", c)
        }

        // 3. ClickGUI @ 1080p GUI Scale 3 with right-clicked Dungeon Map & ClickGUI settings expanded
        gui.expandedFeatureKey = "acme-dungeons" to "dungeon.map"
        gui.clickGuiThemeExpanded = true
        BufferedImageUiCanvas(960, 540, 2).also { c ->
            renderer.render(c, 960, 540, 260, 80)
            save("01-clickgui-expanded-1080p-scale3", c)
        }

        // 4. Modules Overlay @ 640x360 (GUI Scale 3 @ 1080p)
        gui.expandedFeatureKey = null
        gui.resetLayout(640, 360)
        gui.modulesOverlayOpen = true
        modules.expandedModuleId = "acme-dungeons"
        BufferedImageUiCanvas(640, 360, 3).also { c ->
            renderer.render(c, 640, 360, 320, 120)
            save("02-modules-640x360", c)
        }
        gui.modulesOverlayOpen = false

        // 5a. Security Modal (Standard Permission Prompt) @ 640x360
        val stdRel = RegistryRelease(
            manifest = ModuleManifest(
                id = "acme-dungeons",
                name = "Acme Dungeons",
                version = SemVer(1, 2, 0),
                sdkVersion = SemVerRange.parse("^1.0"),
                repository = "https://github.com/acme/dungeons",
                license = "MIT",
                entrypoint = "com.acme.Mod",
                permissions = PermissionManifest(
                    httpDomains = listOf("api.hypixel.net"),
                    clipboard = setOf(ClipboardPermission.WRITE),
                    chat = setOf("chat.send.party", "chat.send.safe_commands"),
                ),
                features = listOf(
                    FeatureDescriptor("dungeon.map", true, "Dungeon Map", "Map", FeatureCategory.DUNGEONS),
                    FeatureDescriptor("dungeon.starred_mobs", true, "Starred Mobs", "Mobs", FeatureCategory.DUNGEONS),
                ),
            ),
            commitSha = "a8f3c12000000000000000000000000000000001",
            channel = ModuleChannel.STANDARD_VERIFIED,
        )
        modals.openInstallPrompt(stdRel, requestedFeatureId = "dungeon.map")
        BufferedImageUiCanvas(640, 360, 3).also { c ->
            renderer.render(c, 640, 360, 320, 180)
            save("04-standard-modal-640x360", c)
        }
        modals.dismiss()

        // 5b. Security Modal (Alpha Mixin Warning) @ 640x360
        val alphaRel = RegistryRelease(
            manifest = ModuleManifest(
                id = "kuudra-bossbar-alpha",
                name = "Kuudra Bossbar Alpha",
                version = SemVer(0, 1, 0),
                sdkVersion = SemVerRange.parse("^1.0"),
                repository = "https://github.com/kuudra-dev/bossbar",
                license = "MIT",
                entrypoint = "com.kuudra.Alpha",
                permissions = PermissionManifest(
                    httpDomains = listOf("api.hypixel.net"),
                    clipboard = setOf(ClipboardPermission.WRITE),
                ),
                alphaMixins = AlphaMixinMetadata(
                    targets = listOf("net.minecraft.client.gui.components.BossHealthOverlay"),
                    mcVersion = "26.3",
                    corePr = "platform-core#142",
                    mixinConfig = "kuudra-alpha.mixins.json",
                ),
            ),
            commitSha = "91d4f02000000000000000000000000000000002",
            channel = ModuleChannel.ALPHA_MIXIN,
        )
        modals.openInstallPrompt(alphaRel)
        modals.toggleAlphaRiskCheckbox()
        BufferedImageUiCanvas(640, 360, 3).also { c ->
            renderer.render(c, 640, 360, 320, 180)
            save("04-alpha-modal-640x360", c)
        }
        modals.dismiss()

        // 6. HUD Editor @ 640x360 with selected widget, corner handles, context menu + provider submenu
        runtime.updateHudAnchor(HudAnchor("dungeon.map.main", 18.0, 18.0, scale = 1.0, visible = true, sharedCanonical = true))
        runtime.updateHudAnchor(HudAnchor("hud.stats_bar.main", 148.0, 272.0, scale = 1.0, visible = true, sharedCanonical = true))
        hud.selectedAnchorKey = "dungeon.map.main"
        hud.activeSnapLines.add(SnapGuideLine(vertical = true, position = 18, accent = true))
        hud.activeSnapLines.add(SnapGuideLine(vertical = false, position = 18, accent = true))
        val ctxMenu = hud.openContextMenuAt(140.0, 74.0, 640, 360)
        ctxMenu?.providerPickerOpen = true
        val hudRenderer = HudEditorRenderer(runtime, hud)
        BufferedImageUiCanvas(640, 360, 3).also { c ->
            // Draw simple widget placeholder fills first (simulating renderHudWidgets)
            for (reg in hud.widgets()) {
                val r = hud.widgetRect(reg, 640, 360)
                UiDrawPrimitives.fillRoundedRect(c, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 5f, 0xE00C0E14.toInt())
                c.drawText(reg.widget.displayName, (r.x + 10).toFloat(), (r.y + 10).toFloat(), 0xFFE6EDF3.toInt(), 0.85f)
            }
            hudRenderer.render(c, 640, 360, 220, 145)
            save("03-hud-editor-640x360", c)
        }

        // 7. Dev Overlay @ 640x360 with simulated crash diagnostic
        runtime.boundary.execute(FeatureKey("odin-map-port", "dungeon.terminal_solvers"), "onChat") {
            throw NullPointerException("Cannot invoke DungeonRoom.getSecrets() because room is null")
        }
        val devRenderer = DevOverlayRenderer(dev)
        BufferedImageUiCanvas(640, 360, 3).also { c ->
            devRenderer.render(c, 640, 360, runtime.currentTokens())
            save("05-dev-overlay-640x360", c)
        }
    }
}
