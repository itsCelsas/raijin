package dev.skyblock.platform.runtime

import dev.skyblock.platform.sdk.BlockHighlightHook
import dev.skyblock.platform.sdk.BlockHighlightOverlay
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerClickEvent
import dev.skyblock.platform.sdk.ContainerClickHook
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSlotOverlayHook
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.ContainerTooltipHook
import dev.skyblock.platform.sdk.EntityRenderHook
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.GuiInputHook
import dev.skyblock.platform.sdk.GuiKeyScrollEvent
import dev.skyblock.platform.sdk.HookRegistry
import dev.skyblock.platform.sdk.IncomingChatHook
import dev.skyblock.platform.sdk.ResourceHandle
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SoundEvent
import dev.skyblock.platform.sdk.SoundInterceptHook
import dev.skyblock.platform.sdk.SoundInterceptResult
import dev.skyblock.platform.sdk.TitleActionBarHook
import dev.skyblock.platform.sdk.TitleEvent
import dev.skyblock.platform.sdk.VanillaHudElement
import dev.skyblock.platform.sdk.VanillaHudHook
import dev.skyblock.platform.sdk.VanillaHudOverride
import dev.skyblock.platform.sdk.WorldSnapshot
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Host-owned intercept hook dispatcher executing every callback inside the owning feature's
 * crash isolation [FeatureBoundary].
 */
