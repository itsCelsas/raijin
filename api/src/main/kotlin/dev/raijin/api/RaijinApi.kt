package dev.raijin.api

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Fabric custom entrypoint interface for mods that integrate directly with Raijin's ClickGUI Hub.
 *
 * Declare in `fabric.mod.json`:
 * ```json
 * "entrypoints": {
 *   "raijin": [
 *     "com.example.mymod.MyRaijinIntegration"
 *   ]
 * }
 * ```
 */
fun interface RaijinEntrypoint {
    fun register(api: RaijinApi)
}

/**
 * Listener notified when mods are registered, updated, or unregistered in [RaijinApi].
 */
fun interface RaijinApiListener {
    fun onRegistryChanged()
}

/**
 * Public programmatic registry for Raijin's Unified ClickGUI Hub.
 *
 * Zero Minecraft or Fabric compile dependencies: any future mod can depend on `raijin-api`
 * and register its categories, features, settings, dynamic visibility rules, keybinds,
 * custom actions, and HUD editor hooks cleanly with zero reflection.
 */
object RaijinApi {
    const val API_VERSION: Int = 1

    private val lock = Any()
    private val modsById = LinkedHashMap<String, UnifiedMod>()
    private val listeners = CopyOnWriteArrayList<RaijinApiListener>()

    @Volatile
    private var openGuiHandler: (() -> Unit)? = null

    @Volatile
    private var themeProvider: ThemeTintProvider = object : ThemeTintProvider {
        private val defaultConfig = GeneralUiTintConfig()
        override fun currentConfig(): GeneralUiTintConfig = defaultConfig
        override fun currentTokens(): UiThemeTokens = defaultConfig.toTokens()
    }

    /**
     * Registers or replaces a [UnifiedMod] in Raijin's ClickGUI Hub.
     */
    fun registerMod(mod: UnifiedMod) {
        require(mod.id.isNotBlank()) { "UnifiedMod.id must not be blank" }
        require(mod.name.isNotBlank()) { "UnifiedMod.name must not be blank" }
        synchronized(lock) {
            modsById[mod.id] = mod
        }
        notifyListeners()
    }

    /**
     * Unregisters a mod by its [modId]. Returns true if a mod was removed.
     */
    fun unregisterMod(modId: String): Boolean {
        val removed = synchronized(lock) { modsById.remove(modId) != null }
        if (removed) notifyListeners()
        return removed
    }

    /**
     * Clears all registered mods (primarily for unit tests).
     */
    fun clearAll() {
        synchronized(lock) {
            modsById.clear()
        }
        notifyListeners()
    }

    fun getMod(modId: String): UnifiedMod? = synchronized(lock) { modsById[modId] }

    fun mods(): List<UnifiedMod> = synchronized(lock) { modsById.values.toList() }

    fun allFeatures(includeDev: Boolean = false): List<UnifiedFeature> =
        mods().flatMap { mod ->
            mod.allFeatures().filter { includeDev || !it.isDev }
        }

    fun findFeature(modId: String, featureId: String): UnifiedFeature? =
        getMod(modId)?.allFeatures()?.firstOrNull { it.id == featureId }

    /**
     * Persists configuration for every registered mod via its [UnifiedMod.onSave] hook.
     */
    fun saveAll() {
        for (mod in mods()) {
            try {
                mod.onSave()
            } catch (_: Throwable) {
                // Individual mod save failures must never crash other mods or Raijin
            }
        }
    }

    /**
     * Dispatches an in-game key or mouse press (Raijin encoded code) to API-managed mods
     * (`handlesOwnKeybinds == false`). Mods like Odin and NoammAddons handle their own
     * input natively and set `handlesOwnKeybinds = true` to avoid double-firing.
     */
    fun dispatchInputKeybind(encodedCode: Int): Int {
        if (encodedCode == 0 || encodedCode == -1) return 0
        var fired = 0
        for (mod in mods()) {
            if (mod.handlesOwnKeybinds) continue
            for (feature in mod.allFeatures()) {
                val toggleKb = feature.toggleKeybind?.invoke()
                if (toggleKb != null && toggleKb.encodedCode == encodedCode) {
                    try {
                        feature.toggle()
                        fired++
                    } catch (_: Throwable) {
                    }
                }
                if (feature.isEnabled() || feature.alwaysActive) {
                    for (setting in feature.settings()) {
                        if (setting is UnifiedSetting.Keybind && !setting.isFeatureToggle) {
                            if (setting.getKeybind().encodedCode == encodedCode) {
                                try {
                                    setting.onPress?.invoke()
                                    fired++
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    }
                }
            }
        }
        return fired
    }

    fun addListener(listener: RaijinApiListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: RaijinApiListener) {
        listeners.remove(listener)
    }

    /**
     * Requests Raijin to open its unified ClickGUI screen if the host mod is active.
     */
    fun openClickGui(): Boolean {
        val handler = openGuiHandler ?: return false
        handler()
        return true
    }

    /**
     * Reads Raijin's current resolved theme tokens.
     */
    fun theme(): ThemeTintProvider = themeProvider

    /**
     * Internal host hook installed by `raijin-fabric`.
     */
    fun installHostHooks(
        onOpenClickGui: () -> Unit,
        themeTintProvider: ThemeTintProvider,
    ) {
        openGuiHandler = onOpenClickGui
        themeProvider = themeTintProvider
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            try {
                listener.onRegistryChanged()
            } catch (_: Throwable) {
            }
        }
    }
}
