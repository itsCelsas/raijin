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

        val textScale = if (layout.compact) 0.82f else 0.94f
        val metaScale = if (layout.compact) 0.72f else 0.82f

        // 1. Top-Right floating ClickGUI Dev Column
        val cr = layout.columnRect
        val headerH = if (layout.compact) 24 else 30

        UiDrawPrimitives.drawSoftShadow(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 7f, offsetY = 5f, spread = 7f, maxAlpha = 0x5A)
        UiDrawPrimitives.fillRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 7f, tokens.panelBackground)
        UiDrawPrimitives.fillTopRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), headerH.toFloat(), 7f, tokens.headerBackground)
        UiDrawPrimitives.drawHorizontalDivider(canvas, cr.x + 1, cr.y + headerH, cr.w - 2, 0xFF232630.toInt())

        // Header: Strata emblem + verified dot + module id + reload ms
        UiDrawPrimitives.drawStrataEmblem(canvas, (cr.x + 8).toFloat(), cr.y + (headerH - 12) / 2f, 12f)
        val reloadLabel = "${snap.lastReloadMs}ms"
        val reloadW = canvas.measureText(reloadLabel, metaScale)
        val hdrTextY = cr.y + (headerH - canvas.lineHeight(textScale)) / 2f + 0.5f
        val hdrMetaY = cr.y + (headerH - canvas.lineHeight(metaScale)) / 2f + 0.5f
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            snap.activeDevModuleId ?: "strata-dev",
            (cr.x + 24).toFloat(),
            hdrTextY,
            cr.w - 38 - reloadW,
            0xFFEDF0F5.toInt(),
            textScale,
        )
        canvas.drawText(reloadLabel, (cr.right - 10 - reloadW).toFloat(), hdrMetaY, tokens.accentColor, metaScale)

        // Sandbox status + Reload badge pill (matches SVG 05)
        val metaBandY = cr.y + headerH + (if (layout.compact) 4 else 6)
        val pillW = if (layout.compact) 42 else 54
        val pillH = if (layout.compact) 16 else 19
        val pillX = cr.right - 10 - pillW
        UiDrawPrimitives.fillRoundedRect(canvas, pillX.toFloat(), metaBandY.toFloat(), pillW.toFloat(), pillH.toFloat(), 4f, 0xFF1B2638.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, pillX.toFloat(), metaBandY.toFloat(), pillW.toFloat(), pillH.toFloat(), 4f, 0xFF2C4469.toInt(), 1f)
        val relTw = canvas.measureText("Reload", metaScale)
        canvas.drawText("Reload", (pillX + (pillW - relTw) / 2).toFloat(), metaBandY + (pillH - canvas.lineHeight(metaScale)) / 2f + 0.5f, 0xFF79B8FF.toInt(), metaScale)

        val sandboxText = if (snap.hotReloadPort != null) "sandbox on · :${snap.hotReloadPort}" else "sandbox on · localhost"
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            sandboxText,
            (cr.x + 10).toFloat(),
            metaBandY + (pillH - canvas.lineHeight(metaScale)) / 2f + 0.5f,
            pillX - (cr.x + 14),
            0xFF676F80.toInt(),
            metaScale,
        )

        val rowsTop = metaBandY + pillH + (if (layout.compact) 5 else 8)
        UiDrawPrimitives.drawHorizontalDivider(canvas, cr.x + 8, rowsTop - 2, cr.w - 16, 0xFF1D2029.toInt())

        // Scissor-clipped feature health rows
        val footerH = if (layout.compact) 18 else 22
        val rowsAreaH = (cr.bottom - footerH - rowsTop).coerceAtLeast(0)
        if (rowsAreaH > 0) {
            canvas.pushScissor(cr.x + 1, rowsTop, cr.w - 2, rowsAreaH)
            var ry = rowsTop + 2
            for (fh in snap.featureHealth.take(layout.maxFeatureRows)) {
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
                    else -> if (fh.peakExecutionMs >= 0.05) {
                        String.format("%.2fms", fh.avgExecutionMs)
                    } else {
                        String.format("%.1fms", fh.lastExecutionMs)
                    }
                }
                val statusColor = when (fh.state) {
                    LifecycleState.CRASHED_PAUSED -> tokens.semanticCrashRed
                    LifecycleState.SANDBOX_BLOCKED -> tokens.semanticSandboxWarningAmber
                    else -> 0xFF5A6273.toInt()
                }
                val stW = canvas.measureText(statusStr, metaScale)
                val rowTextY = ry + ((rh - 2) - canvas.lineHeight(textScale)) / 2f + 0.5f
                val rowMetaY = ry + ((rh - 2) - canvas.lineHeight(metaScale)) / 2f + 0.5f
                val shortName = fh.key.featureId.substringAfterLast('.')
                UiDrawPrimitives.drawTextTruncated(
                    canvas,
                    shortName,
                    (cr.x + 21).toFloat(),
                    rowTextY,
                    cr.w - 34 - stW,
                    if (fh.state == LifecycleState.CRASHED_PAUSED) 0xFFF2F5FA.toInt() else 0xFFC7CEDB.toInt(),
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
        val hint = if (layout.compact) "Ctrl+R hot-reloads module" else "Ctrl+R reloads without restarting MC"
        val hintW = canvas.measureText(hint, metaScale)
        val hintX = (cr.centerX - hintW / 2).coerceAtLeast(cr.x + 8)
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            hint,
            hintX.toFloat(),
            fDivY + (footerH - canvas.lineHeight(metaScale)) / 2f + 0.5f,
            cr.w - 16,
            0xFF5A6273.toInt(),
            metaScale,
        )

        UiDrawPrimitives.strokeRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 7f, tokens.panelBorder, 1f)

        // 2. Bottom-Left compact Dev Diagnostics terminal (matches SVG 05)
        val tr = layout.terminalRect ?: return
        val termHdrH = if (layout.compact) 22 else 28

        UiDrawPrimitives.drawSoftShadow(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), 7f, offsetY = 5f, spread = 7f, maxAlpha = 0x5E)
        UiDrawPrimitives.fillRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), 7f, 0xF0101217.toInt())
        UiDrawPrimitives.fillTopRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), termHdrH.toFloat(), 7f, 0xFF16181F.toInt())
        UiDrawPrimitives.drawHorizontalDivider(canvas, tr.x + 1, tr.y + termHdrH, tr.w - 2, 0xFF222631.toInt())

        val thTextY = tr.y + (termHdrH - canvas.lineHeight(textScale)) / 2f + 0.5f
        val thMetaY = tr.y + (termHdrH - canvas.lineHeight(metaScale)) / 2f + 0.5f
        val diagTitle = "Strata Dev (${snap.diagnostics.size})"
        canvas.drawText(diagTitle, (tr.x + 11).toFloat(), thTextY, 0xFFEDF0F5.toInt(), textScale)
        val titleW = canvas.measureText(diagTitle, textScale)
        if (tr.w > titleW + 110) {
            canvas.drawText("Stdout", (tr.x + 22 + titleW).toFloat(), thMetaY, 0xFF676F80.toInt(), metaScale)
        }
        val clearText = "Clear · ×"
        val clearW = canvas.measureText(clearText, metaScale)
        canvas.drawText(clearText, (tr.right - 10 - clearW).toFloat(), thMetaY, 0xFF676F80.toInt(), metaScale)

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
}
