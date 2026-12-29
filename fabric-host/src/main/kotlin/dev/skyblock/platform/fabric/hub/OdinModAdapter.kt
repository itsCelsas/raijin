package dev.skyblock.platform.fabric.hub

import dev.raijin.api.CanonicalCategory
import dev.raijin.api.UnifiedCategory
import dev.raijin.api.UnifiedFeature
import dev.raijin.api.UnifiedKeybindValue
import dev.raijin.api.UnifiedMod
import dev.raijin.api.UnifiedModAction
import dev.raijin.api.UnifiedSetting
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.LinkedHashMap
import kotlin.math.abs

/**
 * Defensive optional adapter for Odin (`Odin-0.4.2.jar` and compatible 26.3 builds).
 *
 * Uses cached reflective handles against verified bytecode signatures:
 * - `com.odtheking.odin.features.ModuleManager`
 * - `com.odtheking.odin.features.Module` & `Category`
 * - `com.odtheking.odin.config.ModuleConfig`
 * - `com.odtheking.odin.clickgui.settings.Setting` + `RenderableSetting` + all impl setting types
 * - `com.odtheking.odin.clickgui.HudManager` & `com.odtheking.odin.OdinMod`
 *
 * Zero compile-time or static link dependency on Odin classes.
 */
class OdinModAdapter : OptionalModAdapter {
    override val targetModId: String = "odin"
    override val displayName: String = "Odin"

