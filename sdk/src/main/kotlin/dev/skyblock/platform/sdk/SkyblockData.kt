package dev.skyblock.platform.sdk

/**
 * Thin, structured SkyBlock data models produced by the host parser.
 * Modules consume these version-independent types without touching Minecraft internals.
 */
data class HypixelLocation(
    val onHypixel: Boolean = false,
    val serverName: String = "",
    val serverType: String = "",
    val islandType: String = "",
    val mode: String = "",
    val map: String = "",
    val lobbyName: String = "",
    val dungeonFloor: String? = null,
    val dungeonFloorNumber: Int? = null,
    val isMasterMode: Boolean = false,
    val profileId: String? = null,
) {
    val inSkyBlock: Boolean get() = serverType.equals("SKYBLOCK", ignoreCase = true)
    val inDungeon: Boolean get() = mode.equals("dungeon", ignoreCase = true) || islandType.equals("dungeon", ignoreCase = true) || dungeonFloor != null
    val inKuudra: Boolean get() = mode.equals("kuudra", ignoreCase = true) || islandType.equals("kuudra", ignoreCase = true)
}

enum class PartyRole {
    LEADER,
    MOD,
    MEMBER,
}

data class PartyMember(
    val uuid: String,
    val username: String,
    val role: PartyRole,
    val online: Boolean = true,
)

data class PartyInfo(
    val inParty: Boolean = false,
    val leaderUuid: String? = null,
    val members: List<PartyMember> = emptyList(),
)

enum class SkyblockRarity {
    COMMON,
    UNCOMMON,
    RARE,
    EPIC,
    LEGENDARY,
    MYTHIC,
    DIVINE,
    SPECIAL,
    VERY_SPECIAL,
    UNKNOWN,
}

/**
 * Parsed SkyBlock item wrapper extracted from Minecraft DataComponents / ExtraAttributes.
 */
data class SkyblockItem(
    val minecraftId: String,
    val displayName: String,
    val count: Int = 1,
    val skyblockId: String? = null,
    val uuid: String? = null,
    val reforge: String? = null,
    val enchants: Map<String, Int> = emptyMap(),
    val stars: Int = 0,
    val masterStars: Int = 0,
    val rarity: SkyblockRarity = SkyblockRarity.UNKNOWN,
    val loreLines: List<String> = emptyList(),
    val customData: Map<String, String> = emptyMap(),
    val formattedName: String = displayName,
    val formattedLoreLines: List<String> = loreLines,
    val skullOwner: String? = null,
    val skullTexture: String? = null,
    val isGlinting: Boolean = false,
    val mapId: Int? = null,
)

data class ScoreboardSnapshot @JvmOverloads constructor(
    val title: String = "",
    val lines: List<String> = emptyList(),
    val formattedLines: List<String> = lines,
)

data class TablistSnapshot(
    val header: String = "",
    val footer: String = "",
    val entries: List<String> = emptyList(),
)

data class BossBarSnapshot(
    val id: String,
    val title: String,
    val progress: Float,
)

data class ChatMessage(
    val rawText: String,
    val plainText: String,
    val isActionBar: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class ContainerSlot(
    val index: Int,
    val item: SkyblockItem?,
)

data class ContainerSnapshot(
    val title: String,
    val containerType: String,
    val slots: List<ContainerSlot>,
    val hoveredSlotIndex: Int? = null,
    val leftPos: Int = 0,
    val topPos: Int = 0,
    val imageWidth: Int = 176,
    val imageHeight: Int = 166,
)

data class Vec3d(val x: Double, val y: Double, val z: Double)

data class BlockPos3i(val x: Int, val y: Int, val z: Int)

data class BlockStateSnapshot(
    val blockId: String,
    val isAir: Boolean = false,
    val isSolid: Boolean = true,
    val isFluid: Boolean = false,
    val properties: Map<String, String> = emptyMap(),
)

data class MapDecorationSnapshot(
    val key: String,
    val typeId: String,
    val x: Byte,
    val y: Byte,
    val rotation: Byte,
)

data class MapDataSnapshot(
    val mapId: Int,
    val colors: ByteArray,
    val decorations: List<MapDecorationSnapshot> = emptyList(),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MapDataSnapshot) return false
        return mapId == other.mapId && colors.contentEquals(other.colors) && decorations == other.decorations
    }

    override fun hashCode(): Int = 31 * (31 * mapId + colors.contentHashCode()) + decorations.hashCode()
}

