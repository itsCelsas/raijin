package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.UiThemeTokens
import dev.skyblock.platform.sdk.Vec3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class RealExampleModulesIntegrationTest {

    private class RecordingHudContext(
        override val theme: UiThemeTokens,
    ) : HudRenderContext2D {
        override val viewportWidth = 1280
        override val viewportHeight = 720
        val drawnTexts = mutableListOf<String>()
        val translations = mutableListOf<Pair<Float, Float>>()
        val scales = mutableListOf<Pair<Float, Float>>()

        override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) {}
        override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {}
        override fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int) {}
        override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) {}
        override fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean) { drawnTexts.add(text) }
        override fun textWidth(text: String): Int = text.length * 6
        override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) {}
        override fun drawTexture(textureId: String, x: Int, y: Int, width: Int, height: Int, u0: Float, v0: Float, u1: Float, v1: Float) {}
        override fun pushScissor(x: Int, y: Int, width: Int, height: Int) {}
        override fun popScissor() {}
        override fun pushMatrix() {}
        override fun popMatrix() {}
        override fun translate(dx: Float, dy: Float) { translations.add(dx to dy) }
        override fun scale(sx: Float, sy: Float) { scales.add(sx to sy) }
    }

    @Test
    fun `loads real built example JARs, switches dungeon map provider preserving anchor, isolates crash, and hot reloads`(@TempDir tempDir: Path) {
        val coreJar = Path.of(System.getProperty("example.core.jar"))
        val acmeJar = Path.of(System.getProperty("example.acme.jar"))
        val odinJar = Path.of(System.getProperty("example.odin.jar"))

        val outgoingChat = mutableListOf<String>()
        val localChat = mutableListOf<String>()
        val runtime = PlatformRuntime(
            dataRoot = tempDir.resolve("real-artifacts"),
            localChatSink = { localChat.add(it) },
            outgoingChatSink = { outgoingChat.add(it) },
        )

        // Load out of order to prove dependency resolution orders shared library first
        val results = runtime.loadArchivesInOrder(
            listOf(
                acmeJar to ModuleChannel.LOCAL_DEV,
                odinJar to ModuleChannel.LOCAL_DEV,
                coreJar to ModuleChannel.LOCAL_DEV,
            )
        )
        assertTrue(results.all { it.success }, "All real example JARs must pass ASM sandbox and load cleanly: $results")
        assertEquals(listOf("community-dungeon-core", "acme-dungeons", "odin-map-port"), results.map { it.moduleId })

        // Verify library export isolation: exported scanner works, internal secret class is blocked
        val acmeLoader = runtime.classLoaderFor("acme-dungeons")!!
        assertNotNull(acmeLoader.loadClass("dev.skyblock.examples.dungeoncore.DungeonCoreScanner"))
        var blockedInternal = false
        try {
            acmeLoader.loadClass("dev.skyblock.examples.dungeoncore.internal.InternalLibrarySecret")
        } catch (_: ClassNotFoundException) {
            blockedInternal = true
        }
        assertTrue(blockedInternal, "Unexported internal library package must not be accessible to acme-dungeons")

        // Enable canonical dungeon.map from Acme; siblings stay OFF by default
        assertTrue(runtime.enableFeature("acme-dungeons", "dungeon.map"))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", "acme-dungeons.score_callout"))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", "dungeon.starred_mobs"))

        // Move shared canonical anchor dungeon.map.main and render Acme
        runtime.updateHudAnchor(HudAnchor("dungeon.map.main", x = 32.0, y = 28.0, scale = 1.15, sharedCanonical = true))
        val acmeHud = RecordingHudContext(runtime.currentTokens())
        runtime.renderHudWidgets(acmeHud, previewMode = true)
        assertTrue(acmeHud.drawnTexts.any { it.contains("Acme") }, "Acme map should render: ${acmeHud.drawnTexts}")
        assertEquals(32f to 28f, acmeHud.translations.first())
        assertEquals(1.15f to 1.15f, acmeHud.scales.first())

        // Switch canonical dungeon.map provider to OdinMap Port -> anchor preserved!
        assertTrue(runtime.switchCanonicalProvider("dungeon.map", "odin-map-port"))
        assertEquals(LifecycleState.DISABLED, runtime.featureState("acme-dungeons", "dungeon.map"))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("odin-map-port", "dungeon.map"))

        val odinHud = RecordingHudContext(runtime.currentTokens())
        runtime.renderHudWidgets(odinHud, previewMode = true)
        assertTrue(odinHud.drawnTexts.any { it.contains("OdinMap") }, "OdinMap should render: ${odinHud.drawnTexts}")
        assertEquals(32f to 28f, odinHud.translations.first())
        assertEquals(1.15f to 1.15f, odinHud.scales.first())

        // Enable Starred Mobs and verify EntityRenderHook glows starred mobs
        assertTrue(runtime.enableFeature("acme-dungeons", "dungeon.starred_mobs"))
        val glow = runtime.hooks.dispatchEntityRender(
            EntitySnapshot(1, "u1", "minecraft:zombie", "✯ Fel 10M❤", Vec3d(1.0, 64.0, 1.0), 100f, 100f)
        )
        assertNotNull(glow?.outlineGlowColor)

        // Enable custom slot 300 Score Callout -> fires party message via chat.send.party
        assertTrue(runtime.enableFeature("acme-dungeons", "acme-dungeons.score_callout"))
        runtime.tick(1L)
        assertTrue(outgoingChat.any { it.startsWith("/pc 300 Score Reached") }, "Expected party callout, got $outgoingChat")

        // Trip circuit breaker in score_callout while OdinMap & Starred Mobs keep running
        runtime.dispatchIncomingChat(ChatMessage("[CRASH_TEST]", "[CRASH_TEST]"))
        assertEquals(LifecycleState.CRASHED_PAUSED, runtime.featureState("acme-dungeons", "acme-dungeons.score_callout"))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("acme-dungeons", "dungeon.starred_mobs"))
        assertEquals(LifecycleState.ENABLED, runtime.featureState("odin-map-port", "dungeon.map"))

        // Trigger localhost hot reload of acme-dungeons -> fresh ClassLoader + circuit breaker reset!
        val server = HotReloadServer(runtime)
        server.start()
        try {
            val reply = HotReloadClient(server.port, server.authToken).triggerReload("acme-dungeons", acmeJar)
            assertTrue(reply.success, "Localhost hot reload of real acme-dungeons JAR should succeed: $reply")
            assertNotEquals(acmeLoader, runtime.classLoaderFor("acme-dungeons"))
            assertEquals(LifecycleState.ENABLED, runtime.featureState("acme-dungeons", "acme-dungeons.score_callout"))
        } finally {
            server.stop()
            runtime.shutdown()
        }
    }
}
