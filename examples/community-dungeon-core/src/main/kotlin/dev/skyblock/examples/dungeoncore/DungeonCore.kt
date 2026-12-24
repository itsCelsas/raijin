package dev.skyblock.examples.dungeoncore

import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SkyblockStateSnapshot

enum class RoomType(val colorArgb: Int) {
    ENTRANCE(0xFF2EA043.toInt()),
    PUZZLE(0xFF8957E5.toInt()),
    NORMAL(0xFF388BFD.toInt()),
    MINIBOSS(0xFFD29922.toInt()),
    BLOOD(0xFFDA3633.toInt()),
    UNEXPLORED(0xFF30363D.toInt()),
}

data class DungeonRoom(
    val gridX: Int,
    val gridY: Int,
    val widthCells: Int = 1,
    val type: RoomType,
    val cleared: Boolean,
    val secretsFound: Int,
    val secretsTotal: Int,
)

data class DungeonRunState(
    val floorLabel: String,
    val score: Int,
    val rank: String,
    val secretsFound: Int,
    val secretsTotal: Int,
    val crypts: Int,
    val elapsedTime: String,
    val rooms: List<DungeonRoom>,
)

/**
 * Shared community library API exported to dungeon feature modules.
 */
object DungeonCoreScanner {

    fun defaultPreviewState(): DungeonRunState = DungeonRunState(
        floorLabel = "M7",
        score = 304,
        rank = "S+",
        secretsFound = 48,
        secretsTotal = 49,
        crypts = 5,
        elapsedTime = "04:12",
        rooms = listOf(
            DungeonRoom(0, 0, 1, RoomType.ENTRANCE, cleared = true, secretsFound = 0, secretsTotal = 0),
            DungeonRoom(1, 0, 1, RoomType.PUZZLE, cleared = true, secretsFound = 1, secretsTotal = 1),
            DungeonRoom(2, 0, 2, RoomType.NORMAL, cleared = true, secretsFound = 9, secretsTotal = 9),
            DungeonRoom(4, 0, 1, RoomType.UNEXPLORED, cleared = false, secretsFound = 0, secretsTotal = 4),
            DungeonRoom(1, 1, 1, RoomType.MINIBOSS, cleared = true, secretsFound = 5, secretsTotal = 5),
            DungeonRoom(2, 1, 1, RoomType.ENTRANCE, cleared = true, secretsFound = 6, secretsTotal = 6),
            DungeonRoom(3, 1, 1, RoomType.BLOOD, cleared = true, secretsFound = 0, secretsTotal = 0),
            DungeonRoom(1, 2, 1, RoomType.ENTRANCE, cleared = true, secretsFound = 7, secretsTotal = 7),
            DungeonRoom(2, 2, 1, RoomType.UNEXPLORED, cleared = false, secretsFound = 0, secretsTotal = 3),
        ),
    )

    fun parseFromSnapshot(snapshot: SkyblockStateSnapshot): DungeonRunState {
        val sbLines = snapshot.scoreboard.lines
        val tabLines = snapshot.tablist.entries
        val floor = sbLines.firstOrNull { it.contains("Catacombs") }
            ?.substringAfter("(", "")
            ?.substringBefore(")", "M7")
            ?.ifBlank { "M7" } ?: "M7"

        val elapsed = sbLines.firstOrNull { it.startsWith("Time:") }
            ?.substringAfter("Time:")?.trim() ?: "04:12"

        val clearedPct = sbLines.firstOrNull { it.startsWith("Cleared:") }
            ?.substringAfter("Cleared:")?.replace("%", "")?.trim()?.toIntOrNull() ?: 100

        val crypts = tabLines.firstOrNull { it.startsWith("Crypts:") }
            ?.substringAfter("Crypts:")?.trim()?.toIntOrNull() ?: 5

        val secretsFound = tabLines.firstOrNull { it.startsWith("Secrets Found:") }
            ?.substringAfter("Secrets Found:")?.trim()?.toIntOrNull() ?: 48

        val base = defaultPreviewState()
        val score = calculateScore(clearedPct, secretsFound, base.secretsTotal, crypts)
        val rank = when {
            score >= 300 -> "S+"
            score >= 270 -> "S"
            score >= 230 -> "A"
            else -> "B"
        }
        return base.copy(
            floorLabel = floor,
            score = score,
            rank = rank,
            secretsFound = secretsFound,
            crypts = crypts,
            elapsedTime = elapsed,
        )
    }

    fun calculateScore(clearedPercent: Int, secretsFound: Int, secretsTotal: Int, crypts: Int): Int {
        val skill = (20 + (clearedPercent.coerceIn(0, 100) * 0.8)).toInt()
        val exploreRooms = (clearedPercent.coerceIn(0, 100) * 0.6).toInt()
        val secretRatio = if (secretsTotal > 0) (secretsFound.toDouble() / secretsTotal).coerceIn(0.0, 1.0) else 1.0
        val exploreSecrets = (secretRatio * 40.0).toInt()
        val speed = 100
        val bonus = crypts.coerceAtMost(5) + if (clearedPercent >= 100) 4 else 0
        return skill + exploreRooms + exploreSecrets + speed + bonus
    }
}

class CommunityDungeonCoreModule : SkyblockModule {
    override val id: String = "community-dungeon-core"
    override val name: String = "Community Dungeon Core"
    override val version: String = "2.1.0"
}
