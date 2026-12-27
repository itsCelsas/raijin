package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HttpRequest
import dev.skyblock.platform.sdk.HttpResponse
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.ModuleContext
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.ToggleField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class Round2RuntimeHardeningTest {

    @Test
    fun `skyblockData subscriptions are swept on disable and crash-isolated`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val serverTicks = AtomicInteger(0)
        var shouldCrash = false

        val mod = object : SkyblockModule {
            override val id = "sub-test"
            override val name = "Sub Test"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "tick_sub",
                    canonical = false,
                    name = "Tick Sub",
                    description = "test",
                    category = FeatureCategory.DUNGEONS,
                )
                override fun onEnable(context: FeatureContext) {
                    context.skyblockData.subscribeServerTick {
                        if (shouldCrash) throw IllegalStateException("boom in subscriber")
                        serverTicks.incrementAndGet()
                    }
                    context.skyblockData.subscribeChat {
                        if (shouldCrash) throw RuntimeException("chat boom")
                    }
                }
            })
        }

        runtime.registerInMemoryModule(mod)
        assertTrue(runtime.enableFeature("sub-test", "tick_sub"))

        runtime.emitServerTick(1L)
        assertEquals(1, serverTicks.get())

        // Disable must sweep the subscription so future ticks don't fire
        val swept = runtime.disableFeature("sub-test", "tick_sub")
        assertTrue(swept >= 2, "Expected skyblockData subscriptions to be tracked and swept (got $swept)")
        runtime.emitServerTick(2L)
        assertEquals(1, serverTicks.get(), "Disabled feature listener must not receive events")

        // Re-enable and crash inside subscriber: must NOT escape uncaught, must trip breaker & sweep
        assertTrue(runtime.enableFeature("sub-test", "tick_sub"))
        shouldCrash = true
        runtime.emitServerTick(3L)
        assertEquals(LifecycleState.CRASHED_PAUSED, runtime.featureState("sub-test", "tick_sub"))
        runtime.dispatchIncomingChat(ChatMessage("hello", "hello"))
        runtime.shutdown()
    }

    @Test
    fun `unloadModule runs onDisable once and enableFeature is idempotent`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val enables = AtomicInteger(0)
        val disables = AtomicInteger(0)

        val mod = object : SkyblockModule {
            override val id = "life-test"
            override val name = "Life Test"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "f1",
                    canonical = false,
                    name = "F1",
                    description = "test",
                    category = FeatureCategory.GENERAL,
                )
                override fun onEnable(context: FeatureContext) { enables.incrementAndGet() }
                override fun onDisable(context: FeatureContext) { disables.incrementAndGet() }
            })
        }

        runtime.registerInMemoryModule(mod)
        assertTrue(runtime.enableFeature("life-test", "f1"))
        assertTrue(runtime.enableFeature("life-test", "f1"))
        assertEquals(1, enables.get(), "enableFeature must be idempotent when already enabled")

        runtime.unloadModule("life-test")
        assertEquals(1, disables.get(), "unloadModule must invoke onDisable before removing module")
        assertFalse("life-test:f1" in runtime.activeProfile.enabledFeatures, "uninstall must remove enabledFeatures entry")
        runtime.shutdown()
    }

    @Test
    fun `switchProfile reconciles empty target profile and isolates ConfigChangeListener crashes`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        assertEquals("Default", runtime.activeProfileName, "Fresh installs should default to 'Default' profile")

        val changedKeys = mutableListOf<String>()
        var crashOnConfig = false

        val mod = object : SkyblockModule {
            override val id = "prof-test"
            override val name = "Prof Test"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "f1",
                    canonical = false,
                    name = "F1",
                    description = "test",
                    category = FeatureCategory.GENERAL,
                )
                override fun configSchema() = ConfigSchema(listOf(ToggleField("flag", "Flag", false)))
                override fun onEnable(context: FeatureContext) {
                    context.onConfigChanged { key, _ ->
                        if (crashOnConfig) throw IllegalStateException("config boom")
                        changedKeys.add(key)
                    }
                }
            })
        }

        runtime.registerInMemoryModule(mod)
        assertTrue(runtime.enableFeature("prof-test", "f1"))
        runtime.setFeatureConfig("prof-test", "f1", "flag", true)
        assertTrue("flag" in changedKeys)

        // Switching to a brand new empty profile must disable f1 and notify config change on rebind
        changedKeys.clear()
        runtime.switchProfile("EmptyProfile")
        assertEquals(LifecycleState.DISABLED, runtime.featureState("prof-test", "f1"))
        assertTrue("flag" in changedKeys, "Rebinding to different profile value must fire ConfigChangeListener")

        // Switch back and verify listener crash trips breaker instead of escaping
        runtime.switchProfile("Default")
        assertEquals(LifecycleState.ENABLED, runtime.featureState("prof-test", "f1"))
        crashOnConfig = true
        runtime.setFeatureConfig("prof-test", "f1", "flag", false)
        assertEquals(LifecycleState.CRASHED_PAUSED, runtime.featureState("prof-test", "f1"))
        runtime.shutdown()
    }

    @Test
    fun `failed canonical enable rolls back activeSlotProviders`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val healthy = object : SkyblockModule {
            override val id = "good-map"
            override val name = "Good Map"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = CanonicalSlots.DUNGEON_MAP.id,
                    canonical = true,
                    name = "Map",
                    description = "test",
                    category = FeatureCategory.DUNGEONS,
                )
            })
        }
        val crashing = object : SkyblockModule {
            override val id = "bad-map"
            override val name = "Bad Map"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = CanonicalSlots.DUNGEON_MAP.id,
                    canonical = true,
                    name = "Bad Map",
                    description = "test",
                    category = FeatureCategory.DUNGEONS,
                )
                override fun onEnable(context: FeatureContext) { throw RuntimeException("enable failed") }
            })
        }

        runtime.registerInMemoryModule(healthy)
        runtime.registerInMemoryModule(crashing)
        assertTrue(runtime.enableFeature("good-map", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals("good-map", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))

        assertFalse(runtime.enableFeature("bad-map", CanonicalSlots.DUNGEON_MAP.id))
        assertNotEquals("bad-map", runtime.activeProfile.activeSlotProviders[CanonicalSlots.DUNGEON_MAP.id])
        runtime.shutdown()
    }

    @Test
    fun `sandbox blocks ProcessHandle, Timer, ScheduledThreadPoolExecutor, CompletableFuture async, and System getProperty`() {
        val verifier = BytecodeSandboxVerifier()
        val cases = listOf(
            Triple("java/lang/ProcessHandle", "current", "()Ljava/lang/ProcessHandle;"),
            Triple("java/util/Timer", "<init>", "()V"),
            Triple("java/util/concurrent/ScheduledThreadPoolExecutor", "<init>", "(I)V"),
            Triple("java/util/concurrent/CompletableFuture", "runAsync", "(Ljava/lang/Runnable;)Ljava/util/concurrent/CompletableFuture;"),
            Triple("java/lang/System", "getProperty", "(Ljava/lang/String;)Ljava/lang/String;"),
        )
        for ((owner, method, desc) in cases) {
            val cw = ClassWriter(0)
            cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/Bypass", null, "java/lang/Object", null)
            val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
            mv.visitCode()
            val opcode = if (method == "<init>") Opcodes.INVOKESPECIAL else Opcodes.INVOKESTATIC
            mv.visitMethodInsn(opcode, owner, method, desc, owner == "java/lang/ProcessHandle")
            mv.visitInsn(Opcodes.RETURN)
            mv.visitMaxs(2, 0)
            mv.visitEnd()
            cw.visitEnd()
            val result = verifier.verifyClassBytes("test/Bypass.class", cw.toByteArray())
            assertTrue(result.violations.isNotEmpty(), "Expected sandbox violation for $owner.$method")
        }
    }

    @Test
    fun `ScopedStorage blocks symlinked ancestor directory but allows double-dot filename`(@TempDir dir: Path) {
        val root = dir.resolve("mod-storage")
        val outside = dir.resolve("outside")
        Files.createDirectories(root)
        Files.createDirectories(outside)
        Files.writeString(outside.resolve("secret.txt"), "top-secret")

        val symlinkSubdir = root.resolve("linkdir")
        Files.createSymbolicLink(symlinkSubdir, outside)

        val storage = ScopedStorageImpl("test-mod", root)
        assertThrows(SecurityException::class.java) {
            storage.readText("linkdir/secret.txt")
        }

        // Valid filename with two dots must work
        storage.writeText("notes..v2.json", "{\"ok\":true}")
        assertEquals("{\"ok\":true}", storage.readText("notes..v2.json"))
    }

    @Test
    fun `DomainPinnedHttpClient blocks plaintext http on non-localhost`() {
        val perms = PermissionManifest(httpDomains = listOf("api.example.com", "localhost"))
        val http = DomainPinnedHttpClient("test-mod", perms) { HttpResponse(200, "ok") }

        assertThrows(Exception::class.java) {
            http.send(HttpRequest("http://api.example.com/data"))
        }
        assertEquals(200, http.send(HttpRequest("https://api.example.com/data")).statusCode)
        assertEquals(200, http.send(HttpRequest("http://localhost:8080/health")).statusCode)
    }

    @Test
    fun `RaijinConfigStore preserves Long and handles NaN safely`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val bigLong = 9_876_543_210_123L
        runtime.activeProfile.featureConfigs["m:f"] = mutableMapOf(
            "ts" to bigLong,
            "badDouble" to Double.NaN,
        )
        assertTrue(runtime.saveConfig(), "saveConfig must succeed even when Double.NaN is present")

        val loaded = RaijinConfigStore.load(dir)!!
        val restored = loaded.profiles[runtime.activeProfileName]!!.featureConfigs["m:f"]!!
        assertEquals(bigLong, restored["ts"], "64-bit Long must round-trip without Int truncation")
        runtime.shutdown()
    }

    @Test
    fun `HotReloadServer marshals reload onto mainThreadExecutor and handles invalid JSON`(@TempDir dir: Path) {
        val ranOnMain = AtomicBoolean(false)
        val runtime = PlatformRuntime(
            dataRoot = dir,
            mainThreadExecutor = { task ->
                ranOnMain.set(true)
                task()
            },
        )
        val server = HotReloadServer(runtime)
        server.start()
        try {
            val client = HttpClient.newHttpClient()
            val badReq = java.net.http.HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:${server.port}/reload"))
                .header("X-Platform-Dev-Token", server.authToken)
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{not valid json"))
                .build()
            val badResp = client.send(badReq, java.net.http.HttpResponse.BodyHandlers.ofString())
            assertEquals(400, badResp.statusCode())

            // Valid JSON pointing to missing archive still routes through mainThreadExecutor cleanly
            val missingReq = java.net.http.HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:${server.port}/reload"))
                .header("X-Platform-Dev-Token", server.authToken)
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("""{"moduleId":"m","archivePath":"/nonexistent/a.jar"}"""))
                .build()
            val missingResp = client.send(missingReq, java.net.http.HttpResponse.BodyHandlers.ofString())
            assertEquals(422, missingResp.statusCode())
            assertTrue(ranOnMain.get(), "HotReloadServer must marshal reload onto runtime mainThreadExecutor")
        } finally {
            server.stop()
            runtime.shutdown()
        }
    }

    @Test
    fun `loadModuleFromArchive handles corrupt class bytes without throwing uncaught`(@TempDir dir: Path) {
        val jarPath = dir.resolve("corrupt-class.jar")
        JarOutputStream(Files.newOutputStream(jarPath)).use { jos ->
            jos.putNextEntry(JarEntry("module.toml"))
            jos.write(
                """
                id = "corrupt-mod"
                name = "Corrupt"
                version = "1.0.0"
                sdk_version = "^1.0"
                repository = "https://github.com/example/corrupt"
                license = "MIT"
                entrypoint = "example.CorruptMod"
                """.trimIndent().toByteArray()
            )
            jos.closeEntry()
            jos.putNextEntry(JarEntry("example/CorruptMod.class"))
            jos.write(byteArrayOf(0x00, 0x01, 0x02, 0x03))
            jos.closeEntry()
        }
        val runtime = PlatformRuntime(dir)
        val res = runtime.loadModuleFromArchive(jarPath, ModuleChannel.LOCAL_DEV)
        assertFalse(res.success)
        runtime.shutdown()
    }
}
