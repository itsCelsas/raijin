package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleManifest
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.registry.SemVer
import dev.skyblock.platform.registry.SemVerRange
import dev.skyblock.platform.runtime.DiagnosticEntry
import dev.skyblock.platform.runtime.DiagnosticKind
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
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.SoundField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TextField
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

class ResponsiveUiAndInteractivityTest {

    private fun makeRichConfigModule(): SkyblockModule = object : SkyblockModule {
        override val id = "rich-config-mod"
        override val name = "Rich Config Mod"
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.map",
                    canonical = true,
                    name = "Dungeon Map",
                    description = "Rich config feature",
                    category = FeatureCategory.DUNGEONS,
                    hudAnchors = listOf("dungeon.map.main"),
                )

                override fun configSchema() = ConfigSchema(
                    listOf(
                        ToggleField("flag", "Toggle Flag", true),
                        DropdownField("mode", "Mode", listOf("Alpha", "Beta", "Gamma"), "Alpha"),
                        SliderField("scale", "Scale", 1.0, 0.5, 2.0, 0.1, "x"),
                        RangeSliderField("delay", "Delay", DoubleRangeValue(10.0, 50.0), 0.0, 100.0, 5.0, "ms"),
                        ColorField("accent", "Accent", 0xFF5B9CF6.toInt()),
                        MultiCheckboxField("filters", "Filters", listOf("Wither", "Blood", "Miniboss"), setOf("Wither")),
                        SoundField("alert_sound", "Alert Sound", "minecraft:entity.experience_orb.pickup"),
                        TextField("prefix", "Prefix", "[SB]", placeholder = "Enter prefix", maxLength = 12),
                        StringListField("whitelist", "Whitelist", listOf("Celsas", "Player2")),
                        KeybindField("toggle_key", "Toggle Key", 77), // 'M'
                    )
                )

                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "dungeon.map.main"
                        override val displayName = "Dungeon Map"
                        override val defaultX = 18.0
                        override val defaultY = 18.0
                        override val baseWidth = 160
                        override val baseHeight = 160
                        override val sharedCanonical = true
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                    })
                }
            }
        )
    }

    private fun makeSecondProvider(): SkyblockModule = object : SkyblockModule {
        override val id = "alt-dungeons"
        override val name = "Alt Dungeons"
        override val version = "2.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.map",
                    canonical = true,
                    name = "Dungeon Map",
                    description = "Alternate provider",
                    category = FeatureCategory.DUNGEONS,
                    hudAnchors = listOf("dungeon.map.main"),
                )
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "dungeon.map.main"
                        override val displayName = "Dungeon Map"
                        override val defaultX = 18.0
                        override val defaultY = 18.0
                        override val baseWidth = 160
                        override val baseHeight = 160
                        override val sharedCanonical = true
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                    })
                }
            }
        )
    }

    @Test
    fun `clickgui reflows cleanly into 640x360, 853x480, 960x540, and 1280x720 without off-screen columns or overlap`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("layout-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeRichConfigModule(), ModuleChannel.STANDARD_VERIFIED)
        val gui = ClickGuiController(runtime, registry)

        // Auto-scale snaps guiScale * resolvedScale to exact 2.0 (1:1 native-DPI font rendering at Scale 2, 3, and 4)
        assertEquals(960 to 540, gui.effectiveViewport(960, 540, mcGuiScale = 2))
        assertEquals(960 to 540, gui.effectiveViewport(640, 360, mcGuiScale = 3))
        assertEquals(960 to 540, gui.effectiveViewport(480, 270, mcGuiScale = 4))

        val viewports = listOf(
            640 to 360,
            853 to 480,
            960 to 540,
            1280 to 720,
        )

        for ((vw, vh) in viewports) {
            gui.resetLayout(vw, vh)
            val density = UiDensityProfile.forViewport(vw, vh)
            val dockRect = gui.computeDockBounds(vw, vh)
            assertTrue(dockRect.x >= 0 && dockRect.right <= vw, "Dock out of bounds at ${vw}x$vh: $dockRect")
            assertTrue(dockRect.bottom <= vh, "Dock overflows bottom at ${vw}x$vh: $dockRect")

            val rects = mutableListOf<Pair<FeatureCategory, UiRect>>()
            for (col in gui.visibleColumns()) {
                assertTrue(col.x >= 0, "${col.category} x<0 at ${vw}x$vh: $col")
                assertTrue(col.x + col.width <= vw, "${col.category} overflows right at ${vw}x$vh: $col")
                assertTrue(col.y >= 0, "${col.category} y<0 at ${vw}x$vh: $col")
                assertTrue(col.width >= 116, "${col.category} too narrow at ${vw}x$vh: ${col.width}")
                assertTrue(col.y + density.headerHeight <= dockRect.y, "${col.category} header collides with dock at ${vw}x$vh")
                val visualH = if (col.collapsed) density.headerHeight else col.maxHeight
                assertTrue(col.y + visualH <= dockRect.y, "${col.category} maxHeight collides with dock at ${vw}x$vh: y=${col.y} h=$visualH dockY=${dockRect.y}")
                rects.add(col.category to UiRect(col.x, col.y, col.width, visualH))
            }

            for (i in rects.indices) {
                for (j in i + 1 until rects.size) {
                    val (c1, r1) = rects[i]
                    val (c2, r2) = rects[j]
                    val intersects = r1.x < r2.right && r1.right > r2.x && r1.y < r2.bottom && r1.bottom > r2.y
                    assertFalse(intersects, "Columns $c1 ($r1) and $c2 ($r2) overlap at ${vw}x$vh")
                }
            }
        }
    }

    @Test
    fun `clickgui supports independent scale, scroll clamping, z-order raising, and overlay click blocking`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("zorder-test"))
        val registry = ModuleRegistryIndex()
        val gui = ClickGuiController(runtime, registry)

        // Independent ClickGUI scale
        gui.setClickGuiScale(0.85)
        assertEquals(0.85, gui.clickGuiScale, 0.001)
        val (evw, evh) = gui.effectiveViewport(640, 360)
        assertTrue(evw > 640 && evh > 360, "Scaling down increases virtual workspace: ${evw}x$evh")
        gui.setClickGuiScale(1.0)

        // Per-column scroll bounds clamping
        gui.updateColumnScrollBounds(FeatureCategory.DUNGEONS, contentHeight = 400, viewportBodyHeight = 140)
        val dungeons = gui.column(FeatureCategory.DUNGEONS)!!
        assertEquals(260, dungeons.maxScroll)
        assertTrue(gui.scrollColumn(FeatureCategory.DUNGEONS, -2.0)) // scroll down
        assertTrue(dungeons.scrollOffset in 1..260)
        gui.scrollColumn(FeatureCategory.DUNGEONS, -50.0)
        assertEquals(260, dungeons.scrollOffset)
        gui.scrollColumn(FeatureCategory.DUNGEONS, 50.0)
        assertEquals(0, dungeons.scrollOffset)

        // Z-order raising on click/drag
        assertNotEquals(FeatureCategory.DUNGEONS, gui.columns.last().category)
        gui.bringColumnToFront(FeatureCategory.DUNGEONS)
        assertEquals(FeatureCategory.DUNGEONS, gui.columns.last().category)

        // Overlay click blocking priority
        assertEquals(UiClickLayer.COLUMNS, gui.activeInputLayer(modalActive = false))
        gui.modulesOverlayOpen = true
        assertEquals(UiClickLayer.MODULES_OVERLAY, gui.activeInputLayer(modalActive = false))
        gui.openProviderSwap("dungeon.map", 100, 100)
        assertEquals(UiClickLayer.PROVIDER_POPOVER, gui.activeInputLayer(modalActive = false))
        assertEquals(UiClickLayer.SECURITY_MODAL, gui.activeInputLayer(modalActive = true))
    }

    @Test
    fun `active slider drag tracks exact slider instance without bleeding across rows or columns`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("slider-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(makeRichConfigModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("rich-config-mod", "dungeon.map")

        val gui = ClickGuiController(runtime, registry)
        val config = runtime.getFeatureConfig("rich-config-mod", "dungeon.map")!!

        // Start dragging the feature "scale" slider (min=0.5, max=2.0, step=0.1)
        gui.beginFeatureSliderDrag(
            moduleId = "rich-config-mod",
            featureId = "dungeon.map",
            field = SliderField("scale", "Scale", 1.0, 0.5, 2.0, 0.1, "x"),
            trackX = 20,
            trackWidth = 150,
            mouseX = 95.0,
        )
        assertEquals(1.3, config.getDouble("scale"), 0.051)

        // Drag far vertically/horizontally; theme sliders must stay untouched and feature slider tracks mouseX
        val initialOpacity = runtime.currentConfig().panelOpacity
        gui.updateActiveDrag(mouseX = 170.0, mouseY = 300.0, viewportWidth = 640, viewportHeight = 360)
        assertEquals(2.0, config.getDouble("scale"), 0.001)
        assertEquals(initialOpacity, runtime.currentConfig().panelOpacity, 0.001)
        gui.endActiveDrag()

        // Range slider dual-thumb dragging
        val rangeField = RangeSliderField("delay", "Delay", DoubleRangeValue(10.0, 50.0), 0.0, 100.0, 5.0, "ms")
        gui.beginRangeSliderDrag("rich-config-mod", "dungeon.map", rangeField, trackX = 100, trackWidth = 200, mouseX = 120.0)
        gui.updateActiveDrag(mouseX = 150.0, mouseY = 999.0, viewportWidth = 640, viewportHeight = 360) // 25% -> 25.0
        assertEquals(25.0, config.getRange("delay").min, 0.001)
        assertEquals(50.0, config.getRange("delay").max, 0.001)
        gui.endActiveDrag()

        // Drag max thumb
        gui.beginRangeSliderDrag("rich-config-mod", "dungeon.map", rangeField, trackX = 100, trackWidth = 200, mouseX = 210.0)
        gui.updateActiveDrag(mouseX = 260.0, mouseY = 10.0, viewportWidth = 640, viewportHeight = 360) // 80% -> 80.0
        assertEquals(25.0, config.getRange("delay").min, 0.001)
        assertEquals(80.0, config.getRange("delay").max, 0.001)
        gui.endActiveDrag()
    }

    @Test
    fun `interactive config fields support sound cycling, text editing, string lists, multi-checkbox, and keybind capture`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("fields-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(makeRichConfigModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("rich-config-mod", "dungeon.map")

        val gui = ClickGuiController(runtime, registry)
        val config = runtime.getFeatureConfig("rich-config-mod", "dungeon.map")!!

        // SoundField cycle
        val soundField = SoundField("alert_sound", "Alert Sound", "minecraft:entity.experience_orb.pickup")
        val nextSound = gui.cycleSoundField("rich-config-mod", "dungeon.map", soundField)
        assertNotEquals("minecraft:entity.experience_orb.pickup", nextSound)
        assertEquals(nextSound, config.getString("alert_sound"))

        // MultiCheckboxField individual toggle
        val multiField = MultiCheckboxField("filters", "Filters", listOf("Wither", "Blood", "Miniboss"), setOf("Wither"))
        gui.toggleMultiCheckboxOption("rich-config-mod", "dungeon.map", multiField, "Blood")
        assertEquals(setOf("Wither", "Blood"), config.getStringSet("filters"))
        gui.toggleMultiCheckboxOption("rich-config-mod", "dungeon.map", multiField, "Wither")
        assertEquals(setOf("Blood"), config.getStringSet("filters"))

        // TextField focus, type, backspace, maxLength, commit
        val textField = TextField("prefix", "Prefix", "[SB]", maxLength = 6)
        gui.beginTextFieldEdit("rich-config-mod", "dungeon.map", textField)
        assertNotNull(gui.activeTextEdit)
        gui.appendTextEditChar("!")
        gui.appendTextEditChar("!")
        gui.appendTextEditChar("!") // exceeds maxLength=6
        assertEquals("[SB]!!", gui.activeTextEdit!!.buffer)
        gui.backspaceTextEdit()
        gui.commitTextEdit()
        assertNull(gui.activeTextEdit)
        assertEquals("[SB]!", config.getString("prefix"))

        // StringListField add and remove
        val listField = StringListField("whitelist", "Whitelist", listOf("Celsas", "Player2"))
        gui.addStringListItem("rich-config-mod", "dungeon.map", listField, "NewFriend")
        assertEquals(listOf("Celsas", "Player2", "NewFriend"), config.getStringList("whitelist"))
        gui.removeStringListItem("rich-config-mod", "dungeon.map", listField, 1)
        assertEquals(listOf("Celsas", "NewFriend"), config.getStringList("whitelist"))

        // KeybindField capture and clear (Minecraft 26.3 SDL3 InputConstants scancodes)
        val kbField = KeybindField("toggle_key", "Toggle Key", 16) // SDL3 KEY_M = 16
        gui.beginKeybindCapture("rich-config-mod", "dungeon.map", kbField)
        assertTrue(gui.isCapturingKeybind("rich-config-mod", "dungeon.map", "toggle_key"))
        assertTrue(gui.handleKeybindCaptureKey(14)) // SDL3 KEY_K = 14
        assertFalse(gui.isCapturingKeybind("rich-config-mod", "dungeon.map", "toggle_key"))
        assertEquals(14, config.getKeybind("toggle_key"))
        assertEquals("K", UiTextUtils.formatKeyCode(14))
        assertEquals("RShift", UiTextUtils.formatKeyCode(229))
        assertEquals("F5", UiTextUtils.formatKeyCode(62))

        // SDL3 Escape (41) cancels without wiping; Backspace (42) / Delete (76) clear keybind to -1
        gui.beginKeybindCapture("rich-config-mod", "dungeon.map", kbField)
        assertTrue(gui.handleKeybindCaptureKey(41)) // SDL3 KEY_ESCAPE cancels cleanly
        assertEquals(14, config.getKeybind("toggle_key"))

        gui.beginKeybindCapture("rich-config-mod", "dungeon.map", kbField)
        assertTrue(gui.handleKeybindCaptureKey(42)) // SDL3 KEY_BACKSPACE clears
        assertEquals(-1, config.getKeybind("toggle_key"))
        assertEquals("None", UiTextUtils.formatKeyCode(-1))

        // SDL3 mouse button normalization (1=Left->0, 3=Right->1, 2=Middle->2)
        assertEquals(0, UiInputMapping.normalizeSdlMouseButton(1))
        assertEquals(1, UiInputMapping.normalizeSdlMouseButton(3))
        assertEquals(2, UiInputMapping.normalizeSdlMouseButton(2))
        assertEquals(-1, UiInputMapping.normalizeSdlMouseButton(99))
    }

    @Test
    fun `modules overlay, security modal, and dev overlay fit cleanly within 640x360 and support scrolling`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("overlays-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeRichConfigModule(), ModuleChannel.STANDARD_VERIFIED)

        val gui = ClickGuiController(runtime, registry)
        val modules = ModulesOverlayController(runtime, registry)
        val modals = SecurityModalController("26.3")
        val dev = DevOverlayController(runtime) { 49152 }

        for ((vw, vh) in listOf(640 to 360, 853 to 480, 1280 to 720)) {
            val dock = gui.computeDockBounds(vw, vh)

            // Modules overlay bounds fit strictly above dock
            val modBounds = modules.computeBounds(vw, vh, dock.y)
            assertTrue(modBounds.x >= 0 && modBounds.right <= vw, "Modules overlay overflows X at ${vw}x$vh: $modBounds")
            assertTrue(modBounds.y >= 0 && modBounds.bottom <= dock.y, "Modules overlay overlaps dock at ${vw}x$vh: $modBounds vs $dock")

            // Security modal bounds fit inside viewport
            val secBounds = modals.computeBounds(vw, vh)
            assertTrue(secBounds.x >= 0 && secBounds.right <= vw, "Security modal overflows X at ${vw}x$vh: $secBounds")
            assertTrue(secBounds.y >= 0 && secBounds.bottom <= vh, "Security modal overflows Y at ${vw}x$vh: $secBounds")

            // Dev overlay bounds stay within viewport and do not overlap each other
            val devLayout = dev.computeLayout(vw, vh, hasDiagnostics = true, featureCount = 5, diagnosticCount = 2)
            assertTrue(devLayout.columnRect.x >= 0 && devLayout.columnRect.right <= vw)
            assertTrue(devLayout.columnRect.y >= 0 && devLayout.columnRect.bottom <= vh)
            assertNotNull(devLayout.terminalRect)
            val term = devLayout.terminalRect!!
            assertTrue(term.x >= 0 && term.right <= vw)
            assertTrue(term.y >= 0 && term.bottom <= vh)
            val overlap = devLayout.columnRect.x < term.right && devLayout.columnRect.right > term.x &&
                devLayout.columnRect.y < term.bottom && devLayout.columnRect.bottom > term.y
            assertFalse(overlap, "Dev column and diagnostics terminal overlap at ${vw}x$vh: col=${devLayout.columnRect} term=$term")
        }

        // Modules overlay scroll bounds & tab switch reset
        modules.updateScrollBounds(contentHeight = 500, viewportBodyHeight = 180)
        assertEquals(320, modules.maxScroll)
        assertTrue(modules.scroll(-3.0))
        assertTrue(modules.scrollOffset > 0)
        modules.selectTab(ModulesOverlayTab.REGISTRY)
        assertEquals(0, modules.scrollOffset)
    }

    @Test
    fun `hud editor clamps widgets at 640x360, resizes via corner handles, switches profiles, and switches canonical providers`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("hud-overhaul-test"))
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeRichConfigModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeSecondProvider(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("platform-core", "hud.stats_bar")
        runtime.enableFeature("rich-config-mod", "dungeon.map")

        val hud = HudEditorController(runtime)

        // Stats Bar defaults to (468, 600), which is off-screen at 640x360 unless clamped
        val statsWidget = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }
        val clampedAnchor = hud.anchorFor(statsWidget, viewportWidth = 640, viewportHeight = 360)
        assertTrue(clampedAnchor.x + statsWidget.widget.baseWidth <= 640.0)
        assertTrue(clampedAnchor.y + statsWidget.widget.baseHeight <= 360.0)

        // Bottom bar fits cleanly at 640x360 and profile switcher cycles profiles
        val bar = hud.computeBottomBarLayout(640, 360)
        assertTrue(bar.barRect.x >= 0 && bar.barRect.right <= 640 && bar.barRect.bottom <= 360)
        val beforeProfile = runtime.activeProfileName
        hud.cycleProfile()
        assertNotEquals(beforeProfile, runtime.activeProfileName)
        hud.cycleProfile()
        assertEquals(beforeProfile, runtime.activeProfileName)

        // Select Dungeon Map and drag bottom-right corner handle to resize
        runtime.updateHudAnchor(HudAnchor("dungeon.map.main", x = 20.0, y = 20.0, scale = 1.0, sharedCanonical = true))
        assertTrue(hud.beginDrag(40.0, 40.0, 640, 360))
        hud.endDrag()
        assertEquals("dungeon.map.main", hud.selectedAnchorKey)

        // Bottom-right corner of 160x160 widget at (20, 20) is (180, 180)
        assertTrue(hud.beginResize(180.0, 180.0, 640, 360))
        hud.resizeTo(260.0, 260.0, 640, 360) // width 240 / 160 = 1.5x
        hud.endResize()
        assertEquals(1.5, runtime.hudAnchor("dungeon.map.main")!!.scale, 0.05)

        // Context menu clamped into 640x360 above bottom bar + Provider switch preserves shared anchor
        val menu = hud.openContextMenuAt(100.0, 100.0, 640, 360)
        assertNotNull(menu)
        val menuLayout = hud.computeContextMenuLayout(menu!!, 640, 360)
        assertTrue(menuLayout.menuRect.right <= 640 && menuLayout.menuRect.bottom <= bar.barRect.y)

        val providers = hud.providerOptionsForContextMenu(menu)
        assertEquals(2, providers.size)
        assertTrue(hud.switchContextMenuProvider("alt-dungeons"))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("alt-dungeons", "dungeon.map"))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("rich-config-mod", "dungeon.map"))
        assertEquals(1.5, runtime.hudAnchor("dungeon.map.main")!!.scale, 0.05)
    }

    @Test
    fun `text truncation never exceeds max width`() {
        val measure: (String) -> Int = { it.length * 6 }
        val truncated = UiTextUtils.truncate("Dungeon Chest Profit Overlay", maxWidth = 72, measureWidth = measure)
        assertTrue(measure(truncated) <= 72, "Truncated '$truncated' width=${measure(truncated)} > 72")
        assertTrue(truncated.endsWith("..."))
        assertEquals("Short", UiTextUtils.truncate("Short", maxWidth = 72, measureWidth = measure))
    }

    @Test
    fun `renderer blocks click-through behind modules overlay, provider popover, and security modal`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("clickthrough-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeRichConfigModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeSecondProvider(), ModuleChannel.STANDARD_VERIFIED)

        val gui = ClickGuiController(runtime, registry)
        val modules = ModulesOverlayController(runtime, registry)
        val modals = SecurityModalController("26.3")
        val renderer = ClickGuiRenderer(
            controller = gui,
            modulesController = modules,
            modalController = modals,
            onOpenHudEditor = {},
            onInstallRelease = { _, _ -> },
        )
        val canvas = HeadlessTestCanvas()

        // First render at 960x540 in normal COLUMNS layer to locate Dungeon Map toggle switch
        gui.selectedCategory = FeatureCategory.DUNGEONS
        renderer.render(canvas, 960, 540, 0, 0)
        val shell = renderer.computeShellRect(960, 540)
        val railW = if (shell.w < 540) 128 else 166
        val innerX = shell.x + railW + 16
        val usableW = (shell.w - railW) - 32 - 10
        val cardW = (usableW - 10) / 2
        val toggleX = (innerX + cardW - 24).toDouble()
        val toggleY = (shell.y + 14 + 34 + 22 + 16).toDouble()

        // Sanity check: clicking the card's toggle switch toggles Dungeon Map ON
        assertEquals(LifecycleState.DISABLED, runtime.featureState("rich-config-mod", "dungeon.map"))
        assertTrue(renderer.handleMouseClicked(toggleX, toggleY, button = 0))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("rich-config-mod", "dungeon.map"))

        // 1. Open Modules Overlay: clicking at Dungeon Map toggle coords must NOT toggle it OFF
        gui.modulesOverlayOpen = true
        renderer.render(canvas, 960, 540, toggleX.toInt(), toggleY.toInt())
        renderer.handleMouseClicked(toggleX, toggleY, button = 0)
        assertEquals(LifecycleState.ENABLED, runtime.featureState("rich-config-mod", "dungeon.map"))
        gui.modulesOverlayOpen = false

        // 2. Open Provider Popover: clicking outside popover dismisses popover without toggling
        gui.openProviderSwap("dungeon.map", 120, 120)
        renderer.render(canvas, 960, 540, toggleX.toInt(), toggleY.toInt())
        renderer.handleMouseClicked(toggleX, toggleY, button = 0)
        assertNull(gui.providerPopover, "Clicking outside popover should dismiss it")
        assertEquals(LifecycleState.ENABLED, runtime.featureState("rich-config-mod", "dungeon.map"))

        // 3. Open Security Modal: clicking underlying coords must NOT toggle anything
        val rel = RegistryRelease(
            manifest = ModuleManifest(
                id = "test-mod",
                name = "Test Mod",
                version = SemVer(1, 0, 0),
                sdkVersion = SemVerRange.parse("^1.0"),
                repository = "https://github.com/example/test-mod",
                license = "MIT",
                entrypoint = "com.example.TestMod",
            ),
            commitSha = "abcdef1234567890",
            channel = ModuleChannel.STANDARD_VERIFIED,
        )
        modals.openInstallPrompt(rel)
        renderer.render(canvas, 960, 540, toggleX.toInt(), toggleY.toInt())
        renderer.handleMouseClicked(toggleX, toggleY, button = 0)
        assertNotNull(modals.activeModal)
        assertEquals(LifecycleState.ENABLED, runtime.featureState("rich-config-mod", "dungeon.map"))
        modals.dismiss()

        // 4. Verify Flagship Command Window rendering stays fast and Theme & Scale opens cleanly on left-click
        val countingCanvas = HeadlessTestCanvas()
        renderer.render(countingCanvas, 960, 540, 0, 0)
        assertTrue(countingCanvas.fillCount < 900, "Expected bounded headless fallback fills (<900), got ${countingCanvas.fillCount}")

        val shellRect = renderer.computeShellRect(960, 540)
        val railCenterX = shellRect.x + 80.0
        // 5-item WORKSPACE footer: Modules (0), Keybinds (1), HUD Editor (2), Theme & Scale (3), Dev & Profiler (4)
        val wsHeaderH = 16
        val rowStride = 25
        val wsFooterH = wsHeaderH + 5 * rowStride + 6
        val wsTopY = shellRect.bottom - wsFooterH - 4
        val themeBtnY = (wsTopY + wsHeaderH + rowStride * 3 + 11).toDouble()
        assertFalse(gui.themeViewOpen)
        assertTrue(renderer.handleMouseClicked(railCenterX, themeBtnY, button = 0))
        assertTrue(gui.themeViewOpen, "Left-clicking Theme & Scale in sidebar rail opens Theme Studio")

        // Controller-level column drag still persists user position cleanly
        val generalCol = gui.column(FeatureCategory.GENERAL)!!
        val startX = generalCol.x
        gui.startDraggingColumn(FeatureCategory.GENERAL, startX + 10, generalCol.y + 10)
        gui.dragColumnTo(startX + 70, generalCol.y + 35, 960, 540)
        assertEquals(startX + 60, generalCol.x)
        gui.stopDraggingColumn()
    }

    @Test
    fun `live ingame regressions - provider popover Y anchor, profile switch state, dev overlay module, and stats bar bounds`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("live-regressions"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("platform-core", "hud.stats_bar")

        // Register a library LOCAL_DEV module BEFORE a feature-bearing LOCAL_DEV module
        val libMod = object : SkyblockModule {
            override val id = "dev-lib"
            override val name = "Dev Lib"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = emptyList()
        }
        runtime.registerInMemoryModule(libMod, ModuleChannel.LOCAL_DEV)
        runtime.registerInMemoryModule(makeRichConfigModule(), ModuleChannel.LOCAL_DEV)
        runtime.registerInMemoryModule(makeSecondProvider(), ModuleChannel.LOCAL_DEV)

        // 1. DevOverlayController prefers non-library LOCAL_DEV module so feature health rows populate
        val dev = DevOverlayController(runtime) { 43000 }
        val snap = dev.snapshot()
        assertEquals("rich-config-mod", snap.activeDevModuleId)
        assertTrue(snap.featureHealth.isNotEmpty())

        // 2. Stats Bar default bounds do not overlap vanilla hotbar at 640x360 (GUI Scale 3)
        val hud = HudEditorController(runtime)
        val statsReg = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }
        val statsRect = hud.widgetRect(statsReg, 640, 360)
        assertTrue(statsRect.bottom < 310, "Stats Bar should not overlap hotbar/hearts at 640x360: $statsRect")
        assertTrue(statsRect.right < 440, "Stats Bar should not overlap top-right Dev Overlay at 640x360: $statsRect")

        // 3. Provider Swap popover opens cleanly from the Inspector header and anchors below the button
        val gui = ClickGuiController(runtime, registry)
        val modules = ModulesOverlayController(runtime, registry)
        val modals = SecurityModalController("26.3")
        val renderer = ClickGuiRenderer(gui, modules, modals, "26.3", {}, { _, _ -> })
        val canvas = HeadlessTestCanvas()

        gui.openFeatureInspector("rich-config-mod", "dungeon.map")
        renderer.render(canvas, 960, 540, 0, 0)
        val shell = renderer.computeShellRect(960, 540)
        // Find the Provider Switcher click region in the inspector header responsive action bar (h == 20, w >= 66)
        val provRegion = renderer.clickRegions.firstOrNull { r ->
            r.rect.x >= shell.x + 160 && r.rect.y in (shell.y + 12)..(shell.y + 60) && r.rect.h == 20 && r.rect.w >= 66
        }
        assertNotNull(provRegion, "Inspector header should render Provider Switcher when >1 provider exists")
        assertTrue(renderer.handleMouseClicked(provRegion!!.rect.centerX.toDouble(), provRegion.rect.centerY.toDouble(), button = 0))
        assertNotNull(gui.providerPopover)
        assertEquals(provRegion.rect.bottom + 4, gui.providerPopover!!.anchorY, "Provider popover must anchor directly beneath Provider header button")

        // 4. Switching profiles in HUD editor clears open context menu and preserves active enabled provider visibility
        assertTrue(runtime.switchCanonicalProvider("dungeon.map", "alt-dungeons"))
        assertEquals("alt-dungeons", runtime.activeProviderForSlot("dungeon.map"))
        val mapReg = hud.widgets().first { it.widget.anchorKey == "dungeon.map.main" }
        val mapRect = hud.widgetRect(mapReg, 640, 360)
        assertNotNull(hud.openContextMenuAt(mapRect.centerX.toDouble(), mapRect.centerY.toDouble(), 640, 360))
        assertNotNull(hud.contextMenu)
        hud.cycleProfile()
        assertNull(hud.contextMenu, "Cycling HUD profile must dismiss stale context menu")
        assertEquals(LifecycleState.DISABLED, runtime.featureState("alt-dungeons", "dungeon.map"), "Switching to an empty profile reconciles and disables previous profile's features")
        hud.cycleProfile()
        assertEquals("alt-dungeons", runtime.activeProviderForSlot("dungeon.map"), "Switching back restores the profile's active provider")

        // 5. Hybrid feature+exported-package modules (like NoammAddons) still appear in Modules -> Installed
        val hybridMod = makeRichConfigModule()
        val hybridRuntime = PlatformRuntime(tempDir.resolve("hybrid-installed"))
        hybridRuntime.registerInMemoryModule(
            module = hybridMod,
            channel = ModuleChannel.LOCAL_DEV,
            exportedPackages = listOf("com.example.api"),
        )
        val hybridModules = ModulesOverlayController(hybridRuntime, ModuleRegistryIndex())
        assertEquals(listOf("rich-config-mod"), hybridModules.installedRows().map { it.record.manifest.id })
        assertEquals(listOf("rich-config-mod"), hybridModules.libraryModules().map { it.manifest.id })

        // 6. Module features in FeatureCategory.GENERAL appear beneath ClickGUI in the GENERAL column
        val generalMod = object : SkyblockModule {
            override val id = "general-qol"
            override val name = "General QoL"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "general.visual_qol",
                        canonical = false,
                        name = "Visual & General QoL",
                        description = "General visual toggles.",
                        category = FeatureCategory.GENERAL,
                    )
                    override fun onEnable(context: FeatureContext) {}
                }
            )
        }
        hybridRuntime.registerInMemoryModule(generalMod, ModuleChannel.LOCAL_DEV)
        val hybridGui = ClickGuiController(hybridRuntime, ModuleRegistryIndex())
        assertEquals(listOf("general.visual_qol"), hybridGui.rowsForCategory(FeatureCategory.GENERAL).map { it.featureId })
    }

    private class HeadlessTestCanvas(override val pixelDensity: Int = 3) : UiCanvas {
        var fillCount: Int = 0
        override fun withPhysicalPixels(block: () -> Unit) = block()
        override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) { fillCount++ }
        override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) { fillCount++ }
        override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {}
        override fun measureText(text: String, scale: Float): Int = (text.length * 6 * scale).toInt()
        override fun lineHeight(scale: Float): Int = (9 * scale).toInt().coerceAtLeast(6)
        override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
        override fun popScissor() {}
    }
}
