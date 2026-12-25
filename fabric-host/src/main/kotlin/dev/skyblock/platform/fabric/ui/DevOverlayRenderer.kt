package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.runtime.DiagnosticKind
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.UiThemeTokens

/**
 * Pure-Kotlin SVG-faithful renderer for `05-dev-console-crash-isolation.svg`.
 */
class DevOverlayRenderer(
    private val controller: DevOverlayController,
) {
    fun render(
        canvas: UiCanvas,
        viewportWidth: Int,
        viewportHeight: Int,
        tokens: UiThemeTokens,
    ) {
        if (!controller.visible) return
        val snap = controller.snapshot()
        val layout = controller.computeLayout(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            hasDiagnostics = snap.diagnostics.isNotEmpty(),
            featureCount = snap.featureHealth.size,
            diagnosticCount = snap.diagnostics.size,
        )

        val textScale = if (layout.compact) 0.90f else 1.0f
        val metaScale = if (layout.compact) 0.80f else 0.88f

        // 1. Top-Right compact opt-in Dev HUD Monitor (read-only status, zero fake buttons)
        val cr = layout.columnRect
        val headerH = if (layout.compact) 24 else 28

        UiDrawPrimitives.drawSoftShadow(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 7f, offsetY = 4f, spread = 8f, maxAlpha = 0x52)
        UiDrawPrimitives.fillRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 7f, tokens.panelBackground)
        UiDrawPrimitives.fillTopRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), headerH.toFloat(), 7f, tokens.headerBackground)
        UiDrawPrimitives.drawHorizontalDivider(canvas, cr.x + 1, cr.y + headerH, cr.w - 2, 0xFF232630.toInt())

        // Header: Strata emblem + module id + reload ms
        UiDrawPrimitives.drawStrataEmblem(canvas, (cr.x + 8).toFloat(), cr.y + (headerH - 12) / 2f, 12f)
        val reloadLabel = "${snap.lastReloadMs}ms"
        val reloadW = canvas.measureText(reloadLabel, metaScale)
        val hdrTextY = cr.y + (headerH - canvas.lineHeight(textScale)) / 2f
        val hdrMetaY = cr.y + (headerH - canvas.lineHeight(metaScale)) / 2f
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            snap.activeDevModuleId ?: "strata-dev",
            (cr.x + 24).toFloat(),
            hdrTextY,
            cr.w - 38 - reloadW,
            0xFFEDF0F5.toInt(),
            textScale,
            bold = true,
        )
        canvas.drawText(reloadLabel, (cr.right - 10 - reloadW).toFloat(), hdrMetaY, tokens.accentColor, metaScale)

        // Sandbox status band (clean read-only metadata, no fake Reload button)
        val metaBandY = cr.y + headerH + (if (layout.compact) 5 else 7)
        val metaH = if (layout.compact) 14 else 16
        val sandboxText = if (snap.hotReloadPort != null) "Sandbox · :${snap.hotReloadPort}" else "Sandbox · active"
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            sandboxText,
            (cr.x + 10).toFloat(),
            metaBandY.toFloat(),
            cr.w - 20,
            0xFF8C97AD.toInt(),
            metaScale,
        )

        val rowsTop = metaBandY + metaH + (if (layout.compact) 4 else 6)
        UiDrawPrimitives.drawHorizontalDivider(canvas, cr.x + 8, rowsTop - 2, cr.w - 16, 0xFF1D2029.toInt())

        // Scissor-clipped active feature health rows (human-readable names)
        val footerH = if (layout.compact) 18 else 22
        val rowsAreaH = (cr.bottom - footerH - rowsTop).coerceAtLeast(0)
        if (rowsAreaH > 0) {
            canvas.pushScissor(cr.x + 1, rowsTop, cr.w - 2, rowsAreaH)
            var ry = rowsTop + 2
            val prioritized = snap.featureHealth.sortedWith(
                compareByDescending<dev.skyblock.platform.runtime.FeatureHealthSnapshot> { it.state == LifecycleState.CRASHED_PAUSED }
                    .thenByDescending { it.state == LifecycleState.ENABLED }
                    .thenByDescending { it.peakExecutionMs }
            )
            for (fh in prioritized.take(layout.maxFeatureRows)) {
                val rh = layout.featureRowHeight
                val dotColor = when (fh.state) {
                    LifecycleState.ENABLED -> tokens.semanticVerifiedGreen
                    LifecycleState.CRASHED_PAUSED -> tokens.semanticCrashRed
                    LifecycleState.SANDBOX_BLOCKED -> tokens.semanticSandboxWarningAmber
                    else -> 0xFF5A6273.toInt()
                }
                if (fh.state == LifecycleState.CRASHED_PAUSED) {
                    UiDrawPrimitives.fillRoundedRect(canvas, (cr.x + 5).toFloat(), ry.toFloat(), (cr.w - 10).toFloat(), (rh - 2).toFloat(), 4f, 0xFF1F1519.toInt())
                }
                UiDrawPrimitives.fillCircle(canvas, cr.x + 12f, ry + (rh - 2) / 2f, 2.5f, dotColor)
                val statusStr = when (fh.state) {
                    LifecycleState.CRASHED_PAUSED -> "paused"
                    LifecycleState.SANDBOX_BLOCKED -> "blocked"
                    else -> formatMsCompact(if (fh.peakExecutionMs >= 0.05) fh.avgExecutionMs else fh.lastExecutionMs)
                }
                val statusColor = when (fh.state) {
                    LifecycleState.CRASHED_PAUSED -> tokens.semanticCrashRed
                    LifecycleState.SANDBOX_BLOCKED -> tokens.semanticSandboxWarningAmber
                    else -> 0xFF7D879B.toInt()
                }
                val stW = canvas.measureText(statusStr, metaScale)
                val rowTextY = ry + ((rh - 2) - canvas.lineHeight(textScale)) / 2f
                val rowMetaY = ry + ((rh - 2) - canvas.lineHeight(metaScale)) / 2f
                val displayName = controller.featureDisplayName(fh.key.moduleId, fh.key.featureId)
                UiDrawPrimitives.drawTextTruncated(
                    canvas,
                    displayName,
                    (cr.x + 21).toFloat(),
                    rowTextY,
                    cr.w - 34 - stW,
                    if (fh.state == LifecycleState.CRASHED_PAUSED) 0xFFF2F5FA.toInt() else 0xFFD5DCE8.toInt(),
                    textScale,
                )
                canvas.drawText(statusStr, (cr.right - 10 - stW).toFloat(), rowMetaY, statusColor, metaScale)
                ry += rh
            }
            canvas.popScissor()
        }

        // Footer hint
        val fDivY = cr.bottom - footerH
        UiDrawPrimitives.drawHorizontalDivider(canvas, cr.x + 8, fDivY, cr.w - 16, 0xFF1D2029.toInt())
        val hint = "/strata dev to hide"
        val hintW = canvas.measureText(hint, metaScale)
        val hintX = (cr.centerX - hintW / 2).coerceAtLeast(cr.x + 8)
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            hint,
            hintX.toFloat(),
            fDivY + (footerH - canvas.lineHeight(metaScale)) / 2f,
            cr.w - 16,
            0xFF6B758A.toInt(),
            metaScale,
        )

        UiDrawPrimitives.strokeRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 7f, tokens.panelBorder, 1f)

        // 2. Bottom-Left compact Dev Diagnostics terminal (read-only HUD feed, no fake Clear button)
        val tr = layout.terminalRect ?: return
        val termHdrH = if (layout.compact) 22 else 26

        UiDrawPrimitives.drawSoftShadow(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), 7f, offsetY = 4f, spread = 8f, maxAlpha = 0x52)
        UiDrawPrimitives.fillRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), 7f, 0xF210131B.toInt())
        UiDrawPrimitives.fillTopRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), termHdrH.toFloat(), 7f, 0xFF161A24.toInt())
        UiDrawPrimitives.drawHorizontalDivider(canvas, tr.x + 1, tr.y + termHdrH, tr.w - 2, 0xFF222631.toInt())

        val thTextY = tr.y + (termHdrH - canvas.lineHeight(textScale)) / 2f
        val thMetaY = tr.y + (termHdrH - canvas.lineHeight(metaScale)) / 2f
        val diagTitle = "Strata Dev (${snap.diagnostics.size})"
        canvas.drawStyledText(diagTitle, (tr.x + 11).toFloat(), thTextY, 0xFFEDF0F5.toInt(), textScale, bold = true)
        val consoleHint = "/strata dev console"
        val hintCW = canvas.measureText(consoleHint, metaScale)
        canvas.drawText(consoleHint, (tr.right - 10 - hintCW).toFloat(), thMetaY, 0xFF6B758A.toInt(), metaScale)

        val entries = snap.diagnostics.take(layout.maxDiagnostics)
        val termBodyH = (tr.h - termHdrH - 4).coerceAtLeast(0)
        if (termBodyH > 0) {
            canvas.pushScissor(tr.x + 1, tr.y + termHdrH + 1, tr.w - 2, termBodyH)
            var ey = tr.y + termHdrH + 6
            val lineStep = if (layout.compact) 11 else 14
            for ((idx, diag) in entries.withIndex()) {
                val entryH = layout.diagnosticEntryHeight
                val barColor = when (diag.kind) {
                    DiagnosticKind.FEATURE_CRASH -> tokens.semanticCrashRed
                    DiagnosticKind.SANDBOX_VIOLATION -> tokens.semanticSandboxWarningAmber
                    else -> tokens.accentColor
                }
                UiDrawPrimitives.fillRoundedRect(canvas, (tr.x + 9).toFloat(), ey.toFloat(), 2.5f, (entryH - 8).coerceAtLeast(16).toFloat(), 1.2f, barColor)

                val textX = tr.x + 19
                val availW = (tr.w - 28).coerceAtLeast(80)
                UiDrawPrimitives.drawTextTruncated(canvas, diag.title, textX.toFloat(), ey.toFloat(), availW, 0xFFF2F5FA.toInt(), textScale)
                UiDrawPrimitives.drawTextTruncated(canvas, diag.detail, textX.toFloat(), (ey + lineStep).toFloat(), availW, barColor, metaScale)
                val line3 = diag.suggestedFix ?: diag.stackFrames.firstOrNull().orEmpty()
                if (line3.isNotEmpty()) {
                    val line3Color = if (diag.suggestedFix != null) tokens.semanticVerifiedGreen else tokens.accentColor
                    UiDrawPrimitives.drawTextTruncated(canvas, line3, textX.toFloat(), (ey + lineStep * 2).toFloat(), availW, line3Color, metaScale)
                }
                if (diag.sweptResources > 0) {
                    UiDrawPrimitives.drawTextTruncated(
                        canvas,
                        "Swept ${diag.sweptResources} resources · hot reload to reset",
                        textX.toFloat(),
                        (ey + lineStep * 3).toFloat(),
                        availW,
                        tokens.semanticVerifiedGreen,
                        metaScale,
                    )
                }
                ey += entryH
                if (idx < entries.lastIndex) {
                    UiDrawPrimitives.drawHorizontalDivider(canvas, tr.x + 10, ey - 4, tr.w - 20, 0xFF1C202A.toInt())
                }
            }
            canvas.popScissor()
        }

        UiDrawPrimitives.strokeRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), 7f, 0xFF252934.toInt(), 1f)
    }

    private fun formatMsCompact(ms: Double): String {
        val tenths = (ms * 100.0).toInt()
        val whole = tenths / 100
        val frac = kotlin.math.abs(tenths % 100)
        return if (frac < 10) "$whole.0${frac}ms" else "$whole.${frac}ms"
    }
}
