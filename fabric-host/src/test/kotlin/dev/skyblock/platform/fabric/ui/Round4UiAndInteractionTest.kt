package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Round4UiAndInteractionTest {

    @Test
    fun `search snippets snap to whole word boundaries and totalCatalogSlotCount is query-independent`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val mod = object : SkyblockModule {
            override val id = "snip-mod"
            override val name = "Snip Mod"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "dungeon_timer",
                        name = "Dungeon Timers",
                        canonical = false,
                        category = FeatureCategory.DUNGEONS,
                        description = "Live HUD showing Blood Camp, Boss Split, and Tick Timer for dungeon runs.",
                    )
                }
            )
        }
        runtime.registerInMemoryModule(mod)
        val ctrl = ClickGuiController(runtime, ModuleRegistryIndex())

        val countWithoutQuery = ctrl.totalCatalogSlotCount()
        ctrl.searchQuery = "timer"
        val countWithQuery = ctrl.totalCatalogSlotCount()
        assertEquals(countWithoutQuery, countWithQuery, "Catalog slot count must not change while search filter is active")

        ctrl.searchQuery = "Tick Timer"
        val rows = ctrl.rowsForCategory(FeatureCategory.DUNGEONS)
        assertEquals(1, rows.size)
        val snippet = rows.first().searchMatchSnippet
        assertNotNull(snippet)
        assertFalse(snippet!!.startsWith("...ck"), "Snippet must not start mid-word: '$snippet'")
        assertTrue(snippet.contains("Tick Timer"), "Snippet must contain the query: '$snippet'")
        runtime.shutdown()
    }

    @Test
    fun `profile creation copies current config rejects duplicates with inline error and outside click cancels draft`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        runtime.enableFeature("platform-core", "hud.stats_bar")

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

        // Duplicate profile name keeps editor open and sets inline error
        ctrl.profilePopoverOpen = true
        ctrl.beginNewProfileEdit()
        ctrl.appendTextEditChar("Default")
        ctrl.commitTextEdit()
        assertNotNull(ctrl.activeTextEdit, "Duplicate profile name must keep draft open")
        assertNotNull(ctrl.newProfileError, "Duplicate profile name must populate inline error")

        // Valid profile copies active enabled features
        ctrl.activeTextEdit!!.buffer = "SlayersR4"
        ctrl.commitTextEdit()
        assertNull(ctrl.activeTextEdit)
        assertNull(ctrl.newProfileError)
        assertEquals("SlayersR4", runtime.activeProfileName)
        assertEquals(
            dev.skyblock.platform.sdk.LifecycleState.ENABLED,
            runtime.featureState("platform-core", "hud.stats_bar"),
            "New profile created from popover must copy current enabled features",
        )

        // Clicking outside while drafting a new profile must CANCEL (not create a half-typed profile)
        ctrl.profilePopoverOpen = true
        ctrl.beginNewProfileEdit()
        ctrl.appendTextEditChar("HalfTyped")
        renderer.handleMouseClicked(1.0, 1.0, 0)
        assertNull(ctrl.activeTextEdit)
        assertFalse("HalfTyped" in runtime.availableProfiles(), "Clicking outside + New Profile must cancel instead of committing")

        // 2-step delete confirmation arming and expiration
        ctrl.armConfirmDeleteProfile("SlayersR4", nowMs = 1000L)
        assertTrue(ctrl.isConfirmDeleteProfileArmed("SlayersR4", nowMs = 2500L))
        assertFalse(ctrl.isConfirmDeleteProfileArmed("SlayersR4", nowMs = 6000L))
        runtime.shutdown()
    }

    @Test
    fun `ColorPickerModel rejects duplicate hash and UiTextUtils formats SDL right and extra mouse buttons`() {
        val picker = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.ThemeAccent,
            label = "Accent",
            initialArgb = 0xFF5B9CF6.toInt(),
            allowAlpha = false,
            anchorX = 10,
            anchorY = 10,
        )
        picker.hexBuffer = "#"
        picker.appendHexChar("#")
        assertEquals("#", picker.hexBuffer, "Duplicate '#' must be ignored")
        picker.appendHexChar("FF00AA")
        assertEquals("#FF00AA", picker.hexBuffer)
        picker.appendHexChar("#")
        assertEquals("#FF00AA", picker.hexBuffer)

        assertEquals("RClick", UiTextUtils.formatKeyCode(-103))
        assertEquals("Right", UiTextUtils.formatKeyCode(79))
        assertEquals("Mouse4", UiTextUtils.formatKeyCode(-104))
        assertEquals("Mouse5", UiTextUtils.formatKeyCode(-105))
        assertEquals("Mouse6", UiTextUtils.formatKeyCode(-106))
    }

    @Test
    fun `ModulesOverlayController totalInstalledCount stays stable while filtering and DevOverlay uses canonical display names`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        val mapMod = object : SkyblockModule {
            override val id = "noammaddons"
            override val name = "NoammAddons"
            override val version = "2.1.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = CanonicalSlots.DUNGEON_MAP.id,
                        name = "Noamm Dungeon Map",
                        canonical = true,
                        category = FeatureCategory.DUNGEONS,
                        description = "Live map",
                    )
                }
            )
        }
        runtime.registerInMemoryModule(mapMod)

        val mods = ModulesOverlayController(runtime, ModuleRegistryIndex())
        assertEquals(2, mods.totalInstalledCount())
        mods.searchOrGitUrl = "zzzz-no-match"
        assertEquals(0, mods.installedRows().size)
        assertEquals(2, mods.totalInstalledCount(), "Sidebar/tab badge count must not drop to 0 while filtering")

        val dev = DevOverlayController(runtime) { null }
        assertEquals(
            CanonicalSlots.DUNGEON_MAP.displayName,
            dev.featureDisplayName("noammaddons", CanonicalSlots.DUNGEON_MAP.id),
            "Dev profiler must display canonical slot name 'Dungeon Map' instead of raw provider name",
        )
        runtime.shutdown()
    }

    @Test
    fun `HUD editor top dock dodges Stats Bar Bot overrides auto-flip and external profile change clears undo`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        runtime.enableFeature("platform-core", "hud.stats_bar")
        runtime.createProfile("M7", copyFromCurrent = true)

        val hud = HudEditorController(runtime)
        val statsReg = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }
        val statsRect = hud.widgetRect(statsReg, 960, 540)

        // Top-docked toolbar must dodge default Stats Bar (y=10..30) instead of burying it
        hud.toolbarAtTop = true
        val topBar = hud.computeBottomBarLayout(960, 540)
        val overlapsStats = topBar.barRect.x < statsRect.right && topBar.barRect.right > statsRect.x &&
            topBar.barRect.y < statsRect.bottom && topBar.barRect.bottom > statsRect.y
        assertFalse(overlapsStats, "Top-docked HUD bar ${topBar.barRect} must not bury Stats Bar $statsRect")
        assertNotNull(topBar.flipRect)
        assertEquals(topBar.doneRect.x, topBar.flipRect!!.right + 10, "Zero leftover blank gap before Done button")

        // Dragging widget into bottom zone auto-flips toolbar to top; clicking Bot must force it back to bottom!
        hud.toolbarAtTop = false
        assertTrue(hud.beginDrag(statsRect.centerX.toDouble(), statsRect.centerY.toDouble(), 960, 540))
        hud.dragTo(480.0, 510.0, 960, 540)
        hud.endDrag(960, 540)
        assertTrue(hud.isToolbarAtTop(), "Dropping widget in bottom hotbar zone should auto-flip toolbar to top")

        hud.toggleToolbarPosition()
        assertFalse(hud.isToolbarAtTop(), "Clicking 'Bot' while auto-flipped must actually return toolbar to bottom")

        // External profile switch (e.g. from ClickGUI or /strata profile) must clear HUD undo stack!
        assertTrue(hud.canUndo)
        runtime.switchProfile("M7")
        assertFalse(hud.canUndo, "Undo stack must auto-clear when profile changes outside HUD Editor")
        assertFalse(hud.undo(), "Undo must no-op after external profile switch")
        runtime.shutdown()
    }
}
