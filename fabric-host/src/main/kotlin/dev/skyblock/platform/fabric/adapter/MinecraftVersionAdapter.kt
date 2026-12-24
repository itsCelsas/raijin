package dev.skyblock.platform.fabric.adapter

import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.SkyblockStateSnapshot
import dev.skyblock.platform.sdk.UiThemeTokens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

/**
 * Sliding two-version Fabric support window descriptor (26.3 mainstream + 26.4 latest).
 */
data class VersionWindowDescriptor(
    val runningMinecraftVersion: String,
    val mainstreamVersion: String = "26.3",
    val latestVersion: String = "26.4",
) {
    val supportedVersions: List<String> = listOf(mainstreamVersion, latestVersion)
    fun isWithinWindow(mcVersion: String): Boolean = supportedVersions.any { mcVersion.startsWith(it) }
}

/**
 * Clean version adapter boundary isolating Minecraft 26.3 / 26.4 internals from the host core and UI.
 */
interface MinecraftVersionAdapter {
    val versionWindow: VersionWindowDescriptor
    fun displayLocalChat(text: String)
    fun sendOutgoingChatOrCommand(text: String)
    fun readClipboard(): String?
    fun writeClipboard(text: String)
    fun openScreen(screen: Screen?)
    fun extractSkyblockSnapshot(): SkyblockStateSnapshot
    fun createHudContext(graphics: GuiGraphicsExtractor, theme: UiThemeTokens): HudRenderContext2D
}

/**
 * Concrete Fabric 26.3 adapter using `GuiGraphicsExtractor` and Mojang deobfuscated mappings.
 */
class Fabric263VersionAdapter : MinecraftVersionAdapter {
    override val versionWindow = VersionWindowDescriptor(runningMinecraftVersion = "26.3")

    override fun displayLocalChat(text: String) {
        val mc = Minecraft.getInstance()
        mc.execute {
            mc.player?.sendSystemMessage(Component.literal(text))
        }
    }

    override fun sendOutgoingChatOrCommand(text: String) {
        val mc = Minecraft.getInstance()
        val conn = mc.connection ?: return
        val trimmed = text.trim()
        mc.execute {
            if (trimmed.startsWith("/")) {
                conn.sendCommand(trimmed.substring(1))
            } else {
                conn.sendChat(trimmed)
            }
        }
    }

    override fun readClipboard(): String? = Minecraft.getInstance().keyboardHandler.clipboard

    override fun writeClipboard(text: String) {
        Minecraft.getInstance().keyboardHandler.clipboard = text
    }

    override fun openScreen(screen: Screen?) {
        val mc = Minecraft.getInstance()
        mc.execute { mc.gui.setScreen(screen) }
    }

    override fun extractSkyblockSnapshot(): SkyblockStateSnapshot =
        FabricSkyblockStateParser.extractSnapshot(Minecraft.getInstance())

    override fun createHudContext(graphics: GuiGraphicsExtractor, theme: UiThemeTokens): HudRenderContext2D =
        FabricHudRenderContext2D(graphics, Minecraft.getInstance().font, theme)
}
