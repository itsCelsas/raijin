package dev.skyblock.platform.fabric.adapter

import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.HypixelLocation
import dev.skyblock.platform.sdk.PartyInfo
import dev.skyblock.platform.sdk.PartyMember
import dev.skyblock.platform.sdk.PartyRole
import dev.skyblock.platform.sdk.ScoreboardSnapshot
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockRarity
import dev.skyblock.platform.sdk.SkyblockStateSnapshot
import dev.skyblock.platform.sdk.TablistSnapshot
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.WorldSnapshot
import net.hypixel.modapi.HypixelModAPI
import net.hypixel.modapi.packet.impl.clientbound.ClientboundPartyInfoPacket
import net.hypixel.modapi.packet.impl.clientbound.event.ClientboundLocationPacket
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerTeam
import java.util.concurrent.atomic.AtomicReference

/**
 * Thin built-in SkyBlock data parser bridging Hypixel Mod API, Minecraft 26.3 DataComponents,
 * Scoreboard, Tablist, open containers, inventory, and nearby entities into stable SDK snapshots.
 */
object FabricSkyblockStateParser {

    private val latestLocation = AtomicReference(HypixelLocation())
    private val latestParty = AtomicReference(PartyInfo())

    fun registerHypixelModApiHandlers() {
        try {
            val api = HypixelModAPI.getInstance()
            api.subscribeToEventPacket(ClientboundLocationPacket::class.java)
            api.createHandler(ClientboundLocationPacket::class.java) { packet ->
                latestLocation.set(
                    HypixelLocation(
                        onHypixel = true,
                        serverName = packet.serverName,
                        serverType = packet.serverType.map { it.name }.orElse(""),
                        islandType = packet.mode.orElse(""),
                        mode = packet.mode.orElse(""),
                        map = packet.map.orElse(""),
                        lobbyName = packet.lobbyName.orElse(""),
                    )
                )
            }
            api.createHandler(ClientboundPartyInfoPacket::class.java) { packet ->
                val members = packet.memberMap.entries.map { (uuid, member) ->
                    val role = when (member.role) {
                        ClientboundPartyInfoPacket.PartyRole.LEADER -> PartyRole.LEADER
                        ClientboundPartyInfoPacket.PartyRole.MOD -> PartyRole.MOD
                        else -> PartyRole.MEMBER
                    }
                    PartyMember(uuid = uuid.toString(), username = uuid.toString().take(8), role = role)
                }
                latestParty.set(
                    PartyInfo(
                        inParty = packet.isInParty,
                        leaderUuid = packet.leader.map { it.toString() }.orElse(null),
                        members = members,
                    )
                )
            }
        } catch (_: Throwable) {
            // Hypixel Mod API unavailable outside live Fabric runtime
        }
    }

    fun extractSnapshot(mc: Minecraft): SkyblockStateSnapshot {
        val level = mc.level
        val player = mc.player
        val scoreboard = extractScoreboard(mc)
        val tablist = extractTablist(mc)
        val openContainer = (mc.gui.screen() as? AbstractContainerScreen<*>)?.let { screen ->
            parseContainer(screen.title.string, screen.menu)
        }
        val inventory = if (player != null) {
            (0 until player.inventory.containerSize).map { idx ->
                ContainerSlot(idx, parseItemOrNull(player.inventory.getItem(idx)))
            }
        } else {
            emptyList()
        }

        val world = if (level != null && player != null) {
            val entities = level.entitiesForRendering().take(128).map { e ->
                val living = e as? LivingEntity
                EntitySnapshot(
                    entityId = e.id,
                    uuid = e.stringUUID,
                    entityType = BuiltInRegistries.ENTITY_TYPE.getKey(e.type).toString(),
                    customName = e.customName?.string,
                    position = Vec3d(e.x, e.y, e.z),
                    health = living?.health ?: 0f,
                    maxHealth = living?.maxHealth ?: 0f,
                    isPlayer = e is Player,
                )
            }
            WorldSnapshot(
                playerPosition = Vec3d(player.x, player.y, player.z),
                playerYaw = player.yRot,
                playerPitch = player.xRot,
                nearbyEntities = entities,
                sampledBlocks = emptyMap(),
            )
        } else {
            WorldSnapshot()
        }

        return SkyblockStateSnapshot(
            location = latestLocation.get(),
            party = latestParty.get(),
            scoreboard = scoreboard,
            tablist = tablist,
            bossBars = emptyList(),
            openContainer = openContainer,
            inventory = inventory,
            world = world,
        )
    }

