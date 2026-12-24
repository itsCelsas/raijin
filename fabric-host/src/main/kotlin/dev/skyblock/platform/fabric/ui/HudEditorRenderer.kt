package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.UiThemeTokens
import kotlin.math.roundToInt

/**
 * Pure-Kotlin SVG-faithful renderer for `03-hud-editor-overlay.svg`.
 */
class HudEditorRenderer(
    private val runtime: PlatformRuntime,
    private val controller: HudEditorController,
) {
    fun render(
        canvas: UiCanvas,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val tokens = runtime.currentTokens()
        val density = UiDensityProfile.forViewport(viewportWidth, viewportHeight)

        // 1. Magnetic dashed snap guide lines while dragging (matches SVG 03)
        for (line in controller.activeSnapLines) {
            val color = if (line.accent) {
                UiDrawPrimitives.multiplyAlpha(tokens.hudSelectionOutline, 0.55)
            } else {
                0x28FFFFFF
            }
            if (line.vertical) {
                UiDrawPrimitives.drawDashedLine(canvas, line.position, 0, line.position, viewportHeight, color, 3, 4)
            } else {
                UiDrawPrimitives.drawDashedLine(canvas, 0, line.position, viewportWidth, line.position, color, 3, 4)
            }
        }

        // 2. Selection outlines, hover states, and 4 draggable corner handles
        val hoveredWidget = if (controller.contextMenu == null) {
            controller.hitTest(mouseX.toDouble(), mouseY.toDouble(), viewportWidth, viewportHeight)
        } else {
            null
        }
        val hoveredHandle = if (controller.contextMenu == null) {
            controller.hitTestResizeHandle(mouseX.toDouble(), mouseY.toDouble(), viewportWidth, viewportHeight)
        } else {
            null
        }

        for (reg in controller.widgets()) {
            val anchor = controller.anchorFor(reg, viewportWidth, viewportHeight)
            if (!anchor.visible) continue
            val rect = controller.widgetRect(reg, viewportWidth, viewportHeight)
            val selected = controller.selectedAnchorKey == anchor.anchorKey
            val hovered = hoveredWidget?.widget?.anchorKey == anchor.anchorKey

            if (selected) {
                UiDrawPrimitives.strokeRoundedRect(
                    canvas,
                    rect.x.toFloat(),
                    rect.y.toFloat(),
                    rect.w.toFloat(),
                    rect.h.toFloat(),
                    5f,
                    tokens.hudSelectionOutline,
                    1.5f,
                )
                val corners = listOf(
                    ResizeCorner.TOP_LEFT to (rect.x to rect.y),
                    ResizeCorner.TOP_RIGHT to (rect.right to rect.y),
                    ResizeCorner.BOTTOM_LEFT to (rect.x to rect.bottom),
                    ResizeCorner.BOTTOM_RIGHT to (rect.right to rect.bottom),
                )
                for ((corner, pt) in corners) {
                    val active = controller.resizingCorner == corner || hoveredHandle?.second == corner
                    drawCornerHandle(canvas, pt.first, pt.second, tokens.hudSelectionOutline, active)
                }
            } else {
                val borderCol = if (hovered) 0xCC7D8596.toInt() else 0xAA424959.toInt()
                UiDrawPrimitives.drawDashedRoundedRect(canvas, rect.x, rect.y, rect.w, rect.h, borderCol, 3, 3)
            }
        }

        // 3. Right-click Context Menu (and optional Provider picker submenu)
        controller.contextMenu?.let { menu ->
            renderContextMenu(canvas, menu, tokens, density, viewportWidth, viewportHeight, mouseX, mouseY)
        }

        // 4. Minimal slim bottom bar (32px / 28px compact)
        renderBottomBar(canvas, tokens, density, viewportWidth, viewportHeight, mouseX, mouseY)
    }

    private fun drawCornerHandle(canvas: UiCanvas, cx: Int, cy: Int, borderArgb: Int, highlighted: Boolean) {
        val half = if (highlighted) 3.6f else 3.0f
        val size = half * 2f
        val fill = if (highlighted) borderArgb else 0xFFFFFFFF.toInt()
        val stroke = if (highlighted) 0xFFFFFFFF.toInt() else borderArgb
        UiDrawPrimitives.fillRoundedRect(canvas, cx - half, cy - half, size, size, 1.3f, fill)
        UiDrawPrimitives.strokeRoundedRect(canvas, cx - half, cy - half, size, size, 1.3f, stroke, 1f)
    }

    private fun renderContextMenu(
        canvas: UiCanvas,
        menu: HudContextMenuState,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val layout = controller.computeContextMenuLayout(menu, viewportWidth, viewportHeight)
        val r = layout.menuRect
        val anchor = runtime.hudAnchor(menu.anchorKey)
        val scale = anchor?.scale ?: 1.0
        val textScale = density.textScale
        val metaScale = density.metaTextScale

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, offsetY = 6f, spread = 8f, maxAlpha = 0x6A)
        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, 0xF813151A.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, 0xFF282D3A.toInt(), 1f)

        // Header: display name + shared badge
        val sharedW = if (menu.sharedCanonical) canvas.measureText("shared", metaScale) else 0
        if (menu.sharedCanonical) {
            canvas.drawText("shared", (r.right - 12 - sharedW).toFloat(), (r.y + 11).toFloat(), 0xFF676F80.toInt(), metaScale)
        }
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            menu.displayName,
            (r.x + 12).toFloat(),
            (r.y + 10).toFloat(),
            r.w - 28 - sharedW,
            0xFFF2F5FA.toInt(),
            textScale,
        )
        UiDrawPrimitives.drawHorizontalDivider(canvas, r.x + 1, r.y + 28, r.w - 2, 0xFF20242E.toInt())

        // Inline Fill-Bar Scale Slider
        val sr = layout.scaleSliderRect
        val scaleHov = sr.contains(mouseX.toDouble(), mouseY.toDouble())
        val norm = ((scale - 0.5) / 2.5).coerceIn(0.0, 1.0)
        UiDrawPrimitives.fillRoundedRect(canvas, sr.x.toFloat(), sr.y.toFloat(), sr.w.toFloat(), sr.h.toFloat(), 3.5f, if (scaleHov) 0xFF212633.toInt() else 0xFF1A1D26.toInt())
        val fillW = (sr.w * norm).roundToInt().coerceIn(0, sr.w)
        if (fillW > 0) {
            UiDrawPrimitives.fillRoundedRect(canvas, sr.x.toFloat(), sr.y.toFloat(), fillW.toFloat(), sr.h.toFloat(), 3.5f, tokens.sliderFillColor)
            canvas.fillRect(sr.x + (fillW - 2).coerceAtLeast(0), sr.y + 1, 2, (sr.h - 2).coerceAtLeast(1), tokens.accentColor)
        }
        val scText = String.format("%.2fx", scale)
        val scW = canvas.measureText(scText, metaScale)
        val slTextY = sr.y + (sr.h - canvas.lineHeight(textScale)) / 2f + 0.5f
        val slMetaY = sr.y + (sr.h - canvas.lineHeight(metaScale)) / 2f + 0.5f
        canvas.drawText("Scale", (sr.x + 8).toFloat(), slTextY, 0xFFDCE1EA.toInt(), textScale)
        canvas.drawText(scText, (sr.right - 8 - scW).toFloat(), slMetaY, 0xFFF2F5FA.toInt(), metaScale)

        // Provider row (interactive!)
        val pr = layout.providerRowRect
        val provHov = pr.contains(mouseX.toDouble(), mouseY.toDouble()) || menu.providerPickerOpen
        if (provHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 3.5f, 0xFF1D2230.toInt())
        }
        val provName = runtime.getModule(menu.moduleId)?.manifest?.name?.substringBefore(' ') ?: menu.moduleId
        val provLabel = "$provName >"
        val provNameW = canvas.measureText(provLabel, metaScale)
        val prTextY = pr.y + (pr.h - canvas.lineHeight(textScale)) / 2f + 0.5f
        val prMetaY = pr.y + (pr.h - canvas.lineHeight(metaScale)) / 2f + 0.5f
        canvas.drawText("Provider", (r.x + 12).toFloat(), prTextY, 0xFFDCE1EA.toInt(), textScale)
        canvas.drawText(provLabel, (r.right - 12 - provNameW).toFloat(), prMetaY, tokens.accentColor, metaScale)

        // Open Settings row
        val setR = layout.settingsRowRect
        val setHov = setR.contains(mouseX.toDouble(), mouseY.toDouble())
        if (setHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, setR.x.toFloat(), setR.y.toFloat(), setR.w.toFloat(), setR.h.toFloat(), 3.5f, 0xFF1D2230.toInt())
        }
        canvas.drawText("Open Settings", (r.x + 12).toFloat(), setR.y + (setR.h - canvas.lineHeight(textScale)) / 2f + 0.5f, if (setHov) 0xFFF2F5FA.toInt() else 0xFFDCE1EA.toInt(), textScale)

        // Reset Position & Hide row
        val resR = layout.resetRowRect
        val hideR = layout.hideRowRect
        val resHov = resR.contains(mouseX.toDouble(), mouseY.toDouble())
        val hideHov = hideR.contains(mouseX.toDouble(), mouseY.toDouble())
        if (resHov) UiDrawPrimitives.fillRoundedRect(canvas, resR.x.toFloat(), resR.y.toFloat(), resR.w.toFloat(), resR.h.toFloat(), 3.5f, 0xFF1D2230.toInt())
        if (hideHov) UiDrawPrimitives.fillRoundedRect(canvas, hideR.x.toFloat(), hideR.y.toFloat(), hideR.w.toFloat(), hideR.h.toFloat(), 3.5f, 0xFF26181C.toInt())

        val botTextY = resR.y + (resR.h - canvas.lineHeight(textScale)) / 2f + 0.5f
        canvas.drawText("Reset Position", (r.x + 12).toFloat(), botTextY, if (resHov) 0xFFDCE1EA.toInt() else 0xFF828A9C.toInt(), textScale)
        val hideW = canvas.measureText("Hide", textScale)
        canvas.drawText("Hide", (r.right - 12 - hideW).toFloat(), botTextY, if (hideHov) tokens.semanticCrashRed else 0xFF676F80.toInt(), textScale)

        // Provider Picker Submenu (when opened from Provider row)
        layout.providerSubmenuRect?.let { sub ->
            val choices = controller.providerOptionsForContextMenu(menu)
            UiDrawPrimitives.drawSoftShadow(canvas, sub.x.toFloat(), sub.y.toFloat(), sub.w.toFloat(), sub.h.toFloat(), 6f, offsetY = 5f, spread = 7f, maxAlpha = 0x6A)
            UiDrawPrimitives.fillRoundedRect(canvas, sub.x.toFloat(), sub.y.toFloat(), sub.w.toFloat(), sub.h.toFloat(), 6f, 0xF8161922.toInt())
            UiDrawPrimitives.strokeRoundedRect(canvas, sub.x.toFloat(), sub.y.toFloat(), sub.w.toFloat(), sub.h.toFloat(), 6f, 0xFF3A4358.toInt(), 1f)

            var sy = sub.y + 6
            for (choice in choices) {
                val cRect = UiRect(sub.x + 5, sy, sub.w - 10, 22)
                val cHov = cRect.contains(mouseX.toDouble(), mouseY.toDouble())
                when {
                    choice.active -> UiDrawPrimitives.fillRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 4f, 0xFF21293A.toInt())
                    cHov -> UiDrawPrimitives.fillRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 4f, 0xFF1C2230.toInt())
                }
                UiDrawPrimitives.fillCircle(canvas, cRect.x + 8f, cRect.centerY.toFloat(), 2.3f, tokens.semanticVerifiedGreen)
                val rightLbl = if (choice.active) "active" else choice.version
                val rw = canvas.measureText(rightLbl, metaScale)
                val cyText = cRect.y + (cRect.h - canvas.lineHeight(metaScale)) / 2f + 0.5f
                UiDrawPrimitives.drawTextTruncated(
                    canvas,
                    choice.displayName,
                    (cRect.x + 16).toFloat(),
                    cyText,
                    cRect.w - rw - 24,
                    if (choice.active) 0xFFF2F5FA.toInt() else 0xFFC7CEDB.toInt(),
                    metaScale,
                )
                canvas.drawText(rightLbl, (cRect.right - 6 - rw).toFloat(), cyText, if (choice.active) tokens.accentColor else 0xFF676F80.toInt(), metaScale)
                sy += 24
            }
        }
    }

    private fun renderBottomBar(
        canvas: UiCanvas,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val bar = controller.computeBottomBarLayout(viewportWidth, viewportHeight)
        val r = bar.barRect
        val scale = density.textScale
        val textY = r.y + (r.h - canvas.lineHeight(scale)) / 2f + 0.5f

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, offsetY = 5f, spread = 6f, maxAlpha = 0x5A)
        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, tokens.panelBackground)
        UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, tokens.panelBorder, 1f)

        // Snap toggle
        val snapHov = bar.snapRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (snapHov) UiDrawPrimitives.fillRoundedRect(canvas, (bar.snapRect.x + 2).toFloat(), (bar.snapRect.y + 2).toFloat(), (bar.snapRect.w - 4).toFloat(), (bar.snapRect.h - 4).toFloat(), 4f, 0x18FFFFFF)
        val snapW = canvas.measureText("Snap", scale)
        canvas.drawText("Snap", (bar.snapRect.centerX - snapW / 2).toFloat(), textY, if (controller.snapEnabled) tokens.accentColor else 0xFF676F80.toInt(), scale)

        val divY = r.y + 6
        val divH = r.h - 12
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.snapRect.right, divY, divH, 0xFF222530.toInt())

        // Hidden count
        val hidHov = bar.hiddenRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (hidHov) UiDrawPrimitives.fillRoundedRect(canvas, (bar.hiddenRect.x + 2).toFloat(), (bar.hiddenRect.y + 2).toFloat(), (bar.hiddenRect.w - 4).toFloat(), (bar.hiddenRect.h - 4).toFloat(), 4f, 0x18FFFFFF)
        val hidLabel = "Hidden (${controller.hiddenCount()})"
        val hidW = canvas.measureText(hidLabel, scale)
        canvas.drawText(hidLabel, (bar.hiddenRect.centerX - hidW / 2).toFloat(), textY, if (hidHov) 0xFFEDF0F5.toInt() else 0xFF828A9C.toInt(), scale)
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.hiddenRect.right, divY, divH, 0xFF222530.toInt())

        // Profile switcher
        val profHov = bar.profileRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (profHov) UiDrawPrimitives.fillRoundedRect(canvas, (bar.profileRect.x + 2).toFloat(), (bar.profileRect.y + 2).toFloat(), (bar.profileRect.w - 4).toFloat(), (bar.profileRect.h - 4).toFloat(), 4f, 0x18FFFFFF)
        val profName = runtime.activeProfileName
        val pW = canvas.measureText(profName, scale)
        canvas.drawText(profName, (bar.profileRect.centerX - pW / 2).toFloat(), textY, if (profHov) 0xFFF2F5FA.toInt() else 0xFFC7CEDB.toInt(), scale)

        // Optional hint text
        bar.hintRect?.let { hr ->
            UiDrawPrimitives.drawVerticalDivider(canvas, bar.profileRect.right, divY, divH, 0xFF222530.toInt())
            val hint = "Strata HUD · R-Click"
            UiDrawPrimitives.drawTextTruncated(canvas, hint, (hr.x + 6).toFloat(), textY, hr.w - 8, 0xFF676F80.toInt(), scale)
        }

        // Done button (accent pill)
        val dr = bar.doneRect
        val doneHov = dr.contains(mouseX.toDouble(), mouseY.toDouble())
        val doneBg = if (doneHov) UiDrawPrimitives.blendOver(tokens.accentColor, 0xFFFFFF, 0.14) else tokens.accentColor
        UiDrawPrimitives.fillRoundedRect(canvas, dr.x.toFloat(), dr.y.toFloat(), dr.w.toFloat(), dr.h.toFloat(), 4.5f, doneBg)
        val doneW = canvas.measureText("Done", scale)
        canvas.drawText("Done", (dr.centerX - doneW / 2).toFloat(), textY, 0xFFFFFFFF.toInt(), scale)
    }
}
