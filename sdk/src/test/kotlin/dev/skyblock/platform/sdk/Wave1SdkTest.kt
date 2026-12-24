package dev.skyblock.platform.sdk

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Wave1SdkTest {

    @Test
    fun `block state and map data snapshots support equality and defaults`() {
        val state = BlockStateSnapshot(
            blockId = "minecraft:oak_stairs",
            isAir = false,
            isSolid = true,
            isFluid = false,
            properties = mapOf("facing" to "north"),
        )
        assertEquals("minecraft:oak_stairs", state.blockId)
        assertEquals(mapOf("facing" to "north"), state.properties)

        val deco = MapDecorationSnapshot("k1", "minecraft:player", 10, -20, 4)
        val m1 = MapDataSnapshot(42, byteArrayOf(1, 2, 3), listOf(deco))
        val m2 = MapDataSnapshot(42, byteArrayOf(1, 2, 3), listOf(deco))
        val m3 = MapDataSnapshot(42, byteArrayOf(1, 2, 4), listOf(deco))

        assertEquals(m1, m2)
        assertEquals(m1.hashCode(), m2.hashCode())
        assertNotEquals(m1, m3)
        assertArrayEquals(byteArrayOf(1, 2, 3), m1.colors)
    }

    @Test
    fun `extended skyblock item, container, entity, and player snapshots keep backwards-compatible defaults`() {
        val item = SkyblockItem(
            minecraftId = "minecraft:filled_map",
            displayName = "Magical Map",
            mapId = 7,
            skullTexture = "tex",
            formattedName = "§aMagical Map",
            formattedLoreLines = listOf("§7Floor VII"),
        )
        assertEquals(7, item.mapId)
        assertEquals("tex", item.skullTexture)
        assertEquals("§aMagical Map", item.formattedName)
        assertEquals(listOf("§7Floor VII"), item.formattedLoreLines)

        val container = ContainerSnapshot(
            title = "Chest",
            containerType = "ChestMenu",
            slots = emptyList(),
            hoveredSlotIndex = 13,
            leftPos = 100,
            topPos = 50,
            imageWidth = 176,
            imageHeight = 222,
        )
        assertEquals(13, container.hoveredSlotIndex)
        assertEquals(100, container.leftPos)
        assertEquals(50, container.topPos)
        assertEquals(176, container.imageWidth)
        assertEquals(222, container.imageHeight)

        val entity = EntitySnapshot(
            entityId = 10,
            uuid = "u-10",
            entityType = "minecraft:wither",
            customName = "Maxor",
            position = Vec3d(1.0, 2.0, 3.0),
            health = 500f,
            maxHealth = 1000f,
            yaw = 90f,
            pitch = -15f,
            velocity = Vec3d(0.1, 0.2, 0.3),
            isBaby = true,
            isSleeping = true,
            uuidVersion = 2,
            headItem = item,
            itemFrameItem = item,
            itemFrameRotation = 3,
            itemFrameFacing = "north",
            witherInvulnerableTicks = 200,
            gameProfileName = "Storm",
            bbHeight = 3.5f,
        )
        assertEquals(90f, entity.yaw)
        assertEquals(-15f, entity.pitch)
        assertEquals(Vec3d(0.1, 0.2, 0.3), entity.velocity)
        assertTrue(entity.isBaby)
        assertTrue(entity.isSleeping)
        assertEquals(2, entity.uuidVersion)
        assertEquals(item, entity.headItem)
        assertEquals(item, entity.itemFrameItem)
        assertEquals(3, entity.itemFrameRotation)
        assertEquals("north", entity.itemFrameFacing)
        assertEquals(200, entity.witherInvulnerableTicks)
        assertEquals("Storm", entity.gameProfileName)
        assertEquals(3.5f, entity.bbHeight)

        val player = PlayerSnapshot(isInWater = true, serverAddress = "mc.hypixel.net")
        assertTrue(player.isInWater)
        assertEquals("mc.hypixel.net", player.serverAddress)
    }

    @Test
    fun `world event snapshots, hook overrides, and default methods work`() {
        val e = EntitySnapshot(1, "u1", "minecraft:zombie", null, Vec3d(1.0, 2.0, 3.0), 0f, 20f)
        assertEquals(e, EntityDeathEvent(e).entity)
        val tp = PlayerTeleportEvent(Vec3d(4.0, 5.0, 6.0), 180f, 45f)
        assertEquals(180f, tp.yaw)
        val mv = EntityMoveEvent(1, Vec3d(2.0, 2.0, 2.0), Vec3d(1.0, 0.0, 0.0))
        assertEquals(Vec3d(1.0, 0.0, 0.0), mv.delta)

        val p = ParticleEvent("minecraft:flame", Vec3d(0.0, 1.0, 2.0), count = 5, overrideLimiter = true)
        assertEquals("minecraft:flame", p.particleId)
        assertEquals(5, p.count)
        assertTrue(p.overrideLimiter)

        val slotOverlay = ContainerSlotOverlay(cancelSlotRender = true, overlayItem = SkyblockItem("minecraft:stone", "Stone"))
        assertTrue(slotOverlay.cancelSlotRender)
        assertEquals("minecraft:stone", slotOverlay.overlayItem?.minecraftId)

        val entityOverride = EntityRenderOverride(
            hideFire = true,
            hideNametagBackground = true,
            shadowedNametag = true,
            showOwnNametag = true,
        )
        assertTrue(entityOverride.hideFire)
        assertTrue(entityOverride.hideNametagBackground)
        assertTrue(entityOverride.shadowedNametag)
        assertTrue(entityOverride.showOwnNametag)

        val env = VisualEnvironmentOverride(
            fullBright = true,
            disableFrontCamera = true,
            hideBlockOverlay = true,
            hideRecipeBook = true,
            hideItemCooldowns = true,
            autoSprint = true,
            hideDefaultBlockOutline = true,
            firstPersonOffsetX = 0.1f,
            firstPersonOffsetY = -0.2f,
            firstPersonOffsetZ = 0.3f,
            swingSpeedMultiplier = 2.0f,
            disableSwingAnimation = true,
            disableEquipAnimation = true,
        )
        assertTrue(env.fullBright)
        assertTrue(env.autoSprint)
        assertEquals(2.0f, env.swingSpeedMultiplier)

        val hudValues = VanillaHudElement.entries
        assertTrue(VanillaHudElement.XP_BAR in hudValues)
        assertTrue(VanillaHudElement.HOTBAR_TOOLTIP in hudValues)
        assertTrue(VanillaHudElement.BLOCK_OVERLAY in hudValues)

        val forwarded = ContainerInputResult.ForwardSlotClick(slotIndex = 5, action = ClickAction.SHIFT_LEFT, hotbarButton = 2)
        assertEquals(5, forwarded.slotIndex)
        assertEquals(ClickAction.SHIFT_LEFT, forwarded.action)
        assertEquals(2, forwarded.hotbarButton)
        assertFalse(ContainerScreenRenderResult().cancelVanillaRender)

        // ChatApi rich default delegates to displayLocalMessage
        val localMessages = mutableListOf<String>()
        val chatApi = object : ChatApi {
            override fun displayLocalMessage(text: String) {
                localMessages.add(text)
            }
            override fun sendPartyMessage(message: String) = ChatSendResult(ChatSendStatus.SENT)
            override fun sendGuildMessage(message: String) = ChatSendResult(ChatSendStatus.SENT)
            override fun sendSafeCommand(command: String) = ChatSendResult(ChatSendStatus.SENT)
            override fun sendHighRiskCommandOrChat(text: String) = ChatSendResult(ChatSendStatus.SENT)
        }
        chatApi.displayRichLocalMessage("hello", hoverText = "tip", runCommand = "/hub", copyText = "abc")
        assertEquals(listOf("hello"), localMessages)

        // WorldRenderContext3D drawBillboardedCircle default delegates to drawCircle
        var lines = 0
        val worldCtx = object : WorldRenderContext3D {
            override val cameraPosition = Vec3d(0.0, 0.0, 0.0)
            override val partialTicks = 0f
            override fun drawBox(min: Vec3d, max: Vec3d, argb: Int, throughWall: Boolean) {}
            override fun drawOutlineBox(min: Vec3d, max: Vec3d, argb: Int, lineWidth: Float, throughWall: Boolean) {}
            override fun drawLine(start: Vec3d, end: Vec3d, argb: Int, lineWidth: Float, throughWall: Boolean) {
                lines++
            }
            override fun drawBeaconBeam(pos: BlockPos3i, argb: Int, height: Double, throughWall: Boolean) {}
            override fun drawFloatingText(pos: Vec3d, text: String, argb: Int, scale: Float, throughWall: Boolean) {}
            override fun drawVertexMesh(shader: ShaderKind, vertices: List<Vertex3D>, throughWall: Boolean) {}
            override fun allocateGpuResource(label: String, estimatedBytes: Long, onRelease: () -> Unit): GpuResourceHandle =
                error("unused")
        }
        worldCtx.drawBillboardedCircle(Vec3d(0.0, 0.0, 0.0), 2.0, 0xFFFFFFFF.toInt())
        assertEquals(24, lines)

        // SkyblockDataProvider default implementations
        val provider = object : SkyblockDataProvider {
            private val snap = SkyblockStateSnapshot(
                world = WorldSnapshot(
                    sampledBlocks = mapOf(BlockPos3i(0, 64, 0) to "minecraft:air"),
                    nearbyEntities = listOf(e),
                )
            )
            override fun snapshot() = snap
            override fun blockAt(pos: BlockPos3i) = snap.world.sampledBlocks[pos]
            override fun subscribeLocation(listener: (HypixelLocation) -> Unit) = error("unused")
            override fun subscribeParty(listener: (PartyInfo) -> Unit) = error("unused")
            override fun subscribeChat(listener: (ChatMessage) -> Unit) = error("unused")
            override fun subscribeWorldChange(listener: () -> Unit) = error("unused")
            override fun subscribeServerTick(listener: (Long) -> Unit) = error("unused")
            override fun subscribeBlockChange(listener: (BlockChangeEvent) -> Unit) = error("unused")
        }
        assertTrue(provider.isChunkLoaded(0, 0))
        assertTrue(provider.blockStateAt(BlockPos3i(0, 64, 0))!!.isAir)
        assertNull(provider.blockStateAt(BlockPos3i(9, 9, 9)))
        assertEquals(0, provider.highestNonAirY(0, 0))
        assertTrue(provider.columnBlockIds(0, 0, 0, 10).isEmpty())
        assertNull(provider.skullOwnerUuidAt(BlockPos3i(0, 64, 0)))
        assertNull(provider.mapData(1))
        assertNull(provider.hotbarMapData())
        assertEquals(listOf(e), provider.entitiesInBox(Vec3d(0.0, 0.0, 0.0), Vec3d(2.0, 3.0, 4.0)))
        assertTrue(provider.entitiesInBox(Vec3d(5.0, 5.0, 5.0), Vec3d(6.0, 6.0, 6.0)).isEmpty())
    }
}
