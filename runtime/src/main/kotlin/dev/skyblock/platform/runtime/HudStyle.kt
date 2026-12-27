package dev.skyblock.platform.runtime

/**
 * Per-HUD font rendering override.
 * [GLOBAL] inherits Raijin's global HUD font preference (Inter vs Texture Pack).
 */
enum class HudFontMode(val prefValue: String, val label: String) {
    GLOBAL("global", "Global"),
    INTER("inter", "Inter"),
    PACK("pack", "Pack Font");

    fun next(): HudFontMode = when (this) {
        GLOBAL -> INTER
        INTER -> PACK
        PACK -> GLOBAL
    }

    companion object {
        fun fromPref(raw: String?): HudFontMode = when (raw?.trim()?.lowercase()) {
            "inter" -> INTER
            "pack", "minecraft", "vanilla" -> PACK
            else -> GLOBAL
        }
    }
}

/**
 * Per-HUD background surface override.
 * [GLOBAL] inherits the global Invisible HUD Backgrounds & Map Border settings.
 */
enum class HudSurfaceMode(val prefValue: String, val label: String) {
    GLOBAL("global", "Global"),
    CARD("card", "Card"),
    BORDER("border", "Border"),
    INVISIBLE("invisible", "None");

    fun next(): HudSurfaceMode = when (this) {
        GLOBAL -> CARD
        CARD -> BORDER
        BORDER -> INVISIBLE
        INVISIBLE -> GLOBAL
    }

    companion object {
        fun fromPref(raw: String?): HudSurfaceMode = when (raw?.trim()?.lowercase()) {
            "card", "glass" -> CARD
            "border", "outline" -> BORDER
            "invisible", "none", "hidden" -> INVISIBLE
            else -> GLOBAL
        }
    }
}

/**
 * Resolved per-widget surface rendering mode passed to the active [HudStyledRenderContext].
 */
enum class ResolvedHudSurfaceMode {
    CARD,
    BORDER,
    INVISIBLE,
}

/**
 * Optional capability implemented by host 2D HUD render contexts so [PlatformRuntime.renderHudWidgets]
 * can scope per-widget font rendering (Inter vs Resource Pack) and surface mode (Card / Border / None)
 * without altering the binary SDK contract for external modules.
 */
interface HudStyledRenderContext {
    fun beginHudWidgetStyle(
        anchorKey: String,
        displayName: String,
        baseWidth: Int,
        baseHeight: Int,
        useInterFont: Boolean,
        surfaceMode: ResolvedHudSurfaceMode,
    )

    fun endHudWidgetStyle()
}

object HudStyleResolver {
    private val MAP_TOKEN_REGEX = Regex("""(^|[^a-z0-9])(map|minimap)($|[^a-z0-9])""", RegexOption.IGNORE_CASE)

    fun isMapHudWidget(anchorKey: String, displayName: String): Boolean =
        MAP_TOKEN_REGEX.containsMatchIn(anchorKey) || MAP_TOKEN_REGEX.containsMatchIn(displayName)
}
