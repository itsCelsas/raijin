package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.UiThemeTokens
import java.nio.file.Files
import java.nio.file.Path

/**
 * Standalone live runtime verifier invoked against the real built example module JARs
 * to prove sandbox loading, canonical provider switching with preserved HUD anchors,
 * circuit-breaker crash isolation, and localhost hot reload end-to-end.
 */
object PlatformLiveDemoMain {
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size >= 3) { "Usage: PlatformLiveDemoMain <coreJar> <acmeJar> <odinJar>" }
        val coreJar = Path.of(args[0])
        val acmeJar = Path.of(args[1])
        val odinJar = Path.of(args[2])

        val tempDir = Files.createTempDirectory("skyblock-platform-live-verify")
        val outgoingChat = mutableListOf<String>()
        val localChat = mutableListOf<String>()
        val runtime = PlatformRuntime(
            dataRoot = tempDir,
            localChatSink = { localChat.add(it) },
            outgoingChatSink = { outgoingChat.add(it) },
        )

        val loadResults = runtime.loadArchivesInOrder(
            listOf(
                acmeJar to ModuleChannel.LOCAL_DEV,
                odinJar to ModuleChannel.LOCAL_DEV,
                coreJar to ModuleChannel.LOCAL_DEV,
            )
        )
        check(loadResults.all { it.success }) { "Module load failed: $loadResults" }
        println("[LIVE] Loaded real JARs in dependency order: ${loadResults.map { "${it.moduleId} (${it.durationMs}ms)" }}")

        // Enable dungeon.map on Acme, move shared HUD anchor, switch to OdinMap Port
        check(runtime.enableFeature("acme-dungeons", "dungeon.map"))
        runtime.updateHudAnchor(HudAnchor("dungeon.map.main", x = 24.0, y = 30.0, scale = 1.20, sharedCanonical = true))
        check(runtime.switchCanonicalProvider("dungeon.map", "odin-map-port"))
        val preserved = runtime.hudAnchor("dungeon.map.main")!!
        check(preserved.x == 24.0 && preserved.y == 30.0 && preserved.scale == 1.20)
        println("[LIVE] Canonical provider switched acme-dungeons -> odin-map-port; shared anchor preserved at (${preserved.x}, ${preserved.y}, ${preserved.scale}x)")

        // Render live widget with custom UI tint
        runtime.updateUiTint(GeneralUiTintConfig(accentRgb = 0xA371F7, surfaceTintIntensity = 0.30, panelOpacity = 0.92, tintModuleHuds = true))
        val drawn = mutableListOf<String>()
        runtime.renderHudWidgets(object : HudRenderContext2D {
            override val viewportWidth = 1280
            override val viewportHeight = 720
            override val theme: UiThemeTokens = runtime.currentTokens()
            override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) {}
            override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {}
            override fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int) {}
            override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) {}
            override fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean) { drawn.add(text) }
            override fun textWidth(text: String) = text.length * 6
            override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) {}
            override fun drawTexture(textureId: String, x: Int, y: Int, width: Int, height: Int, u0: Float, v0: Float, u1: Float, v1: Float) {}
            override fun pushScissor(x: Int, y: Int, width: Int, height: Int) {}
            override fun popScissor() {}
            override fun pushMatrix() {}
            override fun popMatrix() {}
            override fun translate(dx: Float, dy: Float) {}
            override fun scale(sx: Float, sy: Float) {}
        }, previewMode = true)
        check(drawn.any { it.contains("OdinMap") })
        println("[LIVE] Rendered OdinMap widget with tinted tokens: $drawn")

        // Trip per-feature crash circuit breaker on score_callout, keep odin-map-port running
        check(runtime.enableFeature("acme-dungeons", "acme-dungeons.score_callout"))
        runtime.dispatchIncomingChat(ChatMessage("[CRASH_TEST]", "[CRASH_TEST]"))
        check(runtime.featureState("acme-dungeons", "acme-dungeons.score_callout").name == "CRASHED_PAUSED")
        check(runtime.featureState("odin-map-port", "dungeon.map").name == "ENABLED")
        println("[LIVE] Circuit breaker tripped score_callout (swept resources) while dungeon.map remained ENABLED")

        // Hot reload over localhost HTTP daemon and verify recovery
        val server = HotReloadServer(runtime)
        server.start()
        try {
            val beforeLoader = runtime.classLoaderFor("acme-dungeons")
            val reply = HotReloadClient(server.port, server.authToken).triggerReload("acme-dungeons", acmeJar)
            check(reply.success) { "Hot reload failed: $reply" }
            check(runtime.classLoaderFor("acme-dungeons") !== beforeLoader)
            check(runtime.featureState("acme-dungeons", "acme-dungeons.score_callout").name == "ENABLED")
            println("[LIVE] Localhost hot reload succeeded in ${reply.durationMs}ms on 127.0.0.1:${server.port}; circuit breaker reset to ENABLED")
        } finally {
            server.stop()
            runtime.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }
}