    override fun tryLoad(
        classLoader: ClassLoader,
        openScreen: (Any) -> Unit,
        playSound: (String) -> Unit,
    ): AdapterLoadResult {
        val warnings = mutableListOf<String>()
        val handles = try {
            OdinHandles.bind(classLoader, warnings)
        } catch (t: Throwable) {
            return AdapterLoadResult(
                mod = null,
                report = AdapterReport(
                    modId = targetModId,
                    displayName = displayName,
                    status = AdapterStatus.FAILED,
                    warnings = warnings,
                    error = "Failed to bind Odin classes: ${t.javaClass.simpleName}: ${t.message}",
                ),
            )
        }

        val saveAllOdin: () -> Unit = {
            try {
                if (handles.saveConfigurationsMethod != null) {
                    handles.saveConfigurationsMethod.invoke(handles.moduleManagerInstance)
                } else {
                    val configs = handles.getConfigs()
                    for (cfg in configs) {
                        try {
                            handles.saveConfig(cfg)
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        val openOdinHud: (() -> Unit)? = handles.hudManagerInstance?.let { hudMgr ->
            {
                try {
                    openScreen(hudMgr)
                } catch (_: Throwable) {
                }
            }
        }

        val openOdinNativeGui: (() -> Unit)? = when {
            handles.odinModInstance != null && handles.getClickGuiMethod != null -> {
                {
                    try {
                        val gui = handles.getClickGuiMethod.invoke(handles.odinModInstance)
                        if (gui != null) openScreen(gui)
                    } catch (_: Throwable) {
                    }
                }
            }
            handles.clickGuiInstance != null -> {
                {
                    try {
                        openScreen(handles.clickGuiInstance)
                    } catch (_: Throwable) {
                    }
                }
            }
            else -> null
        }

        val featureCache = LinkedHashMap<Any, UnifiedFeature>()
        var settingCount = 0

        fun buildFeature(moduleObj: Any, categoryName: String, categoryId: String): UnifiedFeature {
            featureCache[moduleObj]?.let { return it }
            val name = handles.moduleName(moduleObj)
            val desc = handles.moduleDescription(moduleObj)
            val alwaysActive = handles.moduleAlwaysActive(moduleObj)
            val isDev = handles.moduleIsDev(moduleObj)
            val canonical = mapOdinCategory(categoryName)
            val id = normalizeId(name)
            val moduleCfg = handles.moduleConfig(moduleObj)

            val rawSettings = handles.moduleSettings(moduleObj)
            var toggleKeybindSetting: UnifiedSetting.Keybind? = null
            val adaptedSettings = mutableListOf<UnifiedSetting>()

            for ((key, settingObj) in rawSettings) {
                val adapted = adaptSetting(
                    key = key,
                    settingObj = settingObj,
                    handles = handles,
                    openOdinHud = openOdinHud,
                    warnings = warnings,
                )
                if (adapted != null) {
                    if (adapted is UnifiedSetting.Keybind &&
                        (adapted.name.equals("Keybind", ignoreCase = true) || key.equals("Keybind", ignoreCase = true)) &&
                        toggleKeybindSetting == null
                    ) {
                        val toggleSetting = UnifiedSetting.Keybind(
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
                        toggleKeybindSetting = toggleSetting
                        adaptedSettings.add(toggleSetting)
                    } else {
                        adaptedSettings.add(adapted)
                    }
                }
            }
            settingCount += adaptedSettings.size

            val hasHud = adaptedSettings.any { it is UnifiedSetting.HudControl }
            val saveMod: () -> Unit = {
                try {
                    if (moduleCfg != null) handles.saveConfig(moduleCfg) else saveAllOdin()
                } catch (_: Throwable) {
                    saveAllOdin()
                }
            }

            val unified = UnifiedFeature(
                modId = targetModId,
                modName = displayName,
                modAccentRgb = ODIN_ACCENT_RGB,
                id = id,
                name = name,
                description = desc,
                categoryId = categoryId,
                categoryName = categoryName,
                canonicalCategory = canonical,
                isEnabled = { handles.moduleEnabled(moduleObj) },
                setEnabled = { target ->
                    if (!alwaysActive && handles.moduleEnabled(moduleObj) != target) {
                        handles.moduleToggle(moduleObj)
                    }
                },
                toggle = {
                    if (!alwaysActive) handles.moduleToggle(moduleObj)
                },
                alwaysActive = alwaysActive,
                isDev = isDev,
                settings = { adaptedSettings },
                toggleKeybind = toggleKeybindSetting?.let { kb -> { kb.getKeybind() } },
                setToggleKeybind = toggleKeybindSetting?.let { kb -> { v -> kb.setKeybind(v) } },
                hasHudElements = hasHud,
                openHudEditor = if (hasHud) openOdinHud else null,
                onSave = saveMod,
            )
            featureCache[moduleObj] = unified
            return unified
        }

        val categoriesProvider: () -> List<UnifiedCategory> = {
            val byCat = handles.getModulesByCategory()
            val result = mutableListOf<UnifiedCategory>()
            for ((catObj, modules) in byCat) {
                val catName = handles.categoryName(catObj)
                val catId = normalizeId(catName)
                val canonical = mapOdinCategory(catName)
                val features = modules.map { buildFeature(it, catName, catId) }
                    .sortedBy { it.name.lowercase() }
                if (features.isNotEmpty()) {
                    result.add(
                        UnifiedCategory(
                            id = catId,
                            name = catName,
                            canonicalGroup = canonical,
                            order = canonical.defaultOrder,
                            features = { features },
                        )
                    )
                }
            }
            // Fallback: if modulesByCategory was empty, group from getModules()
            if (result.isEmpty()) {
                val allMods = handles.getModules().values
                val grouped = LinkedHashMap<String, MutableList<Any>>()
                for (m in allMods) {
                    val cName = handles.moduleCategory(m)?.let { handles.categoryName(it) } ?: "General"
                    grouped.getOrPut(cName) { mutableListOf() }.add(m)
                }
                for ((catName, modules) in grouped) {
                    val catId = normalizeId(catName)
                    val canonical = mapOdinCategory(catName)
                    val features = modules.map { buildFeature(it, catName, catId) }
                        .sortedBy { it.name.lowercase() }
                    result.add(
                        UnifiedCategory(
                            id = catId,
                            name = catName,
                            canonicalGroup = canonical,
                            order = canonical.defaultOrder,
                            features = { features },
                        )
                    )
                }
            }
            result.sortedWith(compareBy<UnifiedCategory> { it.order }.thenBy { it.name.lowercase() })
        }

        // Eagerly resolve once to populate diagnostics & verify live bindings
        val initialCategories = categoriesProvider()
        val featureCount = initialCategories.sumOf { it.features().size }
        val versionStr = handles.readVersion() ?: "0.4.x"

        val quickActions = buildList {
            if (openOdinHud != null) {
                add(UnifiedModAction("odin:hud", "Odin HUD Editor", "Move and resize Odin HUD elements", openOdinHud))
            }
            if (openOdinNativeGui != null) {
                add(UnifiedModAction("odin:native_gui", "Open Native Odin ClickGUI", "Open Odin's built-in ClickGUI screen", openOdinNativeGui))
            }
        }

        val unifiedMod = UnifiedMod(
            id = targetModId,
            name = displayName,
            version = versionStr,
            description = "Hypixel SkyBlock QoL mod (integrated via Raijin adapter)",
            accentRgb = ODIN_ACCENT_RGB,
            badgeCode = "OD",
            handlesOwnKeybinds = true,
            categories = categoriesProvider,
            quickActions = { quickActions },
            openHudEditor = openOdinHud,
            openNativeGui = openOdinNativeGui,
            onSave = saveAllOdin,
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
        key: String,
        settingObj: Any,
        handles: OdinHandles,
        openOdinHud: (() -> Unit)?,
        warnings: MutableList<String>,
    ): UnifiedSetting? {
        val simple = settingObj.javaClass.simpleName
        val name = handles.settingName(settingObj)
        val desc = handles.settingDescription(settingObj)
        val id = normalizeId(key.ifBlank { name })
        val isRenderable = handles.renderableSettingClass.isInstance(settingObj)
        val visibleFn: () -> Boolean = if (isRenderable) {
            { handles.renderableIsVisible(settingObj) }
        } else {
            { true }
        }
        val resetFn: () -> Unit = { handles.settingReset(settingObj) }

        return when {
            handles.booleanSettingClass.isInstance(settingObj) -> {
                val def = (handles.settingDefault(settingObj) as? Boolean) ?: false
                UnifiedSetting.Toggle(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    defaultValue = def,
                    get = { (handles.settingValue(settingObj) as? Boolean) ?: def },
                    set = { v -> handles.settingSetValue(settingObj, v) },
                    reset = resetFn,
                )
            }

            handles.dropdownSettingClass.isInstance(settingObj) -> {
                val def = (handles.settingDefault(settingObj) as? Boolean) ?: false
                UnifiedSetting.DropdownGroup(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    defaultExpanded = def,
                    isExpanded = { (handles.settingValue(settingObj) as? Boolean) ?: def },
                    setExpanded = { v -> handles.settingSetValue(settingObj, v) },
                    reset = resetFn,
                )
            }

            handles.numberSettingClass.isInstance(settingObj) -> {
                val defNum = (handles.settingDefault(settingObj) as? Number) ?: 0.0
                val min = handles.readDoubleField(settingObj, handles.numberMinField, 0.0)
                val max = handles.readDoubleField(settingObj, handles.numberMaxField, 100.0)
                val step = handles.readDoubleField(settingObj, handles.numberStepField, 1.0).coerceAtLeast(1e-6)
                val unit = handles.readStringField(settingObj, handles.numberUnitField, "")
                val isInt = defNum is Int || defNum is Long || defNum is Short || defNum is Byte
                UnifiedSetting.NumberSlider(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    min = min,
                    max = max,
                    step = step,
                    unitSuffix = unit,
                    isInteger = isInt,
                    defaultValue = defNum.toDouble(),
                    get = { (handles.settingValue(settingObj) as? Number)?.toDouble() ?: defNum.toDouble() },
                    set = { d ->
                        val converted = convertNumberLike(d.coerceIn(min, max), defNum)
                        handles.settingSetValue(settingObj, converted)
                    },
                    formatValue = {
                        handles.numberDisplay(settingObj) ?: formatNumber(it, isInt, unit)
                    },
                    reset = resetFn,
                )
            }

            handles.selectorSettingClass.isInstance(settingObj) -> {
                val optionsRaw = handles.selectorOptions(settingObj)
                val optionLabels = optionsRaw.map { it.toString() }
                val defObj = handles.settingDefault(settingObj)
                val defIdx = optionsRaw.indexOf(defObj).coerceAtLeast(0)
                UnifiedSetting.Selector(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    options = optionLabels,
                    defaultIndex = defIdx,
                    getIndex = {
                        val cur = handles.settingValue(settingObj)
                        optionsRaw.indexOf(cur).coerceAtLeast(0)
                    },
                    setIndex = { idx ->
                        val target = optionsRaw.getOrNull(idx) ?: return@Selector
                        handles.settingSetValue(settingObj, target)
                    },
                    reset = resetFn,
                )
            }

            handles.colorSettingClass.isInstance(settingObj) -> {
                val defColor = handles.settingDefault(settingObj)
                val defArgb = if (defColor != null) handles.colorToArgb(defColor) else 0xFFFFFFFF.toInt()
                val allowAlpha = handles.readBooleanField(settingObj, handles.colorAllowAlphaField, true)
                UnifiedSetting.Color(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    allowAlpha = allowAlpha,
                    defaultArgb = defArgb,
                    getArgb = {
                        val cur = handles.settingValue(settingObj)
                        if (cur != null) handles.colorToArgb(cur) else defArgb
                    },
                    setArgb = { argb ->
                        val finalArgb = if (allowAlpha) argb else (0xFF000000.toInt() or (argb and 0x00FFFFFF))
                        handles.argbToOdinColor(finalArgb)?.let { c ->
                            handles.settingSetValue(settingObj, c)
                        }
                    },
                    reset = resetFn,
                )
            }

            handles.stringSettingClass.isInstance(settingObj) -> {
                val def = (handles.settingDefault(settingObj) as? String) ?: ""
                val maxLen = handles.stringLength(settingObj).coerceIn(1, 512)
                val placeholder = handles.readStringField(settingObj, handles.stringPlaceholderField, "")
                UnifiedSetting.TextInput(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    placeholder = placeholder,
                    maxLength = maxLen,
                    defaultValue = def,
                    get = { (handles.settingValue(settingObj) as? String) ?: def },
                    set = { s -> handles.settingSetValue(settingObj, s.take(maxLen)) },
                    reset = resetFn,
                )
            }

            handles.keybindSettingClass.isInstance(settingObj) -> {
                val defKey = handles.settingDefault(settingObj)
                val defVal = handles.inputKeyToUnified(defKey)
                UnifiedSetting.Keybind(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    isFeatureToggle = false,
                    defaultKeybind = defVal,
                    getKeybind = { handles.inputKeyToUnified(handles.settingValue(settingObj)) },
                    setKeybind = { kb ->
                        handles.unifiedToInputKey(kb)?.let { keyObj ->
                            handles.settingSetValue(settingObj, keyObj)
                        }
                    },
                    reset = resetFn,
                )
            }

            handles.actionSettingClass.isInstance(settingObj) -> {
                UnifiedSetting.Action(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    buttonLabel = name,
                    invoke = { handles.invokeActionSetting(settingObj) },
                )
            }

            handles.hudSettingClass.isInstance(settingObj) -> {
                val toggleable = handles.readBooleanField(settingObj, handles.hudToggleableField, true)
                UnifiedSetting.HudControl(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = visibleFn,
                    isToggleable = toggleable,
                    isHudEnabled = {
                        val el = handles.settingValue(settingObj)
                        if (el != null) handles.hudElementEnabled(el) else false
                    },
                    setHudEnabled = { en ->
                        val el = handles.settingValue(settingObj)
                        if (el != null && toggleable) handles.hudElementSetEnabled(el, en)
                    },
                    openHudEditor = openOdinHud,
                    resetHud = {
                        val el = handles.settingValue(settingObj)
                        if (el != null) handles.hudElementReset(el)
                    },
                    summary = {
                        val el = handles.settingValue(settingObj)
                        if (el != null) handles.hudElementSummary(el) else ""
                    },
                )
            }

            handles.listSettingClass?.isInstance(settingObj) == true -> {
                val current = handles.settingValue(settingObj) as? Collection<*>
                val allStrings = current == null || current.all { it is String }
                if (!allStrings) {
                    // Internal non-renderable structured data list (e.g. waypoints); skip cluttering UI
                    return null
                }
                UnifiedSetting.ListEditor(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = { false }, // Odin ListSetting extends Setting (not RenderableSetting)
                    canEdit = true,
                    getItems = {
                        (handles.settingValue(settingObj) as? Collection<*>)
                            ?.mapNotNull { it as? String }
                            ?: emptyList()
                    },
                    setItems = { items ->
                        val cur = handles.settingValue(settingObj)
                        if (cur is MutableCollection<*>) {
                            @Suppress("UNCHECKED_CAST")
                            val mut = cur as MutableCollection<String>
                            mut.clear()
                            mut.addAll(items)
                            handles.settingSetValue(settingObj, mut)
                        } else {
                            handles.settingSetValue(settingObj, ArrayList(items))
                        }
                    },
                    reset = resetFn,
                )
            }

            handles.mapSettingClass?.isInstance(settingObj) == true -> {
                val current = handles.settingValue(settingObj) as? Map<*, *>
                val allStringPairs = current != null && current.isNotEmpty() &&
                    current.entries.all { it.key is String && it.value is String }
                if (!allStringPairs) {
                    // Internal non-renderable map (e.g., ClickGUIModule panelData); skip cluttering UI
                    return null
                }
                UnifiedSetting.MapEditor(
                    id = id,
                    name = name,
                    description = desc,
                    isVisible = { false },
                    canEdit = true,
                    getEntries = {
                        (handles.settingValue(settingObj) as? Map<*, *>)
                            ?.entries
                            ?.map { it.key.toString() to it.value.toString() }
                            ?: emptyList()
                    },
                    setEntry = { k, v ->
                        val cur = handles.settingValue(settingObj)
                        if (cur is MutableMap<*, *>) {
                            @Suppress("UNCHECKED_CAST")
                            val mut = cur as MutableMap<String, String>
                            mut[k] = v
                            handles.settingSetValue(settingObj, mut)
                        }
                    },
                    removeEntry = { k ->
                        val cur = handles.settingValue(settingObj)
                        if (cur is MutableMap<*, *>) {
                            cur.remove(k)
                            handles.settingSetValue(settingObj, cur)
                        }
                    },
                    reset = resetFn,
                )
            }

            else -> {
                if (isRenderable) {
                    warnings.add("Unsupported Odin setting type: $simple ($name)")
                }
                null
            }
        }
    }

    private fun mapOdinCategory(rawName: String): CanonicalCategory = when (rawName.trim().lowercase()) {
        "dungeon", "dungeons" -> CanonicalCategory.DUNGEONS
        "boss" -> CanonicalCategory.FLOOR7_BOSS
        "render" -> CanonicalCategory.RENDER_VISUAL
        "skyblock" -> CanonicalCategory.SKYBLOCK
        "nether" -> CanonicalCategory.NETHER_KUUDRA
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

    private fun formatNumber(value: Double, isInt: Boolean, unit: String): String =
        if (isInt) "${kotlin.math.round(value).toLong()}$unit" else String.format("%.2f%s", value, unit)

    private fun normalizeId(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "item" }

    private class OdinHandles(
        val moduleManagerInstance: Any,
        val getModulesMethod: Method,
        val getModulesByCategoryMethod: Method,
        val getConfigsMethod: Method,
        val saveConfigurationsMethod: Method?,
        val moduleNameMethod: Method,
        val moduleDescMethod: Method,
        val moduleCategoryMethod: Method,
        val moduleEnabledMethod: Method,
        val moduleAlwaysActiveMethod: Method,
        val moduleIsDevMethod: Method,
        val moduleToggleMethod: Method,
        val moduleSettingsMethod: Method,
        val moduleConfigMethod: Method?,
        val categoryNameMethod: Method,
        val configSaveMethod: Method,
        val settingNameMethod: Method,
        val settingDescMethod: Method,
        val settingDefaultMethod: Method,
        val settingValueMethod: Method,
        val settingSetValueMethod: Method,
        val settingResetMethod: Method,
        val renderableSettingClass: Class<*>,
        val renderableIsVisibleMethod: Method,
        val booleanSettingClass: Class<*>,
        val numberSettingClass: Class<*>,
        val numberMinField: Field?,
        val numberMaxField: Field?,
        val numberStepField: Field?,
        val numberUnitField: Field?,
        val numberDisplayMethod: Method?,
        val selectorSettingClass: Class<*>,
        val selectorOptionsMethod: Method,
        val colorSettingClass: Class<*>,
        val colorAllowAlphaField: Field?,
        val odinColorClass: Class<*>,
        val odinColorGetRgbaMethod: Method?,
        val odinColorRgbaField: Field?,
        val odinColorIntCtor: Constructor<*>,
        val stringSettingClass: Class<*>,
        val stringLengthMethod: Method,
        val stringPlaceholderField: Field?,
        val keybindSettingClass: Class<*>,
        val actionSettingClass: Class<*>,
        val actionGetMethod: Method,
        val dropdownSettingClass: Class<*>,
        val hudSettingClass: Class<*>,
        val hudToggleableField: Field?,
        val hudElementEnabledMethod: Method,
        val hudElementSetEnabledMethod: Method,
        val hudElementResetMethod: Method?,
        val hudElementXMethod: Method?,
        val hudElementYMethod: Method?,
        val hudElementScaleMethod: Method?,
        val listSettingClass: Class<*>?,
        val mapSettingClass: Class<*>?,
        val hudManagerInstance: Any?,
        val odinModInstance: Any?,
        val getClickGuiMethod: Method?,
        val clickGuiInstance: Any?,
        val getVersionMethod: Method?,
        val inputConstantsClass: Class<*>?,
        val inputConstantsUnknown: Any?,
        val inputTypeClass: Class<*>?,
        val inputTypeMouse: Any?,
        val inputTypeKeyboard: Any?,
        val inputTypeGetOrCreate: Method?,
        val inputKeyGetType: Method?,
        val inputKeyGetValue: Method?,
    ) {
        @Suppress("UNCHECKED_CAST")
        fun getModules(): Map<String, Any> =
            (getModulesMethod.invoke(moduleManagerInstance) as? Map<String, Any>).orEmpty()

        @Suppress("UNCHECKED_CAST")
        fun getModulesByCategory(): Map<Any, List<Any>> =
            (getModulesByCategoryMethod.invoke(moduleManagerInstance) as? Map<Any, List<Any>>).orEmpty()

        @Suppress("UNCHECKED_CAST")
        fun getConfigs(): Collection<Any> =
            (getConfigsMethod.invoke(moduleManagerInstance) as? Collection<Any>).orEmpty()

        fun moduleName(m: Any): String = moduleNameMethod.invoke(m)?.toString() ?: "Unnamed"
        fun moduleDescription(m: Any): String = moduleDescMethod.invoke(m)?.toString().orEmpty()
        fun moduleCategory(m: Any): Any? = moduleCategoryMethod.invoke(m)
        fun moduleEnabled(m: Any): Boolean = (moduleEnabledMethod.invoke(m) as? Boolean) ?: false
        fun moduleAlwaysActive(m: Any): Boolean = (moduleAlwaysActiveMethod.invoke(m) as? Boolean) ?: false
        fun moduleIsDev(m: Any): Boolean = (moduleIsDevMethod.invoke(m) as? Boolean) ?: false
        fun moduleToggle(m: Any) { moduleToggleMethod.invoke(m) }
        fun moduleConfig(m: Any): Any? = try {
            moduleConfigMethod?.invoke(m)
        } catch (_: Throwable) {
            null
        }

        @Suppress("UNCHECKED_CAST")
        fun moduleSettings(m: Any): Map<String, Any> =
            (moduleSettingsMethod.invoke(m) as? Map<String, Any>).orEmpty()

        fun categoryName(c: Any): String = categoryNameMethod.invoke(c)?.toString() ?: "General"
        fun saveConfig(cfg: Any) { configSaveMethod.invoke(cfg) }

        fun settingName(s: Any): String = settingNameMethod.invoke(s)?.toString() ?: "Setting"
        fun settingDescription(s: Any): String = settingDescMethod.invoke(s)?.toString().orEmpty()
        fun settingDefault(s: Any): Any? = settingDefaultMethod.invoke(s)
        fun settingValue(s: Any): Any? = settingValueMethod.invoke(s)
        fun settingSetValue(s: Any, v: Any) { settingSetValueMethod.invoke(s, v) }
        fun settingReset(s: Any) { settingResetMethod.invoke(s) }

        fun renderableIsVisible(s: Any): Boolean = try {
            (renderableIsVisibleMethod.invoke(s) as? Boolean) ?: true
        } catch (_: Throwable) {
            true
        }

        fun numberDisplay(s: Any): String? = try {
            numberDisplayMethod?.invoke(s)?.toString()
        } catch (_: Throwable) {
            null
        }

        @Suppress("UNCHECKED_CAST")
        fun selectorOptions(s: Any): List<Any> =
            (selectorOptionsMethod.invoke(s) as? List<Any>).orEmpty()

        fun colorToArgb(colorObj: Any): Int = try {
            if (odinColorGetRgbaMethod != null) {
                (odinColorGetRgbaMethod.invoke(colorObj) as? Int) ?: 0xFFFFFFFF.toInt()
            } else {
                odinColorRgbaField?.getInt(colorObj) ?: 0xFFFFFFFF.toInt()
            }
        } catch (_: Throwable) {
            0xFFFFFFFF.toInt()
        }

        fun argbToOdinColor(argb: Int): Any? = try {
            odinColorIntCtor.newInstance(argb)
        } catch (_: Throwable) {
            null
        }

        fun stringLength(s: Any): Int = try {
            (stringLengthMethod.invoke(s) as? Int) ?: 128
        } catch (_: Throwable) {
            128
        }

        fun invokeActionSetting(s: Any) {
            try {
                val fn = actionGetMethod.invoke(s)
                if (fn is Function0<*>) {
                    fn.invoke()
                } else if (fn != null) {
                    fn.javaClass.getMethod("invoke").invoke(fn)
                }
            } catch (_: Throwable) {
            }
        }

        fun hudElementEnabled(el: Any): Boolean = (hudElementEnabledMethod.invoke(el) as? Boolean) ?: false
        fun hudElementSetEnabled(el: Any, enabled: Boolean) { hudElementSetEnabledMethod.invoke(el, enabled) }
        fun hudElementReset(el: Any) {
            try {
                hudElementResetMethod?.invoke(el)
            } catch (_: Throwable) {
            }
        }
        fun hudElementSummary(el: Any): String = try {
            val x = hudElementXMethod?.invoke(el)
            val y = hudElementYMethod?.invoke(el)
            val sc = hudElementScaleMethod?.invoke(el) as? Float
            if (x != null && y != null && sc != null) "x=$x y=$y ${String.format("%.2fx", sc)}" else ""
        } catch (_: Throwable) {
            ""
        }

        fun readDoubleField(obj: Any, field: Field?, fallback: Double): Double = try {
            field?.getDouble(obj) ?: fallback
        } catch (_: Throwable) {
            fallback
        }

        fun readStringField(obj: Any, field: Field?, fallback: String): String = try {
            (field?.get(obj) as? String) ?: fallback
        } catch (_: Throwable) {
            fallback
        }

        fun readBooleanField(obj: Any, field: Field?, fallback: Boolean): Boolean = try {
            field?.getBoolean(obj) ?: fallback
        } catch (_: Throwable) {
            fallback
        }

        fun readVersion(): String? = try {
            if (odinModInstance != null && getVersionMethod != null) {
                val v = getVersionMethod.invoke(odinModInstance)
                v?.javaClass?.methods?.firstOrNull { it.name == "getFriendlyString" && it.parameterCount == 0 }
                    ?.invoke(v)?.toString() ?: v?.toString()
            } else null
        } catch (_: Throwable) {
            null
        }

        fun inputKeyToUnified(keyObj: Any?): UnifiedKeybindValue {
            if (keyObj == null) return UnifiedKeybindValue.UNBOUND
            if (keyObj === inputConstantsUnknown) return UnifiedKeybindValue.UNBOUND
            return try {
                val type = inputKeyGetType?.invoke(keyObj)
                val value = (inputKeyGetValue?.invoke(keyObj) as? Int) ?: -1
                if (value <= 0) return UnifiedKeybindValue.UNBOUND
                if (type != null && type == inputTypeMouse) {
                    UnifiedKeybindValue.mouse(value)
                } else {
                    UnifiedKeybindValue.keyboard(value)
                }
            } catch (_: Throwable) {
                UnifiedKeybindValue.UNBOUND
            }
        }

        fun unifiedToInputKey(kb: UnifiedKeybindValue): Any? {
            if (!kb.isBound) return inputConstantsUnknown
            return try {
                val type = if (kb.isMouse) inputTypeMouse else inputTypeKeyboard
                val code = if (kb.isMouse) kb.mouseButton else kb.keyCode
                if (type != null && inputTypeGetOrCreate != null && code > 0) {
                    inputTypeGetOrCreate.invoke(type, code)
                } else {
                    inputConstantsUnknown
                }
            } catch (_: Throwable) {
                inputConstantsUnknown
            }
        }

        companion object {
            fun bind(cl: ClassLoader, warnings: MutableList<String>): OdinHandles {
                fun load(name: String): Class<*> = Class.forName(name, true, cl)
                fun loadOpt(name: String): Class<*>? = try { Class.forName(name, true, cl) } catch (_: Throwable) { null }
                fun fieldOpt(cls: Class<*>, name: String): Field? = try {
                    cls.getDeclaredField(name).apply { isAccessible = true }
                } catch (_: Throwable) {
                    warnings.add("Odin field ${cls.simpleName}.$name not found; using fallback")
                    null
                }
                fun methodOpt(cls: Class<*>, name: String, vararg params: Class<*>): Method? = try {
                    cls.getMethod(name, *params)
                } catch (_: Throwable) {
                    null
                }

                val mmClass = load("com.odtheking.odin.features.ModuleManager")
                val mmInstance = mmClass.getField("INSTANCE").get(null)
                val moduleClass = load("com.odtheking.odin.features.Module")
                val categoryClass = load("com.odtheking.odin.features.Category")
                val configClass = load("com.odtheking.odin.config.ModuleConfig")

                val settingClass = load("com.odtheking.odin.clickgui.settings.Setting")
                val renderableClass = load("com.odtheking.odin.clickgui.settings.RenderableSetting")
                val boolClass = load("com.odtheking.odin.clickgui.settings.impl.BooleanSetting")
                val numClass = load("com.odtheking.odin.clickgui.settings.impl.NumberSetting")
                val selClass = load("com.odtheking.odin.clickgui.settings.impl.SelectorSetting")
                val colorSetClass = load("com.odtheking.odin.clickgui.settings.impl.ColorSetting")
                val odinColorClass = load("com.odtheking.odin.utils.Color")
                val strClass = load("com.odtheking.odin.clickgui.settings.impl.StringSetting")
                val kbClass = load("com.odtheking.odin.clickgui.settings.impl.KeybindSetting")
                val actClass = load("com.odtheking.odin.clickgui.settings.impl.ActionSetting")
                val dropClass = load("com.odtheking.odin.clickgui.settings.impl.DropdownSetting")
                val hudSetClass = load("com.odtheking.odin.clickgui.settings.impl.HUDSetting")
                val hudElClass = load("com.odtheking.odin.clickgui.settings.impl.HudElement")
                val listSetClass = loadOpt("com.odtheking.odin.clickgui.settings.impl.ListSetting")
                val mapSetClass = loadOpt("com.odtheking.odin.clickgui.settings.impl.MapSetting")

                val hudManagerClass = loadOpt("com.odtheking.odin.clickgui.HudManager")
                val hudManagerInst = try { hudManagerClass?.getField("INSTANCE")?.get(null) } catch (_: Throwable) { null }
                val clickGuiClass = loadOpt("com.odtheking.odin.clickgui.ClickGUI")
                val clickGuiInst = try { clickGuiClass?.getField("INSTANCE")?.get(null) } catch (_: Throwable) { null }
                val odinModClass = loadOpt("com.odtheking.odin.OdinMod")
                val odinModInst = try { odinModClass?.getField("INSTANCE")?.get(null) } catch (_: Throwable) { null }

                // Bind Minecraft InputConstants reflectively so tests without MC bootstrap still work cleanly
                val icClass = loadOpt("com.mojang.blaze3d.platform.InputConstants")
                val icUnknown = try { icClass?.getField("UNKNOWN")?.get(null) } catch (_: Throwable) { null }
                val icTypeClass = loadOpt("com.mojang.blaze3d.platform.InputConstants\$Type")
                val icKeyClass = loadOpt("com.mojang.blaze3d.platform.InputConstants\$Key")
                val icTypeMouse = try { icTypeClass?.getField("MOUSE")?.get(null) } catch (_: Throwable) { null }
                val icTypeKeyboard = try {
                    icTypeClass?.getField("KEYBOARD")?.get(null)
                        ?: icTypeClass?.getField("KEYSYM")?.get(null)
                } catch (_: Throwable) { null }

                return OdinHandles(
                    moduleManagerInstance = mmInstance,
                    getModulesMethod = mmClass.getMethod("getModules"),
                    getModulesByCategoryMethod = mmClass.getMethod("getModulesByCategory"),
                    getConfigsMethod = mmClass.getMethod("getConfigs"),
                    saveConfigurationsMethod = methodOpt(mmClass, "saveConfigurations"),
                    moduleNameMethod = moduleClass.getMethod("getName"),
                    moduleDescMethod = moduleClass.getMethod("getDescription"),
                    moduleCategoryMethod = moduleClass.getMethod("getCategory"),
                    moduleEnabledMethod = moduleClass.getMethod("getEnabled"),
                    moduleAlwaysActiveMethod = moduleClass.getMethod("getAlwaysActive"),
                    moduleIsDevMethod = moduleClass.getMethod("isDevModule"),
                    moduleToggleMethod = moduleClass.getMethod("toggle"),
                    moduleSettingsMethod = moduleClass.getMethod("getSettings"),
                    moduleConfigMethod = methodOpt(moduleClass, "getConfig"),
                    categoryNameMethod = categoryClass.getMethod("getName"),
                    configSaveMethod = configClass.getMethod("save"),
                    settingNameMethod = settingClass.getMethod("getName"),
                    settingDescMethod = settingClass.getMethod("getDescription"),
                    settingDefaultMethod = settingClass.getMethod("getDefault"),
                    settingValueMethod = settingClass.getMethod("getValue"),
                    settingSetValueMethod = settingClass.getMethod("setValue", Any::class.java),
                    settingResetMethod = settingClass.getMethod("reset"),
                    renderableSettingClass = renderableClass,
                    renderableIsVisibleMethod = renderableClass.getMethod("isVisible"),
                    booleanSettingClass = boolClass,
                    numberSettingClass = numClass,
                    numberMinField = fieldOpt(numClass, "minimum"),
                    numberMaxField = fieldOpt(numClass, "maximum"),
                    numberStepField = fieldOpt(numClass, "step"),
                    numberUnitField = fieldOpt(numClass, "unit"),
                    numberDisplayMethod = methodOpt(numClass, "getDisplay"),
                    selectorSettingClass = selClass,
                    selectorOptionsMethod = selClass.getMethod("getOptions"),
                    colorSettingClass = colorSetClass,
                    colorAllowAlphaField = fieldOpt(colorSetClass, "allowAlpha"),
                    odinColorClass = odinColorClass,
                    odinColorGetRgbaMethod = methodOpt(odinColorClass, "getRgba"),
                    odinColorRgbaField = fieldOpt(odinColorClass, "rgba"),
                    odinColorIntCtor = odinColorClass.getConstructor(Int::class.javaPrimitiveType),
                    stringSettingClass = strClass,
                    stringLengthMethod = strClass.getMethod("getLength"),
                    stringPlaceholderField = fieldOpt(strClass, "placeholder"),
                    keybindSettingClass = kbClass,
                    actionSettingClass = actClass,
                    actionGetMethod = actClass.getMethod("getAction"),
                    dropdownSettingClass = dropClass,
                    hudSettingClass = hudSetClass,
                    hudToggleableField = fieldOpt(hudSetClass, "toggleable"),
                    hudElementEnabledMethod = hudElClass.getMethod("getEnabled"),
                    hudElementSetEnabledMethod = hudElClass.getMethod("setEnabled", Boolean::class.javaPrimitiveType),
                    hudElementResetMethod = methodOpt(hudElClass, "reset"),
                    hudElementXMethod = methodOpt(hudElClass, "getX"),
                    hudElementYMethod = methodOpt(hudElClass, "getY"),
                    hudElementScaleMethod = methodOpt(hudElClass, "getScale"),
                    listSettingClass = listSetClass,
                    mapSettingClass = mapSetClass,
                    hudManagerInstance = hudManagerInst,
                    odinModInstance = odinModInst,
                    getClickGuiMethod = odinModClass?.let { methodOpt(it, "getClickGUI") },
                    clickGuiInstance = clickGuiInst,
                    getVersionMethod = odinModClass?.let { methodOpt(it, "getVersion") },
                    inputConstantsClass = icClass,
                    inputConstantsUnknown = icUnknown,
                    inputTypeClass = icTypeClass,
                    inputTypeMouse = icTypeMouse,
                    inputTypeKeyboard = icTypeKeyboard,
                    inputTypeGetOrCreate = icTypeClass?.let { methodOpt(it, "getOrCreate", Int::class.javaPrimitiveType!!) },
                    inputKeyGetType = icKeyClass?.let { methodOpt(it, "getType") },
                    inputKeyGetValue = icKeyClass?.let { methodOpt(it, "getValue") },
                )
            }
        }
    }

    companion object {
        const val ODIN_ACCENT_RGB: Int = 0x8B5CF6

        /**
         * Required runtime class & member contract checked by JAR contract tests.
         */
        val REQUIRED_CLASSES: List<String> = listOf(
            "com.odtheking.odin.features.ModuleManager",
            "com.odtheking.odin.features.Module",
            "com.odtheking.odin.features.Category",
            "com.odtheking.odin.config.ModuleConfig",
            "com.odtheking.odin.clickgui.HudManager",
            "com.odtheking.odin.clickgui.settings.Setting",
            "com.odtheking.odin.clickgui.settings.RenderableSetting",
            "com.odtheking.odin.clickgui.settings.impl.BooleanSetting",
            "com.odtheking.odin.clickgui.settings.impl.NumberSetting",
            "com.odtheking.odin.clickgui.settings.impl.SelectorSetting",
            "com.odtheking.odin.clickgui.settings.impl.ColorSetting",
            "com.odtheking.odin.clickgui.settings.impl.StringSetting",
            "com.odtheking.odin.clickgui.settings.impl.KeybindSetting",
            "com.odtheking.odin.clickgui.settings.impl.ActionSetting",
            "com.odtheking.odin.clickgui.settings.impl.DropdownSetting",
            "com.odtheking.odin.clickgui.settings.impl.HUDSetting",
            "com.odtheking.odin.clickgui.settings.impl.HudElement",
            "com.odtheking.odin.clickgui.settings.impl.ListSetting",
            "com.odtheking.odin.clickgui.settings.impl.MapSetting",
            "com.odtheking.odin.utils.Color",
        )
    }
}
