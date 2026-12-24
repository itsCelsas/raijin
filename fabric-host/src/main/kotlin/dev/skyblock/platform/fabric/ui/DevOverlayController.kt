package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.runtime.DiagnosticEntry
import dev.skyblock.platform.runtime.FeatureHealthSnapshot
import dev.skyblock.platform.runtime.PlatformRuntime

data class DevOverlaySnapshot(
    val activeDevModuleId: String?,
    val lastReloadMs: Long,
    val sandboxEnforced: Boolean,
    val hotReloadPort: Int?,
    val featureHealth: List<FeatureHealthSnapshot>,
    val diagnostics: List<DiagnosticEntry>,
)

/**
 * Pure-logic controller for `05-dev-console-crash-isolation.svg`.
 */
class DevOverlayController(
    private val runtime: PlatformRuntime,
    private val hotReloadPortProvider: () -> Int?,
) {
    var visible: Boolean = true
    var diagnosticsTabStdout: Boolean = false

    fun snapshot(): DevOverlaySnapshot {
        val devModule = runtime.loadedModules().firstOrNull { it.channel == ModuleChannel.LOCAL_DEV }
            ?: runtime.loadedModules().firstOrNull { !it.manifest.isLibraryModule }
        return DevOverlaySnapshot(
            activeDevModuleId = devModule?.manifest?.id,
            lastReloadMs = devModule?.lastReloadMs ?: 0L,
            sandboxEnforced = true,
            hotReloadPort = hotReloadPortProvider(),
            featureHealth = devModule?.let { runtime.featureHealthForModule(it.manifest.id) }.orEmpty(),
            diagnostics = runtime.diagnostics().takeLast(6).reversed(),
        )
    }

    fun retryFeature(moduleId: String, featureId: String): Boolean =
        runtime.retryCrashedFeature(moduleId, featureId)

    fun reloadActiveDevModule(): Boolean {
        val devMod = runtime.loadedModules().firstOrNull { it.archivePath != null } ?: return false
        val path = devMod.archivePath ?: return false
        return runtime.loadModuleFromArchive(path, ModuleChannel.LOCAL_DEV).success
    }

    fun clearDiagnostics() = runtime.clearDiagnostics()
}
