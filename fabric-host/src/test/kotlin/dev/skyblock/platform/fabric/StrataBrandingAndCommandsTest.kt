package dev.skyblock.platform.fabric

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.skyblock.platform.fabric.ui.ClickGuiController
import dev.skyblock.platform.fabric.ui.ClickGuiRenderer
import dev.skyblock.platform.fabric.ui.DevOverlayController
import dev.skyblock.platform.fabric.ui.DevOverlayRenderer
import dev.skyblock.platform.fabric.ui.HudEditorController
import dev.skyblock.platform.fabric.ui.HudEditorRenderer
import dev.skyblock.platform.fabric.ui.ModulesOverlayController
import dev.skyblock.platform.fabric.ui.SecurityModalController
import dev.skyblock.platform.fabric.ui.UiCanvas
import dev.skyblock.platform.registry.AlphaMixinMetadata
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleManifest
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.registry.SemVer
import dev.skyblock.platform.registry.SemVerRange
import dev.skyblock.platform.runtime.FeatureKey
import dev.skyblock.platform.runtime.PlatformRuntime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class StrataBrandingAndCommandsTest {

    @Test
    fun `strata primary command and sbplatform legacy alias dispatch all subcommands identically`() {
        val invoked = mutableListOf<String>()
        val dispatcher = CommandDispatcher<Unit>()
        StrataBrand.registerClientCommands(
            dispatcher = dispatcher,
            literal = { name -> LiteralArgumentBuilder.literal(name) },
            actions = StrataCommandActions(
                openClickGui = { invoked.add("gui") },
                openHudEditor = { invoked.add("hud") },
                openModules = { invoked.add("modules") },
                toggleDevOverlay = { invoked.add("dev") },
                reloadActiveDevModule = { invoked.add("reload") },
            ),
        )

        val expectedSequence = listOf("gui", "gui", "hud", "modules", "dev", "reload")
        for (root in listOf("strata", "sbplatform")) {
            invoked.clear()
            assertEquals(1, dispatcher.execute(root, Unit))
            assertEquals(1, dispatcher.execute("$root gui", Unit))
            assertEquals(1, dispatcher.execute("$root hud", Unit))
            assertEquals(1, dispatcher.execute("$root modules", Unit))
            assertEquals(1, dispatcher.execute("$root dev", Unit))
            assertEquals(1, dispatcher.execute("$root reload", Unit))
            assertEquals(expectedSequence, invoked, "Command tree mismatch for /$root")
        }
    }

    @Test
    fun `chat prefix formatting rewrites Platform prefix to Strata while preserving module prefixes`() {
        assertEquals(
            "[Strata] dungeon.map paused due to NullPointerException (swept 2 resources)",
            StrataBrand.formatChatMessage("[Platform] dungeon.map paused due to NullPointerException (swept 2 resources)"),
        )
        assertEquals(
            "[acme-dungeons] Score hit 300",
            StrataBrand.formatChatMessage("[acme-dungeons] Score hit 300"),
        )
        assertEquals(
            "Plain message",
            StrataBrand.formatChatMessage("Plain message"),
        )
    }

    @Test
    fun `builtin core module preserves technical id while using Strata display branding`() {
        val core = BuiltinCoreModule()
        assertEquals("platform-core", core.id)
        assertEquals("Strata Core", core.name)
        assertEquals("Strata ClickGUI", StrataBrand.CLICKGUI_TITLE)
        assertEquals("Strata HUD Editor", StrataBrand.HUD_EDITOR_TITLE)
    }

    @Test
    fun `fabric mod metadata, lang keys, and icon resource are wired with Strata branding`() {
        val cl = StrataBrandingAndCommandsTest::class.java.classLoader
        val modJson = cl.getResourceAsStream("fabric.mod.json")?.bufferedReader()?.readText()
        assertNotNull(modJson, "fabric.mod.json must exist on test classpath")
        assertTrue(modJson!!.contains("\"id\": \"skyblock-platform\""), "Mod ID must remain skyblock-platform")
        assertTrue(modJson.contains("\"name\": \"Strata\""))
        assertTrue(modJson.contains("\"description\": \"One host. Sandboxed SkyBlock modules.\""))
        assertTrue(modJson.contains("\"icon\": \"assets/skyblock-platform/icon.png\""))
        assertTrue(modJson.contains("\"skyblock-platform.mixins.json\""))

        val iconStream = cl.getResourceAsStream("assets/skyblock-platform/icon.png")
        assertNotNull(iconStream, "Fabric mod icon.png must exist at assets/skyblock-platform/icon.png")
        val iconBytes = iconStream!!.readBytes()
        assertTrue(iconBytes.size > 1000 && iconBytes[0] == 0x89.toByte() && iconBytes[1] == 'P'.code.toByte())

        val langJson = cl.getResourceAsStream("assets/skyblock-platform/lang/en_us.json")?.bufferedReader()?.readText()
        assertNotNull(langJson, "en_us.json must exist for Strata keybind localization")
        assertTrue(langJson!!.contains("\"key.category.skyblock-platform.platform\": \"Strata\""))
        assertTrue(langJson.contains("\"key.skyblock_platform.open_gui\": \"Open Strata ClickGUI\""))
    }

    @Test
    fun `ui renderers emit Strata branding across ClickGUI, Modules, Security, HUD Editor, and Dev Overlay`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("brand-ui-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("platform-core", "hud.stats_bar")

        val gui = ClickGuiController(runtime, registry)
        val modules = ModulesOverlayController(runtime, registry)
        val modals = SecurityModalController("26.3")
        val hud = HudEditorController(runtime)
        val dev = DevOverlayController(runtime) { 49152 }.also { it.visible = true }

        val clickRenderer = ClickGuiRenderer(gui, modules, modals, "26.3", {}, { _, _ -> })

        // 1. ClickGUI bottom dock search placeholder
        val dockCanvas = TextRecordingCanvas()
        clickRenderer.render(dockCanvas, 960, 540, 0, 0)
        assertTrue(dockCanvas.texts.any { it.contains("Search Strata") }, "Expected 'Search Strata...' in dock, saw: ${dockCanvas.texts}")

        // 2. Modules overlay keeps clean Strata sidebar branding without cluttered version header
        gui.modulesOverlayOpen = true
        val modCanvas = TextRecordingCanvas()
        clickRenderer.render(modCanvas, 960, 540, 0, 0)
        assertTrue(modCanvas.texts.any { it == "Strata" }, "Expected Strata sidebar branding in Modules view, saw: ${modCanvas.texts}")
        assertTrue(modCanvas.texts.any { it == "Modules" }, "Expected Modules title, saw: ${modCanvas.texts}")
        gui.modulesOverlayOpen = false

        // 3. Standard security modal branding
        val stdRelease = RegistryRelease(
            manifest = ModuleManifest(
                id = "acme-dungeons",
                name = "Acme Dungeons",
                version = SemVer(1, 0, 0),
                sdkVersion = SemVerRange.parse("^1.0"),
                repository = "https://github.com/acme/dungeons",
                license = "MIT",
                entrypoint = "com.acme.Mod",
            ),
            commitSha = "a8f3c12000000000000000000000000000000001",
            channel = ModuleChannel.STANDARD_VERIFIED,
        )
        modals.openInstallPrompt(stdRelease)
        val stdCanvas = TextRecordingCanvas()
        clickRenderer.render(stdCanvas, 960, 540, 0, 0)
        assertTrue(stdCanvas.texts.any { it.contains("Strata sandbox") }, "Expected 'Strata sandbox' in standard modal, saw: ${stdCanvas.texts}")

        // 4. Alpha security modal branding
        val alphaRelease = RegistryRelease(
            manifest = ModuleManifest(
                id = "kuudra-alpha",
                name = "Kuudra Alpha",
                version = SemVer(0, 1, 0),
                sdkVersion = SemVerRange.parse("^1.0"),
                repository = "https://github.com/kuudra-dev/alpha",
                license = "MIT",
                entrypoint = "com.kuudra.Alpha",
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
        modals.openInstallPrompt(alphaRelease)
        val alphaCanvas = TextRecordingCanvas()
        clickRenderer.render(alphaCanvas, 960, 540, 0, 0)
        assertTrue(alphaCanvas.texts.any { it.contains("Bypasses Strata sandbox") }, "Expected 'Bypasses Strata sandbox' in alpha modal, saw: ${alphaCanvas.texts}")
        modals.dismiss()

        // 5. HUD Editor bottom bar branding
        val hudCanvas = TextRecordingCanvas()
        HudEditorRenderer(runtime, hud).render(hudCanvas, 960, 540, 0, 0)
        assertTrue(hudCanvas.texts.any { it.contains("Strata HUD") }, "Expected 'Strata HUD' in HUD editor bar, saw: ${hudCanvas.texts}")

        // 6. Dev Overlay header branding
        runtime.boundary.execute(FeatureKey("platform-core", "hud.stats_bar"), "tick") {
            throw IllegalStateException("Test fault")
        }
        val devCanvas = TextRecordingCanvas()
        DevOverlayRenderer(dev).render(devCanvas, 960, 540, runtime.currentTokens())
        assertTrue(devCanvas.texts.any { it.startsWith("Strata Dev (") }, "Expected 'Strata Dev (...)' in dev diagnostics, saw: ${devCanvas.texts}")
    }

    private class TextRecordingCanvas : UiCanvas {
        val texts = mutableListOf<String>()
        override val pixelDensity: Int = 2
        override fun withPhysicalPixels(block: () -> Unit) = block()
        override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
        override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
        override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {
            texts.add(text)
        }
        override fun measureText(text: String, scale: Float): Int = (text.length * 6 * scale).toInt()
        override fun lineHeight(scale: Float): Int = (9 * scale).toInt().coerceAtLeast(6)
        override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
        override fun popScissor() {}
    }
}