data class BlockChangeEvent(
    val pos: BlockPos3i,
    val oldBlockId: String,
    val newBlockId: String,
)

data class EntityDeathEvent(val entity: EntitySnapshot)

data class PlayerTeleportEvent(val position: Vec3d, val yaw: Float, val pitch: Float)

data class EntityMoveEvent(val entityId: Int, val position: Vec3d, val delta: Vec3d)

data class EntityCustomNameUpdateEvent @JvmOverloads constructor(
    val entityId: Int,
    val entityType: String,
    val position: Vec3d,
    val customName: String?,
    val formattedCustomName: String? = customName,
)

data class EntityEquipmentUpdateEvent(
    val entityId: Int,
    val entityType: String,
    val position: Vec3d,
    val slot: String,
    val item: SkyblockItem?,
)

data class EntityLeaveWorldEvent(
    val entityId: Int,
    val entityType: String,
    val position: Vec3d,
)

data class SkyblockPetSnapshot(
    val name: String,
    val level: Int = 1,
    val rarity: SkyblockRarity = SkyblockRarity.UNKNOWN,
    val xpProgress: Double? = null,
)

data class SkyblockMayorSnapshot(
    val name: String,
    val perks: List<String> = emptyList(),
)

data class EntitySnapshot(
    val entityId: Int,
    val uuid: String,
    val entityType: String,
    val customName: String?,
    val position: Vec3d,
    val health: Float,
    val maxHealth: Float,
    val isPlayer: Boolean = false,
    val displayName: String = customName ?: entityType,
    val boundingBoxMin: Vec3d? = null,
    val boundingBoxMax: Vec3d? = null,
    val isInvisible: Boolean = false,
    val isAlive: Boolean = true,
    val heldItem: SkyblockItem? = null,
    val yaw: Float = 0f,
    val pitch: Float = 0f,
    val velocity: Vec3d = Vec3d(0.0, 0.0, 0.0),
    val isBaby: Boolean = false,
    val isSleeping: Boolean = false,
    val uuidVersion: Int = 0,
    val headItem: SkyblockItem? = null,
    val itemFrameItem: SkyblockItem? = null,
    val itemFrameRotation: Int = 0,
    val itemFrameFacing: String? = null,
    val witherInvulnerableTicks: Int = 0,
    val gameProfileName: String? = null,
    val bbHeight: Float = 1.8f,
    val formattedCustomName: String? = customName,
    val droppedItem: SkyblockItem? = null,
    val carriedBlockId: String? = null,
    val hurtTime: Int = 0,
    val isGlowing: Boolean = false,
)

data class PlayerSnapshot(
    val username: String = "",
    val uuid: String = "",
    val health: Float = 20f,
    val maxHealth: Float = 20f,
    val absorption: Float = 0f,
    val heldItem: SkyblockItem? = null,
    val selectedHotbarSlot: Int = 0,
    val armor: List<SkyblockItem?> = emptyList(),
    val isSneaking: Boolean = false,
    val isSprinting: Boolean = false,
    val isOnGround: Boolean = true,
    val velocity: Vec3d = Vec3d(0.0, 0.0, 0.0),
    val eyePosition: Vec3d = Vec3d(0.0, 0.0, 0.0),
    val lookDirection: Vec3d = Vec3d(0.0, 0.0, 1.0),
    val fps: Int = 0,
    val pingMs: Int = 0,
    val serverTps: Float = 20f,
    val actionBarText: String = "",
    val isInWater: Boolean = false,
    val serverAddress: String = "",
    val equipment: List<SkyblockItem?> = emptyList(),
    val activePet: SkyblockPetSnapshot? = null,
    val combatWisdom: Double? = null,
    val activeMayor: SkyblockMayorSnapshot? = null,
    val walkingSpeed: Float = 0.1f,
)

data class WorldSnapshot(
    val playerPosition: Vec3d = Vec3d(0.0, 0.0, 0.0),
    val playerYaw: Float = 0f,
    val playerPitch: Float = 0f,
    val nearbyEntities: List<EntitySnapshot> = emptyList(),
    val sampledBlocks: Map<BlockPos3i, String> = emptyMap(),
    val serverTickCount: Long = 0L,
    val worldTime: Long = 0L,
    val spawnPosition: BlockPos3i? = null,
)

