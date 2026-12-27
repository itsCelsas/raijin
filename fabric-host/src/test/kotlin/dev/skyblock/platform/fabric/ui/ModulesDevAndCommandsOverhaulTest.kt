package dev.skyblock.platform.fabric.ui

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.fabric.RaijinBrand
import dev.skyblock.platform.fabric.RaijinCommandActions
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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ModulesDevAndCommandsOverhaulTest {

    @Test
    fun `security modal surfaces websocket domains alongside http, chat, and clipboard permissions`() {
        val manifest = ModuleManifest(
            id = "noammaddons",
            name = "NoammAddons",
            version = SemVer(2, 1, 0),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/Noamm9/NoammAddons",
            license = "GPL-3.0",
            entrypoint = "com.noamm.Mod",
            permissions = PermissionManifest(
                httpDomains = listOf("api.hypixel.net", "moulberry.codes"),
                websocketDomains = listOf("ws.noamm.org"),
                clipboard = setOf(ClipboardPermission.WRITE),
                chat = setOf("chat.send.party"),
            ),
        )
        val rel = RegistryRelease(manifest, "1234567890abcdef", ModuleChannel.STANDARD_VERIFIED)
        val modals = SecurityModalController("26.3")
        modals.openInstallPrompt(rel)

        val prompt = modals.activeModal as ActiveSecurityModal.StandardPermissionPrompt
        assertTrue(prompt.networkSummary.contains("api.hypixel.net"))
        assertEquals("ws.noamm.org", prompt.websocketSummary)
    }

    @Test
    fun `modules overlay summarizes permissions audit and dev console formats copyable crash reports`(@TempDir tempDir: Path) {
        val rt = PlatformRuntime(tempDir.resolve("mod-dev-test"))
        rt.registerInMemoryModule(
            BuiltinCoreModule(),
            ModuleChannel.STANDARD_VERIFIED,
            permissions = PermissionManifest(
                httpDomains = listOf("api.hypixel.net"),
                websocketDomains = listOf("ws.example.org"),
                chat = setOf("chat.send.party"),
                clipboard = setOf(ClipboardPermission.WRITE),
            ),
        )
        rt.enableFeature("platform-core", "hud.stats_bar")

        val mods = ModulesOverlayController(rt, ModuleRegistryIndex())
        val row = mods.installedRows().first { it.record.manifest.id == "platform-core" }
        val permSummary = mods.formatPermissionAudit(row.record)
        assertTrue(permSummary.contains("api.hypixel.net"))
        assertTrue(permSummary.contains("ws.example.org"))
        assertTrue(permSummary.contains("party"))

        // Trigger a feature crash and verify copyable crash trace formatting & profiler reset
        rt.boundary.execute(FeatureKey("platform-core", "hud.stats_bar"), "render") {
            throw IllegalStateException("Simulated HUD failure")
        }
        val dev = DevOverlayController(rt) { 45123 }
        val snap = dev.snapshot()
        assertTrue(snap.diagnostics.isNotEmpty())
        val report = dev.formatCrashReport(snap.diagnostics.first())
        assertTrue(report.contains("platform-core"))
        assertTrue(report.contains("Simulated HUD failure"))
        assertTrue(report.contains("IllegalStateException"))

        dev.resetProfiler()
        assertEquals(0L, dev.snapshot().featureHealth.first().totalCalls)
        rt.shutdown()
    }

    @Test
    fun `raijin commands support help, status, save, profile switching, and targeted reload on both roots`() {
        val events = mutableListOf<String>()
        val dispatcher = CommandDispatcher<Unit>()
        RaijinBrand.registerClientCommands(
            dispatcher = dispatcher,
            literal = { name -> LiteralArgumentBuilder.literal(name) },
            argument = { name, type -> RequiredArgumentBuilder.argument(name, type) },
            actions = RaijinCommandActions(
                openClickGui = { events.add("gui") },
                openHudEditor = { events.add("hud") },
                openModules = { events.add("modules") },
                toggleDevOverlay = { events.add("dev") },
                reloadActiveDevModule = { events.add("reload") },
                showHelp = { events.add("help") },
                showStatus = { events.add("status") },
                saveConfig = { events.add("save") },
                switchProfile = { p -> events.add("profile:$p") },
                reloadModuleById = { id -> events.add("reload:$id") },
                profileSuggestions = { listOf("M7", "Default", "Kuudra") },
                moduleIdSuggestions = { listOf("noammaddons", "platform-core") },
            ),
        )

        for (root in listOf("raijin", "sbplatform")) {
            events.clear()
            assertEquals(1, dispatcher.execute("$root help", Unit))
            assertEquals(1, dispatcher.execute("$root status", Unit))
            assertEquals(1, dispatcher.execute("$root save", Unit))
            assertEquals(1, dispatcher.execute("$root profile use Kuudra", Unit))
            assertEquals(1, dispatcher.execute("$root reload noammaddons", Unit))
            assertEquals(
                listOf("help", "status", "save", "profile:Kuudra", "reload:noammaddons"),
                events,
            )
        }
    }
}
