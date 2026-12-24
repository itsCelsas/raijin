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
) {
    val inSkyBlock: Boolean get() = serverType.equals("SKYBLOCK", ignoreCase = true)
    val inDungeon: Boolean get() = mode.equals("dungeon", ignoreCase = true) || islandType.equals("dungeon", ignoreCase = true)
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

data class EntitySnapshot(
    val entityId: Int,
    val uuid: String,
    val entityType: String,
    val customName: String?,
    val position: Vec3d,
    val health: Float,
    val maxHealth: Float,
    val isPlayer: Boolean = false,
)

data class WorldSnapshot(
    val playerPosition: Vec3d = Vec3d(0.0, 0.0, 0.0),
    val playerYaw: Float = 0f,
    val playerPitch: Float = 0f,
    val nearbyEntities: List<EntitySnapshot> = emptyList(),
    val sampledBlocks: Map<BlockPos3i, String> = emptyMap(),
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
)

/**
 * Read-only access to the thin built-in SkyBlock data parser.
 */
interface SkyblockDataProvider {
    fun snapshot(): SkyblockStateSnapshot
    fun blockAt(pos: BlockPos3i): String?
    fun subscribeLocation(listener: (HypixelLocation) -> Unit): ResourceHandle
    fun subscribeParty(listener: (PartyInfo) -> Unit): ResourceHandle
    fun subscribeChat(listener: (ChatMessage) -> Unit): ResourceHandle
}
