package dev.raijin.api

/**
 * Canonical cross-mod category grouping used when combining features from multiple mods
 * in Raijin's unified "All Mods" view. Single-mod views always preserve each mod's native categories.
 */
enum class CanonicalCategory(
    val displayName: String,
    val defaultOrder: Int,
    val iconKey: String,
) {
    DUNGEONS("Dungeons", 0, "dungeons"),
    FLOOR7_BOSS("Floor 7 & Boss", 1, "combat"),
    SKYBLOCK("SkyBlock", 2, "general"),
    RENDER_VISUAL("Render & Visual", 3, "hud"),
    NETHER_KUUDRA("Nether & Kuudra", 4, "slayers"),
    GENERAL("General", 5, "general"),
    MISC("Misc", 6, "all"),
    DEV("Dev", 7, "terminal");

    companion object {
        fun infer(rawName: String): CanonicalCategory {
            val n = rawName.trim().lowercase()
            return when {
                n.contains("floor 7") || n.contains("floor7") || n == "f7" || n.contains("boss") -> FLOOR7_BOSS
                n.contains("dungeon") -> DUNGEONS
                n.contains("nether") || n.contains("kuudra") || n.contains("crimson") || n.contains("slayer") -> NETHER_KUUDRA
                n.contains("render") || n.contains("visual") || n.contains("hud") || n.contains("overlay") -> RENDER_VISUAL
                n.contains("skyblock") || n.contains("farming") || n.contains("mining") || n.contains("garden") -> SKYBLOCK
                n.contains("dev") || n.contains("debug") -> DEV
                n.contains("misc") || n.contains("other") -> MISC
                else -> GENERAL
            }
        }
    }
}

/**
 * Normalized keyboard or mouse keybind value using Minecraft 26.3 SDL3 / Raijin encoded codes.
 *
 * Encoded code convention:
 * - `> 0`: SDL3 keyboard scancode (e.g. `4..29` = A..Z, `229` = RShift)
 * - `-101..-108`: SDL3 mouse buttons (`-101` = LMB/1, `-102` = MMB/2, `-103` = RMB/3, `-104` = M4/4, `-105` = M5/5)
 * - `<= 0` (outside `-108..-101`): Unbound (`-1` or `0`)
 */
data class UnifiedKeybindValue(
    val encodedCode: Int,
    val displayOverride: String? = null,
) {
    val isMouse: Boolean get() = encodedCode in -108..-101
    val mouseButton: Int get() = if (isMouse) -100 - encodedCode else -1
    val keyCode: Int get() = if (encodedCode > 0) encodedCode else -1
    val isBound: Boolean get() = encodedCode > 0 || isMouse

    companion object {
        val UNBOUND = UnifiedKeybindValue(-1)

        fun keyboard(scancode: Int, displayOverride: String? = null): UnifiedKeybindValue =
            if (scancode > 0) UnifiedKeybindValue(scancode, displayOverride) else UNBOUND

        fun mouse(sdlMouseButton: Int, displayOverride: String? = null): UnifiedKeybindValue =
            if (sdlMouseButton in 1..8) UnifiedKeybindValue(-100 - sdlMouseButton, displayOverride) else UNBOUND

        fun fromEncoded(code: Int, displayOverride: String? = null): UnifiedKeybindValue =
            if (code > 0 || code in -108..-101) UnifiedKeybindValue(code, displayOverride) else UNBOUND
    }
}

/**
 * Represents one Minecraft chat formatting color code option (e.g., `&a` Green).
 */
