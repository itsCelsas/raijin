package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.BlockChangeEvent
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerClickEvent
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.GuiKeyScrollEvent
import dev.skyblock.platform.sdk.OutgoingChatEvent
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SoundEvent
import dev.skyblock.platform.sdk.SoundInterceptResult
import dev.skyblock.platform.sdk.TabCompletionContext
import dev.skyblock.platform.sdk.TabCompletionResult
import dev.skyblock.platform.sdk.TitleEvent
import dev.skyblock.platform.sdk.VanillaHudElement
import dev.skyblock.platform.sdk.VanillaHudOverride
import dev.skyblock.platform.sdk.VisualEnvironmentOverride
import net.minecraft.world.entity.Entity

/**
 * Depth-counted per-thread re-entrancy gate for host Mixins and state parsers.
 *
 * - [tryEnter] only acquires the gate when depth is 0 (returns false on re-entry).
 * - [enterSuppressed] / [withSuppressed] unconditionally increments depth so nested
 *   reads (such as reading vanilla [Entity.isInvisible] during snapshot parsing)
 *   bypass Mixin interception without clobbering an outer active guard.
 */
class ReentrancyGate {
    private val depth = ThreadLocal.withInitial { 0 }

    fun isActive(): Boolean = depth.get() > 0

    fun tryEnter(): Boolean {
        if (depth.get() > 0) return false
        depth.set(1)
        return true
    }

    fun enterSuppressed() {
        depth.set(depth.get() + 1)
    }

    fun exit() {
        val next = depth.get() - 1
        depth.set(if (next > 0) next else 0)
    }

    inline fun <T> withSuppressed(block: () -> T): T {
        enterSuppressed()
        return try {
            block()
        } finally {
            exit()
        }
    }
}

/**
 * Fast-path and re-entrancy-guarded bridge between Fabric Mixins and [PlatformRuntime].
 */
