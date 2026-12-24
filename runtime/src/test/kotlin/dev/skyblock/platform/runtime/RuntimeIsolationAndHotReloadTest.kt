package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleTomlParser
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.ToggleField
import dev.skyblock.platform.sdk.UiThemeTokens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import javax.tools.ToolProvider

class RuntimeIsolationAndHotReloadTest {

    private fun compileJavaToJar(
        tempDir: Path,
        jarName: String,
        sources: Map<String, String>,
        moduleToml: String,
        extraClasspath: List<Path> = emptyList(),
    ): Path {
        val srcRoot = tempDir.resolve("src-$jarName")
        val classesRoot = tempDir.resolve("classes-$jarName")
        Files.createDirectories(srcRoot)
        Files.createDirectories(classesRoot)

        val javaFiles = sources.map { (relPath, code) ->
            val file = srcRoot.resolve(relPath)
            Files.createDirectories(file.parent)
            Files.writeString(file, code)
            file.toFile()
        }

        val compiler = ToolProvider.getSystemJavaCompiler()
        val cp = (listOf(System.getProperty("java.class.path")) + extraClasspath.map { it.toString() })
            .joinToString(java.io.File.pathSeparator)

        val args = listOf("-cp", cp, "-d", classesRoot.toString()) + javaFiles.map { it.absolutePath }
        val exitCode = compiler.run(null, null, null, *args.toTypedArray())
        assertEquals(0, exitCode, "Failed to compile test fixture $jarName")

        val jarPath = tempDir.resolve("$jarName.jar")
        JarOutputStream(Files.newOutputStream(jarPath)).use { jos ->
            jos.putNextEntry(JarEntry("module.toml"))
            jos.write(moduleToml.toByteArray())
            jos.closeEntry()

            Files.walk(classesRoot).filter { Files.isRegularFile(it) }.forEach { file ->
                val rel = classesRoot.relativize(file).toString().replace('\\', '/')
                jos.putNextEntry(JarEntry(rel))
                jos.write(Files.readAllBytes(file))
                jos.closeEntry()
            }
        }
        return jarPath
    }

