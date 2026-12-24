package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.BlockChangeEvent
import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SoundEvent
import dev.skyblock.platform.sdk.SoundInterceptResult
import dev.skyblock.platform.sdk.TitleEvent
import dev.skyblock.platform.sdk.TitleKind
import dev.skyblock.platform.sdk.VanillaHudElement
import dev.skyblock.platform.sdk.VanillaHudOverride
import dev.skyblock.platform.sdk.Vec3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class HostMixinBridgeSafetyTest {

    private fun testModule(id: String, onEnableBlock: (FeatureContext) -> Unit): SkyblockModule = object : SkyblockModule {
        override val id = id
        override val name = id
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "$id.feat",
                    canonical = false,
                    name = "Test Feature",
                    description = "Mixin safety test feature",
                    category = FeatureCategory.DUNGEONS,
                )

                override fun onEnable(context: FeatureContext) {
                    onEnableBlock(context)
                }
            }
        )
    }

    @Test
    fun `bridge returns false for all hook presence checks before runtime init and when zero hooks are registered`(@TempDir tempDir: Path) {
        val uninitialized = HostMixinBridge { null }
        assertFalse(uninitialized.hasEntityRenderHooks())
        assertFalse(uninitialized.hasContainerLifecycleHooks())
        assertFalse(uninitialized.hasContainerTooltipRewriteHooks())
        assertFalse(uninitialized.hasContainerTooltipAppendHooks())
        assertFalse(uninitialized.hasContainerSlotOverlayHooks())
        assertFalse(uninitialized.hasContainerClickHooks())
        assertFalse(uninitialized.hasScreenRenderHooks())
        assertFalse(uninitialized.hasSoundHooks())
        assertFalse(uninitialized.hasOutgoingChatHooks())
        assertFalse(uninitialized.hasClientCommands())
        assertFalse(uninitialized.hasTabCompletionHooks())
        assertFalse(uninitialized.hasTabListEntryHooks())
        assertFalse(uninitialized.hasTitleHooks())
        assertFalse(uninitialized.hasVanillaHudHooks())
        assertFalse(uninitialized.hasBlockChangeListeners())

        val runtime = PlatformRuntime(tempDir.resolve("empty-hooks"))
        val bridge = HostMixinBridge { runtime }
        assertFalse(bridge.hasEntityRenderHooks())
        assertFalse(bridge.hasContainerLifecycleHooks())
        assertFalse(bridge.hasContainerTooltipRewriteHooks())
        assertFalse(bridge.hasContainerTooltipAppendHooks())
        assertFalse(bridge.hasContainerSlotOverlayHooks())
        assertFalse(bridge.hasContainerClickHooks())
        assertFalse(bridge.hasScreenRenderHooks())
        assertFalse(bridge.hasSoundHooks())
        assertFalse(bridge.hasOutgoingChatHooks())
        assertFalse(bridge.hasClientCommands())
        assertFalse(bridge.hasTabCompletionHooks())
        assertFalse(bridge.hasTabListEntryHooks())
        assertFalse(bridge.hasTitleHooks())
        assertFalse(bridge.hasVanillaHudHooks())
        assertFalse(bridge.hasBlockChangeListeners())

        val supplierCalls = AtomicInteger(0)
        assertNull(
            bridge.evaluateEntityRender {
                supplierCalls.incrementAndGet()
                EntitySnapshot(1, "u1", "minecraft:armor_stand", "Hidden", Vec3d(0.0, 0.0, 0.0), 0f, 0f, isInvisible = true)
            }
        )
        assertEquals(0, supplierCalls.get(), "Entity snapshot supplier must not run when zero EntityRenderHooks are registered")
    }

    @Test
    fun `entity render evaluation blocks infinite re-entrancy when snapshot builder queries isInvisible`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("reentrant-entity"))
        val bridge = HostMixinBridge { runtime }
        val hookInvocations = AtomicInteger(0)

        runtime.registerInMemoryModule(
            testModule("reentrant-mod") { ctx ->
                ctx.hooks.onEntityRender { entity ->
                    hookInvocations.incrementAndGet()
                    if (entity.isInvisible) {
                        EntityRenderOverride(forceVisible = true, outlineGlowColor = 0xFF00FF00.toInt())
                    } else {
                        null
                    }
                }
            },
            ModuleChannel.LOCAL_DEV,
        )
        assertTrue(runtime.enableFeature("reentrant-mod", "reentrant-mod.feat"))
        assertTrue(bridge.hasEntityRenderHooks())

        // Simulate Entity.isInvisible() -> EntityMixin.onInvisible() -> parseEntity() -> Entity.isInvisible()
        lateinit var simulatedIsInvisible: () -> Boolean
        simulatedIsInvisible = {
            val vanillaInvisible = true
            val override = bridge.evaluateEntityRender {
                // Inside parseEntity, reading e.isInvisible re-enters simulatedIsInvisible!
                val observedInvisible = bridge.entityRenderGate.withSuppressed {
                    simulatedIsInvisible()
                }
                EntitySnapshot(
                    entityId = 42,
                    uuid = "entity-42",
                    entityType = "minecraft:player",
                    customName = "Shadow Assassin",
                    position = Vec3d(1.0, 64.0, 2.0),
                    health = 100f,
                    maxHealth = 100f,
                    isInvisible = observedInvisible,
                )
            }
            if (override != null && override.forceVisible) false else vanillaInvisible
        }

        val visibleResult = simulatedIsInvisible()
        assertFalse(visibleResult, "Force-visible override must flip invisible entity to visible without StackOverflowError")
        assertEquals(1, hookInvocations.get(), "Hook must execute exactly once without re-entering")
        assertFalse(bridge.entityRenderGate.isActive(), "Re-entrancy gate must be released after evaluation")

        // Even if a caller directly calls evaluateEntityRender nested inside itself (without withSuppressed),
        // it must short-circuit cleanly instead of recursing forever.
        val nestedResult = bridge.evaluateEntityRender {
            assertNull(
                bridge.evaluateEntityRender {
                    error("Nested evaluateEntityRender supplier must never run")
                }
            )
            EntitySnapshot(43, "u43", "minecraft:zombie", null, Vec3d(0.0, 0.0, 0.0), 20f, 20f, isInvisible = true)
        }
        assertNotNull(nestedResult)
        assertTrue(nestedResult!!.forceVisible)
        assertFalse(bridge.entityRenderGate.isActive())
    }

    @Test
    fun `re-entrancy gate recovers cleanly on exception and suppresses nested entity hook calls during snapshot parsing`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("exception-recovery"))
        val bridge = HostMixinBridge { runtime }

        runtime.registerInMemoryModule(
            testModule("exc-mod") { ctx ->
                ctx.hooks.onEntityRender { EntityRenderOverride(forceVisible = true) }
            },
            ModuleChannel.LOCAL_DEV,
        )
        assertTrue(runtime.enableFeature("exc-mod", "exc-mod.feat"))

        var threw = false
        try {
            bridge.evaluateEntityRender {
                throw IllegalStateException("Simulated parser failure")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertFalse(bridge.entityRenderGate.isActive(), "Gate must be cleared in finally after exception")

        // Subsequent call must still work normally
        val ok = bridge.evaluateEntityRender {
            EntitySnapshot(1, "u1", "minecraft:pig", null, Vec3d(0.0, 0.0, 0.0), 10f, 10f)
        }
        assertNotNull(ok)
        assertTrue(ok!!.forceVisible)
    }

    @Test
    fun `sound, title, outgoing chat, tab list, and block change bridges enforce re-entrancy guards and presence flags`(@TempDir tempDir: Path) {
        val runtime = PlatformRuntime(tempDir.resolve("all-bridges"))
        val bridge = HostMixinBridge { runtime }
        val soundCalls = AtomicInteger(0)
        val titleCalls = AtomicInteger(0)
        val chatCalls = AtomicInteger(0)
        val tabCalls = AtomicInteger(0)
        val blockCalls = AtomicInteger(0)

        runtime.registerInMemoryModule(
            testModule("all-hooks") { ctx ->
                ctx.hooks.onSound { evt ->
                    soundCalls.incrementAndGet()
                    // Re-entrant playSound inside a SoundInterceptHook must not recurse
                    val nested = bridge.dispatchSound(evt)
                    assertEquals(SoundInterceptResult.Pass, nested)
                    SoundInterceptResult.Cancel
                }
                ctx.hooks.onTitleOrActionBar { evt ->
                    titleCalls.incrementAndGet()
                    assertEquals(ChatInterceptResult.Pass, bridge.dispatchTitle(evt))
                    ChatInterceptResult.Rewrite("Rewritten:${evt.text}")
                }
                ctx.hooks.onOutgoingChat { evt ->
                    chatCalls.incrementAndGet()
                    assertEquals(ChatInterceptResult.Pass, bridge.dispatchOutgoingChat(evt.message, evt.isCommand))
                    ChatInterceptResult.Rewrite("rewritten")
                }
                ctx.hooks.onTabListEntry { raw ->
                    tabCalls.incrementAndGet()
                    assertEquals(raw, bridge.dispatchTabListEntry(raw))
                    "styled:$raw"
                }
                ctx.hooks.onBlockChange { evt ->
                    blockCalls.incrementAndGet()
                    bridge.dispatchBlockChange(evt)
                }
                ctx.hooks.onVanillaHud { elem ->
                    if (elem == VanillaHudElement.SCOREBOARD) VanillaHudOverride(hide = true) else null
                }
                ctx.hooks.onContainerSlotOverlay { _, _ ->
                    ContainerSlotOverlay(badgeText = "X")
                }
                ctx.hooks.onContainerClick { ContainerClickDecision.CANCEL }
                ctx.hooks.onContainerLifecycle(onOpen = {}, onClose = {})
                ctx.hooks.onContainerTooltip { _, _ -> listOf("extra") }
                ctx.hooks.onContainerTooltipRewrite { _, _, _, lines -> lines }
                ctx.hooks.onScreenRender { _, _, _, _ -> }
                ctx.hooks.onTabCompletion(object : dev.skyblock.platform.sdk.TabCompletionHook {})
                ctx.registerCommand("ping") {}
            },
            ModuleChannel.LOCAL_DEV,
        )
        assertTrue(runtime.enableFeature("all-hooks", "all-hooks.feat"))

        assertTrue(bridge.hasSoundHooks())
        assertTrue(bridge.hasTitleHooks())
        assertTrue(bridge.hasOutgoingChatHooks())
        assertTrue(bridge.hasTabListEntryHooks())
        assertTrue(bridge.hasBlockChangeListeners())
        assertTrue(bridge.hasVanillaHudHooks())
        assertTrue(bridge.hasContainerSlotOverlayHooks())
        assertTrue(bridge.hasContainerClickHooks())
        assertTrue(bridge.hasContainerLifecycleHooks())
        assertTrue(bridge.hasContainerTooltipAppendHooks())
        assertTrue(bridge.hasContainerTooltipRewriteHooks())
        assertTrue(bridge.hasScreenRenderHooks())
        assertTrue(bridge.hasTabCompletionHooks())
        assertTrue(bridge.hasClientCommands())

        assertEquals(SoundInterceptResult.Cancel, bridge.dispatchSound(SoundEvent("minecraft:note.pling", 1f, 1f, Vec3d(0.0, 0.0, 0.0))))
        assertEquals(1, soundCalls.get())

        assertEquals(ChatInterceptResult.Rewrite("Rewritten:Hello"), bridge.dispatchTitle(TitleEvent(TitleKind.TITLE, "Hello")))
        assertEquals(1, titleCalls.get())

        assertEquals(ChatInterceptResult.Rewrite("rewritten"), bridge.dispatchOutgoingChat("hi", false))
        assertEquals(1, chatCalls.get())

        assertEquals("styled:Alice", bridge.dispatchTabListEntry("Alice"))
        assertEquals(1, tabCalls.get())

        bridge.dispatchBlockChange(BlockChangeEvent(BlockPos3i(1, 2, 3), "minecraft:stone", "minecraft:air"))
        assertEquals(1, blockCalls.get())

        // Disabling feature flips all presence flags back to false
        runtime.disableFeature("all-hooks", "all-hooks.feat")
        assertFalse(bridge.hasSoundHooks())
        assertFalse(bridge.hasTitleHooks())
        assertFalse(bridge.hasOutgoingChatHooks())
        assertFalse(bridge.hasTabListEntryHooks())
        assertFalse(bridge.hasBlockChangeListeners())
        assertFalse(bridge.hasVanillaHudHooks())
        assertFalse(bridge.hasContainerSlotOverlayHooks())
        assertFalse(bridge.hasContainerClickHooks())
        assertFalse(bridge.hasContainerLifecycleHooks())
        assertFalse(bridge.hasContainerTooltipAppendHooks())
        assertFalse(bridge.hasContainerTooltipRewriteHooks())
        assertFalse(bridge.hasScreenRenderHooks())
        assertFalse(bridge.hasTabCompletionHooks())
        assertFalse(bridge.hasClientCommands())
    }

    @Test
    fun `resolveEntityDisplayName prefers player name, then custom name, then entity type description without invoking Entity getDisplayName`() {
        assertEquals("Notch", FabricSkyblockStateParser.resolveEntityDisplayName(isPlayer = true, playerName = "Notch", customName = "Custom", typeDescription = "Player"))
        assertEquals("Shadow Assassin", FabricSkyblockStateParser.resolveEntityDisplayName(isPlayer = false, playerName = null, customName = "Shadow Assassin", typeDescription = "Zombie"))
        assertEquals("Zombie", FabricSkyblockStateParser.resolveEntityDisplayName(isPlayer = false, playerName = null, customName = null, typeDescription = "Zombie"))
        assertEquals("Armor Stand", FabricSkyblockStateParser.resolveEntityDisplayName(isPlayer = false, playerName = null, customName = "", typeDescription = "Armor Stand"))
    }
}
