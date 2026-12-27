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

class RaijinBrandingAndCommandsTest {

    @Test
    fun `raijin primary command and sbplatform legacy alias dispatch all subcommands identically`() {
        val invoked = mutableListOf<String>()
        val dispatcher = CommandDispatcher<Unit>()
        RaijinBrand.registerClientCommands(
            dispatcher = dispatcher,
            literal = { name -> LiteralArgumentBuilder.literal(name) },
            actions = RaijinCommandActions(
                openClickGui = { invoked.add("gui") },
                openHudEditor = { invoked.add("hud") },
                openModules = { invoked.add("modules") },
                toggleDevOverlay = { invoked.add("dev") },
                reloadActiveDevModule = { invoked.add("reload") },
            ),
        )

        val expectedSequence = listOf("gui", "gui", "hud", "modules", "dev", "reload")
        for (root in listOf("raijin", "sbplatform")) {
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
    fun `chat prefix formatting rewrites Platform prefix to Raijin while preserving module prefixes`() {
        assertEquals(
            "[Raijin] dungeon.map paused due to NullPointerException (swept 2 resources)",
            RaijinBrand.formatChatMessage("[Platform] dungeon.map paused due to NullPointerException (swept 2 resources)"),
        )
        assertEquals(
            "[acme-dungeons] Score hit 300",
            RaijinBrand.formatChatMessage("[acme-dungeons] Score hit 300"),
        )
        assertEquals(
            "Plain message",
            RaijinBrand.formatChatMessage("Plain message"),
        )
    }

    @Test
    fun `builtin core module preserves technical id while using Raijin display branding`() {
        val core = BuiltinCoreModule()
        assertEquals("raijin-core", core.id)
        assertEquals("Raijin Core", core.name)
        assertEquals("Raijin ClickGUI", RaijinBrand.CLICKGUI_TITLE)
        assertEquals("Raijin HUD Editor", RaijinBrand.HUD_EDITOR_TITLE)
    }

    @Test
    fun `fabric mod metadata, lang keys, and icon resource are wired with Raijin branding`() {
        val cl = RaijinBrandingAndCommandsTest::class.java.classLoader
        val modJson = cl.getResourceAsStream("fabric.mod.json")?.bufferedReader()?.readText()
        assertNotNull(modJson, "fabric.mod.json must exist on test classpath")
        assertTrue(modJson!!.contains("\"id\": \"raijin\""), "Mod ID must be raijin")
        assertTrue(modJson.contains("\"name\": \"Raijin\""))
        assertTrue(modJson.contains("\"description\": \"Your home for everything SkyBlock.\""))
        assertTrue(modJson.contains("\"icon\": \"assets/raijin/icon.png\""))
        assertTrue(modJson.contains("\"raijin.mixins.json\""))

        val iconStream = cl.getResourceAsStream("assets/raijin/icon.png")
        assertNotNull(iconStream, "Fabric mod icon.png must exist at assets/raijin/icon.png")
        val iconBytes = iconStream!!.readBytes()
        assertTrue(iconBytes.size > 1000 && iconBytes[0] == 0x89.toByte() && iconBytes[1] == 'P'.code.toByte())

        val langJson = cl.getResourceAsStream("assets/raijin/lang/en_us.json")?.bufferedReader()?.readText()
        assertNotNull(langJson, "en_us.json must exist for Raijin keybind localization")
        assertTrue(langJson!!.contains("\"key.category.raijin.platform\": \"Raijin\""))
        assertTrue(langJson.contains("\"key.raijin.open_gui\": \"Open Raijin ClickGUI\""))
    }

    @Test
    fun `ui renderers emit Raijin branding across ClickGUI, Modules, Security, HUD Editor, and Dev Overlay`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("brand-ui-test"))
        val registry = ModuleRegistryIndex()
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("raijin-core", "hud.stats_bar")

        val gui = ClickGuiController(runtime, registry)
        val modules = ModulesOverlayController(runtime, registry)
        val modals = SecurityModalController("26.3")
        val hud = HudEditorController(runtime)
        val dev = DevOverlayController(runtime) { 49152 }.also { it.visible = true }

        val clickRenderer = ClickGuiRenderer(gui, modules, modals, "26.3", {}, { _, _ -> })

        // 1. ClickGUI bottom dock search placeholder
        val dockCanvas = TextRecordingCanvas()
        clickRenderer.render(dockCanvas, 960, 540, 0, 0)
        assertTrue(dockCanvas.texts.any { it.contains("Search Raijin") }, "Expected 'Search Raijin...' in dock, saw: ${dockCanvas.texts}")

        // 2. Modules overlay keeps clean Raijin sidebar branding without cluttered version header
        gui.modulesOverlayOpen = true
        val modCanvas = TextRecordingCanvas()
        clickRenderer.render(modCanvas, 960, 540, 0, 0)
        assertTrue(modCanvas.texts.any { it == "Raijin" }, "Expected Raijin sidebar branding in Modules view, saw: ${modCanvas.texts}")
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
        assertTrue(stdCanvas.texts.any { it.contains("Raijin sandbox") }, "Expected 'Raijin sandbox' in standard modal, saw: ${stdCanvas.texts}")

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
                    corePr = "raijin-core#142",
                    mixinConfig = "kuudra-alpha.mixins.json",
                ),
            ),
            commitSha = "91d4f02000000000000000000000000000000002",
            channel = ModuleChannel.ALPHA_MIXIN,
        )
        modals.openInstallPrompt(alphaRelease)
        val alphaCanvas = TextRecordingCanvas()
        clickRenderer.render(alphaCanvas, 960, 540, 0, 0)
        assertTrue(alphaCanvas.texts.any { it.contains("Bypasses Raijin sandbox") }, "Expected 'Bypasses Raijin sandbox' in alpha modal, saw: ${alphaCanvas.texts}")
        modals.dismiss()

        // 5. HUD Editor bottom bar branding
        val hudCanvas = TextRecordingCanvas()
        HudEditorRenderer(runtime, hud).render(hudCanvas, 960, 540, 0, 0)
        assertTrue(hudCanvas.texts.any { it.contains("Raijin HUD") }, "Expected 'Raijin HUD' in HUD editor bar, saw: ${hudCanvas.texts}")

        // 6. Dev Overlay header branding
        runtime.boundary.execute(FeatureKey("raijin-core", "hud.stats_bar"), "tick") {
            throw IllegalStateException("Test fault")
        }
        val devCanvas = TextRecordingCanvas()
        DevOverlayRenderer(dev).render(devCanvas, 960, 540, runtime.currentTokens())
        assertTrue(devCanvas.texts.any { it.startsWith("Raijin Dev (") }, "Expected 'Raijin Dev (...)' in dev diagnostics, saw: ${devCanvas.texts}")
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
