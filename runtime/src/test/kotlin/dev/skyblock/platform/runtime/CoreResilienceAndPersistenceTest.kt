package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.DependencyResolver
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleManifest
import dev.skyblock.platform.registry.SemVer
import dev.skyblock.platform.registry.SemVerRange
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TextField
import dev.skyblock.platform.sdk.ToggleField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class CoreResilienceAndPersistenceTest {

    private fun testModule(): SkyblockModule = object : SkyblockModule {
        override val id = "persist-mod"
        override val name = "Persist Mod"
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "persist.demo",
                    canonical = false,
                    name = "Demo Feature",
                    description = "Exercises every config field type",
                    category = FeatureCategory.DUNGEONS,
                    hudAnchors = listOf("persist.demo.hud"),
                )

                override fun configSchema() = ConfigSchema(
                    listOf(
                        ToggleField("flag", "Flag", false),
                        SliderField("scale", "Scale", 1.0, 0.5, 2.0, 0.1),
                        DropdownField("mode", "Mode", listOf("Fast", "Fancy"), "Fast"),
                        ColorField("color", "Color", 0xFF112233.toInt(), allowAlpha = true),
                        KeybindField("key", "Key", -1),
                        TextField("label", "Label", "init"),
                        MultiCheckboxField("checks", "Checks", listOf("A", "B", "C"), setOf("A")),
                        StringListField("items", "Items", listOf("one")),
                        RangeSliderField("range", "Range", DoubleRangeValue(10.0, 20.0), 0.0, 100.0, 1.0),
                    )
                )

                override fun onEnable(context: FeatureContext) {
                    context.onTick { /* no-op */ }
                }
            }
        )
    }

    @Test
    fun `partitioned dependency resolver isolates missing dependency and cycle without dropping healthy modules`() {
        val healthy = ModuleManifest(
            id = "noammaddons",
            name = "NoammAddons",
            version = SemVer(2, 1, 0),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/Noamm9/NoammAddons",
            license = "GPL-3.0",
            entrypoint = "com.noamm.Mod",
        )
        val brokenDep = ModuleManifest(
            id = "acme-dungeons",
            name = "Acme Dungeons",
            version = SemVer(1, 2, 0),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/acme/dungeons",
            license = "MIT",
            entrypoint = "com.acme.Mod",
            dependencies = mapOf("missing-core" to SemVerRange.parse("^2.1")),
        )
        val cycleA = ModuleManifest(
            id = "cycle-a",
            name = "Cycle A",
            version = SemVer(1, 0, 0),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/example/a",
            license = "MIT",
            entrypoint = "com.example.A",
            dependencies = mapOf("cycle-b" to SemVerRange.parse("^1.0")),
        )
        val cycleB = ModuleManifest(
            id = "cycle-b",
            name = "Cycle B",
            version = SemVer(1, 0, 0),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/example/b",
            license = "MIT",
            entrypoint = "com.example.B",
            dependencies = mapOf("cycle-a" to SemVerRange.parse("^1.0")),
        )

        val resolution = DependencyResolver.resolveLoadOrderPartitioned(listOf(brokenDep, cycleA, cycleB, healthy))
        assertEquals(listOf("noammaddons"), resolution.ordered.map { it.id })
        assertTrue(resolution.failures.containsKey("acme-dungeons"))
        assertTrue(resolution.failures.containsKey("cycle-a"))
        assertTrue(resolution.failures.containsKey("cycle-b"))
    }

    @Test
    fun `loadArchivesInOrder isolates missing dependency and corrupt jar while loading healthy sibling jars`(@TempDir tempDir: Path) {
        val coreJar = Path.of(System.getProperty("example.core.jar"))
        val odinJar = Path.of(System.getProperty("example.odin.jar"))
        val corruptJar = tempDir.resolve("corrupt.jar")
        Files.writeString(corruptJar, "not-a-valid-zip-archive")

        val brokenDepJar = tempDir.resolve("broken-dep.jar")
        java.util.jar.JarOutputStream(Files.newOutputStream(brokenDepJar)).use { jos ->
            jos.putNextEntry(java.util.jar.JarEntry("module.toml"))
            jos.write(
                """
                [module]
                id = "broken-addon"
                name = "Broken Addon"
                version = "1.0.0"
                sdk_version = "^1.0"
                repository = "https://github.com/example/broken"
                license = "MIT"
                entrypoint = "com.example.Broken"

                [dependencies]
                "nonexistent-lib" = "^9.0"
                """.trimIndent().toByteArray()
            )
            jos.closeEntry()
        }

        val runtime = PlatformRuntime(tempDir.resolve("resilience"))
        val results = runtime.loadArchivesInOrder(
            listOf(
                corruptJar to ModuleChannel.LOCAL_DEV,
                brokenDepJar to ModuleChannel.LOCAL_DEV,
                odinJar to ModuleChannel.LOCAL_DEV,
                coreJar to ModuleChannel.LOCAL_DEV,
            )
        )

        // Healthy sibling JARs MUST still load cleanly even when broken-addon & corrupt.jar fail!
        assertNotNull(runtime.getModule("community-dungeon-core"))
        assertNotNull(runtime.getModule("odin-map-port"), "Healthy sibling module must load even when another JAR has missing deps or is corrupt")
        assertTrue(results.any { it.moduleId == "odin-map-port" && it.success })
        assertTrue(results.any { it.moduleId == "broken-addon" && !it.success })
        assertTrue(results.any { !it.success && it.moduleId == null })
        assertTrue(runtime.diagnostics().isNotEmpty(), "Failures should surface actionable diagnostics")
        runtime.shutdown()
    }

    @Test
    fun `config persistence saves and restores all field types, hud anchors, profiles, theme tint, and ui prefs across restarts`(@TempDir tempDir: Path) {
        val dataRoot = tempDir.resolve("strata-data")

        val rt1 = PlatformRuntime(dataRoot)
        rt1.registerInMemoryModule(testModule(), ModuleChannel.STANDARD_VERIFIED)
        rt1.enableFeature("persist-mod", "persist.demo")
        val cfg1 = rt1.getFeatureConfig("persist-mod", "persist.demo")!!
        cfg1.set("flag", true)
        cfg1.set("scale", 1.75)
        cfg1.set("mode", "Fancy")
        cfg1.set("color", 0x80AA55FF.toInt())
        cfg1.set("key", 16)
        cfg1.set("label", "Strata!")
        cfg1.set("checks", setOf("A", "C"))
        cfg1.set("items", listOf("alpha", "beta"))
        cfg1.set("range", DoubleRangeValue(15.0, 85.0))
        rt1.updateHudAnchor(HudAnchor("persist.demo.hud", x = 142.0, y = 88.0, scale = 1.4, visible = false, sharedCanonical = false))
        rt1.updateUiTint(GeneralUiTintConfig(accentRgb = 0xA371F7, surfaceTintIntensity = 0.35, panelOpacity = 0.91, tintModuleHuds = false))
        rt1.setUiPreference("clickgui.scale", "0.85")
        rt1.switchProfile("Kuudra")
        rt1.saveConfig()
        rt1.shutdown()

        // Cold restart into a brand new PlatformRuntime pointing at the same dataRoot
        val rt2 = PlatformRuntime(dataRoot)
        assertEquals("Kuudra", rt2.activeProfileName)
        assertEquals(0xA371F7, rt2.currentConfig().accentRgb)
        assertEquals(0.35, rt2.currentConfig().surfaceTintIntensity, 0.001)
        assertEquals(0.91, rt2.currentConfig().panelOpacity, 0.001)
        assertFalse(rt2.currentConfig().tintModuleHuds)
        assertEquals("0.85", rt2.getUiPreference("clickgui.scale"))

        // Switch back to Default where the feature was enabled and configured
        rt2.switchProfile("Default")
        rt2.registerInMemoryModule(testModule(), ModuleChannel.STANDARD_VERIFIED)
        assertEquals(LifecycleState.ENABLED, rt2.featureState("persist-mod", "persist.demo"))

        val cfg2 = rt2.getFeatureConfig("persist-mod", "persist.demo")!!
        assertEquals(true, cfg2.getBoolean("flag"))
        assertEquals(1.75, cfg2.getDouble("scale"), 0.0001)
        assertEquals("Fancy", cfg2.getString("mode"))
        assertEquals(0x80AA55FF.toInt(), cfg2.getColor("color"))
        assertEquals(16, cfg2.getKeybind("key"))
        assertEquals("Strata!", cfg2.getString("label"))
        assertEquals(setOf("A", "C"), cfg2.getStringSet("checks"))
        assertEquals(listOf("alpha", "beta"), cfg2.getStringList("items"))
        assertEquals(DoubleRangeValue(15.0, 85.0), cfg2.getRange("range"))

        val anchor2 = rt2.hudAnchor("persist.demo.hud")!!
        assertEquals(142.0, anchor2.x, 0.001)
        assertEquals(88.0, anchor2.y, 0.001)
        assertEquals(1.4, anchor2.scale, 0.001)
        assertFalse(anchor2.visible)
        rt2.shutdown()
    }

    @Test
    fun `corrupt config file is backed up and recovered cleanly without crashing startup`(@TempDir tempDir: Path) {
        val dataRoot = tempDir.resolve("corrupt-cfg")
        Files.createDirectories(dataRoot)
        Files.writeString(dataRoot.resolve("strata-config.json"), "{ invalid json !!!")

        val rt = PlatformRuntime(dataRoot)
        assertEquals("Default", rt.activeProfileName)
        assertTrue(
            Files.list(dataRoot).use { s -> s.anyMatch { it.fileName.toString().startsWith("strata-config.json.corrupt") } },
            "Corrupt config should be backed up before reset",
        )
        assertTrue(rt.diagnostics().any { it.title.contains("config", ignoreCase = true) })
        rt.shutdown()
    }

    @Test
    fun `feature boundary tracks rolling average, peak execution time, call count, and crash count`(@TempDir tempDir: Path) {
        val rt = PlatformRuntime(tempDir.resolve("profiler"))
        rt.registerInMemoryModule(testModule(), ModuleChannel.STANDARD_VERIFIED)
        rt.enableFeature("persist-mod", "persist.demo")

        val key = FeatureKey("persist-mod", "persist.demo")
        repeat(5) {
            rt.boundary.execute(key, "tick") {
                var sum = 0L
                for (i in 1..2000) sum += i
                sum
            }
        }

        val snap = rt.boundary.healthSnapshot(key)
        assertEquals(5L, snap.totalCalls)
        assertTrue(snap.peakExecutionMs >= snap.avgExecutionMs)
        assertTrue(snap.avgExecutionMs >= 0.0)
        assertEquals(0, snap.crashCount)

        rt.boundary.execute(key, "boom") { error("simulated boom") }
        val crashed = rt.boundary.healthSnapshot(key)
        assertEquals(LifecycleState.CRASHED_PAUSED, crashed.state)
        assertEquals(1, crashed.crashCount)
        rt.shutdown()
    }
}
