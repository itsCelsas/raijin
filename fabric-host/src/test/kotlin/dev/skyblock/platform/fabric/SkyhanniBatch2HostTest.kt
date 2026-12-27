package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SkyblockRarity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class SkyhanniBatch2HostTest {

    @Test
    fun `nearest entity selection prioritizes closest entities when exceeding cap`() {
        data class DummyEntity(val id: Int, val x: Double, val y: Double, val z: Double)

        val entities = (0 until 600).map { i ->
            // Place high-index entities right next to player, low-index entities far away
            val dist = if (i >= 590) (i - 590).toDouble() else 200.0 + i
            DummyEntity(i, dist, 64.0, 0.0)
        }
        val selected = FabricSkyblockStateParser.selectNearestEntities(
            entities = entities,
            originX = 0.0,
            originY = 64.0,
            originZ = 0.0,
            limit = 512,
            posX = { it.x },
            posY = { it.y },
            posZ = { it.z },
        )
        assertEquals(512, selected.size)
        for (nearId in 590 until 600) {
            assertTrue(selected.any { it.id == nearId }, "Nearby entity $nearId must be retained")
        }
        assertEquals(590, selected.first().id)
    }

    @Test
    fun `parser extracts equipment, active pet with rarity, combat wisdom, and active mayor`() {
        FabricSkyblockStateParser.clearSessionCaches()

        // 1. Equipment from "Your Equipment and Stats" slots 10, 19, 28, 37
        val eqContainer = ContainerSnapshot(
            title = "Your Equipment and Stats",
            containerType = "ChestMenu",
            slots = listOf(
                ContainerSlot(10, SkyblockItem("minecraft:player_head", "Molten Necklace", skyblockId = "MOLTEN_NECKLACE")),
                ContainerSlot(19, SkyblockItem("minecraft:light_gray_stained_glass_pane", "Empty Equipment Slot")),
                ContainerSlot(28, SkyblockItem("minecraft:player_head", "Implosion Belt", skyblockId = "IMPLOSION_BELT")),
                ContainerSlot(
                    37,
                    SkyblockItem(
                        "minecraft:player_head",
                        "Gauntlet of Contagion",
                        skyblockId = "GAUNTLET_OF_CONTAGION",
                        loreLines = listOf("Combat Wisdom: ☯135.5"),
                    ),
                ),
            ),
        )
        val eq = FabricSkyblockStateParser.parseEquipmentFromContainer(eqContainer)
        assertNotNull(eq)
        assertEquals(4, eq!!.size)
        assertEquals("MOLTEN_NECKLACE", eq[0]?.skyblockId)
        assertNull(eq[1])
        assertEquals("IMPLOSION_BELT", eq[2]?.skyblockId)
        assertEquals("GAUNTLET_OF_CONTAGION", eq[3]?.skyblockId)

        // 2. Active pet with rarity & xp progress from formatted tablist
        val formattedTab = listOf(
            "§e§lPet:",
            " §7[Lvl 200] §6Golden Dragon",
            " §712,345/25,353,230 XP (§e48.5%§7)",
            "§e§lStats:",
            " §7Combat Wisdom: §3☯142.5",
            "§e§lElection:",
            " §7Mayor: §dAatrox",
            "  §aSlayer XP Buff",
            "  §aPathfinder",
            "  §aSLASHED Pricing",
            " §7Minister: §eCole",
        )
        val pet = FabricSkyblockStateParser.parseActivePetFromTablist(formattedTab)
        assertNotNull(pet)
        assertEquals("Golden Dragon", pet!!.name)
        assertEquals(200, pet.level)
        assertEquals(SkyblockRarity.LEGENDARY, pet.rarity)
        assertEquals(0.485, pet.xpProgress!!, 1e-6)

        // 3. Combat Wisdom from tablist & container lore
        val plainTab = formattedTab.map { FabricSkyblockStateParser.stripFormatting(it) }
        assertEquals(142.5, FabricSkyblockStateParser.parseCombatWisdomFromLines(plainTab))
        assertEquals(135.5, FabricSkyblockStateParser.parseCombatWisdomFromContainer(eqContainer))

        // 4. Active mayor + perks from tablist
        val mayor = FabricSkyblockStateParser.parseActiveMayorFromTablist(plainTab)
        assertNotNull(mayor)
        assertEquals("Aatrox", mayor!!.name)
        assertEquals(listOf("Slayer XP Buff", "Pathfinder", "SLASHED Pricing"), mayor.perks)
    }

    @Test
    fun `host mixin bridge exposes hud widget click and entity packet listener fast paths`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("batch2-host-bridge"))
        val bridge = HostMixinBridge { runtime }

        assertFalse(bridge.hasHudWidgets())
        assertFalse(bridge.hasEntityCustomNameListeners())
        assertFalse(bridge.hasEntityEquipmentListeners())
        assertFalse(bridge.hasEntityLeaveWorldListeners())
        assertFalse(bridge.dispatchHudWidgetClick(10.0, 10.0, 0, 1280, 720))

        var clicked = false
        val module = object : SkyblockModule {
            override val id = "batch2-bridge-mod"
            override val name = "Batch 2 Bridge Mod"
            override val version = "1.0.0"
            override fun features() = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "batch2.bridge",
                        canonical = false,
                        name = "Batch 2 Bridge",
                        description = "Tests Batch 2 host bridge methods",
                        category = FeatureCategory.SLAYERS,
                    )
                    override fun onEnable(context: FeatureContext) {
                        context.registerHudWidget(object : HudWidget {
                            override val anchorKey = "batch2.widget"
                            override val displayName = "Batch 2"
                            override val defaultX = 20.0
                            override val defaultY = 20.0
                            override val baseWidth = 80
                            override val baseHeight = 30
                            override fun render(ctx: HudRenderContext2D, previewMode: Boolean) = Unit
                            override fun onClick(localX: Double, localY: Double, button: Int): Boolean {
                                clicked = true
                                return true
                            }
                        })
                        context.skyblockData.subscribeEntityCustomNameUpdate {}
                        context.skyblockData.subscribeEntityEquipmentUpdate {}
                        context.skyblockData.subscribeEntityLeaveWorld {}
                    }
                }
            )
        }

        runtime.registerInMemoryModule(module, ModuleChannel.LOCAL_DEV)
        assertTrue(runtime.enableFeature("batch2-bridge-mod", "batch2.bridge"))

        assertTrue(bridge.hasHudWidgets())
        assertTrue(bridge.hasEntityCustomNameListeners())
        assertTrue(bridge.hasEntityEquipmentListeners())
        assertTrue(bridge.hasEntityLeaveWorldListeners())
        assertTrue(bridge.dispatchHudWidgetClick(30.0, 30.0, 0, 1280, 720))
        assertTrue(clicked)
    }
}
