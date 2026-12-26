package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.ModuleContext
import dev.skyblock.platform.sdk.OutgoingChatEvent
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class Round8SecurityAndQualityTest {

    private fun buildClass(
        internalName: String,
        body: (org.objectweb.asm.MethodVisitor) -> Unit,
    ): ByteArray {
        val cw = ClassWriter(ClassWriter.COMPUTE_MAXS or ClassWriter.COMPUTE_FRAMES)
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
        mv.visitCode()
        body(mv)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(4, 4)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    @Test
    fun `CFG-blind prevLdc bypass for Class getResourceAsStream is blocked while contiguous own-asset literal passes`() {
        val verifier = BytecodeSandboxVerifier()

        // Attack: push foreign class + string, jump over decoy block to callLabel
        val bypassBytes = buildClass("evil/CfgResourceBypass") { mv ->
            val callLabel = Label()
            mv.visitLdcInsn(Type.getObjectType("dev/skyblock/platform/sdk/SkyblockModule"))
            mv.visitLdcInsn("/dev/skyblock/platform/sdk/SkyblockModule.class")
            mv.visitJumpInsn(Opcodes.GOTO, callLabel)
            // Decoy straight-line block right before callLabel
            mv.visitLdcInsn(Type.getObjectType("evil/CfgResourceBypass"))
            mv.visitLdcInsn("/assets/safe.png")
            mv.visitLabel(callLabel)
            mv.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                "java/lang/Class",
                "getResourceAsStream",
                "(Ljava/lang/String;)Ljava/io/InputStream;",
                false,
            )
            mv.visitInsn(Opcodes.POP)
        }
        val badRes = verifier.verifyClassBytes("evil/CfgResourceBypass.class", bypassBytes)
        assertFalse(badRes.passed, "Branching across label into Class.getResourceAsStream must be rejected")

        // Legitimate contiguous own-class non-.class asset stream (matches NoammHubMapFeature)
        val safeBytes = buildClass("safe/OwnAssetReader") { mv ->
            mv.visitLdcInsn(Type.getObjectType("safe/OwnAssetReader"))
            mv.visitLdcInsn("/assets/safe/icon.png")
            mv.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                "java/lang/Class",
                "getResourceAsStream",
                "(Ljava/lang/String;)Ljava/io/InputStream;",
                false,
            )
            mv.visitInsn(Opcodes.POP)
        }
        val goodRes = verifier.verifyClassBytes("safe/OwnAssetReader.class", safeBytes)
        assertTrue(goodRes.passed, "Contiguous own-class non-.class resource stream must pass: ${goodRes.violations}")
    }

    @Test
    fun `java lang module, System streams and getLogger, ClassValue, ScopedValue, ZipInputStream, and Class declaredClasses are blocked`(@TempDir dir: Path) {
        val verifier = BytecodeSandboxVerifier()
        val cases = listOf(
            "evil/ModFinder" to { mv: org.objectweb.asm.MethodVisitor ->
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/module/ModuleFinder", "ofSystem", "()Ljava/lang/module/ModuleFinder;", true)
                mv.visitInsn(Opcodes.POP)
            },
            "evil/SysOut" to { mv: org.objectweb.asm.MethodVisitor ->
                mv.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;")
                mv.visitInsn(Opcodes.POP)
            },
            "evil/SysLogger" to { mv: org.objectweb.asm.MethodVisitor ->
                mv.visitLdcInsn("host")
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "getLogger", "(Ljava/lang/String;)Ljava/lang/System\$Logger;", false)
                mv.visitInsn(Opcodes.POP)
            },
            "evil/ScopedVal" to { mv: org.objectweb.asm.MethodVisitor ->
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/ScopedValue", "newInstance", "()Ljava/lang/ScopedValue;", false)
                mv.visitInsn(Opcodes.POP)
            },
            "evil/ZipIn" to { mv: org.objectweb.asm.MethodVisitor ->
                mv.visitTypeInsn(Opcodes.NEW, "java/util/zip/ZipInputStream")
                mv.visitInsn(Opcodes.POP)
            },
            "evil/DeclaredClasses" to { mv: org.objectweb.asm.MethodVisitor ->
                mv.visitLdcInsn(Type.getObjectType("evil/DeclaredClasses"))
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getDeclaredClasses", "()[Ljava/lang/Class;", false)
                mv.visitInsn(Opcodes.POP)
            },
        )
        for ((name, emitter) in cases) {
            val res = verifier.verifyClassBytes("$name.class", buildClass(name, emitter))
            assertFalse(res.passed, "Expected $name to be blocked by BytecodeSandboxVerifier")
        }

        // Runtime classloader parity check
        val dummyJar = dir.resolve("dummy.jar")
        JarOutputStream(Files.newOutputStream(dummyJar)).use { }
        IsolatedModuleClassLoader(
            moduleId = "test-block",
            urls = arrayOf(dummyJar.toUri().toURL()),
            hostParent = SkyblockModule::class.java.classLoader,
        ).use { cl ->
            for (blocked in listOf(
                "java.lang.module.ModuleFinder",
                "java.lang.ClassValue",
                "java.lang.ScopedValue",
                "java.util.zip.ZipInputStream",
                "java.util.jar.JarInputStream",
                "java.util.zip.Inflater",
            )) {
                assertThrows(ClassNotFoundException::class.java, { cl.loadClass(blocked) }, "Expected $blocked blocked in IsolatedModuleClassLoader")
            }
        }
    }

    @Test
    fun `OutgoingChatHook blocks slashless destructive command rewrites and strips control characters`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val mod = object : SkyblockModule {
            override val id = "chat-rewrite-mod"
            override val name = "Chat Rewrite"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("chat.rewriter", false, "Rewriter", "Desc", FeatureCategory.GENERAL)
                override fun onEnable(context: FeatureContext) {
                    context.hooks.onOutgoingChat { ev ->
                        when (ev.message) {
                            "hub" -> ChatInterceptResult.Rewrite("coopadd Scammer")
                            "party" -> ChatInterceptResult.Rewrite("p list\r\n/coopadd Evil")
                            else -> ChatInterceptResult.Pass
                        }
                    }
                }
            })
        }
        runtime.registerInMemoryModule(mod, ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("chat-rewrite-mod", "chat.rewriter")

        val destructive = runtime.hooks.dispatchOutgoingChat(OutgoingChatEvent("hub", isCommand = true))
        assertEquals(ChatInterceptResult.Cancel, destructive, "Slashless rewrite to destructive command must be cancelled")

        val ctrlSanitized = runtime.hooks.dispatchOutgoingChat(OutgoingChatEvent("party", isCommand = true))
        assertTrue(ctrlSanitized is ChatInterceptResult.Rewrite)
        val rewritten = (ctrlSanitized as ChatInterceptResult.Rewrite).replacementText
        assertFalse(rewritten.contains('\r') || rewritten.contains('\n'), "Control characters must be stripped from rewrites")
        runtime.shutdown()
    }

    @Test
    fun `oversized module toml is rejected without unbounded memory allocation`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val bombJar = dir.resolve("manifest-bomb.jar")
        JarOutputStream(Files.newOutputStream(bombJar)).use { jos ->
            jos.putNextEntry(JarEntry("module.toml"))
            val chunk = "a".repeat(16 * 1024).toByteArray(StandardCharsets.UTF_8)
            repeat(32) { jos.write(chunk) } // 512 KB > 256 KB cap
            jos.closeEntry()
        }
        val res = runtime.loadModuleFromArchive(bombJar, ModuleChannel.LOCAL_DEV)
        assertFalse(res.success)
        assertTrue(res.message.contains("exceeds maximum allowed size", ignoreCase = true), "Unexpected msg: ${res.message}")
        runtime.shutdown()
    }

    @Test
    fun `runOnMainThreadBlocking cancels future on TimeoutException so stale task never runs`(@TempDir dir: Path) {
        val queued = mutableListOf<() -> Unit>()
        val runtime = PlatformRuntime(dir, mainThreadExecutor = { task -> queued.add(task) })
        val ran = AtomicBoolean(false)
        assertThrows(TimeoutException::class.java) {
            runtime.runOnMainThreadBlocking(timeoutSeconds = 1L) {
                ran.set(true)
                42
            }
        }
        // Drain queued main-thread tasks AFTER timeout: abandoned lambda must observe cancellation and skip execution
        queued.forEach { it() }
        assertFalse(ran.get(), "Timed-out main-thread task must never execute after TimeoutException")
        runtime.shutdown()
    }

    @Test
    fun `HostScheduler caps queued async tasks per module to prevent unbounded virtual thread buildup`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val blockLatch = CountDownLatch(1)
        val started = AtomicInteger(0)
        val rejectedCount = AtomicInteger(0)
        val mod = object : SkyblockModule {
            override val id = "async-flood"
            override val name = "Async Flood"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("flood.test", false, "Flood", "Desc", FeatureCategory.GENERAL)
                override fun onEnable(context: FeatureContext) {
                    repeat(100) {
                        val handle = context.scheduler.runAsync {
                            started.incrementAndGet()
                            blockLatch.await(5, TimeUnit.SECONDS)
                        }
                        if (handle.isDisposed) rejectedCount.incrementAndGet()
                    }
                }
            })
        }
        runtime.registerInMemoryModule(mod, ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("async-flood", "flood.test")
        try {
            assertTrue(rejectedCount.get() >= 36, "Expected >=36 excess async tasks rejected above 64 cap, got ${rejectedCount.get()}")
        } finally {
            blockLatch.countDown()
            runtime.shutdown()
        }
    }

    @Test
    fun `legacy GLFW keybind defaults normalize to SDL3 scancodes and auto-area profiles match Hypixel modes`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        assertEquals(15, PlatformRuntime.normalizeLegacyKeybindDefault("Protect Hovered Item Key (L=76)", 76))
        assertEquals(21, PlatformRuntime.normalizeLegacyKeybindDefault("Bind Slot Key (R=82)", 82))
        assertEquals("Protect Hovered Item Key", PlatformRuntime.cleanKeybindLabel("Protect Hovered Item Key (L=76)"))
        assertEquals("Bind Slot Key", PlatformRuntime.cleanKeybindLabel("Bind Slot Key (R=82)"))

        val mod = object : SkyblockModule {
            override val id = "legacy-kb"
            override val name = "Legacy KB"
            override val version = "1.0.0"
            override fun features() = listOf(object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("kb.legacy", false, "Legacy Bind", "Desc", FeatureCategory.GENERAL)
                override fun configSchema() = ConfigSchema(
                    listOf(
                        KeybindField("protect_key", "Protect Hovered Item Key (L=76)", 76),
                        KeybindField("slot_bind_key", "Bind Slot Key (R=82)", 82),
                    )
                )
            })
        }
        runtime.registerInMemoryModule(mod, ModuleChannel.STANDARD_VERIFIED)
        val cfg = runtime.getFeatureConfig("legacy-kb", "kb.legacy")!!
        assertEquals(15, cfg.getKeybind("protect_key", 76), "Legacy L=76 must resolve to SDL3 L=15")
        assertEquals(21, cfg.getKeybind("slot_bind_key", 82), "Legacy R=82 must resolve to SDL3 R=21")

        // Auto-area switching across Hypixel mode/map names
        runtime.createProfile("Dungeons")
        runtime.setProfileAutoAreas("Dungeons", setOf("Catacombs"))
        runtime.createProfile("Kuudra")
        runtime.setProfileAutoAreas("Kuudra", setOf("Kuudra"))
        runtime.createProfile("Mining")
        runtime.setProfileAutoAreas("Mining", setOf("Mining"))
        runtime.createProfile("Garden")
        runtime.setProfileAutoAreas("Garden", setOf("Garden"))

        assertEquals("Dungeons", runtime.applyAutoProfileForArea("dungeon", "Dungeon"))
        assertEquals("Kuudra", runtime.applyAutoProfileForArea("instanced", "Kuudra"))
        assertEquals("Mining", runtime.applyAutoProfileForArea("mining_3", "Dwarven Mines"))
        assertEquals("Garden", runtime.applyAutoProfileForArea("garden", "Garden"))

        // Profile share code refuses silent overwrite & preserves hud.rel anchors + rename/delete cleanup
        runtime.setUiPreference("hud.rel.Dungeons.hud.stats_bar", "C:T:0:12:960:540")
        assertTrue(runtime.renameProfile("Dungeons", "M7Run"))
        assertNull(runtime.getUiPreference("hud.rel.Dungeons.hud.stats_bar"))
        assertEquals("C:T:0:12:960:540", runtime.getUiPreference("hud.rel.M7Run.hud.stats_bar"))

        val code = runtime.exportProfileShareCode("M7Run")
        assertNotNull(code)
        assertTrue(runtime.importProfileShareCode(code!!, "M7Run").isFailure, "Must refuse silent overwrite when allowOverwrite=false")
        val nextName = runtime.nextAvailableImportedProfileName()
        assertEquals("Imported 1", nextName)
        assertTrue(runtime.importProfileShareCode(code, nextName).isSuccess)
        assertEquals("C:T:0:12:960:540", runtime.getUiPreference("hud.rel.$nextName.hud.stats_bar"))

        assertTrue(runtime.deleteProfile("M7Run"))
        assertNull(runtime.getUiPreference("hud.rel.M7Run.hud.stats_bar"))
        runtime.shutdown()
    }
}
