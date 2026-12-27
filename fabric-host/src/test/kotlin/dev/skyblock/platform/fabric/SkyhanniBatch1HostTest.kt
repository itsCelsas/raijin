package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser
import dev.skyblock.platform.fabric.adapter.FabricWorldRenderContext3D
import dev.skyblock.platform.fabric.adapter.WorldDrawCommand
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.PlayerInteractEvent
import dev.skyblock.platform.sdk.PlayerInteractKind
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.TitleEvent
import dev.skyblock.platform.sdk.TitleKind
import dev.skyblock.platform.sdk.Vec3d
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import org.joml.Quaternionf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class SkyhanniBatch1HostTest {

    @Test
    fun `living entity tint and opacity math handles opaque, translucent, rgb-only, and wet-shade blending`() {
        // Default passthrough
        assertEquals(-1, HostMixinBridge.combineEntityTintAndOpacity(-1, null, 1f))
        assertFalse(HostMixinBridge.shouldUseTranslucentEntityRenderType(null, 1f))

        // Opaque ARGB tint keeps opaque render type
        val redOpaque = HostMixinBridge.combineEntityTintAndOpacity(-1, 0xFFFF4020.toInt(), 1f)
        assertEquals(0xFFFF4020.toInt(), redOpaque)
        assertFalse(HostMixinBridge.shouldUseTranslucentEntityRenderType(0xFFFF4020.toInt(), 1f))

        // RGB-only tint (alpha byte 0) treated as opaque RGB rather than invisible
        val rgbOnly = HostMixinBridge.combineEntityTintAndOpacity(-1, 0x0000FF80, 1f)
        assertEquals(0xFF00FF80.toInt(), rgbOnly)
        assertFalse(HostMixinBridge.shouldUseTranslucentEntityRenderType(0x0000FF80, 1f))

        // Opacity < 1 scales alpha and activates translucent render type
        val halfAlpha = HostMixinBridge.combineEntityTintAndOpacity(-1, null, 0.5f)
        assertEquals(0x7F, (halfAlpha ushr 24) and 0xFF)
        assertEquals(0xFFFFFF, halfAlpha and 0x00FFFFFF)
        assertTrue(HostMixinBridge.shouldUseTranslucentEntityRenderType(null, 0.5f))

        // Semi-transparent ARGB tint activates translucent render type even with opacity = 1f
        val semiTint = HostMixinBridge.combineEntityTintAndOpacity(-1, 0x80FF0000.toInt(), 1f)
        assertEquals(0x80FF0000.toInt(), semiTint)
        assertTrue(HostMixinBridge.shouldUseTranslucentEntityRenderType(0x80FF0000.toInt(), 1f))

        // Combines with existing base tint (e.g., wet wolf shade) and opacity
        val combined = HostMixinBridge.combineEntityTintAndOpacity(0xFF808080.toInt(), 0xFFFF0000.toInt(), 0.5f)
        assertEquals(0x7F, (combined ushr 24) and 0xFF)
        assertEquals(0x80, (combined ushr 16) and 0xFF)
        assertEquals(0x00, (combined ushr 8) and 0xFF)
        assertEquals(0x00, combined and 0xFF)
    }

    @Test
    fun `legacy formatted string preserves color and bold codes for slayer names, scoreboard, and titles`() {
        val firePillar = Component.literal("3.2s ")
            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
            .append(Component.literal("8 hits").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
        assertEquals("§6§l3.2s §c§l8 hits", FabricSkyblockStateParser.toLegacyFormattedString(firePillar))

        val effigies = Component.literal("Effigies: ")
            .append(Component.literal("⧯").withStyle(ChatFormatting.RED))
            .append(Component.literal("⧯").withStyle(ChatFormatting.GRAY))
        assertEquals("Effigies: §c⧯§7⧯", FabricSkyblockStateParser.toLegacyFormattedString(effigies))

        val auric = Component.literal("AURIC").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
        assertEquals("§e§lAURIC", FabricSkyblockStateParser.toLegacyFormattedString(auric))
    }

    @Test
    fun `world render tracer start offsets forward along camera orientation and floating text keeps legacy codes`() {
        // Identity orientation looks along -Z in camera local space
        val forwardNegZ = FabricWorldRenderContext3D.computeTracerStart(
            cameraPos = Vec3d(10.0, 70.0, 20.0),
            orientation = Quaternionf(),
            offset = 0.5,
        )
        assertEquals(10.0, forwardNegZ.x, 1e-5)
        assertEquals(70.0, forwardNegZ.y, 1e-5)
        assertEquals(19.5, forwardNegZ.z, 1e-5)

        // Rotated 180 deg around Y (yaw=0 south in MC Camera) looks along +Z
        val yawSouth = Quaternionf().rotationYXZ(Math.PI.toFloat(), 0f, 0f)
        val forwardPosZ = FabricWorldRenderContext3D.computeTracerStart(
            cameraPos = Vec3d(10.0, 70.0, 20.0),
            orientation = yawSouth,
            offset = 0.5,
        )
        assertEquals(10.0, forwardPosZ.x, 1e-5)
        assertEquals(70.0, forwardPosZ.y, 1e-5)
        assertEquals(20.5, forwardPosZ.z, 1e-5)

        val ctx = FabricWorldRenderContext3D(Vec3d(0.0, 0.0, 0.0), 0f)
        ctx.drawFloatingText(Vec3d(1.0, 2.0, 3.0), "§4Beacon 3.2s", 0xFFFFFFFF.toInt(), 1.0f, true)
        val cmd = ctx.commands.single() as WorldDrawCommand.FloatingText
        assertEquals("§4Beacon 3.2s", cmd.text)
    }

    @Test
    fun `bridge dispatches attack entity and formatted title hooks and suppresses entity overrides when gate is active`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("batch1-host-bridge"))
        val bridge = HostMixinBridge { runtime }

        val module = object : SkyblockModule {
            override val id = "batch1-host-mod"
            override val name = "Batch 1 Host Mod"
            override val version = "1.0.0"
            override fun features() = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "batch1.host",
                        canonical = false,
                        name = "Batch 1 Host",
                        description = "Tests bridge dispatch",
                        category = FeatureCategory.SLAYERS,
                    )
                    override fun onEnable(context: FeatureContext) {
                        context.hooks.onPlayerInteract { evt ->
                            if (evt.kind == PlayerInteractKind.ATTACK_ENTITY) ContainerClickDecision.CANCEL
                            else ContainerClickDecision.ALLOW
                        }
                        context.hooks.onTitleOrActionBar { evt ->
                            if (evt.formattedText == "§b§lCRYSTAL") ChatInterceptResult.Cancel
                            else ChatInterceptResult.Pass
                        }
                        context.hooks.onEntityRender {
                            EntityRenderOverride(outlineGlowColor = 0xFFFF0000.toInt())
                        }
                    }
                }
            )
        }
        runtime.registerInMemoryModule(module, ModuleChannel.LOCAL_DEV)
        assertTrue(runtime.enableFeature("batch1-host-mod", "batch1.host"))

        assertEquals(
            ContainerClickDecision.CANCEL,
            bridge.dispatchPlayerInteract(PlayerInteractEvent(PlayerInteractKind.ATTACK_ENTITY)),
        )
        assertEquals(
            ChatInterceptResult.Cancel,
            bridge.dispatchTitle(TitleEvent(TitleKind.TITLE, "CRYSTAL", "§b§lCRYSTAL")),
        )

        val sample = EntitySnapshot(1, "u1", "minecraft:blaze", "Inferno Demonlord", Vec3d(0.0, 0.0, 0.0), 10f, 10f)
        assertEquals(0xFFFF0000.toInt(), bridge.dispatchEntityRender(sample)?.outlineGlowColor)
        bridge.entityRenderGate.withSuppressed {
            assertEquals(null, bridge.dispatchEntityRender(sample))
        }
    }

    @Test
    fun `mixins json registers living entity render state and renderer mixins`() {
        val text = javaClass.classLoader.getResourceAsStream("skyblock-platform.mixins.json")
            ?.bufferedReader()
            ?.readText()
            ?: error("skyblock-platform.mixins.json not found on test classpath")
        assertTrue("\"LivingEntityRenderStateMixin\"" in text)
        assertTrue("\"LivingEntityRendererMixin\"" in text)
    }
}