class HostMixinBridge(
    private val runtimeProvider: () -> PlatformRuntime?,
) {
    val entityRenderGate = ReentrancyGate()
    val soundGate = ReentrancyGate()
    val titleGate = ReentrancyGate()
    val outgoingChatGate = ReentrancyGate()
    val commandSuggestionsGate = ReentrancyGate()
    val tabListGate = ReentrancyGate()
    val blockChangeGate = ReentrancyGate()

    fun hasEntityRenderHooks(): Boolean = runtimeProvider()?.hooks?.hasEntityRenderHooks() == true
    fun hasContainerLifecycleHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerLifecycleHooks() == true
    fun hasContainerTooltipRewriteHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerTooltipRewriteHooks() == true
    fun hasContainerTooltipAppendHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerTooltipAppendHooks() == true
    fun hasContainerSlotOverlayHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerSlotOverlayHooks() == true
    fun hasContainerClickHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerClickHooks() == true
    fun hasScreenRenderHooks(): Boolean = runtimeProvider()?.hooks?.hasScreenRenderHooks() == true
    fun hasSoundHooks(): Boolean = runtimeProvider()?.hooks?.hasSoundHooks() == true
    fun hasOutgoingChatHooks(): Boolean = runtimeProvider()?.hooks?.hasOutgoingChatHooks() == true
    fun hasClientCommands(): Boolean = runtimeProvider()?.hasClientCommands() == true
    fun hasTabCompletionHooks(): Boolean = runtimeProvider()?.hooks?.hasTabCompletionHooks() == true
    fun hasTabListEntryHooks(): Boolean = runtimeProvider()?.hooks?.hasTabListEntryHooks() == true
    fun hasTitleHooks(): Boolean = runtimeProvider()?.hooks?.hasTitleHooks() == true
    fun hasVanillaHudHooks(): Boolean = runtimeProvider()?.hooks?.hasVanillaHudHooks() == true
    fun hasBlockChangeListeners(): Boolean = runtimeProvider()?.hasBlockChangeListeners() == true

    fun evaluateEntityRender(snapshotSupplier: () -> EntitySnapshot): EntityRenderOverride? {
        val rt = runtimeProvider() ?: return null
        if (!rt.hooks.hasEntityRenderHooks()) return null
        if (!entityRenderGate.tryEnter()) return null
        return try {
            rt.hooks.dispatchEntityRender(snapshotSupplier())
        } finally {
            entityRenderGate.exit()
        }
    }

    fun dispatchEntityRenderFor(entity: Entity): EntityRenderOverride? {
        val rt = runtimeProvider() ?: return null
        if (!rt.hooks.hasEntityRenderHooks()) return null
        if (!entityRenderGate.tryEnter()) return null
        return try {
            rt.hooks.dispatchEntityRender(FabricSkyblockStateParser.parseEntity(entity))
        } finally {
            entityRenderGate.exit()
        }
    }

    fun dispatchEntityRender(entity: EntitySnapshot): EntityRenderOverride? {
        val rt = runtimeProvider() ?: return null
        if (!rt.hooks.hasEntityRenderHooks()) return null
        if (!entityRenderGate.tryEnter()) return null
        return try {
            rt.hooks.dispatchEntityRender(entity)
        } finally {
            entityRenderGate.exit()
        }
    }

    fun dispatchVanillaHud(element: VanillaHudElement): VanillaHudOverride {
        val rt = runtimeProvider() ?: return NO_OP_VANILLA_HUD
        if (!rt.hooks.hasVanillaHudHooks()) return NO_OP_VANILLA_HUD
        return rt.hooks.dispatchVanillaHud(element)
    }

    fun dispatchContainerTooltip(item: SkyblockItem, existing: List<String>): List<String> {
        val rt = runtimeProvider() ?: return emptyList()
        if (!rt.hooks.hasContainerTooltipAppendHooks()) return emptyList()
        return rt.hooks.dispatchContainerTooltip(item, existing)
    }

    fun dispatchContainerTooltipRewrite(
        containerTitle: String,
        slotIndex: Int?,
        item: SkyblockItem,
        existing: List<String>,
    ): List<String> {
        val rt = runtimeProvider() ?: return existing
        if (!rt.hooks.hasContainerTooltipRewriteHooks()) return existing
        return rt.hooks.dispatchContainerTooltipRewrite(containerTitle, slotIndex, item, existing)
    }

    fun dispatchContainerSlotOverlay(
        container: ContainerSnapshot,
        slot: ContainerSlot,
        afterItem: Boolean = false,
    ): ContainerSlotOverlay? {
        val rt = runtimeProvider() ?: return null
        if (!rt.hooks.hasContainerSlotOverlayHooks()) return null
        return rt.hooks.dispatchContainerSlotOverlay(container, slot, afterItem)
    }

    fun dispatchContainerOpen(container: ContainerSnapshot) {
        val rt = runtimeProvider() ?: return
        if (!rt.hooks.hasContainerLifecycleHooks()) return
        rt.hooks.dispatchContainerOpen(container)
    }

    fun dispatchContainerClose(containerTitle: String) {
        val rt = runtimeProvider() ?: return
        if (!rt.hooks.hasContainerLifecycleHooks()) return
        rt.hooks.dispatchContainerClose(containerTitle)
    }

    fun dispatchContainerClick(event: ContainerClickEvent): ContainerClickDecision {
        val rt = runtimeProvider() ?: return ContainerClickDecision.ALLOW
        if (!rt.hooks.hasContainerClickHooks()) return ContainerClickDecision.ALLOW
        return rt.hooks.dispatchContainerClick(event)
    }

    fun dispatchGuiInput(event: GuiKeyScrollEvent): Boolean {
        val rt = runtimeProvider() ?: return false
        if (!rt.hooks.hasGuiInputHooks()) return false
        return rt.hooks.dispatchGuiInput(event)
    }

    fun dispatchSound(event: SoundEvent): SoundInterceptResult {
        val rt = runtimeProvider() ?: return SoundInterceptResult.Pass
        if (!rt.hooks.hasSoundHooks()) return SoundInterceptResult.Pass
        if (!soundGate.tryEnter()) return SoundInterceptResult.Pass
        return try {
            rt.hooks.dispatchSound(event)
        } finally {
            soundGate.exit()
        }
    }

    fun dispatchOutgoingChat(message: String, isCommand: Boolean): ChatInterceptResult {
        val rt = runtimeProvider() ?: return ChatInterceptResult.Pass
        val hasCmds = isCommand && rt.hasClientCommands()
        val hasHooks = rt.hooks.hasOutgoingChatHooks()
        if (!hasCmds && !hasHooks) return ChatInterceptResult.Pass
        if (!outgoingChatGate.tryEnter()) return ChatInterceptResult.Pass
        return try {
            if (hasCmds && rt.dispatchClientCommand(message)) {
                ChatInterceptResult.Cancel
            } else if (hasHooks) {
                rt.hooks.dispatchOutgoingChat(OutgoingChatEvent(message, isCommand))
            } else {
                ChatInterceptResult.Pass
            }
        } finally {
            outgoingChatGate.exit()
        }
    }

    fun dispatchTabPlayerNames(names: Collection<String>): Collection<String> {
        val rt = runtimeProvider() ?: return names
        if (!rt.hooks.hasTabCompletionHooks()) return names
        return rt.hooks.dispatchTabPlayerNames(names)
    }

    fun dispatchCommandSuggestions(context: TabCompletionContext): TabCompletionResult {
        val rt = runtimeProvider() ?: return TabCompletionResult(context.start, context.length, context.entries)
        if (!rt.hooks.hasTabCompletionHooks()) return TabCompletionResult(context.start, context.length, context.entries)
        if (!commandSuggestionsGate.tryEnter()) return TabCompletionResult(context.start, context.length, context.entries)
        return try {
            rt.hooks.dispatchCommandSuggestions(context)
        } finally {
            commandSuggestionsGate.exit()
        }
    }

    fun dispatchTabListEntry(rawEntry: String): String {
        val rt = runtimeProvider() ?: return rawEntry
        if (!rt.hooks.hasTabListEntryHooks()) return rawEntry
        if (!tabListGate.tryEnter()) return rawEntry
        return try {
            rt.hooks.dispatchTabListEntry(rawEntry)
        } finally {
            tabListGate.exit()
        }
    }

    fun dispatchTitle(event: TitleEvent): ChatInterceptResult {
        val rt = runtimeProvider() ?: return ChatInterceptResult.Pass
        if (!rt.hooks.hasTitleHooks()) return ChatInterceptResult.Pass
        if (!titleGate.tryEnter()) return ChatInterceptResult.Pass
        return try {
            rt.hooks.dispatchTitle(event)
        } finally {
            titleGate.exit()
        }
    }

    fun dispatchBlockChange(event: BlockChangeEvent) {
        val rt = runtimeProvider() ?: return
        if (!rt.hasBlockChangeListeners()) return
        if (!blockChangeGate.tryEnter()) return
        try {
            rt.emitBlockChange(event)
        } finally {
            blockChangeGate.exit()
        }
    }

    fun dispatchVisualEnvironment(): VisualEnvironmentOverride {
        val rt = runtimeProvider() ?: return NO_OP_VISUAL_ENV
        if (!rt.hooks.hasVisualEnvironmentHooks()) return NO_OP_VISUAL_ENV
        return rt.hooks.dispatchVisualEnvironment()
    }

    companion object {
        private val NO_OP_VANILLA_HUD = VanillaHudOverride()
        private val NO_OP_VISUAL_ENV = VisualEnvironmentOverride()
    }
}
