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

// --- Containers & Items ---

fun interface ContainerTooltipHook {
    fun appendTooltipLines(item: SkyblockItem, existingLines: List<String>): List<String>
}

data class ContainerSlotOverlay(
    val backgroundColor: Int? = null,
    val borderColor: Int? = null,
    val badgeText: String? = null,
    val badgeColor: Int = 0xFFFFFFFF.toInt(),
)

fun interface ContainerSlotOverlayHook {
    fun evaluate(container: ContainerSnapshot, slot: ContainerSlot): ContainerSlotOverlay?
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

// --- Chat & Titles ---

sealed interface ChatInterceptResult {
    data object Pass : ChatInterceptResult
    data object Cancel : ChatInterceptResult
    data class Rewrite(val replacementText: String) : ChatInterceptResult
}

fun interface IncomingChatHook {
    fun onIncomingChat(message: ChatMessage): ChatInterceptResult
}

enum class TitleKind {
    TITLE,
    SUBTITLE,
    ACTION_BAR,
}

data class TitleEvent(
    val kind: TitleKind,
    val text: String,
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
    fun onSound(hook: SoundInterceptHook): ResourceHandle
    fun onContainerTooltip(hook: ContainerTooltipHook): ResourceHandle
    fun onContainerSlotOverlay(hook: ContainerSlotOverlayHook): ResourceHandle
    fun onContainerClick(hook: ContainerClickHook): ResourceHandle
    fun onIncomingChat(hook: IncomingChatHook): ResourceHandle
    fun onTitleOrActionBar(hook: TitleActionBarHook): ResourceHandle
    fun onVanillaHud(hook: VanillaHudHook): ResourceHandle
    fun onGuiInput(hook: GuiInputHook): ResourceHandle
}
