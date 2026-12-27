package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.BlockChangeEvent
import dev.skyblock.platform.sdk.BossBarSnapshot
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerClickEvent
import dev.skyblock.platform.sdk.ContainerInputResult
import dev.skyblock.platform.sdk.ContainerScreenRenderResult
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.GuiKeyScrollEvent
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.OutgoingChatEvent
import dev.skyblock.platform.sdk.ParticleEvent
import dev.skyblock.platform.sdk.PlayerInteractEvent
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
    val particleGate = ReentrancyGate()
    val playerInteractGate = ReentrancyGate()
    val entityDataGate = ReentrancyGate()
    val hudClickGate = ReentrancyGate()

    private data class VisualEnvCacheSlot(
        val generation: Long,
        val value: VisualEnvironmentOverride?,
    )

    private val visualEnvSlot = java.util.concurrent.atomic.AtomicReference(VisualEnvCacheSlot(0L, null))

    @Volatile
    private var clientThread: Thread? = null

    /**
     * Zero-boxing, single-lookup primitive Int open-addressing cache for per-frame entity overrides.
     * Uses generation stamping so `clear()` is O(1) without zeroing the array every frame.
     */
    private class EntityOverrideFrameCache {
        private val capacity = 4096 // power of 2
        private val mask = capacity - 1
        private val keys = IntArray(capacity)
        private val stamps = IntArray(capacity)
        private val values = arrayOfNulls<EntityRenderOverride>(capacity)
        private var currentStamp = 1
        private var count = 0

        fun clear() {
            count = 0
            currentStamp++
            if (currentStamp == Int.MAX_VALUE) {
                stamps.fill(0)
                values.fill(null)
                currentStamp = 1
            }
        }

        private fun hash(key: Int): Int = (key * -1640531527) and mask

        fun lookupSlot(entityId: Int): Int {
            var idx = hash(entityId)
            val stamp = currentStamp
            var probes = 0
            while (probes < 16) {
                val s = stamps[idx]
                if (s != stamp) return -1
                if (keys[idx] == entityId) return idx
                idx = (idx + 1) and mask
                probes++
            }
            return -1
        }

        fun valueAt(slot: Int): EntityRenderOverride? = values[slot]

        fun put(entityId: Int, value: EntityRenderOverride?) {
            if (count >= 2048) return
            var idx = hash(entityId)
            val stamp = currentStamp
            var probes = 0
            while (probes < 16) {
                if (stamps[idx] != stamp || keys[idx] == entityId) {
                    if (stamps[idx] != stamp) count++
                    stamps[idx] = stamp
                    keys[idx] = entityId
                    values[idx] = value
                    return
                }
                idx = (idx + 1) and mask
                probes++
            }
        }
    }

    @Volatile
    private var entityCacheFrameId: Long = 0L
    private val entityOverrideFrameCache = EntityOverrideFrameCache()
    @Volatile
    private var entityCacheThread: Thread? = null

    fun refreshVisualEnvironmentCache() {
        clientThread = Thread.currentThread()
        val rt = runtimeProvider()
        val before = visualEnvSlot.get()
        val computed = if (rt != null && rt.hooks.hasVisualEnvironmentHooks()) {
            rt.hooks.dispatchVisualEnvironment()
        } else {
            NO_OP_VISUAL_ENV
        }
        visualEnvSlot.compareAndSet(before, VisualEnvCacheSlot(before.generation, computed))
    }

    fun invalidateVisualEnvironmentCache() {
        while (true) {
            val cur = visualEnvSlot.get()
            if (visualEnvSlot.compareAndSet(cur, VisualEnvCacheSlot(cur.generation + 1L, null))) break
        }
        if (entityCacheThread === Thread.currentThread()) {
            entityOverrideFrameCache.clear()
        } else {
            entityCacheFrameId = 0L
        }
    }

    fun beginRenderFrame() {
        val current = Thread.currentThread()
        clientThread = current
        entityCacheFrameId++
        entityOverrideFrameCache.clear()
        entityCacheThread = current
    }

    fun hasEntityRenderHooks(): Boolean = runtimeProvider()?.hooks?.hasEntityRenderHooks() == true
    fun hasPlayerInteractHooks(): Boolean = runtimeProvider()?.hooks?.hasPlayerInteractHooks() == true
    fun hasBossBarHooks(): Boolean = runtimeProvider()?.hooks?.hasBossBarHooks() == true
    fun hasContainerLifecycleHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerLifecycleHooks() == true
    fun hasContainerTooltipRewriteHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerTooltipRewriteHooks() == true
    fun hasContainerTooltipAppendHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerTooltipAppendHooks() == true
    fun hasContainerSlotOverlayHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerSlotOverlayHooks() == true
    fun hasContainerClickHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerClickHooks() == true
    fun hasContainerPreRenderHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerPreRenderHooks() == true
    fun hasContainerInputHooks(): Boolean = runtimeProvider()?.hooks?.hasContainerInputHooks() == true
    fun hasGuiInputHooks(): Boolean = runtimeProvider()?.hooks?.hasGuiInputHooks() == true
    fun hasScreenRenderHooks(): Boolean = runtimeProvider()?.hooks?.hasScreenRenderHooks() == true
    fun hasSoundHooks(): Boolean = runtimeProvider()?.hooks?.hasSoundHooks() == true
    fun hasParticleHooks(): Boolean = runtimeProvider()?.hooks?.hasParticleHooks() == true
    fun hasOutgoingChatHooks(): Boolean = runtimeProvider()?.hooks?.hasOutgoingChatHooks() == true
    fun hasClientCommands(): Boolean = runtimeProvider()?.hasClientCommands() == true
    fun hasTabCompletionHooks(): Boolean = runtimeProvider()?.hooks?.hasTabCompletionHooks() == true
    fun hasTabListEntryHooks(): Boolean = runtimeProvider()?.hooks?.hasTabListEntryHooks() == true
    fun hasTitleHooks(): Boolean = runtimeProvider()?.hooks?.hasTitleHooks() == true
    fun hasVanillaHudHooks(): Boolean = runtimeProvider()?.hooks?.hasVanillaHudHooks() == true
    fun hasVisualEnvironmentHooks(): Boolean = runtimeProvider()?.hooks?.hasVisualEnvironmentHooks() == true
    fun hasCustomImages(): Boolean = runtimeProvider()?.hooks?.hasCustomImages() == true
    fun getCustomImageAsset(key: String) = runtimeProvider()?.hooks?.getCustomImageAsset(key)
    fun getCustomImageBytes(key: String): ByteArray? = runtimeProvider()?.hooks?.getCustomImageBytes(key)
    fun hasBlockChangeListeners(): Boolean = runtimeProvider()?.hasBlockChangeListeners() == true
    fun hasMapDataListeners(): Boolean = runtimeProvider()?.skyblockDataHub?.hasMapDataListeners() == true
    fun hasEntityDeathListeners(): Boolean = runtimeProvider()?.skyblockDataHub?.hasEntityDeathListeners() == true
    fun hasPlayerTeleportListeners(): Boolean = runtimeProvider()?.skyblockDataHub?.hasPlayerTeleportListeners() == true
    fun hasEntityMoveListeners(): Boolean = runtimeProvider()?.skyblockDataHub?.hasEntityMoveListeners() == true
    fun hasEntityCustomNameListeners(): Boolean = runtimeProvider()?.skyblockDataHub?.hasEntityCustomNameListeners() == true
    fun hasEntityEquipmentListeners(): Boolean = runtimeProvider()?.skyblockDataHub?.hasEntityEquipmentListeners() == true
    fun hasEntityLeaveWorldListeners(): Boolean = runtimeProvider()?.skyblockDataHub?.hasEntityLeaveWorldListeners() == true
    fun hasHudWidgets(): Boolean = runtimeProvider()?.hasHudWidgets() == true

    fun dispatchHudWidgetClick(
        screenX: Double,
        screenY: Double,
        button: Int,
        viewportWidth: Int,
        viewportHeight: Int,
    ): Boolean {
        val rt = runtimeProvider() ?: return false
        if (!rt.hasHudWidgets()) return false
        if (!hudClickGate.tryEnter()) return false
        return try {
            rt.dispatchHudWidgetClick(screenX, screenY, button, viewportWidth, viewportHeight)
        } finally {
            hudClickGate.exit()
        }
    }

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
        if (entityRenderGate.isActive()) return null
        val onRenderThread = entityCacheThread === Thread.currentThread() && entityCacheFrameId > 0L
        if (onRenderThread) {
            val slot = entityOverrideFrameCache.lookupSlot(entity.id)
            if (slot >= 0) return entityOverrideFrameCache.valueAt(slot)
        }
        if (!entityRenderGate.tryEnter()) return null
        return try {
            val result = rt.hooks.dispatchEntityRender(FabricSkyblockStateParser.parseEntity(entity))
            if (onRenderThread) {
                entityOverrideFrameCache.put(entity.id, result)
            }
            result
        } finally {
            entityRenderGate.exit()
        }
    }

    fun dispatchEventKeybindPress(encodedCode: Int) {
        val rt = runtimeProvider() ?: return
        rt.dispatchKeybindPress(encodedCode)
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
        val before = visualEnvSlot.get()
        before.value?.let { return it }
        // Never invoke module VisualEnvironmentHooks off the client thread (including during startup before first tick)
        val ct = clientThread
        val onClientThread = if (ct != null) {
            Thread.currentThread() === ct
        } else {
            val mcInstance: net.minecraft.client.Minecraft? = try {
                net.minecraft.client.Minecraft.getInstance()
            } catch (_: NullPointerException) {
                null // Headless JUnit JVM where Minecraft.getInstance() returns null
            } catch (_: NoClassDefFoundError) {
                null
            } catch (_: ExceptionInInitializerError) {
                null
            }
            mcInstance?.isSameThread ?: true
        }
        if (!onClientThread) {
            return visualEnvSlot.get().value ?: NO_OP_VISUAL_ENV
        }
        val fresh = rt.hooks.dispatchVisualEnvironment()
        visualEnvSlot.compareAndSet(before, VisualEnvCacheSlot(before.generation, fresh))
        return fresh
    }

    fun dispatchParticle(event: ParticleEvent): ContainerClickDecision {
        val rt = runtimeProvider() ?: return ContainerClickDecision.ALLOW
        if (!rt.hooks.hasParticleHooks()) return ContainerClickDecision.ALLOW
        if (!particleGate.tryEnter()) return ContainerClickDecision.ALLOW
        return try {
            rt.hooks.dispatchParticle(event)
        } finally {
            particleGate.exit()
        }
    }

    fun dispatchContainerPreRender(
        container: ContainerSnapshot,
        mouseX: Int,
        mouseY: Int,
        ctx: HudRenderContext2D,
    ): ContainerScreenRenderResult {
        val rt = runtimeProvider() ?: return NO_OP_CONTAINER_PRE_RENDER
        if (!rt.hooks.hasContainerPreRenderHooks()) return NO_OP_CONTAINER_PRE_RENDER
        return rt.hooks.dispatchContainerPreRender(container, mouseX, mouseY, ctx)
    }

    fun dispatchContainerInput(container: ContainerSnapshot, event: GuiKeyScrollEvent): ContainerInputResult {
        val rt = runtimeProvider() ?: return ContainerInputResult.Pass
        if (!rt.hooks.hasContainerInputHooks()) return ContainerInputResult.Pass
        return rt.hooks.dispatchContainerInput(container, event)
    }

    fun dispatchPlayerInteract(event: PlayerInteractEvent): ContainerClickDecision {
        val rt = runtimeProvider() ?: return ContainerClickDecision.ALLOW
        if (!rt.hooks.hasPlayerInteractHooks()) return ContainerClickDecision.ALLOW
        if (!playerInteractGate.tryEnter()) return ContainerClickDecision.ALLOW
        return try {
            rt.hooks.dispatchPlayerInteract(event)
        } finally {
            playerInteractGate.exit()
        }
    }

    fun dispatchBossBar(bossBar: BossBarSnapshot): String? {
        val rt = runtimeProvider() ?: return null
        if (!rt.hooks.hasBossBarHooks()) return null
        return rt.hooks.dispatchBossBar(bossBar)
    }

    companion object {
        private val NO_OP_VANILLA_HUD = VanillaHudOverride()
        private val NO_OP_VISUAL_ENV = VisualEnvironmentOverride()
        private val NO_OP_CONTAINER_PRE_RENDER = ContainerScreenRenderResult()

        @JvmStatic
        fun shouldUseTranslucentEntityRenderType(tintColor: Int?, opacity: Float): Boolean {
            if (opacity < 0.999f) return true
            if (tintColor != null) {
                val alpha = (tintColor ushr 24) and 0xFF
                if (alpha in 1..254) return true
            }
            return false
        }

        @JvmStatic
        fun combineEntityTintAndOpacity(baseTint: Int, tintColor: Int?, opacity: Float): Int {
            var result = baseTint
            if (tintColor != null) {
                val normalized = if ((tintColor ushr 24) == 0) {
                    0xFF000000.toInt() or (tintColor and 0x00FFFFFF)
                } else {
                    tintColor
                }
                result = multiplyArgb(result, normalized)
            }
            if (opacity < 0.999f) {
                val clamped = opacity.coerceIn(0f, 1f)
                val origA = (result ushr 24) and 0xFF
                val scaledA = (origA * clamped).toInt().coerceIn(0, 255)
                result = (scaledA shl 24) or (result and 0x00FFFFFF)
            }
            return result
        }

        private fun multiplyArgb(c1: Int, c2: Int): Int {
            if (c1 == -1) return c2
            if (c2 == -1) return c1
            val a = (((c1 ushr 24) and 0xFF) * ((c2 ushr 24) and 0xFF)) / 255
            val r = (((c1 ushr 16) and 0xFF) * ((c2 ushr 16) and 0xFF)) / 255
            val g = (((c1 ushr 8) and 0xFF) * ((c2 ushr 8) and 0xFF)) / 255
            val b = ((c1 and 0xFF) * (c2 and 0xFF)) / 255
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
