package dev.skyblock.platform.runtime

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import dev.skyblock.platform.sdk.ConfigProfile
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.HudAnchor
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PersistedRaijinState(
    val activeProfileName: String,
    val uiTint: GeneralUiTintConfig,
    val profiles: LinkedHashMap<String, ConfigProfile>,
    val uiPreferences: LinkedHashMap<String, String>,
)

data class ConfigLoadOutcome(
    val state: PersistedRaijinState?,
    val unsupportedFutureSchemaVersion: Long? = null,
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
        val tmp = dataRoot.resolve("$FILE_NAME.${UUID.randomUUID()}.tmp")
        val payload = gson.toJson(root).toByteArray(StandardCharsets.UTF_8)
        try {
            FileChannel.open(
                tmp,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            ).use { ch ->
                val buf = ByteBuffer.wrap(payload)
                while (buf.hasRemaining()) ch.write(buf)
                ch.force(true)
            }
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
    }

    fun load(
        dataRoot: Path,
        onCorruptBackup: (Path, Throwable) -> Unit = { _, _ -> },
    ): PersistedRaijinState? = loadWithOutcome(dataRoot, onCorruptBackup).state

    fun loadWithOutcome(
        dataRoot: Path,
        onCorruptBackup: (Path, Throwable) -> Unit = { _, _ -> },
    ): ConfigLoadOutcome {
        val file = configFile(dataRoot)
        if (!Files.isRegularFile(file)) return ConfigLoadOutcome(null)

        val raw = try {
            Files.readString(file, StandardCharsets.UTF_8)
        } catch (_: IOException) {
            // Do not quarantine config on transient IO / permission errors
            return ConfigLoadOutcome(null)
        }

        return try {
            val parsed = JsonParser.parseString(raw)
            if (!parsed.isJsonObject) throw JsonParseException("Root JSON must be an object")
            val root = parsed.asJsonObject
            val versionElem = root.get("schemaVersion")?.takeIf { !it.isJsonNull }
            val version = if (versionElem != null) {
                if (!versionElem.isJsonPrimitive || !versionElem.asJsonPrimitive.isNumber) {
                    throw JsonParseException("schemaVersion must be an integer")
                }
                val bd = versionElem.asBigDecimal.stripTrailingZeros()
                if (bd.scale() > 0) {
                    throw JsonParseException("schemaVersion must be a whole integer, got $versionElem")
                }
                bd.longValueExact()
            } else {
                SCHEMA_VERSION.toLong()
            }
            if (version > SCHEMA_VERSION.toLong()) {
                // Newer schema version from a future Raijin build: do NOT quarantine or overwrite user config
                return ConfigLoadOutcome(state = null, unsupportedFutureSchemaVersion = version)
            }
            val activeProfile = root.get("activeProfileName")?.asString?.takeIf { it.isNotBlank() } ?: DEFAULT_PROFILE_NAME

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
                profiles[DEFAULT_PROFILE_NAME] = newThreadSafeProfile(DEFAULT_PROFILE_NAME)
                profiles["M7"] = newThreadSafeProfile("M7")
            }
            if (activeProfile !in profiles) {
                profiles[activeProfile] = newThreadSafeProfile(activeProfile)
            }

            ConfigLoadOutcome(
                state = PersistedRaijinState(
                    activeProfileName = activeProfile,
                    uiTint = uiTint,
                    profiles = profiles,
                    uiPreferences = prefs,
                )
            )
        } catch (t: Exception) {
            if (t !is JsonParseException && t !is IllegalStateException && t !is UnsupportedOperationException && t !is NumberFormatException) {
                return ConfigLoadOutcome(null)
            }
            val backup = dataRoot.resolve("$FILE_NAME.corrupt-${System.currentTimeMillis()}")
            try {
                Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Throwable) {
            }
            onCorruptBackup(backup, t)
            ConfigLoadOutcome(null)
        }
    }

    fun serializeProfileJson(
        profile: ConfigProfile,
        hudRelAnchors: Map<String, String> = emptyMap(),
        hudStyles: Map<String, String> = emptyMap(),
    ): String {
        val obj = serializeProfile(profile)
        if (hudRelAnchors.isNotEmpty()) {
            obj.add("hudRelAnchors", JsonObject().apply {
                for ((k, v) in hudRelAnchors) addProperty(k, v)
            })
        }
        if (hudStyles.isNotEmpty()) {
            obj.add("hudStyles", JsonObject().apply {
                for ((k, v) in hudStyles) addProperty(k, v)
            })
        }
        return gson.toJson(obj)
    }

    fun deserializeProfileJson(name: String, json: String): ConfigProfile =
        deserializeProfileWithMetadata(name, json).first

    fun deserializeProfileWithRelAnchors(name: String, json: String): Pair<ConfigProfile, Map<String, String>> {
        val (profile, relAnchors, _) = deserializeProfileWithMetadata(name, json)
        return profile to relAnchors
    }

    fun deserializeProfileWithMetadata(name: String, json: String): Triple<ConfigProfile, Map<String, String>, Map<String, String>> {
        val parsed = JsonParser.parseString(json)
        if (!parsed.isJsonObject) throw JsonParseException("Profile payload must be a JSON object")
        val obj = parsed.asJsonObject
        val profile = deserializeProfile(name, obj)
        val relAnchors = linkedMapOf<String, String>()
        obj.getAsJsonObject("hudRelAnchors")?.entrySet()?.forEach { (k, el) ->
            if (!el.isJsonNull) relAnchors[k] = el.asString
        }
        val hudStyles = linkedMapOf<String, String>()
        obj.getAsJsonObject("hudStyles")?.entrySet()?.forEach { (k, el) ->
            if (!el.isJsonNull) hudStyles[k] = el.asString
        }
        return Triple(profile, relAnchors, hudStyles)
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
                    addProperty("x", sanitizeFinite(anchor.x, 0.0))
                    addProperty("y", sanitizeFinite(anchor.y, 0.0))
                    addProperty("scale", sanitizeFinite(anchor.scale, 1.0).coerceIn(0.5, 3.0))
                    addProperty("visible", anchor.visible)
                    addProperty("sharedCanonical", anchor.sharedCanonical)
                })
            }
        })
    }

    fun newThreadSafeProfile(name: String): ConfigProfile = ConfigProfile(
        name = name,
        enabledFeatures = ConcurrentHashMap.newKeySet(),
        activeSlotProviders = ConcurrentHashMap(),
        featureConfigs = ConcurrentHashMap(),
        hudAnchors = ConcurrentHashMap(),
    )

    fun snapshotProfile(source: ConfigProfile): ConfigProfile {
        val enabled = ConcurrentHashMap.newKeySet<String>().apply { addAll(source.enabledFeatures.toList()) }
        val providers = ConcurrentHashMap<String, String>().apply {
            for ((k, v) in source.activeSlotProviders.entries.toList()) put(k, v)
        }
        val configs = ConcurrentHashMap<String, MutableMap<String, Any>>().apply {
            for ((fk, map) in source.featureConfigs.entries.toList()) {
                val copy = ConcurrentHashMap<String, Any>()
                for ((k, v) in map.entries.toList()) copy[k] = v
                put(fk, copy)
            }
        }
        val anchors = ConcurrentHashMap<String, HudAnchor>().apply {
            for ((k, v) in source.hudAnchors.entries.toList()) put(k, v)
        }
        return ConfigProfile(source.name, enabled, providers, configs, anchors)
    }

    const val DEFAULT_PROFILE_NAME: String = "Default"

    private fun deserializeProfile(name: String, obj: JsonObject): ConfigProfile {
        val enabled = ConcurrentHashMap.newKeySet<String>()
        obj.getAsJsonArray("enabledFeatures")?.forEach { el ->
            if (!el.isJsonNull) enabled.add(el.asString)
        }

        val providers = ConcurrentHashMap<String, String>()
        obj.getAsJsonObject("activeSlotProviders")?.entrySet()?.forEach { (slot, el) ->
            if (!el.isJsonNull) providers[slot] = el.asString
        }

        val featureConfigs = ConcurrentHashMap<String, MutableMap<String, Any>>()
        obj.getAsJsonObject("featureConfigs")?.entrySet()?.forEach { (featureKey, el) ->
            if (el.isJsonObject) {
                val map = ConcurrentHashMap<String, Any>()
                for ((k, valEl) in el.asJsonObject.entrySet()) {
                    decodeTypedValue(valEl)?.let { map[k] = it }
                }
                featureConfigs[featureKey] = map
            }
        }

        val hudAnchors = ConcurrentHashMap<String, HudAnchor>()
        obj.getAsJsonObject("hudAnchors")?.entrySet()?.forEach { (anchorKey, el) ->
            if (el.isJsonObject) {
                val ao = el.asJsonObject
                hudAnchors[anchorKey] = HudAnchor(
                    anchorKey = anchorKey,
                    x = sanitizeFinite(ao.get("x")?.asDouble, 0.0),
                    y = sanitizeFinite(ao.get("y")?.asDouble, 0.0),
                    scale = sanitizeFinite(ao.get("scale")?.asDouble, 1.0).coerceIn(0.5, 3.0),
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
                addProperty("t", "long")
                addProperty("v", value)
            }
            is Number -> {
                val d = value.toDouble()
                addProperty("t", "double")
                addProperty("v", if (d.isFinite()) d else 0.0)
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
                addProperty("min", sanitizeFinite(value.min, 0.0))
                addProperty("max", sanitizeFinite(value.max, 0.0))
            }
            else -> {
                addProperty("t", "string")
                addProperty("v", value.toString())
            }
        }
    }

    private fun sanitizeFinite(value: Double?, fallback: Double): Double =
        if (value != null && value.isFinite()) value else fallback

    private fun decodeTypedValue(elem: com.google.gson.JsonElement): Any? {
        if (!elem.isJsonObject) return null
        val o = elem.asJsonObject
        return when (o.get("t")?.asString) {
            "bool" -> o.get("v")?.asBoolean
            "int" -> o.get("v")?.asInt
            "long" -> o.get("v")?.asLong
            "double" -> o.get("v")?.asDouble?.takeIf { it.isFinite() }
            "string" -> o.get("v")?.asString
            "set" -> o.getAsJsonArray("v")?.mapNotNull { if (it.isJsonNull) null else it.asString }?.toSet() ?: emptySet<String>()
            "list" -> o.getAsJsonArray("v")?.mapNotNull { if (it.isJsonNull) null else it.asString } ?: emptyList<String>()
            "range" -> {
                val lo = o.get("min")?.asDouble?.takeIf { it.isFinite() } ?: return null
                val hi = o.get("max")?.asDouble?.takeIf { it.isFinite() } ?: return null
                DoubleRangeValue(lo, hi.coerceAtLeast(lo))
            }
            else -> null
        }
    }
}