    fun parseContainer(title: String, menu: AbstractContainerMenu): ContainerSnapshot {
        val slots = menu.slots.map { s ->
            ContainerSlot(index = s.index, item = parseItemOrNull(s.item))
        }
        return ContainerSnapshot(
            title = title,
            containerType = menu::class.java.simpleName,
            slots = slots,
        )
    }

    fun parseItemOrNull(stack: ItemStack?): SkyblockItem? =
        if (stack == null || stack.isEmpty) null else parseItem(stack)

    fun parseItem(stack: ItemStack): SkyblockItem {
        val mcId = BuiltInRegistries.ITEM.getKey(stack.item).toString()
        val displayName = stack.hoverName.string
        val loreLines = stack.get(DataComponents.LORE)?.lines()?.map { it.string }.orEmpty()

        val customDataTag = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()
        val extra = if (customDataTag != null && customDataTag.contains("ExtraAttributes")) {
            customDataTag.getCompoundOrEmpty("ExtraAttributes")
        } else {
            customDataTag
        }

        val sbId = extra?.getStringOr("id", "")?.ifBlank { null }
        val uuid = extra?.getStringOr("uuid", "")?.ifBlank { null }
        val reforge = extra?.getStringOr("modifier", "")?.ifBlank { null }
        val stars = extra?.getIntOr("upgrade_level", extra.getIntOr("dungeon_item_level", 0)) ?: 0
        val masterStars = (stars - 5).coerceAtLeast(0)

        val enchants = linkedMapOf<String, Int>()
        val enchTag = extra?.getCompoundOrEmpty("enchantments")
        if (enchTag != null) {
            for (k in enchTag.keySet()) {
                enchants[k] = enchTag.getIntOr(k, 1)
            }
        }

        val flatCustomData = linkedMapOf<String, String>()
        if (extra != null) {
            for (k in extra.keySet()) {
                val s = extra.getStringOr(k, "")
                if (s.isNotEmpty()) flatCustomData[k] = s
            }
        }

        return SkyblockItem(
            minecraftId = mcId,
            displayName = displayName,
            count = stack.count,
            skyblockId = sbId,
            uuid = uuid,
            reforge = reforge,
            enchants = enchants,
            stars = stars.coerceAtMost(5),
            masterStars = masterStars,
            rarity = parseRarityFromLore(loreLines),
            loreLines = loreLines,
            customData = flatCustomData,
        )
    }

    fun parseRarityFromLore(loreLines: List<String>): SkyblockRarity {
        val lastLine = loreLines.lastOrNull()?.uppercase() ?: return SkyblockRarity.UNKNOWN
        return when {
            "VERY SPECIAL" in lastLine -> SkyblockRarity.VERY_SPECIAL
            "SPECIAL" in lastLine -> SkyblockRarity.SPECIAL
            "DIVINE" in lastLine -> SkyblockRarity.DIVINE
            "MYTHIC" in lastLine -> SkyblockRarity.MYTHIC
            "LEGENDARY" in lastLine -> SkyblockRarity.LEGENDARY
            "EPIC" in lastLine -> SkyblockRarity.EPIC
            "RARE" in lastLine -> SkyblockRarity.RARE
            "UNCOMMON" in lastLine -> SkyblockRarity.UNCOMMON
            "COMMON" in lastLine -> SkyblockRarity.COMMON
            else -> SkyblockRarity.UNKNOWN
        }
    }

    private fun extractScoreboard(mc: Minecraft): ScoreboardSnapshot {
        val level = mc.level ?: return ScoreboardSnapshot()
        val scoreboard = level.scoreboard
        val objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return ScoreboardSnapshot()
        val title = stripFormatting(objective.displayName.string)
        val entries = scoreboard.listPlayerScores(objective)
            .sortedByDescending { it.value() }
            .map { entry ->
                val team = scoreboard.getPlayersTeam(entry.owner())
                val formatted = PlayerTeam.formatNameForTeam(team, entry.ownerName()).string
                stripFormatting(formatted).trim()
            }
            .filter { it.isNotEmpty() }
        return ScoreboardSnapshot(title = title, lines = entries)
    }

    private fun extractTablist(mc: Minecraft): TablistSnapshot {
        val conn = mc.connection ?: return TablistSnapshot()
        val entries = conn.onlinePlayers.mapNotNull { info ->
            val raw = info.tabListDisplayName?.string ?: info.profile.name
            stripFormatting(raw).trim().takeIf { it.isNotEmpty() }
        }
        return TablistSnapshot(entries = entries)
    }

    fun stripFormatting(raw: String): String =
        raw.replace(Regex("§[0-9a-fk-orA-FK-OR]"), "")
}
