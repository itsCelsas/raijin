package dev.skyblock.platform.fabric.hub

import dev.raijin.api.CanonicalCategory
import dev.raijin.api.ColorCodeOption
import dev.raijin.api.SoundOption
import dev.raijin.api.UnifiedCategory
import dev.raijin.api.UnifiedFeature
import dev.raijin.api.UnifiedKeybindValue
import dev.raijin.api.UnifiedMod
import dev.raijin.api.UnifiedModAction
import dev.raijin.api.UnifiedSetting
import java.awt.Color
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.LinkedHashMap

/**
 * Defensive optional adapter for NoammAddons (`NoammAddons-1.3.8-26.3-cheat.jar` and compatible 26.3 builds).
 *
 * Uses cached reflective handles against verified bytecode signatures:
 * - `com.github.noamm9.features.FeatureManager` & `Feature`
 * - `com.github.noamm9.config.ConfigManager` & `ConfigHolder`
 * - All `com.github.noamm9.config.types.*` settings
 * - `com.github.noamm9.ui.hud.HudEditorScreen` & `com.github.noamm9.ui.clickgui.ClickGuiScreen`
 *
 * Zero compile-time or static link dependency on NoammAddons classes.
 */
class NoammAddonsModAdapter : OptionalModAdapter {
    override val targetModId: String = "noammaddons"
    override val displayName: String = "NoammAddons"

    override fun tryLoad(
        classLoader: ClassLoader,
        openScreen: (Any) -> Unit,
        playSound: (String) -> Unit,
    ): AdapterLoadResult {
        val warnings = mutableListOf<String>()
        val handles = try {
            NoammHandles.bind(classLoader, warnings)
        } catch (t: Throwable) {
            return AdapterLoadResult(
                mod = null,
                report = AdapterReport(
                    modId = targetModId,
                    displayName = displayName,
                    status = AdapterStatus.FAILED,
                    warnings = warnings,
                    error = "Failed to bind NoammAddons classes: ${t.javaClass.simpleName}: ${t.message}",
                ),
            )
        }

        val saveNoamm: () -> Unit = {
            try {
                handles.saveConfig()
            } catch (_: Throwable) {
            }
        }

        val openNoammHud: (() -> Unit)? = handles.hudEditorCtor?.let { ctor ->
            {
                try {
                    openScreen(ctor.newInstance())
                } catch (_: Throwable) {
                }
            }
        }

        val openNoammNativeGui: (() -> Unit)? = handles.clickGuiCtor?.let { ctor ->
            {
                try {
                    openScreen(ctor.newInstance())
                } catch (_: Throwable) {
                }
            }
        }

        val featureCache = LinkedHashMap<Any, UnifiedFeature>()
        var settingCount = 0

        fun buildFeature(featureObj: Any, catName: String, catId: String, isDevCat: Boolean): UnifiedFeature {
            featureCache[featureObj]?.let { return it }
            val name = handles.featureName(featureObj)
            val jsonName = handles.featureJsonName(featureObj)
            val desc = handles.featureDescription(featureObj)
            val canonical = mapNoammCategory(catName)
            val id = normalizeId(jsonName.ifBlank { name })

            val rawSettings = handles.featureSettings(featureObj)
            val hudElements = handles.featureHudElements(featureObj)
            val adaptedSettings = mutableListOf<UnifiedSetting>()
            var toggleKeybindSetting: UnifiedSetting.Keybind? = null

            for (holderObj in rawSettings) {
                val adapted = adaptSetting(
                    holderObj = holderObj,
                    handles = handles,
                    playSound = playSound,
                    warnings = warnings,
                )
                if (adapted != null) {
                    if (adapted is UnifiedSetting.Keybind &&
                        toggleKeybindSetting == null &&
                        (adapted.name.equals("Keybind", ignoreCase = true) || adapted.name.contains("Toggle", ignoreCase = true))
                    ) {
                        val toggleKb = UnifiedSetting.Keybind(
                            id = adapted.id,
                            name = adapted.name,
                            description = adapted.description,
                            section = adapted.section,
                            isVisible = adapted.isVisible,
                            isFeatureToggle = true,
                            defaultKeybind = adapted.defaultKeybind,
                            getKeybind = adapted.getKeybind,
                            setKeybind = adapted.setKeybind,
                            isModified = adapted.isModified,
                            reset = adapted.reset,
                        )
                        toggleKeybindSetting = toggleKb
                        adaptedSettings.add(toggleKb)
                    } else {
                        adaptedSettings.add(adapted)
                    }
                }
            }

            if (hudElements.isNotEmpty()) {
                val hudSummaryNames = hudElements.mapNotNull { handles.hudElementName(it) }.joinToString(", ")
                adaptedSettings.add(
                    UnifiedSetting.HudControl(
                        id = "hud_elements",
                        name = if (hudElements.size == 1) "HUD Element" else "HUD Elements (${hudElements.size})",
                        description = if (hudSummaryNames.isNotBlank()) "HUD: $hudSummaryNames" else "Position in NoammAddons HUD Editor",
                        isToggleable = false,
                        isHudEnabled = { handles.featureEnabled(featureObj) },
                        setHudEnabled = {},
                        openHudEditor = openNoammHud,
                        resetHud = {
                            for (el in hudElements) {
                                handles.hudElementReset(el)
                            }
                            saveNoamm()
                        },
                        summary = { hudSummaryNames },
                    )
                )
            }
            settingCount += adaptedSettings.size

            val unified = UnifiedFeature(
                modId = targetModId,
                modName = displayName,
                modAccentRgb = NOAMM_ACCENT_RGB,
                id = id,
                name = name,
                description = desc,
                categoryId = catId,
                categoryName = catName,
                canonicalCategory = canonical,
                isEnabled = { handles.featureEnabled(featureObj) },
                setEnabled = { target ->
                    if (handles.featureEnabled(featureObj) != target) {
                        handles.featureToggle(featureObj)
                    }
                },
                toggle = { handles.featureToggle(featureObj) },
                alwaysActive = false,
                isDev = isDevCat,
                settings = { adaptedSettings },
                toggleKeybind = toggleKeybindSetting?.let { kb -> { kb.getKeybind() } },
                setToggleKeybind = toggleKeybindSetting?.let { kb -> { v -> kb.setKeybind(v) } },
                hasHudElements = hudElements.isNotEmpty(),
                openHudEditor = if (hudElements.isNotEmpty()) openNoammHud else null,
                onSave = saveNoamm,
            )
            featureCache[featureObj] = unified
            return unified
        }

        val categoriesProvider: () -> List<UnifiedCategory> = {
            val allFeatures = handles.getFeatures()
            val byCategory = LinkedHashMap<String, MutableList<Any>>()
            val devFlags = HashMap<String, Boolean>()
            for (feat in allFeatures) {
                val rawCat = handles.featureCategoryName(feat)
                val prettyCat = prettyNoammCategoryName(rawCat)
                byCategory.getOrPut(prettyCat) { mutableListOf() }.add(feat)
                if (rawCat.equals("DEV", ignoreCase = true)) devFlags[prettyCat] = true
            }
            byCategory.entries.map { (catName, feats) ->
                val catId = normalizeId(catName)
                val canonical = mapNoammCategory(catName)
                val isDevCat = devFlags[catName] == true
                val unifiedFeats = feats.map { buildFeature(it, catName, catId, isDevCat) }
                    .sortedBy { it.name.lowercase() }
                UnifiedCategory(
                    id = catId,
                    name = catName,
                    canonicalGroup = canonical,
                    order = canonical.defaultOrder,
                    features = { unifiedFeats },
                )
            }.sortedWith(compareBy<UnifiedCategory> { it.order }.thenBy { it.name.lowercase() })
        }

        val initialCategories = categoriesProvider()
        val featureCount = initialCategories.sumOf { it.features().size }
        val versionStr = handles.readVersion() ?: "1.3.x"

        val quickActions = buildList {
            if (openNoammHud != null) {
                add(UnifiedModAction("noamm:hud", "NoammAddons HUD Editor", "Move and resize NoammAddons HUD elements", openNoammHud))
            }
            if (openNoammNativeGui != null) {
                add(UnifiedModAction("noamm:native_gui", "Open Native NoammAddons ClickGUI", "Open NoammAddons' built-in ClickGUI screen", openNoammNativeGui))
            }
        }

        val unifiedMod = UnifiedMod(
            id = targetModId,
            name = displayName,
            version = versionStr,
            description = "Hypixel SkyBlock feature suite (integrated via Raijin adapter)",
            accentRgb = NOAMM_ACCENT_RGB,
            badgeCode = "NA",
            handlesOwnKeybinds = true,
            categories = categoriesProvider,
            quickActions = { quickActions },
            openHudEditor = openNoammHud,
            openNativeGui = openNoammNativeGui,
            onSave = saveNoamm,
        )

        val status = if (warnings.isEmpty()) AdapterStatus.LOADED else AdapterStatus.PARTIAL
        return AdapterLoadResult(
            mod = unifiedMod,
            report = AdapterReport(
                modId = targetModId,
                displayName = displayName,
                status = status,
                featureCount = featureCount,
                settingCount = settingCount,
                warnings = warnings.distinct(),
            ),
        )
    }