data class ColorCodeOption(
    val codeChar: Char,
    val name: String,
    val argb: Int,
) {
    val formattedTag: String get() = "&$codeChar"

    companion object {
        val MINECRAFT_DEFAULTS: List<ColorCodeOption> = listOf(
            ColorCodeOption('0', "Black", 0xFF000000.toInt()),
            ColorCodeOption('1', "Dark Blue", 0xFF0000AA.toInt()),
            ColorCodeOption('2', "Dark Green", 0xFF00AA00.toInt()),
            ColorCodeOption('3', "Dark Aqua", 0xFF00AAAA.toInt()),
            ColorCodeOption('4', "Dark Red", 0xFFAA0000.toInt()),
            ColorCodeOption('5', "Dark Purple", 0xFFAA00AA.toInt()),
            ColorCodeOption('6', "Gold", 0xFFFFAA00.toInt()),
            ColorCodeOption('7', "Gray", 0xFFAAAAAA.toInt()),
            ColorCodeOption('8', "Dark Gray", 0xFF555555.toInt()),
            ColorCodeOption('9', "Blue", 0xFF5555FF.toInt()),
            ColorCodeOption('a', "Green", 0xFF55FF55.toInt()),
            ColorCodeOption('b', "Aqua", 0xFF55FFFF.toInt()),
            ColorCodeOption('c', "Red", 0xFFFF5555.toInt()),
            ColorCodeOption('d', "Light Purple", 0xFFFF55FF.toInt()),
            ColorCodeOption('e', "Yellow", 0xFFFFFF55.toInt()),
            ColorCodeOption('f', "White", 0xFFFFFFFF.toInt()),
        )
    }
}

/**
 * Sound option presented in Raijin's searchable sound picker popover.
 */
data class SoundOption(
    val id: String,
    val displayName: String,
)

/**
 * Unified, live two-way synced setting abstraction covering Odin, NoammAddons, and future mods.
 * Every setting reads and writes directly against the owning mod's live state and evaluates
 * [isVisible] dynamically on every frame.
 */
sealed class UnifiedSetting {
    abstract val id: String
    abstract val name: String
    abstract val description: String
    abstract val section: String?
    abstract val isVisible: () -> Boolean
    abstract val isModified: () -> Boolean
    abstract val reset: () -> Unit

    class Toggle(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val defaultValue: Boolean = false,
        val get: () -> Boolean,
        val set: (Boolean) -> Unit,
        override val isModified: () -> Boolean = { get() != defaultValue },
        override val reset: () -> Unit = { set(defaultValue) },
    ) : UnifiedSetting()

    class NumberSlider(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val min: Double,
        val max: Double,
        val step: Double = 0.1,
        val unitSuffix: String = "",
        val isInteger: Boolean = false,
        val defaultValue: Double,
        val get: () -> Double,
        val set: (Double) -> Unit,
        val formatValue: ((Double) -> String)? = null,
        override val isModified: () -> Boolean = { kotlin.math.abs(get() - defaultValue) > 1e-6 },
        override val reset: () -> Unit = { set(defaultValue) },
    ) : UnifiedSetting()

    class RangeSlider(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val min: Double,
        val max: Double,
        val step: Double = 1.0,
        val unitSuffix: String = "",
        val isInteger: Boolean = false,
        val defaultStart: Double,
        val defaultEnd: Double,
        val getStart: () -> Double,
        val getEnd: () -> Double,
        val setRange: (Double, Double) -> Unit,
        override val isModified: () -> Boolean = {
            kotlin.math.abs(getStart() - defaultStart) > 1e-6 || kotlin.math.abs(getEnd() - defaultEnd) > 1e-6
        },
        override val reset: () -> Unit = { setRange(defaultStart, defaultEnd) },
    ) : UnifiedSetting()

    class Selector(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val options: List<String>,
        val defaultIndex: Int = 0,
        val getIndex: () -> Int,
        val setIndex: (Int) -> Unit,
        override val isModified: () -> Boolean = { getIndex() != defaultIndex },
        override val reset: () -> Unit = { setIndex(defaultIndex) },
    ) : UnifiedSetting() {
        fun currentOption(): String = options.getOrElse(getIndex().coerceIn(0, (options.size - 1).coerceAtLeast(0))) { "" }
    }

