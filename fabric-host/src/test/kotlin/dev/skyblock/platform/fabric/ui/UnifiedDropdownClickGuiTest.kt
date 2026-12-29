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
import dev.skyblock.platform.fabric.hub.AutoArrangeDragMode
import dev.skyblock.platform.fabric.hub.NoammAddonsModAdapter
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

        val noamm = raijinMod("noammaddons", "NoammAddons", "1.3.8", accentRgb = NoammAddonsModAdapter.NOAMM_ACCENT_RGB, badgeCode = "NA", handlesOwnKeybinds = true) {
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
    fun `single-mod switcher defaults to first mod, combines mods only for search, and persists drag and collapse`(
        @TempDir tempDir: Path,
    ) {
        val cfgPath = tempDir.resolve("hub-config.json")
        val store = RaijinHubConfigStore(cfgPath)
        registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)

        // Defaults cleanly to first visible mod (Odin), not a combined All view
        assertEquals("odin", controller.resolvedModFilter())
        val odinInitialPanels = controller.buildPanelViewModels(960, 540)
        assertTrue(odinInitialPanels.isNotEmpty())
        assertTrue(odinInitialPanels.all { vm -> vm.features.all { it.modId == "odin" } })
        val dungeonsPanel = odinInitialPanels.firstOrNull { it.state.canonicalCategory == CanonicalCategory.DUNGEONS }
        assertNotNull(dungeonsPanel)

        // Searching combines matching features across ALL installed mods (Odin + NoammAddons)
        controller.searchQuery = "dungeon"
        val searchPanels = controller.buildPanelViewModels(960, 540)
        val searchDungeons = searchPanels.firstOrNull { it.state.canonicalCategory == CanonicalCategory.DUNGEONS }
        assertNotNull(searchDungeons)
        assertTrue(searchDungeons!!.features.any { it.modId == "odin" })
        assertTrue(searchDungeons.features.any { it.modId == "noammaddons" })
        assertTrue(controller.isShowingMultipleMods())

        // Clearing search returns to the active single-mod view
        controller.searchQuery = ""
        assertFalse(controller.isShowingMultipleMods())

        // Drag panel & collapse -> save -> reload fresh store & verify persisted!
        val odinPanel = controller.buildPanelViewModels(960, 540).first { it.state.canonicalCategory == CanonicalCategory.DUNGEONS }
        controller.beginPanelDrag(odinPanel.state, odinPanel.state.x + 10.0, odinPanel.state.y + 8.0)
        controller.updateActiveDrag(250.0, 90.0, 960, 540)
        controller.endActiveDrag()
        controller.togglePanelCollapsed(odinPanel.state)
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

        // Switch mod filter to NoammAddons -> shows NoammAddons native categories only
        controller.selectModFilter("noammaddons")
        val noammPanels = controller.buildPanelViewModels(960, 540)
        assertTrue(noammPanels.all { vm -> vm.features.all { it.modId == "noammaddons" } })
        assertTrue(noammPanels.any { it.state.title == "Floor 7" })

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

        // 1. Default single-mod view (Odin) with inline expanded feature
        capture("01-odin-dropdown-panels", 960, 540, 200, 120)

        // 2. Single-mod view (NoammAddons pink accent) with inline expanded settings
        controller.selectModFilter("noammaddons")
        capture("02-noammaddons-pink-view", 960, 540)

        // 2b. Cross-mod combined search view
        controller.searchQuery = "dungeon"
        capture("02b-cross-mod-search", 960, 540)
        controller.searchQuery = ""
        controller.selectModFilter("odin")

        // 3. Keybind Capture Dialog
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

        // 6. Settings Modal (custom-only Accent + Scale Slider)
        controller.themeModalOpen = true
        capture("06-theme-studio-modal", 960, 540)

        // 6b. Color Picker with saved custom presets
        store.addColorPreset(0xFFF472B6.toInt())
        store.addColorPreset(0xFF9D7CD8.toInt())
        store.addColorPreset(0xFF22C55E.toInt())
        controller.openThemeAccentPicker(560, 160, flipLeftX = 320)
        capture("06b-color-picker-presets", 960, 540)
        controller.closeColorPicker()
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

    @Test
    fun `category panels and selector or sound popovers expand to viewport height without arbitrary caps`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub.json"))
        val manyOptions = (1..20).map { "Option $it" }
        val overflowOptions = (1..45).map { "Option $it" }
        val manySounds = (1..20).map { SoundOption("minecraft:sound.$it", "Sound $it") }
        val overflowSounds = (1..45).map { SoundOption("minecraft:sound.$it", "Sound $it") }
        var selectedIdx = 0
        var soundId = manySounds.first().id

        val mod = raijinMod("tallmod", "TallMod", "1.0.0", accentRgb = 0x5DA9E9, badgeCode = "TM") {
            category("Huge", CanonicalCategory.DUNGEONS) {
                for (i in 1..25) {
                    feature("feat_$i", "Feature $i") {
                        enabled({ i % 2 == 0 }, {})
                    }
                }
            }
        }
        RaijinApi.registerMod(mod)

        val controller = ClickGuiController(store)
        controller.reducedMotion = true
        val renderer = ClickGuiRenderer(controller)

        // 1. Category panel with 25 features (475px) on 960x720 viewport (dockTop=682, available=636px)
        // must expand without a scrollbar instead of capping at 360px.
        val canvas720 = BufferedImageUiCanvas(960, 720, pixelDensity = 1)
        UiMotionEngine.beginFrame()
        renderer.render(canvas720, 960, 720, 0, 0)
        val panel720 = controller.buildPanelViewModels(960, 720).first()
        assertEquals(0, panel720.state.maxScroll, "25 features (475px) should fit inside 720p viewport without scrolling")
        canvas720.dispose()

        // Category panel with 25 features (475px) on 960x420 viewport (dockTop=382, available=336px)
        // should scroll ONLY by the genuine overflow above the dock margin.
        val canvas420 = BufferedImageUiCanvas(960, 420, pixelDensity = 1)
        UiMotionEngine.beginFrame()
        renderer.render(canvas420, 960, 420, 0, 0)
        val dock420 = ClickGuiDockRenderer.computeDockRect(960, 420)
        val panel420 = controller.buildPanelViewModels(960, 420).first()
        val expectedMaxBody420 = (dock420.y - 10) - (panel420.state.y + ClickGuiPanelRenderer.HEADER_H)
        assertEquals(25 * ClickGuiPanelRenderer.FEATURE_ROW_H - expectedMaxBody420, panel420.state.maxScroll)
        canvas420.dispose()

        // 2. Selector popover with 20 options (380px) on 960x540 (dockTop=502, available=488px)
        // must NOT cap at 160px or force a scrollbar.
        val selector20 = UnifiedSetting.Selector(
            id = "sel20",
            name = "Mode",
            options = manyOptions,
            defaultIndex = 0,
            getIndex = { selectedIdx },
            setIndex = { selectedIdx = it },
        )
        controller.selectorPopover = SelectorPopoverState("tallmod:feat_1", selector20, anchorX = 120, anchorY = 60, width = 120)
        val canvas540 = BufferedImageUiCanvas(960, 540, pixelDensity = 1)
        UiMotionEngine.beginFrame()
        renderer.render(canvas540, 960, 540, 0, 0)
        assertEquals(0, controller.selectorPopover!!.maxScroll, "20 selector options should fit without scrolling on 540p")
        val dock540 = ClickGuiDockRenderer.computeDockRect(960, 540)
        val selBox = renderer.clickRegions.first { it.layer == UiClickLayer.DROPDOWN_POPOVER }.rect
        assertTrue(selBox.y >= 8, "Selector popover top must stay within top screen margin")
        assertTrue(selBox.bottom <= dock540.y - 6, "Selector popover bottom must stay clear of dock")

        // Selector popover with 45 options (855px) genuinely overflows 540p -> scrolls and spans available height.
        val selector45 = UnifiedSetting.Selector(
            id = "sel45",
            name = "Mode",
            options = overflowOptions,
            defaultIndex = 0,
            getIndex = { selectedIdx },
            setIndex = { selectedIdx = it },
        )
        controller.selectorPopover = SelectorPopoverState("tallmod:feat_1", selector45, anchorX = 120, anchorY = 200, width = 120)
        UiMotionEngine.beginFrame()
        renderer.render(canvas540, 960, 540, 0, 0)
        val overflowSelBox = renderer.clickRegions.first { it.layer == UiClickLayer.DROPDOWN_POPOVER }.rect
        assertTrue(controller.selectorPopover!!.maxScroll > 0, "45 selector options should scroll when exceeding viewport")
        assertEquals(8, overflowSelBox.y)
        assertEquals(dock540.y - 6, overflowSelBox.bottom)

        // Selector popover near bottom flips cleanly above the trigger chip without covering it or the dock.
        val selector4 = UnifiedSetting.Selector(
            id = "sel4",
            name = "Mode",
            options = listOf("A", "B", "C", "D"),
            defaultIndex = 0,
            getIndex = { selectedIdx },
            setIndex = { selectedIdx = it },
        )
        controller.selectorPopover = SelectorPopoverState(
            featureQualifiedId = "tallmod:feat_1",
            setting = selector4,
            anchorX = 120,
            anchorY = 468,
            width = 120,
            anchorTopY = 450,
        )
        UiMotionEngine.beginFrame()
        renderer.render(canvas540, 960, 540, 0, 0)
        val flippedSelBox = renderer.clickRegions.first { it.layer == UiClickLayer.DROPDOWN_POPOVER }.rect
        assertEquals(0, controller.selectorPopover!!.maxScroll)
        assertTrue(flippedSelBox.y >= 8, "Flipped selector must stay below top margin")
        assertTrue(flippedSelBox.bottom <= 450, "Selector near bottom should flip above its trigger chip (bottom=${flippedSelBox.bottom})")
        controller.selectorPopover = null

        // 3. Sound popover with 20 sounds (380px + 34px chrome = 414px) fits on 540p without scrolling.
        val sound20 = UnifiedSetting.Sound(
            id = "snd20",
            name = "Alert",
            defaultSoundId = manySounds.first().id,
            getSoundId = { soundId },
            setSoundId = { soundId = it },
            availableSounds = { manySounds },
        )
        controller.soundPopover = SoundPopoverState("tallmod:feat_1", sound20, anchorX = 120, anchorY = 60, width = 160)
        UiMotionEngine.beginFrame()
        renderer.render(canvas540, 960, 540, 0, 0)
        assertEquals(0, controller.soundPopover!!.maxScroll, "20 sounds should fit on 540p without scrolling")

        // Sound popover with 45 sounds genuinely overflows 540p and fills available viewport height cleanly above dock.
        val sound45 = UnifiedSetting.Sound(
            id = "snd45",
            name = "Alert",
            defaultSoundId = overflowSounds.first().id,
            getSoundId = { soundId },
            setSoundId = { soundId = it },
            availableSounds = { overflowSounds },
        )
        controller.soundPopover = SoundPopoverState("tallmod:feat_1", sound45, anchorX = 120, anchorY = 180, width = 160)
        UiMotionEngine.beginFrame()
        renderer.render(canvas540, 960, 540, 0, 0)
        val soundBox = renderer.clickRegions.first { it.layer == UiClickLayer.SOUND_POPOVER }.rect
        assertTrue(controller.soundPopover!!.maxScroll > 0)
        assertEquals(8, soundBox.y)
        assertEquals(dock540.y - 6, soundBox.bottom)

        canvas540.dispose()
        store.shutdown()
    }

    @Test
    fun `instant animations snap all transitions immediately from both settings modal and builtin hub toggle and persist`(
        @TempDir tempDir: Path,
    ) {
        val cfgPath = tempDir.resolve("hub-instant.json")
        val store = RaijinHubConfigStore(cfgPath)
        registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)
        val renderer = ClickGuiRenderer(controller)
        val canvas = BufferedImageUiCanvas(960, 540, pixelDensity = 1)

        // Start with animations enabled and put a panel + feature + toggle mid-flight.
        controller.reducedMotion = false
        val t0 = 1_000_000_000L
        UiMotionEngine.beginFrame(t0)
        renderer.render(canvas, 960, 540, 0, 0)

        val panel = controller.buildPanelViewModels(960, 540).first { it.state.canonicalCategory == CanonicalCategory.DUNGEONS }
        val feat = RaijinApi.findFeature("odin", "dungeon_map")!!
        controller.togglePanelCollapsed(panel.state) // open -> collapsing
        controller.toggleFeatureExpanded(feat)       // collapsed -> expanding
        UiMotionEngine.animate("toggle:test", 0f, rate = 22f, initial = 0f)

        // Advance one 16ms frame: animations should be mid-flight (strictly between 0 and 1).
        UiMotionEngine.beginFrame(t0 + 16_000_000L)
        renderer.render(canvas, 960, 540, 0, 0)
        val midToggle = UiMotionEngine.animate("toggle:test", 1f, rate = 22f)
        assertTrue(midToggle > 0f && midToggle < 1f, "Expected smooth mid-flight transition when reducedMotion=false, got $midToggle")

        // Now enable "Instant Animations" via the built-in Raijin Hub panel toggle!
        val hubFeature = RaijinApi.findFeature("raijin", "clickgui_hub")!!
        val instantToggle = hubFeature.settings().filterIsInstance<UnifiedSetting.Toggle>().first { it.id == "reduced_motion" }
        instantToggle.set(true)

        assertTrue(controller.reducedMotion)
        assertTrue(UiMotionEngine.reducedMotion, "Toggling built-in Instant Animations must immediately sync UiMotionEngine")

        // Next frame must snap EVERY transition immediately with zero residual smoothing.
        UiMotionEngine.beginFrame(t0 + 32_000_000L)
        renderer.render(canvas, 960, 540, 0, 0)
        assertEquals(0f, UiMotionEngine.animate("panel:open:${panel.state.panelId}", 0f, rate = 20f))
        assertEquals(1f, UiMotionEngine.animate("feat:open:${feat.qualifiedId}", 1f, rate = 22f))
        assertEquals(1f, UiMotionEngine.animate("toggle:test", 1f, rate = 22f))
        // Immediately reversing a toggle must also snap to 0f on the very same frame.
        assertEquals(0f, UiMotionEngine.animate("toggle:test", 0f, rate = 22f))

        // Enabling reducedMotion must also flush stale off-screen keys so toggling animations back on starts cleanly.
        controller.reducedMotion = false
        UiMotionEngine.beginFrame(t0 + 36_000_000L)
        UiMotionEngine.animate("offscreen:panel", 0f, rate = 20f, initial = 0f)
        UiMotionEngine.beginFrame(t0 + 52_000_000L)
        val midOffscreen = UiMotionEngine.animate("offscreen:panel", 1f, rate = 20f)
        assertTrue(midOffscreen > 0f && midOffscreen < 1f)
        controller.reducedMotion = true
        controller.reducedMotion = false
        assertEquals(1f, UiMotionEngine.animate("offscreen:panel", 1f, rate = 20f, initial = 1f))
        controller.reducedMotion = true

        // Persist across session reload + fresh screen/renderer re-open.
        assertTrue(store.save())
        UiMotionEngine.clear()
        UiMotionEngine.reducedMotion = false

        val reloadedStore = RaijinHubConfigStore(cfgPath)
        val reloadedCtrl = ClickGuiController(reloadedStore)
        val reloadedRenderer = ClickGuiRenderer(reloadedCtrl)
        assertTrue(reloadedCtrl.reducedMotion, "Instant animations preference must persist across sessions")
        assertTrue(UiMotionEngine.reducedMotion, "Reloaded controller must restore UiMotionEngine.reducedMotion")

        // Even if UiMotionEngine.reducedMotion drifted, rendering a fresh ClickGuiRenderer re-syncs and snaps immediately.
        UiMotionEngine.reducedMotion = false
        UiMotionEngine.beginFrame(t0 + 48_000_000L)
        reloadedRenderer.render(canvas, 960, 540, 0, 0)
        assertTrue(UiMotionEngine.reducedMotion)
        assertEquals(1f, UiMotionEngine.animate("reopen:test", 1f, rate = 20f, initial = 0f))

        canvas.dispose()
        store.shutdown()
        reloadedStore.shutdown()
    }

    @Test
    fun `panel opacity slider only changes panel surface alpha and keeps background scrim constant`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub-opacity.json"))
        val tokens = store.currentTokens()

        val palLow = RaijinPalette.from(tokens, 0.50, 0.0)
        val palMid = RaijinPalette.from(tokens, 0.75, 0.0)
        val palHigh = RaijinPalette.from(tokens, 1.00, 0.0)

        // Full-screen background scrim must stay completely constant regardless of panelOpacity.
        assertEquals(palLow.scrimTop, palMid.scrimTop, "scrimTop must not vary with panelOpacity")
        assertEquals(palMid.scrimTop, palHigh.scrimTop, "scrimTop must not vary with panelOpacity")
        assertEquals(palLow.scrimBottom, palMid.scrimBottom, "scrimBottom must not vary with panelOpacity")
        assertEquals(palMid.scrimBottom, palHigh.scrimBottom, "scrimBottom must not vary with panelOpacity")

        // Panel/surface alpha MUST still respond to panelOpacity.
        val lowPanelA = (palLow.panelBg ushr 24) and 0xFF
        val midPanelA = (palMid.panelBg ushr 24) and 0xFF
        val highPanelA = (palHigh.panelBg ushr 24) and 0xFF
        assertTrue(lowPanelA < midPanelA && midPanelA < highPanelA, "panelBg alpha should scale with panelOpacity ($lowPanelA < $midPanelA < $highPanelA)")

        val lowDropA = (palLow.dropdownBodyBg ushr 24) and 0xFF
        val highDropA = (palHigh.dropdownBodyBg ushr 24) and 0xFF
        assertTrue(lowDropA < highDropA, "dropdownBodyBg alpha should scale with panelOpacity")

        // Also verify through ClickGuiRenderer.render that dragging the opacity slider leaves drawn scrim unchanged.
        registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)
        val renderer = ClickGuiRenderer(controller)
        val recordedScrims = mutableListOf<Pair<Int, Int>>()

        fun renderAndRecordScrim(): Pair<Int, Int> {
            val delegate = BufferedImageUiCanvas(960, 540, pixelDensity = 1)
            var captured: Pair<Int, Int>? = null
            val spy = object : UiCanvas by delegate {
                override fun fillGradient(x: Int, y: Int, w: Int, h: Int, topArgb: Int, bottomArgb: Int) {
                    if (x == 0 && y == 0 && w == 960 && h == 540 && captured == null) {
                        captured = topArgb to bottomArgb
                    }
                    delegate.fillGradient(x, y, w, h, topArgb, bottomArgb)
                }
            }
            UiMotionEngine.beginFrame()
            renderer.render(spy, 960, 540, 0, 0)
            delegate.dispose()
            return captured!!
        }

        controller.beginThemeOpacitySliderDrag(0, 100, 0.0) // 50%
        recordedScrims.add(renderAndRecordScrim())
        controller.updateActiveDrag(100.0, 0.0, 960, 540)   // 100%
        controller.endActiveDrag()
        recordedScrims.add(renderAndRecordScrim())

        assertEquals(recordedScrims[0], recordedScrims[1], "Dragging Panel Opacity slider must not darken/lighten screen scrim")
        store.shutdown()
    }

    @Test
    fun `crisp font manager computes exact 1-to-1 physical pixels and oversample at non-1x scales`() {
        // Verify all 5 bundled TTF resources exist on classpath
        for (fam in UiFontFamily.entries) {
            val stream = RaijinCrispFontManager::class.java.getResourceAsStream(RaijinCrispFontManager.fontResourcePath(fam))
            assertNotNull(stream, "Missing bundled font resource for $fam")
            stream?.close()
        }

        // Exact native physical pixels for non-1x effective scales (e.g. guiScale=2 * uiScale=0.75/0.90/1.15)
        assertEquals(12, RaijinCrispFontManager.computeTargetPhysicalPx(8.0f, 1.5f))
        assertEquals(14, RaijinCrispFontManager.computeTargetPhysicalPx(8.0f, 1.8f))
        assertEquals(16, RaijinCrispFontManager.computeTargetPhysicalPx(8.0f, 2.0f))
        assertEquals(18, RaijinCrispFontManager.computeTargetPhysicalPx(8.0f, 2.3f))
        assertEquals(27, RaijinCrispFontManager.computeTargetPhysicalPx(9.0f, 3.0f))

        // TrueType parameters yield exact integer physPx = round(adjustedPt * oversample)
        for (eff in listOf(0.75f, 0.90f, 1.15f, 1.50f, 1.80f, 2.00f, 2.30f, 2.75f, 3.00f)) {
            val (adjPt, oversample) = RaijinCrispFontManager.computeTrueTypeParams(8.0f, eff)
            assertEquals(eff, oversample, 0.006f)
            assertEquals(
                RaijinCrispFontManager.computeTargetPhysicalPx(8.0f, oversample),
                (adjPt * oversample).roundToInt(),
            )
        }
    }

    @Test
    fun `noammaddons uses pink accent and bottom dock renders 3 separate pill bars without All or Raijin tabs`(
        @TempDir tempDir: Path,
    ) {
        assertEquals(0xF472B6, NoammAddonsModAdapter.NOAMM_ACCENT_RGB)

        val store = RaijinHubConfigStore(tempDir.resolve("hub-dock.json"))
        registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)
        controller.reducedMotion = true
        val renderer = ClickGuiRenderer(controller)
        val canvas = BufferedImageUiCanvas(960, 540, pixelDensity = 1)
        val drawnLabels = mutableListOf<String>()
        val spy = object : UiCanvas by canvas {
            override fun drawFontText(
                text: String,
                x: Float,
                y: Float,
                argb: Int,
                scale: Float,
                shadow: Boolean,
                family: UiFontFamily,
            ) {
                drawnLabels.add(text)
                canvas.drawFontText(text, x, y, argb, scale, shadow, family)
            }
        }

        UiMotionEngine.beginFrame()
        renderer.render(spy, 960, 540, 0, 0)

        // Bottom dock must not show "All", "Raijin", or "Reset" buttons
        assertFalse(drawnLabels.contains("All"), "All tab should be removed from mod switcher")
        assertFalse(drawnLabels.contains("Raijin"), "Raijin tab should be removed from mod switcher")
        assertFalse(drawnLabels.contains("Reset"), "Reset button should be moved to Settings modal")
        // Must show mod switcher tabs and the 3 right-pill actions
        assertTrue(drawnLabels.contains("Odin"))
        assertTrue(drawnLabels.contains("NoammAddons"))
        assertTrue(drawnLabels.contains("HUD"))
        assertTrue(drawnLabels.contains("Settings"))
        assertTrue(drawnLabels.contains("Binds"))

        // Dock pill regions at bottom row (y >= 490) must form 3 separated pills with empty gaps between them
        val dockY = ClickGuiDockRenderer.computeDockRect(960, 540).y
        val dockShells = renderer.clickRegions
            .filter { it.layer == UiClickLayer.PANELS && it.rect.y == dockY && it.rect.h == 26 }
            .map { it.rect }
            .distinct()
            .sortedBy { it.x }
        assertEquals(3, dockShells.size, "Expected 3 separate bottom pill shells, got $dockShells")
        assertTrue(dockShells[1].x > dockShells[0].right, "Left and middle pills must be separated by a gap")
        assertTrue(dockShells[2].x > dockShells[1].right, "Middle and right pills must be separated by a gap")

        canvas.dispose()
        store.shutdown()
    }

    @Test
    fun `clickgui scale slider previews smoothly on drag, commits on release, and custom color presets persist across pickers`(
        @TempDir tempDir: Path,
    ) {
        val cfgPath = tempDir.resolve("hub-presets.json")
        val store = RaijinHubConfigStore(cfgPath)
        val state = registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)

        // Dragging scale slider updates preview without mutating live scale mid-drag, then commits on release
        assertTrue(controller.autoScale)
        controller.beginThemeScaleSliderDrag(trackX = 100, trackWidth = 200, mouseX = 150.0) // 25% of [0.50..1.50] = 0.75
        assertEquals(0.75, controller.pendingScalePreview!!, 0.001)
        assertTrue(controller.autoScale, "Scale should not jump mid-drag before mouse release")

        controller.updateActiveDrag(250.0, 0.0, 960, 540) // 75% of [0.50..1.50] = 1.25
        assertEquals(1.25, controller.pendingScalePreview!!, 0.001)
        controller.endActiveDrag()
        assertFalse(controller.autoScale)
        assertEquals(1.25, controller.clickGuiScale, 0.001)

        // Reset back to Auto
        controller.setAutoScale()
        assertTrue(controller.autoScale)

        // Save custom color presets from Theme Accent picker and verify they persist & apply in a mod feature Color picker
        controller.openThemeAccentPicker(300, 140)
        val picker1 = controller.colorPickerPopover!!
        picker1.setFromArgb(0xFFF472B6.toInt())
        controller.applyColorPickerArgb(picker1.currentArgb())
        controller.saveCurrentColorPreset()
        picker1.setFromArgb(0xFF38BDF8.toInt())
        controller.saveCurrentColorPreset()
        controller.closeColorPicker()

        assertEquals(listOf(0xFF38BDF8.toInt(), 0xFFF472B6.toInt()), store.savedColorPresets.toList())
        assertTrue(store.save())

        // Reload store from disk and open a feature's Color setting picker -> same saved presets available!
        val reloaded = RaijinHubConfigStore(cfgPath)
        assertEquals(listOf(0xFF38BDF8.toInt(), 0xFFF472B6.toInt()), reloaded.savedColorPresets.toList())

        val reloadedCtrl = ClickGuiController(reloaded)
        val borderSetting = RaijinApi.findFeature("odin", "dungeon_map")!!
            .settings().filterIsInstance<UnifiedSetting.Color>().first()
        reloadedCtrl.openColorPicker("odin", "dungeon_map", borderSetting, 300, 140, 120)
        val layout = reloadedCtrl.colorPickerPopover!!.computeLayout(960, 540, 502, reloaded.savedColorPresets)
        assertEquals(2, layout.savedPresetRects.size)

        // Apply saved preset and remove one preset
        reloadedCtrl.colorPickerPopover!!.setFromArgb(layout.savedPresetRects[1].second)
        reloadedCtrl.applyColorPickerArgb(reloadedCtrl.colorPickerPopover!!.currentArgb())
        assertEquals(0xFFF472B6.toInt(), state.odinBorderColor)

        reloadedCtrl.removeColorPreset(0xFF38BDF8.toInt())
        assertEquals(listOf(0xFFF472B6.toInt()), reloaded.savedColorPresets.toList())

        store.shutdown()
        reloaded.shutdown()
    }

    @Test
    fun `overlapping panels isolate clicks and hover tooltips to the topmost panel`(
        @TempDir tempDir: Path,
    ) {
        val store = RaijinHubConfigStore(tempDir.resolve("hub-overlap.json"))
        val state = registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)
        controller.reducedMotion = true
        val renderer = ClickGuiRenderer(controller)
        val canvas = BufferedImageUiCanvas(960, 540, pixelDensity = 1)

        // Move Render panel directly on top of Dungeon panel (with auto-arrange off so manual overlap sticks)
        val panels = controller.buildPanelViewModels(960, 540)
        controller.autoArrangePanels = false
        val dungeonPanel = panels.first { it.state.title == "Dungeon" }.state
        val renderPanel = panels.first { it.state.title == "Render" }.state
        renderPanel.userPositioned = true
        renderPanel.x = dungeonPanel.x
        renderPanel.y = dungeonPanel.y
        controller.bringPanelToFront(renderPanel)

        val beforeMapEnabled = state.odinMapEnabled
        val clickX = dungeonPanel.x + 20.0
        val clickY = dungeonPanel.y + ClickGuiPanelRenderer.HEADER_H + 8.0
        UiMotionEngine.beginFrame()
        renderer.render(canvas, 960, 540, clickX.roundToInt(), clickY.roundToInt())

        // Clicking on Render panel's row must NOT toggle Dungeon Map underneath it
        renderer.handleMouseClicked(clickX, clickY, UiInputMapping.LOGICAL_LEFT)
        assertEquals(beforeMapEnabled, state.odinMapEnabled, "Front panel must block clicks from reaching overlapped panel underneath")

        canvas.dispose()
        store.shutdown()
    }

    @Test
    fun `auto arrange toggle and drag behavior modes lock or disable auto arrange and persist`(
        @TempDir tempDir: Path,
    ) {
        val cfgPath = tempDir.resolve("hub-auto-arrange.json")
        val store = RaijinHubConfigStore(cfgPath)
        registerDemoMultiModSuite(store)
        val controller = ClickGuiController(store)

        // Default: Auto Arrange ON, Drag Mode = TURN_OFF_AUTO_ARRANGE
        assertTrue(controller.autoArrangePanels)
        assertEquals(AutoArrangeDragMode.TURN_OFF_AUTO_ARRANGE, controller.autoArrangeDragMode)

        // Mode 1: DISABLE_DRAGGING prevents dragging while Auto Arrange is ON
        controller.autoArrangeDragMode = AutoArrangeDragMode.DISABLE_DRAGGING
        val initialPanels = controller.buildPanelViewModels(960, 540)
        val dungeon = initialPanels.first { it.state.title == "Dungeon" }.state
        val origX = dungeon.x
        val origY = dungeon.y

        controller.beginPanelDrag(dungeon, dungeon.x + 10.0, dungeon.y + 8.0)
        assertEquals(null, controller.activeDrag, "Dragging must be disabled when Auto Arrange is ON with DISABLE_DRAGGING")
        controller.updateActiveDrag(400.0, 200.0, 960, 540)
        controller.endActiveDrag()
        assertEquals(origX, dungeon.x)
        assertEquals(origY, dungeon.y)
        assertTrue(controller.autoArrangePanels)

        // Mode 2: TURN_OFF_AUTO_ARRANGE allows dragging and automatically turns Auto Arrange OFF while keeping other panels in place
        controller.autoArrangeDragMode = AutoArrangeDragMode.TURN_OFF_AUTO_ARRANGE
        val renderPanel = initialPanels.first { it.state.title == "Render" }.state
        val renderOrigX = renderPanel.x
        val renderOrigY = renderPanel.y

        controller.beginPanelDrag(dungeon, dungeon.x + 10.0, dungeon.y + 8.0)
        assertFalse(controller.autoArrangePanels, "Dragging with TURN_OFF_AUTO_ARRANGE must turn Auto Arrange OFF")
        controller.updateActiveDrag(320.0, 140.0, 960, 540)
        controller.endActiveDrag()
        assertEquals(310, dungeon.x)
        assertEquals(132, dungeon.y)

        // With Auto Arrange OFF, resizing viewport does NOT re-arrange existing panels
        val afterResize = controller.buildPanelViewModels(1280, 720)
        val dungeonAfter = afterResize.first { it.state.title == "Dungeon" }.state
        val renderAfter = afterResize.first { it.state.title == "Render" }.state
        assertEquals(310, dungeonAfter.x)
        assertEquals(132, dungeonAfter.y)
        assertEquals(renderOrigX, renderAfter.x)
        assertEquals(renderOrigY, renderAfter.y)

        // Turning Auto Arrange back ON immediately auto-arranges all panels again
        controller.autoArrangePanels = true
        val reArranged = controller.buildPanelViewModels(960, 540)
        val dungeonReArranged = reArranged.first { it.state.title == "Dungeon" }.state
        assertEquals(origX, dungeonReArranged.x)
        assertEquals(origY, dungeonReArranged.y)

        // Persist settings across reload
        controller.autoArrangePanels = false
        controller.autoArrangeDragMode = AutoArrangeDragMode.DISABLE_DRAGGING
        assertTrue(store.save())

        val reloadedStore = RaijinHubConfigStore(cfgPath)
        assertFalse(reloadedStore.autoArrangePanels)
        assertEquals(AutoArrangeDragMode.DISABLE_DRAGGING, reloadedStore.autoArrangeDragMode)

        store.shutdown()
        reloadedStore.shutdown()
    }
}
