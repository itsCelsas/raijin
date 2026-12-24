package dev.skyblock.platform.fabric

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.BossBarSnapshot
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.PlayerInteractEvent
import dev.skyblock.platform.sdk.PlayerInteractKind
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SoundEvent
import dev.skyblock.platform.sdk.SoundInterceptResult
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.VisualEnvironmentOverride
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class Wave2HostBridgeTest {

    private fun testModule(id: String, onEnableBlock: (FeatureContext) -> Unit): SkyblockModule = object : SkyblockModule {
        override val id = id
        override val name = id
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "$id.feat",
                    canonical = false,
                    name = "Wave 2 Bridge Test",
                    description = "Wave 2 host bridge safety test",
                    category = FeatureCategory.DUNGEONS,
                )
                override fun onEnable(context: FeatureContext) = onEnableBlock(context)
            }
        )
    }

    @Test
    fun `wave 2 bridge presence flags fast-path when runtime is uninitialized or has zero hooks`(@TempDir tempDir: Path) {
        val uninit = HostMixinBridge { null }
        assertFalse(uninit.hasPlayerInteractHooks())
        assertFalse(uninit.hasBossBarHooks())
        assertFalse(uninit.hasVisualEnvironmentHooks())
        assertEquals(
            ContainerClickDecision.ALLOW,
            uninit.dispatchPlayerInteract(PlayerInteractEvent(PlayerInteractKind.LEFT_CLICK_BLOCK, BlockPos3i(0, 64, 0))),
        )
        assertNull(uninit.dispatchBossBar(BossBarSnapshot("b1", "Maxor", 0.5f)))
        assertEquals(VisualEnvironmentOverride(), uninit.dispatchVisualEnvironment())

        val runtime = PlatformRuntime(tempDir.resolve("wave2-empty"))
        val bridge = HostMixinBridge { runtime }
        assertFalse(bridge.hasPlayerInteractHooks())
        assertFalse(bridge.hasBossBarHooks())
        assertFalse(bridge.hasVisualEnvironmentHooks())
    }

    @Test
    fun `player interact bridge handles allow, cancel, re-entrancy guard, and disable sweep`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("wave2-interact"))
        val bridge = HostMixinBridge { runtime }
        val calls = AtomicInteger(0)

        runtime.registerInMemoryModule(
            testModule("w2-interact") { ctx ->
                ctx.hooks.onPlayerInteract { evt ->
                    calls.incrementAndGet()
                    // Re-entrant interact dispatch inside hook must short-circuit to ALLOW
                    assertEquals(ContainerClickDecision.ALLOW, bridge.dispatchPlayerInteract(evt))
                    if (evt.kind == PlayerInteractKind.RIGHT_CLICK_BLOCK && evt.heldItem?.skyblockId == "SUPERBOOM_TNT") {
                        ContainerClickDecision.CANCEL
                    } else if (evt.kind == PlayerInteractKind.RIGHT_CLICK_ENTITY) {
                        ContainerClickDecision.CANCEL
                    } else {
                        ContainerClickDecision.ALLOW
                    }
                }
            },
            ModuleChannel.LOCAL_DEV,
        )
        assertTrue(runtime.enableFeature("w2-interact", "w2-interact.feat"))
        assertTrue(bridge.hasPlayerInteractHooks())

        val boom = SkyblockItem("minecraft:tnt", "Superboom TNT", skyblockId = "SUPERBOOM_TNT")
        assertEquals(
            ContainerClickDecision.CANCEL,
            bridge.dispatchPlayerInteract(PlayerInteractEvent(PlayerInteractKind.RIGHT_CLICK_BLOCK, BlockPos3i(1, 2, 3), null, boom)),
        )
        assertEquals(
            ContainerClickDecision.ALLOW,
            bridge.dispatchPlayerInteract(PlayerInteractEvent(PlayerInteractKind.RIGHT_CLICK_AIR, null, null, null)),
        )
        assertEquals(
            ContainerClickDecision.CANCEL,
            bridge.dispatchPlayerInteract(PlayerInteractEvent(PlayerInteractKind.RIGHT_CLICK_ENTITY)),
        )
        assertEquals(3, calls.get())
        assertFalse(bridge.playerInteractGate.isActive())

        runtime.disableFeature("w2-interact", "w2-interact.feat")
        assertFalse(bridge.hasPlayerInteractHooks())
        assertEquals(
            ContainerClickDecision.ALLOW,
            bridge.dispatchPlayerInteract(PlayerInteractEvent(PlayerInteractKind.RIGHT_CLICK_BLOCK, BlockPos3i(1, 2, 3), null, boom)),
        )
    }

    @Test
    fun `boss bar, visual environment merging, and sound modify work cleanly through HostMixinBridge`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("wave2-visuals"))
        val bridge = HostMixinBridge { runtime }
        val soundCalls = AtomicInteger(0)

        runtime.registerInMemoryModule(
            testModule("w2-a") { ctx ->
                ctx.hooks.onBossBar { bar ->
                    if (bar.title.contains("Maxor")) "${bar.title} [P1]" else null
                }
                ctx.hooks.onVisualEnvironment {
                    VisualEnvironmentOverride(
                        screenDimAlpha = 0.35f,
                        disableFrontCamera = true,
                        hideDefaultBlockOutline = true,
                    )
                }
                ctx.hooks.onSound { evt ->
                    soundCalls.incrementAndGet()
                    assertEquals(SoundInterceptResult.Pass, bridge.dispatchSound(evt))
                    if (evt.soundId == "minecraft:entity.arrow.hit_player") {
                        SoundInterceptResult.Modify(volume = 0.25f, pitch = 1.5f)
                    } else {
                        SoundInterceptResult.Pass
                    }
                }
            },
            ModuleChannel.LOCAL_DEV,
        )
        runtime.registerInMemoryModule(
            testModule("w2-b") { ctx ->
                ctx.hooks.onBossBar { bar ->
                    if (bar.title.contains("[P1]")) "${bar.title} 100M" else null
                }
                ctx.hooks.onVisualEnvironment {
                    VisualEnvironmentOverride(
                        hideItemCooldowns = true,
                        hideRecipeBook = true,
                        autoSprint = true,
                    )
                }
            },
            ModuleChannel.LOCAL_DEV,
        )

        assertTrue(runtime.enableFeature("w2-a", "w2-a.feat"))
        assertTrue(runtime.enableFeature("w2-b", "w2-b.feat"))

        assertTrue(bridge.hasBossBarHooks())
        assertTrue(bridge.hasVisualEnvironmentHooks())
        assertTrue(bridge.hasSoundHooks())

        // Boss bar hooks chain cleanly
        assertEquals("Maxor [P1] 100M", bridge.dispatchBossBar(BossBarSnapshot("id-1", "Maxor", 0.75f)))
        assertNull(bridge.dispatchBossBar(BossBarSnapshot("id-2", "Storm", 1.0f)))

        // Visual environment hooks merge fields across modules
        val merged = bridge.dispatchVisualEnvironment()
        assertEquals(0.35f, merged.screenDimAlpha)
        assertTrue(merged.disableFrontCamera)
        assertTrue(merged.hideDefaultBlockOutline)
        assertTrue(merged.hideItemCooldowns)
        assertTrue(merged.hideRecipeBook)
        assertTrue(merged.autoSprint)

        // Sound Modify returns exact requested volume/pitch and respects re-entrancy gate
        val modRes = bridge.dispatchSound(SoundEvent("minecraft:entity.arrow.hit_player", 1.0f, 1.0f, Vec3d(0.0, 0.0, 0.0)))
        assertEquals(SoundInterceptResult.Modify(volume = 0.25f, pitch = 1.5f), modRes)
        assertEquals(1, soundCalls.get())
        assertFalse(bridge.soundGate.isActive())

        val passRes = bridge.dispatchSound(SoundEvent("minecraft:block.stone.break", 0.8f, 0.9f, Vec3d(1.0, 2.0, 3.0)))
        assertEquals(SoundInterceptResult.Pass, passRes)
        assertEquals(2, soundCalls.get())

        runtime.disableFeature("w2-a", "w2-a.feat")
        runtime.disableFeature("w2-b", "w2-b.feat")
        assertFalse(bridge.hasBossBarHooks())
        assertFalse(bridge.hasVisualEnvironmentHooks())
        assertFalse(bridge.hasSoundHooks())
    }
}
