package dev.skyblock.platform.sdk

/**
 * Typed, hot-reloadable host-owned intercept hooks.
 * Standard modules register against these interfaces instead of shipping raw Mixins.
 */

// --- World & Entities ---

data class EntityRenderOverride(
    val outlineGlowColor: Int? = null,
    val tintColor: Int? = null,
    val customNametag: String? = null,
    val hidden: Boolean = false,
    val opacity: Float? = null,
    val forceVisible: Boolean = false,
    val hideNametag: Boolean = false,
    val depthTestedGlow: Boolean = true,
    val hideFire: Boolean = false,
    val hideNametagBackground: Boolean = false,
    val shadowedNametag: Boolean = false,
    val showOwnNametag: Boolean = false,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val scaleZ: Float = 1f,
    val nametagOffsetY: Float = 0f,
    val clickThrough: Boolean = false,
)

fun interface EntityRenderHook {
    fun evaluate(entity: EntitySnapshot): EntityRenderOverride?
}

data class BlockHighlightOverlay(
    val pos: BlockPos3i,
    val fillColor: Int,
    val outlineColor: Int,
    val throughWall: Boolean = false,
)

fun interface BlockHighlightHook {
    fun collectHighlights(world: WorldSnapshot): List<BlockHighlightOverlay>
}

fun interface BlockChangeHook {
    fun onBlockChange(event: BlockChangeEvent)
}

data class SoundEvent(
    val soundId: String,
    val volume: Float,
    val pitch: Float,
    val position: Vec3d,
)

sealed interface SoundInterceptResult {
    data object Pass : SoundInterceptResult
    data object Cancel : SoundInterceptResult
    data class Modify(val volume: Float, val pitch: Float) : SoundInterceptResult
}

fun interface SoundInterceptHook {
    fun onSound(event: SoundEvent): SoundInterceptResult
}

data class ParticleEvent(
    val particleId: String,
    val position: Vec3d,
    val offset: Vec3d = Vec3d(0.0, 0.0, 0.0),
    val maxSpeed: Float = 0f,
    val count: Int = 1,
    val overrideLimiter: Boolean = false,
)

fun interface ParticleHook {
    fun onParticle(event: ParticleEvent): ContainerClickDecision
}

data class VisualEnvironmentOverride(
    val overrideSkyTime: Long? = null,
    val screenDimAlpha: Float? = null,
    val disableBlindnessFog: Boolean = false,
    val disableLavaFog: Boolean = false,
    val lavaTintColor: Int? = null,
    val firstPersonHandScale: Float? = null,
    val fullBright: Boolean = false,
    val disableFrontCamera: Boolean = false,
    val hideBlockOverlay: Boolean = false,
    val hideRecipeBook: Boolean = false,
    val hideItemCooldowns: Boolean = false,
    val autoSprint: Boolean = false,
    val hideDefaultBlockOutline: Boolean = false,
    val firstPersonOffsetX: Float = 0f,
    val firstPersonOffsetY: Float = 0f,
    val firstPersonOffsetZ: Float = 0f,
    val swingSpeedMultiplier: Float = 1f,
    val disableSwingAnimation: Boolean = false,
    val disableEquipAnimation: Boolean = false,
    val disableShortbowPullback: Boolean = false,
    val monoAudio: Boolean = false,
    val fixF7S3Doors: Boolean = false,
    val fixDoubleSneak: Boolean = false,
    val fixRidingInputDelay: Boolean = false,
    val noCameraClip: Boolean = false,
    val customCameraDistance: Float? = null,
    val disableNausea: Boolean = false,
    val customFov: Float? = null,
    val hideModTranslationKeys: Boolean = false,
    val hubMapImageKey: String? = null,
    val hubMapCropMode: Boolean = true,
)

fun interface VisualEnvironmentHook {
    fun evaluate(): VisualEnvironmentOverride?
}

enum class PlayerInteractKind {
    LEFT_CLICK_BLOCK,
    RIGHT_CLICK_BLOCK,
    RIGHT_CLICK_AIR,
    RIGHT_CLICK_ENTITY,
    ATTACK_ENTITY,
}

data class PlayerInteractEvent(
    val kind: PlayerInteractKind,
    val blockPos: BlockPos3i? = null,
    val targetEntity: EntitySnapshot? = null,
    val heldItem: SkyblockItem? = null,
)

fun interface PlayerInteractHook {
    fun onInteract(event: PlayerInteractEvent): ContainerClickDecision
}

