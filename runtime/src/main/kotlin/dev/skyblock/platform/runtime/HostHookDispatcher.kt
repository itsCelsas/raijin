package dev.skyblock.platform.runtime

import dev.skyblock.platform.sdk.BlockChangeEvent
import dev.skyblock.platform.sdk.BlockChangeHook
import dev.skyblock.platform.sdk.BlockHighlightHook
import dev.skyblock.platform.sdk.BlockHighlightOverlay
import dev.skyblock.platform.sdk.BossBarHook
import dev.skyblock.platform.sdk.BossBarSnapshot
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerClickEvent
import dev.skyblock.platform.sdk.ContainerClickHook
import dev.skyblock.platform.sdk.ContainerInputHook
import dev.skyblock.platform.sdk.ContainerInputResult
import dev.skyblock.platform.sdk.ContainerLifecycleHook
import dev.skyblock.platform.sdk.ContainerScreenRenderHook
import dev.skyblock.platform.sdk.ContainerScreenRenderResult
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSlotOverlayHook
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.ContainerTooltipHook
import dev.skyblock.platform.sdk.ContainerTooltipRewriteHook
import dev.skyblock.platform.sdk.EntityRenderHook
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.GuiInputHook
import dev.skyblock.platform.sdk.GuiKeyScrollEvent
import dev.skyblock.platform.sdk.HookRegistry
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.IncomingChatHook
import dev.skyblock.platform.sdk.OutgoingChatEvent
import dev.skyblock.platform.sdk.OutgoingChatHook
import dev.skyblock.platform.sdk.ParticleEvent
import dev.skyblock.platform.sdk.ParticleHook
import dev.skyblock.platform.sdk.PlayerInteractEvent
import dev.skyblock.platform.sdk.PlayerInteractHook
import dev.skyblock.platform.sdk.ResourceHandle
import dev.skyblock.platform.sdk.ScreenRenderHook
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SoundEvent
import dev.skyblock.platform.sdk.SoundInterceptHook
import dev.skyblock.platform.sdk.SoundInterceptResult
import dev.skyblock.platform.sdk.TabCompletionContext
import dev.skyblock.platform.sdk.TabCompletionHook
import dev.skyblock.platform.sdk.TabCompletionResult
import dev.skyblock.platform.sdk.TabListEntryHook
import dev.skyblock.platform.sdk.TitleActionBarHook
import dev.skyblock.platform.sdk.TitleEvent
import dev.skyblock.platform.sdk.VanillaHudElement
import dev.skyblock.platform.sdk.VanillaHudHook
import dev.skyblock.platform.sdk.VanillaHudOverride
import dev.skyblock.platform.sdk.VisualEnvironmentHook
import dev.skyblock.platform.sdk.VisualEnvironmentOverride
import dev.skyblock.platform.sdk.WorldSnapshot
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Host-owned intercept hook dispatcher executing every callback inside the owning feature's
 * crash isolation [FeatureBoundary].
 */
