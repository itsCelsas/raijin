package dev.skyblock.platform.runtime

import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.ConstantDynamic
import org.objectweb.asm.Handle
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class Round6RuntimeHardeningTest {

    @Test
    fun `sandbox blocks Formatter ZipFile JarFile logging FileHandler ServiceLoader StackWalker and nested async classes`() {
        val verifier = BytecodeSandboxVerifier()

        fun classCallingNew(internalName: String): ByteArray {
            val cw = ClassWriter(0)
            cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/Escape6", null, "java/lang/Object", null)
            val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
            mv.visitCode()
            mv.visitTypeInsn(Opcodes.NEW, internalName)
            mv.visitInsn(Opcodes.RETURN)
            mv.visitMaxs(2, 1)
            mv.visitEnd()
            cw.visitEnd()
            return cw.toByteArray()
        }

        val forbidden = listOf(
            "java/util/Formatter",
            "java/util/zip/ZipFile",
            "java/util/jar/JarFile",
            "java/util/logging/FileHandler",
            "java/util/ServiceLoader",
            "java/lang/StackWalker",
        )
        for (cls in forbidden) {
            assertFalse(
                verifier.verifyClassBytes("Test.class", classCallingNew(cls)).passed,
                "BytecodeSandboxVerifier must reject $cls",
            )
        }

        // Verify ConstantDynamic DAG memoization finishes fast and inspects Handle.desc
        val bsm = Handle(
            Opcodes.H_INVOKESTATIC,
            "java/lang/invoke/LambdaMetafactory",
            "metafactory",
            "(Ljava/lang/invoke/MethodHandles\$Lookup;Ljava/lang/String;Ljava/lang/Class;Ljava/util/zip/ZipFile;)Ljava/lang/Object;",
            false,
        )
        var node = ConstantDynamic("leaf", "Ljava/lang/Object;", bsm)
        // Build a 10-deep shared binary DAG (2^10 paths; stays within ASM ClassWriter's BSM buffer limit while exercising memoization)
        repeat(10) { idx ->
            node = ConstantDynamic("n$idx", "Ljava/lang/Object;", bsm, node, node)
        }
        val cwDag = ClassWriter(0)
        cwDag.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/DagCondy", null, "java/lang/Object", null)
        val mvDag = cwDag.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()Ljava/lang/Object;", null, null)
        mvDag.visitCode()
        mvDag.visitLdcInsn(node)
        mvDag.visitInsn(Opcodes.ARETURN)
        mvDag.visitMaxs(2, 1)
        mvDag.visitEnd()
        cwDag.visitEnd()
        val startMs = System.currentTimeMillis()
        val dagResult = verifier.verifyClassBytes("DagCondy.class", cwDag.toByteArray())
        val elapsedMs = System.currentTimeMillis() - startMs
        assertFalse(dagResult.passed, "Handle.desc referencing ZipFile must be rejected")
        assertTrue(elapsedMs < 2000L, "ConstantDynamic DAG verification must be linear-time (took ${elapsedMs}ms)")

        // IsolatedModuleClassLoader must block all of the above + nested CompletableFuture$/SubmissionPublisher$ classes
        val runtimeBlocked = listOf(
            "java.util.Formatter",
            "java.util.zip.ZipFile",
            "java.util.jar.JarFile",
            "java.util.logging.FileHandler",
            "java.util.ServiceLoader",
            "java.lang.StackWalker",
            "java.lang.StackWalker\$Option",
            "java.util.concurrent.CompletableFuture\$AsynchronousCompletionTask",
            "java.util.concurrent.SubmissionPublisher\$BufferedSubscription",
        )
        IsolatedModuleClassLoader(
            moduleId = "test-mod-6",
            urls = emptyArray(),
            hostParent = Round6RuntimeHardeningTest::class.java.classLoader,
        ).use { loader ->
            for (name in runtimeBlocked) {
                assertThrows(ClassNotFoundException::class.java, { loader.loadClass(name) }, "ClassLoader must block $name")
            }
        }
    }

    @Test
    fun `unloading active canonical provider clears activeSlotProviders so remaining provider retains Key M`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        fun makeMapMod(id: String): SkyblockModule = object : SkyblockModule {
            override val id = id
            override val name = id
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = CanonicalSlots.DUNGEON_MAP.id,
                        name = "$id Map",
                        canonical = true,
                        category = FeatureCategory.DUNGEONS,
                        description = "Map",
                        defaultKeybind = "M",
                    )
                }
            )
        }
        runtime.registerInMemoryModule(makeMapMod("mod-a"))
        runtime.registerInMemoryModule(makeMapMod("mod-b"))
        runtime.enableFeature("mod-a", CanonicalSlots.DUNGEON_MAP.id)
        assertEquals("mod-a", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))

        runtime.unloadModule("mod-a")
        assertEquals("mod-b", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))
        assertTrue(16 in runtime.activeEncodedKeybindCodes(), "Remaining loaded provider must inherit Key M")
        runtime.dispatchKeybindPress(16)
        assertEquals(LifecycleState.ENABLED, runtime.featureState("mod-b", CanonicalSlots.DUNGEON_MAP.id))
        runtime.shutdown()
    }

    @Test
    fun `switchProfile disables outgoing canonical provider before enabling target provider and resolves case-insensitively`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val events = mutableListOf<String>()
        val simultaneousActive = AtomicInteger(0)
        var maxSimultaneous = 0

        fun makeTrackedMapMod(id: String): SkyblockModule = object : SkyblockModule {
            override val id = id
            override val name = id
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = CanonicalSlots.DUNGEON_MAP.id,
                        name = "$id Map",
                        canonical = true,
                        category = FeatureCategory.DUNGEONS,
                        description = "Map",
                    )
                    override fun onEnable(context: FeatureContext) {
                        events.add("enable:$id")
                        val cur = simultaneousActive.incrementAndGet()
                        if (cur > maxSimultaneous) maxSimultaneous = cur
                    }
                    override fun onDisable(context: FeatureContext) {
                        events.add("disable:$id")
                        simultaneousActive.decrementAndGet()
                    }
                }
            )
        }

        runtime.registerInMemoryModule(makeTrackedMapMod("mod-a"))
        runtime.registerInMemoryModule(makeTrackedMapMod("mod-b"))
        runtime.enableFeature("mod-a", CanonicalSlots.DUNGEON_MAP.id)
        runtime.switchProfile("M7")
        runtime.enableFeature("mod-b", CanonicalSlots.DUNGEON_MAP.id)
        events.clear()
        maxSimultaneous = 0

        // Switch back to "default" (case-insensitive!) -> mod-b MUST disable BEFORE mod-a enables
        runtime.switchProfile("default")
        assertEquals("Default", runtime.activeProfileName)
        assertEquals(listOf("disable:mod-b", "enable:mod-a"), events)
        assertEquals(1, maxSimultaneous, "Mutually exclusive canonical providers must never be simultaneously enabled")
        runtime.shutdown()
    }

    @Test
    fun `RaijinConfigStore rejects fractional schemaVersion instead of silently truncating`(@TempDir dir: Path) {
        val cfgFile = RaijinConfigStore.configFile(dir)
        Files.writeString(cfgFile, """{"schemaVersion": 1.5, "activeProfileName": "Default"}""")
        var backedUp = false
        val outcome = RaijinConfigStore.loadWithOutcome(dir) { _, _ -> backedUp = true }
        assertNull(outcome.state)
        assertNull(outcome.unsupportedFutureSchemaVersion)
        assertTrue(backedUp, "Fractional schemaVersion 1.5 must be treated as malformed JSON, not truncated to 1")
    }
}