// --- Containers & Items ---

fun interface ContainerTooltipHook {
    fun appendTooltipLines(item: SkyblockItem, existingLines: List<String>): List<String>
}

fun interface ContainerTooltipRewriteHook {
    fun rewriteTooltipLines(
        containerTitle: String,
        slotIndex: Int?,
        item: SkyblockItem,
        existingLines: List<String>,
    ): List<String>?
}

data class ContainerSlotOverlay(
    val backgroundColor: Int? = null,
    val borderColor: Int? = null,
    val badgeText: String? = null,
    val badgeColor: Int = 0xFFFFFFFF.toInt(),
    val afterItem: Boolean = false,
    val priority: Int = 0,
    val cancelSlotRender: Boolean = false,
    val overlayItem: SkyblockItem? = null,
)

data class ContainerScreenRenderResult(val cancelVanillaRender: Boolean = false)

fun interface ContainerScreenRenderHook {
    fun onContainerPreRender(container: ContainerSnapshot, mouseX: Int, mouseY: Int, ctx: HudRenderContext2D): ContainerScreenRenderResult
}

sealed interface ContainerInputResult {
    data object Pass : ContainerInputResult
    data object Cancel : ContainerInputResult
    data class ForwardSlotClick(
        val slotIndex: Int,
        val action: ClickAction = ClickAction.LEFT,
        val hotbarButton: Int = 0,
        val closeAfter: Boolean = false,
    ) : ContainerInputResult
}

fun interface ContainerInputHook {
    fun onContainerInput(container: ContainerSnapshot, event: GuiKeyScrollEvent): ContainerInputResult
}

fun interface ContainerSlotOverlayHook {
    fun evaluate(container: ContainerSnapshot, slot: ContainerSlot): ContainerSlotOverlay?
}

interface ContainerLifecycleHook {
    fun onContainerOpen(container: ContainerSnapshot) {}
    fun onContainerClose(containerTitle: String) {}
}

enum class ClickAction {
    LEFT,
    RIGHT,
    SHIFT_LEFT,
    SHIFT_RIGHT,
    MIDDLE,
    NUMBER_KEY,
    DROP,
}

data class ContainerClickEvent(
    val container: ContainerSnapshot,
    val slot: ContainerSlot,
    val action: ClickAction,
)

enum class ContainerClickDecision {
    ALLOW,
    CANCEL,
}

fun interface ContainerClickHook {
    fun onSlotClick(event: ContainerClickEvent): ContainerClickDecision
}

fun interface ScreenRenderHook {
    fun onScreenRender(screenTitle: String, mouseX: Int, mouseY: Int, ctx: HudRenderContext2D)
}

// --- Chat, Commands, Tab Completion & Titles ---

sealed interface ChatInterceptResult {
    data object Pass : ChatInterceptResult
    data object Cancel : ChatInterceptResult
    data class Rewrite(val replacementText: String) : ChatInterceptResult
}

fun interface IncomingChatHook {
    fun onIncomingChat(message: ChatMessage): ChatInterceptResult
}

data class OutgoingChatEvent(
    val message: String,
    val isCommand: Boolean,
)

/**
 * Rewrites user-typed outgoing chat or command text (for example alias expansion or class name resolution).
 * Host still enforces hard-blocked destructive command protection on the rewritten output.
 */
fun interface OutgoingChatHook {
    fun onOutgoingChat(event: OutgoingChatEvent): ChatInterceptResult
}

data class CommandSuggestionEntry(
    val text: String,
    val tooltip: String? = null,
)

data class TabCompletionContext(
    val command: String?,
    val start: Int,
    val length: Int,
    val entries: List<CommandSuggestionEntry>,
)

data class TabCompletionResult(
    val start: Int,
    val length: Int,
    val entries: List<CommandSuggestionEntry>,
)

interface TabCompletionHook {
    fun rewritePlayerNames(names: Collection<String>): Collection<String> = names
    fun rewriteCommandSuggestions(context: TabCompletionContext): TabCompletionResult =
        TabCompletionResult(context.start, context.length, context.entries)
}

fun interface TabListEntryHook {
    fun rewriteEntry(rawEntry: String): String?
}

fun interface BossBarHook {
    fun rewriteBossBar(bossBar: BossBarSnapshot): String?
}

enum class TitleKind {
    TITLE,
    SUBTITLE,
    ACTION_BAR,
}