    @Test
    fun `isolated classloader hot reload restores config, sweeps leaked resources, and blocks sandbox violations`(@TempDir tempDir: Path) {
        val libToml = """
            [module]
            id = "test-core-lib"
            name = "Test Core Lib"
            version = "2.1.0"
            sdk_version = "^1.0"
            repository = "https://github.com/test/core-lib"
            license = "MIT"
            entrypoint = "test.lib.CoreLibModule"

            [exports]
            packages = ["test.lib.api"]
        """.trimIndent()

        val libJar = compileJavaToJar(
            tempDir,
            "test-core-lib",
            mapOf(
                "test/lib/api/DungeonMath.java" to """
                    package test.lib.api;
                    public final class DungeonMath {
                        public static int score(int rooms) { return rooms * 10; }
                    }
                """.trimIndent(),
                "test/lib/internal/SecretHelper.java" to """
                    package test.lib.internal;
                    public final class SecretHelper {
                        public static String secret() { return "private"; }
                    }
                """.trimIndent(),
                "test/lib/CoreLibModule.java" to """
                    package test.lib;
                    import dev.skyblock.platform.sdk.SkyblockModule;
                    public final class CoreLibModule implements SkyblockModule {
                        @Override public String getId() { return "test-core-lib"; }
                        @Override public String getName() { return "Test Core Lib"; }
                        @Override public String getVersion() { return "2.1.0"; }
                    }
                """.trimIndent(),
            ),
            libToml,
        )

        val modToml = """
            [module]
            id = "test-feature-mod"
            name = "Test Feature Mod"
            version = "1.0.0"
            sdk_version = "^1.0"
            repository = "https://github.com/test/feature-mod"
            license = "MIT"
            entrypoint = "test.mod.DemoModule"

            [dependencies]
            "test-core-lib" = "^2.1"

            [[features]]
            id = "dungeon.map"
            canonical = true
            name = "Demo Map"
            description = "Demo map feature"
            category = "DUNGEONS"
            hud_anchors = ["dungeon.map.main"]
        """.trimIndent()

        fun makeModSource(versionTag: String, includeSandboxViolation: Boolean = false): String = """
            package test.mod;
            import dev.skyblock.platform.sdk.*;
            import test.lib.api.DungeonMath;
            import java.util.*;

            public final class DemoModule implements SkyblockModule {
                @Override public String getId() { return "test-feature-mod"; }
                @Override public String getName() { return "Test Feature Mod"; }
                @Override public String getVersion() { return "1.0.0"; }
                @Override public List<SkyblockFeature> features() {
                    return List.of(new DemoMapFeature());
                }

                public static final class DemoMapFeature implements SkyblockFeature {
                    @Override public FeatureDescriptor getDescriptor() {
                        return new FeatureDescriptor(
                            "dungeon.map", true, "Demo Map", "Demo", FeatureCategory.DUNGEONS,
                            List.of("dungeon.map.main"), Set.of(), null
                        );
                    }
                    @Override public ConfigSchema configSchema() {
                        return new ConfigSchema(List.of(
                            new SliderField("scale", "Scale", 1.0, 0.5, 2.0, 0.05, "x", "")
                        ));
                    }
                    @Override public void onEnable(FeatureContext ctx) {
                        ${if (includeSandboxViolation) "try { java.nio.file.Files.readString(java.nio.file.Path.of(\"x\")); } catch (Exception ignored) {}" else ""}
                        int computed = DungeonMath.score(30);
                        ctx.onTick(t -> {
                            ctx.getChat().displayLocalMessage("$versionTag:" + computed + ":" + ctx.getConfig().getDouble("scale", 1.0));
                        });
                    }
                }
            }
        """.trimIndent()

        val modV1Jar = compileJavaToJar(
            tempDir,
            "mod-v1",
            mapOf("test/mod/DemoModule.java" to makeModSource("v1")),
            modToml,
            extraClasspath = listOf(libJar),
        )

        val localChatLog = mutableListOf<String>()
        val runtime = PlatformRuntime(
            dataRoot = tempDir.resolve("runtime-data"),
            localChatSink = { localChatLog.add(it) },
        )

        // Load library then feature module (single-feature install leaves others off)
        assertTrue(runtime.loadModuleFromArchive(libJar, ModuleChannel.LOCAL_DEV).success)
        assertTrue(runtime.loadModuleFromArchive(modV1Jar, ModuleChannel.LOCAL_DEV).success)

        // Verify non-exported package is blocked by isolated ClassLoader
        val modClassLoader = runtime.classLoaderFor("test-feature-mod")!!
        var internalBlocked = false
        try {
            modClassLoader.loadClass("test.lib.internal.SecretHelper")
        } catch (_: ClassNotFoundException) {
            internalBlocked = true
        }
        assertTrue(internalBlocked, "Non-exported library package must NOT be visible to dependent modules")

        // Enable feature, tweak config, tick
        runtime.enableFeature("test-feature-mod", "dungeon.map")
        runtime.setFeatureConfig("test-feature-mod", "dungeon.map", "scale", 1.45)
        runtime.tick(1L)
        assertEquals("v1:300:1.45", localChatLog.last())

        // Start localhost hot-reload server and trigger v2 reload
        val modV2Jar = compileJavaToJar(
            tempDir,
            "mod-v2",
            mapOf("test/mod/DemoModule.java" to makeModSource("v2")),
            modToml,
            extraClasspath = listOf(libJar),
        )

        val hotReloadServer = HotReloadServer(runtime)
        hotReloadServer.start()
        try {
            val client = HotReloadClient(port = hotReloadServer.port, token = hotReloadServer.authToken)
            val reloadReply = client.triggerReload("test-feature-mod", modV2Jar)
            assertTrue(reloadReply.success, "Hot reload should succeed: $reloadReply")
            assertTrue(reloadReply.durationMs >= 0)

            val newClassLoader = runtime.classLoaderFor("test-feature-mod")!!
            assertNotEquals(modClassLoader, newClassLoader, "Hot reload must construct a fresh ClassLoader")

            // Persisted config value 1.45 must survive hot reload and v2 must be running!
            runtime.tick(2L)
            assertEquals("v2:300:1.45", localChatLog.last())

            // Now try hot reloading a sandbox-violating v3 archive in local dev mode
            val modV3BadJar = compileJavaToJar(
                tempDir,
                "mod-v3-bad",
                mapOf("test/mod/DemoModule.java" to makeModSource("v3", includeSandboxViolation = true)),
                modToml,
                extraClasspath = listOf(libJar),
            )
            val badReply = client.triggerReload("test-feature-mod", modV3BadJar)
            assertFalse(badReply.success, "Local dev hot reload MUST still enforce bytecode sandbox")
            assertTrue(runtime.diagnostics().any { it.kind == DiagnosticKind.SANDBOX_VIOLATION })
        } finally {
            hotReloadServer.stop()
        }
    }

    @Test
    fun `crash isolation trips only failing feature, sweeps resources, and preserves sibling features`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(dataRoot = tempDir.resolve("crash-data"))
        var mapTicks = 0
        var sweptResourceReleased = false
        var shouldCrash = true

        val mapFeature = object : SkyblockFeature {
            override val descriptor = FeatureDescriptor(
                id = "dungeon.map",
                canonical = true,
                name = "Dungeon Map",
                description = "Map",
                category = FeatureCategory.DUNGEONS,
                hudAnchors = listOf("dungeon.map.main"),
            )
            override fun onEnable(context: FeatureContext) {
                context.onTick { mapTicks++ }
            }
        }

        val calloutFeature = object : SkyblockFeature {
            override val descriptor = FeatureDescriptor(
                id = "acme-dungeons.score_callout",
                canonical = false,
                name = "300 Score Callout",
                description = "Callout",
                category = FeatureCategory.DUNGEONS,
            )
            override fun onEnable(context: FeatureContext) {
                context.trackResource("gpu-buffer") { sweptResourceReleased = true }
                context.hooks.onIncomingChat { _ ->
                    if (shouldCrash) throw NullPointerException("Cannot invoke DungeonRoom.getSecrets() because room is null")
                    dev.skyblock.platform.sdk.ChatInterceptResult.Pass
                }
            }
        }