class HostHookDispatcher(
    private val boundary: FeatureBoundary,
) {
    private data class BoundHook<T>(
        val key: FeatureKey,
        val hook: T,
        val metrics: FeatureBoundary.FeatureMetrics,
    )

    private val entityHooks = CopyOnWriteArrayList<BoundHook<EntityRenderHook>>()
    private val blockHighlightHooks = CopyOnWriteArrayList<BoundHook<BlockHighlightHook>>()
    private val blockChangeHooks = CopyOnWriteArrayList<BoundHook<BlockChangeHook>>()
    private val soundHooks = CopyOnWriteArrayList<BoundHook<SoundInterceptHook>>()
    private val visualEnvHooks = CopyOnWriteArrayList<BoundHook<VisualEnvironmentHook>>()
    private val interactHooks = CopyOnWriteArrayList<BoundHook<PlayerInteractHook>>()
    private val tooltipHooks = CopyOnWriteArrayList<BoundHook<ContainerTooltipHook>>()
    private val tooltipRewriteHooks = CopyOnWriteArrayList<BoundHook<ContainerTooltipRewriteHook>>()
    private val slotOverlayHooks = CopyOnWriteArrayList<BoundHook<ContainerSlotOverlayHook>>()
    private val containerLifecycleHooks = CopyOnWriteArrayList<BoundHook<ContainerLifecycleHook>>()
    private val containerClickHooks = CopyOnWriteArrayList<BoundHook<ContainerClickHook>>()
    private val screenRenderHooks = CopyOnWriteArrayList<BoundHook<ScreenRenderHook>>()
    private val chatHooks = CopyOnWriteArrayList<BoundHook<IncomingChatHook>>()
    private val outgoingChatHooks = CopyOnWriteArrayList<BoundHook<OutgoingChatHook>>()
    private val tabCompletionHooks = CopyOnWriteArrayList<BoundHook<TabCompletionHook>>()
    private val tabListEntryHooks = CopyOnWriteArrayList<BoundHook<TabListEntryHook>>()
    private val bossBarHooks = CopyOnWriteArrayList<BoundHook<BossBarHook>>()
    private val titleHooks = CopyOnWriteArrayList<BoundHook<TitleActionBarHook>>()
    private val vanillaHudHooks = CopyOnWriteArrayList<BoundHook<VanillaHudHook>>()
    private val guiInputHooks = CopyOnWriteArrayList<BoundHook<GuiInputHook>>()
    private val particleHooks = CopyOnWriteArrayList<BoundHook<ParticleHook>>()
    private val containerPreRenderHooks = CopyOnWriteArrayList<BoundHook<ContainerScreenRenderHook>>()
    private val containerInputHooks = CopyOnWriteArrayList<BoundHook<ContainerInputHook>>()

    data class CustomImageAsset(val moduleId: String, val key: String, val bytes: ByteArray, val contentHash: Int) {
        val qualifiedKey: String = "$moduleId:$key"
    }
    private val customImages = ConcurrentHashMap<Pair<String, String>, CustomImageAsset>()
    private val customImagesByQualified = ConcurrentHashMap<String, CustomImageAsset>()
    private val customImagesByShortKey = ConcurrentHashMap<String, CustomImageAsset>()
    private val customImageLock = Any()
    @Volatile
    var onCustomImageDisposed: ((String) -> Unit)? = null
    @Volatile
    var onVisualEnvironmentHooksChanged: (() -> Unit)? = null

    companion object {
        private val NO_OP_VANILLA_HUD_OVERRIDE = VanillaHudOverride()
        private val NO_OP_VISUAL_ENV_OVERRIDE = VisualEnvironmentOverride()
        private val NO_OP_CONTAINER_PRE_RENDER = ContainerScreenRenderResult()
        const val MAX_CUSTOM_IMAGE_BYTES = 16 * 1024 * 1024
        const val MAX_CUSTOM_IMAGES_PER_MODULE = 8
    }

    fun hasEntityRenderHooks(): Boolean = entityHooks.isNotEmpty()
    fun hasBlockHighlightHooks(): Boolean = blockHighlightHooks.isNotEmpty()
    fun hasBlockChangeHooks(): Boolean = blockChangeHooks.isNotEmpty()
    fun hasSoundHooks(): Boolean = soundHooks.isNotEmpty()
    fun hasVisualEnvironmentHooks(): Boolean = visualEnvHooks.isNotEmpty()
    fun hasPlayerInteractHooks(): Boolean = interactHooks.isNotEmpty()
    fun hasContainerTooltipAppendHooks(): Boolean = tooltipHooks.isNotEmpty()
    fun hasContainerTooltipRewriteHooks(): Boolean = tooltipRewriteHooks.isNotEmpty()
    fun hasContainerTooltipHooks(): Boolean = tooltipHooks.isNotEmpty() || tooltipRewriteHooks.isNotEmpty()
    fun hasContainerSlotOverlayHooks(): Boolean = slotOverlayHooks.isNotEmpty()
    fun hasContainerLifecycleHooks(): Boolean = containerLifecycleHooks.isNotEmpty()
    fun hasContainerClickHooks(): Boolean = containerClickHooks.isNotEmpty()
    fun hasScreenRenderHooks(): Boolean = screenRenderHooks.isNotEmpty()
    fun hasIncomingChatHooks(): Boolean = chatHooks.isNotEmpty()
    fun hasOutgoingChatHooks(): Boolean = outgoingChatHooks.isNotEmpty()
    fun hasTabCompletionHooks(): Boolean = tabCompletionHooks.isNotEmpty()
    fun hasTabListEntryHooks(): Boolean = tabListEntryHooks.isNotEmpty()
    fun hasBossBarHooks(): Boolean = bossBarHooks.isNotEmpty()
    fun hasTitleHooks(): Boolean = titleHooks.isNotEmpty()
    fun hasVanillaHudHooks(): Boolean = vanillaHudHooks.isNotEmpty()
    fun hasGuiInputHooks(): Boolean = guiInputHooks.isNotEmpty()
    fun hasParticleHooks(): Boolean = particleHooks.isNotEmpty()
    fun hasContainerPreRenderHooks(): Boolean = containerPreRenderHooks.isNotEmpty()
    fun hasContainerInputHooks(): Boolean = containerInputHooks.isNotEmpty()
    fun hasCustomImages(): Boolean = customImages.isNotEmpty()
    fun getCustomImageAsset(key: String): CustomImageAsset? =
        customImagesByQualified[key] ?: customImagesByShortKey[key]
    fun getCustomImageBytes(key: String): ByteArray? = getCustomImageAsset(key)?.bytes

    fun registryFor(key: FeatureKey, tracker: FeatureResourceTracker): HookRegistry {
        val thisKey = key
        return object : HookRegistry {
        override fun onEntityRender(hook: EntityRenderHook): ResourceHandle =
            register(entityHooks, key, tracker, "entity-hook", hook)

        override fun onBlockHighlight(hook: BlockHighlightHook): ResourceHandle =
            register(blockHighlightHooks, key, tracker, "block-highlight-hook", hook)

        override fun onBlockChange(hook: BlockChangeHook): ResourceHandle =
            register(blockChangeHooks, key, tracker, "block-change-hook", hook)

        override fun onSound(hook: SoundInterceptHook): ResourceHandle =
            register(soundHooks, key, tracker, "sound-hook", hook)

        override fun onVisualEnvironment(hook: VisualEnvironmentHook): ResourceHandle {
            val entry = BoundHook(key, hook, boundary.metricsFor(key))
            visualEnvHooks.add(entry)
            onVisualEnvironmentHooksChanged?.invoke()
            return tracker.track("visual-env-hook") {
                visualEnvHooks.remove(entry)
                onVisualEnvironmentHooksChanged?.invoke()
            }
        }

        override fun onPlayerInteract(hook: PlayerInteractHook): ResourceHandle =
            register(interactHooks, key, tracker, "player-interact-hook", hook)

        override fun onContainerTooltip(hook: ContainerTooltipHook): ResourceHandle =
            register(tooltipHooks, key, tracker, "tooltip-hook", hook)

        override fun onContainerTooltipRewrite(hook: ContainerTooltipRewriteHook): ResourceHandle =
            register(tooltipRewriteHooks, key, tracker, "tooltip-rewrite-hook", hook)

        override fun onContainerSlotOverlay(hook: ContainerSlotOverlayHook): ResourceHandle =
            register(slotOverlayHooks, key, tracker, "slot-overlay-hook", hook)

        override fun onContainerLifecycle(hook: ContainerLifecycleHook): ResourceHandle =
            register(containerLifecycleHooks, key, tracker, "container-lifecycle-hook", hook)

        override fun onContainerClick(hook: ContainerClickHook): ResourceHandle =
            register(containerClickHooks, key, tracker, "container-click-hook", hook)

        override fun onScreenRender(hook: ScreenRenderHook): ResourceHandle =
            register(screenRenderHooks, key, tracker, "screen-render-hook", hook)

        override fun onIncomingChat(hook: IncomingChatHook): ResourceHandle =
            register(chatHooks, key, tracker, "incoming-chat-hook", hook)

        override fun onOutgoingChat(hook: OutgoingChatHook): ResourceHandle =
            register(outgoingChatHooks, key, tracker, "outgoing-chat-hook", hook)

        override fun onTabCompletion(hook: TabCompletionHook): ResourceHandle =
            register(tabCompletionHooks, key, tracker, "tab-completion-hook", hook)

        override fun onTabListEntry(hook: TabListEntryHook): ResourceHandle =
            register(tabListEntryHooks, key, tracker, "tab-list-entry-hook", hook)

        override fun onBossBar(hook: BossBarHook): ResourceHandle =
            register(bossBarHooks, key, tracker, "boss-bar-hook", hook)

        override fun onTitleOrActionBar(hook: TitleActionBarHook): ResourceHandle =
            register(titleHooks, key, tracker, "title-hook", hook)

        override fun onVanillaHud(hook: VanillaHudHook): ResourceHandle =
            register(vanillaHudHooks, key, tracker, "vanilla-hud-hook", hook)

        override fun onGuiInput(hook: GuiInputHook): ResourceHandle =
            register(guiInputHooks, key, tracker, "gui-input-hook", hook)

        override fun onParticle(hook: ParticleHook): ResourceHandle =
            register(particleHooks, key, tracker, "particle-hook", hook)

        override fun onContainerPreRender(hook: ContainerScreenRenderHook): ResourceHandle =
            register(containerPreRenderHooks, key, tracker, "container-pre-render-hook", hook)

        override fun onContainerInput(hook: ContainerInputHook): ResourceHandle =
            register(containerInputHooks, key, tracker, "container-input-hook", hook)

        override fun registerCustomImage(key: String, bytes: ByteArray): ResourceHandle {
            val cleanedKey = key.trim()
            if (cleanedKey.isEmpty()) {
                throw IllegalArgumentException("Custom image key must not be blank")
            }
            if (bytes.size > MAX_CUSTOM_IMAGE_BYTES) {
                throw IllegalArgumentException(
                    "Custom image '$cleanedKey' exceeds max size (${bytes.size} > $MAX_CUSTOM_IMAGE_BYTES bytes)"
                )
            }
            val moduleId = thisKey.moduleId
            val compositeKey = moduleId to cleanedKey
            val copied = bytes.copyOf()
            val stored = CustomImageAsset(moduleId, cleanedKey, copied, copied.contentHashCode())
            synchronized(customImageLock) {
                val existing = customImages[compositeKey]
                val activeForModule = customImages.keys.count { it.first == moduleId }
                if (existing == null && activeForModule >= MAX_CUSTOM_IMAGES_PER_MODULE) {
                    throw IllegalArgumentException(
                        "Module '$moduleId' exceeded max active custom images ($MAX_CUSTOM_IMAGES_PER_MODULE)"
                    )
                }
                customImages[compositeKey] = stored
                customImagesByQualified[stored.qualifiedKey] = stored
                recomputeShortKeyMapping(cleanedKey)
            }
            return tracker.track("custom-image:$cleanedKey") {
                val removed = synchronized(customImageLock) {
                    val didRemove = customImages.remove(compositeKey, stored)
                    if (didRemove) {
                        customImagesByQualified.remove(stored.qualifiedKey, stored)
                        recomputeShortKeyMapping(cleanedKey)
                    }
                    didRemove
                }
                if (removed) {
                    onCustomImageDisposed?.invoke(stored.qualifiedKey)
                }
            }
        }
        }
    }

    /**
     * Maps an unqualified short key ONLY when uniquely registered by one module,
     * preventing module B from silently shadowing module A's short-key image lookup.
     */
    private fun recomputeShortKeyMapping(shortKey: String) {
        val matches = customImages.values.filter { it.key == shortKey }
        if (matches.size == 1) {
            customImagesByShortKey[shortKey] = matches[0]
        } else {
            customImagesByShortKey.remove(shortKey)
        }
    }

    private fun <T> register(
        list: CopyOnWriteArrayList<BoundHook<T>>,
        key: FeatureKey,
        tracker: FeatureResourceTracker,
        kind: String,
        hook: T,
    ): ResourceHandle {
        val entry = BoundHook(key, hook, boundary.metricsFor(key))
        list.add(entry)
        return tracker.track(kind) { list.remove(entry) }
    }

    fun dispatchEntityRender(entity: EntitySnapshot): EntityRenderOverride? {
        if (entityHooks.isEmpty()) return null
        var glow: Int? = null
        var tint: Int? = null
        var nametag: String? = null
        var hidden = false
        var opacity: Float? = null
        var forceVisible = false
        var hideNametag = false
        var depthTestedGlow = true
        var hideFire = false
        var hideNametagBackground = false
        var shadowedNametag = false
        var showOwnNametag = false
        var scaleX = 1f
        var scaleY = 1f
        var scaleZ = 1f
        var nametagOffsetY = 0f
        var clickThrough = false
        var any = false

        for (entry in entityHooks) {
            val res = boundary.executeFast(entry.key, entry.metrics, "entity-render") { entry.hook.evaluate(entity) } ?: continue
            any = true
            if (res.outlineGlowColor != null) glow = res.outlineGlowColor
            if (res.tintColor != null) tint = res.tintColor
            if (res.customNametag != null) nametag = res.customNametag
            if (res.hidden) hidden = true
            if (res.opacity != null) opacity = res.opacity
            if (res.forceVisible) forceVisible = true
            if (res.hideNametag) hideNametag = true
            if (!res.depthTestedGlow) depthTestedGlow = false
            if (res.hideFire) hideFire = true
            if (res.hideNametagBackground) hideNametagBackground = true
            if (res.shadowedNametag) shadowedNametag = true
            if (res.showOwnNametag) showOwnNametag = true
            if (scaleX == 1f && res.scaleX != 1f) scaleX = res.scaleX
            if (scaleY == 1f && res.scaleY != 1f) scaleY = res.scaleY
            if (scaleZ == 1f && res.scaleZ != 1f) scaleZ = res.scaleZ
            if (nametagOffsetY == 0f && res.nametagOffsetY != 0f) nametagOffsetY = res.nametagOffsetY
            if (res.clickThrough) clickThrough = true
        }
        return if (any) {
            EntityRenderOverride(
                outlineGlowColor = glow,
                tintColor = tint,
                customNametag = nametag,
                hidden = hidden,
                opacity = opacity,
                forceVisible = forceVisible,
                hideNametag = hideNametag,
                depthTestedGlow = depthTestedGlow,
                hideFire = hideFire,
                hideNametagBackground = hideNametagBackground,
                shadowedNametag = shadowedNametag,
                showOwnNametag = showOwnNametag,
                scaleX = scaleX,
                scaleY = scaleY,
                scaleZ = scaleZ,
                nametagOffsetY = nametagOffsetY,
                clickThrough = clickThrough,
            )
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

    fun dispatchBlockChange(event: BlockChangeEvent) {
        for (entry in blockChangeHooks) {
            boundary.execute(entry.key, "block-change") { entry.hook.onBlockChange(event) }
        }
    }

    fun dispatchSound(event: SoundEvent): SoundInterceptResult {
        if (soundHooks.isEmpty()) return SoundInterceptResult.Pass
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

    fun dispatchVisualEnvironment(): VisualEnvironmentOverride {
        if (visualEnvHooks.isEmpty()) return NO_OP_VISUAL_ENV_OVERRIDE
        var skyTime: Long? = null
        var dimAlpha: Float? = null
        var noBlindness = false
        var noLavaFog = false
        var lavaTint: Int? = null
        var handScale: Float? = null
        var fullBright = false
        var disableFrontCamera = false
        var hideBlockOverlay = false
        var hideRecipeBook = false
        var hideItemCooldowns = false
        var autoSprint = false
        var hideDefaultBlockOutline = false
        var firstPersonOffsetX = 0f
        var firstPersonOffsetY = 0f
        var firstPersonOffsetZ = 0f
        var swingSpeedMultiplier = 1f
        var disableSwingAnimation = false
        var disableEquipAnimation = false
        var disableShortbowPullback = false
        var monoAudio = false
        var fixF7S3Doors = false
        var fixDoubleSneak = false
        var fixRidingInputDelay = false
        var noCameraClip = false
        var customCameraDistance: Float? = null
        var disableNausea = false
        var customFov: Float? = null
        var hideModTranslationKeys = false
        var hubMapImageKey: String? = null
        var hubMapCropMode = true
        for (entry in visualEnvHooks) {
            val res = boundary.executeFast(entry.key, entry.metrics, "visual-environment") { entry.hook.evaluate() } ?: continue
            if (res.overrideSkyTime != null) skyTime = res.overrideSkyTime
            if (res.screenDimAlpha != null) dimAlpha = res.screenDimAlpha
            if (res.disableBlindnessFog) noBlindness = true
            if (res.disableLavaFog) noLavaFog = true
            if (res.lavaTintColor != null) lavaTint = res.lavaTintColor
            if (res.firstPersonHandScale != null) handScale = res.firstPersonHandScale
            if (res.fullBright) fullBright = true
            if (res.disableFrontCamera) disableFrontCamera = true
            if (res.hideBlockOverlay) hideBlockOverlay = true
            if (res.hideRecipeBook) hideRecipeBook = true
            if (res.hideItemCooldowns) hideItemCooldowns = true
            if (res.autoSprint) autoSprint = true
            if (res.hideDefaultBlockOutline) hideDefaultBlockOutline = true
            if (res.firstPersonOffsetX != 0f) firstPersonOffsetX = res.firstPersonOffsetX
            if (res.firstPersonOffsetY != 0f) firstPersonOffsetY = res.firstPersonOffsetY
            if (res.firstPersonOffsetZ != 0f) firstPersonOffsetZ = res.firstPersonOffsetZ
            if (res.swingSpeedMultiplier != 1f) swingSpeedMultiplier = res.swingSpeedMultiplier
            if (res.disableSwingAnimation) disableSwingAnimation = true
            if (res.disableEquipAnimation) disableEquipAnimation = true
            if (res.disableShortbowPullback) disableShortbowPullback = true
            if (res.monoAudio) monoAudio = true
            if (res.fixF7S3Doors) fixF7S3Doors = true
            if (res.fixDoubleSneak) fixDoubleSneak = true
            if (res.fixRidingInputDelay) fixRidingInputDelay = true
            if (res.noCameraClip) noCameraClip = true
            if (customCameraDistance == null && res.customCameraDistance != null) {
                customCameraDistance = res.customCameraDistance
            }
            if (res.disableNausea) disableNausea = true
            if (customFov == null && res.customFov != null) {
                customFov = res.customFov
            }
            if (res.hideModTranslationKeys) hideModTranslationKeys = true
            if (hubMapImageKey == null && res.hubMapImageKey != null) {
                hubMapImageKey = res.hubMapImageKey
                hubMapCropMode = res.hubMapCropMode
            }
        }
        return VisualEnvironmentOverride(
            overrideSkyTime = skyTime,
            screenDimAlpha = dimAlpha,
            disableBlindnessFog = noBlindness,
            disableLavaFog = noLavaFog,
            lavaTintColor = lavaTint,
            firstPersonHandScale = handScale,
            fullBright = fullBright,
            disableFrontCamera = disableFrontCamera,
            hideBlockOverlay = hideBlockOverlay,
            hideRecipeBook = hideRecipeBook,
            hideItemCooldowns = hideItemCooldowns,
            autoSprint = autoSprint,
            hideDefaultBlockOutline = hideDefaultBlockOutline,
            firstPersonOffsetX = firstPersonOffsetX,
            firstPersonOffsetY = firstPersonOffsetY,
            firstPersonOffsetZ = firstPersonOffsetZ,
            swingSpeedMultiplier = swingSpeedMultiplier,
            disableSwingAnimation = disableSwingAnimation,
            disableEquipAnimation = disableEquipAnimation,
            disableShortbowPullback = disableShortbowPullback,
            monoAudio = monoAudio,
            fixF7S3Doors = fixF7S3Doors,
            fixDoubleSneak = fixDoubleSneak,
            fixRidingInputDelay = fixRidingInputDelay,
            noCameraClip = noCameraClip,
            customCameraDistance = customCameraDistance,
            disableNausea = disableNausea,
            customFov = customFov,
            hideModTranslationKeys = hideModTranslationKeys,
            hubMapImageKey = hubMapImageKey,
            hubMapCropMode = hubMapCropMode,
        )
    }

    fun dispatchPlayerInteract(event: PlayerInteractEvent): ContainerClickDecision {
        for (entry in interactHooks) {
            val res = boundary.execute(entry.key, "player-interact") { entry.hook.onInteract(event) }
            if (res == ContainerClickDecision.CANCEL) return ContainerClickDecision.CANCEL
        }
        return ContainerClickDecision.ALLOW
    }

    fun dispatchContainerTooltip(item: SkyblockItem, existingLines: List<String>): List<String> {
        if (tooltipHooks.isEmpty()) return emptyList()
        val combined = ArrayList<String>(existingLines.size + 4)
        combined.addAll(existingLines)
        val appended = mutableListOf<String>()
        for (entry in tooltipHooks) {
            val extra = boundary.execute(entry.key, "container-tooltip") {
                entry.hook.appendTooltipLines(item, combined)
            }
            if (extra != null && extra.isNotEmpty()) {
                appended.addAll(extra)
                combined.addAll(extra)
            }
        }
        return appended
    }

    fun dispatchContainerTooltipRewrite(
        containerTitle: String,
        slotIndex: Int?,
        item: SkyblockItem,
        existingLines: List<String>,
    ): List<String> {
        var current = existingLines
        for (entry in tooltipRewriteHooks) {
            val rewritten = boundary.execute(entry.key, "container-tooltip-rewrite") {
                entry.hook.rewriteTooltipLines(containerTitle, slotIndex, item, current)
            }
            if (rewritten != null) current = rewritten
        }
        return current
    }

    fun dispatchContainerSlotOverlay(
        container: ContainerSnapshot,
        slot: ContainerSlot,
        afterItem: Boolean = false,
    ): ContainerSlotOverlay? {
        var merged: ContainerSlotOverlay? = null
        var bestPriority = Int.MIN_VALUE
        for (entry in slotOverlayHooks) {
            val res = boundary.executeFast(entry.key, entry.metrics, "slot-overlay") { entry.hook.evaluate(container, slot) } ?: continue
            if (res.afterItem != afterItem) continue
            if (merged == null || res.priority >= bestPriority) {
                bestPriority = res.priority
                merged = if (merged == null) {
                    res
                } else {
                    ContainerSlotOverlay(
                        backgroundColor = res.backgroundColor ?: merged.backgroundColor,
                        borderColor = res.borderColor ?: merged.borderColor,
                        badgeText = res.badgeText ?: merged.badgeText,
                        badgeColor = res.badgeColor,
                        afterItem = afterItem,
                        priority = bestPriority,
                        cancelSlotRender = res.cancelSlotRender || merged.cancelSlotRender,
                        overlayItem = res.overlayItem ?: merged.overlayItem,
                    )
                }
            }
        }
        return merged
    }

    fun dispatchContainerOpen(container: ContainerSnapshot) {
        for (entry in containerLifecycleHooks) {
            boundary.execute(entry.key, "container-open") { entry.hook.onContainerOpen(container) }
        }
    }

    fun dispatchContainerClose(containerTitle: String) {
        for (entry in containerLifecycleHooks) {
            boundary.execute(entry.key, "container-close") { entry.hook.onContainerClose(containerTitle) }
        }
    }

    fun dispatchContainerClick(event: ContainerClickEvent): ContainerClickDecision {
        for (entry in containerClickHooks) {
            val decision = boundary.execute(entry.key, "container-click") { entry.hook.onSlotClick(event) }
            if (decision == ContainerClickDecision.CANCEL) return ContainerClickDecision.CANCEL
        }
        return ContainerClickDecision.ALLOW
    }

    fun dispatchScreenRender(screenTitle: String, mouseX: Int, mouseY: Int, ctx: HudRenderContext2D) {
        for (entry in screenRenderHooks) {
            boundary.executeFast(entry.key, entry.metrics, "screen-render") { entry.hook.onScreenRender(screenTitle, mouseX, mouseY, ctx) }
        }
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

    fun dispatchOutgoingChat(event: OutgoingChatEvent): ChatInterceptResult {
        var current = event
        var rewritten = false
        for (entry in outgoingChatHooks) {
            val res = boundary.execute(entry.key, "outgoing-chat") { entry.hook.onOutgoingChat(current) } ?: continue
            when (res) {
                ChatInterceptResult.Cancel -> return ChatInterceptResult.Cancel
                is ChatInterceptResult.Rewrite -> {
                    val rawReplacement = res.replacementText
                    val replacement = buildString(rawReplacement.length) {
                        for (ch in rawReplacement) {
                            if (ch >= ' ' && ch != '\u007F') append(ch)
                        }
                    }
                    // Enforce destructive command blocklist even when event.isCommand omits leading '/'
                    val normalizedOrig = if (event.isCommand && !event.message.trimStart().startsWith("/")) {
                        "/${event.message.trimStart()}"
                    } else {
                        event.message.trimStart()
                    }
                    val normalizedRewritten = if (event.isCommand && !replacement.trimStart().startsWith("/")) {
                        "/${replacement.trimStart()}"
                    } else {
                        replacement.trimStart()
                    }
                    val originalWasDestructive = TieredChatGateway.isDestructiveCommand(normalizedOrig)
                    val rewrittenIsDestructive = TieredChatGateway.isDestructiveCommand(normalizedRewritten)
                    if (!originalWasDestructive && rewrittenIsDestructive) {
                        return ChatInterceptResult.Cancel
                    }
                    current = current.copy(message = replacement)
                    rewritten = true
                }
                ChatInterceptResult.Pass -> Unit
            }
        }
        return if (rewritten) ChatInterceptResult.Rewrite(current.message) else ChatInterceptResult.Pass
    }

    fun dispatchTabPlayerNames(names: Collection<String>): Collection<String> {
        var current = names
        for (entry in tabCompletionHooks) {
            val res = boundary.execute(entry.key, "tab-player-names") { entry.hook.rewritePlayerNames(current) }
            if (res != null) current = res
        }
        return current
    }

    fun dispatchCommandSuggestions(context: TabCompletionContext): TabCompletionResult {
        var current = TabCompletionResult(context.start, context.length, context.entries)
        for (entry in tabCompletionHooks) {
            val res = boundary.execute(entry.key, "tab-command-suggestions") {
                entry.hook.rewriteCommandSuggestions(
                    TabCompletionContext(context.command, current.start, current.length, current.entries)
                )
            }
            if (res != null) current = res
        }
        return current
    }

    fun dispatchTabListEntry(rawEntry: String): String {
        var current = rawEntry
        for (entry in tabListEntryHooks) {
            val res = boundary.execute(entry.key, "tab-list-entry") { entry.hook.rewriteEntry(current) }
            if (res != null) current = res
        }
        return current
    }

    fun dispatchBossBar(bossBar: BossBarSnapshot): String? {
        var current = bossBar.title
        var changed = false
        for (entry in bossBarHooks) {
            val res = boundary.execute(entry.key, "boss-bar") { entry.hook.rewriteBossBar(bossBar.copy(title = current)) }
            if (res != null && res != current) {
                current = res
                changed = true
            }
        }
        return if (changed) current else null
    }

    fun dispatchTitle(event: TitleEvent): ChatInterceptResult {
        var current = event
        var rewritten = false
        for (entry in titleHooks) {
            val res = boundary.execute(entry.key, "title-intercept") { entry.hook.onTitle(current) } ?: continue
            when (res) {
                ChatInterceptResult.Cancel -> return ChatInterceptResult.Cancel
                is ChatInterceptResult.Rewrite -> {
                    current = current.copy(text = res.replacementText, formattedText = res.replacementText)
                    rewritten = true
                }
                ChatInterceptResult.Pass -> Unit
            }
        }
        return if (rewritten) ChatInterceptResult.Rewrite(current.text) else ChatInterceptResult.Pass
    }

    fun dispatchVanillaHud(element: VanillaHudElement): VanillaHudOverride {
        if (vanillaHudHooks.isEmpty()) return NO_OP_VANILLA_HUD_OVERRIDE
        var hide = false
        var offsetX = 0
        var offsetY = 0
        for (entry in vanillaHudHooks) {
            val res = boundary.executeFast(entry.key, entry.metrics, "vanilla-hud") { entry.hook.evaluate(element) } ?: continue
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

    fun dispatchParticle(event: ParticleEvent): ContainerClickDecision {
        if (particleHooks.isEmpty()) return ContainerClickDecision.ALLOW
        for (entry in particleHooks) {
            val decision = boundary.executeFast(entry.key, entry.metrics, "particle") { entry.hook.onParticle(event) }
            if (decision == ContainerClickDecision.CANCEL) return ContainerClickDecision.CANCEL
        }
        return ContainerClickDecision.ALLOW
    }

    fun dispatchContainerPreRender(
        container: ContainerSnapshot,
        mouseX: Int,
        mouseY: Int,
        ctx: HudRenderContext2D,
    ): ContainerScreenRenderResult {
        if (containerPreRenderHooks.isEmpty()) return NO_OP_CONTAINER_PRE_RENDER
        var cancelVanilla = false
        for (entry in containerPreRenderHooks) {
            val res = boundary.execute(entry.key, "container-pre-render") {
                entry.hook.onContainerPreRender(container, mouseX, mouseY, ctx)
            } ?: continue
            if (res.cancelVanillaRender) cancelVanilla = true
        }
        return if (cancelVanilla) ContainerScreenRenderResult(cancelVanillaRender = true) else NO_OP_CONTAINER_PRE_RENDER
    }

    fun dispatchContainerInput(container: ContainerSnapshot, event: GuiKeyScrollEvent): ContainerInputResult {
        if (containerInputHooks.isEmpty()) return ContainerInputResult.Pass
        for (entry in containerInputHooks) {
            val res = boundary.execute(entry.key, "container-input") {
                entry.hook.onContainerInput(container, event)
            } ?: continue
            if (res != ContainerInputResult.Pass) return res
        }
        return ContainerInputResult.Pass
    }
}
