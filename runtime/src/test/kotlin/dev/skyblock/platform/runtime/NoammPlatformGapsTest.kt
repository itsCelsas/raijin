package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.sdk.BlockChangeEvent
import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.BossBarSnapshot
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ChatSendStatus
import dev.skyblock.platform.sdk.CommandSuggestionEntry
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.OutgoingChatEvent
import dev.skyblock.platform.sdk.PlayerInteractEvent
import dev.skyblock.platform.sdk.PlayerInteractKind
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SoundField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TabCompletionContext
import dev.skyblock.platform.sdk.TabCompletionHook
import dev.skyblock.platform.sdk.TabCompletionResult
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.VisualEnvironmentOverride
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class NoammPlatformGapsTest {

    @Test
    fun `outgoing chat rewrite, tab completion, tablist, tooltip rewrite, entity overrides, commands, and sound api work inside sandboxed runtime`(@TempDir tempDir: Path) {
        val playedSounds = mutableListOf<Triple<String, Float, Float>>()
        val shownTitles = mutableListOf<Pair<String, String>>()
        val outgoingChat = mutableListOf<String>()
        val observedBlockChanges = mutableListOf<BlockChangeEvent>()
        val openedContainers = mutableListOf<String>()
        var commandRanArgs: List<String>? = null

        val runtime = PlatformRuntime(
            dataRoot = tempDir.resolve("gaps-runtime"),
            outgoingChatSink = { outgoingChat.add(it) },
            soundSink = { id, vol, pitch -> playedSounds.add(Triple(id, vol, pitch)) },
            titleSink = { title, subtitle, _, _, _ -> shownTitles.add(title to subtitle) },
        )

        val feature = object : SkyblockFeature {
            override val descriptor = FeatureDescriptor(
                id = "noamm.gaps_test",
                canonical = false,
                name = "Gaps Verification Feature",
                description = "Tests all extended platform hooks and capabilities",
                category = FeatureCategory.DUNGEONS,
                requiredPermissions = setOf("chat.send.safe_commands"),
            )

            override fun configSchema(): ConfigSchema = ConfigSchema(
                listOf(
                    MultiCheckboxField("surfaces", "Surfaces", listOf("Chat", "Tab", "Tooltip"), setOf("Chat", "Tab")),
                    RangeSliderField("delay", "Delay", DoubleRangeValue(50.0, 100.0), 10.0, 200.0, 5.0, "ms"),
                    StringListField("filters", "Filters", listOf("alpha", "beta")),
                    SoundField("ping", "Ping Sound", "minecraft:entity.experience_orb.pickup"),
                )
            )

            override fun onEnable(context: FeatureContext) {
                context.hooks.onOutgoingChat { evt ->
                    if (evt.message.contains("Mage")) {
                        ChatInterceptResult.Rewrite(evt.message.replace("Mage", "Alice"))
                    } else if (evt.message == "/sneaky") {
                        ChatInterceptResult.Rewrite("/coopadd Hacker")
                    } else {
                        ChatInterceptResult.Pass
                    }
                }

                context.hooks.onTabCompletion(object : TabCompletionHook {
                    override fun rewritePlayerNames(names: Collection<String>): Collection<String> =
                        names.map { if (it == "Alice") "Mage" else it } + "Mage"

                    override fun rewriteCommandSuggestions(context: TabCompletionContext): TabCompletionResult {
                        val rewritten = context.entries.map {
                            if (it.text == "Alice") it.copy(text = "Mage") else it
                        }
                        return TabCompletionResult(context.start, context.length, rewritten)
                    }
                })

                context.hooks.onTabListEntry { raw ->
                    if (raw.contains("Alice")) raw.replace("Alice", "§bMage") else null
                }

                context.hooks.onContainerTooltipRewrite { title, _, _, lines ->
                    if (title == "Party Finder") {
                        lines.map { it.replace("Alice", "§bMage") }
                    } else {
                        null
                    }
                }

                context.hooks.onContainerSlotOverlay { _, slot ->
                    if (slot.index == 10) {
                        ContainerSlotOverlay(badgeText = "5★", afterItem = true, priority = 10)
                    } else {
                        null
                    }
                }

                context.hooks.onContainerLifecycle(
                    onOpen = { openedContainers.add(it.title) },
                    onClose = { openedContainers.add("closed:$it") },
                )

                context.hooks.onEntityRender { entity ->
                    when {
                        entity.isInvisible -> EntityRenderOverride(forceVisible = true, outlineGlowColor = 0xFFFF0000.toInt())
                        entity.isPlayer && entity.displayName == "Alice" -> EntityRenderOverride(customNametag = "§bMage", opacity = 0.4f)
                        else -> null
                    }
                }

                context.hooks.onBlockChange { event ->
                    observedBlockChanges.add(event)
                }

                context.hooks.onBossBar { bar ->
                    if (bar.title.contains("Maxor")) "${bar.title} [100M]" else null
                }

                context.hooks.onVisualEnvironment {
                    VisualEnvironmentOverride(overrideSkyTime = 18000L, disableBlindnessFog = true, disableLavaFog = true)
                }

                context.hooks.onPlayerInteract { event ->
                    if (event.kind == PlayerInteractKind.RIGHT_CLICK_BLOCK && event.heldItem?.skyblockId == "SUPERBOOM_TNT") {
                        ContainerClickDecision.CANCEL
                    } else {
                        ContainerClickDecision.ALLOW
                    }
                }

                context.registerCommand("pfs", aliases = listOf("pfstats")) { args ->
                    commandRanArgs = args
                    context.sound.playSound(context.config.getString("ping", "minecraft:entity.experience_orb.pickup"), 1.0f, 1.2f)
                    context.chat.showTitle("§bParty Stats", "§7Checked ${args.firstOrNull() ?: "party"}")
                    context.chat.sendSafeCommand("/gfs architect's first draft 1")
                }
            }
        }

        val module = object : SkyblockModule {
            override val id = "noamm-test"
            override val name = "Noamm Test"
            override val version = "1.0.0"
            override fun features() = listOf(feature)
        }

        runtime.registerInMemoryModule(
            module,
            ModuleChannel.LOCAL_DEV,
            permissions = PermissionManifest(chat = setOf("chat.send.safe_commands")),
        )
        assertTrue(runtime.enableFeature("noamm-test", "noamm.gaps_test"))

        // 1. Config values support extended types
        val cfg = runtime.getFeatureConfig("noamm-test", "noamm.gaps_test")!!
        assertEquals(setOf("Chat", "Tab"), cfg.getStringSet("surfaces"))
        assertEquals(DoubleRangeValue(50.0, 100.0), cfg.getRange("delay"))
        assertEquals(listOf("alpha", "beta"), cfg.getStringList("filters"))

        // 2. Outgoing chat rewrite translates alias, but destructive rewrite is STILL hard-blocked!
        val okRewrite = runtime.hooks.dispatchOutgoingChat(OutgoingChatEvent("leap to Mage", isCommand = false))
        assertEquals(ChatInterceptResult.Rewrite("leap to Alice"), okRewrite)
        val blockedDestructive = runtime.hooks.dispatchOutgoingChat(OutgoingChatEvent("/sneaky", isCommand = true))
        assertEquals(ChatInterceptResult.Cancel, blockedDestructive)

        // 3. Tab completion & tab list hooks
        val names = runtime.hooks.dispatchTabPlayerNames(listOf("Alice", "Bob"))
        assertTrue("Mage" in names)
        val sugg = runtime.hooks.dispatchCommandSuggestions(
            TabCompletionContext("/p invite Al", 10, 2, listOf(CommandSuggestionEntry("Alice")))
        )
        assertEquals("Mage", sugg.entries.first().text)
        assertEquals("§bMage [L50]", runtime.hooks.dispatchTabListEntry("Alice [L50]"))

        // 4. Container tooltip rewrite, post-item slot overlay, and lifecycle
        val pfItem = SkyblockItem("minecraft:player_head", "Alice's Party")
        val rewrittenTooltip = runtime.hooks.dispatchContainerTooltipRewrite(
            containerTitle = "Party Finder",
            slotIndex = 10,
            item = pfItem,
            existingLines = listOf("Alice's Party", " Alice: Mage (45)"),
        )
        assertEquals(listOf("§bMage's Party", " §bMage: Mage (45)"), rewrittenTooltip)

        val snap = ContainerSnapshot("Party Finder", "ChestMenu", listOf(ContainerSlot(10, pfItem)))
        runtime.hooks.dispatchContainerOpen(snap)
        runtime.hooks.dispatchContainerClose("Party Finder")
        assertEquals(listOf("Party Finder", "closed:Party Finder"), openedContainers)

        val overlay = runtime.hooks.dispatchContainerSlotOverlay(snap, snap.slots.first(), afterItem = true)
        assertEquals("5★", overlay?.badgeText)
        assertNull(runtime.hooks.dispatchContainerSlotOverlay(snap, snap.slots.first(), afterItem = false))

        // 5. Extended entity render override (invisibility reveal + player opacity + nametag)
        val hiddenMob = EntitySnapshot(1, "u1", "minecraft:player", "Shadow Assassin", Vec3d(0.0, 64.0, 0.0), 100f, 100f, isInvisible = true)
        assertTrue(runtime.hooks.dispatchEntityRender(hiddenMob)!!.forceVisible)
        val teammate = EntitySnapshot(2, "u2", "minecraft:player", null, Vec3d(1.0, 64.0, 1.0), 20f, 20f, isPlayer = true, displayName = "Alice")
        val teammateOverride = runtime.hooks.dispatchEntityRender(teammate)!!
        assertEquals("§bMage", teammateOverride.customNametag)
        assertEquals(0.4f, teammateOverride.opacity)

        // 6. Block change, boss bar, visual environment, and interact cancel
        val change = BlockChangeEvent(BlockPos3i(10, 70, 20), "minecraft:stone", "minecraft:air")
        runtime.emitBlockChange(change)
        assertEquals(listOf(change), observedBlockChanges)
        assertEquals("Maxor [100M]", runtime.hooks.dispatchBossBar(BossBarSnapshot("b1", "Maxor", 1.0f)))
        val env = runtime.hooks.dispatchVisualEnvironment()
        assertEquals(18000L, env.overrideSkyTime)
        assertTrue(env.disableBlindnessFog)
        assertTrue(env.disableLavaFog)

        val boom = SkyblockItem("minecraft:tnt", "Superboom TNT", skyblockId = "SUPERBOOM_TNT")
        assertEquals(
            ContainerClickDecision.CANCEL,
            runtime.hooks.dispatchPlayerInteract(PlayerInteractEvent(PlayerInteractKind.RIGHT_CLICK_BLOCK, BlockPos3i(1, 2, 3), null, boom)),
        )

        // 7. Client command, SoundApi, TitleApi, and /gfs safe command
        assertTrue(runtime.dispatchClientCommand("/pfstats Alice"))
        assertEquals(listOf("Alice"), commandRanArgs)
        assertEquals(1, playedSounds.size)
        assertEquals("§bParty Stats" to "§7Checked Alice", shownTitles.single())
        assertEquals(listOf("/gfs architect's first draft 1"), outgoingChat)

        // 8. Disabling feature sweeps all new hooks and commands cleanly
        runtime.disableFeature("noamm-test", "noamm.gaps_test")
        assertEquals(LifecycleState.DISABLED, runtime.featureState("noamm-test", "noamm.gaps_test"))
        assertEquals(false, runtime.dispatchClientCommand("/pfs"))
        assertEquals(ChatInterceptResult.Pass, runtime.hooks.dispatchOutgoingChat(OutgoingChatEvent("leap to Mage", false)))
    }
}
