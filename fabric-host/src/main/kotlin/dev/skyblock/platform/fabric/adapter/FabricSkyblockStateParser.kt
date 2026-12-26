package dev.skyblock.platform.fabric.adapter

import dev.skyblock.platform.fabric.SkyblockPlatformMod
import dev.skyblock.platform.fabric.mixin.BossHealthOverlayAccessor
import dev.skyblock.platform.fabric.mixin.PlayerTabOverlayAccessor
import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.BlockStateSnapshot
import dev.skyblock.platform.sdk.BossBarSnapshot
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.HypixelLocation
import dev.skyblock.platform.sdk.MapDataSnapshot
import dev.skyblock.platform.sdk.MapDecorationSnapshot
import dev.skyblock.platform.sdk.PartyInfo
import dev.skyblock.platform.sdk.PartyMember
import dev.skyblock.platform.sdk.PartyRole
import dev.skyblock.platform.sdk.PlayerSnapshot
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
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.ByteTag
import net.minecraft.nbt.DoubleTag
import net.minecraft.nbt.FloatTag
import net.minecraft.nbt.IntTag
import net.minecraft.nbt.LongTag
import net.minecraft.nbt.ShortTag
import net.minecraft.nbt.StringTag
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.world.entity.AgeableMob
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Enderman
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerTeam
import java.util.Optional
import java.util.concurrent.atomic.AtomicReference

/**
 * Thin built-in SkyBlock data parser bridging Hypixel Mod API, Minecraft 26.3 DataComponents,
 * Scoreboard, Tablist, open containers, inventory, player state, and nearby entities into stable SDK snapshots.
 */
object FabricSkyblockStateParser {

    private val latestLocation = AtomicReference(HypixelLocation())
    private val latestParty = AtomicReference(PartyInfo())
    private val latestActionBar = AtomicReference("")
    private val floorRegex = Regex("The Catacombs \\(([EMF]\\d?|E)\\)")
    private val colorToCode: Map<Int, Char> = mapOf(
        0x000000 to '0',
        0x0000AA to '1',
        0x00AA00 to '2',
        0x00AAAA to '3',
        0xAA0000 to '4',
        0xAA00AA to '5',
        0xFFAA00 to '6',
        0xAAAAAA to '7',
        0x555555 to '8',
        0x5555FF to '9',
        0x55FF55 to 'a',
        0x55FFFF to 'b',
        0xFF5555 to 'c',
        0xFF55FF to 'd',
        0xFFFF55 to 'e',
        0xFFFFFF to 'f',
    )

