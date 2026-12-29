package dev.skyblock.platform.fabric.ui

import dev.raijin.api.CanonicalCategory
import dev.raijin.api.ColorCodeOption
import dev.raijin.api.RaijinApi
import dev.raijin.api.SoundOption
import dev.raijin.api.UnifiedKeybindValue
import dev.raijin.api.UnifiedSetting
import dev.raijin.api.raijinMod
import dev.skyblock.platform.fabric.hub.AdapterReport
import dev.skyblock.platform.fabric.hub.AdapterStatus
import dev.skyblock.platform.fabric.hub.RaijinBuiltinMod
import dev.skyblock.platform.fabric.hub.RaijinHubConfigStore
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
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
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/**
 * End-to-end tests and high-DPI PNG visual snapshots for Raijin's Classic Dropdown-Panel ClickGUI:
 * - Multi-mod panel merging (`All`) vs single-mod native categories (`Odin`, `NoammAddons`, `Custom`)
 * - Draggable, collapsible panels with persistence and Reset Layout
 * - Inline feature settings dropdowns, nested DropdownGroup dynamic visibility, sliders, range sliders,
 *   selectors, color picker, color code grid, sound picker, list/map editors, and HUD jump
 * - Middle-click Keybind Capture Dialog + cross-mod keybind conflict detection
 * - Live search + `Ctrl+K` Command Palette + Theme Studio
 */
class UnifiedDropdownClickGuiTest {

    private class BufferedImageUiCanvas(
        logicalW: Int,
        logicalH: Int,
        override val pixelDensity: Int = 2,
    ) : UiCanvas {
        val image = BufferedImage(logicalW * pixelDensity, logicalH * pixelDensity, BufferedImage.TYPE_INT_ARGB)
        private val g: Graphics2D = image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            composite = AlphaComposite.SrcOver
            paint = java.awt.GradientPaint(
                0f, 0f, Color(0x1C, 0x1D, 0x22),
                0f, (logicalH * pixelDensity).toFloat(), Color(0x11, 0x12, 0x16),
            )
            fillRect(0, 0, logicalW * pixelDensity, logicalH * pixelDensity)
        }
        private val clipStack = mutableListOf<java.awt.Shape?>()

        override fun withPhysicalPixels(block: () -> Unit) = block()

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

        private fun awtFont(scale: Float, family: UiFontFamily): Font {
            val style = when (family) {
                UiFontFamily.BOLD, UiFontFamily.SEMIBOLD -> Font.BOLD
                else -> Font.PLAIN
            }
            val face = if (family == UiFontFamily.MONO) Font.MONOSPACED else Font.SANS_SERIF
            return Font(face, style, (9.5f * scale * pixelDensity).roundToInt().coerceAtLeast(8))
        }

