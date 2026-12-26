package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ChatSendStatus
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.DestructiveCommandBlockedException
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.PlayerInteractEvent
import dev.skyblock.platform.sdk.PlayerInteractKind
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.TitleEvent
import dev.skyblock.platform.sdk.TitleKind
import dev.skyblock.platform.sdk.Vec3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class SkyhanniBatch1RuntimeTest {

    @Test
    fun `safe command allowlist permits rng and stats while keeping destructive commands blocked`() {
        val sent = mutableListOf<String>()
        val gateway = TieredChatGateway(
            moduleId = "skyhanni-slayer",
            permissions = PermissionManifest(chat = setOf("chat.send.safe_commands", "chat.send.high_risk")),
            localSink = {},
            outgoingSink = { sent.add(it) },
        )

        assertEquals(ChatSendStatus.SENT, gateway.sendSafeCommand("/rng slayer blaze").status)
        assertEquals(ChatSendStatus.SENT, gateway.sendSafeCommand("/stats").status)
        assertEquals(listOf("/rng slayer blaze", "/stats"), sent)

        assertThrows(DestructiveCommandBlockedException::class.java) {
            gateway.sendHighRiskCommandOrChat("/coopadd Scammer")
        }
        assertThrows(DestructiveCommandBlockedException::class.java) {
            gateway.sendSafeCommand("/salvage")
        }
    }

    @Test
    fun `formatted title intercept, attack entity interact, and tint opacity merge work end-to-end`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("batch1-runtime"))
        val observedFormattedTitles = mutableListOf<String>()
        val attackedTargets = mutableListOf<Int>()

        val module = object : SkyblockModule {
            override val id = "skyhanni-batch1-test"
            override val name = "SkyHanni Batch 1 Test"
            override val version = "1.0.0"
            override fun features() = listOf(
                object : SkyblockFeature {
                    override val descriptor = FeatureDescriptor(
                        id = "slayer.batch1",
                        canonical = false,
                        name = "Slayer Batch 1",
                        description = "Tests title formattedText, ATTACK_ENTITY, and tint/opacity",
                        category = FeatureCategory.SLAYERS,
                    )

                    override fun onEnable(context: FeatureContext) {
                        context.hooks.onTitleOrActionBar { event ->
                            observedFormattedTitles.add(event.formattedText)
                            when {
                                event.formattedText == "§e§lAURIC" -> ChatInterceptResult.Cancel
                                event.formattedText == "§8§lASHEN" -> ChatInterceptResult.Rewrite("§f§lSPIRIT")
                                else -> ChatInterceptResult.Pass
                            }
                        }
                        context.hooks.onTitleOrActionBar { event ->
                            if (event.formattedText == "§f§lSPIRIT") {
                                observedFormattedTitles.add("chained:${event.formattedText}")
                            }
                            ChatInterceptResult.Pass
                        }
                        context.hooks.onPlayerInteract { event ->
                            if (event.kind == PlayerInteractKind.ATTACK_ENTITY) {
                                event.targetEntity?.let { attackedTargets.add(it.entityId) }
                                if (event.heldItem?.skyblockId == "BLOCKED_SLAYER_SWORD") {
                                    ContainerClickDecision.CANCEL
                                } else {
                                    ContainerClickDecision.ALLOW
                                }
                            } else {
                                ContainerClickDecision.ALLOW
                            }
                        }
                        context.hooks.onEntityRender { entity ->
                            if (entity.carriedBlockId == "minecraft:beacon") {
                                EntityRenderOverride(tintColor = 0xFFFF3333.toInt(), opacity = 0.6f)
                            } else {
                                null
                            }
                        }
                    }
                }
            )
        }

        runtime.registerInMemoryModule(module, ModuleChannel.LOCAL_DEV)
        assertTrue(runtime.enableFeature("skyhanni-batch1-test", "slayer.batch1"))

        assertEquals(
            ChatInterceptResult.Cancel,
            runtime.hooks.dispatchTitle(TitleEvent(TitleKind.TITLE, "AURIC", "§e§lAURIC")),
        )
        assertEquals(
            ChatInterceptResult.Rewrite("§f§lSPIRIT"),
            runtime.hooks.dispatchTitle(TitleEvent(TitleKind.TITLE, "ASHEN", "§8§lASHEN")),
        )
        assertTrue("§e§lAURIC" in observedFormattedTitles)
        assertTrue("chained:§f§lSPIRIT" in observedFormattedTitles)

        val boss = EntitySnapshot(
            entityId = 77,
            uuid = "u-77",
            entityType = "minecraft:enderman",
            customName = "Voidgloom Seraph",
            position = Vec3d(0.0, 64.0, 0.0),
            health = 5000f,
            maxHealth = 10000f,
            carriedBlockId = "minecraft:beacon",
            isGlowing = true,
        )
        val allowResult = runtime.hooks.dispatchPlayerInteract(
            PlayerInteractEvent(
                kind = PlayerInteractKind.ATTACK_ENTITY,
                targetEntity = boss,
                heldItem = SkyblockItem("minecraft:diamond_sword", "Atomsplit Katana", skyblockId = "ATOMSPLIT_KATANA"),
            )
        )
        assertEquals(ContainerClickDecision.ALLOW, allowResult)

        val cancelResult = runtime.hooks.dispatchPlayerInteract(
            PlayerInteractEvent(
                kind = PlayerInteractKind.ATTACK_ENTITY,
                targetEntity = boss,
                heldItem = SkyblockItem("minecraft:diamond_sword", "Blocked", skyblockId = "BLOCKED_SLAYER_SWORD"),
            )
        )
        assertEquals(ContainerClickDecision.CANCEL, cancelResult)
        assertEquals(listOf(77, 77), attackedTargets)

        val override = runtime.hooks.dispatchEntityRender(boss)!!
        assertEquals(0xFFFF3333.toInt(), override.tintColor)
        assertEquals(0.6f, override.opacity)
    }
}
