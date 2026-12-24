package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.BlockStateSnapshot
import dev.skyblock.platform.sdk.CapabilityDeniedException
import dev.skyblock.platform.sdk.ClickAction
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerInputResult
import dev.skyblock.platform.sdk.ContainerScreenRenderResult
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.DestructiveCommandBlockedException
import dev.skyblock.platform.sdk.EntityDeathEvent
import dev.skyblock.platform.sdk.EntityMoveEvent
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.GuiKeyScrollEvent
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.MapDataSnapshot
import dev.skyblock.platform.sdk.ParticleEvent
import dev.skyblock.platform.sdk.PlayerTeleportEvent
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.VisualEnvironmentOverride
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Wave1RuntimeTest {

    private fun testModule(id: String, onEnableBlock: (FeatureContext) -> Unit): SkyblockModule = object : SkyblockModule {
        override val id = id
        override val name = id
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "$id.feat",
                    canonical = false,
                    name = "Wave 1 Test",
                    description = "Wave 1 runtime test",
                    category = FeatureCategory.DUNGEONS,
                )
                override fun onEnable(context: FeatureContext) = onEnableBlock(context)
            }
        )
    }

    private fun noopHudCtx(): HudRenderContext2D = object : HudRenderContext2D {
        override val viewportWidth = 100
        override val viewportHeight = 100
        override val theme = GeneralUiTintConfig().toTokens()
        override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) {}
        override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {}
        override fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int) {}
        override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) {}
        override fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean) {}
        override fun textWidth(text: String) = text.length * 6
        override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) {}
        override fun drawTexture(textureId: String, x: Int, y: Int, width: Int, height: Int, u0: Float, v0: Float, u1: Float, v1: Float) {}
        override fun pushScissor(x: Int, y: Int, width: Int, height: Int) {}
        override fun popScissor() {}
        override fun pushMatrix() {}
        override fun popMatrix() {}
        override fun translate(dx: Float, dy: Float) {}
        override fun scale(sx: Float, sy: Float) {}
    }

    @Test
    fun `data hub supports wave 1 live lookups and event subscriptions`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("hub"))
        val hub = runtime.skyblockDataHub

        val sampleState = BlockStateSnapshot("minecraft:water", isFluid = true, isSolid = false)
        val sampleMap = MapDataSnapshot(12, byteArrayOf(5, 6, 7))
        val sampleEntity = EntitySnapshot(7, "u7", "minecraft:zombie", null, Vec3d(1.0, 2.0, 3.0), 20f, 20f)

        hub.liveChunkLoadedLookup = { x, z -> x == 16 && z == 32 }
        hub.liveBlockStateLookup = { pos -> if (pos == BlockPos3i(1, 2, 3)) sampleState else null }
        hub.liveHighestYLookup = { _, _, _, _, _ -> 85 }
        hub.liveColumnIdsLookup = { _, _, minY, maxY -> (minY..maxY).map { "minecraft:stone" } }
        hub.liveSkullUuidLookup = { pos -> if (pos == BlockPos3i(0, 0, 0)) "uuid-skull" else null }
        hub.liveMapDataLookup = { id -> if (id == 12) sampleMap else null }
        hub.liveHotbarMapDataLookup = { slot -> if (slot == 8) sampleMap else null }
        hub.liveEntitiesInBoxLookup = { _, _ -> listOf(sampleEntity) }

        assertTrue(hub.isChunkLoaded(16, 32))
        assertFalse(hub.isChunkLoaded(0, 0))
        assertEquals(sampleState, hub.blockStateAt(BlockPos3i(1, 2, 3)))
        assertEquals(85, hub.highestNonAirY(10, 20))
        assertEquals(listOf("minecraft:stone", "minecraft:stone"), hub.columnBlockIds(0, 0, 1, 2))
        assertEquals("uuid-skull", hub.skullOwnerUuidAt(BlockPos3i(0, 0, 0)))
        assertEquals(sampleMap, hub.mapData(12))
        assertEquals(sampleMap, hub.hotbarMapData(8))
        assertEquals(listOf(sampleEntity), hub.entitiesInBox(Vec3d(0.0, 0.0, 0.0), Vec3d(5.0, 5.0, 5.0)))

        assertFalse(hub.hasMapDataListeners())
        assertFalse(hub.hasEntityDeathListeners())
        assertFalse(hub.hasPlayerTeleportListeners())
        assertFalse(hub.hasEntityMoveListeners())

        val maps = mutableListOf<MapDataSnapshot>()
        val deaths = mutableListOf<EntityDeathEvent>()
        val teleports = mutableListOf<PlayerTeleportEvent>()
        val moves = mutableListOf<EntityMoveEvent>()

        val h1 = hub.subscribeMapData { maps.add(it) }
        val h2 = hub.subscribeEntityDeath { deaths.add(it) }
        val h3 = hub.subscribePlayerTeleport { teleports.add(it) }
        val h4 = hub.subscribeEntityMove { moves.add(it) }

        assertTrue(hub.hasMapDataListeners())
        assertTrue(hub.hasEntityDeathListeners())
        assertTrue(hub.hasPlayerTeleportListeners())
        assertTrue(hub.hasEntityMoveListeners())

        runtime.emitMapData(sampleMap)
        runtime.emitEntityDeath(EntityDeathEvent(sampleEntity))
        runtime.emitPlayerTeleport(PlayerTeleportEvent(Vec3d(10.0, 20.0, 30.0), 45f, 10f))
        runtime.emitEntityMove(EntityMoveEvent(7, Vec3d(2.0, 2.0, 3.0), Vec3d(1.0, 0.0, 0.0)))

        assertEquals(listOf(sampleMap), maps)
        assertEquals(1, deaths.size)
        assertEquals(45f, teleports.single().yaw)
        assertEquals(Vec3d(1.0, 0.0, 0.0), moves.single().delta)

        h1.dispose(); h2.dispose(); h3.dispose(); h4.dispose()
        assertFalse(hub.hasMapDataListeners())
        assertFalse(hub.hasEntityDeathListeners())
        assertFalse(hub.hasPlayerTeleportListeners())
        assertFalse(hub.hasEntityMoveListeners())
    }

    @Test
    fun `hook dispatcher supports particle, container pre-render, container input, and merges new override fields`(@TempDir tempDir: Path) {
        val richMessages = mutableListOf<List<String?>>()
        val runtime = PlatformRuntime(
            dataRoot = tempDir.resolve("hooks"),
            richLocalChatSink = { text, hover, runCmd, copyText ->
                richMessages.add(listOf(text, hover, runCmd, copyText))
            },
        )
        assertFalse(runtime.hasParticleHooks())
        assertFalse(runtime.hooks.hasContainerPreRenderHooks())
        assertFalse(runtime.hooks.hasContainerInputHooks())

        runtime.registerInMemoryModule(
            testModule("w1") { ctx ->
                ctx.hooks.onParticle { evt ->
                    if (evt.particleId == "minecraft:flame") ContainerClickDecision.CANCEL else ContainerClickDecision.ALLOW
                }
                ctx.hooks.onContainerPreRender { container, _, _, _ ->
                    ContainerScreenRenderResult(cancelVanillaRender = container.title == "Custom Terminal")
                }
                ctx.hooks.onContainerInput { _, event ->
                    when (event.keyCode) {
                        65 -> ContainerInputResult.ForwardSlotClick(slotIndex = 12, action = ClickAction.LEFT, hotbarButton = 1)
                        66 -> ContainerInputResult.Cancel
                        else -> ContainerInputResult.Pass
                    }
                }
                ctx.hooks.onEntityRender {
                    EntityRenderOverride(
                        hideFire = true,
                        hideNametagBackground = true,
                        shadowedNametag = true,
                        showOwnNametag = true,
                    )
                }
                ctx.hooks.onContainerSlotOverlay { _, _ ->
                    ContainerSlotOverlay(
                        cancelSlotRender = true,
                        overlayItem = SkyblockItem("minecraft:lime_pane", "OK"),
                    )
                }
                ctx.hooks.onVisualEnvironment {
                    VisualEnvironmentOverride(
                        fullBright = true,
                        disableFrontCamera = true,
                        hideBlockOverlay = true,
                        hideRecipeBook = true,
                        hideItemCooldowns = true,
                        autoSprint = true,
                        hideDefaultBlockOutline = true,
                        firstPersonOffsetX = 0.25f,
                        firstPersonOffsetY = 0.5f,
                        firstPersonOffsetZ = -0.25f,
                        swingSpeedMultiplier = 1.75f,
                        disableSwingAnimation = true,
                        disableEquipAnimation = true,
                    )
                }
                ctx.chat.displayRichLocalMessage("Click me", hoverText = "Tooltip", runCommand = "/hub", copyText = "copied")
            },
            ModuleChannel.LOCAL_DEV,
        )
        assertTrue(runtime.enableFeature("w1", "w1.feat"))
        assertTrue(runtime.hasParticleHooks())
        assertTrue(runtime.hooks.hasContainerPreRenderHooks())
        assertTrue(runtime.hooks.hasContainerInputHooks())

        assertEquals(listOf(listOf("Click me", "Tooltip", "/hub", "copied")), richMessages)

        assertEquals(
            ContainerClickDecision.CANCEL,
            runtime.hooks.dispatchParticle(ParticleEvent("minecraft:flame", Vec3d(0.0, 0.0, 0.0))),
        )
        assertEquals(
            ContainerClickDecision.ALLOW,
            runtime.hooks.dispatchParticle(ParticleEvent("minecraft:smoke", Vec3d(0.0, 0.0, 0.0))),
        )

        val customTerm = ContainerSnapshot("Custom Terminal", "ChestMenu", listOf(ContainerSlot(0, null)))
        assertTrue(runtime.hooks.dispatchContainerPreRender(customTerm, 10, 10, noopHudCtx()).cancelVanillaRender)

        assertEquals(
            ContainerInputResult.ForwardSlotClick(12, ClickAction.LEFT, 1),
            runtime.hooks.dispatchContainerInput(customTerm, GuiKeyScrollEvent("Custom Terminal", keyCode = 65)),
        )
        assertEquals(
            ContainerInputResult.Cancel,
            runtime.hooks.dispatchContainerInput(customTerm, GuiKeyScrollEvent("Custom Terminal", keyCode = 66)),
        )
        assertEquals(
            ContainerInputResult.Pass,
            runtime.hooks.dispatchContainerInput(customTerm, GuiKeyScrollEvent("Custom Terminal", keyCode = 67)),
        )

        val eOverride = runtime.hooks.dispatchEntityRender(EntitySnapshot(1, "u", "minecraft:pig", null, Vec3d(0.0, 0.0, 0.0), 10f, 10f))
        assertNotNull(eOverride)
        assertTrue(eOverride!!.hideFire)
        assertTrue(eOverride.hideNametagBackground)
        assertTrue(eOverride.shadowedNametag)
        assertTrue(eOverride.showOwnNametag)

        val slotOv = runtime.hooks.dispatchContainerSlotOverlay(customTerm, ContainerSlot(0, null))
        assertNotNull(slotOv)
        assertTrue(slotOv!!.cancelSlotRender)
        assertEquals("minecraft:lime_pane", slotOv.overlayItem?.minecraftId)

        val env = runtime.hooks.dispatchVisualEnvironment()
        assertTrue(env.fullBright)
        assertTrue(env.disableFrontCamera)
        assertTrue(env.hideBlockOverlay)
        assertTrue(env.hideRecipeBook)
        assertTrue(env.hideItemCooldowns)
        assertTrue(env.autoSprint)
        assertTrue(env.hideDefaultBlockOutline)
        assertEquals(0.25f, env.firstPersonOffsetX)
        assertEquals(0.5f, env.firstPersonOffsetY)
        assertEquals(-0.25f, env.firstPersonOffsetZ)
        assertEquals(1.75f, env.swingSpeedMultiplier)
        assertTrue(env.disableSwingAnimation)
        assertTrue(env.disableEquipAnimation)

        runtime.disableFeature("w1", "w1.feat")
        assertFalse(runtime.hasParticleHooks())
        assertFalse(runtime.hooks.hasContainerPreRenderHooks())
        assertFalse(runtime.hooks.hasContainerInputHooks())
        assertNull(runtime.hooks.dispatchContainerSlotOverlay(customTerm, ContainerSlot(0, null)))
    }

    @Test
    fun `tiered chat gateway allows wave 1 safe commands while blocking destructive subcommands`() {
        val sent = mutableListOf<String>()
        val gw = TieredChatGateway(
            moduleId = "m",
            permissions = PermissionManifest(chat = setOf("chat.send.safe_commands")),
            localSink = {},
            outgoingSink = { sent.add(it) },
            safeBurstLimit = 50,
        )

        val safeCmds = listOf(
            "/enderchest", "/ec", "/backpack", "/bp", "/storage",
            "/pets", "/wardrobe", "/wd", "/eq", "/equipment",
            "/p invite Alice", "/party list", "/pl", "/chat p", "/secrets",
        )
        for (cmd in safeCmds) {
            gw.sendSafeCommand(cmd)
        }
        assertEquals(safeCmds.size, sent.size)

        val blocked = listOf(
            "/p kick Alice", "/p disband", "/p transfer Alice",
            "/party kick Alice", "/party disband", "/party transfer Alice",
        )
        for (cmd in blocked) {
            assertThrows(DestructiveCommandBlockedException::class.java) {
                gw.sendSafeCommand(cmd)
            }
        }

        assertThrows(CapabilityDeniedException::class.java) {
            gw.sendSafeCommand("/unknowncmd")
        }
    }
}