    private fun adaptSetting(
        holderObj: Any,
        handles: NoammHandles,
        playSound: (String) -> Unit,
        warnings: MutableList<String>,
    ): UnifiedSetting? {
        val name = handles.holderName(holderObj)
        val jsonName = handles.holderJsonName(holderObj)
        val desc = handles.holderDescription(holderObj)
        val section = handles.holderSection(holderObj)?.takeIf { it.isNotBlank() }
        val id = normalizeId(jsonName.ifBlank { name })
        val visibleFn: () -> Boolean = { handles.holderIsVisible(holderObj) }
        val resetFn: () -> Unit = { handles.holderReset(holderObj) }

        return when {
            handles.toggleSettingClass.isInstance(holderObj) -> {
                val def = (handles.holderDefault(holderObj) as? Boolean) ?: false
                UnifiedSetting.Toggle(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    defaultValue = def,
                    get = { (handles.holderValue(holderObj) as? Boolean) ?: def },
                    set = { v -> handles.holderSetValue(holderObj, v) },
                    reset = resetFn,
                )
            }

            handles.sliderSettingClass.isInstance(holderObj) -> {
                val defNum = (handles.holderDefault(holderObj) as? Number) ?: 0.0
                val min = (handles.sliderMin(holderObj) as? Number)?.toDouble() ?: 0.0
                val max = (handles.sliderMax(holderObj) as? Number)?.toDouble() ?: 100.0
                val step = (handles.sliderStep(holderObj) as? Number)?.toDouble()?.coerceAtLeast(1e-6) ?: 1.0
                val suffix = handles.sliderSuffix(holderObj)
                val isInt = defNum is Int || defNum is Long || defNum is Short || defNum is Byte
                UnifiedSetting.NumberSlider(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    min = min,
                    max = max,
                    step = step,
                    unitSuffix = suffix,
                    isInteger = isInt,
                    defaultValue = defNum.toDouble(),
                    get = { (handles.holderValue(holderObj) as? Number)?.toDouble() ?: defNum.toDouble() },
                    set = { d ->
                        val snapped = handles.sliderSnapToStep(holderObj, d.coerceIn(min, max))
                            ?: convertNumberLike(d.coerceIn(min, max), defNum)
                        handles.holderSetValue(holderObj, snapped)
                    },
                    formatValue = { v ->
                        val curObj = handles.holderValue(holderObj) as? Number
                        (if (curObj != null) handles.sliderStringify(holderObj, curObj) else null)
                            ?: if (isInt) "${kotlin.math.round(v).toLong()}$suffix" else String.format("%.2f%s", v, suffix)
                    },
                    reset = resetFn,
                )
            }

            handles.rangeSliderSettingClass.isInstance(holderObj) -> {
                val min = (handles.rangeMin(holderObj) as? Number)?.toDouble() ?: 0.0
                val max = (handles.rangeMax(holderObj) as? Number)?.toDouble() ?: 100.0
                val step = handles.rangeStep(holderObj).coerceAtLeast(1e-6)
                val suffix = handles.rangeSuffix(holderObj)
                val defPair = handles.holderDefault(holderObj) as? Pair<*, *>
                val defStartNum = (defPair?.first as? Number) ?: min
                val defEndNum = (defPair?.second as? Number) ?: max
                val isInt = defStartNum is Int || defStartNum is Long
                UnifiedSetting.RangeSlider(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    min = min,
                    max = max,
                    step = step,
                    unitSuffix = suffix,
                    isInteger = isInt,
                    defaultStart = defStartNum.toDouble(),
                    defaultEnd = defEndNum.toDouble(),
                    getStart = { (handles.rangeStart(holderObj) as? Number)?.toDouble() ?: defStartNum.toDouble() },
                    getEnd = { (handles.rangeEnd(holderObj) as? Number)?.toDouble() ?: defEndNum.toDouble() },
                    setRange = { s, e ->
                        val lo = minOf(s, e).coerceIn(min, max)
                        val hi = maxOf(s, e).coerceIn(min, max)
                        val snappedLo = handles.rangeSnapToStep(holderObj, lo) ?: convertNumberLike(lo, defStartNum)
                        val snappedHi = handles.rangeSnapToStep(holderObj, hi) ?: convertNumberLike(hi, defEndNum)
                        handles.holderSetValue(holderObj, Pair(snappedLo, snappedHi))
                    },
                    reset = resetFn,
                )
            }

            handles.dropdownSettingClass.isInstance(holderObj) -> {
                val options = handles.dropdownOptions(holderObj)
                val defIdx = (handles.holderDefault(holderObj) as? Int) ?: 0
                UnifiedSetting.Selector(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    options = options,
                    defaultIndex = defIdx,
                    getIndex = { (handles.holderValue(holderObj) as? Int) ?: defIdx },
                    setIndex = { idx ->
                        if (options.isNotEmpty()) {
                            handles.holderSetValue(holderObj, idx.coerceIn(0, options.lastIndex))
                        }
                    },
                    reset = resetFn,
                )
            }

            handles.multiCheckboxSettingClass.isInstance(holderObj) -> {
                UnifiedSetting.MultiCheckbox(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    options = {
                        (handles.holderValue(holderObj) as? Map<*, *>)
                            ?.keys?.map { it.toString() }
                            ?: emptyList()
                    },
                    isChecked = { opt ->
                        val map = handles.holderValue(holderObj) as? Map<*, *>
                        (map?.get(opt) as? Boolean) ?: false
                    },
                    setChecked = { opt, checked ->
                        val cur = (handles.holderValue(holderObj) as? Map<*, *>).orEmpty()
                        val updated = LinkedHashMap<String, Boolean>(cur.size + 1)
                        for ((k, v) in cur) {
                            updated[k.toString()] = (v as? Boolean) ?: false
                        }
                        updated[opt] = checked
                        handles.holderSetValue(holderObj, updated)
                    },
                    reset = resetFn,
                )
            }

            handles.colorSettingClass.isInstance(holderObj) -> {
                val withAlpha = handles.colorWithAlpha(holderObj)
                val defCol = (handles.holderDefault(holderObj) as? Color) ?: Color.WHITE
                val defArgb = if (withAlpha) defCol.rgb else (0xFF000000.toInt() or (defCol.rgb and 0x00FFFFFF))
                UnifiedSetting.Color(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    allowAlpha = withAlpha,
                    defaultArgb = defArgb,
                    getArgb = {
                        val c = (handles.holderValue(holderObj) as? Color) ?: defCol
                        if (withAlpha) c.rgb else (0xFF000000.toInt() or (c.rgb and 0x00FFFFFF))
                    },
                    setArgb = { argb ->
                        val finalArgb = if (withAlpha) argb else (0xFF000000.toInt() or (argb and 0x00FFFFFF))
                        handles.holderSetValue(holderObj, Color(finalArgb, true))
                    },
                    reset = resetFn,
                )
            }

            handles.colorCodeSettingClass.isInstance(holderObj) -> {
                val options = handles.colorCodeOptions()
                val defChar = handles.chatFormattingChar(handles.holderDefault(holderObj)) ?: 'f'
                UnifiedSetting.ColorCode(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    options = options,
                    defaultCodeChar = defChar,
                    getCodeChar = { handles.chatFormattingChar(handles.holderValue(holderObj)) ?: defChar },
                    setCodeChar = { ch ->
                        handles.chatFormattingForChar(ch)?.let { cf ->
                            handles.holderSetValue(holderObj, cf)
                        }
                    },
                    reset = resetFn,
                )
            }

            handles.keybindSettingClass.isInstance(holderObj) -> {
                val defCode = (handles.holderDefault(holderObj) as? Int) ?: -1
                val defUnified = if (defCode > 0) UnifiedKeybindValue.keyboard(defCode) else UnifiedKeybindValue.UNBOUND
                UnifiedSetting.Keybind(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    isFeatureToggle = false,
                    defaultKeybind = defUnified,
                    getKeybind = {
                        val code = (handles.holderValue(holderObj) as? Int) ?: -1
                        val isMouse = handles.keybindIsMouse(holderObj)
                        val display = handles.keybindDisplayName(holderObj)
                        when {
                            code <= 0 -> UnifiedKeybindValue.UNBOUND
                            isMouse -> UnifiedKeybindValue.mouse(code, displayOverride = display)
                            else -> UnifiedKeybindValue.keyboard(code, displayOverride = display)
                        }
                    },
                    setKeybind = { kb ->
                        if (!kb.isBound) {
                            handles.keybindSetMouse(holderObj, false)
                            handles.keybindSetScanCode(holderObj, 0)
                            handles.holderSetValue(holderObj, handles.unknownKeyValue)
                        } else if (kb.isMouse) {
                            handles.keybindSetMouse(holderObj, true)
                            handles.keybindSetScanCode(holderObj, 0)
                            handles.holderSetValue(holderObj, kb.mouseButton)
                        } else {
                            handles.keybindSetMouse(holderObj, false)
                            handles.keybindSetScanCode(holderObj, kb.keyCode)
                            handles.holderSetValue(holderObj, kb.keyCode)
                        }
                    },
                    reset = resetFn,
                )
            }

            handles.buttonSettingClass.isInstance(holderObj) -> {
                UnifiedSetting.Action(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    buttonLabel = name,
                    invoke = { handles.invokeButtonSetting(holderObj) },
                )
            }

            handles.textInputSettingClass.isInstance(holderObj) -> {
                val def = (handles.holderDefault(holderObj) as? String) ?: ""
                UnifiedSetting.TextInput(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    defaultValue = def,
                    get = { (handles.holderValue(holderObj) as? String) ?: def },
                    set = { s -> handles.holderSetValue(holderObj, s) },
                    reset = resetFn,
                )
            }

            handles.soundSettingClass.isInstance(holderObj) -> {
                val defSound = handles.holderDefault(holderObj)
                val defId = handles.soundEventId(defSound)
                UnifiedSetting.Sound(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    defaultSoundId = defId,
                    getSoundId = { handles.soundEventId(handles.holderValue(holderObj)) },
                    getPrettyName = {
                        val cur = handles.holderValue(holderObj)
                        handles.soundPrettyName(holderObj, cur)
                    },
                    setSoundId = { sid ->
                        handles.resolveSoundEvent(sid)?.let { ev ->
                            handles.holderSetValue(holderObj, ev)
                        }
                    },
                    availableSounds = { handles.allSoundOptions(holderObj) },
                    playPreview = {
                        val sid = handles.soundEventId(handles.holderValue(holderObj))
                        if (sid.isNotBlank()) playSound(sid)
                    },
                    reset = resetFn,
                )
            }

            handles.unitSettingClass?.isInstance(holderObj) == true -> {
                UnifiedSetting.SectionHeader(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                )
            }

            handles.listSettingClass?.isInstance(holderObj) == true -> {
                val current = handles.holderValue(holderObj) as? List<*>
                val allStrings = current == null || current.all { it is String }
                if (!allStrings) return null
                UnifiedSetting.ListEditor(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    canEdit = true,
                    getItems = {
                        (handles.holderValue(holderObj) as? List<*>)
                            ?.mapNotNull { it as? String }
                            ?: emptyList()
                    },
                    setItems = { items ->
                        handles.holderSetValue(holderObj, ArrayList(items))
                    },
                    reset = resetFn,
                )
            }

            handles.mapSettingClass?.isInstance(holderObj) == true -> {
                val current = handles.holderValue(holderObj) as? Map<*, *>
                val allStrings = current == null || current.entries.all { it.key is String && it.value is String }
                if (!allStrings) return null
                UnifiedSetting.MapEditor(
                    id = id,
                    name = name,
                    description = desc,
                    section = section,
                    isVisible = visibleFn,
                    canEdit = true,
                    getEntries = {
                        (handles.holderValue(holderObj) as? Map<*, *>)
                            ?.entries?.map { it.key.toString() to it.value.toString() }
                            ?: emptyList()
                    },
                    setEntry = { k, v ->
                        val cur = (handles.holderValue(holderObj) as? Map<*, *>).orEmpty()
                        val updated = LinkedHashMap<String, String>(cur.size + 1)
                        for ((ek, ev) in cur) updated[ek.toString()] = ev.toString()
                        updated[k] = v
                        handles.holderSetValue(holderObj, updated)
                    },
                    removeEntry = { k ->
                        val cur = (handles.holderValue(holderObj) as? Map<*, *>).orEmpty()
                        val updated = LinkedHashMap<String, String>(cur.size)
                        for ((ek, ev) in cur) {
                            if (ek.toString() != k) updated[ek.toString()] = ev.toString()
                        }
                        handles.holderSetValue(holderObj, updated)
                    },
                    reset = resetFn,
                )
            }

            else -> {
                warnings.add("Unsupported NoammAddons setting type: ${holderObj.javaClass.simpleName} ($name)")
                null
            }
        }
    }

