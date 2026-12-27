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
import dev.skyblock.platform.sdk.SkyblockMayorSnapshot
import dev.skyblock.platform.sdk.SkyblockPetSnapshot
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
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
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
    private val cachedEquipment = AtomicReference<List<SkyblockItem?>>(emptyList())
    private val cachedActivePet = AtomicReference<SkyblockPetSnapshot?>(null)
    private val cachedCombatWisdom = AtomicReference<Double?>(null)
    private val cachedActiveMayor = AtomicReference<SkyblockMayorSnapshot?>(null)
    private val lastServerAddress = AtomicReference("")

    const val MAX_NEARBY_ENTITIES: Int = 512
    private val EQUIPMENT_SLOT_INDICES: List<Int> = listOf(10, 19, 28, 37)
    private val floorRegex = Regex("The Catacombs \\(([EMF]\\d?|E)\\)")
    private val petLineRegex = Regex("""\[Lvl\s+(\d+)]\s*(.+)""")
    private val petXpPercentRegex = Regex("""(\d+(?:\.\d+)?)%""")
    private val combatWisdomRegex = Regex("""Combat Wisdom:\s*[☯+]?(\d+(?:,\d+)*(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val mayorLineRegex = Regex("""^(\s*)Mayor:\s*(.+?)\s*$""")
    private val autopetChatRegex = Regex("""Autopet equipped your \[Lvl\s+(\d+)]\s*(.+?)(?:!|\s+VIEW RULE)""")
    private val summonPetChatRegex = Regex("""You summoned your (.+?)!""")
    private val despawnPetChatRegex = Regex("""You despawned your (.+?)!""")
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

    fun clearSessionCaches() {
        cachedEquipment.set(emptyList())
        cachedActivePet.set(null)
        cachedCombatWisdom.set(null)
        cachedActiveMayor.set(null)
        lastServerAddress.set("")
    }

    fun <T> selectNearestEntities(
        entities: Iterable<T>,
        originX: Double,
        originY: Double,
        originZ: Double,
        limit: Int = MAX_NEARBY_ENTITIES,
        posX: (T) -> Double,
        posY: (T) -> Double,
        posZ: (T) -> Double,
    ): List<T> {
        val all = if (entities is List<T>) entities else entities.toList()
        if (all.size <= limit) return all
        return all.sortedBy { e ->
            val dx = posX(e) - originX
            val dy = posY(e) - originY
            val dz = posZ(e) - originZ
            dx * dx + dy * dy + dz * dz
        }.take(limit)
    }

    fun rarityFromFormatCode(code: Char): SkyblockRarity = when (code.lowercaseChar()) {
        'f' -> SkyblockRarity.COMMON
        'a' -> SkyblockRarity.UNCOMMON
        '9' -> SkyblockRarity.RARE
        '5' -> SkyblockRarity.EPIC
        '6' -> SkyblockRarity.LEGENDARY
        'd' -> SkyblockRarity.MYTHIC
        'b' -> SkyblockRarity.DIVINE
        'c' -> SkyblockRarity.SPECIAL
        else -> SkyblockRarity.UNKNOWN
    }

    fun parseEquipmentFromContainer(container: ContainerSnapshot): List<SkyblockItem?>? {
        if (!container.title.equals("Your Equipment and Stats", ignoreCase = true)) return null
        val byIndex = HashMap<Int, SkyblockItem?>(container.slots.size)
        for (slot in container.slots) {
            byIndex[slot.index] = slot.item
        }
        return EQUIPMENT_SLOT_INDICES.map { idx ->
            val item = byIndex[idx]
            when {
                item == null -> null
                item.skyblockId == null && item.minecraftId.endsWith("_stained_glass_pane") -> null
                item.displayName.startsWith("Empty ", ignoreCase = true) -> null
                else -> item
            }
        }
    }

    fun parseActivePetFromTablist(formattedEntries: List<String>): SkyblockPetSnapshot? {
        for (i in formattedEntries.indices) {
            val formatted = formattedEntries[i]
            val plain = stripFormatting(formatted).trim()
            val match = petLineRegex.find(plain) ?: continue
            val level = match.groupValues[1].toIntOrNull() ?: 1
            val rawName = match.groupValues[2].trim()
            if (rawName.isEmpty()) continue
            val rarity = extractPetRarityFromFormatted(formatted)
            var xpProgress: Double? = null
            if (i + 1 < formattedEntries.size) {
                val nextPlain = stripFormatting(formattedEntries[i + 1]).trim()
                if (nextPlain.contains("MAX LEVEL", ignoreCase = true)) {
                    xpProgress = 1.0
                } else {
                    val pct = petXpPercentRegex.find(nextPlain)?.groupValues?.get(1)?.toDoubleOrNull()
                    if (pct != null) {
                        xpProgress = (pct / 100.0).coerceIn(0.0, 1.0)
                    }
                }
            }
            return SkyblockPetSnapshot(name = rawName, level = level, rarity = rarity, xpProgress = xpProgress)
        }
        return null
    }

    fun parseActivePetFromContainer(container: ContainerSnapshot): SkyblockPetSnapshot? {
        if (!container.title.startsWith("Pets", ignoreCase = true)) return null
        for (slot in container.slots) {
            val item = slot.item ?: continue
            if (item.loreLines.none { it.contains("Click to despawn!", ignoreCase = true) }) continue
            val match = petLineRegex.find(stripFormatting(item.displayName).trim()) ?: continue
            val level = match.groupValues[1].toIntOrNull() ?: 1
            val name = match.groupValues[2].trim()
            val rarity = extractPetRarityFromFormatted(item.formattedName).takeIf { it != SkyblockRarity.UNKNOWN }
                ?: item.rarity
            return SkyblockPetSnapshot(name = name, level = level, rarity = rarity)
        }
        return null
    }

    fun observePetChatComponent(component: Component) {
        val rawPlain = component.string
        if (!rawPlain.contains("Autopet equipped") &&
            !rawPlain.contains("You summoned your") &&
            !rawPlain.contains("You despawned your")
        ) {
            return
        }
        val formatted = toLegacyFormattedString(component)
        val plain = stripFormatting(rawPlain).trim()
        autopetChatRegex.find(plain)?.let { m ->
            val level = m.groupValues[1].toIntOrNull() ?: 1
            val name = m.groupValues[2].trim()
            val rarity = extractPetRarityFromFormatted(formatted)
            cachedActivePet.set(SkyblockPetSnapshot(name = name, level = level, rarity = rarity))
            return
        }
        if (despawnPetChatRegex.containsMatchIn(plain)) {
            cachedActivePet.set(null)
            return
        }
        summonPetChatRegex.find(plain)?.let { m ->
            val name = m.groupValues[1].trim()
            val prev = cachedActivePet.get()
            val level = if (prev != null && prev.name.equals(name, ignoreCase = true)) prev.level else 1
            val rarity = extractColorBeforeSubstring(formatted, name)
            cachedActivePet.set(SkyblockPetSnapshot(name = name, level = level, rarity = rarity))
        }
    }

    private fun extractPetRarityFromFormatted(formatted: String): SkyblockRarity {
        val bracketEnd = formatted.indexOf(']')
        if (bracketEnd < 0) return SkyblockRarity.UNKNOWN
        var i = bracketEnd + 1
        while (i + 1 < formatted.length) {
            if (formatted[i] == '§') {
                val r = rarityFromFormatCode(formatted[i + 1])
                if (r != SkyblockRarity.UNKNOWN) return r
                i += 2
                continue
            }
            if (!formatted[i].isWhitespace()) break
            i++
        }
        return SkyblockRarity.UNKNOWN
    }

    private fun extractColorBeforeSubstring(formatted: String, target: String): SkyblockRarity {
        val idx = formatted.indexOf(target)
        if (idx < 2) return SkyblockRarity.UNKNOWN
        var i = idx - 2
        while (i >= 0) {
            if (formatted[i] == '§' && i + 1 < formatted.length) {
                val r = rarityFromFormatCode(formatted[i + 1])
                if (r != SkyblockRarity.UNKNOWN) return r
            }
            i--
        }
        return SkyblockRarity.UNKNOWN
    }

    fun parseCombatWisdomFromLines(lines: List<String>): Double? {
        for (line in lines) {
            val match = combatWisdomRegex.find(line) ?: continue
            val value = match.groupValues[1].replace(",", "").toDoubleOrNull()
            if (value != null) return value
        }
        return null
    }

    fun parseCombatWisdomFromContainer(container: ContainerSnapshot): Double? {
        if (!container.title.equals("Your Equipment and Stats", ignoreCase = true) &&
            !container.title.equals("Your SkyBlock Profile", ignoreCase = true)
        ) {
            return null
        }
        for (slot in container.slots) {
            val item = slot.item ?: continue
            parseCombatWisdomFromLines(item.loreLines)?.let { return it }
        }
        return null
    }

    fun parseActiveMayorFromTablist(untrimmedPlainLines: List<String>): SkyblockMayorSnapshot? {
        for (i in untrimmedPlainLines.indices) {
            val match = mayorLineRegex.find(untrimmedPlainLines[i]) ?: continue
            val mayorIndent = match.groupValues[1].length
            val name = match.groupValues[2].trim()
            if (name.isEmpty()) continue
            val perks = mutableListOf<String>()
            var j = i + 1
            while (j < untrimmedPlainLines.size && perks.size < 5) {
                val rawLine = untrimmedPlainLines[j]
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.contains(':')) break
                val lineIndent = rawLine.length - rawLine.trimStart().length
                if (lineIndent <= mayorIndent) break
                perks.add(trimmed)
                j++
            }
            return SkyblockMayorSnapshot(name = name, perks = perks)
        }
        return null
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
        val currentServerIp = mc.currentServer?.ip ?: ""
        if (level == null || player == null) {
            clearSessionCaches()
        } else if (currentServerIp.isNotEmpty() && lastServerAddress.getAndSet(currentServerIp).let { it.isNotEmpty() && it != currentServerIp }) {
            cachedEquipment.set(emptyList())
            cachedActivePet.set(null)
            cachedCombatWisdom.set(null)
            cachedActiveMayor.set(null)
        }

        val scoreboard = extractScoreboard(mc)
        val tablistExtracted = extractTablistWithRaw(mc)
        val tablist = tablistExtracted.snapshot
        val openContainer = (mc.gui.screen() as? AbstractContainerScreen<*>)?.let { screen ->
            parseContainer(screen.title.string, screen.menu)
        }
        if (openContainer != null) {
            parseEquipmentFromContainer(openContainer)?.let { cachedEquipment.set(it) }
            parseActivePetFromContainer(openContainer)?.let { cachedActivePet.set(it) }
            parseCombatWisdomFromContainer(openContainer)?.let { cachedCombatWisdom.set(it) }
        }
        val tabPet = parseActivePetFromTablist(tablistExtracted.formattedLines)
        if (tabPet != null) {
            cachedActivePet.set(tabPet)
        }
        val tabWisdom = parseCombatWisdomFromLines(tablistExtracted.untrimmedPlainLines)
        if (tabWisdom != null) {
            cachedCombatWisdom.set(tabWisdom)
        }
        val tabMayor = parseActiveMayorFromTablist(tablistExtracted.untrimmedPlainLines)
        if (tabMayor != null) {
            cachedActiveMayor.set(tabMayor)
        }

        val inventory = if (player != null) {
            (0 until player.inventory.containerSize).map { idx ->
                ContainerSlot(idx, parseItemOrNull(player.inventory.getItem(idx)))
            }
        } else {
            emptyList()
        }

        val world = if (level != null && player != null) {
            val nearest = selectNearestEntities(
                entities = level.entitiesForRendering(),
                originX = player.x,
                originY = player.y,
                originZ = player.z,
                limit = MAX_NEARBY_ENTITIES,
                posX = { it.x },
                posY = { it.y },
                posZ = { it.z },
            )
            val entities = nearest.map { parseEntity(it) }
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
                serverAddress = currentServerIp,
                equipment = cachedEquipment.get(),
                activePet = tabPet ?: cachedActivePet.get(),
                combatWisdom = tabWisdom ?: cachedCombatWisdom.get(),
                activeMayor = tabMayor ?: cachedActiveMayor.get(),
                walkingSpeed = player.abilities.walkingSpeed,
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

    fun hasLineOfSight(mc: Minecraft, from: Vec3d, to: Vec3d): Boolean {
        val level = mc.level ?: return true
        val player = mc.player ?: return true
        val clip = level.clip(
            ClipContext(
                Vec3(from.x, from.y, from.z),
                Vec3(to.x, to.y, to.z),
                ClipContext.Block.VISUAL,
                ClipContext.Fluid.NONE,
                player,
            )
        )
        return clip.type == HitResult.Type.MISS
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

    private data class ExtractedTablist(
        val snapshot: TablistSnapshot,
        val formattedLines: List<String>,
        val untrimmedPlainLines: List<String>,
    )

    private fun extractTablistWithRaw(mc: Minecraft): ExtractedTablist {
        val conn = mc.connection ?: return ExtractedTablist(TablistSnapshot(), emptyList(), emptyList())
        val entries = mutableListOf<String>()
        val formattedLines = mutableListOf<String>()
        val untrimmedPlainLines = mutableListOf<String>()
        for (info in conn.onlinePlayers) {
            val comp = info.tabListDisplayName
            val rawString = comp?.string ?: info.profile.name
            val plainUntrimmed = stripFormatting(rawString)
            val trimmed = plainUntrimmed.trim()
            if (trimmed.isNotEmpty()) {
                entries.add(trimmed)
                untrimmedPlainLines.add(plainUntrimmed)
                formattedLines.add(if (comp != null) toLegacyFormattedString(comp) else rawString)
            }
        }
        val tabOverlay = mc.gui.hud.tabList as? PlayerTabOverlayAccessor
        val header = tabOverlay?.`skyblockPlatform$getHeader`()?.let { stripFormatting(it.string) } ?: ""
        val footer = tabOverlay?.`skyblockPlatform$getFooter`()?.let { stripFormatting(it.string) } ?: ""
        return ExtractedTablist(
            snapshot = TablistSnapshot(header = header, footer = footer, entries = entries),
            formattedLines = formattedLines,
            untrimmedPlainLines = untrimmedPlainLines,
        )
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
