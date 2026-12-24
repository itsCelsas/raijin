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
