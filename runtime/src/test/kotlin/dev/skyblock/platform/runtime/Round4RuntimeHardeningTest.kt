package dev.skyblock.platform.runtime

import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class Round4RuntimeHardeningTest {

    @Test
    fun `sandbox blocks CompletableFuture defaultExecutor and CountedCompleter`() {
        val verifier = BytecodeSandboxVerifier()

        fun buildCallBytes(owner: String, name: String, desc: String, opcode: Int = Opcodes.INVOKEVIRTUAL): ByteArray {
            val cw = ClassWriter(0)
            cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/BypassR4", null, "java/lang/Object", null)
            val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
            mv.visitCode()
            mv.visitMethodInsn(opcode, owner, name, desc, false)
            mv.visitInsn(Opcodes.RETURN)
            mv.visitMaxs(4, 2)
            mv.visitEnd()
            cw.visitEnd()
            return cw.toByteArray()
        }

        assertFalse(
            verifier.verifyClassBytes(
                "DefaultExec.class",
                buildCallBytes(
                    "java/util/concurrent/CompletableFuture",
                    "defaultExecutor",
                    "()Ljava/util/concurrent/Executor;",
                    Opcodes.INVOKEVIRTUAL,
                ),
            ).passed,
            "CompletableFuture.defaultExecutor() must be rejected by bytecode sandbox",
        )
        assertFalse(
            verifier.verifyClassBytes(
                "CountedCompleterUse.class",
                buildCallBytes(
                    "java/util/concurrent/CountedCompleter",
                    "tryComplete",
                    "()V",
                    Opcodes.INVOKEVIRTUAL,
                ),
            ).passed,
            "CountedCompleter must be rejected by bytecode sandbox",
        )
    }

    @Test
    fun `future schemaVersion puts runtime in read-only mode so saves and shutdown never clobber user config`(@TempDir dir: Path) {
        val cfgFile = StrataConfigStore.configFile(dir)
        val originalJson = """{"schemaVersion": 99, "activeProfileName": "FutureProfile"}"""
        Files.writeString(cfgFile, originalJson)

        val runtime = PlatformRuntime(dir)
        assertTrue(runtime.configReadOnlyFutureSchema, "Runtime must enter read-only config mode for future schemaVersion")
        assertTrue(runtime.diagnostics().any { it.title.contains("Newer strata-config.json schema (v99)") })

        runtime.createProfile("NewLocal")
        runtime.switchProfile("NewLocal")
        assertFalse(runtime.saveConfig(), "saveConfig() must refuse to overwrite a future-schema config file")
        runtime.saveConfigAsync()
        runtime.shutdown()

        assertEquals(originalJson, Files.readString(cfgFile), "Future-schema config file must remain untouched on disk")
    }

    @Test
    fun `concurrent saveConfigAsync saveConfig and shutdown never overwrite newer state or throw`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        for (i in 1..15) {
            runtime.setUiPreference("seq", i.toString())
            runtime.saveConfigAsync()
            if (i % 5 == 0) {
                assertTrue(runtime.saveConfig())
            }
        }
        runtime.setUiPreference("seq", "final")
        runtime.saveConfigAsync()
        runtime.shutdown()
        // Calling saveConfigAsync after shutdown must safely no-op instead of throwing RejectedExecutionException
        runtime.saveConfigAsync()

        val reloaded = StrataConfigStore.load(dir)
        assertEquals("final", reloaded?.uiPreferences?.get("seq"))
    }

    @Test
    fun `multiple keybinds on one feature do not collapse onto a single unrelated KeybindField`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val kb1Hits = AtomicInteger(0)
        val kb2Hits = AtomicInteger(0)

        val mod = object : SkyblockModule {
            override val id = "multi-kb"
            override val name = "Multi KB"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "dual",
                        name = "Dual Action",
                        canonical = false,
                        category = FeatureCategory.GENERAL,
                        description = "Two independent keybinds",
                    )
                    override fun configSchema() = ConfigSchema(
                        listOf(KeybindField("unrelated_field", "Unrelated", defaultValue = 4))
                    )
                    override fun onEnable(ctx: FeatureContext) {
                        ctx.registerKeybind("first_action", "First", 10) { kb1Hits.incrementAndGet() }
                        ctx.registerKeybind("second_action", "Second", 11) { kb2Hits.incrementAndGet() }
                    }
                }
            )
        }

        runtime.registerInMemoryModule(mod)
        runtime.enableFeature("multi-kb", "dual")

        val codes = runtime.activeEncodedKeybindCodes()
        assertTrue(10 in codes)
        assertTrue(11 in codes)

        runtime.dispatchKeybindPress(10)
        assertEquals(1, kb1Hits.get())
        assertEquals(0, kb2Hits.get())

        runtime.dispatchKeybindPress(11)
        assertEquals(1, kb1Hits.get())
        assertEquals(1, kb2Hits.get())
        runtime.shutdown()
    }

    @Test
    fun `defaultKeybind toggles feature in-game and resetFeatureConfig clears custom toggle keybind`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val mod = object : SkyblockModule {
            override val id = "default-kb"
            override val name = "Default KB"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "map_toggle",
                        name = "Map Toggle",
                        canonical = false,
                        category = FeatureCategory.DUNGEONS,
                        description = "Has default keybind M",
                        defaultKeybind = "M",
                    )
                }
            )
        }

        runtime.registerInMemoryModule(mod)
        // SDL scancode for M is 16
        assertTrue(16 in runtime.activeEncodedKeybindCodes(), "Default keybind M (16) must be active for polling")
        assertEquals(LifecycleState.DISABLED, runtime.featureState("default-kb", "map_toggle"))

        runtime.dispatchKeybindPress(16)
        assertEquals(LifecycleState.ENABLED, runtime.featureState("default-kb", "map_toggle"))

        // Rebind universal toggle keybind to Mouse4 (-104), then verify resetFeatureConfig restores default M (16)
        runtime.getFeatureConfig("default-kb", "map_toggle")!!.set(PlatformRuntime.FEATURE_TOGGLE_KEYBIND_KEY, -104)
        assertTrue(-104 in runtime.activeEncodedKeybindCodes())
        assertFalse(16 in runtime.activeEncodedKeybindCodes())

        val resetCount = runtime.resetFeatureConfig("default-kb", "map_toggle")
        assertTrue(resetCount >= 1)
        assertTrue(16 in runtime.activeEncodedKeybindCodes(), "Resetting feature must restore default keybind M (16)")
        runtime.shutdown()
    }
}
