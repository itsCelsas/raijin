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

enum class DevConsoleTab {
    PROFILER,
    DIAGNOSTICS,
}

/**
 * Pure-logic controller for the live Dev HUD overlay and the Interactive Dev Console & Profiler.
 */
class DevOverlayController(
    private val runtime: PlatformRuntime,
    private val hotReloadPortProvider: () -> Int?,
) {
    var visible: Boolean = false
    var diagnosticsTabStdout: Boolean = false
    var consoleTab: DevConsoleTab = DevConsoleTab.PROFILER
    var selectedModuleId: String? = null
    var profilerAllActiveMode: Boolean = true
    var consoleScrollOffset: Int = 0
    var consoleMaxScroll: Int = 0
    var lastConsoleStatus: String? = null
    var idleProfilerExpanded: Boolean = false

    fun selectAllActiveProfiler() {
        profilerAllActiveMode = true
        selectedModuleId = null
        consoleScrollOffset = 0
    }

    fun activeCountForModule(moduleId: String): Int =
        runtime.featureHealthForModule(moduleId).count {
            it.state == dev.skyblock.platform.sdk.LifecycleState.ENABLED ||
                it.state == dev.skyblock.platform.sdk.LifecycleState.CRASHED_PAUSED
        }

    fun allModuleFeatureHealth(): List<FeatureHealthSnapshot> =
        runtime.loadedModules().flatMap { runtime.featureHealthForModule(it.manifest.id) }

    fun recentHostFrameTimesMs(): FloatArray = runtime.boundary.recentHostFrameTimesMs()

    fun toggleProfilerFeature(moduleId: String, featureId: String) {
        runtime.toggleFeature(moduleId, featureId)
    }

    fun featureDisplayName(moduleId: String, featureId: String): String {
        val canonicalName = dev.skyblock.platform.sdk.CanonicalSlots.find(featureId)?.displayName
        if (canonicalName != null) return canonicalName
        return runtime.getModule(moduleId)?.featuresById?.get(featureId)?.descriptor?.name
            ?: featureId.substringAfterLast('.').replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    fun selectConsoleTab(tab: DevConsoleTab) {
        if (consoleTab != tab) {
            consoleTab = tab
            consoleScrollOffset = 0
        }
    }

    fun selectModule(moduleId: String) {
        profilerAllActiveMode = false
        selectedModuleId = moduleId
        consoleScrollOffset = 0
    }

    fun availableFeatureModules(): List<String> =
        runtime.loadedModules()
            .filter { it.featuresById.isNotEmpty() }
            .map { it.manifest.id }

    fun computeConsoleBounds(viewportWidth: Int, viewportHeight: Int, dockTopY: Int): UiRect {
        val compact = viewportWidth <= 720 || viewportHeight <= 400
        val marginX = if (compact) 10 else 20
        val topMargin = if (compact) 8 else 20
        val bottomGap = if (compact) 6 else 12
        val maxW = (viewportWidth - marginX * 2).coerceAtLeast(280)
        val w = 680.coerceAtMost(maxW)
        val availH = (dockTopY - topMargin - bottomGap).coerceAtLeast(140)
        val h = 440.coerceAtMost(availH)
        val x = ((viewportWidth - w) / 2).coerceAtLeast(marginX)
        val y = (topMargin + (availH - h) / 2).coerceAtLeast(topMargin)
        return UiRect(x, y, w, h)
    }

    fun updateConsoleScrollBounds(contentHeight: Int, viewportBodyHeight: Int) {
        consoleMaxScroll = (contentHeight - viewportBodyHeight).coerceAtLeast(0)
        consoleScrollOffset = consoleScrollOffset.coerceIn(0, consoleMaxScroll)
    }

    fun scrollConsole(deltaSteps: Double): Boolean {
        if (consoleMaxScroll <= 0) return false
        val stepPx = (-deltaSteps * 22.0).toInt()
        val before = consoleScrollOffset
        consoleScrollOffset = (consoleScrollOffset + stepPx).coerceIn(0, consoleMaxScroll)
        return consoleScrollOffset != before
    }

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
            196.coerceAtMost((viewportWidth * 32) / 100).coerceAtLeast(154)
        } else {
            248
        }
        val maxRows = when {
            viewportHeight <= 380 -> 4
            compact -> 5
            else -> 6
        }
        val shownRows = featureCount.coerceAtMost(maxRows)
        val rowH = if (compact) 20 else 25
        val headerAndMetaH = if (compact) 56 else 70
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
        val explicit = selectedModuleId?.let { runtime.getModule(it) }
        val devModule = explicit
            ?: runtime.loadedModules().firstOrNull {
                it.channel == ModuleChannel.LOCAL_DEV && it.featuresById.isNotEmpty()
            } ?: runtime.loadedModules().firstOrNull {
                it.channel == ModuleChannel.LOCAL_DEV && !it.manifest.isLibraryModule
            } ?: runtime.loadedModules().firstOrNull { it.channel == ModuleChannel.LOCAL_DEV }
            ?: runtime.loadedModules().firstOrNull { it.featuresById.isNotEmpty() }
            ?: runtime.loadedModules().firstOrNull { !it.manifest.isLibraryModule }
        return DevOverlaySnapshot(
            activeDevModuleId = devModule?.manifest?.id,
            lastReloadMs = devModule?.lastReloadMs ?: 0L,
            sandboxEnforced = true,
            hotReloadPort = hotReloadPortProvider(),
            featureHealth = devModule?.let { runtime.featureHealthForModule(it.manifest.id) }.orEmpty(),
            diagnostics = runtime.diagnostics().takeLast(24).reversed(),
        )
    }

    fun retryFeature(moduleId: String, featureId: String): Boolean {
        val ok = runtime.retryCrashedFeature(moduleId, featureId)
        lastConsoleStatus = if (ok) "Retried $featureId successfully." else "Retry failed for $featureId."
        return ok
    }

    fun resetProfiler() {
        runtime.boundary.resetProfiler()
        lastConsoleStatus = "Profiler counters cleared."
    }

    fun reloadModule(moduleId: String): Boolean {
        val mod = runtime.getModule(moduleId) ?: return false
        val path = mod.archivePath ?: run {
            lastConsoleStatus = "$moduleId is a built-in module (no archive to reload)."
            return false
        }
        val res = runtime.loadModuleFromArchive(path, mod.channel)
        lastConsoleStatus = if (res.success) {
            "Hot reloaded $moduleId in ${res.durationMs}ms."
        } else {
            "Reload failed: ${res.message}"
        }
        return res.success
    }

    fun reloadActiveDevModule(): Boolean {
        val explicit = selectedModuleId?.let { runtime.getModule(it) }?.takeIf { it.archivePath != null }
        val devMod = explicit
            ?: runtime.loadedModules().firstOrNull {
                it.channel == ModuleChannel.LOCAL_DEV && it.featuresById.isNotEmpty() && it.archivePath != null
            } ?: runtime.loadedModules().firstOrNull {
                it.channel == ModuleChannel.LOCAL_DEV && !it.manifest.isLibraryModule && it.archivePath != null
            } ?: runtime.loadedModules().firstOrNull { it.archivePath != null } ?: return false
        return reloadModule(devMod.manifest.id)
    }

    fun formatCrashReport(entry: DiagnosticEntry): String = buildString {
        appendLine("=== Strata Diagnostic Report ===")
        appendLine("Module: ${entry.moduleId}")
        entry.featureId?.let { appendLine("Feature: $it") }
        appendLine("Kind: ${entry.kind}")
        appendLine("Title: ${entry.title}")
        appendLine("Detail: ${entry.detail}")
        if (entry.sweptResources > 0) {
            appendLine("Swept Resources: ${entry.sweptResources}")
        }
        entry.suggestedFix?.let { appendLine("Suggested Fix: $it") }
        if (entry.stackFrames.isNotEmpty()) {
            appendLine("Stack Trace:")
            for (frame in entry.stackFrames) {
                appendLine(frame)
            }
        }
    }.trimEnd()

    fun clearDiagnostics() {
        runtime.clearDiagnostics()
        lastConsoleStatus = "Diagnostics cleared."
    }
}
