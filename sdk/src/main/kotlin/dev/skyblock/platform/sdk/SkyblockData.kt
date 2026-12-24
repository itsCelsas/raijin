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
)

data class ScoreboardSnapshot(
    val title: String = "",
    val lines: List<String> = emptyList(),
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
)

data class Vec3d(val x: Double, val y: Double, val z: Double)

data class BlockPos3i(val x: Int, val y: Int, val z: Int)

data class BlockChangeEvent(
    val pos: BlockPos3i,
    val oldBlockId: String,
    val newBlockId: String,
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
    fun subscribeLocation(listener: (HypixelLocation) -> Unit): ResourceHandle
    fun subscribeParty(listener: (PartyInfo) -> Unit): ResourceHandle
    fun subscribeChat(listener: (ChatMessage) -> Unit): ResourceHandle
    fun subscribeWorldChange(listener: () -> Unit): ResourceHandle
    fun subscribeServerTick(listener: (Long) -> Unit): ResourceHandle
    fun subscribeBlockChange(listener: (BlockChangeEvent) -> Unit): ResourceHandle
}
