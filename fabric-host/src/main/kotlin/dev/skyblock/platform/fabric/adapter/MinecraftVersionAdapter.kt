package dev.skyblock.platform.fabric.adapter

import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.SkyblockStateSnapshot
import dev.skyblock.platform.sdk.UiThemeTokens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent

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
    fun displayRichLocalChat(
        text: String,
        hoverText: String? = null,
        runCommand: String? = null,
        copyText: String? = null,
    ) = displayLocalChat(text)
    fun showTitle(title: String, subtitle: String, fadeInTicks: Int, stayTicks: Int, fadeOutTicks: Int) {}
    fun showActionBar(text: String) {}
    fun playSound(soundId: String, volume: Float, pitch: Float) {}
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

    override fun displayRichLocalChat(
        text: String,
        hoverText: String?,
        runCommand: String?,
        copyText: String?,
    ) {
        val mc = Minecraft.getInstance()
        var style = Style.EMPTY
        if (!hoverText.isNullOrEmpty()) {
            style = style.withHoverEvent(HoverEvent.ShowText(Component.literal(hoverText)))
        }
        if (!runCommand.isNullOrEmpty()) {
            val normalized = if (runCommand.startsWith("/")) runCommand else "/$runCommand"
            style = style.withClickEvent(ClickEvent.RunCommand(normalized))
        } else if (!copyText.isNullOrEmpty()) {
            style = style.withClickEvent(ClickEvent.CopyToClipboard(copyText))
        }
        val component = Component.literal(text).withStyle(style)
        mc.execute {
            mc.player?.sendSystemMessage(component)
        }
    }

    override fun showTitle(title: String, subtitle: String, fadeInTicks: Int, stayTicks: Int, fadeOutTicks: Int) {
        val mc = Minecraft.getInstance()
        mc.execute {
            mc.gui.hud.setTimes(fadeInTicks, stayTicks, fadeOutTicks)
            if (title.isNotEmpty()) mc.gui.hud.setTitle(Component.literal(title))
            if (subtitle.isNotEmpty()) mc.gui.hud.setSubtitle(Component.literal(subtitle))
        }
    }

    override fun showActionBar(text: String) {
        val mc = Minecraft.getInstance()
        mc.execute {
            mc.gui.hud.setOverlayMessage(Component.literal(text), false)
        }
    }

    override fun playSound(soundId: String, volume: Float, pitch: Float) {
        val mc = Minecraft.getInstance()
        val id = Identifier.tryParse(soundId) ?: return
        val soundEvent = BuiltInRegistries.SOUND_EVENT.getOptional(id).orElseGet {
            SoundEvent.createVariableRangeEvent(id)
        }
        mc.execute {
            mc.soundManager.play(SimpleSoundInstance.forUI(soundEvent, pitch, volume))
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

    private var cachedHudContext: FabricHudRenderContext2D? = null

    override fun createHudContext(graphics: GuiGraphicsExtractor, theme: UiThemeTokens): HudRenderContext2D {
        val font = Minecraft.getInstance().font
        val existing = cachedHudContext
        return if (existing != null) {
            existing.rebind(graphics, font, theme)
        } else {
            FabricHudRenderContext2D(graphics, font, theme).also { cachedHudContext = it }
        }
    }
}
