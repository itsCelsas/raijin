package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.sdk.EntityCustomNameUpdateEvent
import dev.skyblock.platform.sdk.EntityEquipmentUpdateEvent
import dev.skyblock.platform.sdk.EntityLeaveWorldEvent
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.PlayerSnapshot
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SkyblockStateSnapshot
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.WorldSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class SkyhanniBatch2RuntimeTest {

    @Test
    fun `dispatchHudWidgetClick routes topmost visible widget with unscaled local coords and crash isolation`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("hud-click-runtime"))
        val clicks = mutableListOf<String>()

        val module = object : SkyblockModule {
            override val id = "hud-click-mod"
            override val name = "HUD Click Mod"
            override val version = "1.0.0"
            override fun features() = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "hud.bottom",
                        canonical = false,
                        name = "Bottom Widget",
                        description = "Bottom clickable widget",
                        category = FeatureCategory.SLAYERS,
                    )
                    override fun onEnable(context: FeatureContext) {
                        context.registerHudWidget(object : HudWidget {
                            override val anchorKey = "slayer.bottom"
                            override val displayName = "Bottom"
                            override val defaultX = 100.0
                            override val defaultY = 50.0
                            override val baseWidth = 100
                            override val baseHeight = 40
                            override fun render(ctx: HudRenderContext2D, previewMode: Boolean) = Unit
                            override fun onClick(localX: Double, localY: Double, button: Int): Boolean {
                                clicks.add("bottom:${localX.toInt()},${localY.toInt()},$button")
                                return true
                            }
                        })
                    }
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "hud.top",
                        canonical = false,
                        name = "Top Widget",
                        description = "Top overlapping widget",
                        category = FeatureCategory.SLAYERS,
                    )
                    override fun onEnable(context: FeatureContext) {
                        context.registerHudWidget(object : HudWidget {
                            override val anchorKey = "slayer.top"
                            override val displayName = "Top"
                            override val defaultX = 100.0
                            override val defaultY = 50.0
                            override val baseWidth = 100
                            override val baseHeight = 40
                            override fun render(ctx: HudRenderContext2D, previewMode: Boolean) = Unit
                            override fun onClick(localX: Double, localY: Double, button: Int): Boolean {
                                clicks.add("top:${localX.toInt()},${localY.toInt()},$button")
                                return button == 0
                            }
                        })
                    }
                },
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "hud.crasher",
                        canonical = false,
                        name = "Crashing Widget",
                        description = "Throws inside onClick",
                        category = FeatureCategory.SLAYERS,
                    )
                    override fun onEnable(context: FeatureContext) {
                        context.registerHudWidget(object : HudWidget {
                            override val anchorKey = "slayer.crasher"
                            override val displayName = "Crasher"
                            override val defaultX = 400.0
                            override val defaultY = 200.0
                            override val baseWidth = 60
                            override val baseHeight = 20
                            override fun render(ctx: HudRenderContext2D, previewMode: Boolean) = Unit
                            override fun onClick(localX: Double, localY: Double, button: Int): Boolean {
                                error("boom inside widget click")
                            }
                        })
                    }
                },
            )
        }

        runtime.registerInMemoryModule(module, ModuleChannel.LOCAL_DEV)
        assertTrue(runtime.enableFeature("hud-click-mod", "hud.bottom"))
        assertTrue(runtime.enableFeature("hud-click-mod", "hud.top"))
        assertTrue(runtime.enableFeature("hud-click-mod", "hud.crasher"))

        // Scale top widget by 2x -> clicking (140, 70) maps to local (20, 10)
        runtime.updateHudAnchor(HudAnchor("slayer.top", x = 100.0, y = 50.0, scale = 2.0, visible = true))
        assertTrue(runtime.dispatchHudWidgetClick(140.0, 70.0, 0, 1280, 720))
        assertEquals(listOf("top:20,10,0"), clicks)

        // Top widget returns false for button=1, so click falls through to bottom widget at scale 1x -> (40, 20)
        clicks.clear()
        assertTrue(runtime.dispatchHudWidgetClick(140.0, 70.0, 1, 1280, 720))
        assertEquals(listOf("top:20,10,1", "bottom:40,20,1"), clicks)

        // Hidden top widget is skipped
        clicks.clear()
        runtime.updateHudAnchor(HudAnchor("slayer.top", x = 100.0, y = 50.0, scale = 2.0, visible = false))
        assertTrue(runtime.dispatchHudWidgetClick(140.0, 70.0, 0, 1280, 720))
        assertEquals(listOf("bottom:40,20,0"), clicks)

        // Click outside all widgets returns false
        assertFalse(runtime.dispatchHudWidgetClick(5.0, 5.0, 0, 1280, 720))

        // Crashing widget is isolated by FeatureBoundary without throwing to host
        assertFalse(runtime.dispatchHudWidgetClick(410.0, 205.0, 0, 1280, 720))
        assertEquals(LifecycleState.CRASHED_PAUSED, runtime.featureState("hud-click-mod", "hud.crasher"))
    }

    @Test
    fun `entity packet subscriptions and line of sight delegate cleanly and sweep on disable`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("entity-events-runtime"))
        val names = mutableListOf<EntityCustomNameUpdateEvent>()
        val equips = mutableListOf<EntityEquipmentUpdateEvent>()
        val leaves = mutableListOf<EntityLeaveWorldEvent>()
        var losTargetSeen: Vec3d? = null
        var featureDataProvider: dev.skyblock.platform.sdk.SkyblockDataProvider? = null

        runtime.skyblockDataHub.liveLineOfSightLookup = { _, to ->
            losTargetSeen = to
            to.y >= 64.0
        }
        runtime.skyblockDataHub.updateSnapshot(
            SkyblockStateSnapshot(
                world = WorldSnapshot(playerPosition = Vec3d(0.0, 64.0, 0.0)),
                player = PlayerSnapshot(eyePosition = Vec3d(0.0, 65.62, 0.0)),
            )
        )

        val module = object : SkyblockModule {
            override val id = "entity-pkt-mod"
            override val name = "Entity Packet Mod"
            override val version = "1.0.0"
            override fun features() = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "slayer.events",
                        canonical = false,
                        name = "Slayer Packet Events",
                        description = "Tests entity metadata, equipment, leave, and LoS",
                        category = FeatureCategory.SLAYERS,
                    )
                    override fun onEnable(context: FeatureContext) {
                        featureDataProvider = context.skyblockData
                        context.skyblockData.subscribeEntityCustomNameUpdate { names.add(it) }
                        context.skyblockData.subscribeEntityEquipmentUpdate { equips.add(it) }
                        context.skyblockData.subscribeEntityLeaveWorld { leaves.add(it) }
                    }
                }
            )
        }

        assertFalse(runtime.skyblockDataHub.hasEntityCustomNameListeners())
        assertFalse(runtime.skyblockDataHub.hasEntityEquipmentListeners())
        assertFalse(runtime.skyblockDataHub.hasEntityLeaveWorldListeners())

        runtime.registerInMemoryModule(module, ModuleChannel.LOCAL_DEV)
        assertTrue(runtime.enableFeature("entity-pkt-mod", "slayer.events"))

        assertTrue(runtime.skyblockDataHub.hasEntityCustomNameListeners())
        assertTrue(runtime.skyblockDataHub.hasEntityEquipmentListeners())
        assertTrue(runtime.skyblockDataHub.hasEntityLeaveWorldListeners())

        val nameEv = EntityCustomNameUpdateEvent(101, "minecraft:armor_stand", Vec3d(1.0, 64.0, 2.0), "2.1s 6 hits", "§6§l2.1s §c§l6 hits")
        val equipEv = EntityEquipmentUpdateEvent(102, "minecraft:armor_stand", Vec3d(2.0, 64.0, 3.0), "head", SkyblockItem("minecraft:player_head", "Skull"))
        val leaveEv = EntityLeaveWorldEvent(103, "minecraft:enderman", Vec3d(3.0, 64.0, 4.0))

        runtime.emitEntityCustomNameUpdate(nameEv)
        runtime.emitEntityEquipmentUpdate(equipEv)
        runtime.emitEntityLeaveWorld(leaveEv)

        assertEquals(listOf(nameEv), names)
        assertEquals(listOf(equipEv), equips)
        assertEquals(listOf(leaveEv), leaves)

        // Line-of-sight delegates cleanly through feature-scoped wrapper
        val scopedData = featureDataProvider!!
        assertTrue(scopedData.canPlayerSee(Vec3d(10.0, 66.0, 0.0)))
        assertEquals(Vec3d(10.0, 66.0, 0.0), losTargetSeen)
        assertFalse(scopedData.canPlayerSee(Vec3d(10.0, 60.0, 0.0)))

        // Disabling sweeps all 3 subscriptions
        runtime.disableFeature("entity-pkt-mod", "slayer.events")
        assertFalse(runtime.skyblockDataHub.hasEntityCustomNameListeners())
        assertFalse(runtime.skyblockDataHub.hasEntityEquipmentListeners())
        assertFalse(runtime.skyblockDataHub.hasEntityLeaveWorldListeners())
    }
}