class HostHookDispatcher(
    private val boundary: FeatureBoundary,
) {
    private data class BoundHook<T>(val key: FeatureKey, val hook: T)

    private val entityHooks = CopyOnWriteArrayList<BoundHook<EntityRenderHook>>()
    private val blockHighlightHooks = CopyOnWriteArrayList<BoundHook<BlockHighlightHook>>()
    private val soundHooks = CopyOnWriteArrayList<BoundHook<SoundInterceptHook>>()
    private val tooltipHooks = CopyOnWriteArrayList<BoundHook<ContainerTooltipHook>>()
    private val slotOverlayHooks = CopyOnWriteArrayList<BoundHook<ContainerSlotOverlayHook>>()
    private val containerClickHooks = CopyOnWriteArrayList<BoundHook<ContainerClickHook>>()
    private val chatHooks = CopyOnWriteArrayList<BoundHook<IncomingChatHook>>()
    private val titleHooks = CopyOnWriteArrayList<BoundHook<TitleActionBarHook>>()
    private val vanillaHudHooks = CopyOnWriteArrayList<BoundHook<VanillaHudHook>>()
    private val guiInputHooks = CopyOnWriteArrayList<BoundHook<GuiInputHook>>()

    fun registryFor(key: FeatureKey, tracker: FeatureResourceTracker): HookRegistry = object : HookRegistry {
        override fun onEntityRender(hook: EntityRenderHook): ResourceHandle =
            register(entityHooks, key, tracker, "entity-hook", hook)

        override fun onBlockHighlight(hook: BlockHighlightHook): ResourceHandle =
            register(blockHighlightHooks, key, tracker, "block-highlight-hook", hook)

        override fun onSound(hook: SoundInterceptHook): ResourceHandle =
            register(soundHooks, key, tracker, "sound-hook", hook)

        override fun onContainerTooltip(hook: ContainerTooltipHook): ResourceHandle =
            register(tooltipHooks, key, tracker, "tooltip-hook", hook)

        override fun onContainerSlotOverlay(hook: ContainerSlotOverlayHook): ResourceHandle =
            register(slotOverlayHooks, key, tracker, "slot-overlay-hook", hook)

        override fun onContainerClick(hook: ContainerClickHook): ResourceHandle =
            register(containerClickHooks, key, tracker, "container-click-hook", hook)

        override fun onIncomingChat(hook: IncomingChatHook): ResourceHandle =
            register(chatHooks, key, tracker, "incoming-chat-hook", hook)

        override fun onTitleOrActionBar(hook: TitleActionBarHook): ResourceHandle =
            register(titleHooks, key, tracker, "title-hook", hook)

        override fun onVanillaHud(hook: VanillaHudHook): ResourceHandle =
            register(vanillaHudHooks, key, tracker, "vanilla-hud-hook", hook)

        override fun onGuiInput(hook: GuiInputHook): ResourceHandle =
            register(guiInputHooks, key, tracker, "gui-input-hook", hook)
    }

    private fun <T> register(
        list: CopyOnWriteArrayList<BoundHook<T>>,
        key: FeatureKey,
        tracker: FeatureResourceTracker,
        kind: String,
        hook: T,
    ): ResourceHandle {
        val entry = BoundHook(key, hook)
        list.add(entry)
        return tracker.track(kind) { list.remove(entry) }
    }

    fun dispatchEntityRender(entity: EntitySnapshot): EntityRenderOverride? {
        var glow: Int? = null
        var tint: Int? = null
        var nametag: String? = null
        for (entry in entityHooks) {
            val res = boundary.execute(entry.key, "entity-render") { entry.hook.evaluate(entity) } ?: continue
            if (res.outlineGlowColor != null) glow = res.outlineGlowColor
            if (res.tintColor != null) tint = res.tintColor
            if (res.customNametag != null) nametag = res.customNametag
        }
        return if (glow != null || tint != null || nametag != null) {
            EntityRenderOverride(glow, tint, nametag)
        } else {
            null
        }
    }

    fun dispatchBlockHighlights(world: WorldSnapshot): List<BlockHighlightOverlay> {
        val all = mutableListOf<BlockHighlightOverlay>()
        for (entry in blockHighlightHooks) {
            val res = boundary.execute(entry.key, "block-highlight") { entry.hook.collectHighlights(world) }
            if (res != null) all.addAll(res)
        }
        return all
    }

    fun dispatchSound(event: SoundEvent): SoundInterceptResult {
        var current: SoundInterceptResult = SoundInterceptResult.Pass
        for (entry in soundHooks) {
            val res = boundary.execute(entry.key, "sound-intercept") { entry.hook.onSound(event) } ?: continue
            when (res) {
                SoundInterceptResult.Cancel -> return SoundInterceptResult.Cancel
                is SoundInterceptResult.Modify -> current = res
                SoundInterceptResult.Pass -> Unit
            }
        }
        return current
    }

    fun dispatchContainerTooltip(item: SkyblockItem, existingLines: List<String>): List<String> {
        val appended = mutableListOf<String>()
        for (entry in tooltipHooks) {
            val extra = boundary.execute(entry.key, "container-tooltip") {
                entry.hook.appendTooltipLines(item, existingLines + appended)
            }
            if (extra != null) appended.addAll(extra)
        }
        return appended
    }

    fun dispatchContainerSlotOverlay(container: ContainerSnapshot, slot: ContainerSlot): ContainerSlotOverlay? {
        var merged: ContainerSlotOverlay? = null
        for (entry in slotOverlayHooks) {
            val res = boundary.execute(entry.key, "slot-overlay") { entry.hook.evaluate(container, slot) } ?: continue
            merged = if (merged == null) {
                res
            } else {
                ContainerSlotOverlay(
                    backgroundColor = res.backgroundColor ?: merged.backgroundColor,
                    borderColor = res.borderColor ?: merged.borderColor,
                    badgeText = res.badgeText ?: merged.badgeText,
                    badgeColor = res.badgeColor,
                )
            }
        }
        return merged
    }

    fun dispatchContainerClick(event: ContainerClickEvent): ContainerClickDecision {
        for (entry in containerClickHooks) {
            val decision = boundary.execute(entry.key, "container-click") { entry.hook.onSlotClick(event) }
            if (decision == ContainerClickDecision.CANCEL) return ContainerClickDecision.CANCEL
        }
        return ContainerClickDecision.ALLOW
    }

    fun dispatchIncomingChat(message: ChatMessage): ChatInterceptResult {
        var currentMsg = message
        var rewritten = false
        for (entry in chatHooks) {
            val res = boundary.execute(entry.key, "incoming-chat") { entry.hook.onIncomingChat(currentMsg) } ?: continue
            when (res) {
                ChatInterceptResult.Cancel -> return ChatInterceptResult.Cancel
                is ChatInterceptResult.Rewrite -> {
                    currentMsg = currentMsg.copy(rawText = res.replacementText, plainText = res.replacementText)
                    rewritten = true
                }
                ChatInterceptResult.Pass -> Unit
            }
        }
        return if (rewritten) ChatInterceptResult.Rewrite(currentMsg.rawText) else ChatInterceptResult.Pass
    }

    fun dispatchTitle(event: TitleEvent): ChatInterceptResult {
        var current = event
        var rewritten = false
        for (entry in titleHooks) {
            val res = boundary.execute(entry.key, "title-intercept") { entry.hook.onTitle(current) } ?: continue
            when (res) {
                ChatInterceptResult.Cancel -> return ChatInterceptResult.Cancel
                is ChatInterceptResult.Rewrite -> {
                    current = current.copy(text = res.replacementText)
                    rewritten = true
                }
                ChatInterceptResult.Pass -> Unit
            }
        }
        return if (rewritten) ChatInterceptResult.Rewrite(current.text) else ChatInterceptResult.Pass
    }

    fun dispatchVanillaHud(element: VanillaHudElement): VanillaHudOverride {
        var hide = false
        var offsetX = 0
        var offsetY = 0
        for (entry in vanillaHudHooks) {
            val res = boundary.execute(entry.key, "vanilla-hud") { entry.hook.evaluate(element) } ?: continue
            if (res.hide) hide = true
            offsetX += res.offsetX
            offsetY += res.offsetY
        }
        return VanillaHudOverride(hide = hide, offsetX = offsetX, offsetY = offsetY)
    }

    fun dispatchGuiInput(event: GuiKeyScrollEvent): Boolean {
        for (entry in guiInputHooks) {
            val handled = boundary.execute(entry.key, "gui-input") { entry.hook.onGuiInput(event) } ?: false
            if (handled) return true
        }
        return false
    }
}
