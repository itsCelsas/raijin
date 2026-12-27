package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.ModuleContext
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.WebSocketConnection
import dev.skyblock.platform.sdk.WebSocketListener
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class Round3RuntimeHardeningTest {

    @Test
    fun `sandbox blocks CompletableFuture completeAsync orTimeout ForkJoinTask and System setProperties`() {
        val verifier = BytecodeSandboxVerifier()

        fun buildCallBytes(owner: String, name: String, desc: String, opcode: Int = Opcodes.INVOKESTATIC): ByteArray {
            val cw = ClassWriter(0)
            cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "test/Bypass", null, "java/lang/Object", null)
            val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
            mv.visitCode()
            mv.visitMethodInsn(opcode, owner, name, desc, false)
            mv.visitInsn(Opcodes.RETURN)
            mv.visitMaxs(4, 2)
            mv.visitEnd()
            cw.visitEnd()
            return cw.toByteArray()
        }

        assertFalse(verifier.verifyClassBytes("A.class", buildCallBytes("java/util/concurrent/CompletableFuture", "completeAsync", "(Ljava/util/function/Supplier;)Ljava/util/concurrent/CompletableFuture;", Opcodes.INVOKEVIRTUAL)).passed)
        assertFalse(verifier.verifyClassBytes("B.class", buildCallBytes("java/util/concurrent/CompletableFuture", "orTimeout", "(JLjava/util/concurrent/TimeUnit;)Ljava/util/concurrent/CompletableFuture;", Opcodes.INVOKEVIRTUAL)).passed)
        assertFalse(verifier.verifyClassBytes("C.class", buildCallBytes("java/util/concurrent/CompletableFuture", "completeOnTimeout", "(Ljava/lang/Object;JLjava/util/concurrent/TimeUnit;)Ljava/util/concurrent/CompletableFuture;", Opcodes.INVOKEVIRTUAL)).passed)
        assertFalse(verifier.verifyClassBytes("D.class", buildCallBytes("java/util/concurrent/ForkJoinTask", "adapt", "(Ljava/lang/Runnable;)Ljava/util/concurrent/ForkJoinTask;")).passed)
        assertFalse(verifier.verifyClassBytes("E.class", buildCallBytes("java/lang/System", "setProperties", "(Ljava/util/Properties;)V")).passed)
        assertFalse(verifier.verifyClassBytes("F.class", buildCallBytes("java/lang/System", "console", "()Ljava/io/Console;")).passed)
    }

    @Test
    fun `websocket client isolates module listener crashes through boundary dispatcher`() {
        val tripped = AtomicInteger(0)
        val boundary = FeatureBoundary(
            onFeatureTrip = { _, _, _ -> tripped.incrementAndGet() },
            onDiagnostic = {},
        )
        val key = FeatureKey("ws-mod", "ws-feat")
        boundary.setState(key, LifecycleState.ENABLED)
        val tracker = boundary.trackerFor(key)

        var capturedListener: WebSocketListener? = null
        val fakeTransport = object : WebSocketTransport {
            override fun connect(url: String, headers: Map<String, String>, listener: WebSocketListener): WebSocketConnection {
                capturedListener = listener
                return object : WebSocketConnection {
                    override val resourceId: String = "fake-ws"
                    override val kind: String = "websocket"
                    override val isDisposed: Boolean = false
                    override val isOpen: Boolean = true
                    override fun sendText(message: String): Boolean = true
                    override fun close(code: Int, reason: String) {}
                    override fun dispose() {}
                }
            }
        }

        val client = DomainPinnedWebSocketClient(
            moduleId = "ws-mod",
            permissions = PermissionManifest(websocketDomains = listOf("ws.example.com")),
            tracker = tracker,
            transport = fakeTransport,
            callbackDispatcher = { op, block -> boundary.execute(key, op) { block() } },
        )

        client.connect("wss://ws.example.com/feed", emptyMap(), object : WebSocketListener {
            override fun onMessage(message: String) {
                throw IllegalStateException("boom in ws listener")
            }
        })

        // Delivering a message must NOT throw onto the transport thread; it trips the feature breaker!
        capturedListener!!.onMessage("hello")
        assertEquals(1, tripped.get())
        assertEquals(LifecycleState.CRASHED_PAUSED, boundary.stateOf(key))
    }

    @Test
    fun `ModuleContext skyblockData sweeps subscriptions on unload and isolates exceptions`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val ticks = AtomicInteger(0)
        val mod = object : SkyblockModule {
            override val id = "mod-sub-test"
            override val name = "Mod Sub Test"
            override val version = "1.0.0"
            override fun onLoad(ctx: ModuleContext) {
                ctx.skyblockData.subscribeServerTick {
                    ticks.incrementAndGet()
                    if (ticks.get() == 2) throw RuntimeException("module listener error")
                }
            }
            override fun features(): List<SkyblockFeature> = emptyList()
        }

        runtime.registerInMemoryModule(mod)
        runtime.emitServerTick(1L)
        runtime.emitServerTick(2L) // must not crash host
        assertEquals(2, ticks.get())

        runtime.unloadModule("mod-sub-test")
        runtime.emitServerTick(3L)
        assertEquals(2, ticks.get(), "Module-level subscription must be swept on unload")
        runtime.shutdown()
    }

    @Test
    fun `failed canonical slot replacement restores and re-enables previous provider`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val prevEnabled = AtomicInteger(0)

        fun makeMapMod(modId: String, failOnEnable: Boolean): SkyblockModule = object : SkyblockModule {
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
                        description = "Test",
                    )
                    override fun onEnable(ctx: FeatureContext) {
                        if (failOnEnable) throw IllegalStateException("broken provider")
                        prevEnabled.incrementAndGet()
                    }
                }
            )
        }

        runtime.registerInMemoryModule(makeMapMod("good-map", failOnEnable = false))
        runtime.registerInMemoryModule(makeMapMod("bad-map", failOnEnable = true))

        assertTrue(runtime.enableFeature("good-map", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals("good-map", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))

        assertFalse(runtime.enableFeature("bad-map", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals("good-map", runtime.activeProviderForSlot(CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("good-map", CanonicalSlots.DUNGEON_MAP.id))
        assertEquals(2, prevEnabled.get(), "Previous healthy provider must be re-enabled on replacement failure")
        runtime.shutdown()
    }

    @Test
    fun `RaijinConfigStore does not quarantine newer schemaVersion and sanitizes NaN doubles`(@TempDir dir: Path) {
        val cfgFile = RaijinConfigStore.configFile(dir)
        Files.writeString(cfgFile, """{"schemaVersion": 99, "activeProfileName": "Future"}""")
        var quarantined = false
        val loaded = RaijinConfigStore.load(dir) { _, _ -> quarantined = true }
        assertNull(loaded)
        assertFalse(quarantined, "Future schemaVersion must not be quarantined as corrupt")
        assertTrue(Files.isRegularFile(cfgFile), "Original future config file must remain intact")

        // Now verify NaN / Infinity in HudAnchor and DoubleRangeValue serialize and deserialize safely
        val profile = RaijinConfigStore.newThreadSafeProfile("Default")
        profile.hudAnchors["a"] = HudAnchor("a", Double.NaN, Double.POSITIVE_INFINITY, Double.NaN, true, false)
        profile.featureConfigs["m:f"] = mutableMapOf("r" to DoubleRangeValue(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY))
        RaijinConfigStore.save(
            dir,
            PersistedRaijinState(
                activeProfileName = "Default",
                uiTint = dev.skyblock.platform.sdk.GeneralUiTintConfig(),
                profiles = linkedMapOf("Default" to profile),
                uiPreferences = linkedMapOf(),
            )
        )
        val reloaded = RaijinConfigStore.load(dir)
        assertNotNull(reloaded)
        val anchor = reloaded!!.profiles["Default"]!!.hudAnchors["a"]!!
        assertTrue(anchor.x.isFinite() && anchor.y.isFinite() && anchor.scale.isFinite())
    }

    @Test
    fun `keybind dispatch resolves live rebound KeybindField mouse codes and universal toggle keybinds`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        val pressed = AtomicInteger(0)
        val mod = object : SkyblockModule {
            override val id = "kb-mod"
            override val name = "KB Mod"
            override val version = "1.0.0"
            override fun features(): List<SkyblockFeature> = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = "f1", name = "F1", canonical = false, category = FeatureCategory.GENERAL, description = "desc")
                    override fun configSchema() = ConfigSchema(listOf(KeybindField("action_kb", "Action", defaultValue = 16)))
                    override fun onEnable(ctx: FeatureContext) {
                        ctx.registerKeybind("action_kb", "Action", 16) { pressed.incrementAndGet() }
                    }
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(id = "f2", name = "F2", canonical = false, category = FeatureCategory.GENERAL, description = "desc")
                },
            )
        }
        runtime.registerInMemoryModule(mod)
        runtime.enableFeature("kb-mod", "f1")

        // Rebind f1's KeybindField to Mouse4 (-104)
        runtime.getFeatureConfig("kb-mod", "f1")!!.set("action_kb", -104)
        // Bind f2's universal feature toggle keybind to Mouse5 (-105)
        runtime.getFeatureConfig("kb-mod", "f2")!!.set(PlatformRuntime.FEATURE_TOGGLE_KEYBIND_KEY, -105)

        val codes = runtime.activeEncodedKeybindCodes()
        assertTrue(-104 in codes)
        assertTrue(-105 in codes)
        assertFalse(16 in codes)

        runtime.dispatchKeybindPress(-104)
        assertEquals(1, pressed.get())

        assertEquals(LifecycleState.DISABLED, runtime.featureState("kb-mod", "f2"))
        runtime.dispatchKeybindPress(-105)
        assertEquals(LifecycleState.ENABLED, runtime.featureState("kb-mod", "f2"))

        // Reserved profile names rejected
        assertFalse(runtime.createProfile("list"))
        assertFalse(runtime.createProfile("use"))
        assertFalse(runtime.createProfile("create"))
        assertFalse(runtime.createProfile("delete"))
        assertTrue(runtime.createProfile("KuudraT5"))

        // Custom image qualified disposal callback
        var disposedQualified: String? = null
        runtime.hooks.onCustomImageDisposed = { disposedQualified = it }
        val tracker = runtime.boundary.trackerFor(FeatureKey("kb-mod", "f1"))
        val handle = runtime.hooks.registryFor(FeatureKey("kb-mod", "f1"), tracker)
            .registerCustomImage("hub_map", byteArrayOf(1, 2, 3))
        assertNotNull(runtime.hooks.getCustomImageAsset("hub_map"))
        assertNotNull(runtime.hooks.getCustomImageAsset("kb-mod:hub_map"))
        handle.dispose()
        assertEquals("kb-mod:hub_map", disposedQualified)
        runtime.shutdown()
    }
}