data class SkyblockStateSnapshot(
    val location: HypixelLocation = HypixelLocation(),
    val party: PartyInfo = PartyInfo(),
    val scoreboard: ScoreboardSnapshot = ScoreboardSnapshot(),
    val tablist: TablistSnapshot = TablistSnapshot(),
    val bossBars: List<BossBarSnapshot> = emptyList(),
    val openContainer: ContainerSnapshot? = null,
    val inventory: List<ContainerSlot> = emptyList(),
    val world: WorldSnapshot = WorldSnapshot(),
    val player: PlayerSnapshot = PlayerSnapshot(),
)

/**
 * Read-only access to the thin built-in SkyBlock data parser.
 */
interface SkyblockDataProvider {
    fun snapshot(): SkyblockStateSnapshot
    fun blockAt(pos: BlockPos3i): String?
    fun raycastBlock(maxDistance: Double, includeFluids: Boolean = false): BlockPos3i? = null
    fun isChunkLoaded(blockX: Int, blockZ: Int): Boolean = true
    fun blockStateAt(pos: BlockPos3i): BlockStateSnapshot? = blockAt(pos)?.let {
        BlockStateSnapshot(it, isAir = it == "minecraft:air" || it == "minecraft:cave_air" || it == "minecraft:void_air")
    }
    fun highestNonAirY(x: Int, z: Int, maxY: Int = 256, minY: Int = 0, ignoreBlockIds: Set<String> = emptySet()): Int = 0
    fun columnBlockIds(x: Int, z: Int, minY: Int, maxY: Int): List<String> = emptyList()
    fun skullOwnerUuidAt(pos: BlockPos3i): String? = null
    fun mapData(mapId: Int): MapDataSnapshot? = null
    fun hotbarMapData(slotIndex: Int = 8): MapDataSnapshot? = null
    fun entitiesInBox(min: Vec3d, max: Vec3d): List<EntitySnapshot> =
        snapshot().world.nearbyEntities.filter {
            it.position.x in min.x..max.x && it.position.y in min.y..max.y && it.position.z in min.z..max.z
        }
    fun hasLineOfSight(from: Vec3d, to: Vec3d): Boolean = true
    fun canPlayerSee(target: Vec3d, maxDistance: Double = 64.0): Boolean {
        val snap = snapshot()
        val eye = snap.player.eyePosition.let {
            if (it.x == 0.0 && it.y == 0.0 && it.z == 0.0) {
                Vec3d(snap.world.playerPosition.x, snap.world.playerPosition.y + 1.62, snap.world.playerPosition.z)
            } else {
                it
            }
        }
        val dx = target.x - eye.x
        val dy = target.y - eye.y
        val dz = target.z - eye.z
        if (dx * dx + dy * dy + dz * dz > maxDistance * maxDistance) return false
        return hasLineOfSight(eye, target)
    }
    fun subscribeLocation(listener: (HypixelLocation) -> Unit): ResourceHandle
    fun subscribeParty(listener: (PartyInfo) -> Unit): ResourceHandle
    fun subscribeChat(listener: (ChatMessage) -> Unit): ResourceHandle
    fun subscribeWorldChange(listener: () -> Unit): ResourceHandle
    fun subscribeServerTick(listener: (Long) -> Unit): ResourceHandle
    fun subscribeBlockChange(listener: (BlockChangeEvent) -> Unit): ResourceHandle
    fun subscribeMapData(listener: (MapDataSnapshot) -> Unit): ResourceHandle = NoOpHandle("map-data-listener")
    fun subscribeEntityDeath(listener: (EntityDeathEvent) -> Unit): ResourceHandle = NoOpHandle("entity-death-listener")
    fun subscribePlayerTeleport(listener: (PlayerTeleportEvent) -> Unit): ResourceHandle = NoOpHandle("player-teleport-listener")
    fun subscribeEntityMove(listener: (EntityMoveEvent) -> Unit): ResourceHandle = NoOpHandle("entity-move-listener")
    fun subscribeEntityCustomNameUpdate(listener: (EntityCustomNameUpdateEvent) -> Unit): ResourceHandle = NoOpHandle("entity-name-listener")
    fun subscribeEntityEquipmentUpdate(listener: (EntityEquipmentUpdateEvent) -> Unit): ResourceHandle = NoOpHandle("entity-equipment-listener")
    fun subscribeEntityLeaveWorld(listener: (EntityLeaveWorldEvent) -> Unit): ResourceHandle = NoOpHandle("entity-leave-listener")
}

private class NoOpHandle(override val kind: String) : ResourceHandle {
    override val resourceId: String = "$kind-noop"
    override var isDisposed: Boolean = false
    override fun dispose() {
        isDisposed = true
    }
}
