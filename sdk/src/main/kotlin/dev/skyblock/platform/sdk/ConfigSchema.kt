package dev.skyblock.platform.sdk

/**
 * Declarative configuration field rendered by the host ClickGUI.
 * Modules never build fragmented custom settings screens.
 */
sealed interface ConfigField<T> {
    val key: String
    val label: String
    val description: String
    val defaultValue: T
}

data class ToggleField(
    override val key: String,
    override val label: String,
    override val defaultValue: Boolean,
    override val description: String = "",
) : ConfigField<Boolean>

data class SliderField(
    override val key: String,
    override val label: String,
    override val defaultValue: Double,
    val min: Double,
    val max: Double,
    val step: Double = 0.05,
    val unitSuffix: String = "",
    override val description: String = "",
) : ConfigField<Double> {
    init {
        require(max > min) { "Slider max ($max) must exceed min ($min)" }
        require(step > 0.0) { "Slider step ($step) must be positive" }
    }

    fun clamp(value: Double): Double = value.coerceIn(min, max)
}

data class DropdownField(
    override val key: String,
    override val label: String,
    val options: List<String>,
    override val defaultValue: String,
    override val description: String = "",
) : ConfigField<String> {
    init {
        require(options.isNotEmpty()) { "Dropdown must have at least one option" }
        require(defaultValue in options) { "Default option '$defaultValue' must be in $options" }
    }
}

data class ColorField(
    override val key: String,
    override val label: String,
    override val defaultValue: Int,
    val allowAlpha: Boolean = false,
    override val description: String = "",
) : ConfigField<Int>

/**
 * Keybind configuration field using canonical SDL3 USB HID scancodes on Minecraft 26.3:
 * `A..Z = 4..29` (for example `L = 15`, `M = 16`, `R = 21`), `1..9 = 30..38`, `0 = 39`,
 * `Enter = 40`, `Esc = 41`, `Backspace = 42`, `Tab = 43`, `Space = 44`, `Delete = 76`,
 * `Right..Up = 79..82`, mouse buttons `-101..-108` (`-100 - sdlButton`), and `-1` for unbound.
 */
data class KeybindField(
    override val key: String,
    override val label: String,
    override val defaultValue: Int,
    override val description: String = "",
) : ConfigField<Int>

data class TextField(
    override val key: String,
    override val label: String,
    override val defaultValue: String,
    val placeholder: String = "",
    val maxLength: Int = 128,
    override val description: String = "",
) : ConfigField<String>

data class PreviewField(
    override val key: String,
    override val label: String,
    val previewHeight: Int = 48,
    override val description: String = "",
) : ConfigField<Unit> {
    override val defaultValue: Unit = Unit
}

data class MultiCheckboxField(
    override val key: String,
    override val label: String,
    val options: List<String>,
    override val defaultValue: Set<String> = emptySet(),
    override val description: String = "",
) : ConfigField<Set<String>> {
    init {
        require(options.isNotEmpty()) { "MultiCheckbox must have at least one option" }
        require(defaultValue.all { it in options }) { "Default selections $defaultValue must all be in $options" }
    }
}

data class DoubleRangeValue(
    val min: Double,
    val max: Double,
) {
    init {
        require(max >= min) { "Range max ($max) must be >= min ($min)" }
    }
}

data class RangeSliderField(
    override val key: String,
    override val label: String,
    override val defaultValue: DoubleRangeValue,
    val min: Double,
    val max: Double,
    val step: Double = 0.05,
    val unitSuffix: String = "",
    override val description: String = "",
) : ConfigField<DoubleRangeValue> {
    init {
        require(max > min) { "RangeSlider max ($max) must exceed min ($min)" }
        require(step > 0.0) { "RangeSlider step ($step) must be positive" }
    }

    fun clamp(value: DoubleRangeValue): DoubleRangeValue {
        val lo = value.min.coerceIn(min, max)
        val hi = value.max.coerceIn(lo, max)
        return DoubleRangeValue(lo, hi)
    }
}

data class StringListField(
    override val key: String,
    override val label: String,
    override val defaultValue: List<String> = emptyList(),
    override val description: String = "",
) : ConfigField<List<String>>

data class SoundField(
    override val key: String,
    override val label: String,
    override val defaultValue: String,
    override val description: String = "",
) : ConfigField<String>

/**
 * Typed declarative schema owned by a feature.
 */
data class ConfigSchema(
    val fields: List<ConfigField<*>>,
) {
    init {
        val dupes = fields.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
        require(dupes.isEmpty()) { "Duplicate config keys in schema: $dupes" }
    }

    fun field(key: String): ConfigField<*>? = fields.firstOrNull { it.key == key }

    companion object {
        val EMPTY = ConfigSchema(emptyList())
    }
}

fun interface ConfigChangeListener {
    fun onChanged(key: String, newValue: Any?)
}

/**
 * Typed live config accessor backed by host persistence and profiles.
 */
interface ConfigValues {
    fun getBoolean(key: String, default: Boolean = false): Boolean
    fun getDouble(key: String, default: Double = 0.0): Double
    fun getString(key: String, default: String = ""): String
    fun getColor(key: String, default: Int = 0xFFFFFFFF.toInt()): Int
    fun getKeybind(key: String, default: Int = -1): Int
    fun getStringSet(key: String, default: Set<String> = emptySet()): Set<String> = default
    fun getStringList(key: String, default: List<String> = emptyList()): List<String> = default
    fun getRange(key: String, default: DoubleRangeValue = DoubleRangeValue(0.0, 1.0)): DoubleRangeValue = default
    fun set(key: String, value: Any)
    fun snapshot(): Map<String, Any>
}

/**
 * Named player profile (e.g. "M7", "Kuudra", "Default") storing feature toggles,
 * active canonical providers, feature config values, and shared HUD anchors.
 */
data class ConfigProfile(
    val name: String,
    val enabledFeatures: MutableSet<String> = mutableSetOf(),
    val activeSlotProviders: MutableMap<String, String> = mutableMapOf(),
    val featureConfigs: MutableMap<String, MutableMap<String, Any>> = mutableMapOf(),
    val hudAnchors: MutableMap<String, HudAnchor> = mutableMapOf(),
)
