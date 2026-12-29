package dev.raijin.api

/**
 * Clean, zero-reflection Kotlin DSL for building a [UnifiedMod] and registering it with [RaijinApi].
 *
 * Example:
 * ```kotlin
 * val mod = raijinMod(id = "my-mod", name = "My Mod", version = "1.0.0", accentRgb = 0x3FB950) {
 *     onSave { MyConfig.save() }
 *     category("Dungeons", CanonicalCategory.DUNGEONS) {
 *         feature("secret_helper", "Secret Helper", "Highlights nearby dungeon secrets") {
 *             enabled({ MyConfig.secretHelper }, { MyConfig.secretHelper = it })
 *             toggle("show_box", "Show Box", true, { MyConfig.showBox }, { MyConfig.showBox = it })
 *             slider("range", "Range", 8.0, 2.0..20.0, 1.0, "m", { MyConfig.range }, { MyConfig.range = it })
 *         }
 *     }
 * }
 * RaijinApi.registerMod(mod)
 * ```
 */
@DslMarker
annotation class RaijinDslMarker

fun raijinMod(
    id: String,
    name: String,
    version: String = "1.0.0",
    description: String = "",
    accentRgb: Int = GeneralUiTintConfig.DEFAULT_ACCENT_RGB,
    badgeCode: String = name.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { "MD" },
    handlesOwnKeybinds: Boolean = false,
    block: RaijinModBuilder.() -> Unit,
): UnifiedMod = RaijinModBuilder(
    id = id,
    name = name,
    version = version,
    description = description,
    accentRgb = accentRgb,
    badgeCode = badgeCode,
    handlesOwnKeybinds = handlesOwnKeybinds,
).apply(block).build()

@RaijinDslMarker
class RaijinModBuilder(
    private val id: String,
    private val name: String,
    private val version: String,
    private val description: String,
    private val accentRgb: Int,
    private val badgeCode: String,
    private val handlesOwnKeybinds: Boolean,
) {
    private val categories = mutableListOf<UnifiedCategory>()
    private val quickActions = mutableListOf<UnifiedModAction>()
    private var hudEditorHandler: (() -> Unit)? = null
    private var nativeGuiHandler: (() -> Unit)? = null
    private var saveHandler: () -> Unit = {}

    fun openHudEditor(handler: () -> Unit) {
        hudEditorHandler = handler
    }

    fun openNativeGui(handler: () -> Unit) {
        nativeGuiHandler = handler
    }

    fun onSave(handler: () -> Unit) {
        saveHandler = handler
    }

    fun quickAction(id: String, label: String, description: String = "", invoke: () -> Unit) {
        quickActions.add(UnifiedModAction(id, label, description, invoke))
    }

    fun category(
        name: String,
        canonicalGroup: CanonicalCategory = CanonicalCategory.infer(name),
        id: String = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_'),
        order: Int = canonicalGroup.defaultOrder,
        block: RaijinCategoryBuilder.() -> Unit,
    ) {
        val builder = RaijinCategoryBuilder(
            modId = this.id,
            modName = this.name,
            modAccentRgb = this.accentRgb,
            categoryId = id,
            categoryName = name,
            canonicalGroup = canonicalGroup,
            order = order,
            modSaveHandler = { saveHandler() },
            modHudEditor = { hudEditorHandler?.invoke() },
            hasModHudEditor = { hudEditorHandler != null },
        )
        builder.block()
        categories.add(builder.build())
    }

    fun build(): UnifiedMod {
        val snapshotCategories = categories.toList()
        val snapshotActions = quickActions.toList()
        return UnifiedMod(
            id = id,
            name = name,
            version = version,
            description = description,
            accentRgb = accentRgb,
            badgeCode = badgeCode,
            handlesOwnKeybinds = handlesOwnKeybinds,
            categories = { snapshotCategories },
            quickActions = { snapshotActions },
            openHudEditor = hudEditorHandler,
            openNativeGui = nativeGuiHandler,
            onSave = { saveHandler() },
        )
    }
}

