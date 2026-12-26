package dev.skyblock.platform.runtime

import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.KeybindField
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
import org.objectweb.asm.Opcodes
import java.nio.file.Path

class Round9RuntimeHardeningTest {

    private fun buildMethodCallClass(className: String, owner: String, method: String, desc: String, opcode: Int = Opcodes.INVOKESTATIC): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, className, null, "java/lang/Object", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
        mv.visitCode()
        mv.visitMethodInsn(opcode, owner, method, desc, false)
        if (!desc.endsWith(")V")) {
            mv.visitInsn(Opcodes.POP)
        }
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(4, 1)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    @Test
    fun `sandbox blocks Cleaner, GZIPInputStream, InflaterInputStream, Deflater, and ClassFile API in both static verifier and classloader`() {
        val verifier = BytecodeSandboxVerifier()
        val cases = listOf(
            Triple("java/lang/ref/Cleaner", "create", "()Ljava/lang/ref/Cleaner;"),
            Triple("java/util/zip/GZIPInputStream", "<init>", "(Ljava/io/InputStream;)V"),
            Triple("java/util/zip/InflaterInputStream", "<init>", "(Ljava/io/InputStream;)V"),
            Triple("java/util/zip/Deflater", "<init>", "()V"),
            Triple("java/util/zip/DeflaterInputStream", "<init>", "(Ljava/io/InputStream;)V"),
            Triple("java/lang/classfile/ClassFile", "of", "()Ljava/lang/classfile/ClassFile;"),
        )
        for ((idx, triple) in cases.withIndex()) {
            val bytes = buildMethodCallClass("escape/R9Case$idx", triple.first, triple.second, triple.third)
            val res = verifier.verifyClassBytes("escape/R9Case$idx.class", bytes)
            assertTrue(res.violations.isNotEmpty(), "Expected static sandbox violation for ${triple.first}.${triple.second}")
        }

        val cl = IsolatedModuleClassLoader("r9-test", emptyArray(), javaClass.classLoader, emptyList())
        cl.use {
            val blockedClasses = listOf(
                "java.lang.ref.Cleaner",
                "java.util.zip.GZIPInputStream",
                "java.util.zip.InflaterInputStream",
                "java.util.zip.Deflater",
                "java.util.zip.DeflaterInputStream",
                "java.lang.classfile.ClassFile",
            )
            for (name in blockedClasses) {
                assertThrows(ClassNotFoundException::class.java, { it.loadClass(name) }, "ClassLoader must block $name")
            }
        }
    }

