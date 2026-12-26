package dev.skyblock.platform.runtime

import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.ModuleContext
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

class Round5RuntimeHardeningTest {

    @Test
    fun `sandbox blocks CompletableFuture thenRunAsync subclassing SubmissionPublisher and ConstantDynamic`() {
        val verifier = BytecodeSandboxVerifier()

        // 1. CompletableFuture.thenRunAsync
        val cw1 = ClassWriter(0)
        cw1.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/AsyncBypass", null, "java/lang/Object", null)
        val mv1 = cw1.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
        mv1.visitCode()
        mv1.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/concurrent/CompletableFuture", "thenRunAsync", "(Ljava/lang/Runnable;)Ljava/util/concurrent/CompletableFuture;", false)
        mv1.visitInsn(Opcodes.RETURN)
        mv1.visitMaxs(2, 1)
        mv1.visitEnd()
        cw1.visitEnd()
        assertFalse(verifier.verifyClassBytes("AsyncBypass.class", cw1.toByteArray()).passed)

        // 2. Subclassing CompletableFuture
        val cw2 = ClassWriter(0)
        cw2.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/SubFuture", null, "java/util/concurrent/CompletableFuture", null)
        cw2.visitEnd()
        assertFalse(verifier.verifyClassBytes("SubFuture.class", cw2.toByteArray()).passed)

        // 3. SubmissionPublisher
        val cw3 = ClassWriter(0)
        cw3.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/PubBypass", null, "java/lang/Object", null)
        val mv3 = cw3.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
        mv3.visitCode()
        mv3.visitTypeInsn(Opcodes.NEW, "java/util/concurrent/SubmissionPublisher")
        mv3.visitInsn(Opcodes.RETURN)
        mv3.visitMaxs(2, 1)
        mv3.visitEnd()
        cw3.visitEnd()
        assertFalse(verifier.verifyClassBytes("PubBypass.class", cw3.toByteArray()).passed)

        // 4. ConstantDynamic referencing forbidden bootstrap / arg
        val cw4 = ClassWriter(0)
        cw4.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/CondyBypass", null, "java/lang/Object", null)
        val mv4 = cw4.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()Ljava/lang/Object;", null, null)
        mv4.visitCode()
        val bsm = Handle(
            Opcodes.H_INVOKESTATIC,
            "java/lang/invoke/ConstantBootstraps",
            "invoke",
            "(Ljava/lang/invoke/MethodHandles\$Lookup;Ljava/lang/String;Ljava/lang/Class;Ljava/lang/invoke/MethodHandle;[Ljava/lang/Object;)Ljava/lang/Object;",
            false,
        )
        val target = Handle(
            Opcodes.H_INVOKESTATIC,
            "java/util/concurrent/ForkJoinPool",
            "commonPool",
            "()Ljava/util/concurrent/ForkJoinPool;",
            false,
        )
        mv4.visitLdcInsn(ConstantDynamic("pool", "Ljava/lang/Object;", bsm, target))
        mv4.visitInsn(Opcodes.ARETURN)
        mv4.visitMaxs(2, 1)
        mv4.visitEnd()
        cw4.visitEnd()
        assertFalse(verifier.verifyClassBytes("CondyBypass.class", cw4.toByteArray()).passed)

        // 5. IsolatedModuleClassLoader blocks loading CompletableFuture and SubmissionPublisher at runtime
        IsolatedModuleClassLoader(
            moduleId = "test-mod",
            urls = emptyArray(),
            hostParent = Round5RuntimeHardeningTest::class.java.classLoader,
        ).use { loader ->
            assertThrows(ClassNotFoundException::class.java) {
                loader.loadClass("java.util.concurrent.CompletableFuture")
            }
            assertThrows(ClassNotFoundException::class.java) {
                loader.loadClass("java.util.concurrent.SubmissionPublisher")
            }
        }
    }

