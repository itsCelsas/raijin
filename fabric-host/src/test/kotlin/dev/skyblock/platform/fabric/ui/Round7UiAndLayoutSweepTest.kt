package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleManifest
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.registry.SemVer
import dev.skyblock.platform.registry.SemVerRange
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.TextField
import dev.skyblock.platform.sdk.ToggleField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.math.roundToInt

class Round7UiAndLayoutSweepTest {

    private fun makeTestCanvas(): UiCanvas = object : UiCanvas {
        override val pixelDensity: Int = 2
        override fun withPhysicalPixels(block: () -> Unit) = block()
        override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
        override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
        override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {}
        override fun measureText(text: String, scale: Float): Int = (text.length * 5.2f * scale).roundToInt()
        override fun lineHeight(scale: Float): Int = (9f * scale).roundToInt().coerceAtLeast(6)
        override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
        override fun popScissor() {}
    }

    private fun makeRichModule(id: String, name: String, keybind: String = "M"): SkyblockModule = object : SkyblockModule {
        override val id = id
        override val name = name
        override val version = "2.1.0"
        override fun features(): List<SkyblockFeature> = FeatureCategory.entries.mapIndexed { idx, cat ->
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = if (idx == 0) "dungeon.map" else "${id}_feat_$idx",
                    name = if (idx == 0) "Dungeon Map" else "$name Feature $idx",
                    canonical = idx == 0,
                    category = cat,
                    description = "Flagship test feature in ${cat.name} with rich config controls.",
                    defaultKeybind = if (idx == 0) keybind else null,
                )

                override fun configSchema() = ConfigSchema(
                    listOf(
                        ToggleField("enabled_sub", "Sub Toggle", defaultValue = true),
                        SliderField("scale", "Scale", min = 0.5, max = 2.5, step = 0.1, defaultValue = 1.0, unitSuffix = "x"),
                        ColorField("tint", "Tint Color", defaultValue = 0xCC5B9CF6.toInt(), allowAlpha = true),
                        DropdownField("mode", "Render Mode", options = listOf("Classic", "Minimal", "2040 Glass"), defaultValue = "2040 Glass"),
                        TextField("label", "Custom Label", defaultValue = "Strata"),
                        KeybindField("hotkey", "Action Key", defaultValue = if (idx == 0) 9 else -1),
                    ),
                )
            }
        }
    }

    @Test
    fun `viewport sweep from 320x240 to 1280x720 keeps all views and overlays inside bounds`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeRichModule("mod-a", "Alpha Pack", "M"), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeRichModule("mod-b", "Beta Pack", "M"), ModuleChannel.LOCAL_DEV)
        runtime.enableFeature("platform-core", "hud.stats_bar")
        runtime.enableFeature("mod-a", "dungeon.map")

        val ctrl = ClickGuiController(runtime, registry)
        val mods = ModulesOverlayController(runtime, registry)
        val modal = SecurityModalController("26.3")
        val dev = DevOverlayController(runtime) { 49152 }
        val renderer = ClickGuiRenderer(ctrl, mods, modal, "26.3", {}, { _, _ -> }, devController = dev)
        val canvas = makeTestCanvas()

        val viewports = listOf(320 to 240, 427 to 240, 640 to 360, 960 to 540, 1280 to 720)
        val alphaRelease = RegistryRelease(
            manifest = ModuleManifest(
                id = "unsafe-alpha",
                name = "Unsafe Alpha Mixin Test",
                version = SemVer(0, 1, 0),
                sdkVersion = SemVerRange.parse("^1.0"),
                repository = "https://github.com/example/alpha",
                license = "MIT",
                entrypoint = "com.example.AlphaMod",
            ),
            commitSha = "1234567890abcdef",
            channel = ModuleChannel.ALPHA_MIXIN,
        )

        for ((vw, vh) in viewports) {
            fun assertAllClicksInViewport(viewLabel: String) {
                renderer.render(canvas, vw, vh, 0, 0)
                val shell = renderer.computeShellRect(vw, vh)
                assertTrue(
                    shell.x >= 0 && shell.y >= 0 && shell.right <= vw && shell.bottom <= vh,
                    "$viewLabel shell out of bounds at ${vw}x${vh}: $shell",
                )
                for (region in renderer.clickRegions) {
                    val r = region.rect
                    assertTrue(
                        r.x >= 0 && r.y >= 0 && r.right <= vw && r.bottom <= vh,
                        "$viewLabel click region $r escaped viewport ${vw}x${vh} on layer ${region.layer}",
                    )
                }
            }

            // 1. Feature Grid
            ctrl.closePopovers(); ctrl.modulesOverlayOpen = false; ctrl.devConsoleOpen = false
            ctrl.themeViewOpen = false; ctrl.keybindsViewOpen = false; ctrl.expandedFeatureKey = null
            assertAllClicksInViewport("FeatureGrid")

            // 2. Feature Inspector
            ctrl.openFeatureInspector("mod-a", "dungeon.map")
            assertAllClicksInViewport("Inspector")

            // 3. Color Picker (with alpha bar enabled!)
            val tintField = ColorField("tint", "Tint Color", defaultValue = 0xCC5B9CF6.toInt(), allowAlpha = true)
            ctrl.openColorPicker("mod-a", "dungeon.map", tintField, vw / 2, vh / 2)
            assertAllClicksInViewport("ColorPickerAlpha")
            ctrl.closeColorPicker()

            // 4. Modules Browser (all 4 tabs)
            ctrl.expandedFeatureKey = null
            ctrl.modulesOverlayOpen = true
            for (tab in ModulesOverlayTab.entries) {
                mods.selectTab(tab)
                assertAllClicksInViewport("Modules-$tab")
            }
            ctrl.modulesOverlayOpen = false

            // 5. Theme Studio
            ctrl.themeViewOpen = true
            assertAllClicksInViewport("ThemeStudio")
            ctrl.themeViewOpen = false

            // 6. Global Keybinds View
            ctrl.keybindsViewOpen = true
            assertAllClicksInViewport("KeybindsView")
            ctrl.keybindsViewOpen = false

            // 7. Dev Profiler
            ctrl.devConsoleOpen = true
            assertAllClicksInViewport("DevProfiler")
            ctrl.devConsoleOpen = false

            // 8. Profile Popover
            ctrl.profilePopoverOpen = true
            assertAllClicksInViewport("ProfilePopover")
            ctrl.profilePopoverOpen = false

            // 9. Command Palette
            ctrl.openCommandPalette()
            assertAllClicksInViewport("CommandPalette")
            ctrl.closeCommandPalette()

            // 10. Alpha Security Modal (with error line active!)
            modal.openInstallPrompt(alphaRelease)
            modal.confirmAlphaInstall(unsafeAlphaEnabled = false)
            assertAllClicksInViewport("AlphaModalWithError")
            modal.dismiss()
        }
        runtime.shutdown()
    }

    @Test
    fun `WCAG contrast solver guarantees at least 4_5 to 1 across all presets and extremes`() {
        val accents: List<Int> = listOf(
            0xFF5B9CF6.toInt(),
            0xFFFACC15.toInt(), // bright yellow
            0xFF22D3EE.toInt(), // bright cyan
            0xFFF8FAFC.toInt(), // near white
            0xFF0F172A.toInt(), // near black
            0xFFFF00FF.toInt(), // neon magenta
            0xFF10B981.toInt(), // emerald
            0xFFF97316.toInt(), // orange
        ) + ThemeMaterialPreset.entries.map { (0xFF000000.toInt()) or it.accentRgb }

        for (accent in accents) {
            val (fill, ink) = ColorMath.accessibleAccentButton(accent)
            val ratio = ColorMath.contrastRatio(ink, fill)
            assertTrue(ratio >= 4.5, "Accent ${ColorMath.formatHex(accent, includeAlpha = false)} produced contrast $ratio < 4.5")
        }
    }

    @Test
    fun `caret text editing, keybind conflict audit, confirm reset, and Ctrl+Z undo work cleanly`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(makeRichModule("mod-a", "Pack A", "M"), ModuleChannel.STANDARD_VERIFIED)
        val ctrl = ClickGuiController(runtime, registry)

        // 1. Caret editing (Left, Right, Home, End, Delete, insert in middle, Ctrl+A replace)
        val textField = TextField("label", "Custom Label", defaultValue = "Strata")
        ctrl.beginTextFieldEdit("mod-a", "dungeon.map", textField)
        val ed = ctrl.activeTextEdit!!
        assertEquals("Strata", ed.buffer)
        assertEquals(6, ed.caretIndex)
        ctrl.moveTextEditCaret(-2) // "Stra|ta"
        assertEquals(4, ed.caretIndex)
        ctrl.appendTextEditChar("X") // "StraX|ta"
        assertEquals("StraXta", ed.buffer)
        ctrl.deleteForwardTextEdit() // "StraX|a"
        assertEquals("StraXa", ed.buffer)
        ctrl.moveTextEditCaretToEdge(end = false)
        ctrl.appendTextEditChar("1")
        assertEquals("1StraXa", ed.buffer)
        ctrl.selectAllTextEdit()
        ctrl.appendTextEditChar("Fresh")
        assertEquals("Fresh", ed.buffer)
        ctrl.commitTextEdit()
        assertEquals("Fresh", runtime.getFeatureConfig("mod-a", "dungeon.map")!!.getString("label", ""))

        // 2. Keybind conflict detection & search indexing
        runtime.getFeatureConfig("mod-a", "dungeon.map")!!.set("_strata_toggle_keybind", 16) // 'M'
        runtime.getFeatureConfig("mod-a", "mod-a_feat_1")!!.set("_strata_toggle_keybind", 16) // 'M' conflict
        val audit = ctrl.allKeybindEntries()
        assertTrue(audit.any { it.keyCode == 16 && it.conflictsWith.isNotEmpty() }, "Duplicate M bind must flag conflict")
        assertTrue(ctrl.keybindConflictCount() >= 2)
        ctrl.searchQuery = "key m"
        assertTrue(ctrl.rowsForCategory(FeatureCategory.DUNGEONS).any { it.featureId == "dungeon.map" })
        ctrl.searchQuery = ""

        // 3. 2-step Confirm? Reset + Ctrl+Z Undo restores previous config
        runtime.getFeatureConfig("mod-a", "dungeon.map")!!.set("scale", 2.2)
        assertFalse(ctrl.isConfirmResetFeatureArmed("mod-a", "dungeon.map"))
        ctrl.armConfirmResetFeature("mod-a", "dungeon.map")
        assertTrue(ctrl.isConfirmResetFeatureArmed("mod-a", "dungeon.map"))
        ctrl.pushConfigUndoSnapshot("mod-a", "dungeon.map", "Reset Dungeon Map")
        runtime.resetFeatureConfig("mod-a", "dungeon.map")
        assertEquals(1.0, runtime.getFeatureConfig("mod-a", "dungeon.map")!!.getDouble("scale", 0.0), 0.001)
        assertTrue(ctrl.undoLastConfigChange())
        assertEquals(2.2, runtime.getFeatureConfig("mod-a", "dungeon.map")!!.getDouble("scale", 0.0), 0.001)

        // 4. Right-click reset cancels active inline slider edit cleanly without committing bogus value
        val slider = SliderField("scale", "Scale", min = 0.5, max = 2.5, step = 0.1, defaultValue = 1.0, unitSuffix = "x")
        ctrl.beginSliderNumericEdit("mod-a", "dungeon.map", slider)
        ctrl.activeTextEdit!!.buffer = "2.4"
        ctrl.cancelTextEdit()
        assertNull(ctrl.activeTextEdit)
        assertEquals(2.2, runtime.getFeatureConfig("mod-a", "dungeon.map")!!.getDouble("scale", 0.0), 0.001)

        // 5. Favorites filter
        assertFalse(runtime.isFavoriteFeature("mod-a", "dungeon.map"))
        val row = ctrl.rowsForCategory(FeatureCategory.DUNGEONS).first { it.featureId == "dungeon.map" }
        ctrl.toggleFavorite(row)
        assertTrue(runtime.isFavoriteFeature("mod-a", "dungeon.map"))
        ctrl.featureFilter = FeatureListFilter.FAVORITES
        val favRows = ctrl.rowsForCategory(FeatureCategory.DUNGEONS)
        assertEquals(listOf("dungeon.map"), favRows.map { it.featureId })

        runtime.shutdown()
    }

    @Test
    fun `HUD Studio toolbar has zero collisions down to 285x160 and supports grid snap, coalesced undo, relative anchors, and Bot preservation`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("platform-core", "hud.stats_bar")
        val hud = HudEditorController(runtime)
        val renderer = HudEditorRenderer(runtime, hud)
        val canvas = makeTestCanvas()
        val statsReg = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }

        // 1. Toolbar zero-collision sweep from 285x160 (854x480 Scale 3) up to 960x540
        for ((vw, vh) in listOf(285 to 160, 320 to 180, 427 to 240, 640 to 360, 960 to 540)) {
            for (top in listOf(false, true)) {
                hud.toolbarAtTop = top
                val bar = hud.computeBottomBarLayout(vw, vh)
                assertTrue(bar.barRect.x >= 0 && bar.barRect.right <= vw && bar.barRect.y >= 0 && bar.barRect.bottom <= vh,
                    "Toolbar escaped ${vw}x${vh}: ${bar.barRect}")
                val buttons = listOfNotNull(
                    bar.snapRect, bar.gridRect, bar.hiddenRect, bar.profileRect,
                    bar.undoRect, bar.redoRect, bar.resetAllRect, bar.helpRect, bar.flipRect, bar.doneRect,
                )
                for (b in buttons) {
                    assertTrue(b.x >= bar.barRect.x && b.right <= bar.barRect.right,
                        "Button $b escaped toolbar ${bar.barRect} at ${vw}x${vh}")
                }
                for (i in 0 until buttons.lastIndex) {
                    assertTrue(
                        buttons[i].right <= buttons[i + 1].x,
                        "Toolbar buttons collided at ${vw}x${vh}: ${buttons[i]} overlaps ${buttons[i + 1]}",
                    )
                }
                // Render with selected widget pill & shortcut help popover open without throwing
                hud.selectedAnchorKey = statsReg.widget.anchorKey
                hud.shortcutsHelpOpen = false
                renderer.render(canvas, vw, vh, 0, 0)
                hud.shortcutsHelpOpen = true
                val helpRect = hud.computeShortcutsHelpRect(vw, vh)!!
                assertTrue(helpRect.x >= 0 && helpRect.right <= vw && helpRect.y >= 0 && helpRect.bottom <= vh)
                renderer.render(canvas, vw, vh, 0, 0)
                hud.shortcutsHelpOpen = false
            }
        }
        hud.toolbarAtTop = false

        // 2. Grid snapping when showGrid && snapEnabled
        hud.showGrid = true
        hud.snapEnabled = true
        val startRect = hud.widgetRect(statsReg, 960, 540)
        assertTrue(hud.beginDrag(startRect.centerX.toDouble(), startRect.centerY.toDouble(), 960, 540))
        // Step = 32 at 960x540; drag so targetX is 162 (within 6px of 160 = 5*32), targetY is 98 (within 6px of 96 = 3*32)
        val offX = startRect.centerX - startRect.x
        val offY = startRect.centerY - startRect.y
        hud.dragTo(162.0 + offX, 98.0 + offY, 960, 540)
        assertEquals(160.0, hud.anchorFor(statsReg, 960, 540).x, 0.01, "Expected snap to 32px vertical grid line")
        assertEquals(96.0, hud.anchorFor(statsReg, 960, 540).y, 0.01, "Expected snap to 32px horizontal grid line")
        hud.endDrag(960, 540)

        // 3. Coalesced undo for rapid nudges within 600ms
        hud.selectedAnchorKey = statsReg.widget.anchorKey
        val beforeNudgeX = hud.anchorFor(statsReg, 960, 540).x
        for (i in 0 until 5) {
            assertTrue(hud.nudgeSelected(2, 0, 960, 540, nowMs = 10_000L + i * 80L))
        }
        assertEquals(beforeNudgeX + 10.0, hud.anchorFor(statsReg, 960, 540).x, 0.01)
        assertTrue(hud.undo(), "Single undo must revert all 5 rapid nudges together")
        assertEquals(beforeNudgeX, hud.anchorFor(statsReg, 960, 540).x, 0.01)

        // 4. Empty-canvas click must preserve manualBottomOverride when toolbar was forced to Bottom
        hud.dragTo(160.0 + offX, 515.0 + offY, 960, 540) // drag into bottom zone
        hud.beginDrag(startRect.centerX.toDouble(), startRect.centerY.toDouble(), 960, 540)
        val curRect = hud.widgetRect(statsReg, 960, 540)
        hud.beginDrag(curRect.centerX.toDouble(), curRect.centerY.toDouble(), 960, 540)
        hud.dragTo(curRect.centerX.toDouble(), 520.0, 960, 540)
        hud.endDrag(960, 540)
        assertTrue(hud.isToolbarAtTop(), "Dragging widget into bottom zone auto-flips toolbar to top")
        hud.toggleToolbarPosition() // User explicitly clicks Bot!
        assertFalse(hud.isToolbarAtTop())
        hud.beginDrag(2.0, 2.0, 960, 540) // Empty canvas click!
        hud.endDrag(960, 540)
        assertFalse(hud.isToolbarAtTop(), "Empty canvas click must NOT reset user's explicit Bot toolbar override")

        // 5. 9-point relative right-edge anchoring survives 960x540 -> 640x360 viewport change
        val rNow = hud.widgetRect(statsReg, 960, 540)
        assertTrue(hud.beginDrag(rNow.centerX.toDouble(), rNow.centerY.toDouble(), 960, 540))
        val targetRightX = 960.0 - statsReg.widget.baseWidth - 18.0
        hud.dragTo(targetRightX + (rNow.centerX - rNow.x), 80.0 + (rNow.centerY - rNow.y), 960, 540)
        hud.endDrag(960, 540)
        val projectedSmall = hud.widgetRect(statsReg, 640, 360)
        assertEquals((640 - 18).toDouble(), projectedSmall.right.toDouble(), 2.0, "Right-anchored widget should preserve 18px right margin at 640x360")

        // 6. Center H / Center V alignment
        hud.selectedAnchorKey = statsReg.widget.anchorKey
        assertTrue(hud.alignSelectedCenterHorizontal(640, 360))
        val centered = hud.widgetRect(statsReg, 640, 360)
        assertEquals(320.0, centered.centerX.toDouble(), 2.0)

        runtime.shutdown()
    }
}
