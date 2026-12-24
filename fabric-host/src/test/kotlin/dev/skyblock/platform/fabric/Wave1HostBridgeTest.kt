package dev.skyblock.platform.fabric

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ClickAction
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerInputResult
import dev.skyblock.platform.sdk.ContainerScreenRenderResult
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.GuiKeyScrollEvent
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.ParticleEvent
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.Vec3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class Wave1HostBridgeTest {

    private fun testModule(id: String, onEnableBlock: (FeatureContext) -> Unit): SkyblockModule = object : SkyblockModule {
        override val id = id
        override val name = id
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "$id.feat",
                    canonical = false,
                    name = "Wave 1 Bridge Test",
                    description = "Wave 1 host bridge safety test",
                    category = FeatureCategory.DUNGEONS,
                )
                override fun onEnable(context: FeatureContext) = onEnableBlock(context)
            }
        )
    }

    private fun noopHudCtx(): HudRenderContext2D = object : HudRenderContext2D {
        override val viewportWidth = 100
        override val viewportHeight = 100
        override val theme = GeneralUiTintConfig().toTokens()
        override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) {}
        override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {}
        override fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int) {}
        override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) {}
        override fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean) {}
        override fun textWidth(text: String) = text.length * 6
        override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) {}
        override fun drawTexture(textureId: String, x: Int, y: Int, width: Int, height: Int, u0: Float, v0: Float, u1: Float, v1: Float) {}
        override fun pushScissor(x: Int, y: Int, width: Int, height: Int) {}
        override fun popScissor() {}
        override fun pushMatrix() {}
        override fun popMatrix() {}
        override fun translate(dx: Float, dy: Float) {}
        override fun scale(sx: Float, sy: Float) {}
    }

    @Test
    fun `wave 1 bridge presence flags fast-path and guard particle re-entrancy`(@TempDir tempDir: Path) {
        val emptyBridge = HostMixinBridge { null }
        assertFalse(emptyBridge.hasParticleHooks())
        assertFalse(emptyBridge.hasContainerPreRenderHooks())
        assertFalse(emptyBridge.hasContainerInputHooks())
        assertFalse(emptyBridge.hasMapDataListeners())
        assertFalse(emptyBridge.hasEntityDeathListeners())
        assertFalse(emptyBridge.hasPlayerTeleportListeners())
        assertFalse(emptyBridge.hasEntityMoveListeners())

        val runtime = PlatformRuntime(tempDir.resolve("wave1-bridge"))
        val bridge = HostMixinBridge { runtime }
        assertFalse(bridge.hasParticleHooks())
        assertFalse(bridge.hasContainerPreRenderHooks())
        assertFalse(bridge.hasContainerInputHooks())

        val particleCalls = AtomicInteger(0)
        runtime.registerInMemoryModule(
            testModule("w1-b") { ctx ->
                ctx.hooks.onParticle { evt ->
                    particleCalls.incrementAndGet()
                    assertEquals(ContainerClickDecision.ALLOW, bridge.dispatchParticle(evt))
                    ContainerClickDecision.CANCEL
                }
                ctx.hooks.onContainerPreRender { _, _, _, _ ->
                    ContainerScreenRenderResult(cancelVanillaRender = true)
                }
                ctx.hooks.onContainerInput { _, _ ->
                    ContainerInputResult.ForwardSlotClick(4, ClickAction.RIGHT, 0)
                }
                ctx.skyblockData.subscribeMapData {}
                ctx.skyblockData.subscribeEntityDeath {}
                ctx.skyblockData.subscribePlayerTeleport {}
                ctx.skyblockData.subscribeEntityMove {}
            },
            ModuleChannel.LOCAL_DEV,
        )
        assertTrue(runtime.enableFeature("w1-b", "w1-b.feat"))

        assertTrue(bridge.hasParticleHooks())
        assertTrue(bridge.hasContainerPreRenderHooks())
        assertTrue(bridge.hasContainerInputHooks())
        assertTrue(bridge.hasMapDataListeners())
        assertTrue(bridge.hasEntityDeathListeners())
        assertTrue(bridge.hasPlayerTeleportListeners())
        assertTrue(bridge.hasEntityMoveListeners())

        val res = bridge.dispatchParticle(ParticleEvent("minecraft:flame", Vec3d(1.0, 2.0, 3.0)))
        assertEquals(ContainerClickDecision.CANCEL, res)
        assertEquals(1, particleCalls.get())
        assertFalse(bridge.particleGate.isActive())

        val container = ContainerSnapshot("Test", "ChestMenu", listOf(ContainerSlot(4, null)))
        assertTrue(bridge.dispatchContainerPreRender(container, 0, 0, noopHudCtx()).cancelVanillaRender)
        assertEquals(
            ContainerInputResult.ForwardSlotClick(4, ClickAction.RIGHT, 0),
            bridge.dispatchContainerInput(container, GuiKeyScrollEvent("Test", mouseButton = 0)),
        )

        runtime.disableFeature("w1-b", "w1-b.feat")
        assertFalse(bridge.hasParticleHooks())
        assertFalse(bridge.hasContainerPreRenderHooks())
        assertFalse(bridge.hasContainerInputHooks())
    }
}