    @Test
    fun `multi-feature module shares one ScopedStorageImpl quota across all features`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val storages = mutableListOf<dev.skyblock.platform.sdk.ScopedStorageApi>()
        val mod = object : SkyblockModule {
            override val id = "quota-mod"
            override val name = "Quota Mod"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = (1..3).map { i ->
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "quota.f$i",
                        canonical = false,
                        name = "F$i",
                        description = "Test",
                        category = FeatureCategory.GENERAL,
                    )
                    override fun onLoad(context: FeatureContext) {
                        storages.add(context.storage)
                    }
                }
            }
        }
        runtime.registerInMemoryModule(mod)
        assertEquals(3, storages.size)
        assertTrue(storages[0] === storages[1] && storages[1] === storages[2], "All features in one module must share a single ScopedStorage instance")

        // Writing 10 MB via feature 1 and 7 MB via feature 2 must breach the 16 MB module disk quota
        storages[0].writeText("a.txt", "x".repeat(10 * 1024 * 1024))
        assertThrows(IllegalStateException::class.java) {
            storages[1].writeText("b.txt", "y".repeat(7 * 1024 * 1024))
        }
        runtime.shutdown()
    }

    @Test
    fun `legacy keybind reset normalizes defaults, preserves deliberate Delete bind across restart, and supports toggle keybind reset`(@TempDir dir: Path) {
        fun makeModule() = object : SkyblockModule {
            override val id = "kb-mod"
            override val name = "KB Mod"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "kb.action",
                        canonical = false,
                        name = "Action",
                        description = "Test",
                        category = FeatureCategory.GENERAL,
                    )
                    override fun configSchema() = ConfigSchema(listOf(KeybindField("protect_key", "Protect Key (L=76)", 76)))
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "kb.toggle",
                        canonical = false,
                        name = "Toggle Feat",
                        description = "Test",
                        category = FeatureCategory.GENERAL,
                        defaultKeybind = "M",
                    )
                },
            )
        }

        val rt1 = PlatformRuntime(dir)
        rt1.registerInMemoryModule(makeModule())
        // Initial load normalizes legacy L=76 -> SDL3 15
        assertEquals(15, rt1.getFeatureConfig("kb-mod", "kb.action")!!.getKeybind("protect_key"))
        // User explicitly binds Delete (SDL3 76)
        rt1.getFeatureConfig("kb-mod", "kb.action")!!.set("protect_key", 76)
        // Resetting must restore normalized SDL3 15, not raw 76
        assertTrue(rt1.resetFeatureConfigKey("kb-mod", "kb.action", "protect_key"))
        assertEquals(15, rt1.getFeatureConfig("kb-mod", "kb.action")!!.getKeybind("protect_key"))
        // User binds Delete (76) again and persists; restart must preserve 76 without re-migrating to 15!
        rt1.getFeatureConfig("kb-mod", "kb.action")!!.set("protect_key", 76)
        rt1.saveConfig()
        rt1.shutdown()

        val rt2 = PlatformRuntime(dir)
        rt2.registerInMemoryModule(makeModule())
        assertEquals(76, rt2.getFeatureConfig("kb-mod", "kb.action")!!.getKeybind("protect_key"))
        // Resetting universal toggle keybind key succeeds and restores defaultKeybind M (16)
        rt2.getFeatureConfig("kb-mod", "kb.toggle")!!.set(PlatformRuntime.FEATURE_TOGGLE_KEYBIND_KEY, 4) // A
        assertEquals(4, rt2.resolveFeatureToggleKeyCode("kb-mod", "kb.toggle"))
        assertTrue(rt2.resetFeatureConfigKey("kb-mod", "kb.toggle", PlatformRuntime.FEATURE_TOGGLE_KEYBIND_KEY))
        assertEquals(16, rt2.resolveFeatureToggleKeyCode("kb-mod", "kb.toggle"))
        // Extended default keybind names parse cleanly
        assertEquals(41, PlatformRuntime.parseDefaultKeybindName("ESC"))
        assertEquals(76, PlatformRuntime.parseDefaultKeybindName("DELETE"))
        assertEquals(82, PlatformRuntime.parseDefaultKeybindName("UP"))
        // removeUiPreference removes key cleanly
        rt2.setUiPreference("hud.rel.Default.test", "C:T:0:0:960:540")
        rt2.removeUiPreference("hud.rel.Default.test")
        assertNull(rt2.getUiPreference("hud.rel.Default.test"))
        rt2.shutdown()
    }

    @Test
    fun `FeatureBoundary PEAK(32) tracks rolling 32-sample window rather than lifetime monotonic peak`() {
        val boundary = FeatureBoundary({ _, _, _ -> }, {})
        val key = FeatureKey("mod", "feat")
        val metrics = boundary.metricsFor(key)
        metrics.recordNs(12_000_000L) // 12ms spike
        assertEquals(12.0, boundary.healthSnapshot(key).peakExecutionMs, 0.05)
        // Push 32 fresh 1ms samples so the 12ms spike ages out of the 32-sample window
        repeat(32) { metrics.recordNs(1_000_000L) }
        val snap = boundary.healthSnapshot(key)
        assertTrue(snap.peakExecutionMs <= 1.2, "PEAK(32) must reflect recent 32-sample window, got ${snap.peakExecutionMs}")
        assertFalse(snap.recentSamplesMs.isEmpty())
    }
}