    fun updateActionBar(text: String) {
        latestActionBar.set(text)
    }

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
            val entities = level.entitiesForRendering().take(512).map { parseEntity(it) }
            WorldSnapshot(
                playerPosition = Vec3d(player.x, player.y, player.z),
                playerYaw = player.yRot,
                playerPitch = player.xRot,
                nearbyEntities = entities,
                sampledBlocks = emptyMap(),
                worldTime = level.gameTime,
            )
        } else {
            WorldSnapshot()
        }

        val playerSnap = if (player != null) {
            val armor = listOf(
                EquipmentSlot.FEET,
                EquipmentSlot.LEGS,
                EquipmentSlot.CHEST,
                EquipmentSlot.HEAD,
            ).map { slot -> parseItemOrNull(player.getItemBySlot(slot)) }
            val look = player.lookAngle
            val eye = player.eyePosition
            val vel = player.deltaMovement
            val ping = mc.connection?.getPlayerInfo(player.uuid)?.latency ?: 0
            PlayerSnapshot(
                username = player.gameProfile.name,
                uuid = player.stringUUID,
                health = player.health,
                maxHealth = player.maxHealth,
                absorption = player.absorptionAmount,
                heldItem = parseItemOrNull(player.mainHandItem),
                selectedHotbarSlot = player.inventory.selectedSlot,
                armor = armor,
                isSneaking = player.isShiftKeyDown,
                isSprinting = player.isSprinting,
                isOnGround = player.onGround(),
                velocity = Vec3d(vel.x, vel.y, vel.z),
                eyePosition = Vec3d(eye.x, eye.y, eye.z),
                lookDirection = Vec3d(look.x, look.y, look.z),
                fps = mc.fps,
                pingMs = ping,
                actionBarText = latestActionBar.get(),
                isInWater = player.isInWater,
                serverAddress = mc.currentServer?.ip ?: "",
            )
        } else {
            PlayerSnapshot()
        }

        val baseLoc = latestLocation.get()
        val floorParsed = parseDungeonFloor(scoreboard.lines)
        val enrichedLoc = if (floorParsed != null) {
            baseLoc.copy(
                dungeonFloor = floorParsed.first,
                dungeonFloorNumber = floorParsed.second,
                isMasterMode = floorParsed.third,
            )
        } else {
            baseLoc
        }

        return SkyblockStateSnapshot(
            location = enrichedLoc,
            party = latestParty.get(),
            scoreboard = scoreboard,
            tablist = tablist,
            bossBars = extractBossBars(mc),
            openContainer = openContainer,
            inventory = inventory,
            world = world,
            player = playerSnap,
        )
    }

    fun resolveEntityDisplayName(
        isPlayer: Boolean,
        playerName: String?,
        customName: String?,
        typeDescription: String,
    ): String = when {
        isPlayer && !playerName.isNullOrEmpty() -> playerName
        !customName.isNullOrEmpty() -> customName
        else -> typeDescription
    }

    fun parseEntity(e: Entity): EntitySnapshot {
        // Suppress EntityMixin hooks while reading vanilla entity flags (e.g. isInvisible)
        // so parseEntity never re-enters EntityMixin and always sees underlying vanilla state.
        return SkyblockPlatformMod.mixinBridge.entityRenderGate.withSuppressed {
            val living = e as? LivingEntity
            val bb = e.boundingBox
            val customNameComponent = e.customName
            val customNameStr = customNameComponent?.string
            val formattedCustomNameStr = customNameComponent?.let { toLegacyFormattedString(it) }
            val playerName = (e as? Player)?.gameProfile?.name
            val displayNameStr = resolveEntityDisplayName(
                isPlayer = e is Player,
                playerName = playerName,
                customName = customNameStr,
                typeDescription = if (e is Player && !playerName.isNullOrEmpty()) playerName
                else if (!customNameStr.isNullOrEmpty()) customNameStr
                else e.type.description.string,
            )
            val vel = e.deltaMovement
            val isBaby = (e as? AgeableMob)?.isBaby == true || (e as? Zombie)?.isBaby == true
            val isSleeping = living?.isSleeping == true
            val itemFrame = e as? ItemFrame
            val wither = e as? WitherBoss
            val headItem = living?.let { parseItemOrNull(it.getItemBySlot(EquipmentSlot.HEAD)) }
            val droppedItem = (e as? ItemEntity)?.let { parseItemOrNull(it.item) }
            val carriedBlockId = (e as? Enderman)?.carriedBlock?.let {
                BuiltInRegistries.BLOCK.getKey(it.block).toString()
            }
            val hurtTime = living?.hurtTime ?: 0
            val isGlowing = e.isCurrentlyGlowing
            EntitySnapshot(
                entityId = e.id,
                uuid = e.stringUUID,
                entityType = BuiltInRegistries.ENTITY_TYPE.getKey(e.type).toString(),
                customName = customNameStr,
                position = Vec3d(e.x, e.y, e.z),
                health = living?.health ?: 0f,
                maxHealth = living?.maxHealth ?: 0f,
                isPlayer = e is Player,
                displayName = displayNameStr,
                boundingBoxMin = Vec3d(bb.minX, bb.minY, bb.minZ),
                boundingBoxMax = Vec3d(bb.maxX, bb.maxY, bb.maxZ),
                isInvisible = e.isInvisible,
                isAlive = e.isAlive,
                heldItem = living?.let { parseItemOrNull(it.mainHandItem) },
                yaw = e.yRot,
                pitch = e.xRot,
                velocity = Vec3d(vel.x, vel.y, vel.z),
                isBaby = isBaby,
                isSleeping = isSleeping,
                uuidVersion = e.uuid.version(),
                headItem = headItem,
                itemFrameItem = itemFrame?.let { parseItemOrNull(it.item) },
                itemFrameRotation = itemFrame?.rotation ?: 0,
                itemFrameFacing = itemFrame?.direction?.serializedName,
                witherInvulnerableTicks = wither?.invulnerableTicks ?: 0,
                gameProfileName = playerName,
                bbHeight = e.bbHeight,
                formattedCustomName = formattedCustomNameStr,
                droppedItem = droppedItem,
                carriedBlockId = carriedBlockId,
                hurtTime = hurtTime,
                isGlowing = isGlowing,
            )
        }
    }

    fun lookupLiveBlock(mc: Minecraft, pos: BlockPos3i): String? {
        val level = mc.level ?: return null
        val state = level.getBlockState(BlockPos(pos.x, pos.y, pos.z))
        return BuiltInRegistries.BLOCK.getKey(state.block).toString()
    }

    fun isChunkLoaded(mc: Minecraft, blockX: Int, blockZ: Int): Boolean {
        val level = mc.level ?: return false
        return level.chunkSource.hasChunk(blockX shr 4, blockZ shr 4)
    }

    fun lookupLiveBlockState(mc: Minecraft, pos: BlockPos3i): BlockStateSnapshot? {
        val level = mc.level ?: return null
        val state = level.getBlockState(BlockPos(pos.x, pos.y, pos.z))
        val blockId = BuiltInRegistries.BLOCK.getKey(state.block).toString()
        val props = linkedMapOf<String, String>()
        for (prop in state.properties) {
            @Suppress("UNCHECKED_CAST")
            val typed = prop as net.minecraft.world.level.block.state.properties.Property<Comparable<Any>>
            val value = state.getValue(typed)
            props[prop.name] = typed.getName(value)
        }
        return BlockStateSnapshot(
            blockId = blockId,
            isAir = state.isAir,
            isSolid = state.isSolidRender,
            isFluid = !state.fluidState.isEmpty,
            properties = props,
        )
    }

    fun highestNonAirY(
        mc: Minecraft,
        x: Int,
        z: Int,
        maxY: Int,
        minY: Int,
        ignoreBlockIds: Set<String>,
    ): Int {
        val level = mc.level ?: return minY
        if (!level.chunkSource.hasChunk(x shr 4, z shr 4)) return minY
        val mp = BlockPos.MutableBlockPos()
        for (y in maxY downTo minY) {
            mp.set(x, y, z)
            val state = level.getBlockState(mp)
            if (state.isAir) continue
            if (ignoreBlockIds.isNotEmpty()) {
                val id = BuiltInRegistries.BLOCK.getKey(state.block).toString()
                if (id in ignoreBlockIds) continue
            }
            return y
        }
        return minY
    }

    fun columnBlockIds(mc: Minecraft, x: Int, z: Int, minY: Int, maxY: Int): List<String> {
        val level = mc.level ?: return emptyList()
        if (maxY < minY || !level.chunkSource.hasChunk(x shr 4, z shr 4)) return emptyList()
        val out = ArrayList<String>(maxY - minY + 1)
        val mp = BlockPos.MutableBlockPos()
        for (y in minY..maxY) {
            mp.set(x, y, z)
            val state = level.getBlockState(mp)
            out.add(BuiltInRegistries.BLOCK.getKey(state.block).toString())
        }
        return out
    }

    fun skullOwnerUuidAt(mc: Minecraft, pos: BlockPos3i): String? {
        val level = mc.level ?: return null
        val be = level.getBlockEntity(BlockPos(pos.x, pos.y, pos.z)) as? SkullBlockEntity ?: return null
        return be.ownerProfile?.partialProfile()?.id()?.toString()
    }

    fun snapshotMapData(mapId: Int, saved: MapItemSavedData): MapDataSnapshot {
        val decos = saved.decorations.mapIndexed { idx, d ->
            val typeId = d.type().unwrapKey().map { it.identifier().toString() }.orElse("")
            val key = d.name().map { it.string }.orElse("deco-$idx")
            MapDecorationSnapshot(
                key = key,
                typeId = typeId,
                x = d.x(),
                y = d.y(),
                rotation = d.rot(),
            )
        }
        return MapDataSnapshot(
            mapId = mapId,
            colors = saved.colors.copyOf(),
            decorations = decos,
        )
    }

    fun mapData(mc: Minecraft, mapId: Int): MapDataSnapshot? {
        val level = mc.level ?: return null
        val saved = level.getMapData(MapId(mapId)) ?: return null
        return snapshotMapData(mapId, saved)
    }

    fun hotbarMapData(mc: Minecraft, slotIndex: Int): MapDataSnapshot? {
        val player = mc.player ?: return null
        if (slotIndex !in 0..8) return null
        val stack = player.inventory.getItem(slotIndex)
        if (stack.isEmpty) return null
        val id = stack.get(DataComponents.MAP_ID)?.id() ?: return null
        return mapData(mc, id)
    }

    fun entitiesInBox(mc: Minecraft, min: Vec3d, max: Vec3d): List<EntitySnapshot> {
        val level = mc.level ?: return emptyList()
        val box = AABB(min.x, min.y, min.z, max.x, max.y, max.z)
        return level.getEntities(null, box) { true }.map { parseEntity(it) }
    }

    fun raycastLiveBlock(mc: Minecraft, maxDistance: Double, includeFluids: Boolean): BlockPos3i? {
        val player = mc.player ?: return null
        val hit = player.pick(maxDistance, 0f, includeFluids)
        if (hit.type != HitResult.Type.BLOCK || hit !is BlockHitResult) return null
        val bp = hit.blockPos
        return BlockPos3i(bp.x, bp.y, bp.z)
    }

    fun parseDungeonFloor(scoreboardLines: List<String>): Triple<String, Int, Boolean>? {
        for (raw in scoreboardLines) {
            val clean = stripFormatting(raw)
            if (clean.contains("Queue")) continue
            val m = floorRegex.find(clean) ?: continue
            val code = m.groupValues[1]
            val isMaster = code.startsWith("M", ignoreCase = true)
            val num = if (code.equals("E", ignoreCase = true)) 0 else code.lastOrNull()?.digitToIntOrNull() ?: 0
            return Triple(code, num, isMaster)
        }
        return null
    }

    @JvmOverloads
    fun parseContainer(
        title: String,
        menu: AbstractContainerMenu,
        hoveredSlotIndex: Int? = null,
        leftPos: Int = 0,
        topPos: Int = 0,
        imageWidth: Int = 176,
        imageHeight: Int = 166,
    ): ContainerSnapshot {
        val slots = menu.slots.map { s ->
            ContainerSlot(index = s.index, item = parseItemOrNull(s.item))
        }
        return ContainerSnapshot(
            title = title,
            containerType = menu::class.java.simpleName,
            slots = slots,
            hoveredSlotIndex = hoveredSlotIndex,
            leftPos = leftPos,
            topPos = topPos,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
        )
    }

    fun parseItemOrNull(stack: ItemStack?): SkyblockItem? =
        if (stack == null || stack.isEmpty) null else parseItem(stack)

    fun parseItem(stack: ItemStack): SkyblockItem {
        val mcId = BuiltInRegistries.ITEM.getKey(stack.item).toString()
        val hoverName = stack.hoverName
        val displayName = hoverName.string
        val formattedName = toLegacyFormattedString(hoverName)
        val loreComponents = stack.get(DataComponents.LORE)?.lines().orEmpty()
        val loreLines = loreComponents.map { it.string }
        val formattedLoreLines = loreComponents.map { toLegacyFormattedString(it) }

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
                when (val tag = extra.get(k)) {
                    is StringTag -> if (tag.value().isNotEmpty()) flatCustomData[k] = tag.value()
                    is IntTag -> flatCustomData[k] = tag.intValue().toString()
                    is ByteTag -> flatCustomData[k] = tag.byteValue().toString()
                    is ShortTag -> flatCustomData[k] = tag.shortValue().toString()
                    is LongTag -> flatCustomData[k] = tag.longValue().toString()
                    is FloatTag -> flatCustomData[k] = tag.floatValue().toString()
                    is DoubleTag -> flatCustomData[k] = tag.doubleValue().toString()
                    else -> Unit
                }
            }
            extra.getList("ability_scroll").ifPresent { list ->
                val scrolls = mutableListOf<String>()
                for (i in 0 until list.size) {
                    list.getString(i).ifPresent { if (it.isNotEmpty()) scrolls.add(it) }
                }
                if (scrolls.isNotEmpty()) flatCustomData["ability_scroll"] = scrolls.joinToString(",")
            }
        }

        val profile = stack.get(DataComponents.PROFILE)
        val profileOwner = profile?.name()?.orElse(null)
        val skullTexture = profile?.partialProfile()?.properties()?.get("textures")?.firstOrNull()?.value()
        val mapId = stack.get(DataComponents.MAP_ID)?.id()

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
            formattedName = formattedName,
            formattedLoreLines = formattedLoreLines,
            skullOwner = profileOwner,
            skullTexture = skullTexture,
            isGlinting = stack.hasFoil(),
            mapId = mapId,
        )
    }

    fun toLegacyFormattedString(component: Component): String {
        val sb = StringBuilder()
        var lastColor: Char? = null
        var lastBold = false
        var lastItalic = false
        var lastUnderlined = false
        var lastStrikethrough = false
        var lastObfuscated = false

        component.visit({ style, content ->
            if (content.isNotEmpty()) {
                val colorCode = style.color?.value?.let { colorToCode[it] }
                val bold = style.isBold
                val italic = style.isItalic
                val underlined = style.isUnderlined
                val strikethrough = style.isStrikethrough
                val obfuscated = style.isObfuscated

                val resetNeeded =
                    (lastBold && !bold) ||
                        (lastItalic && !italic) ||
                        (lastUnderlined && !underlined) ||
                        (lastStrikethrough && !strikethrough) ||
                        (lastObfuscated && !obfuscated) ||
                        (lastColor != null && colorCode == null)

                if (resetNeeded) {
                    sb.append("§r")
                    lastColor = null
                    lastBold = false
                    lastItalic = false
                    lastUnderlined = false
                    lastStrikethrough = false
                    lastObfuscated = false
                }
                if (colorCode != null && colorCode != lastColor) {
                    sb.append('§').append(colorCode)
                    lastColor = colorCode
                    lastBold = false
                    lastItalic = false
                    lastUnderlined = false
                    lastStrikethrough = false
                    lastObfuscated = false
                }
                if (bold && !lastBold) { sb.append("§l"); lastBold = true }
                if (italic && !lastItalic) { sb.append("§o"); lastItalic = true }
                if (underlined && !lastUnderlined) { sb.append("§n"); lastUnderlined = true }
                if (strikethrough && !lastStrikethrough) { sb.append("§m"); lastStrikethrough = true }
                if (obfuscated && !lastObfuscated) { sb.append("§k"); lastObfuscated = true }
                sb.append(content)
            }
            Optional.empty<Unit>()
        }, Style.EMPTY)
        return sb.toString()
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
        val plainLines = mutableListOf<String>()
        val formattedLines = mutableListOf<String>()
        for (entry in scoreboard.listPlayerScores(objective).sortedByDescending { it.value() }) {
            val team = scoreboard.getPlayersTeam(entry.owner())
            val component = PlayerTeam.formatNameForTeam(team, entry.ownerName())
            val plain = stripFormatting(component.string).trim()
            if (plain.isNotEmpty()) {
                plainLines.add(plain)
                formattedLines.add(toLegacyFormattedString(component).trim())
            }
        }
        return ScoreboardSnapshot(title = title, lines = plainLines, formattedLines = formattedLines)
    }

    private fun extractTablist(mc: Minecraft): TablistSnapshot {
        val conn = mc.connection ?: return TablistSnapshot()
        val entries = conn.onlinePlayers.mapNotNull { info ->
            val raw = info.tabListDisplayName?.string ?: info.profile.name
            stripFormatting(raw).trim().takeIf { it.isNotEmpty() }
        }
        val tabOverlay = mc.gui.hud.tabList as? PlayerTabOverlayAccessor
        val header = tabOverlay?.`skyblockPlatform$getHeader`()?.let { stripFormatting(it.string) } ?: ""
        val footer = tabOverlay?.`skyblockPlatform$getFooter`()?.let { stripFormatting(it.string) } ?: ""
        return TablistSnapshot(header = header, footer = footer, entries = entries)
    }

    private fun extractBossBars(mc: Minecraft): List<BossBarSnapshot> {
        val bossOverlay = mc.gui.hud.bossOverlay as? BossHealthOverlayAccessor ?: return emptyList()
        val events = bossOverlay.`skyblockPlatform$getEvents`()
        if (events.isEmpty()) return emptyList()
        return events.entries.map { (id, event) ->
            BossBarSnapshot(
                id = id.toString(),
                title = stripFormatting(event.name.string),
                progress = event.progress,
            )
        }
    }

    fun stripFormatting(raw: String): String =
        raw.replace(Regex("§[0-9a-fk-orA-FK-OR]"), "")
}
