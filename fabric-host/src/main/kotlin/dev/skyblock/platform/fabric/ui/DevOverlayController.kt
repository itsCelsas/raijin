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

data class DevOverlayLayout(
    val compact: Boolean,
    val columnRect: UiRect,
    val maxFeatureRows: Int,
    val featureRowHeight: Int,
    val terminalRect: UiRect?,
    val maxDiagnostics: Int,
    val diagnosticEntryHeight: Int,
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

    fun computeLayout(
        viewportWidth: Int,
        viewportHeight: Int,
        hasDiagnostics: Boolean,
        featureCount: Int,
        diagnosticCount: Int,
    ): DevOverlayLayout {
        val compact = viewportWidth <= 860 || viewportHeight <= 460
        val margin = if (compact) 10 else 18

        // Top-right floating ClickGUI Dev Column
        val colW = if (compact) {
            192.coerceAtMost((viewportWidth * 32) / 100).coerceAtLeast(150)
        } else {
            242
        }
        val maxRows = when {
            viewportHeight <= 380 -> 4
            compact -> 5
            else -> 6
        }
        val shownRows = featureCount.coerceAtMost(maxRows)
        val rowH = if (compact) 20 else 26
        val headerAndMetaH = if (compact) 56 else 72
        val footerH = if (compact) 20 else 24
        val colH = (headerAndMetaH + shownRows * rowH + footerH)
            .coerceAtMost((viewportHeight - margin * 2).coerceAtLeast(80))
        val colX = (viewportWidth - colW - margin).coerceAtLeast(margin)
        val colY = margin
        val columnRect = UiRect(colX, colY, colW, colH)

        if (!hasDiagnostics || diagnosticCount <= 0) {
            return DevOverlayLayout(
                compact = compact,
                columnRect = columnRect,
                maxFeatureRows = maxRows,
                featureRowHeight = rowH,
                terminalRect = null,
                maxDiagnostics = 0,
                diagnosticEntryHeight = 0,
            )
        }

        // Bottom-left compact Dev Diagnostics terminal (guaranteed never to overlap top-right column or hotbar)
        val maxDiag = if (viewportHeight <= 420) 1 else 2
        val shownDiag = diagnosticCount.coerceAtMost(maxDiag)
        val entryH = if (compact) 56 else 78
        val termHeaderH = if (compact) 22 else 28
        val hotbarReserve = if (viewportHeight <= 400) 40 else 60
        val termH = (termHeaderH + 8 + shownDiag * entryH)
            .coerceAtMost((viewportHeight - hotbarReserve - margin).coerceAtLeast(72))

        val preferredTermW = if (compact) 380 else 564
        val maxNoOverlapW = (colX - margin - 12).coerceAtLeast(220)
        val termY = (viewportHeight - termH - hotbarReserve).coerceAtLeast(margin)
        val verticallyOverlapsCol = termY < columnRect.bottom + 8
        val maxTermW = if (verticallyOverlapsCol) {
            maxNoOverlapW.coerceAtMost(viewportWidth - margin * 2)
        } else {
            (viewportWidth - margin * 2).coerceAtLeast(220)
        }
        val termW = preferredTermW.coerceAtMost(maxTermW)
        val terminalRect = UiRect(margin, termY, termW, termH)

        return DevOverlayLayout(
            compact = compact,
            columnRect = columnRect,
            maxFeatureRows = maxRows,
            featureRowHeight = rowH,
            terminalRect = terminalRect,
            maxDiagnostics = maxDiag,
            diagnosticEntryHeight = entryH,
        )
    }

    fun snapshot(): DevOverlaySnapshot {
        val devModule = runtime.loadedModules().firstOrNull {
            it.channel == ModuleChannel.LOCAL_DEV && !it.manifest.isLibraryModule && it.featuresById.isNotEmpty()
        } ?: runtime.loadedModules().firstOrNull {
            it.channel == ModuleChannel.LOCAL_DEV && !it.manifest.isLibraryModule
        } ?: runtime.loadedModules().firstOrNull { it.channel == ModuleChannel.LOCAL_DEV }
            ?: runtime.loadedModules().firstOrNull { !it.manifest.isLibraryModule && it.featuresById.isNotEmpty() }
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
        val devMod = runtime.loadedModules().firstOrNull {
            it.channel == ModuleChannel.LOCAL_DEV && !it.manifest.isLibraryModule && it.featuresById.isNotEmpty() && it.archivePath != null
        } ?: runtime.loadedModules().firstOrNull {
            it.channel == ModuleChannel.LOCAL_DEV && !it.manifest.isLibraryModule && it.archivePath != null
        } ?: runtime.loadedModules().firstOrNull { it.archivePath != null } ?: return false
        val path = devMod.archivePath ?: return false
        return runtime.loadModuleFromArchive(path, ModuleChannel.LOCAL_DEV).success
    }

    fun clearDiagnostics() = runtime.clearDiagnostics()
}