    @Test
    fun `inactive canonical providers never hijack Key M default toggle from active provider`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)

        fun makeMapModule(modId: String): SkyblockModule = object : SkyblockModule {
            override val id = modId
            override val name = modId
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = CanonicalSlots.DUNGEON_MAP.id,
                        name = "$modId Map",
                        canonical = true,
                        category = FeatureCategory.DUNGEONS,
                        description = "Dungeon Map",
                        defaultKeybind = "M",
                    )
                }
            )
        }

        runtime.registerInMemoryModule(makeMapModule("noammaddons"))
        runtime.registerInMemoryModule(makeMapModule("acme-dungeons"))
        runtime.registerInMemoryModule(makeMapModule("odin-map-port"))

        // Active provider starts as noammaddons
        assertEquals("noammaddons", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("noammaddons", CanonicalSlots.DUNGEON_MAP.id))

        // Press M (SDL scancode 16) -> enables ONLY noammaddons
        runtime.dispatchKeybindPress(16)
        assertEquals("noammaddons", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("noammaddons", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("odin-map-port", CanonicalSlots.DUNGEON_MAP.id))

        // Press M again -> disables noammaddons cleanly without inactive providers jumping in!
        runtime.dispatchKeybindPress(16)
        assertEquals("noammaddons", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("noammaddons", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("odin-map-port", CanonicalSlots.DUNGEON_MAP.id))

        // Unbinding active provider's keybind (-1) prevents M from firing ANY inactive provider!
        runtime.getFeatureConfig("noammaddons", CanonicalSlots.DUNGEON_MAP.id)!!
            .set(PlatformRuntime.FEATURE_TOGGLE_KEYBIND_KEY, -1)
        assertFalse(16 in runtime.activeEncodedKeybindCodes())
        runtime.dispatchKeybindPress(16)
        assertEquals("noammaddons", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("noammaddons", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("odin-map-port", CanonicalSlots.DUNGEON_MAP.id))
        runtime.shutdown()
    }

    @Test
    fun `profiles reject case-insensitive duplicates protect Default and handle huge future schemaVersion`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        assertFalse(runtime.createProfile("default"), "Case-insensitive duplicate of Default must be rejected")
        assertFalse(runtime.createProfile("DEFAULT"), "Case-insensitive duplicate of Default must be rejected")
        assertFalse(runtime.createProfile("m7"), "Case-insensitive duplicate of M7 must be rejected")
        assertFalse(runtime.deleteProfile("Default"), "Default profile must not be deletable")
        assertFalse(runtime.deleteProfile("default"), "Case-insensitive Default profile must not be deletable")

        assertTrue(runtime.createProfile("KuudraT5"))
        assertTrue(runtime.deleteProfile("KuudraT5"))
        assertEquals(-103, PlatformRuntime.parseDefaultKeybindName("Right"))
        runtime.shutdown()

        // Verify schemaVersion exceeding Int.MAX_VALUE does not throw NumberFormatException or quarantine
        val hugeDir = dir.resolve("huge-schema")
        Files.createDirectories(hugeDir)
        val cfgFile = StrataConfigStore.configFile(hugeDir)
        val hugeJson = """{"schemaVersion": 999999999999, "activeProfileName": "Future"}"""
        Files.writeString(cfgFile, hugeJson)
        var quarantined = false
        val outcome = StrataConfigStore.loadWithOutcome(hugeDir) { _, _ -> quarantined = true }
        assertNull(outcome.state)
        assertEquals(999999999999L, outcome.unsupportedFutureSchemaVersion)
        assertFalse(quarantined)
        assertEquals(hugeJson, Files.readString(cfgFile))
    }

    @Test
    fun `registerInMemoryModule rolls back on failure and shutdown flushes mutations made during save`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val broken = object : SkyblockModule {
            override val id = "broken-inmem"
            override val name = "Broken"
            override val version = "1.0.0"
            override fun onLoad(ctx: ModuleContext) {
                throw IllegalStateException("boom")
            }
            override fun features(): List<SkyblockFeature> = emptyList()
        }
        assertThrows(IllegalStateException::class.java) {
            runtime.registerInMemoryModule(broken)
        }
        assertNull(runtime.getModule("broken-inmem"), "Failed registerInMemoryModule must not leave zombie record")

        // Mutation tracking: save, then mutate before shutdown -> shutdown must flush latest value
        runtime.setUiPreference("phase", "before")
        assertTrue(runtime.saveConfig())
        assertFalse(runtime.hasUnsavedConfigMutations())

        runtime.setUiPreference("phase", "after-save")
        assertTrue(runtime.hasUnsavedConfigMutations())
        runtime.shutdown()

        val reloaded = StrataConfigStore.load(dir)
        assertEquals("after-save", reloaded?.uiPreferences?.get("phase"))
    }
}
