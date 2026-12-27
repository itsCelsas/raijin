package dev.skyblock.platform.runtime

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.skyblock.platform.sdk.ConfigProfile
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.HudAnchor
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

data class PersistedRaijinState(
    val activeProfileName: String,
    val uiTint: GeneralUiTintConfig,
    val profiles: LinkedHashMap<String, ConfigProfile>,
    val uiPreferences: LinkedHashMap<String, String>,
)

/**
 * Atomic, typed JSON persistence for Raijin profiles, feature configs, HUD anchors,
 * ClickGUI theme tint, and UI layout preferences.
 */
object RaijinConfigStore {
    const val FILE_NAME: String = "raijin-config.json"
    private const val SCHEMA_VERSION: Int = 1
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun configFile(dataRoot: Path): Path = dataRoot.resolve(FILE_NAME)

    fun save(dataRoot: Path, state: PersistedRaijinState) {
        Files.createDirectories(dataRoot)
        val root = JsonObject().apply {
            addProperty("schemaVersion", SCHEMA_VERSION)
            addProperty("activeProfileName", state.activeProfileName)
            add("uiTint", JsonObject().apply {
                addProperty("accentRgb", state.uiTint.accentRgb)
                addProperty("surfaceTintIntensity", state.uiTint.surfaceTintIntensity)
                addProperty("panelOpacity", state.uiTint.panelOpacity)
                addProperty("tintModuleHuds", state.uiTint.tintModuleHuds)
            })
            add("uiPreferences", JsonObject().apply {
                for ((k, v) in state.uiPreferences) {
                    addProperty(k, v)
                }
            })
            add("profiles", JsonObject().apply {
                for ((name, profile) in state.profiles) {
                    add(name, serializeProfile(profile))
                }
            })
        }

        val target = configFile(dataRoot)
        val tmp = dataRoot.resolve("$FILE_NAME.tmp")
        Files.writeString(tmp, gson.toJson(root), StandardCharsets.UTF_8)
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun load(
        dataRoot: Path,
        onCorruptBackup: (Path, Throwable) -> Unit = { _, _ -> },
    ): PersistedRaijinState? {
        val file = configFile(dataRoot)
        if (!Files.isRegularFile(file)) return null

        return try {
            val raw = Files.readString(file, StandardCharsets.UTF_8)
            val root = JsonParser.parseString(raw).asJsonObject
            val activeProfile = root.get("activeProfileName")?.asString?.takeIf { it.isNotBlank() } ?: "M7"

            val tintObj = root.getAsJsonObject("uiTint")
            val uiTint = if (tintObj != null) {
                GeneralUiTintConfig(
                    accentRgb = (tintObj.get("accentRgb")?.asInt ?: GeneralUiTintConfig.DEFAULT_ACCENT_RGB) and 0x00FFFFFF,
                    surfaceTintIntensity = (tintObj.get("surfaceTintIntensity")?.asDouble ?: 0.18).coerceIn(0.0, 1.0),
                    panelOpacity = (tintObj.get("panelOpacity")?.asDouble ?: 0.96).coerceIn(0.25, 1.0),
                    tintModuleHuds = tintObj.get("tintModuleHuds")?.asBoolean ?: true,
                )
            } else {
                GeneralUiTintConfig()
            }

            val prefs = linkedMapOf<String, String>()
            root.getAsJsonObject("uiPreferences")?.entrySet()?.forEach { (k, v) ->
                if (!v.isJsonNull) prefs[k] = v.asString
            }

            val profiles = linkedMapOf<String, ConfigProfile>()
            root.getAsJsonObject("profiles")?.entrySet()?.forEach { (name, elem) ->
                if (elem.isJsonObject) {
                    profiles[name] = deserializeProfile(name, elem.asJsonObject)
                }
            }
            if (profiles.isEmpty()) {
                profiles["M7"] = ConfigProfile("M7")
                profiles["Default"] = ConfigProfile("Default")
            }
            if (activeProfile !in profiles) {
                profiles[activeProfile] = ConfigProfile(activeProfile)
            }

            PersistedRaijinState(
                activeProfileName = activeProfile,
                uiTint = uiTint,
                profiles = profiles,
                uiPreferences = prefs,
            )
        } catch (t: Throwable) {
            val backup = dataRoot.resolve("$FILE_NAME.corrupt-${System.currentTimeMillis()}")
            try {
                Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Throwable) {
            }
            onCorruptBackup(backup, t)
            null
        }
    }

    private fun serializeProfile(profile: ConfigProfile): JsonObject = JsonObject().apply {
        add("enabledFeatures", JsonArray().apply {
            profile.enabledFeatures.sorted().forEach { add(it) }
        })
        add("activeSlotProviders", JsonObject().apply {
            for ((slot, modId) in profile.activeSlotProviders) {
                addProperty(slot, modId)
            }
        })
        add("featureConfigs", JsonObject().apply {
            for ((featureKey, cfgMap) in profile.featureConfigs) {
                add(featureKey, JsonObject().apply {
                    for ((k, v) in cfgMap) {
                        add(k, encodeTypedValue(v))
                    }
                })
            }
        })
        add("hudAnchors", JsonObject().apply {
            for ((anchorKey, anchor) in profile.hudAnchors) {
                add(anchorKey, JsonObject().apply {
                    addProperty("x", anchor.x)
                    addProperty("y", anchor.y)
                    addProperty("scale", anchor.scale)
                    addProperty("visible", anchor.visible)
                    addProperty("sharedCanonical", anchor.sharedCanonical)
                })
            }
        })
    }

    private fun deserializeProfile(name: String, obj: JsonObject): ConfigProfile {
        val enabled = mutableSetOf<String>()
        obj.getAsJsonArray("enabledFeatures")?.forEach { el ->
            if (!el.isJsonNull) enabled.add(el.asString)
        }

        val providers = mutableMapOf<String, String>()
        obj.getAsJsonObject("activeSlotProviders")?.entrySet()?.forEach { (slot, el) ->
            if (!el.isJsonNull) providers[slot] = el.asString
        }

        val featureConfigs = mutableMapOf<String, MutableMap<String, Any>>()
        obj.getAsJsonObject("featureConfigs")?.entrySet()?.forEach { (featureKey, el) ->
            if (el.isJsonObject) {
                val map = mutableMapOf<String, Any>()
                for ((k, valEl) in el.asJsonObject.entrySet()) {
                    decodeTypedValue(valEl)?.let { map[k] = it }
                }
                featureConfigs[featureKey] = map
            }
        }

        val hudAnchors = mutableMapOf<String, HudAnchor>()
        obj.getAsJsonObject("hudAnchors")?.entrySet()?.forEach { (anchorKey, el) ->
            if (el.isJsonObject) {
                val ao = el.asJsonObject
                hudAnchors[anchorKey] = HudAnchor(
                    anchorKey = anchorKey,
                    x = ao.get("x")?.asDouble ?: 0.0,
                    y = ao.get("y")?.asDouble ?: 0.0,
                    scale = (ao.get("scale")?.asDouble ?: 1.0).coerceIn(0.5, 3.0),
                    visible = ao.get("visible")?.asBoolean ?: true,
                    sharedCanonical = ao.get("sharedCanonical")?.asBoolean ?: false,
                )
            }
        }

        return ConfigProfile(
            name = name,
            enabledFeatures = enabled,
            activeSlotProviders = providers,
            featureConfigs = featureConfigs,
            hudAnchors = hudAnchors,
        )
    }

    private fun encodeTypedValue(value: Any): JsonObject = JsonObject().apply {
        when (value) {
            is Boolean -> {
                addProperty("t", "bool")
                addProperty("v", value)
            }
            is Int -> {
                addProperty("t", "int")
                addProperty("v", value)
            }
            is Long -> {
                addProperty("t", "int")
                addProperty("v", value.toInt())
            }
            is Number -> {
                addProperty("t", "double")
                addProperty("v", value.toDouble())
            }
            is String -> {
                addProperty("t", "string")
                addProperty("v", value)
            }
            is Set<*> -> {
                addProperty("t", "set")
                add("v", JsonArray().apply { value.filterIsInstance<String>().forEach { add(it) } })
            }
            is List<*> -> {
                addProperty("t", "list")
                add("v", JsonArray().apply { value.filterIsInstance<String>().forEach { add(it) } })
            }
            is DoubleRangeValue -> {
                addProperty("t", "range")
                addProperty("min", value.min)
                addProperty("max", value.max)
            }
            else -> {
                addProperty("t", "string")
                addProperty("v", value.toString())
            }
        }
    }

    private fun decodeTypedValue(elem: com.google.gson.JsonElement): Any? {
        if (!elem.isJsonObject) return null
        val o = elem.asJsonObject
        return when (o.get("t")?.asString) {
            "bool" -> o.get("v")?.asBoolean
            "int" -> o.get("v")?.asInt
            "double" -> o.get("v")?.asDouble
            "string" -> o.get("v")?.asString
            "set" -> o.getAsJsonArray("v")?.mapNotNull { if (it.isJsonNull) null else it.asString }?.toSet() ?: emptySet<String>()
            "list" -> o.getAsJsonArray("v")?.mapNotNull { if (it.isJsonNull) null else it.asString } ?: emptyList<String>()
            "range" -> {
                val lo = o.get("min")?.asDouble ?: return null
                val hi = o.get("max")?.asDouble ?: return null
                DoubleRangeValue(lo, hi.coerceAtLeast(lo))
            }
            else -> null
        }
    }
}