    private fun prettyNoammCategoryName(raw: String): String = when (raw.trim().uppercase()) {
        "FLOOR7" -> "Floor 7"
        "DUNGEON" -> "Dungeon"
        "GENERAL" -> "General"
        "VISUAL" -> "Visual"
        "MISC" -> "Misc"
        "DEV" -> "Dev"
        else -> raw.lowercase().replaceFirstChar { it.uppercase() }
    }

    private fun mapNoammCategory(rawName: String): CanonicalCategory = when (rawName.trim().lowercase()) {
        "dungeon", "dungeons" -> CanonicalCategory.DUNGEONS
        "floor7", "floor 7" -> CanonicalCategory.FLOOR7_BOSS
        "visual" -> CanonicalCategory.RENDER_VISUAL
        "general" -> CanonicalCategory.GENERAL
        "misc" -> CanonicalCategory.MISC
        "dev" -> CanonicalCategory.DEV
        else -> CanonicalCategory.infer(rawName)
    }

    private fun convertNumberLike(value: Double, template: Number): Number = when (template) {
        is Int -> kotlin.math.round(value).toInt()
        is Long -> kotlin.math.round(value).toLong()
        is Float -> value.toFloat()
        is Short -> kotlin.math.round(value).toInt().toShort()
        is Byte -> kotlin.math.round(value).toInt().toByte()
        else -> value
    }