    /**
     * Collapsible group header (e.g. Odin's `DropdownSetting`). Toggling [setExpanded] updates
     * the underlying mod's boolean state so dependent settings immediately show or hide.
     */
    class DropdownGroup(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val defaultExpanded: Boolean = false,
        val isExpanded: () -> Boolean,
        val setExpanded: (Boolean) -> Unit,
        override val isModified: () -> Boolean = { false },
        override val reset: () -> Unit = { setExpanded(defaultExpanded) },
    ) : UnifiedSetting()

    class MultiCheckbox(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val options: () -> List<String>,
        val isChecked: (String) -> Boolean,
        val setChecked: (String, Boolean) -> Unit,
        override val isModified: () -> Boolean = { false },
        override val reset: () -> Unit = {},
    ) : UnifiedSetting()

    class Color(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val allowAlpha: Boolean = true,
        val defaultArgb: Int,
        val getArgb: () -> Int,
        val setArgb: (Int) -> Unit,
        override val isModified: () -> Boolean = { getArgb() != defaultArgb },
        override val reset: () -> Unit = { setArgb(defaultArgb) },
    ) : UnifiedSetting()

    class ColorCode(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val options: List<ColorCodeOption> = ColorCodeOption.MINECRAFT_DEFAULTS,
        val defaultCodeChar: Char = 'f',
        val getCodeChar: () -> Char,
        val setCodeChar: (Char) -> Unit,
        override val isModified: () -> Boolean = { !getCodeChar().equals(defaultCodeChar, ignoreCase = true) },
        override val reset: () -> Unit = { setCodeChar(defaultCodeChar) },
    ) : UnifiedSetting() {
        fun currentOption(): ColorCodeOption {
            val c = getCodeChar()
            return options.firstOrNull { it.codeChar.equals(c, ignoreCase = true) } ?: options.first()
        }
    }

    class Keybind(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val isFeatureToggle: Boolean = false,
        val defaultKeybind: UnifiedKeybindValue = UnifiedKeybindValue.UNBOUND,
        val getKeybind: () -> UnifiedKeybindValue,
        val setKeybind: (UnifiedKeybindValue) -> Unit,
        val onPress: (() -> Unit)? = null,
        override val isModified: () -> Boolean = { getKeybind().encodedCode != defaultKeybind.encodedCode },
        override val reset: () -> Unit = { setKeybind(defaultKeybind) },
    ) : UnifiedSetting()

    class TextInput(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val placeholder: String = "",
        val maxLength: Int = 128,
        val defaultValue: String = "",
        val get: () -> String,
        val set: (String) -> Unit,
        override val isModified: () -> Boolean = { get() != defaultValue },
        override val reset: () -> Unit = { set(defaultValue) },
    ) : UnifiedSetting()

    class Action(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val buttonLabel: String = name,
        val invoke: () -> Unit,
    ) : UnifiedSetting() {
        override val isModified: () -> Boolean = { false }
        override val reset: () -> Unit = {}
    }

    class Sound(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val defaultSoundId: String,
        val getSoundId: () -> String,
        val getPrettyName: () -> String = { getSoundId().substringAfterLast(':').substringAfterLast('.') },
        val setSoundId: (String) -> Unit,
        val availableSounds: () -> List<SoundOption> = { emptyList() },
        val playPreview: (() -> Unit)? = null,
        override val isModified: () -> Boolean = { getSoundId() != defaultSoundId },
        override val reset: () -> Unit = { setSoundId(defaultSoundId) },
    ) : UnifiedSetting()

    class HudControl(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val isToggleable: Boolean = true,
        val isHudEnabled: () -> Boolean,
        val setHudEnabled: (Boolean) -> Unit,
        val openHudEditor: (() -> Unit)? = null,
        val resetHud: (() -> Unit)? = null,
        val summary: () -> String = { "" },
        override val isModified: () -> Boolean = { false },
        override val reset: () -> Unit = { resetHud?.invoke() },
    ) : UnifiedSetting()

