package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser
import dev.skyblock.platform.fabric.adapter.VersionWindowDescriptor
import dev.skyblock.platform.registry.AlphaMixinMetadata
import dev.skyblock.platform.registry.ClipboardPermission
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleManifest
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.registry.SemVer
import dev.skyblock.platform.registry.SemVerRange
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SkyblockRarity
import dev.skyblock.platform.sdk.UiThemeTokens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ClickGuiAndOverlaysTest {

    private fun makeProviderModule(id: String, name: String): SkyblockModule = object : SkyblockModule {
        override val id = id
        override val name = name
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.map",
                    canonical = true,
                    name = "Dungeon Map",
                    description = "$name map",
                    category = FeatureCategory.DUNGEONS,
                    hudAnchors = listOf("dungeon.map.main"),
                )
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "dungeon.map.main"
                        override val displayName = "Dungeon Map"
                        override val defaultX = 18.0
                        override val defaultY = 18.0
                        override val baseWidth = 164
                        override val baseHeight = 186
                        override val sharedCanonical = true
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                    })
                }
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "$id.bonus",
                    canonical = false,
                    name = "$name Bonus",
                    description = "Extra custom feature",
                    category = FeatureCategory.DUNGEONS,
                )
            },
        )
    }

    @Test
    fun `clickgui provider swap, UI tint, search filter, and column drag work end to end`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("ui-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeProviderModule("acme-dungeons", "Acme Dungeons"), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeProviderModule("odin-map-port", "OdinMap Port"), ModuleChannel.STANDARD_VERIFIED)

        val gui = ClickGuiController(runtime, registry)

        // Toggle Dungeon Map on via left click
        val dungeonRows = gui.rowsForCategory(FeatureCategory.DUNGEONS)
        val mapRow = dungeonRows.first { it.featureId == "dungeon.map" }
        gui.leftClickFeature(mapRow)
        assertEquals(LifecycleState.ENABLED, runtime.featureState("acme-dungeons", "dungeon.map"))

        // Right-click expands inline settings
        gui.rightClickFeature(mapRow)
        assertEquals("acme-dungeons" to "dungeon.map", gui.expandedFeatureKey)

        // Move HUD anchor, then swap provider via inline popover -> anchor preserved
        runtime.updateHudAnchor(HudAnchor("dungeon.map.main", x = 50.0, y = 40.0, scale = 1.3, sharedCanonical = true))
        gui.openProviderSwap("dungeon.map", 282, 104)
        val odinOption = gui.providerPopover!!.options.first { it.moduleId == "odin-map-port" }
        assertNull(gui.selectProviderOption(odinOption))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("odin-map-port", "dungeon.map"))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", "dungeon.map"))
        assertEquals(50.0, runtime.hudAnchor("dungeon.map.main")!!.x)
        assertEquals(1.3, runtime.hudAnchor("dungeon.map.main")!!.scale)

        // General UI tint updates accent & preserves semantic safety colors
        gui.selectAccentColor(0xA371F7)
        gui.setSurfaceTintIntensity(0.42)
        gui.setPanelOpacity(0.88)
        assertEquals(0xFFA371F7.toInt(), runtime.currentTokens().accentColor)
        assertEquals(UiThemeTokens.SEMANTIC_VERIFIED_GREEN, runtime.currentTokens().semanticVerifiedGreen)

        // Search filter narrows rows
        gui.searchQuery = "Stats Bar"
        assertEquals(1, gui.rowsForCategory(FeatureCategory.ECONOMY_HUD).size)
        assertEquals(0, gui.rowsForCategory(FeatureCategory.DUNGEONS).size)

        // Column drag & collapse
        gui.startDraggingColumn(FeatureCategory.DUNGEONS, 60, 50)
        gui.dragColumnTo(120, 90, 1280, 720)
        gui.stopDraggingColumn()
        assertEquals(104, gui.columns.first { it.category == FeatureCategory.DUNGEONS }.x)
        gui.toggleColumnCollapsed(FeatureCategory.DUNGEONS)
        assertTrue(gui.columns.first { it.category == FeatureCategory.DUNGEONS }.collapsed)
    }

    @Test
    fun `hud editor snaps magnetically to margins and center and edits widget via right click menu`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("hud-test"))
        runtime.registerInMemoryModule(makeProviderModule("acme-dungeons", "Acme Dungeons"), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("acme-dungeons", "dungeon.map")

        val hud = HudEditorController(runtime)
        assertTrue(hud.beginDrag(30.0, 30.0))
        // Drag near left/top 18px margin (within 6px snap threshold)
        hud.dragTo(32.0, 33.0, 1280, 720)
        val snapped = runtime.hudAnchor("dungeon.map.main")!!
        assertEquals(18.0, snapped.x)
        assertEquals(18.0, snapped.y)
        assertEquals(2, hud.activeSnapLines.size)
        hud.endDrag()

        // Right-click context menu adjusts scale and hides widget
        val ctx = hud.openContextMenuAt(30.0, 30.0)
        assertNotNull(ctx)
        assertTrue(ctx!!.sharedCanonical)
        hud.setScale("dungeon.map.main", 1.5)
        assertEquals(1.5, runtime.hudAnchor("dungeon.map.main")!!.scale)
        hud.hideWidget("dungeon.map.main")
        assertEquals(1, hud.hiddenCount())
        hud.showAllHidden()
        assertEquals(0, hud.hiddenCount())
    }

    @Test
    fun `modules overlay and security modals enforce alpha gating and git url lookup`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("sec-test"))
        val registry = ModuleRegistryIndex()

        val stdManifest = ModuleManifest(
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
                FeatureDescriptor("acme.other", false, "Other", "Other", FeatureCategory.DUNGEONS),
            ),
        )
        val alphaManifest = ModuleManifest(
            id = "kuudra-bossbar-alpha",
            name = "Kuudra Bossbar Alpha",
            version = SemVer(0, 1, 0),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/kuudra-dev/bossbar",
            license = "MIT",
            entrypoint = "com.kuudra.Alpha",
            alphaMixins = AlphaMixinMetadata(
                targets = listOf("net.minecraft.client.gui.components.BossHealthOverlay"),
                mcVersion = "26.3",
                corePr = "platform-core#142",
                mixinConfig = "kuudra-alpha.mixins.json",
            ),
        )

        val stdRel = RegistryRelease(stdManifest, "a8f3c12000000000000000000000000000000001", ModuleChannel.STANDARD_VERIFIED)
        val alphaRel = RegistryRelease(alphaManifest, "91d4f02000000000000000000000000000000002", ModuleChannel.ALPHA_MIXIN)
        registry.registerRelease(stdRel)
        registry.registerRelease(alphaRel)

        val modules = ModulesOverlayController(runtime, registry)
        modules.searchOrGitUrl = "https://github.com/acme/dungeons"
        assertEquals("acme-dungeons", modules.resolvePastedGitUrl()?.manifest?.id)

        // Alpha URL blocked while unsafeAlphaEnabled = false
        modules.searchOrGitUrl = "https://github.com/kuudra-dev/bossbar"
        assertNull(modules.resolvePastedGitUrl())

        // Standard permission prompt reflects scoped perms and single-feature enable count
        val modals = SecurityModalController("26.3")
        modals.openInstallPrompt(stdRel, requestedFeatureId = "dungeon.map")
        val stdPrompt = modals.activeModal as ActiveSecurityModal.StandardPermissionPrompt
        assertEquals("api.hypixel.net", stdPrompt.networkSummary)
        assertEquals("Write only", stdPrompt.clipboardSummary)
        assertEquals(1, stdPrompt.otherFeaturesCount)

        // Alpha Mixin modal blocks confirm until both unsafeAlphaEnabled and checkbox are enabled
        modals.openInstallPrompt(alphaRel)
        assertFalse(modals.confirmAlphaInstall(unsafeAlphaEnabled = true).allowed)
        modals.toggleAlphaRiskCheckbox()
        assertFalse(modals.confirmAlphaInstall(unsafeAlphaEnabled = false).allowed)
        val ok = modals.confirmAlphaInstall(unsafeAlphaEnabled = true)
        assertTrue(ok.allowed)
        assertTrue(ok.restartRequired)
    }

    @Test
    fun `skyblock state parser helpers and two version sliding window work accurately`() {
        val window = VersionWindowDescriptor("26.3")
        assertTrue(window.isWithinWindow("26.3"))
        assertTrue(window.isWithinWindow("26.4"))
        assertFalse(window.isWithinWindow("26.2"))

        assertEquals("The Catacombs (M7)", FabricSkyblockStateParser.stripFormatting("§cThe Catacombs §7(M7)"))
        assertEquals(SkyblockRarity.MYTHIC, FabricSkyblockStateParser.parseRarityFromLore(listOf("§7Gear Score: 900", "§d§lMYTHIC DUNGEON SWORD")))
        assertEquals(SkyblockRarity.LEGENDARY, FabricSkyblockStateParser.parseRarityFromLore(listOf("§6§lLEGENDARY BOW")))

        val parsedFloor = FabricSkyblockStateParser.parseDungeonFloor(listOf("03/21/26 m42A", "The Catacombs (M7)", "Cleared: 100%"))
        assertEquals("M7", parsedFloor?.first)
        assertEquals(7, parsedFloor?.second)
        assertEquals(true, parsedFloor?.third)

        val world3d = dev.skyblock.platform.fabric.adapter.FabricWorldRenderContext3D(
            dev.skyblock.platform.sdk.Vec3d(0.0, 64.0, 0.0),
            0f,
            cameraYaw = 90f,
            cameraPitch = 0f,
        )
        world3d.drawBlockHighlight(dev.skyblock.platform.sdk.BlockPos3i(1, 64, 1), 0x4400FF00, 0xFF00FF00.toInt(), throughWall = true)
        world3d.drawCircle(dev.skyblock.platform.sdk.Vec3d(0.0, 64.0, 0.0), 5.0, 0xFF55FF55.toInt())
        world3d.drawTracer(dev.skyblock.platform.sdk.Vec3d(10.0, 65.0, 10.0), 0xFFFFAA00.toInt())
        assertTrue(world3d.commands.size >= 4)
    }
}