    private fun normalizeId(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "item" }

    private class NoammHandles(
        val featureManagerInstance: Any,
        val getFeaturesMethod: Method,
        val configManagerInstance: Any?,
        val configSaveMethod: Method?,
        val featureNameMethod: Method,
        val featureJsonNameMethod: Method,
        val featureDescMethod: Method,
        val featureCategoryMethod: Method,
        val featureEnabledField: Field,
        val featureToggleMethod: Method,
        val featureSettingsMethod: Method,
        val featureHudElementsMethod: Method?,
        val hudElementNameMethod: Method?,
        val hudElementResetMethod: Method?,
        val holderNameMethod: Method,
        val holderJsonNameMethod: Method,
        val holderDescMethod: Method,
        val holderSectionMethod: Method,
        val holderVisibilityMethod: Method,
        val holderValueMethod: Method,
        val holderSetValueMethod: Method,
        val holderDefaultMethod: Method,
        val holderResetMethod: Method,
        val toggleSettingClass: Class<*>,
        val sliderSettingClass: Class<*>,
        val sliderMinMethod: Method,
        val sliderMaxMethod: Method,
        val sliderStepMethod: Method,
        val sliderSuffixMethod: Method,
        val sliderSnapMethod: Method?,
        val sliderStringifyMethod: Method?,
        val rangeSliderSettingClass: Class<*>,
        val rangeMinMethod: Method,
        val rangeMaxMethod: Method,
        val rangeSuffixMethod: Method,
        val rangeStartMethod: Method,
        val rangeEndMethod: Method,
        val rangeSnapMethod: Method?,
        val rangeScaleField: Field?,
        val dropdownSettingClass: Class<*>,
        val dropdownOptionsMethod: Method,
        val multiCheckboxSettingClass: Class<*>,
        val colorSettingClass: Class<*>,
        val colorWithAlphaMethod: Method,
        val colorCodeSettingClass: Class<*>,
        val colorCodeCompanion: Any?,
        val colorCodeGetColorsMethod: Method?,
        val keybindSettingClass: Class<*>,
        val keybindIsMouseMethod: Method,
        val keybindSetMouseMethod: Method,
        val keybindSetScanCodeMethod: Method,
        val keybindDisplayNameMethod: Method,
        val buttonSettingClass: Class<*>,
        val buttonInvokeMethod: Method,
        val textInputSettingClass: Class<*>,
        val soundSettingClass: Class<*>,
        val soundCompanion: Any?,
        val soundGetAllMethod: Method?,
        val soundPrettyNameMethod: Method?,
        val soundLocationMethod: Method?,
        val unitSettingClass: Class<*>?,
        val listSettingClass: Class<*>?,
        val mapSettingClass: Class<*>?,
        val hudEditorCtor: Constructor<*>?,
        val clickGuiCtor: Constructor<*>?,
        val modVersionField: Field?,
        val unknownKeyValue: Int,
        val chatFormattingValues: List<Any>,
        val chatFormattingGetByCodeMethod: Method?,
    ) {
        @Suppress("UNCHECKED_CAST")
        fun getFeatures(): Collection<Any> =
            (getFeaturesMethod.invoke(featureManagerInstance) as? Collection<Any>).orEmpty()

        fun saveConfig() {
            if (configManagerInstance != null && configSaveMethod != null) {
                configSaveMethod.invoke(configManagerInstance)
            }
        }

        fun featureName(f: Any): String = featureNameMethod.invoke(f)?.toString() ?: "Feature"
        fun featureJsonName(f: Any): String = featureJsonNameMethod.invoke(f)?.toString().orEmpty()
        fun featureDescription(f: Any): String = featureDescMethod.invoke(f)?.toString().orEmpty()
        fun featureCategoryName(f: Any): String = featureCategoryMethod.invoke(f)?.toString() ?: "GENERAL"
        fun featureEnabled(f: Any): Boolean = featureEnabledField.getBoolean(f)
        fun featureToggle(f: Any) { featureToggleMethod.invoke(f) }

        @Suppress("UNCHECKED_CAST")
        fun featureSettings(f: Any): Collection<Any> =
            (featureSettingsMethod.invoke(f) as? Collection<Any>).orEmpty()

        @Suppress("UNCHECKED_CAST")
        fun featureHudElements(f: Any): Collection<Any> = try {
            (featureHudElementsMethod?.invoke(f) as? Collection<Any>).orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }

        fun hudElementName(el: Any): String? = try {
            hudElementNameMethod?.invoke(el)?.toString()
        } catch (_: Throwable) {
            null
        }

        fun hudElementReset(el: Any) {
            try {
                hudElementResetMethod?.invoke(el)
            } catch (_: Throwable) {
            }
        }

        fun holderName(h: Any): String = holderNameMethod.invoke(h)?.toString() ?: "Setting"
        fun holderJsonName(h: Any): String = holderJsonNameMethod.invoke(h)?.toString().orEmpty()
        fun holderDescription(h: Any): String = holderDescMethod.invoke(h)?.toString().orEmpty()
        fun holderSection(h: Any): String? = holderSectionMethod.invoke(h)?.toString()
        fun holderValue(h: Any): Any? = holderValueMethod.invoke(h)
        fun holderSetValue(h: Any, v: Any?) { holderSetValueMethod.invoke(h, v) }
        fun holderDefault(h: Any): Any? = holderDefaultMethod.invoke(h)
        fun holderReset(h: Any) { holderResetMethod.invoke(h) }

        fun holderIsVisible(h: Any): Boolean = try {
            val fn = holderVisibilityMethod.invoke(h)
            when (fn) {
                is Function0<*> -> (fn.invoke() as? Boolean) ?: true
                null -> true
                else -> (fn.javaClass.getMethod("invoke").invoke(fn) as? Boolean) ?: true
            }
        } catch (_: Throwable) {
            true
        }

        fun sliderMin(s: Any): Any? = sliderMinMethod.invoke(s)
        fun sliderMax(s: Any): Any? = sliderMaxMethod.invoke(s)
        fun sliderStep(s: Any): Any? = sliderStepMethod.invoke(s)
        fun sliderSuffix(s: Any): String = sliderSuffixMethod.invoke(s)?.toString().orEmpty()
        fun sliderSnapToStep(s: Any, d: Double): Number? = try {
            sliderSnapMethod?.invoke(s, d) as? Number
        } catch (_: Throwable) {
            null
        }
        fun sliderStringify(s: Any, num: Number): String? = try {
            sliderStringifyMethod?.invoke(s, num)?.toString()
        } catch (_: Throwable) {
            null
        }

        fun rangeMin(s: Any): Any? = rangeMinMethod.invoke(s)
        fun rangeMax(s: Any): Any? = rangeMaxMethod.invoke(s)
        fun rangeSuffix(s: Any): String = rangeSuffixMethod.invoke(s)?.toString().orEmpty()
        fun rangeStart(s: Any): Any? = rangeStartMethod.invoke(s)
        fun rangeEnd(s: Any): Any? = rangeEndMethod.invoke(s)
        fun rangeSnapToStep(s: Any, d: Double): Number? = try {
            rangeSnapMethod?.invoke(s, d) as? Number
        } catch (_: Throwable) {
            null
        }
        fun rangeStep(s: Any): Double = try {
            val scaleSlider = rangeScaleField?.get(s)
            if (scaleSlider != null) (sliderStepMethod.invoke(scaleSlider) as? Number)?.toDouble() ?: 1.0 else 1.0
        } catch (_: Throwable) {
            1.0
        }

        @Suppress("UNCHECKED_CAST")
        fun dropdownOptions(s: Any): List<String> =
            (dropdownOptionsMethod.invoke(s) as? List<String>).orEmpty()

        fun colorWithAlpha(s: Any): Boolean = (colorWithAlphaMethod.invoke(s) as? Boolean) ?: true

        fun colorCodeOptions(): List<ColorCodeOption> {
            val list = try {
                @Suppress("UNCHECKED_CAST")
                (colorCodeGetColorsMethod?.invoke(colorCodeCompanion) as? List<Any>)
            } catch (_: Throwable) {
                null
            } ?: chatFormattingValues
            if (list.isEmpty()) return ColorCodeOption.MINECRAFT_DEFAULTS
            val defaultsByChar = ColorCodeOption.MINECRAFT_DEFAULTS.associateBy { it.codeChar.lowercaseChar() }
            return list.mapNotNull { cf ->
                val ch = chatFormattingChar(cf)?.lowercaseChar() ?: return@mapNotNull null
                defaultsByChar[ch]
            }.ifEmpty { ColorCodeOption.MINECRAFT_DEFAULTS }
        }

        fun chatFormattingChar(cf: Any?): Char? {
            if (cf == null) return null
            val str = cf.toString()
            if (str.length >= 2 && str[0] == '\u00A7') return str[1]
            return null
        }

        fun chatFormattingForChar(ch: Char): Any? {
            try {
                val direct = chatFormattingGetByCodeMethod?.invoke(null, ch)
                if (direct != null) return direct
            } catch (_: Throwable) {
            }
            val list = try {
                @Suppress("UNCHECKED_CAST")
                (colorCodeGetColorsMethod?.invoke(colorCodeCompanion) as? List<Any>)
            } catch (_: Throwable) {
                null
            } ?: chatFormattingValues
            return list.firstOrNull { chatFormattingChar(it)?.equals(ch, ignoreCase = true) == true }
        }

        fun keybindIsMouse(s: Any): Boolean = (keybindIsMouseMethod.invoke(s) as? Boolean) ?: false
        fun keybindSetMouse(s: Any, m: Boolean) { keybindSetMouseMethod.invoke(s, m) }
        fun keybindSetScanCode(s: Any, sc: Int) { keybindSetScanCodeMethod.invoke(s, sc) }
        fun keybindDisplayName(s: Any): String? = try {
            keybindDisplayNameMethod.invoke(s)?.toString()
        } catch (_: Throwable) {
            null
        }

        fun invokeButtonSetting(s: Any) {
            try {
                buttonInvokeMethod.invoke(s)
            } catch (_: Throwable) {
            }
        }

        fun soundEventId(ev: Any?): String {
            if (ev == null) return ""
            return try {
                soundLocationMethod?.invoke(ev)?.toString() ?: ev.toString()
            } catch (_: Throwable) {
                ev.toString()
            }
        }

        fun soundPrettyName(settingObj: Any, ev: Any?): String {
            if (ev == null) return "None"
            return try {
                soundPrettyNameMethod?.invoke(settingObj, ev)?.toString()
                    ?: soundEventId(ev).substringAfterLast(':').substringAfterLast('.')
            } catch (_: Throwable) {
                soundEventId(ev).substringAfterLast(':').substringAfterLast('.')
            }
        }

        fun allSoundOptions(settingObj: Any): List<SoundOption> = try {
            @Suppress("UNCHECKED_CAST")
            val all = (soundGetAllMethod?.invoke(soundCompanion) as? List<Any>).orEmpty()
            all.map { ev ->
                val id = soundEventId(ev)
                SoundOption(id, soundPrettyName(settingObj, ev))
            }
        } catch (_: Throwable) {
            emptyList()
        }

        fun resolveSoundEvent(soundId: String): Any? = try {
            @Suppress("UNCHECKED_CAST")
            val all = (soundGetAllMethod?.invoke(soundCompanion) as? List<Any>).orEmpty()
            all.firstOrNull { soundEventId(it) == soundId }
        } catch (_: Throwable) {
            null
        }

        fun readVersion(): String? = try {
            modVersionField?.get(null)?.toString()
        } catch (_: Throwable) {
            null
        }

        companion object {
            fun bind(cl: ClassLoader, warnings: MutableList<String>): NoammHandles {
                fun load(name: String): Class<*> = Class.forName(name, true, cl)
                fun loadOpt(name: String): Class<*>? = try { Class.forName(name, true, cl) } catch (_: Throwable) { null }
                fun methodOpt(cls: Class<*>, name: String, vararg params: Class<*>): Method? = try {
                    cls.getMethod(name, *params)
                } catch (_: Throwable) {
                    null
                }
                fun fieldOpt(cls: Class<*>, name: String): Field? = try {
                    cls.getDeclaredField(name).apply { isAccessible = true }
                } catch (_: Throwable) {
                    null
                }

                val fmClass = load("com.github.noamm9.features.FeatureManager")
                val fmInst = fmClass.getField("INSTANCE").get(null)
                val cmClass = loadOpt("com.github.noamm9.config.ConfigManager")
                val cmInst = try { cmClass?.getField("INSTANCE")?.get(null) } catch (_: Throwable) { null }
                val featureClass = load("com.github.noamm9.features.Feature")
                val holderClass = load("com.github.noamm9.config.ConfigHolder")

                val toggleCls = load("com.github.noamm9.config.types.ToggleSetting")
                val sliderCls = load("com.github.noamm9.config.types.SliderSetting")
                val rangeCls = load("com.github.noamm9.config.types.RangeSliderSetting")
                val dropCls = load("com.github.noamm9.config.types.DropdownSetting")
                val multiCls = load("com.github.noamm9.config.types.MultiCheckboxSetting")
                val colorCls = load("com.github.noamm9.config.types.ColorSetting")
                val colorCodeCls = load("com.github.noamm9.config.types.ColorCodeSetting")
                val kbCls = load("com.github.noamm9.config.types.KeybindSetting")
                val btnCls = load("com.github.noamm9.config.types.ButtonSetting")
                val txtCls = load("com.github.noamm9.config.types.TextInputSetting")
                val sndCls = load("com.github.noamm9.config.types.SoundSetting")
                val unitCls = loadOpt("com.github.noamm9.config.types.UnitSetting")
                val listCls = loadOpt("com.github.noamm9.config.types.ListSetting")
                val mapCls = loadOpt("com.github.noamm9.config.types.MapSetting")

                val hudElCls = loadOpt("com.github.noamm9.ui.hud.HudElement")
                val hudEdCls = loadOpt("com.github.noamm9.ui.hud.HudEditorScreen")
                val guiCls = loadOpt("com.github.noamm9.ui.clickgui.ClickGuiScreen")
                val mainModCls = loadOpt("com.github.noamm9.NoammAddons")

                val colorCodeComp = try { colorCodeCls.getField("Companion").get(null) } catch (_: Throwable) { null }
                val sndComp = try { sndCls.getField("Companion").get(null) } catch (_: Throwable) { null }
                val sndEventCls = loadOpt("net.minecraft.sounds.SoundEvent")

                val cfCls = loadOpt("net.minecraft.ChatFormatting")
                val cfValues = try {
                    @Suppress("UNCHECKED_CAST")
                    (cfCls?.getMethod("values")?.invoke(null) as? Array<Any>)?.toList().orEmpty()
                } catch (_: Throwable) {
                    emptyList()
                }

                val unknownKeyVal = try {
                    val icCls = loadOpt("com.mojang.blaze3d.platform.InputConstants")
                    val unk = icCls?.getField("UNKNOWN")?.get(null)
                    (unk?.javaClass?.getMethod("getValue")?.invoke(unk) as? Int) ?: -1
                } catch (_: Throwable) {
                    -1
                }

                return NoammHandles(
                    featureManagerInstance = fmInst,
                    getFeaturesMethod = fmClass.getMethod("getFeatures"),
                    configManagerInstance = cmInst,
                    configSaveMethod = cmClass?.let { methodOpt(it, "save") },
                    featureNameMethod = featureClass.getMethod("getName"),
                    featureJsonNameMethod = featureClass.getMethod("getJsonName"),
                    featureDescMethod = featureClass.getMethod("getDescription"),
                    featureCategoryMethod = featureClass.getMethod("getCategory"),
                    featureEnabledField = featureClass.getField("enabled"),
                    featureToggleMethod = featureClass.getMethod("toggle"),
                    featureSettingsMethod = featureClass.getMethod("getConfigSettings"),
                    featureHudElementsMethod = methodOpt(featureClass, "getHudElements"),
                    hudElementNameMethod = hudElCls?.let { methodOpt(it, "getName") },
                    hudElementResetMethod = hudElCls?.let { methodOpt(it, "reset") },
                    holderNameMethod = holderClass.getMethod("getName"),
                    holderJsonNameMethod = holderClass.getMethod("getJsonName"),
                    holderDescMethod = holderClass.getMethod("getDescription"),
                    holderSectionMethod = holderClass.getMethod("getSection"),
                    holderVisibilityMethod = holderClass.getMethod("getVisibility"),
                    holderValueMethod = holderClass.getMethod("getValue"),
                    holderSetValueMethod = holderClass.getMethod("setValue", Any::class.java),
                    holderDefaultMethod = holderClass.getMethod("getDefaultValue"),
                    holderResetMethod = holderClass.getMethod("reset"),
                    toggleSettingClass = toggleCls,
                    sliderSettingClass = sliderCls,
                    sliderMinMethod = sliderCls.getMethod("getMin"),
                    sliderMaxMethod = sliderCls.getMethod("getMax"),
                    sliderStepMethod = sliderCls.getMethod("getStep"),
                    sliderSuffixMethod = sliderCls.getMethod("getSuffix"),
                    sliderSnapMethod = methodOpt(sliderCls, "snapToStep", Double::class.javaPrimitiveType!!),
                    sliderStringifyMethod = methodOpt(sliderCls, "stringify", Number::class.java),
                    rangeSliderSettingClass = rangeCls,
                    rangeMinMethod = rangeCls.getMethod("getMin"),
                    rangeMaxMethod = rangeCls.getMethod("getMax"),
                    rangeSuffixMethod = rangeCls.getMethod("getSuffix"),
                    rangeStartMethod = rangeCls.getMethod("getStart"),
                    rangeEndMethod = rangeCls.getMethod("getEnd"),
                    rangeSnapMethod = methodOpt(rangeCls, "snapToStep", Double::class.javaPrimitiveType!!),
                    rangeScaleField = fieldOpt(rangeCls, "scale"),
                    dropdownSettingClass = dropCls,
                    dropdownOptionsMethod = dropCls.getMethod("getOptions"),
                    multiCheckboxSettingClass = multiCls,
                    colorSettingClass = colorCls,
                    colorWithAlphaMethod = colorCls.getMethod("getWithAlpha"),
                    colorCodeSettingClass = colorCodeCls,
                    colorCodeCompanion = colorCodeComp,
                    colorCodeGetColorsMethod = colorCodeComp?.javaClass?.let { methodOpt(it, "getCOLORS") },
                    keybindSettingClass = kbCls,
                    keybindIsMouseMethod = kbCls.getMethod("isMouse"),
                    keybindSetMouseMethod = kbCls.getMethod("setMouse", Boolean::class.javaPrimitiveType!!),
                    keybindSetScanCodeMethod = kbCls.getMethod("setScanCode", Int::class.javaPrimitiveType!!),
                    keybindDisplayNameMethod = kbCls.getMethod("displayName"),
                    buttonSettingClass = btnCls,
                    buttonInvokeMethod = btnCls.getMethod("invoke"),
                    textInputSettingClass = txtCls,
                    soundSettingClass = sndCls,
                    soundCompanion = sndComp,
                    soundGetAllMethod = sndComp?.javaClass?.let { methodOpt(it, "getAllSounds") },
                    soundPrettyNameMethod = sndEventCls?.let { methodOpt(sndCls, "prettyName", it) },
                    soundLocationMethod = sndEventCls?.let { methodOpt(it, "location") },
                    unitSettingClass = unitCls,
                    listSettingClass = listCls,
                    mapSettingClass = mapCls,
                    hudEditorCtor = try { hudEdCls?.getConstructor() } catch (_: Throwable) { null },
                    clickGuiCtor = try { guiCls?.getConstructor() } catch (_: Throwable) { null },
                    modVersionField = mainModCls?.let { fieldOpt(it, "MOD_VERSION") },
                    unknownKeyValue = unknownKeyVal,
                    chatFormattingValues = cfValues,
                    chatFormattingGetByCodeMethod = cfCls?.let { methodOpt(it, "getByCode", Char::class.javaPrimitiveType!!) },
                )
            }
        }
    }

