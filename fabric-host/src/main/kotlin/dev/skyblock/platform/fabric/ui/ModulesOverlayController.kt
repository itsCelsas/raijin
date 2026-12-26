package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.ProvenanceVerifier
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.runtime.LoadedModuleRecord
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.LifecycleState
import kotlin.math.roundToInt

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
    var searchFocused: Boolean = false
    val searchCaret: UiCaretState = UiCaretState()
    var expandedModuleId: String? = null
    var pendingConfirmUninstallId: String? = null
    var pendingConfirmEnableAllId: String? = null
    var pendingConfirmExpiresAtMs: Long = 0L
    var lastStatusMessage: String? = null
    var scrollOffset: Int = 0
    var maxScroll: Int = 0

    fun clearPendingConfirmations() {
        pendingConfirmUninstallId = null
        pendingConfirmEnableAllId = null
        pendingConfirmExpiresAtMs = 0L
    }

    private fun pruneExpiredConfirmations(nowMs: Long = System.currentTimeMillis()) {
        if (pendingConfirmExpiresAtMs > 0L && nowMs > pendingConfirmExpiresAtMs) {
            clearPendingConfirmations()
        }
    }

    fun armConfirmUninstall(moduleId: String, nowMs: Long = System.currentTimeMillis()) {
        pendingConfirmEnableAllId = null
        pendingConfirmUninstallId = moduleId
        pendingConfirmExpiresAtMs = nowMs + CONFIRM_TIMEOUT_MS
    }

    fun armConfirmEnableAll(moduleId: String, nowMs: Long = System.currentTimeMillis()) {
        pendingConfirmUninstallId = null
        pendingConfirmEnableAllId = moduleId
        pendingConfirmExpiresAtMs = nowMs + CONFIRM_TIMEOUT_MS
    }

    fun isConfirmUninstallArmed(moduleId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        pruneExpiredConfirmations(nowMs)
        return pendingConfirmUninstallId == moduleId
    }

    fun isConfirmEnableAllArmed(moduleId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        pruneExpiredConfirmations(nowMs)
        return pendingConfirmEnableAllId == moduleId
    }

    fun selectTab(tab: ModulesOverlayTab) {
        clearPendingConfirmations()
        if (activeTab != tab) {
            activeTab = tab
            scrollOffset = 0
        }
    }

    fun computeBounds(viewportWidth: Int, viewportHeight: Int, dockTopY: Int): UiRect {
        val compact = viewportWidth <= 720 || viewportHeight <= 400
        val marginX = if (compact) 10 else 20
        val topMargin = if (compact) 8 else 24
        val bottomGap = if (compact) 6 else 14
        val maxW = (viewportWidth - marginX * 2).coerceAtLeast(280)
        val w = 680.coerceAtMost(maxW)
        val availH = (dockTopY - topMargin - bottomGap).coerceAtLeast(140)
        val h = 476.coerceAtMost(availH)
        val x = ((viewportWidth - w) / 2).coerceAtLeast(marginX)
        val y = (topMargin + (availH - h) / 2).coerceAtLeast(topMargin)
        return UiRect(x, y, w, h)
    }

    fun featureTileColumnsForWidth(overlayWidth: Int): Int =
        if (overlayWidth >= 460) 2 else 1

    fun updateScrollBounds(contentHeight: Int, viewportBodyHeight: Int) {
        maxScroll = (contentHeight - viewportBodyHeight).coerceAtLeast(0)
        scrollOffset = scrollOffset.coerceIn(0, maxScroll)
    }

    fun scroll(deltaSteps: Double): Boolean {
        if (maxScroll <= 0) return false
        val stepPx = (-deltaSteps * 22.0).roundToInt()
        val before = scrollOffset
        scrollOffset = (scrollOffset + stepPx).coerceIn(0, maxScroll)
        return scrollOffset != before
    }

    fun totalInstalledCount(): Int =
        runtime.loadedModules().count { it.featuresById.isNotEmpty() || !it.manifest.isLibraryModule }

    fun totalRawFeatureCount(): Int =
        runtime.loadedModules().sumOf { it.featuresById.size }

    fun installedRows(): List<InstalledModuleAccordionRow> {
        val q = searchOrGitUrl.trim().lowercase()
        val modules = runtime.loadedModules().filter { it.featuresById.isNotEmpty() || !it.manifest.isLibraryModule }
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

    fun isBuiltInModule(moduleId: String): Boolean =
        moduleId == "platform-core" || runtime.getModule(moduleId)?.archivePath == null

    fun uninstallModule(moduleId: String) {
        if (isBuiltInModule(moduleId)) {
            lastStatusMessage = "Cannot uninstall built-in module '$moduleId'."
            pendingConfirmUninstallId = null
            return
        }
        val archive = runtime.getModule(moduleId)?.archivePath
        runtime.unloadModule(moduleId)
        if (archive != null) {
            runCatching {
                val disabled = archive.resolveSibling("${archive.fileName}.disabled")
                java.nio.file.Files.move(archive, disabled, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }
        if (expandedModuleId == moduleId) expandedModuleId = null
        clearPendingConfirmations()
        runtime.saveConfigAsync()
        lastStatusMessage = "Uninstalled module $moduleId."
    }

    companion object {
        const val CONFIRM_TIMEOUT_MS: Long = 4000L
    }

    fun reloadModule(moduleId: String): Boolean {
        val mod = runtime.getModule(moduleId) ?: return false
        val path = mod.archivePath ?: return false
        val res = runtime.loadModuleFromArchive(path, mod.channel)
        lastStatusMessage = if (res.success) {
            "Reloaded ${mod.manifest.name} in ${res.durationMs}ms."
        } else {
            "Reload failed: ${res.message}"
        }
        return res.success
    }

    fun crashedCount(record: LoadedModuleRecord): Int =
        record.featuresById.keys.count { fid ->
            runtime.featureState(record.manifest.id, fid) == LifecycleState.CRASHED_PAUSED
        }

    fun dependentCount(libraryId: String): Int =
        runtime.loadedModules().count { libraryId in it.manifest.dependencies.keys }

    fun formatPermissionAudit(record: LoadedModuleRecord): String {
        val p = record.manifest.permissions
        if (p.isEmpty()) return "Sandboxed · Zero elevated permissions"
        val parts = mutableListOf<String>()
        if (p.httpDomains.isNotEmpty()) parts.add("HTTP: ${p.httpDomains.joinToString(", ")}")
        if (p.websocketDomains.isNotEmpty()) parts.add("WS: ${p.websocketDomains.joinToString(", ")}")
        if (p.chat.isNotEmpty()) {
            val chatShort = p.chat.map { it.removePrefix("chat.send.") }.joinToString(", ")
            parts.add("Chat: $chatShort")
        }
        if (p.clipboard.isNotEmpty()) {
            val clipShort = p.clipboard.joinToString("+") { it.name.lowercase() }
            parts.add("Clipboard: $clipShort")
        }
        return parts.joinToString(" · ")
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