    class ListEditor(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val canEdit: Boolean = true,
        val getItems: () -> List<String>,
        val setItems: (List<String>) -> Unit,
        val readOnlySummary: (() -> String)? = null,
        override val isModified: () -> Boolean = { false },
        override val reset: () -> Unit = {},
    ) : UnifiedSetting()

    class MapEditor(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
        val canEdit: Boolean = true,
        val getEntries: () -> List<Pair<String, String>>,
        val setEntry: (String, String) -> Unit,
        val removeEntry: (String) -> Unit,
        val readOnlySummary: (() -> String)? = null,
        override val isModified: () -> Boolean = { false },
        override val reset: () -> Unit = {},
    ) : UnifiedSetting()

    class SectionHeader(
        override val id: String,
        override val name: String,
        override val description: String = "",
        override val section: String? = null,
        override val isVisible: () -> Boolean = { true },
    ) : UnifiedSetting() {
        override val isModified: () -> Boolean = { false }
        override val reset: () -> Unit = {}
    }
}

/**
 * Quick mod-level action exposed in Raijin's Command Palette and HUD/Quick Actions menu.
 */
data class UnifiedModAction(
    val id: String,
    val label: String,
    val description: String = "",
    val invoke: () -> Unit,
)

/**
 * A single toggleable feature/module belonging to a [UnifiedMod].
 */
data class UnifiedFeature(
    val modId: String,
    val modName: String,
    val modAccentRgb: Int,
    val id: String,
    val name: String,
    val description: String = "",
    val categoryId: String,
    val categoryName: String,
    val canonicalCategory: CanonicalCategory = CanonicalCategory.infer(categoryName),
    val isEnabled: () -> Boolean,
    val setEnabled: (Boolean) -> Unit,
    val toggle: () -> Unit = { setEnabled(!isEnabled()) },
    val alwaysActive: Boolean = false,
    val isDev: Boolean = false,
    val settings: () -> List<UnifiedSetting> = { emptyList() },
    val toggleKeybind: (() -> UnifiedKeybindValue?)? = null,
    val setToggleKeybind: ((UnifiedKeybindValue) -> Unit)? = null,
    val hasHudElements: Boolean = false,
    val openHudEditor: (() -> Unit)? = null,
    val openCustomScreen: (() -> Unit)? = null,
    val resetAll: () -> Unit = {
        for (s in settings()) {
            try {
                s.reset()
            } catch (_: Throwable) {
            }
        }
    },
    val onSave: () -> Unit = {},
) {
    val qualifiedId: String get() = "$modId:$id"
}

/**
 * A native category belonging to a [UnifiedMod].
 */
data class UnifiedCategory(
    val id: String,
    val name: String,
    val canonicalGroup: CanonicalCategory = CanonicalCategory.infer(name),
    val order: Int = canonicalGroup.defaultOrder,
    val features: () -> List<UnifiedFeature>,
)

/**
 * A mod registered into Raijin's Unified ClickGUI Hub (either via a built-in adapter like Odin / NoammAddons
 * or via the public [RaijinEntrypoint] / [RaijinApi] registration API).
 */
data class UnifiedMod(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val description: String = "",
    val accentRgb: Int = GeneralUiTintConfig.DEFAULT_ACCENT_RGB,
    val badgeCode: String = name.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { "MD" },
    val handlesOwnKeybinds: Boolean = false,
    val categories: () -> List<UnifiedCategory>,
    val quickActions: () -> List<UnifiedModAction> = { emptyList() },
    val openHudEditor: (() -> Unit)? = null,
    val openNativeGui: (() -> Unit)? = null,
    val onSave: () -> Unit = {},
) {
    fun allFeatures(): List<UnifiedFeature> = categories().flatMap { it.features() }
}
