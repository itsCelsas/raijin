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

        // 0. Optional subtle alignment grid overlay
        if (controller.showGrid) {
            val step = if (density.compact) 24 else 32
            var gx = step
            while (gx < viewportWidth) {
                canvas.fillRect(gx, 0, 1, viewportHeight, 0x12FFFFFF)
                gx += step
            }
            var gy = step
            while (gy < viewportHeight) {
                canvas.fillRect(0, gy, viewportWidth, 1, 0x12FFFFFF)
                gy += step
            }
        }

        // 1. Lunar-style high-contrast magnetic snap guides (magenta for center/alignment, cyan for margins)
        for (line in controller.activeSnapLines) {
            val color = if (line.accent) {
                0xE8F43F8E.toInt()
            } else {
                0xE822D3EE.toInt()
            }
            if (line.vertical) {
                UiDrawPrimitives.drawDashedLine(canvas, line.position, 0, line.position, viewportHeight, color, 4, 3)
                line.label?.let { lbl ->
                    val tw = canvas.measureText(lbl, density.metaTextScale) + 10
                    val bx = (line.position + 5).coerceIn(6, (viewportWidth - tw - 6).coerceAtLeast(6))
                    UiDrawPrimitives.fillRoundedRect(canvas, bx.toFloat(), 8f, tw.toFloat(), 15f, 4f, 0xF2121622.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, bx.toFloat(), 8f, tw.toFloat(), 15f, 4f, color, 1f)
                    canvas.drawText(lbl, (bx + 5).toFloat(), 11f, color, density.metaTextScale)
                }
            } else {
                UiDrawPrimitives.drawDashedLine(canvas, 0, line.position, viewportWidth, line.position, color, 4, 3)
                line.label?.let { lbl ->
                    val tw = canvas.measureText(lbl, density.metaTextScale) + 10
                    val by = (line.position + 5).coerceIn(6, (viewportHeight - 48).coerceAtLeast(6))
                    UiDrawPrimitives.fillRoundedRect(canvas, 8f, by.toFloat(), tw.toFloat(), 15f, 4f, 0xF2121622.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, 8f, by.toFloat(), tw.toFloat(), 15f, 4f, color, 1f)
                    canvas.drawText(lbl, 13f, (by + 3).toFloat(), color, density.metaTextScale)
                }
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

                // Floating live coordinate & scale readout pill for selected widget (zero String.format!)
                val scHundredths = (anchor.scale * 100.0).roundToInt()
                val scStr = "${scHundredths / 100}.${(scHundredths % 100).toString().padStart(2, '0')}x"
                val pillText = "${reg.widget.displayName} · X:${rect.x} Y:${rect.y} · $scStr"
                val pillW = (canvas.measureText(pillText, density.metaTextScale) + 12).coerceAtMost(viewportWidth - 16)
                val pillH = 15
                val px = rect.x.coerceIn(6, (viewportWidth - pillW - 6).coerceAtLeast(6))
                val py = if (rect.y >= pillH + 8) rect.y - pillH - 5 else (rect.bottom + 5).coerceAtMost(viewportHeight - 48)
                UiDrawPrimitives.fillRoundedRect(canvas, px.toFloat(), py.toFloat(), pillW.toFloat(), pillH.toFloat(), 3.5f, 0xEC10141E.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, px.toFloat(), py.toFloat(), pillW.toFloat(), pillH.toFloat(), 3.5f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.72), 1f)
                val pty = py + (pillH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                UiDrawPrimitives.drawTextTruncated(canvas, pillText, (px + 6).toFloat(), pty, pillW - 12, 0xFFF4F7FC.toInt(), density.metaTextScale)
            } else {
                val borderCol = if (hovered) 0xCC7D8596.toInt() else 0xAA424959.toInt()
                UiDrawPrimitives.drawDashedRoundedRect(canvas, rect.x - 1, rect.y - 1, rect.w + 2, rect.h + 2, borderCol, 3, 3)
            }
        }

        // 2b. Optional Hidden Widgets Popover Drawer
        renderHiddenDrawer(canvas, tokens, density, viewportWidth, viewportHeight, mouseX, mouseY)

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

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, offsetY = 2f, spread = 2f, maxAlpha = 0x48)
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
            canvas.fillRect(sr.x + 1, sr.y + sr.h - 2, (fillW - 1).coerceAtLeast(1), 2, tokens.accentColor)
        }
        val hundredths = (scale * 100.0).roundToInt()
        val scText = "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}x"
        val scW = canvas.measureText(scText, metaScale)
        val slTextY = sr.y + (sr.h - canvas.lineHeight(textScale)) / 2f + 0.5f
        val slMetaY = sr.y + (sr.h - canvas.lineHeight(metaScale)) / 2f + 0.5f
        canvas.drawText("Scale", (sr.x + 8).toFloat(), slTextY, 0xFFDCE1EA.toInt(), textScale)
        canvas.drawText(scText, (sr.right - 8 - scW).toFloat(), slMetaY, 0xFFF2F5FA.toInt(), metaScale)

        // Provider row (ONLY rendered when >1 provider exists!)
        layout.providerRowRect?.let { pr ->
            val provHov = pr.contains(mouseX.toDouble(), mouseY.toDouble()) || menu.providerPickerOpen
            if (provHov) {
                UiDrawPrimitives.fillRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 4f, 0xFF1D2230.toInt())
            }
            val provName = runtime.getModule(menu.moduleId)?.manifest?.name?.substringBefore(' ') ?: menu.moduleId
            val provLabel = "$provName >"
            val provNameW = canvas.measureText(provLabel, metaScale)
            val prTextY = pr.y + (pr.h - canvas.lineHeight(textScale)) / 2f + 0.5f
            val prMetaY = pr.y + (pr.h - canvas.lineHeight(metaScale)) / 2f + 0.5f
            canvas.drawText("Provider", (r.x + 12).toFloat(), prTextY, 0xFFDCE1EA.toInt(), textScale)
            canvas.drawText(provLabel, (r.right - 12 - provNameW).toFloat(), prMetaY, tokens.accentColor, metaScale)
        }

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
            UiDrawPrimitives.drawSoftShadow(canvas, sub.x.toFloat(), sub.y.toFloat(), sub.w.toFloat(), sub.h.toFloat(), 6f, offsetY = 2f, spread = 2f, maxAlpha = 0x48)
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

    private fun renderHiddenDrawer(
        canvas: UiCanvas,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val dr = controller.computeHiddenDrawerRect(viewportWidth, viewportHeight) ?: return
        val hidden = controller.hiddenWidgets()
        val metaScale = density.metaTextScale

        UiDrawPrimitives.drawSoftShadow(canvas, dr.x.toFloat(), dr.y.toFloat(), dr.w.toFloat(), dr.h.toFloat(), 6f, offsetY = 2f, spread = 2f, maxAlpha = 0x48)
        UiDrawPrimitives.fillRoundedRect(canvas, dr.x.toFloat(), dr.y.toFloat(), dr.w.toFloat(), dr.h.toFloat(), 6f, 0xF8121621.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, dr.x.toFloat(), dr.y.toFloat(), dr.w.toFloat(), dr.h.toFloat(), 6f, tokens.panelBorder, 1f)

        canvas.drawText("Hidden HUDs (${hidden.size})", (dr.x + 10).toFloat(), (dr.y + 7).toFloat(), 0xFFF4F7FC.toInt(), metaScale)
        UiDrawPrimitives.drawHorizontalDivider(canvas, dr.x + 1, dr.y + 22, dr.w - 2, 0xFF222838.toInt())

        val listTop = dr.y + 25
        val footY = dr.bottom - 22
        val listH = (footY - listTop - 2).coerceAtLeast(18)
        val contentH = hidden.size * 20
        controller.hiddenDrawerMaxScroll = (contentH - listH).coerceAtLeast(0)
        controller.hiddenDrawerScrollOffset = controller.hiddenDrawerScrollOffset.coerceIn(0, controller.hiddenDrawerMaxScroll)

        canvas.pushScissor(dr.x + 2, listTop, dr.w - 4, listH)
        var ry = listTop - controller.hiddenDrawerScrollOffset
        if (hidden.isEmpty()) {
            canvas.drawText("All HUD widgets visible", (dr.x + 10).toFloat(), (listTop + 4).toFloat(), 0xFF7B879E.toInt(), metaScale)
        } else {
            val rowW = dr.w - (if (controller.hiddenDrawerMaxScroll > 0) 16 else 10)
            for (reg in hidden) {
                val rowRect = UiRect(dr.x + 5, ry, rowW, 18)
                if (rowRect.bottom >= listTop && rowRect.y <= listTop + listH) {
                    val hov = rowRect.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (hov) UiDrawPrimitives.fillRoundedRect(canvas, rowRect.x.toFloat(), rowRect.y.toFloat(), rowRect.w.toFloat(), rowRect.h.toFloat(), 3f, 0x1AFFFFFF)
                    val showW = canvas.measureText("Show", metaScale)
                    val ty = rowRect.y + (rowRect.h - canvas.lineHeight(metaScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, reg.widget.displayName, (rowRect.x + 5).toFloat(), ty, rowRect.w - showW - 14, 0xFFD5DBE6.toInt(), metaScale)
                    canvas.drawText("Show", (rowRect.right - 5 - showW).toFloat(), ty, tokens.accentColor, metaScale)
                }
                ry += 20
            }
        }
        canvas.popScissor()
        UiDrawPrimitives.drawScrollbar(canvas, dr.right - 5, listTop + 1, listH - 2, controller.hiddenDrawerScrollOffset, controller.hiddenDrawerMaxScroll, contentH, tokens.accentColor)

        UiDrawPrimitives.drawHorizontalDivider(canvas, dr.x + 1, footY, dr.w - 2, 0xFF222838.toInt())
        val allRect = UiRect(dr.x + 6, footY + 3, dr.w - 12, 16)
        val allHov = allRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (allHov && hidden.isNotEmpty()) UiDrawPrimitives.fillRoundedRect(canvas, allRect.x.toFloat(), allRect.y.toFloat(), allRect.w.toFloat(), allRect.h.toFloat(), 3f, 0x1AFFFFFF)
        val allLabel = "Show All"
        val aw = canvas.measureText(allLabel, metaScale)
        canvas.drawText(allLabel, (allRect.centerX - aw / 2).toFloat(), footY + 6f, if (hidden.isNotEmpty()) tokens.accentColor else 0xFF5A6378.toInt(), metaScale)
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
        val scale = 0.84f

        // Non-colliding hint pill anchored cleanly above bottom dock (or below top dock)
        bar.hintRect?.let { hr ->
            UiDrawPrimitives.fillRoundedRect(canvas, hr.x.toFloat(), hr.y.toFloat(), hr.w.toFloat(), hr.h.toFloat(), 5f, 0xD80D111A.toInt())
            UiDrawPrimitives.strokeRoundedRect(canvas, hr.x.toFloat(), hr.y.toFloat(), hr.w.toFloat(), hr.h.toFloat(), 5f, 0xFF232C3F.toInt(), 1f)
            val hint = "Strata HUD · Drag move · Scroll scale · R-Click menu"
            val hw = canvas.measureText(hint, 0.76f)
            UiDrawPrimitives.drawTextTruncated(canvas, hint, hr.x + ((hr.w - hw) / 2f).coerceAtLeast(6f), hr.y + (hr.h - canvas.lineHeight(0.76f)) / 2f, hr.w - 12, 0xFF94A2BC.toInt(), 0.76f)
        }

        // Elevated HUD Editor Toolbar with grouped sections, dividers, and hover tooltips
        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, offsetY = 5f, spread = 10f, maxAlpha = 0x7A)
        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, 0xF8111622.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, 0xFF2B364F.toInt(), 1f)

        val emblemSize = (r.h - 12).coerceIn(14, 18).toFloat()
        UiDrawPrimitives.drawStrataEmblem(canvas, (r.x + 8).toFloat(), r.y + (r.h - emblemSize) / 2f, emblemSize)

        var hoveredDockTooltip: Pair<UiRect, Pair<String, String>>? = null

        fun drawBarBtn(
            rect: UiRect,
            label: String,
            active: Boolean,
            enabled: Boolean = true,
            danger: Boolean = false,
            tipTitle: String? = null,
            tipBody: String? = null,
        ) {
            val hov = enabled && rect.contains(mouseX.toDouble(), mouseY.toDouble())
            if (hov && tipTitle != null && tipBody != null) {
                hoveredDockTooltip = rect to (tipTitle to tipBody)
            }
            val bg = when {
                danger -> 0xFF7A2029.toInt()
                active -> UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24)
                hov -> 0xFF1F2739.toInt()
                else -> 0xFF171D2B.toInt()
            }
            val border = when {
                danger -> 0xFFEF4444.toInt()
                active -> tokens.accentColor
                hov -> 0xFF3A4966.toInt()
                else -> 0xFF242E42.toInt()
            }
            val fg = when {
                danger -> 0xFFFFFFFF.toInt()
                !enabled -> 0xFF515C73.toInt()
                active -> 0xFFF8FAFC.toInt()
                hov -> 0xFFF2F6FD.toInt()
                else -> 0xFFB8C3D8.toInt()
            }
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = rect,
                label = label,
                bgArgb = bg,
                borderArgb = border,
                textArgb = fg,
                radius = 5f,
                scale = scale,
                bold = active || danger,
            )
        }

        val divY = r.y + 7
        val divH = r.h - 14
        drawBarBtn(bar.snapRect, "Snap", active = controller.snapEnabled, tipTitle = "Magnetic Snap", tipBody = "Snap widgets to screen center and neighbor edges.")
        drawBarBtn(bar.gridRect, "Grid", active = controller.showGrid, tipTitle = "Alignment Grid (G)", tipBody = "Toggle visual alignment grid overlay.")
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.gridRect.right + 5, divY, divH, 0xFF263046.toInt())

        drawBarBtn(bar.hiddenRect, "Hidden (${controller.hiddenCount()})", active = controller.hiddenDrawerOpen, tipTitle = "Hidden Widgets", tipBody = "Show or restore hidden HUD widgets.")
        drawBarBtn(bar.profileRect, "Profile: ${runtime.activeProfileName}", active = false, tipTitle = "Profile: ${runtime.activeProfileName}", tipBody = "Click to cycle active Strata profile.")
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.profileRect.right + 5, divY, divH, 0xFF263046.toInt())

        bar.undoRect?.let { drawBarBtn(it, "Undo", active = false, enabled = controller.canUndo, tipTitle = "Undo (Ctrl+Z)", tipBody = "Revert last HUD move, scale, or reset.") }
        val resetArmed = controller.isResetConfirmArmed()
        bar.resetAllRect?.let {
            drawBarBtn(
                it,
                if (resetArmed) "Confirm?" else "Reset",
                active = false,
                danger = resetArmed,
                tipTitle = "Reset All HUDs",
                tipBody = if (resetArmed) "Click again to reset all widget positions." else "Reset all HUD widgets to default anchors.",
            )
        }
        bar.flipRect?.let {
            drawBarBtn(
                it,
                if (bar.atTop) "Bot" else "Top",
                active = bar.atTop,
                tipTitle = if (bar.atTop) "Dock at Bottom" else "Dock at Top",
                tipBody = "Move the HUD editor toolbar to the ${if (bar.atTop) "bottom" else "top"} of the screen.",
            )
        }
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.doneRect.x - 5, divY, divH, 0xFF263046.toInt())

        val dr = bar.doneRect
        val doneHov = dr.contains(mouseX.toDouble(), mouseY.toDouble())
        val doneBg = if (doneHov) UiDrawPrimitives.blendOver(tokens.accentColor, 0xFFFFFF, 0.14) else tokens.accentColor
        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = dr,
            label = "Done",
            bgArgb = doneBg,
            borderArgb = 0,
            textArgb = 0xFFFFFFFF.toInt(),
            radius = 5.5f,
            scale = scale,
            bold = true,
            drawBorder = false,
        )

        hoveredDockTooltip?.let { (btnRect, pair) ->
            UiDrawPrimitives.drawTooltip(
                canvas = canvas,
                title = pair.first,
                subtitle = null,
                bodyLines = listOf(pair.second),
                hint = null,
                mouseX = mouseX,
                mouseY = mouseY,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                accentArgb = tokens.accentColor,
                avoidRect = r,
            )
        }
    }
}
