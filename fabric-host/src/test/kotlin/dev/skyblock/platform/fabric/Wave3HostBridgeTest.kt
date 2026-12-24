package dev.skyblock.platform.fabric

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.VisualEnvironmentOverride
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Wave3HostBridgeTest {

    private fun testModule(id: String, onEnableBlock: (FeatureContext) -> Unit): SkyblockModule = object : SkyblockModule {
        override val id = id
        override val name = id
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "$id.feat",
                    canonical = false,
                    name = "Wave 3 Bridge Test",
                    description = "Wave 3 host bridge test",
                    category = FeatureCategory.DUNGEONS,
                )
                override fun onEnable(context: FeatureContext) = onEnableBlock(context)
            }
        )
    }

    @Test
    fun `wave 3 bridge fast-paths custom images, visual env, and F7 S3 door coordinates`(@TempDir tempDir: Path) {
        val empty = HostMixinBridge { null }
        assertFalse(empty.hasCustomImages())
        assertNull(empty.getCustomImageBytes("hub"))
        assertFalse(empty.hasVisualEnvironmentHooks())
        assertEquals(VisualEnvironmentOverride(), empty.dispatchVisualEnvironment())

        val runtime = PlatformRuntime(tempDir.resolve("w3-bridge"))
        val bridge = HostMixinBridge { runtime }
        assertFalse(bridge.hasCustomImages())
        assertEquals(19, SkyblockPlatformMod.F7_S3_IRON_DOORS.size)

        runtime.registerInMemoryModule(
            testModule("w3-b") { ctx ->
                ctx.hooks.registerCustomImage("hub", byteArrayOf(10, 20, 30))
                ctx.hooks.onVisualEnvironment {
                    VisualEnvironmentOverride(
                        disableShortbowPullback = true,
                        monoAudio = true,
                        fixF7S3Doors = true,
                        fixDoubleSneak = true,
                        fixRidingInputDelay = true,
                        noCameraClip = true,
                        customCameraDistance = 5.5f,
                        disableNausea = true,
                        customFov = 100f,
                        hideModTranslationKeys = true,
                        hubMapImageKey = "hub",
                        hubMapCropMode = false,
                    )
                }
            },
            ModuleChannel.LOCAL_DEV,
        )
        assertTrue(runtime.enableFeature("w3-b", "w3-b.feat"))

        assertTrue(bridge.hasCustomImages())
        assertArrayEquals(byteArrayOf(10, 20, 30), bridge.getCustomImageBytes("hub"))

        val env = bridge.dispatchVisualEnvironment()
        assertTrue(env.disableShortbowPullback)
        assertTrue(env.monoAudio)
        assertTrue(env.fixF7S3Doors)
        assertTrue(env.fixDoubleSneak)
        assertTrue(env.fixRidingInputDelay)
        assertTrue(env.noCameraClip)
        assertEquals(5.5f, env.customCameraDistance)
        assertTrue(env.disableNausea)
        assertEquals(100f, env.customFov)
        assertTrue(env.hideModTranslationKeys)
        assertEquals("hub", env.hubMapImageKey)
        assertFalse(env.hubMapCropMode)

        runtime.disableFeature("w3-b", "w3-b.feat")
        assertFalse(bridge.hasCustomImages())
        assertNull(bridge.getCustomImageBytes("hub"))
    }
}
