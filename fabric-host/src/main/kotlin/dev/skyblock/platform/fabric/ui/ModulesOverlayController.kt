package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.ProvenanceVerifier
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.runtime.LoadedModuleRecord
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.LifecycleState

enum class ModulesOverlayTab {
    INSTALLED,
    REGISTRY,
    LIBRARIES,
    ALPHA,
}

data class ModuleFeatureTile(
    val featureId: String,
    val displayName: String,
    val enabled: Boolean,
    val conflictProviderName: String?,
)

data class InstalledModuleAccordionRow(
    val record: LoadedModuleRecord,
    val enabledCount: Int,
    val totalCount: Int,
    val expanded: Boolean,
    val tiles: List<ModuleFeatureTile>,
)

/**
 * Pure-logic controller for `02-modules-browser-clickgui.svg`.
 */
class ModulesOverlayController(
    private val runtime: PlatformRuntime,
    private val registry: ModuleRegistryIndex,
) {
    var activeTab: ModulesOverlayTab = ModulesOverlayTab.INSTALLED
    var searchOrGitUrl: String = ""
    var expandedModuleId: String? = null
    var lastStatusMessage: String? = null

    fun installedRows(): List<InstalledModuleAccordionRow> {
        val q = searchOrGitUrl.trim().lowercase()
        val modules = runtime.loadedModules().filter { !it.manifest.isLibraryModule }
        return modules
            .filter { mod ->
                q.isEmpty() ||
                    mod.manifest.name.lowercase().contains(q) ||
                    mod.manifest.id.lowercase().contains(q) ||
                    mod.manifest.repository.lowercase().contains(q)
            }
            .map { mod ->
                val tiles = mod.featuresById.values.map { feature ->
                    val fid = feature.descriptor.id
                    val enabled = runtime.featureState(mod.manifest.id, fid) == LifecycleState.ENABLED
                    val conflict = if (feature.descriptor.canonical && !enabled) {
                        val activeProvider = runtime.activeProviderForSlot(fid)
                        if (activeProvider != null && activeProvider != mod.manifest.id) {
                            runtime.getModule(activeProvider)?.manifest?.name?.substringBefore(' ') ?: activeProvider
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                    ModuleFeatureTile(fid, feature.descriptor.name, enabled, conflict)
                }
                InstalledModuleAccordionRow(
                    record = mod,
                    enabledCount = tiles.count { it.enabled },
                    totalCount = tiles.size,
                    expanded = expandedModuleId == mod.manifest.id,
                    tiles = tiles,
                )
            }
    }

    fun libraryModules(): List<LoadedModuleRecord> =
        runtime.loadedModules().filter { it.manifest.isLibraryModule }

    fun registryResults(): List<RegistryRelease> =
        registry.search(searchOrGitUrl, includeAlpha = false)

    fun alphaResults(): List<RegistryRelease> =
        if (runtime.unsafeAlphaEnabled) registry.alphaReleases() else emptyList()

    fun toggleAccordion(moduleId: String) {
        expandedModuleId = if (expandedModuleId == moduleId) null else moduleId
    }

    fun toggleFeatureInPack(moduleId: String, featureId: String) {
        val canonical = CanonicalSlots.find(featureId)
        if (canonical != null && runtime.featureState(moduleId, featureId) != LifecycleState.ENABLED) {
            runtime.switchCanonicalProvider(canonical.id, moduleId)
        } else {
            runtime.toggleFeature(moduleId, featureId)
        }
    }

    fun enableWholePack(moduleId: String) = runtime.enableWholePack(moduleId)

    fun disableAll(moduleId: String) = runtime.disableAllInPack(moduleId)

    fun uninstallModule(moduleId: String) {
        runtime.unloadModule(moduleId)
        if (expandedModuleId == moduleId) expandedModuleId = null
    }

    /**
     * Resolves a pasted Git repository URL in the search bar to a verified release for install prompt.
     */
    fun resolvePastedGitUrl(): RegistryRelease? {
        val input = searchOrGitUrl.trim()
        if (!ProvenanceVerifier.isValidGitRepoUrl(input)) {
            lastStatusMessage = "Enter a valid HTTPS Git repository URL (github.com/gitlab.com/codeberg.org)."
            return null
        }
        val release = registry.findByGitUrl(input)
        if (release == null) {
            lastStatusMessage = "No OIDC-verified release found in registry for $input."
            return null
        }
        if (release.channel == ModuleChannel.ALPHA_MIXIN && !runtime.unsafeAlphaEnabled) {
            lastStatusMessage = "This repo is in the Alpha Mixin channel. Enable Unsafe Alpha in settings first."
            return null
        }
        lastStatusMessage = null
        return release
    }
}
