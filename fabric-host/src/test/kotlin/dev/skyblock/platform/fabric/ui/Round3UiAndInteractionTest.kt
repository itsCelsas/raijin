package dev.skyblock.platform.fabric.ui

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.fabric.SkyblockPlatformMod
import dev.skyblock.platform.fabric.StrataBrand
import dev.skyblock.platform.fabric.StrataCommandActions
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Round3UiAndInteractionTest {

    @Test
    fun `HUD editor hint pill never collides with default Stats Bar at 640x360 853x480 or 960x540`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        runtime.enableFeature("platform-core", "hud.stats_bar")
        val hud = HudEditorController(runtime)
        val statsReg = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }

        for ((vw, vh) in listOf(640 to 360, 853 to 480, 960 to 540)) {
            for (top in listOf(false, true)) {
                hud.toolbarAtTop = top
                val bar = hud.computeBottomBarLayout(vw, vh)
                val statsRect = hud.widgetRect(statsReg, vw, vh)
                bar.hintRect?.let { hr ->
                    val overlaps = hr.x < statsRect.right && hr.right > statsRect.x &&
                        hr.y < statsRect.bottom && hr.bottom > statsRect.y
                    assertFalse(overlaps, "Hint pill $hr overlaps Stats Bar $statsRect at ${vw}x${vh} top=$top")
                }
            }
        }
        runtime.shutdown()
    }

    @Test
    fun `HUD editor atomic reset undo profile clear and 2-step reset confirm`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule())
        runtime.enableFeature("platform-core", "hud.stats_bar")
        val hud = HudEditorController(runtime)

        // Move Stats Bar and confirm 2-step reset
        val statsReg = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }
        val statsRect = hud.widgetRect(statsReg, 960, 540)
        assertTrue(hud.beginDrag(statsRect.centerX.toDouble(), statsRect.centerY.toDouble(), 960, 540))
        hud.dragTo(320.0, 140.0, 960, 540)
        hud.endDrag(960, 540)
        val movedX = hud.anchorFor(statsReg).x

        hud.armResetConfirm(nowMs = 1000L)
        assertTrue(hud.isResetConfirmArmed(nowMs = 2000L))
        assertFalse(hud.isResetConfirmArmed(nowMs = 6000L))

        hud.resetAllPositions()
        assertEquals(statsReg.widget.defaultX, hud.anchorFor(statsReg).x, 0.01)
        assertTrue(hud.undo(), "Single undo must restore atomic resetAllPositions batch")
        assertEquals(movedX, hud.anchorFor(statsReg).x, 0.01)

        // Switching profile must clear undo stack so Ctrl+Z never corrupts target profile
        hud.cycleProfile()
        assertFalse(hud.canUndo)
        runtime.shutdown()
    }

    @Test
    fun `ClickGuiController respects category during search and shows inactive canonical providers in module filter`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        fun makePack(modId: String): SkyblockModule = object : SkyblockModule {
            override val id = modId
            override val name = modId
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = CanonicalSlots.DUNGEON_MAP.id, name = "$modId Map", canonical = true, category = FeatureCategory.DUNGEONS, description = "Live map")
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = "custom_map_helper", name = "Map Helper", canonical = false, category = FeatureCategory.GENERAL, description = "General helper")
                },
            )
        }
        runtime.registerInMemoryModule(makePack("pack-a"))
        runtime.registerInMemoryModule(makePack("pack-b"))
        runtime.enableFeature("pack-a", CanonicalSlots.DUNGEON_MAP.id)

        val ctrl = ClickGuiController(runtime, ModuleRegistryIndex())

        // Category filter must apply even while searching
        ctrl.searchQuery = "map"
        ctrl.selectedCategory = FeatureCategory.DUNGEONS
        val filtered = ctrl.activeCatalogRows()
        assertTrue(filtered.all { it.category == FeatureCategory.DUNGEONS })

        // Module filter for non-active canonical provider pack-b must still show pack-b's Dungeon Map!
        ctrl.focusModuleFeatures("pack-b")
        val packBRows = ctrl.activeCatalogRows()
        assertEquals(2, packBRows.size)
        assertTrue(packBRows.any { it.featureId == CanonicalSlots.DUNGEON_MAP.id && it.inactiveCanonicalProvider })
        runtime.shutdown()
    }

    @Test
    fun `ModulesOverlayController confirmations expire and clear on tab switch`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val modCtrl = ModulesOverlayController(runtime, ModuleRegistryIndex())
        modCtrl.armConfirmUninstall("noammaddons", nowMs = 1000L)
        assertTrue(modCtrl.isConfirmUninstallArmed("noammaddons", nowMs = 2000L))
        assertFalse(modCtrl.isConfirmUninstallArmed("noammaddons", nowMs = 6000L))

        modCtrl.armConfirmEnableAll("noammaddons", nowMs = 1000L)
        modCtrl.selectTab(ModulesOverlayTab.REGISTRY)
        assertFalse(modCtrl.isConfirmEnableAllArmed("noammaddons", nowMs = 1500L))
        runtime.shutdown()
    }

    @Test
    fun `StrataBrand profile subcommands have zero ambiguity and show usage without argument`() {
        val dispatcher = CommandDispatcher<Any>()
        val usageCalls = mutableListOf<String>()
        val switched = mutableListOf<String>()
        StrataBrand.registerClientCommands(
            dispatcher = dispatcher,
            literal = { LiteralArgumentBuilder.literal(it) },
            argument = { name, type -> RequiredArgumentBuilder.argument(name, type) },
            actions = StrataCommandActions(
                openClickGui = {},
                openHudEditor = {},
                openModules = {},
                toggleDevOverlay = {},
                reloadActiveDevModule = {},
                switchProfile = { switched.add(it) },
                showProfileUsage = { usageCalls.add(it) },
            ),
        )

        dispatcher.execute("strata profile use", Any())
        dispatcher.execute("strata profile create", Any())
        dispatcher.execute("strata profile delete", Any())
        assertEquals(3, usageCalls.size)
        assertTrue(switched.isEmpty(), "Bare 'profile use' must never fall through to switchProfile('use')")

        dispatcher.execute("strata profile use M7", Any())
        assertEquals(listOf("M7"), switched)
    }

    @Test
    fun `ColorPicker layout prevents reticle collision and UiTextUtils avoids four-dot ellipsis`() {
        val picker = ColorPickerPopoverState.forArgb(
            target = ColorPickerTarget.ThemeAccent,
            label = "Test Color",
            initialArgb = 0xFF000000.toInt(),
            allowAlpha = false,
            anchorX = 100,
            anchorY = 100,
        )
        val layout = picker.computeLayout(960, 540, 530)
        assertTrue(layout.hueBarRect.y - layout.svBoxRect.bottom >= 12, "SV box and Hue bar need >=12px gap")
        assertTrue(layout.copyBtnRect.w >= 40, "Copy button must comfortably fit 'Copied'")
        assertEquals(ColorPickerPopoverState.PRESET_SWATCHES.size, layout.swatchRects.size)
        assertTrue(layout.swatchRects.last().first.right <= layout.popoverRect.right - 8)

        // Four-dot ellipsis fix
        val clipped = UiTextUtils.truncate("WS: ws.noamm.org", 66) { it.length * 5 }
        assertFalse(clipped.endsWith("...."), "Truncated text must not end with four dots: '$clipped'")

        // SDL3 mouse & keyboard input evaluator
        assertTrue(SkyblockPlatformMod.isEncodedInputDown(16, { it == 16 }, { 0 }))
        assertTrue(SkyblockPlatformMod.isEncodedInputDown(-102, { false }, { 1 shl 1 })) // Middle
        assertTrue(SkyblockPlatformMod.isEncodedInputDown(-104, { false }, { 1 shl 3 })) // Mouse4
        assertTrue(SkyblockPlatformMod.isEncodedInputDown(-105, { false }, { 1 shl 4 })) // Mouse5
        assertFalse(SkyblockPlatformMod.isEncodedInputDown(-104, { false }, { 1 shl 4 }))
    }
}
