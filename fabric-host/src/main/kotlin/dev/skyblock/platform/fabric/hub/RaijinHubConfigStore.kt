package dev.skyblock.platform.fabric.hub

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.raijin.api.GeneralUiTintConfig
import dev.raijin.api.ThemeTintProvider
import dev.raijin.api.UiThemeTokens
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

data class SavedPanelLayout(
    var x: Int,
    var y: Int,
    var collapsed: Boolean = false,
    var userPositioned: Boolean = false,
)

enum class AutoArrangeDragMode(val id: String, val label: String) {
    DISABLE_DRAGGING("disable", "Disable"),
    TURN_OFF_AUTO_ARRANGE("turn_off", "Turn Off"),
    ;

    companion object {
        fun fromId(raw: String?): AutoArrangeDragMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: TURN_OFF_AUTO_ARRANGE
    }
}

/**
 * Persists Raijin ClickGUI Hub preferences, theme tokens, panel positions, and favorites
 * to `config/raijin/hub-config.json` with safe atomic writes.
 */
class RaijinHubConfigStore(
    private val configFile: Path?,
) : ThemeTintProvider {

    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "raijin-config-io").apply { isDaemon = true }
    }

    @Volatile
    private var tintConfig: GeneralUiTintConfig = GeneralUiTintConfig()

    @Volatile
    private var resolvedTokens: UiThemeTokens = tintConfig.toTokens()

    @Volatile
    var activeThemePresetId: String = "obsidian"

    @Volatile
    var autoScale: Boolean = true

    @Volatile
    var clickGuiScale: Double = 1.0

    @Volatile
    var reducedMotion: Boolean = false

    @Volatile
    var activeModFilter: String = MOD_FILTER_ALL

    @Volatile
    var showDevFeatures: Boolean = false

    @Volatile
    var mergeCategoriesInAllView: Boolean = true

    @Volatile
    var autoArrangePanels: Boolean = true

    @Volatile
    var autoArrangeDragMode: AutoArrangeDragMode = AutoArrangeDragMode.TURN_OFF_AUTO_ARRANGE

    val favoriteFeatures: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val recentColors: CopyOnWriteArrayList<Int> = CopyOnWriteArrayList()
    val savedColorPresets: CopyOnWriteArrayList<Int> = CopyOnWriteArrayList()
    val panelLayouts: ConcurrentHashMap<String, SavedPanelLayout> = ConcurrentHashMap()

    init {
        load()
    }

    override fun currentConfig(): GeneralUiTintConfig = tintConfig

    override fun currentTokens(): UiThemeTokens = resolvedTokens

    fun updateTint(updated: GeneralUiTintConfig) {
        tintConfig = updated
        resolvedTokens = updated.toTokens()
    }

    fun recordRecentColor(argb: Int) {
        recentColors.remove(argb)
        recentColors.add(0, argb)
        while (recentColors.size > 8) {
            recentColors.removeAt(recentColors.lastIndex)
        }
    }

    fun addColorPreset(argb: Int): Boolean {
        val existed = savedColorPresets.remove(argb)
        savedColorPresets.add(0, argb)
        while (savedColorPresets.size > MAX_SAVED_COLOR_PRESETS) {
            savedColorPresets.removeAt(savedColorPresets.lastIndex)
        }
        saveAsync()
        return !existed
    }

    fun removeColorPreset(argb: Int): Boolean {
        val removed = savedColorPresets.remove(argb)
        if (removed) saveAsync()
        return removed
    }

    fun toggleFavorite(qualifiedFeatureId: String): Boolean {
        return if (favoriteFeatures.contains(qualifiedFeatureId)) {
            favoriteFeatures.remove(qualifiedFeatureId)
            false
        } else {
            favoriteFeatures.add(qualifiedFeatureId)
            true
        }
    }

    fun isFavorite(qualifiedFeatureId: String): Boolean = favoriteFeatures.contains(qualifiedFeatureId)

    fun load() {
        val file = configFile ?: return
        if (!Files.isRegularFile(file)) return
        try {
            val root = JsonParser.parseString(Files.readString(file)).asJsonObject
            val accent = root.get("accentRgb")?.asInt ?: GeneralUiTintConfig.DEFAULT_ACCENT_RGB
            val tint = (root.get("surfaceTintIntensity")?.asDouble ?: 0.0).coerceIn(0.0, 1.0)
            val opacity = (root.get("panelOpacity")?.asDouble ?: 0.94).coerceIn(0.45, 1.0)
            updateTint(GeneralUiTintConfig(accent, tint, opacity))

            activeThemePresetId = root.get("activeThemePresetId")?.asString ?: "obsidian"
            autoScale = root.get("autoScale")?.asBoolean ?: true
            clickGuiScale = (root.get("clickGuiScale")?.asDouble ?: 1.0).coerceIn(MIN_SCALE, MAX_SCALE)
            reducedMotion = root.get("reducedMotion")?.asBoolean ?: false
            activeModFilter = root.get("activeModFilter")?.asString ?: MOD_FILTER_ALL
            showDevFeatures = root.get("showDevFeatures")?.asBoolean ?: false
            mergeCategoriesInAllView = root.get("mergeCategoriesInAllView")?.asBoolean ?: true
            autoArrangePanels = root.get("autoArrangePanels")?.asBoolean ?: true
            autoArrangeDragMode = AutoArrangeDragMode.fromId(root.get("autoArrangeDragMode")?.asString)

            favoriteFeatures.clear()
            root.getAsJsonArray("favoriteFeatures")?.forEach { el ->
                if (el.isJsonPrimitive) favoriteFeatures.add(el.asString)
            }

            recentColors.clear()
            root.getAsJsonArray("recentColors")?.forEach { el ->
                if (el.isJsonPrimitive) recentColors.add(el.asInt)
            }

            savedColorPresets.clear()
            root.getAsJsonArray("savedColorPresets")?.forEach { el ->
                if (el.isJsonPrimitive) savedColorPresets.add(el.asInt)
            }

            panelLayouts.clear()
            root.getAsJsonObject("panels")?.entrySet()?.forEach { (key, el) ->
                if (el.isJsonObject) {
                    val obj = el.asJsonObject
                    panelLayouts[key] = SavedPanelLayout(
                        x = obj.get("x")?.asInt ?: 20,
                        y = obj.get("y")?.asInt ?: 20,
                        collapsed = obj.get("collapsed")?.asBoolean ?: false,
                        userPositioned = obj.get("userPositioned")?.asBoolean ?: false,
                    )
                }
            }
        } catch (_: Throwable) {
            // Preserve defaults if hub-config.json is corrupt
        }
    }

    @Synchronized
    fun save(): Boolean {
        val file = configFile ?: return true
        return try {
            Files.createDirectories(file.parent)
            val root = JsonObject().apply {
                addProperty("schemaVersion", 1)
                addProperty("accentRgb", tintConfig.accentRgb and 0x00FFFFFF)
                addProperty("surfaceTintIntensity", tintConfig.surfaceTintIntensity)
                addProperty("panelOpacity", tintConfig.panelOpacity)
                addProperty("activeThemePresetId", activeThemePresetId)
                addProperty("autoScale", autoScale)
                addProperty("clickGuiScale", clickGuiScale)
                addProperty("reducedMotion", reducedMotion)
                addProperty("activeModFilter", activeModFilter)
                addProperty("showDevFeatures", showDevFeatures)
                addProperty("mergeCategoriesInAllView", mergeCategoriesInAllView)
                addProperty("autoArrangePanels", autoArrangePanels)
                addProperty("autoArrangeDragMode", autoArrangeDragMode.id)

                val favArr = JsonArray()
                favoriteFeatures.sorted().forEach { favArr.add(it) }
                add("favoriteFeatures", favArr)

                val rcArr = JsonArray()
                recentColors.take(8).forEach { rcArr.add(it) }
                add("recentColors", rcArr)

                val savedPresetsArr = JsonArray()
                savedColorPresets.take(MAX_SAVED_COLOR_PRESETS).forEach { savedPresetsArr.add(it) }
                add("savedColorPresets", savedPresetsArr)

                val panelsObj = JsonObject()
                for ((key, state) in panelLayouts.entries.sortedBy { it.key }) {
                    panelsObj.add(
                        key,
                        JsonObject().apply {
                            addProperty("x", state.x)
                            addProperty("y", state.y)
                            addProperty("collapsed", state.collapsed)
                            addProperty("userPositioned", state.userPositioned)
                        },
                    )
                }
                add("panels", panelsObj)
            }
            val tmp = file.resolveSibling("${file.fileName}.tmp")
            Files.writeString(tmp, gson.toJson(root))
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: Throwable) {
            try {
                val tmp = file.resolveSibling("${file.fileName}.tmp")
                if (Files.exists(tmp)) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
                    true
                } else {
                    false
                }
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun saveAsync() {
        if (configFile == null) return
        ioExecutor.submit { save() }
    }

    fun shutdown() {
        ioExecutor.shutdown()
        try {
            ioExecutor.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        save()
    }

    companion object {
        const val MOD_FILTER_ALL: String = "all"
        const val MIN_SCALE: Double = 0.50
        const val MAX_SCALE: Double = 1.50
        const val MAX_SAVED_COLOR_PRESETS: Int = 18
    }
}