@RaijinDslMarker
class RaijinCategoryBuilder(
    private val modId: String,
    private val modName: String,
    private val modAccentRgb: Int,
    private val categoryId: String,
    private val categoryName: String,
    private val canonicalGroup: CanonicalCategory,
    private val order: Int,
    private val modSaveHandler: () -> Unit,
    private val modHudEditor: () -> Unit,
    private val hasModHudEditor: () -> Boolean,
) {
    private val features = mutableListOf<UnifiedFeature>()

    fun feature(
        id: String,
        name: String,
        description: String = "",
        alwaysActive: Boolean = false,
        isDev: Boolean = false,
        block: RaijinFeatureBuilder.() -> Unit,
    ) {
        val builder = RaijinFeatureBuilder(
            modId = modId,
            modName = modName,
            modAccentRgb = modAccentRgb,
            featureId = id,
            featureName = name,
            description = description,
            categoryId = categoryId,
            categoryName = categoryName,
            canonicalCategory = canonicalGroup,
            alwaysActive = alwaysActive,
            isDev = isDev,
            modSaveHandler = modSaveHandler,
            defaultHudEditor = { if (hasModHudEditor()) modHudEditor() },
        )
        builder.block()
        features.add(builder.build())
    }

    fun build(): UnifiedCategory {
        val snapshotFeatures = features.toList()
        return UnifiedCategory(
            id = categoryId,
            name = categoryName,
            canonicalGroup = canonicalGroup,
            order = order,
            features = { snapshotFeatures },
        )
    }
}