data class TitleEvent @JvmOverloads constructor(
    val kind: TitleKind,
    val text: String,
    val formattedText: String = text,
)

fun interface TitleActionBarHook {
    fun onTitle(event: TitleEvent): ChatInterceptResult
}

// --- Vanilla HUD ---

enum class VanillaHudElement {
    SCOREBOARD,
    BOSS_BAR,
    HEARTS,
    ARMOR,
    FOOD,
    ACTION_BAR,
    PLAYER_TAB_LIST,
    EFFECTS_OVERLAY,
    FIRE_OVERLAY,
    WATER_OVERLAY,
    PORTAL_OVERLAY,
    XP_BAR,
    HOTBAR_TOOLTIP,
    BLOCK_OVERLAY,
}

data class VanillaHudOverride(
    val hide: Boolean = false,
    val offsetX: Int = 0,
    val offsetY: Int = 0,
)

fun interface VanillaHudHook {
    fun evaluate(element: VanillaHudElement): VanillaHudOverride?
}

// --- Input & GUI Events (Read-only observation / legit UI hooks) ---

data class GuiKeyScrollEvent(
    val screenTitle: String,
    val keyCode: Int? = null,
    val scrollDeltaY: Double = 0.0,
    val charTyped: Char? = null,
    val mouseButton: Int? = null,
    val mouseX: Double = 0.0,
    val mouseY: Double = 0.0,
    val ctrlDown: Boolean = false,
    val shiftDown: Boolean = false,
)

fun interface GuiInputHook {
    fun onGuiInput(event: GuiKeyScrollEvent): Boolean
}

/**
 * Registry exposed through [FeatureContext.hooks]. All hook registrations are
 * automatically bound to the owning feature lifecycle and swept on disable/crash.
 */
interface HookRegistry {
    fun onEntityRender(hook: EntityRenderHook): ResourceHandle
    fun onBlockHighlight(hook: BlockHighlightHook): ResourceHandle
    fun onBlockChange(hook: BlockChangeHook): ResourceHandle
    fun onSound(hook: SoundInterceptHook): ResourceHandle
    fun onVisualEnvironment(hook: VisualEnvironmentHook): ResourceHandle
    fun onPlayerInteract(hook: PlayerInteractHook): ResourceHandle
    fun onContainerTooltip(hook: ContainerTooltipHook): ResourceHandle
    fun onContainerTooltipRewrite(hook: ContainerTooltipRewriteHook): ResourceHandle
    fun onContainerSlotOverlay(hook: ContainerSlotOverlayHook): ResourceHandle
    fun onContainerLifecycle(hook: ContainerLifecycleHook): ResourceHandle
    fun onContainerLifecycle(
        onOpen: (ContainerSnapshot) -> Unit = {},
        onClose: (String) -> Unit = {},
    ): ResourceHandle = onContainerLifecycle(object : ContainerLifecycleHook {
        override fun onContainerOpen(container: ContainerSnapshot) = onOpen(container)
        override fun onContainerClose(containerTitle: String) = onClose(containerTitle)
    })
    fun onContainerClick(hook: ContainerClickHook): ResourceHandle
    fun onScreenRender(hook: ScreenRenderHook): ResourceHandle
    fun onIncomingChat(hook: IncomingChatHook): ResourceHandle
    fun onOutgoingChat(hook: OutgoingChatHook): ResourceHandle
    fun onTabCompletion(hook: TabCompletionHook): ResourceHandle
    fun onTabListEntry(hook: TabListEntryHook): ResourceHandle
    fun onBossBar(hook: BossBarHook): ResourceHandle
    fun onTitleOrActionBar(hook: TitleActionBarHook): ResourceHandle
    fun onVanillaHud(hook: VanillaHudHook): ResourceHandle
    fun onGuiInput(hook: GuiInputHook): ResourceHandle
    fun onParticle(hook: ParticleHook): ResourceHandle
    fun onContainerPreRender(hook: ContainerScreenRenderHook): ResourceHandle
    fun onContainerInput(hook: ContainerInputHook): ResourceHandle
    fun registerCustomImage(key: String, bytes: ByteArray): ResourceHandle =
        NoOpHookResourceHandle("custom-image:$key")
}

private class NoOpHookResourceHandle(override val kind: String) : ResourceHandle {
    override val resourceId: String = "$kind-noop"
    override var isDisposed: Boolean = false
    override fun dispose() {
        isDisposed = true
    }
}