        val module = object : SkyblockModule {
            override val id = "acme-dungeons"
            override val name = "Acme Dungeons"
            override val version = "1.2.0"
            override fun features() = listOf(mapFeature, calloutFeature)
        }

        runtime.registerInMemoryModule(module, ModuleChannel.LOCAL_DEV)
        runtime.enableFeature("acme-dungeons", "dungeon.map")
        runtime.enableFeature("acme-dungeons", "acme-dungeons.score_callout")

        // Trigger crash in calloutFeature during chat dispatch
        runtime.dispatchIncomingChat(ChatMessage("[BOSS] Maxor: I'm ready", "[BOSS] Maxor: I'm ready"))

        assertEquals(LifecycleState.CRASHED_PAUSED, runtime.featureState("acme-dungeons", "acme-dungeons.score_callout"))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("acme-dungeons", "dungeon.map"))
        assertTrue(sweptResourceReleased, "Crash circuit breaker must sweep owned resources")
        assertTrue(runtime.diagnostics().any { it.kind == DiagnosticKind.FEATURE_CRASH && it.sweptResources >= 2 })

        // Sibling feature keeps ticking unaffected
        runtime.tick(1L)
        assertEquals(1, mapTicks)

        // Fixing code & retrying resets the circuit breaker
        shouldCrash = false
        runtime.retryCrashedFeature("acme-dungeons", "acme-dungeons.score_callout")
        assertEquals(LifecycleState.ENABLED, runtime.featureState("acme-dungeons", "acme-dungeons.score_callout"))
    }

    @Test
    fun `canonical slot provider switching preserves shared HUD anchor and UI tint propagates to modules`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(dataRoot = tempDir.resolve("slot-data"))
        val observedTokens = mutableListOf<UiThemeTokens>()

        fun makeMapProvider(modId: String, modName: String): SkyblockModule = object : SkyblockModule {
            override val id = modId
            override val name = modName
            override val version = "1.0.0"
            override fun features() = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "dungeon.map",
                        canonical = true,
                        name = "$modName Map",
                        description = "Map",
                        category = FeatureCategory.DUNGEONS,
                        hudAnchors = listOf("dungeon.map.main"),
                    )
                    override fun onEnable(context: FeatureContext) {
                        context.onThemeChanged { observedTokens.add(it) }
                        context.registerHudWidget(object : HudWidget {
                            override val anchorKey = "dungeon.map.main"
                            override val displayName = "Dungeon Map"
                            override val defaultX = 10.0
                            override val defaultY = 10.0
                            override val baseWidth = 164
                            override val baseHeight = 186
                            override val sharedCanonical = true
                            override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                        })
                    }
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "$modId.extra",
                        canonical = false,
                        name = "Extra Feature",
                        description = "Should remain disabled by default",
                        category = FeatureCategory.DUNGEONS,
                    )
                },
            )
        }

        runtime.registerInMemoryModule(makeMapProvider("acme-dungeons", "Acme Dungeons"), ModuleChannel.STANDARD_VERIFIED)
        runtime.registerInMemoryModule(makeMapProvider("odin-map-port", "OdinMap Port"), ModuleChannel.STANDARD_VERIFIED)

        // Enabling one feature leaves sibling features off by default
        runtime.enableFeature("acme-dungeons", "dungeon.map")
        assertEquals(LifecycleState.ENABLED, runtime.featureState("acme-dungeons", "dungeon.map"))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", "acme-dungeons.extra"))

        // Move and scale shared HUD anchor
        runtime.updateHudAnchor(HudAnchor("dungeon.map.main", x = 42.0, y = 24.0, scale = 1.25, sharedCanonical = true))

        // Switch canonical slot provider from Acme -> Odin
        runtime.switchCanonicalProvider("dungeon.map", "odin-map-port")
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", "dungeon.map"))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("odin-map-port", "dungeon.map"))
        assertEquals("odin-map-port", runtime.activeProviderForSlot("dungeon.map"))

        // Shared HUD anchor is preserved intact!
        val preserved = runtime.hudAnchor("dungeon.map.main")!!
        assertEquals(42.0, preserved.x)
        assertEquals(24.0, preserved.y)
        assertEquals(1.25, preserved.scale)

        // General UI Tint update propagates to active module listeners
        runtime.updateUiTint(GeneralUiTintConfig(accentRgb = 0xA371F7, surfaceTintIntensity = 0.35, panelOpacity = 0.90, tintModuleHuds = true))
        assertEquals(0xFFA371F7.toInt(), runtime.currentTokens().accentColor)
        assertTrue(observedTokens.isNotEmpty())
        assertEquals(0xFFA371F7.toInt(), observedTokens.last().accentColor)
        assertEquals(UiThemeTokens.SEMANTIC_VERIFIED_GREEN, observedTokens.last().semanticVerifiedGreen)
    }
}