    companion object {
        const val NOAMM_ACCENT_RGB: Int = 0xF472B6

        /**
         * Required runtime class & member contract checked by JAR contract tests.
         */
        val REQUIRED_CLASSES: List<String> = listOf(
            "com.github.noamm9.features.FeatureManager",
            "com.github.noamm9.features.Feature",
            "com.github.noamm9.config.ConfigManager",
            "com.github.noamm9.config.ConfigHolder",
            "com.github.noamm9.config.types.ToggleSetting",
            "com.github.noamm9.config.types.SliderSetting",
            "com.github.noamm9.config.types.RangeSliderSetting",
            "com.github.noamm9.config.types.DropdownSetting",
            "com.github.noamm9.config.types.MultiCheckboxSetting",
            "com.github.noamm9.config.types.ColorSetting",
            "com.github.noamm9.config.types.ColorCodeSetting",
            "com.github.noamm9.config.types.KeybindSetting",
            "com.github.noamm9.config.types.ButtonSetting",
            "com.github.noamm9.config.types.TextInputSetting",
            "com.github.noamm9.config.types.SoundSetting",
            "com.github.noamm9.config.types.ListSetting",
            "com.github.noamm9.config.types.MapSetting",
            "com.github.noamm9.config.types.UnitSetting",
            "com.github.noamm9.ui.hud.HudEditorScreen",
            "com.github.noamm9.ui.hud.HudElement",
            "com.github.noamm9.ui.clickgui.ClickGuiScreen",
        )
    }
}
