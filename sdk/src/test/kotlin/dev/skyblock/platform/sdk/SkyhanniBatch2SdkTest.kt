package dev.skyblock.platform.sdk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SkyhanniBatch2SdkTest {

    @Test
    fun `hud widget has default onClick returning false`() {
        val widget = object : HudWidget {
            override val anchorKey = "slayer.test"
            override val displayName = "Test Widget"
            override val defaultX = 10.0
            override val defaultY = 20.0
            override val baseWidth = 100
            override val baseHeight = 40
            override fun render(ctx: HudRenderContext2D, previewMode: Boolean) = Unit
        }
        assertFalse(widget.onClick(10.0, 10.0, 0))
    }

    @Test
    fun `entity packet events and default data provider methods work cleanly`() {
        val nameEvent = EntityCustomNameUpdateEvent(
            entityId = 42,
            entityType = "minecraft:armor_stand",
            position = Vec3d(1.0, 64.0, 2.0),
            customName = "3.2s 8 hits",
        )
        assertEquals("3.2s 8 hits", nameEvent.formattedCustomName)

        val formattedNameEvent = EntityCustomNameUpdateEvent(
            entityId = 43,
            entityType = "minecraft:armor_stand",
            position = Vec3d(1.0, 64.0, 2.0),
            customName = "3.2s 8 hits",
            formattedCustomName = "§6§l3.2s §c§l8 hits",
        )
        assertEquals("§6§l3.2s §c§l8 hits", formattedNameEvent.formattedCustomName)

        val equipEvent = EntityEquipmentUpdateEvent(
            entityId = 44,
            entityType = "minecraft:armor_stand",
            position = Vec3d(2.0, 64.0, 3.0),
            slot = "head",
            item = SkyblockItem("minecraft:player_head", "Nukekubi"),
        )
        assertEquals("head", equipEvent.slot)
        assertEquals("Nukekubi", equipEvent.item?.displayName)

        val leaveEvent = EntityLeaveWorldEvent(
            entityId = 45,
            entityType = "minecraft:enderman",
            position = Vec3d(3.0, 64.0, 4.0),
        )
        assertEquals(45, leaveEvent.entityId)

        var losQueryFrom: Vec3d? = null
        var losQueryTo: Vec3d? = null
        var losResult = true
        val provider = object : SkyblockDataProvider {
            override fun snapshot() = SkyblockStateSnapshot(
                world = WorldSnapshot(playerPosition = Vec3d(10.0, 64.0, 10.0)),
                player = PlayerSnapshot(eyePosition = Vec3d(10.0, 65.62, 10.0)),
            )
            override fun blockAt(pos: BlockPos3i): String? = null
            override fun hasLineOfSight(from: Vec3d, to: Vec3d): Boolean {
                losQueryFrom = from
                losQueryTo = to
                return losResult
            }
            override fun subscribeLocation(listener: (HypixelLocation) -> Unit) = error("unused")
            override fun subscribeParty(listener: (PartyInfo) -> Unit) = error("unused")
            override fun subscribeChat(listener: (ChatMessage) -> Unit) = error("unused")
            override fun subscribeWorldChange(listener: () -> Unit) = error("unused")
            override fun subscribeServerTick(listener: (Long) -> Unit) = error("unused")
            override fun subscribeBlockChange(listener: (BlockChangeEvent) -> Unit) = error("unused")
        }

        // Default subscriptions are safe no-op handles
        val h1 = provider.subscribeEntityCustomNameUpdate {}
        val h2 = provider.subscribeEntityEquipmentUpdate {}
        val h3 = provider.subscribeEntityLeaveWorld {}
        h1.dispose(); h2.dispose(); h3.dispose()
        assertTrue(h1.isDisposed && h2.isDisposed && h3.isDisposed)

        // canPlayerSee checks distance first and delegates to hasLineOfSight
        assertTrue(provider.canPlayerSee(Vec3d(20.0, 65.62, 10.0), maxDistance = 64.0))
        assertEquals(Vec3d(10.0, 65.62, 10.0), losQueryFrom)
        assertEquals(Vec3d(20.0, 65.62, 10.0), losQueryTo)

        // Too far returns false without calling hasLineOfSight
        losQueryTo = null
        assertFalse(provider.canPlayerSee(Vec3d(100.0, 65.62, 10.0), maxDistance = 32.0))
        assertNull(losQueryTo)

        // Blocked line of sight returns false
        losResult = false
        assertFalse(provider.canPlayerSee(Vec3d(15.0, 65.62, 10.0), maxDistance = 64.0))
    }

    @Test
    fun `player snapshot exposes equipment, active pet, combat wisdom, and active mayor with defaults`() {
        val defaultPlayer = PlayerSnapshot(username = "Tester")
        assertTrue(defaultPlayer.equipment.isEmpty())
        assertNull(defaultPlayer.activePet)
        assertNull(defaultPlayer.combatWisdom)
        assertNull(defaultPlayer.activeMayor)

        val pet = SkyblockPetSnapshot(name = "Golden Dragon", level = 200, rarity = SkyblockRarity.LEGENDARY, xpProgress = 1.0)
        val mayor = SkyblockMayorSnapshot(name = "Aatrox", perks = listOf("Slayer XP Buff", "Pathfinder", "SLASHED Pricing"))
        val necklace = SkyblockItem("minecraft:player_head", "Molten Necklace", skyblockId = "MOLTEN_NECKLACE")
        val enriched = PlayerSnapshot(
            username = "Tester",
            equipment = listOf(necklace, null, null, null),
            activePet = pet,
            combatWisdom = 142.5,
            activeMayor = mayor,
        )
        assertEquals(4, enriched.equipment.size)
        assertEquals("MOLTEN_NECKLACE", enriched.equipment[0]?.skyblockId)
        assertEquals(pet, enriched.activePet)
        assertEquals(142.5, enriched.combatWisdom)
        assertEquals(mayor, enriched.activeMayor)
        assertEquals(0.1f, defaultPlayer.walkingSpeed)
        assertEquals(0.1f, enriched.walkingSpeed)

        val fastPlayer = PlayerSnapshot(username = "Speedy", walkingSpeed = 0.4f)
        assertEquals(0.4f, fastPlayer.walkingSpeed)
        assertEquals(400, (fastPlayer.walkingSpeed * 1000).toInt())
    }
}
