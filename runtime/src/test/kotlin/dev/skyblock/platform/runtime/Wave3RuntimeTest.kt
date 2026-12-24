package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.sdk.CapabilityDeniedException
import dev.skyblock.platform.sdk.ClickAction
import dev.skyblock.platform.sdk.ContainerInputResult
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HttpResponse
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.VisualEnvironmentOverride
import dev.skyblock.platform.sdk.WebSocketConnection
import dev.skyblock.platform.sdk.WebSocketListener
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Wave3RuntimeTest {

    private class FakeWsTransport : WebSocketTransport {
        val openedUrls = mutableListOf<String>()
        val sentMessages = mutableListOf<String>()
        val closedConnections = mutableListOf<String>()

        override fun connect(
            url: String,
            headers: Map<String, String>,
            listener: WebSocketListener,
        ): WebSocketConnection {
            openedUrls.add(url)
            listener.onOpen()
            return object : WebSocketConnection {
                override val resourceId = "fake-ws-${openedUrls.size}"
                override val kind = "websocket"
                override var isDisposed = false
                override var isOpen = true
                override fun sendText(message: String): Boolean {
                    if (!isOpen) return false
                    sentMessages.add(message)
                    return true
                }
                override fun close(code: Int, reason: String) {
                    if (isOpen) {
                        isOpen = false
                        isDisposed = true
                        closedConnections.add(url)
                        listener.onClosed(code, reason)
                    }
                }
                override fun dispose() = close()
            }
        }
    }

    private fun testModule(id: String, onEnableBlock: (FeatureContext) -> Unit): SkyblockModule = object : SkyblockModule {
        override val id = id
        override val name = id
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "$id.feat",
                    canonical = false,
                    name = "Wave 3 Test",
                    description = "Wave 3 runtime test",
                    category = FeatureCategory.GENERAL,
                )
                override fun onEnable(context: FeatureContext) = onEnableBlock(context)
            }
        )
    }

    @Test
    fun `http response equality uses bodyBytes contentEquals`() {
        val a = HttpResponse(200, "ok", emptyMap(), byteArrayOf(1, 2, 3))
        val b = HttpResponse(200, "ok", emptyMap(), byteArrayOf(1, 2, 3))
        val c = HttpResponse(200, "ok", emptyMap(), byteArrayOf(1, 2, 4))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
    }

    @Test
    fun `container forward slot click supports closeAfter default and override`() {
        val d = ContainerInputResult.ForwardSlotClick(slotIndex = 3)
        assertFalse(d.closeAfter)
        val c = ContainerInputResult.ForwardSlotClick(slotIndex = 4, action = ClickAction.RIGHT, hotbarButton = 1, closeAfter = true)
        assertTrue(c.closeAfter)
    }

    @Test
    fun `domain pinned websocket enforces scheme, allowlist, payload limit, rate limit, and close on disable`(@TempDir tempDir: Path) {
        val fake = FakeWsTransport()
        val now = longArrayOf(1_000L)
        val boundary = FeatureBoundary(onFeatureTrip = { _, _, _ -> }, onDiagnostic = {})
        val key = FeatureKey("ws-mod", "ws.feat")
        val tracker = boundary.trackerFor(key)
        val client = DomainPinnedWebSocketClient(
            moduleId = "ws-mod",
            permissions = PermissionManifest(websocketDomains = listOf("ws.example.com", "localhost")),
            tracker = tracker,
            transport = fake,
            clockMs = { now[0] },
            maxMessageBytes = 64,
            burstLimit = 3,
            windowMs = 10_000L,
        )

        // Disallowed host
        assertThrows(CapabilityDeniedException::class.java) {
            client.connect("wss://evil.example.com/socket", listener = object : WebSocketListener {})
        }
        // Disallowed ws:// for non-localhost
        assertThrows(CapabilityDeniedException::class.java) {
            client.connect("ws://ws.example.com/socket", listener = object : WebSocketListener {})
        }
        // Allowed ws:// for localhost and wss:// for allowlisted host
        val localConn = client.connect("ws://localhost:8080/dev", listener = object : WebSocketListener {})
        val remoteConn = client.connect("wss://ws.example.com/live", listener = object : WebSocketListener {})
        assertTrue(localConn.isOpen)
        assertTrue(remoteConn.isOpen)

        // Payload limit
        assertThrows(IllegalArgumentException::class.java) {
            remoteConn.sendText("x".repeat(65))
        }

        // Rate limit
        assertTrue(remoteConn.sendText("m1"))
        assertTrue(remoteConn.sendText("m2"))
        assertTrue(remoteConn.sendText("m3"))
        assertFalse(remoteConn.sendText("m4"))

        // Advance past window resets rate limit
        now[0] += 10_001L
        assertTrue(remoteConn.sendText("m5"))

        // Sweeping feature tracker closes all open sockets automatically
        tracker.sweepAll()
        assertFalse(localConn.isOpen)
        assertFalse(remoteConn.isOpen)
        assertEquals(2, fake.closedConnections.size)

        // Verify PlatformRuntime exposes webSocket on FeatureContext
        val runtime = PlatformRuntime(tempDir.resolve("ws-rt"))
        var wsAvailable = false
        runtime.registerInMemoryModule(
            testModule("ws-rt-mod") { ctx ->
                wsAvailable = runCatching {
                    ctx.webSocket.connect("wss://blocked.example.com", listener = object : WebSocketListener {})
                }.exceptionOrNull() is CapabilityDeniedException
            },
            ModuleChannel.LOCAL_DEV,
        )
        assertTrue(runtime.enableFeature("ws-rt-mod", "ws-rt-mod.feat"))
        assertTrue(wsAvailable)
    }

    @Test
    fun `hook dispatcher merges wave 3 visual and entity fields and enforces custom image limits and cleanup`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("w3-hooks"))

        runtime.registerInMemoryModule(
            testModule("w3-a") { ctx ->
                ctx.hooks.onVisualEnvironment {
                    VisualEnvironmentOverride(
                        disableShortbowPullback = true,
                        monoAudio = true,
                        fixF7S3Doors = true,
                        noCameraClip = true,
                        customCameraDistance = 6.5f,
                        disableNausea = true,
                    )
                }
                ctx.hooks.onEntityRender {
                    EntityRenderOverride(scaleX = 1.5f, nametagOffsetY = 0.4f, clickThrough = true)
                }
                ctx.hooks.registerCustomImage("hub-map", byteArrayOf(1, 2, 3, 4))
            },
            ModuleChannel.LOCAL_DEV,
        )
        runtime.registerInMemoryModule(
            testModule("w3-b") { ctx ->
                ctx.hooks.onVisualEnvironment {
                    VisualEnvironmentOverride(
                        fixDoubleSneak = true,
                        fixRidingInputDelay = true,
                        customCameraDistance = 9.0f, // second non-null must not override first
                        customFov = 110f,
                        hideModTranslationKeys = true,
                        hubMapImageKey = "hub-map",
                        hubMapCropMode = false,
                    )
                }
                ctx.hooks.onEntityRender {
                    EntityRenderOverride(scaleX = 2.0f, scaleY = -1.0f, scaleZ = 0.5f, nametagOffsetY = 0.9f)
                }
            },
            ModuleChannel.LOCAL_DEV,
        )

        assertTrue(runtime.enableFeature("w3-a", "w3-a.feat"))
        assertTrue(runtime.enableFeature("w3-b", "w3-b.feat"))

        val env = runtime.hooks.dispatchVisualEnvironment()
        assertTrue(env.disableShortbowPullback)
        assertTrue(env.monoAudio)
        assertTrue(env.fixF7S3Doors)
        assertTrue(env.fixDoubleSneak)
        assertTrue(env.fixRidingInputDelay)
        assertTrue(env.noCameraClip)
        assertEquals(6.5f, env.customCameraDistance)
        assertTrue(env.disableNausea)
        assertEquals(110f, env.customFov)
        assertTrue(env.hideModTranslationKeys)
        assertEquals("hub-map", env.hubMapImageKey)
        assertFalse(env.hubMapCropMode)

        val ent = runtime.hooks.dispatchEntityRender(EntitySnapshot(1, "u1", "minecraft:player", null, Vec3d(0.0, 0.0, 0.0), 20f, 20f))!!
        assertEquals(1.5f, ent.scaleX)
        assertEquals(-1.0f, ent.scaleY)
        assertEquals(0.5f, ent.scaleZ)
        assertEquals(0.4f, ent.nametagOffsetY)
        assertTrue(ent.clickThrough)

        assertTrue(runtime.hooks.hasCustomImages())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), runtime.hooks.getCustomImageBytes("hub-map"))
        assertNull(runtime.hooks.getCustomImageBytes("missing"))

        // Disabling w3-a removes its custom image
        runtime.disableFeature("w3-a", "w3-a.feat")
        assertFalse(runtime.hooks.hasCustomImages())
        assertNull(runtime.hooks.getCustomImageBytes("hub-map"))

        // Validate blank key, >16MB size limit, and >8 active images per module
        val boundary = FeatureBoundary(onFeatureTrip = { _, _, _ -> }, onDiagnostic = {})
        val dispatcher = HostHookDispatcher(boundary)
        val key = FeatureKey("img-mod", "img.feat")
        val reg = dispatcher.registryFor(key, boundary.trackerFor(key))

        assertThrows(IllegalArgumentException::class.java) {
            reg.registerCustomImage("   ", byteArrayOf(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            reg.registerCustomImage("huge", ByteArray(16 * 1024 * 1024 + 1))
        }
        val handles = (1..8).map { i -> reg.registerCustomImage("k$i", byteArrayOf(i.toByte())) }
        assertThrows(IllegalArgumentException::class.java) {
            reg.registerCustomImage("k9", byteArrayOf(9))
        }
        handles.first().dispose()
        assertNotNull(reg.registerCustomImage("k9", byteArrayOf(9)))
        assertArrayEquals(byteArrayOf(9), dispatcher.getCustomImageBytes("k9"))
    }
}
