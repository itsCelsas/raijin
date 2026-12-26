package dev.skyblock.platform.sdk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SkyhanniBatch1SdkTest {

    @Test
    fun `entity snapshot exposes slayer fields with backwards-compatible defaults`() {
        val defaultEntity = EntitySnapshot(
            entityId = 10,
            uuid = "u-10",
            entityType = "minecraft:armor_stand",
            customName = "3s 8 hits",
            position = Vec3d(1.0, 2.0, 3.0),
            health = 20f,
            maxHealth = 20f,
        )
        assertEquals("3s 8 hits", defaultEntity.formattedCustomName)
        assertNull(defaultEntity.droppedItem)
        assertNull(defaultEntity.carriedBlockId)
        assertEquals(0, defaultEntity.hurtTime)
        assertFalse(defaultEntity.isGlowing)

        val dropped = SkyblockItem("minecraft:nether_star", "Judgement Core", skyblockId = "JUDGEMENT_CORE")
        val enriched = EntitySnapshot(
            entityId = 11,
            uuid = "u-11",
            entityType = "minecraft:enderman",
            customName = "Voidgloom Seraph",
            position = Vec3d(4.0, 5.0, 6.0),
            health = 1000f,
            maxHealth = 1000f,
            formattedCustomName = "§5§lVoidgloom Seraph",
            droppedItem = dropped,
            carriedBlockId = "minecraft:beacon",
            hurtTime = 7,
            isGlowing = true,
        )
        assertEquals("§5§lVoidgloom Seraph", enriched.formattedCustomName)
        assertEquals(dropped, enriched.droppedItem)
        assertEquals("minecraft:beacon", enriched.carriedBlockId)
        assertEquals(7, enriched.hurtTime)
        assertTrue(enriched.isGlowing)
    }

    @Test
    fun `scoreboard snapshot and title event preserve legacy formatting and defaults`() {
        val defaultBoard = ScoreboardSnapshot(title = "SKYBLOCK", lines = listOf("Effigies: ⧯⧯"))
        assertEquals(listOf("Effigies: ⧯⧯"), defaultBoard.formattedLines)

        val formattedBoard = ScoreboardSnapshot(
            title = "SKYBLOCK",
            lines = listOf("Effigies: ⧯⧯"),
            formattedLines = listOf("Effigies: §c⧯§7⧯"),
        )
        assertEquals(listOf("Effigies: §c⧯§7⧯"), formattedBoard.formattedLines)

        val defaultTitle = TitleEvent(TitleKind.TITLE, "AURIC")
        assertEquals("AURIC", defaultTitle.formattedText)

        val formattedTitle = TitleEvent(TitleKind.TITLE, "AURIC", "§e§lAURIC")
        assertEquals("§e§lAURIC", formattedTitle.formattedText)

        // Verify 2-arg JVM constructors remain binary-compatible for existing modules
        val twoArgTitleCtor = TitleEvent::class.java.getConstructor(TitleKind::class.java, String::class.java)
        val constructedTitle = twoArgTitleCtor.newInstance(TitleKind.SUBTITLE, "ASHEN")
        assertEquals("ASHEN", constructedTitle.formattedText)

        val twoArgBoardCtor = ScoreboardSnapshot::class.java.getConstructor(String::class.java, List::class.java)
        val constructedBoard = twoArgBoardCtor.newInstance("SKYBLOCK", listOf("Line 1"))
        assertEquals(listOf("Line 1"), constructedBoard.formattedLines)
    }

    @Test
    fun `player interact kind includes attack entity without shifting prior ordinals`() {
        assertEquals(0, PlayerInteractKind.LEFT_CLICK_BLOCK.ordinal)
        assertEquals(1, PlayerInteractKind.RIGHT_CLICK_BLOCK.ordinal)
        assertEquals(2, PlayerInteractKind.RIGHT_CLICK_AIR.ordinal)
        assertEquals(3, PlayerInteractKind.RIGHT_CLICK_ENTITY.ordinal)
        assertEquals(4, PlayerInteractKind.ATTACK_ENTITY.ordinal)
    }

    @Test
    fun `canonical slots include slayer profit tracker`() {
        val slot = CanonicalSlots.SLAYER_PROFIT_TRACKER
        assertEquals("slayer.profit_tracker", slot.id)
        assertEquals("Slayer Profit Tracker", slot.displayName)
        assertEquals(FeatureCategory.SLAYERS, slot.category)
        assertEquals(listOf("slayer.profit_tracker.main"), slot.sharedHudAnchors)
        assertTrue(CanonicalSlots.isCanonical("slayer.profit_tracker"))
        assertEquals(slot, CanonicalSlots.find("slayer.profit_tracker"))
        assertTrue(slot in CanonicalSlots.ALL)
    }
}
