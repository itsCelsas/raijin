package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.sdk.ChatSendStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class Round7RuntimeSecurityAndLifecycleTest {

    private fun buildMethodCallClass(
        className: String,
        opcode: Int,
        owner: String,
        methodName: String,
        desc: String,
        isInterface: Boolean = false,
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, className, null, "java/lang/Object", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "probe", "()V", null, null)
        mv.visitCode()
        mv.visitMethodInsn(opcode, owner, methodName, desc, isInterface)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(4, 4)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    @Test
    fun `sandbox blocks JDK 25 escapes statically and at runtime`() {
        val verifier = BytecodeSandboxVerifier()
        val staticCases = listOf(
            "prefs" to buildMethodCallClass("p/Prefs", Opcodes.INVOKESTATIC, "java/util/prefs/Preferences", "userRoot", "()Ljava/util/prefs/Preferences;"),
            "structuredTaskScope" to buildMethodCallClass("p/Sts", Opcodes.INVOKESTATIC, "java/util/concurrent/StructuredTaskScope", "open", "()Ljava/util/concurrent/StructuredTaskScope;"),
            "classGetModule" to buildMethodCallClass("p/Mod", Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getModule", "()Ljava/lang/Module;"),
            "classGetResourceAsStream" to buildMethodCallClass("p/Res", Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getResourceAsStream", "(Ljava/lang/String;)Ljava/io/InputStream;"),
            "moduleLayer" to buildMethodCallClass("p/Layer", Opcodes.INVOKESTATIC, "java/lang/ModuleLayer", "boot", "()Ljava/lang/ModuleLayer;"),
            "resourceBundle" to buildMethodCallClass("p/Rb", Opcodes.INVOKESTATIC, "java/util/ResourceBundle", "getBundle", "(Ljava/lang/String;)Ljava/util/ResourceBundle;"),
            "kotlinConsole" to buildMethodCallClass("p/Con", Opcodes.INVOKESTATIC, "kotlin/io/ConsoleKt", "readln", "()Ljava/lang/String;"),
            "intStreamParallel" to buildMethodCallClass("p/Par", Opcodes.INVOKEINTERFACE, "java/util/stream/IntStream", "parallel", "()Ljava/util/stream/IntStream;", true),
            "collectionParallelStream" to buildMethodCallClass("p/CPar", Opcodes.INVOKEINTERFACE, "java/util/Collection", "parallelStream", "()Ljava/util/stream/Stream;", true),
            "timeZoneSetDefault" to buildMethodCallClass("p/Tz", Opcodes.INVOKESTATIC, "java/util/TimeZone", "setDefault", "(Ljava/util/TimeZone;)V"),
            "localeSetDefault" to buildMethodCallClass("p/Loc", Opcodes.INVOKESTATIC, "java/util/Locale", "setDefault", "(Ljava/util/Locale;)V"),
            "systemGc" to buildMethodCallClass("p/Gc", Opcodes.INVOKESTATIC, "java/lang/System", "gc", "()V"),
            "byteBufferDirect" to buildMethodCallClass("p/Dir", Opcodes.INVOKESTATIC, "java/nio/ByteBuffer", "allocateDirect", "(I)Ljava/nio/ByteBuffer;"),
            "objectInputStream" to buildMethodCallClass("p/Ois", Opcodes.INVOKESPECIAL, "java/io/ObjectInputStream", "<init>", "(Ljava/io/InputStream;)V"),
            "xmlDocBuilder" to buildMethodCallClass("p/Xml", Opcodes.INVOKESTATIC, "javax/xml/parsers/DocumentBuilderFactory", "newInstance", "()Ljavax/xml/parsers/DocumentBuilderFactory;"),
            "jndi" to buildMethodCallClass("p/Jndi", Opcodes.INVOKESPECIAL, "javax/naming/InitialContext", "<init>", "()V"),
            "threadLocal" to buildMethodCallClass("p/Tl", Opcodes.INVOKESPECIAL, "java/lang/ThreadLocal", "<init>", "()V"),
        )
        for ((name, bytes) in staticCases) {
            val res = verifier.verifyClassBytes("$name.class", bytes)
            assertFalse(res.passed, "Expected static sandbox violation for $name")
        }

        IsolatedModuleClassLoader("probe", emptyArray(), javaClass.classLoader).use { cl ->
            val blockedRuntime = listOf(
                "java.util.prefs.Preferences",
                "java.util.concurrent.StructuredTaskScope",
                "java.lang.Module",
                "java.lang.ModuleLayer",
                "java.util.ResourceBundle",
                "kotlin.io.ConsoleKt",
                "kotlin.reflect.KClass",
                "java.lang.Thread\$Builder\$OfVirtual",
                "java.lang.Thread\$State",
                "java.lang.ProcessBuilder\$Redirect",
                "java.lang.ThreadLocal",
                "java.lang.InheritableThreadLocal",
                "java.io.ObjectInputStream",
                "javax.xml.parsers.DocumentBuilderFactory",
                "javax.naming.InitialContext",
            )
            for (clsName in blockedRuntime) {
                assertThrows(ClassNotFoundException::class.java, { cl.loadClass(clsName) }, "Expected runtime block for $clsName")
            }
            // Safe kotlin.io stream helpers used by compiled modules remain allowed
            assertNotNull(cl.loadClass("kotlin.io.CloseableKt"))
            assertNotNull(cl.loadClass("kotlin.io.ByteStreamsKt"))
        }
    }

    @Test
    fun `HostScheduler disposes one-shot TrackedHandle on completion and isolates async concurrency`() {
        val key = FeatureKey("mod", "feat")
        val boundary = FeatureBoundary(onFeatureTrip = { _, _, _ -> }, onDiagnostic = {})
        boundary.setState(key, dev.skyblock.platform.sdk.LifecycleState.ENABLED)
        val tracker = boundary.trackerFor(key)
        val pool = HostScheduler.newDaemonExecutor()
        try {
            val scheduler = HostScheduler(boundary, key, tracker, pool)
            var fired = 0
            repeat(50) {
                scheduler.runLaterTicks(1) { fired++ }
            }
            assertEquals(50, tracker.activeCount())
            scheduler.onHostTick()
            scheduler.onHostTick()
            assertEquals(50, fired)
            assertEquals(0, scheduler.tickTasks.size)
            assertEquals(0, tracker.activeCount(), "One-shot tick tasks must not leak TrackedHandles")

            // Async isolation: module A blocking 2 tasks must not starve module B
            val keyB = FeatureKey("mod-b", "feat-b")
            boundary.setState(keyB, dev.skyblock.platform.sdk.LifecycleState.ENABLED)
            val schedulerB = HostScheduler(boundary, keyB, boundary.trackerFor(keyB), pool)
            val blockA = CountDownLatch(1)
            val ranB = CountDownLatch(1)
            repeat(4) {
                scheduler.runAsync { blockA.await(2, TimeUnit.SECONDS) }
            }
            schedulerB.runAsync { ranB.countDown() }
            assertTrue(ranB.await(2, TimeUnit.SECONDS), "Module B async work must not be starved by Module A")
            blockA.countDown()
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `ScopedStorage enforces atomic write and disk quota`(@TempDir tmp: Path) {
        val storage = ScopedStorageImpl("quota-mod", tmp, maxModuleQuotaBytes = 64L)
        storage.writeText("a.txt", "1234567890")
        assertEquals("1234567890", storage.readText("a.txt"))
        assertThrows(IllegalStateException::class.java) {
            storage.writeBytes("big.bin", ByteArray(100))
        }
        assertFalse(storage.exists("big.bin"))
    }

    @Test
    fun `TieredChatGateway strips CR LF and NUL control characters`() {
        val sent = mutableListOf<String>()
        val gw = TieredChatGateway(
            moduleId = "chat-mod",
            permissions = PermissionManifest(chat = setOf("chat.send.party", "chat.send.guild", "chat.send.safe_commands", "chat.send.high_risk")),
            localSink = {},
            outgoingSink = { sent.add(it) },
        )
        assertEquals(ChatSendStatus.SENT, gw.sendPartyMessage("hello\r\n/coopadd evil\u0000").status)
        assertEquals("/pc hello/coopadd evil", sent.last())
        assertEquals(ChatSendStatus.SENT, gw.sendGuildMessage("gg\nsecond").status)
        assertEquals("/gc ggsecond", sent.last())
        assertEquals(ChatSendStatus.SENT, gw.sendSafeCommand("/warp hub\r\n").status)
        assertEquals("/warp hub", sent.last())
    }

    @Test
    fun `profile rename duplicate share code import export and auto-area switching`(@TempDir tmp: Path) {
        val runtime = PlatformRuntime(tmp)
        try {
            assertTrue(runtime.createProfile("M7 Mage", copyFromCurrent = false))
            assertTrue(runtime.renameProfile("M7 Mage", "M7 Archer"))
            assertTrue("M7 Archer" in runtime.availableProfiles())
            assertFalse("M7 Mage" in runtime.availableProfiles())

            assertTrue(runtime.duplicateProfile("M7 Archer", "F7 Tank"))
            assertTrue("F7 Tank" in runtime.availableProfiles())

            runtime.setProfileAutoAreas("F7 Tank", setOf("Catacombs"))
            assertEquals("F7 Tank", runtime.applyAutoProfileForArea("Catacombs"))
            assertEquals("F7 Tank", runtime.activeProfileName)

            val code = runtime.exportProfileShareCode("F7 Tank")
            assertNotNull(code)
            assertTrue(code!!.startsWith(PlatformRuntime.SHARE_CODE_PREFIX))
            val imported = runtime.importProfileShareCode(code, "Imported Tank")
            assertTrue(imported.isSuccess)
            assertEquals("Imported Tank", runtime.activeProfileName)
            assertTrue("Imported Tank" in runtime.availableProfiles())

            // Favorites persistence
            assertTrue(runtime.toggleFavoriteFeature("strata-core", "core.stats_bar"))
            assertTrue(runtime.isFavoriteFeature("strata-core", "core.stats_bar"))
            assertFalse(runtime.toggleFavoriteFeature("strata-core", "core.stats_bar"))
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun `atomic hot reload leaves working module intact when broken replacement fails staging`(@TempDir tmp: Path) {
        val runtime = PlatformRuntime(tmp)
        try {
            // Register a healthy module
            val healthy = object : dev.skyblock.platform.sdk.SkyblockModule {
                override val id = "atomic-mod"
                override val name = "Atomic Mod"
                override val version = "1.0.0"
                override fun onLoad(context: dev.skyblock.platform.sdk.ModuleContext) {}
                override fun features(): List<dev.skyblock.platform.sdk.SkyblockFeature> = emptyList()
            }
            runtime.registerInMemoryModule(healthy)
            assertNotNull(runtime.getModule("atomic-mod"))

            // Build a JAR with valid module.toml pointing to a nonexistent entrypoint
            val badJar = tmp.resolve("bad-atomic.jar")
            JarOutputStream(java.nio.file.Files.newOutputStream(badJar)).use { jos ->
                jos.putNextEntry(JarEntry("module.toml"))
                val toml = """
                    id = "atomic-mod"
                    name = "Atomic Mod"
                    version = "1.0.1"
                    sdk_version = "^1.0"
                    repository = "https://example.com/atomic"
                    license = "MIT"
                    entrypoint = "com.example.DoesNotExistEntrypoint"
                """.trimIndent()
                jos.write(toml.toByteArray())
                jos.closeEntry()
            }

            val res = runtime.loadModuleFromArchive(badJar, ModuleChannel.LOCAL_DEV)
            assertFalse(res.success)
            // Previously healthy module MUST still be loaded!
            assertNotNull(runtime.getModule("atomic-mod"))
            assertEquals("1.0.0", runtime.getModule("atomic-mod")?.manifest?.version?.toString())
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun `HostHookDispatcher prevents silent short-key custom image shadowing across modules`() {
        val boundary = FeatureBoundary(onFeatureTrip = { _, _, _ -> }, onDiagnostic = {})
        val dispatcher = HostHookDispatcher(boundary)
        val regA = dispatcher.registryFor(FeatureKey("mod-a", "f"), boundary.trackerFor(FeatureKey("mod-a", "f")))
        val regB = dispatcher.registryFor(FeatureKey("mod-b", "f"), boundary.trackerFor(FeatureKey("mod-b", "f")))
        val hA = regA.registerCustomImage("map", byteArrayOf(1, 2, 3))
        assertNotNull(dispatcher.getCustomImageAsset("map"))
        val hB = regB.registerCustomImage("map", byteArrayOf(4, 5, 6))
        // Ambiguous short key no longer silently returns mod-b over mod-a; qualified keys always work
        assertNull(dispatcher.getCustomImageAsset("map"))
        assertEquals(3, dispatcher.getCustomImageBytes("mod-a:map")?.size)
        assertEquals(3, dispatcher.getCustomImageBytes("mod-b:map")?.size)
        hB.dispose()
        assertEquals("mod-a", dispatcher.getCustomImageAsset("map")?.moduleId)
        hA.dispose()
    }
}