        override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) =
            drawFontText(text, x, y, argb, scale, shadow, UiFontFamily.REGULAR)

        override fun drawFontText(
            text: String,
            x: Float,
            y: Float,
            argb: Int,
            scale: Float,
            shadow: Boolean,
            family: UiFontFamily,
        ) {
            if (text.isEmpty()) return
            g.font = awtFont(scale, family)
            val fm = g.fontMetrics
            val px = (x * pixelDensity).roundToInt()
            val py = (y * pixelDensity).roundToInt() + fm.ascent
            val a = (argb ushr 24) and 0xFF
            if (a == 0) return
            g.color = Color((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, a)
            g.drawString(text, px, py)
        }

        override fun measureText(text: String, scale: Float): Int = measureFontText(text, scale, UiFontFamily.REGULAR)

        override fun measureFontText(text: String, scale: Float, family: UiFontFamily): Int {
            g.font = awtFont(scale, family)
            return (g.fontMetrics.stringWidth(text).toFloat() / pixelDensity).roundToInt()
        }

        override fun lineHeight(scale: Float): Int {
            g.font = awtFont(scale, UiFontFamily.REGULAR)
            return (g.fontMetrics.height.toFloat() / pixelDensity).roundToInt().coerceAtLeast(6)
        }

        override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {
            clipStack.add(g.clip)
            g.clip(
                Rectangle2D.Double(
                    (x * pixelDensity).toDouble(),
                    (y * pixelDensity).toDouble(),
                    (w.coerceAtLeast(0) * pixelDensity).toDouble(),
                    (h.coerceAtLeast(0) * pixelDensity).toDouble(),
                )
            )
        }

        override fun popScissor() {
            g.clip = if (clipStack.isEmpty()) null else clipStack.removeAt(clipStack.lastIndex)
        }

        fun dispose() = g.dispose()
    }

    @AfterEach
    fun cleanup() {
        RaijinApi.clearAll()
        UiMotionEngine.clear()
    }

    private fun registerDemoMultiModSuite(configStore: RaijinHubConfigStore): DemoState {
        val state = DemoState()

        val odin = raijinMod("odin", "Odin", "0.4.2", accentRgb = 0x9D7CD8, badgeCode = "OD", handlesOwnKeybinds = true) {
            openHudEditor { state.odinHudOpened++ }
            onSave { state.odinSaved++ }
            category("Dungeon", CanonicalCategory.DUNGEONS) {
                feature("dungeon_map", "Dungeon Map", "Live dungeon minimap with room checkmarks") {
                    enabled({ state.odinMapEnabled }, { state.odinMapEnabled = it })
                    toggleKeybind({ state.odinMapKey }, { state.odinMapKey = it })
                    dropdownGroup("map_visuals", "Visuals", true, { state.odinGroupOpen }, { state.odinGroupOpen = it })
                    toggle("player_heads", "Player Heads", true, { state.odinPlayerHeads }, { state.odinPlayerHeads = it }, visible = { state.odinGroupOpen })
                    slider("map_scale", "Map Scale", 1.2, 0.5..3.0, 0.1, "x", { state.odinScale }, { state.odinScale = it }, visible = { state.odinGroupOpen })
                    selector("style", "Style", listOf("Legit", "Modern", "Clean"), 1, { state.odinStyle }, { state.odinStyle = it })
                    color("border_col", "Border Color", 0xFF8B5CF6.toInt(), { state.odinBorderColor }, { state.odinBorderColor = it })
                    setting(
                        UnifiedSetting.HudControl(
                            id = "map_hud",
                            name = "Map HUD",
                            isToggleable = true,
                            isHudEnabled = { state.odinHudEnabled },
                            setHudEnabled = { state.odinHudEnabled = it },
                            openHudEditor = { state.odinHudOpened++ },
                        )
                    )
                }
                feature("leap_menu", "Leap Menu", "Fast Spirit Leap overlay") {
                    enabled({ state.odinLeapEnabled }, { state.odinLeapEnabled = it })
                    toggle("announce", "Announce Leap", true, { true }, {})
                }
            }
            category("Render", CanonicalCategory.RENDER_VISUAL) {
                feature("waypoint_renderer", "Waypoints", "3D dungeon & SkyBlock waypoints") {
                    enabled({ true }, {})
                    textInput("prefix", "Label Prefix", "WP", { state.odinPrefix }, { state.odinPrefix = it })
                }
            }
            category("Nether", CanonicalCategory.NETHER_KUUDRA) {
                feature("kuudra_display", "Kuudra Display", "Supplies and DPS tracker") {
                    enabled({ true }, {})
                }
            }
        }

        val noamm = raijinMod("noammaddons", "NoammAddons", "1.3.8", accentRgb = 0x5DA9E9, badgeCode = "NA", handlesOwnKeybinds = true) {
            openHudEditor { state.noammHudOpened++ }
            onSave { state.noammSaved++ }
            category("Dungeon", CanonicalCategory.DUNGEONS) {
                feature("secret_waypoints", "Secret Waypoints", "Highlights unopened chests and bats") {
                    enabled({ state.noammSecretsEnabled }, { state.noammSecretsEnabled = it })
                    toggleKeybind({ state.noammSecretsKey }, { state.noammSecretsKey = it })
                    rangeSlider("delay_range", "Click Range", 25.0, 65.0, 0.0..150.0, 5.0, "ms", { state.noammRangeStart }, { state.noammRangeEnd }, { a, b -> state.noammRangeStart = a; state.noammRangeEnd = b }, isInteger = true, section = "Timing")
                    setting(
                        UnifiedSetting.ColorCode(
                            id = "prefix_code",
                            name = "Chat Color",
                            section = "Style",
                            options = ColorCodeOption.MINECRAFT_DEFAULTS,
                            defaultCodeChar = 'b',
                            getCodeChar = { state.noammColorCode },
                            setCodeChar = { state.noammColorCode = it },
                        )
                    )
                    setting(
                        UnifiedSetting.Sound(
                            id = "ping_sound",
                            name = "Alert Sound",
                            section = "Audio",
                            defaultSoundId = "minecraft:entity.experience_orb.pickup",
                            getSoundId = { state.noammSoundId },
                            setSoundId = { state.noammSoundId = it },
                            availableSounds = {
                                listOf(
                                    SoundOption("minecraft:entity.experience_orb.pickup", "XP Orb Pickup"),
                                    SoundOption("minecraft:block.note_block.pling", "Note Block Pling"),
                                )
                            },
                        )
                    )
                    setting(
                        UnifiedSetting.MultiCheckbox(
                            id = "types",
                            name = "Secret Types",
                            options = { listOf("Chests", "Essence", "Bats") },
                            isChecked = { state.noammChecks[it] == true },
                            setChecked = { k, v -> state.noammChecks[k] = v },
                        )
                    )
                }
            }
            category("Floor 7", CanonicalCategory.FLOOR7_BOSS) {
                feature("terminal_solver", "Terminal Solver", "Solves all F7 terminals cleanly") {
                    enabled({ true }, {})
                    toggle("hide_wrong", "Hide Wrong Panes", true, { true }, {})
                    slider("click_delay", "Delay", 80.0, 20.0..200.0, 10.0, "ms", { 80.0 }, {}, isInteger = true)
                }
            }
            category("Visual", CanonicalCategory.RENDER_VISUAL) {
                feature("esp_highlights", "Star Mob ESP", "Outlines starred dungeon mobs") {
                    enabled({ false }, {})
                }
            }
        }

        RaijinApi.registerMod(odin)
        RaijinApi.registerMod(noamm)
        RaijinApi.registerMod(
            RaijinBuiltinMod.create(
                configStore = configStore,
                onResetLayout = {},
                onOpenTheme = {},
                onOpenKeybinds = {},
            )
        )
        return state
    }

    private class DemoState {
        var odinMapEnabled = true
        var odinMapKey = UnifiedKeybindValue.keyboard(16) // M
        var odinGroupOpen = true
        var odinPlayerHeads = true
        var odinScale = 1.2
        var odinStyle = 1
        var odinBorderColor = 0xFF9D7CD8.toInt()
        var odinHudEnabled = true
        var odinLeapEnabled = false
        var odinPrefix = "WP"
        var odinHudOpened = 0
        var odinSaved = 0

        var noammSecretsEnabled = true
        var noammSecretsKey = UnifiedKeybindValue.keyboard(16) // Intentionally conflicts on M with Odin!
        var noammRangeStart = 25.0
        var noammRangeEnd = 65.0
        var noammColorCode = 'b'
        var noammSoundId = "minecraft:entity.experience_orb.pickup"
        val noammChecks = linkedMapOf("Chests" to true, "Essence" to true, "Bats" to false)
        var noammHudOpened = 0
        var noammSaved = 0
    }

    @Test
    fun `multi-mod dropdown panels merge in All view, switch cleanly to single mod, persist drag and collapse`(
        @TempDir tempDir: Path,
    ) {
        val cfgPath = tempDir.resolve("hub-config.json")
        val store = RaijinHubConfigStore(cfgPath)
        registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)

        // All Mods merged view combines Odin Dungeon + NoammAddons Dungeon into one Dungeons panel
        val allPanels = controller.buildPanelViewModels(960, 540)
        val dungeonsPanel = allPanels.firstOrNull { it.state.canonicalCategory == CanonicalCategory.DUNGEONS }
        assertNotNull(dungeonsPanel)
        assertTrue(dungeonsPanel!!.features.any { it.modId == "odin" })
        assertTrue(dungeonsPanel.features.any { it.modId == "noammaddons" })

        // Drag panel & collapse -> save -> reload fresh store & verify persisted!
        controller.beginPanelDrag(dungeonsPanel.state, dungeonsPanel.state.x + 10.0, dungeonsPanel.state.y + 8.0)
        controller.updateActiveDrag(250.0, 90.0, 960, 540)
        controller.endActiveDrag()
        controller.togglePanelCollapsed(dungeonsPanel.state)
        assertTrue(store.save())

        val reloadedStore = RaijinHubConfigStore(cfgPath)
        val reloadedCtrl = ClickGuiController(reloadedStore)
        val reloadedPanels = reloadedCtrl.buildPanelViewModels(960, 540)
        val reloadedDungeons = reloadedPanels.first { it.state.canonicalCategory == CanonicalCategory.DUNGEONS }
        assertEquals(240, reloadedDungeons.state.x)
        assertEquals(82, reloadedDungeons.state.y)
        assertTrue(reloadedDungeons.state.collapsed)

        // Reset Layout restores default uncollapsed layout
        reloadedCtrl.resetPanelLayout()
        val afterReset = reloadedCtrl.buildPanelViewModels(960, 540)
        assertFalse(afterReset.first { it.state.canonicalCategory == CanonicalCategory.DUNGEONS }.state.collapsed)

        // Switch mod filter to Odin only -> shows Odin native categories only
        controller.selectModFilter("odin")
        val odinPanels = controller.buildPanelViewModels(960, 540)
        assertTrue(odinPanels.all { vm -> vm.features.all { it.modId == "odin" } })
        assertTrue(odinPanels.any { it.state.title == "Dungeon" })

        store.shutdown()
        reloadedStore.shutdown()
    }

    @Test
    fun `cross-mod keybind conflict detection, capture dialog, and command palette work cleanly`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        val state = registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)

        // Both Odin Dungeon Map and NoammAddons Secret Waypoints are bound to Key M (16)
        assertEquals(2, controller.keybindConflictCount())

        // Rebind Odin Dungeon Map to Mouse 4 (-104) via Keybind Capture Dialog -> resolves conflict!
        val mapFeat = RaijinApi.findFeature("odin", "dungeon_map")!!
        controller.beginFeatureToggleKeybindCapture(mapFeat)
        assertNotNull(controller.keybindCaptureModal())
        assertTrue(controller.handleKeybindCaptureMouse(4))
        assertEquals(-104, state.odinMapKey.encodedCode)
        assertEquals(0, controller.keybindConflictCount())

        // Ctrl+K Command Palette finds features across all mods and expands them
        controller.openCommandPalette()
        controller.commandPaletteQuery = "terminal"
        val items = controller.commandPaletteItems()
        assertTrue(items.any { it.title == "Terminal Solver" && it.modBadge == "NA" })
        items.first { it.title == "Terminal Solver" }.onExecute()
        assertFalse(controller.commandPaletteOpen)
        assertTrue(controller.expandedFeatures.contains("noammaddons:terminal_solver"))
        store.shutdown()
    }

    @Test
    fun `renders high-DPI dropdown ClickGUI snapshots across multi-mod states with zero exceptions`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        registerDemoMultiModSuite(store)
        val reports = listOf(
            AdapterReport("odin", "Odin", AdapterStatus.LOADED, 4, 7),
            AdapterReport("noammaddons", "NoammAddons", AdapterStatus.LOADED, 3, 6),
        )
        val controller = ClickGuiController(store, RaijinApi) { reports }
        controller.reducedMotion = true
        val renderer = ClickGuiRenderer(controller)

        // Expand one Odin feature and one NoammAddons feature inline!
        controller.expandedFeatures.add("odin:dungeon_map")
        controller.expandedFeatures.add("noammaddons:secret_waypoints")

        val previewDirProp = System.getProperty("renderUiPreviews")
        val outDir = previewDirProp?.let { Path.of(it).also { p -> Files.createDirectories(p) } }

        fun capture(name: String, vw: Int, vh: Int, mx: Int = vw / 2, my: Int = vh / 2) {
            val canvas = BufferedImageUiCanvas(vw, vh, pixelDensity = 2)
            UiMotionEngine.beginFrame()
            renderer.render(canvas, vw, vh, mx, my)
            assertTrue(renderer.clickRegions.isNotEmpty(), "Expected interactive click regions for $name")
            if (outDir != null) {
                ImageIO.write(canvas.image, "png", outDir.resolve("$name.png").toFile())
            }
            canvas.dispose()
        }

        // 1. All Mods combined dropdown panels with inline expanded Odin & NoammAddons settings
        capture("01-all-mods-dropdown-panels", 960, 540, 200, 120)

        // 2. Single-mod view (Odin only)
        controller.selectModFilter("odin")
        capture("02-odin-filter-view", 960, 540)

        // 3. Keybind Capture Dialog over All Mods
        controller.selectModFilter(RaijinHubConfigStore.MOD_FILTER_ALL)
        controller.beginFeatureToggleKeybindCapture(RaijinApi.findFeature("odin", "dungeon_map")!!)
        capture("03-keybind-capture-dialog", 960, 540)
        controller.cancelKeybindCapture()

        // 4. Ctrl+K Command Palette
        controller.openCommandPalette()
        controller.commandPaletteQuery = "map"
        capture("04-command-palette", 960, 540)
        controller.closeCommandPalette()

        // 5. Unified Keybinds Modal
        controller.keybindsModalOpen = true
        capture("05-unified-keybinds-modal", 960, 540)
        controller.keybindsModalOpen = false

        // 6. Theme & Scale Studio Modal (with Adapter Diagnostics)
        controller.themeModalOpen = true
        capture("06-theme-studio-modal", 960, 540)
        controller.themeModalOpen = false

        // 7. Compact narrow viewport (480x270)
        capture("07-compact-480x270", 480, 270)
        store.shutdown()
    }

    @Test
    fun `client commands register raigin and short aliases rj and rai`() {
        val dispatcher = com.mojang.brigadier.CommandDispatcher<Any>()
        var opened = 0
        var binds = 0
        var settings = 0
        var lastMod: String? = null
        dev.skyblock.platform.fabric.RaijinBrand.registerClientCommands(
            dispatcher = dispatcher,
            literal = { com.mojang.brigadier.builder.LiteralArgumentBuilder.literal(it) },
            argument = { n, t -> com.mojang.brigadier.builder.RequiredArgumentBuilder.argument(n, t) },
            actions = dev.skyblock.platform.fabric.RaijinCommandActions(
                openClickGui = { opened++ },
                openModFilter = { lastMod = it },
                openKeybinds = { binds++ },
                openTheme = { settings++ },
            ),
        )
        val src = Any()
        dispatcher.execute("raijin", src)
        dispatcher.execute("rj", src)
        dispatcher.execute("rai", src)
        assertEquals(3, opened)

        dispatcher.execute("rj binds", src)
        assertEquals(1, binds)

        dispatcher.execute("rj settings", src)
        assertEquals(1, settings)

        dispatcher.execute("rj mod odin", src)
        assertEquals("odin", lastMod)
    }
}