@RaijinDslMarker
class RaijinFeatureBuilder(
    private val modId: String,
    private val modName: String,
    private val modAccentRgb: Int,
    private val featureId: String,
    private val featureName: String,
    private val description: String,
    private val categoryId: String,
    private val categoryName: String,
    private val canonicalCategory: CanonicalCategory,
    private val alwaysActive: Boolean,
    private val isDev: Boolean,
    private val modSaveHandler: () -> Unit,
    private val defaultHudEditor: () -> Unit,
) {
    private var backingEnabled = alwaysActive
    private var getEnabled: () -> Boolean = { backingEnabled }
    private var setEnabled: (Boolean) -> Unit = { backingEnabled = it }
    private var toggleBindGet: (() -> UnifiedKeybindValue?)? = null
    private var toggleBindSet: ((UnifiedKeybindValue) -> Unit)? = null
    private var hasHud = false
    private var customHudEditor: (() -> Unit)? = null
    private var customScreen: (() -> Unit)? = null
    private val settingsList = mutableListOf<UnifiedSetting>()

    fun enabled(get: () -> Boolean, set: (Boolean) -> Unit) {
        getEnabled = get
        setEnabled = set
    }

    fun toggleKeybind(
        get: () -> UnifiedKeybindValue,
        set: (UnifiedKeybindValue) -> Unit,
    ) {
        toggleBindGet = get
        toggleBindSet = set
    }

    fun hasHud(openEditor: (() -> Unit)? = null) {
        hasHud = true
        customHudEditor = openEditor ?: defaultHudEditor
    }

    fun customScreen(open: () -> Unit) {
        customScreen = open
    }

    fun setting(setting: UnifiedSetting) {
        settingsList.add(setting)
    }

    fun toggle(
        id: String,
        name: String,
        defaultValue: Boolean = false,
        get: () -> Boolean,
        set: (Boolean) -> Unit,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
    ) {
        settingsList.add(
            UnifiedSetting.Toggle(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                defaultValue = defaultValue,
                get = get,
                set = set,
            )
        )
    }

    fun slider(
        id: String,
        name: String,
        defaultValue: Double,
        range: ClosedFloatingPointRange<Double>,
        step: Double = 0.1,
        unitSuffix: String = "",
        get: () -> Double,
        set: (Double) -> Unit,
        isInteger: Boolean = false,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
    ) {
        settingsList.add(
            UnifiedSetting.NumberSlider(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                min = range.start,
                max = range.endInclusive,
                step = step,
                unitSuffix = unitSuffix,
                isInteger = isInteger,
                defaultValue = defaultValue,
                get = get,
                set = set,
            )
        )
    }

    fun rangeSlider(
        id: String,
        name: String,
        defaultStart: Double,
        defaultEnd: Double,
        range: ClosedFloatingPointRange<Double>,
        step: Double = 1.0,
        unitSuffix: String = "",
        getStart: () -> Double,
        getEnd: () -> Double,
        setRange: (Double, Double) -> Unit,
        isInteger: Boolean = false,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
    ) {
        settingsList.add(
            UnifiedSetting.RangeSlider(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                min = range.start,
                max = range.endInclusive,
                step = step,
                unitSuffix = unitSuffix,
                isInteger = isInteger,
                defaultStart = defaultStart,
                defaultEnd = defaultEnd,
                getStart = getStart,
                getEnd = getEnd,
                setRange = setRange,
            )
        )
    }

    fun selector(
        id: String,
        name: String,
        options: List<String>,
        defaultIndex: Int = 0,
        getIndex: () -> Int,
        setIndex: (Int) -> Unit,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
    ) {
        settingsList.add(
            UnifiedSetting.Selector(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                options = options,
                defaultIndex = defaultIndex,
                getIndex = getIndex,
                setIndex = setIndex,
            )
        )
    }

    fun dropdownGroup(
        id: String,
        name: String,
        defaultExpanded: Boolean = false,
        isExpanded: () -> Boolean,
        setExpanded: (Boolean) -> Unit,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
    ) {
        settingsList.add(
            UnifiedSetting.DropdownGroup(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                defaultExpanded = defaultExpanded,
                isExpanded = isExpanded,
                setExpanded = setExpanded,
            )
        )
    }

    fun color(
        id: String,
        name: String,
        defaultArgb: Int,
        getArgb: () -> Int,
        setArgb: (Int) -> Unit,
        allowAlpha: Boolean = true,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
    ) {
        settingsList.add(
            UnifiedSetting.Color(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                allowAlpha = allowAlpha,
                defaultArgb = defaultArgb,
                getArgb = getArgb,
                setArgb = setArgb,
            )
        )
    }

    fun keybind(
        id: String,
        name: String,
        defaultKeybind: UnifiedKeybindValue = UnifiedKeybindValue.UNBOUND,
        getKeybind: () -> UnifiedKeybindValue,
        setKeybind: (UnifiedKeybindValue) -> Unit,
        onPress: (() -> Unit)? = null,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
    ) {
        settingsList.add(
            UnifiedSetting.Keybind(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                isFeatureToggle = false,
                defaultKeybind = defaultKeybind,
                getKeybind = getKeybind,
                setKeybind = setKeybind,
                onPress = onPress,
            )
        )
    }

    fun textInput(
        id: String,
        name: String,
        defaultValue: String = "",
        get: () -> String,
        set: (String) -> Unit,
        placeholder: String = "",
        maxLength: Int = 128,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
    ) {
        settingsList.add(
            UnifiedSetting.TextInput(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                placeholder = placeholder,
                maxLength = maxLength,
                defaultValue = defaultValue,
                get = get,
                set = set,
            )
        )
    }

    fun action(
        id: String,
        name: String,
        buttonLabel: String = name,
        description: String = "",
        section: String? = null,
        visible: () -> Boolean = { true },
        invoke: () -> Unit,
    ) {
        settingsList.add(
            UnifiedSetting.Action(
                id = id,
                name = name,
                description = description,
                section = section,
                isVisible = visible,
                buttonLabel = buttonLabel,
                invoke = invoke,
            )
        )
    }

    fun build(): UnifiedFeature {
        val snapshot = settingsList.toList()
        return UnifiedFeature(
            modId = modId,
            modName = modName,
            modAccentRgb = modAccentRgb,
            id = featureId,
            name = featureName,
            description = description,
            categoryId = categoryId,
            categoryName = categoryName,
            canonicalCategory = canonicalCategory,
            isEnabled = getEnabled,
            setEnabled = setEnabled,
            alwaysActive = alwaysActive,
            isDev = isDev,
            settings = { snapshot },
            toggleKeybind = toggleBindGet,
            setToggleKeybind = toggleBindSet,
            hasHudElements = hasHud || snapshot.any { it is UnifiedSetting.HudControl },
            openHudEditor = customHudEditor,
            openCustomScreen = customScreen,
            onSave = modSaveHandler,
        )
    }
}
