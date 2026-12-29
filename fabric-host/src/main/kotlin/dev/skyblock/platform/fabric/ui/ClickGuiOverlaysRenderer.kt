package dev.skyblock.platform.fabric.ui

import dev.raijin.api.GeneralUiTintConfig
import dev.skyblock.platform.fabric.hub.AdapterStatus
import dev.skyblock.platform.fabric.hub.AutoArrangeDragMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean, flat matte popovers and modals for Raijin's ClickGUI.
 */
internal object ClickGuiOverlaysRenderer {

    fun renderAllOverlays(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val controller = ctx.controller
        if (controller.themeModalOpen) renderSettingsModal(ctx, canvas)
        if (controller.keybindsModalOpen) renderKeybindsModal(ctx, canvas)
        controller.hudPickerPopover?.let { renderHudPickerPopover(ctx, canvas, it) }
        controller.selectorPopover?.let { renderSelectorPopover(ctx, canvas, it) }
        controller.colorCodePopover?.let { renderColorCodePopover(ctx, canvas, it) }
        controller.soundPopover?.let { renderSoundPopover(ctx, canvas, it) }
        controller.colorPickerPopover?.let { renderColorPicker(ctx, canvas, it) }
        controller.keybindCaptureModal()?.let { KeybindCaptureDialog.render(ctx, canvas, it) }
        if (controller.commandPaletteOpen) renderCommandPalette(ctx, canvas)
        renderToasts(ctx, canvas)
    }

    private fun drawFlatPopup(canvas: UiCanvas, r: UiRect, pal: RaijinPalette, radius: Float = 4f) {
        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), radius, offsetY = 4f, spread = 8f, maxAlpha = 0x6A)
        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), radius, pal.popoverBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), radius, pal.borderStrong, 1f)
    }

    private fun drawSimpleCheckbox(canvas: UiCanvas, x: Int, y: Int, checked: Boolean, pal: RaijinPalette) {
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), 10f, 10f, 2.5f, if (checked) pal.accent else pal.inputBg)
        if (checked) {
            UiDrawPrimitives.drawCheckmark(canvas, x.toFloat(), y.toFloat(), 10f, ColorMath.accessibleInkOn(pal.accent))
        } else {
            UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), 10f, 10f, 2.5f, pal.borderStrong)
        }
    }

    // =========================================================================
    // SELECTOR POPOVER
    // =========================================================================

    internal data class VerticalPopoverBounds(
        val rect: UiRect,
        val listHeight: Int,
        val maxScroll: Int,
    )

    internal fun computeDropdownPopoverBounds(
        anchorX: Int,
        anchorTopY: Int,
        anchorBottomY: Int,
        preferredWidth: Int,
        minWidth: Int,
        totalListHeight: Int,
        rowHeight: Int,
        chromeHeight: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        dockTopY: Int,
        margin: Int = 8,
        dockGap: Int = 6,
    ): VerticalPopoverBounds {
        val minRequiredH = chromeHeight + rowHeight
        val w = preferredWidth.coerceIn(minWidth, (viewportWidth - margin * 2).coerceAtLeast(minWidth))
        val x = anchorX.coerceIn(margin, (viewportWidth - w - margin).coerceAtLeast(margin))

        val topLimit = margin
        val screenBottom = (viewportHeight - margin).coerceAtLeast(topLimit + minRequiredH)
        val dockBottom = dockTopY - dockGap
        val bottomLimit = if (dockBottom >= topLimit + minRequiredH) {
            min(screenBottom, dockBottom)
        } else {
            screenBottom
        }

        val maxAvailableH = (bottomLimit - topLimit).coerceAtLeast(minRequiredH)
        val maxListH = (maxAvailableH - chromeHeight).coerceAtLeast(rowHeight)
        val listH = min(totalListHeight, maxListH).coerceAtLeast(rowHeight)
        val h = listH + chromeHeight
        val maxScroll = (totalListHeight - listH).coerceAtLeast(0)

        val maxY = (bottomLimit - h).coerceAtLeast(topLimit)
        val fitsBelow = anchorBottomY >= topLimit && anchorBottomY + h <= bottomLimit
        val fitsAbove = anchorTopY - h >= topLimit && anchorTopY <= bottomLimit
        val y = when {
            fitsBelow -> anchorBottomY
            fitsAbove -> anchorTopY - h
            else -> {
                val spaceBelow = bottomLimit - anchorBottomY
                val spaceAbove = anchorTopY - topLimit
                val preferredY = if (spaceAbove > spaceBelow) anchorTopY - h else anchorBottomY
                preferredY.coerceIn(topLimit, maxY)
            }
        }
        return VerticalPopoverBounds(
            rect = UiRect(x, y, w, h),
            listHeight = listH,
            maxScroll = maxScroll,
        )
    }

    private fun renderSelectorPopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, pop: SelectorPopoverState) {
        val pal = ctx.palette
        val rowH = 19
        val totalH = pop.setting.options.size * rowH
        val bounds = computeDropdownPopoverBounds(
            anchorX = pop.anchorX,
            anchorTopY = pop.anchorTopY,
            anchorBottomY = pop.anchorY,
            preferredWidth = pop.width,
            minWidth = 96,
            totalListHeight = totalH,
            rowHeight = rowH,
            chromeHeight = 6,
            viewportWidth = ctx.viewportWidth,
            viewportHeight = ctx.viewportHeight,
            dockTopY = ctx.dockRect.y,
        )
        val r = bounds.rect
        val listH = bounds.listHeight

        drawFlatPopup(canvas, r, pal)
        ctx.addClick(r, UiClickLayer.DROPDOWN_POPOVER, onLeft = {})

        val curIdx = pop.setting.getIndex()
        pop.maxScroll = bounds.maxScroll
        pop.scrollOffset = pop.scrollOffset.coerceIn(0, pop.maxScroll)
        ctx.addScroll(r, UiClickLayer.DROPDOWN_POPOVER) { d ->
            pop.scrollOffset = (pop.scrollOffset + (-d * 18).roundToInt()).coerceIn(0, pop.maxScroll)
            true
        }

        val showScrollbar = pop.maxScroll > 0
        val itemW = if (showScrollbar) r.w - 10 else r.w - 6
        val listTop = r.y + 3
        val listBottom = listTop + listH
        canvas.pushScissor(r.x + 2, listTop, r.w - 4, listH)
        try {
            var ry = listTop - pop.scrollOffset
            for ((idx, opt) in pop.setting.options.withIndex()) {
                val or = UiRect(r.x + 3, ry, itemW, rowH - 1)
                if (or.bottom > listTop && or.y < listBottom) {
                    val hitTop = or.y.coerceAtLeast(listTop)
                    val hitBot = or.bottom.coerceAtMost(listBottom)
                    val hit = UiRect(or.x, hitTop, or.w, (hitBot - hitTop).coerceAtLeast(0))
                    val sel = idx == curIdx
                    val hov = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.DROPDOWN_POPOVER)
                    if (sel || hov) {
                        canvas.fillRect(or.x, or.y, or.w, or.h, if (sel) pal.accentSoft else pal.rowHoverBg)
                    }
                    val clip = UiTextUtils.truncate(opt, or.w - 12) { canvas.measureFontText(it, 0.74f, UiFontFamily.REGULAR) }
                    canvas.drawFontText(clip, (or.x + 6).toFloat(), or.y + (or.h - canvas.lineHeight(0.74f)) / 2f, if (sel) pal.textPrimary else pal.textSecondary, 0.74f, shadow = false, family = if (sel) UiFontFamily.MEDIUM else UiFontFamily.REGULAR)
                    if (hit.h > 0) {
                        ctx.addClick(hit, UiClickLayer.DROPDOWN_POPOVER, onLeft = {
                            pop.setting.setIndex(idx)
                            ctx.controller.selectorPopover = null
                        })
                    }
                }
                ry += rowH
            }
        } finally {
            canvas.popScissor()
        }

        if (showScrollbar) {
            val trackH = (listH - 4).coerceAtLeast(10)
            val thumbH = max(14, ((listH.toFloat() / totalH.coerceAtLeast(1)) * trackH).roundToInt())
            val thumbY = r.y + 5 + ((pop.scrollOffset.toFloat() / pop.maxScroll.coerceAtLeast(1)) * (trackH - thumbH)).roundToInt()
            UiDrawPrimitives.fillRoundedRect(canvas, (r.right - 4).toFloat(), thumbY.toFloat(), 2f, thumbH.toFloat(), 1f, 0x55FFFFFF)
        }
    }

    // =========================================================================
    // MINECRAFT 16-COLOR CODE POPOVER
    // =========================================================================

    private fun renderColorCodePopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, pop: ColorCodePopoverState) {
        val pal = ctx.palette
        val options = pop.setting.options
        val cols = 4
        val rows = (options.size + cols - 1) / cols
        val cellW = 32
        val cellH = 19
        val gap = 3
        val pad = 7
        val w = pad * 2 + cols * cellW + (cols - 1) * gap
        val h = pad * 2 + rows * cellH + (rows - 1) * gap
        val x = pop.anchorX.coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val bottomLimit = min(ctx.viewportHeight - 8, ctx.dockRect.y - 6)
        val y = pop.anchorY.coerceIn(8, (bottomLimit - h).coerceAtLeast(8))
        val r = UiRect(x, y, w, h)

        drawFlatPopup(canvas, r, pal)
        ctx.addClick(r, UiClickLayer.COLOR_CODE_POPOVER, onLeft = {})

        val curChar = pop.setting.getCodeChar()
        for ((idx, opt) in options.withIndex()) {
            val cx = r.x + pad + (idx % cols) * (cellW + gap)
            val cy = r.y + pad + (idx / cols) * (cellH + gap)
            val cr = UiRect(cx, cy, cellW, cellH)
            val sel = opt.codeChar.equals(curChar, ignoreCase = true)
            val hov = ctx.hoveredInLayer(cr, UiClickLayer.COLOR_CODE_POPOVER)
            UiDrawPrimitives.fillRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 3f, if (sel) pal.accentSoft else if (hov) pal.rowHoverBg else pal.inputBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 3f, if (sel) pal.accent else pal.borderSubtle)
            UiDrawPrimitives.fillRoundedRect(canvas, (cr.x + 3).toFloat(), (cr.y + 5).toFloat(), 9f, 9f, 2f, opt.argb)
            UiDrawPrimitives.drawMonoText(canvas, opt.formattedTag, (cr.x + 15).toFloat(), (cr.y + 5f), pal.textPrimary, 0.66f)
            ctx.addClick(cr, UiClickLayer.COLOR_CODE_POPOVER, onLeft = {
                pop.setting.setCodeChar(opt.codeChar)
                ctx.controller.colorCodePopover = null
            })
        }
    }

    // =========================================================================
    // SEARCHABLE SOUND PICKER POPOVER
    // =========================================================================

    private fun renderSoundPopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, pop: SoundPopoverState) {
        val pal = ctx.palette
        val all = pop.setting.availableSounds()
        val q = pop.searchQuery.trim().lowercase()
        val filtered = if (q.isEmpty()) all else all.filter {
            it.displayName.lowercase().contains(q) || it.id.lowercase().contains(q)
        }
        val rowH = 19
        val totalListH = filtered.size * rowH
        val bounds = computeDropdownPopoverBounds(
            anchorX = pop.anchorX,
            anchorTopY = pop.anchorTopY,
            anchorBottomY = pop.anchorY,
            preferredWidth = pop.width,
            minWidth = 148,
            totalListHeight = totalListH,
            rowHeight = rowH,
            chromeHeight = 34,
            viewportWidth = ctx.viewportWidth,
            viewportHeight = ctx.viewportHeight,
            dockTopY = ctx.dockRect.y,
        )
        val r = bounds.rect
        val listH = bounds.listHeight

        drawFlatPopup(canvas, r, pal)
        ctx.addClick(r, UiClickLayer.SOUND_POPOVER, onLeft = {})

        val sBox = UiRect(r.x + 5, r.y + 5, r.w - 10, 19)
        UiDrawPrimitives.fillRoundedRect(canvas, sBox.x.toFloat(), sBox.y.toFloat(), sBox.w.toFloat(), sBox.h.toFloat(), 3f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, sBox.x.toFloat(), sBox.y.toFloat(), sBox.w.toFloat(), sBox.h.toFloat(), 3f, pal.borderStrong)
        ClickGuiLayoutMath.drawEditableText(canvas, sBox, pop.searchQuery, pop.searchCaret.clamp(pop.searchQuery), pop.searchCaret.selectAll, true, "Filter sounds...", pal, 0.72f)

        val listTop = r.y + 28
        val curId = pop.setting.getSoundId()
        pop.maxScroll = bounds.maxScroll
        pop.scrollOffset = pop.scrollOffset.coerceIn(0, pop.maxScroll)
        ctx.addScroll(UiRect(r.x, listTop, r.w, listH), UiClickLayer.SOUND_POPOVER) { d ->
            pop.scrollOffset = (pop.scrollOffset + (-d * 18).roundToInt()).coerceIn(0, pop.maxScroll)
            true
        }

        val showScrollbar = pop.maxScroll > 0
        val itemW = if (showScrollbar) r.w - 12 else r.w - 8
        val listBottom = listTop + listH
        canvas.pushScissor(r.x + 2, listTop, r.w - 4, listH)
        try {
            var ry = listTop - pop.scrollOffset
            for (opt in filtered) {
                val or = UiRect(r.x + 4, ry, itemW, rowH - 1)
                if (or.bottom > listTop && or.y < listBottom) {
                    val hitTop = or.y.coerceAtLeast(listTop)
                    val hitBot = or.bottom.coerceAtMost(listBottom)
                    val hit = UiRect(or.x, hitTop, or.w, (hitBot - hitTop).coerceAtLeast(0))
                    val sel = opt.id == curId
                    val hov = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.SOUND_POPOVER)
                    if (sel || hov) canvas.fillRect(or.x, or.y, or.w, or.h, if (sel) pal.accentSoft else pal.rowHoverBg)
                    val clip = UiTextUtils.truncate(opt.displayName, or.w - 10) { canvas.measureFontText(it, 0.72f, UiFontFamily.REGULAR) }
                    canvas.drawFontText(clip, (or.x + 5).toFloat(), or.y + (or.h - canvas.lineHeight(0.72f)) / 2f, if (sel) pal.textPrimary else pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.REGULAR)
                    if (hit.h > 0) {
                        ctx.addClick(hit, UiClickLayer.SOUND_POPOVER, onLeft = {
                            pop.setting.setSoundId(opt.id)
                            pop.setting.playPreview?.invoke() ?: ctx.onPlaySound(opt.id)
                            ctx.controller.soundPopover = null
                        })
                    }
                }
                ry += rowH
            }
        } finally {
            canvas.popScissor()
        }

        if (showScrollbar) {
            val trackH = (listH - 4).coerceAtLeast(10)
            val thumbH = max(14, ((listH.toFloat() / totalListH.coerceAtLeast(1)) * trackH).roundToInt())
            val thumbY = listTop + 2 + ((pop.scrollOffset.toFloat() / pop.maxScroll.coerceAtLeast(1)) * (trackH - thumbH)).roundToInt()
            UiDrawPrimitives.fillRoundedRect(canvas, (r.right - 4).toFloat(), thumbY.toFloat(), 2f, thumbH.toFloat(), 1f, 0x55FFFFFF)
        }
    }

    // =========================================================================
    // HUD EDITOR PICKER POPOVER
    // =========================================================================

    private fun renderHudPickerPopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, pop: HudPickerPopoverState) {
        val pal = ctx.palette
        val rowH = 22
        val w = 166
        val h = 6 + pop.entries.size * rowH + 4
        val x = (pop.anchorX - w / 2).coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val y = (pop.anchorY - h).coerceIn(8, (ctx.viewportHeight - h - 8).coerceAtLeast(8))
        val r = UiRect(x, y, w, h)

        drawFlatPopup(canvas, r, pal)
        ctx.addClick(r, UiClickLayer.HUD_PICKER_POPOVER, onLeft = {})

        var ry = r.y + 5
        for (entry in pop.entries) {
            val er = UiRect(r.x + 4, ry, r.w - 8, rowH - 2)
            val hov = ctx.hoveredInLayer(er, UiClickLayer.HUD_PICKER_POPOVER)
            val accent = 0xFF000000.toInt() or (entry.accentRgb and 0x00FFFFFF)
            if (hov) canvas.fillRect(er.x, er.y, er.w, er.h, pal.rowHoverBg)
            canvas.fillRect(er.x, er.y + 2, 2, er.h - 4, accent)
            val lblClip = UiTextUtils.truncate(entry.label, er.w - 14) { canvas.measureFontText(it, 0.74f, UiFontFamily.MEDIUM) }
            canvas.drawFontText(lblClip, (er.x + 8).toFloat(), er.y + (er.h - canvas.lineHeight(0.74f)) / 2f, if (hov) pal.textPrimary else pal.textSecondary, 0.74f, shadow = false, family = UiFontFamily.MEDIUM)
            ctx.addClick(er, UiClickLayer.HUD_PICKER_POPOVER, onLeft = {
                ctx.controller.hudPickerPopover = null
                ctx.controller.saveAll()
                entry.onOpen()
            })
            ry += rowH
        }
    }

    // =========================================================================
    // COLOR PICKER POPOVER
    // =========================================================================

    private fun renderColorPicker(ctx: ClickGuiFrameContext, canvas: UiCanvas, picker: ColorPickerPopoverState) {
        val pal = ctx.palette
        val controller = ctx.controller
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x3A060608)
        val layout = picker.computeLayout(ctx.viewportWidth, ctx.viewportHeight, ctx.dockRect.y, controller.configStore.savedColorPresets)
        val pop = layout.popoverRect

        drawFlatPopup(canvas, pop, pal, 5f)
        ctx.addClick(pop, UiClickLayer.COLOR_PICKER, onLeft = {})

        val curArgb = picker.currentArgb()
        val titleClip = UiTextUtils.truncate(picker.label, pop.w - 30) { canvas.measureFontText(it, 0.80f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(titleClip, (pop.x + 10).toFloat(), (pop.y + 8).toFloat(), pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.SEMIBOLD)

        val closeR = UiRect(pop.right - 20, pop.y + 6, 14, 14)
        UiDrawPrimitives.drawCloseIcon(canvas, closeR.centerX.toFloat(), closeR.centerY.toFloat(), 3f, pal.textMuted)
        ctx.addClick(closeR, UiClickLayer.COLOR_PICKER, onLeft = { controller.closeColorPicker() })

        val sv = layout.svBoxRect
        canvas.drawHsvSvSquare(sv.x, sv.y, sv.w, sv.h, picker.hue)
        val rx = (sv.x + (picker.saturation * sv.w)).coerceIn((sv.x + 4).toFloat(), (sv.right - 4).toFloat())
        val ry = (sv.y + ((1f - picker.value) * sv.h)).coerceIn((sv.y + 4).toFloat(), (sv.bottom - 4).toFloat())
        canvas.pushScissor(sv.x, sv.y, sv.w, sv.h)
        try {
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 4.5f, 0xCC0A0A0C.toInt())
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 3.2f, 0xFFFFFFFF.toInt())
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 1.8f, 0xFF000000.toInt() or (curArgb and 0x00FFFFFF))
        } finally {
            canvas.popScissor()
        }
        UiDrawPrimitives.strokeRoundedRect(canvas, sv.x.toFloat(), sv.y.toFloat(), sv.w.toFloat(), sv.h.toFloat(), 2f, pal.borderStrong)
        ctx.addClick(sv, UiClickLayer.COLOR_PICKER, onLeft = {
            controller.beginColorPickerDrag(ColorPickerDragChannel.SV_BOX, sv, ctx.mouseX.toDouble(), ctx.mouseY.toDouble())
        })

        val hueR = layout.hueBarRect
        canvas.drawHsvHueStrip(hueR.x, hueR.y, hueR.w, hueR.h)
        UiDrawPrimitives.strokeRoundedRect(canvas, hueR.x.toFloat(), hueR.y.toFloat(), hueR.w.toFloat(), hueR.h.toFloat(), 2f, pal.borderStrong)
        val hueTx = (hueR.x + (picker.hue / 360f) * hueR.w - 1.5f).coerceIn(hueR.x.toFloat(), (hueR.right - 3).toFloat())
        canvas.fillRect(hueTx.roundToInt(), hueR.y - 1, 3, hueR.h + 2, 0xFFFFFFFF.toInt())
        ctx.addClick(hueR, UiClickLayer.COLOR_PICKER, onLeft = {
            controller.beginColorPickerDrag(ColorPickerDragChannel.HUE_BAR, hueR, ctx.mouseX.toDouble(), ctx.mouseY.toDouble())
        })

        layout.alphaBarRect?.let { alphaR ->
            canvas.drawAlphaChecker(alphaR.x, alphaR.y, alphaR.w, alphaR.h)
            if (!canvas.drawHorizontalAlphaRamp(alphaR.x, alphaR.y, alphaR.w, alphaR.h, curArgb)) {
                canvas.fillRect(alphaR.x, alphaR.y, alphaR.w, alphaR.h, curArgb)
            }
            UiDrawPrimitives.strokeRoundedRect(canvas, alphaR.x.toFloat(), alphaR.y.toFloat(), alphaR.w.toFloat(), alphaR.h.toFloat(), 2f, pal.borderStrong)
            val aTx = (alphaR.x + (picker.alpha / 255f) * alphaR.w - 1.5f).coerceIn(alphaR.x.toFloat(), (alphaR.right - 3).toFloat())
            canvas.fillRect(aTx.roundToInt(), alphaR.y - 1, 3, alphaR.h + 2, 0xFFFFFFFF.toInt())
            ctx.addClick(alphaR, UiClickLayer.COLOR_PICKER, onLeft = {
                controller.beginColorPickerDrag(ColorPickerDragChannel.ALPHA_BAR, alphaR, ctx.mouseX.toDouble(), ctx.mouseY.toDouble())
            })
        }

        val hexR = layout.hexBoxRect
        UiDrawPrimitives.fillRoundedRect(canvas, hexR.x.toFloat(), hexR.y.toFloat(), hexR.w.toFloat(), hexR.h.toFloat(), 3f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, hexR.x.toFloat(), hexR.y.toFloat(), hexR.w.toFloat(), hexR.h.toFloat(), 3f, if (picker.hexFocused) pal.accent else pal.borderSubtle)
        ClickGuiLayoutMath.drawEditableText(canvas, hexR, picker.hexBuffer, picker.hexCaret.clamp(picker.hexBuffer), picker.hexCaret.selectAll, picker.hexFocused, "#RRGGBB", pal, 0.74f, UiFontFamily.MONO, padLeft = 5, padRight = 5)
        ctx.addClick(hexR, UiClickLayer.COLOR_PICKER, onLeft = {
            picker.hexFocused = true
            picker.hexCaret.syncToEnd(picker.hexBuffer)
        })

        val copied = System.currentTimeMillis() < picker.copiedUntilMs
        UiDrawPrimitives.drawActionButton(canvas, layout.copyBtnRect, if (copied) "OK" else "Copy", pal.inputBg, pal.borderSubtle, pal.textSecondary, 3f, 0.70f)
        ctx.addClick(layout.copyBtnRect, UiClickLayer.COLOR_PICKER, onLeft = {
            ctx.onCopyText(ColorMath.formatHex(curArgb, picker.allowAlpha))
            picker.copiedUntilMs = System.currentTimeMillis() + 1200L
        })
        UiDrawPrimitives.drawActionButton(canvas, layout.resetBtnRect, "Reset", pal.inputBg, pal.borderSubtle, pal.textSecondary, 3f, 0.70f)
        ctx.addClick(layout.resetBtnRect, UiClickLayer.COLOR_PICKER, onLeft = { controller.resetColorPickerToDefault() })

        val curRgb = curArgb and 0x00FFFFFF
        for ((swRect, swCol) in layout.swatchRects) {
            val selected = (swCol and 0x00FFFFFF) == curRgb
            val hov = ctx.hoveredInLayer(swRect, UiClickLayer.COLOR_PICKER)
            UiDrawPrimitives.fillRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 2.5f, swCol)
            if (selected || hov) {
                UiDrawPrimitives.strokeRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 2.5f, if (selected) 0xFFFFFFFF.toInt() else pal.borderStrong)
            }
            ctx.addClick(swRect, UiClickLayer.COLOR_PICKER, onLeft = {
                picker.setFromArgb(swCol)
                controller.applyColorPickerArgb(picker.currentArgb())
            })
        }

        // Saved custom color presets (shared across every color picker)
        canvas.drawFontText("Saved", (pop.x + 10).toFloat(), layout.savedPresetsLabelY.toFloat(), pal.textMuted, 0.66f, shadow = false, family = UiFontFamily.MEDIUM)
        if (layout.savedPresetRects.isNotEmpty()) {
            val hint = "R-click remove"
            val hw = canvas.measureFontText(hint, 0.62f, UiFontFamily.REGULAR)
            canvas.drawFontText(hint, (pop.right - 10 - hw).toFloat(), layout.savedPresetsLabelY.toFloat(), pal.textDisabled, 0.62f, shadow = false, family = UiFontFamily.REGULAR)
        }

        val addR = layout.addPresetBtnRect
        val addHov = ctx.hoveredInLayer(addR, UiClickLayer.COLOR_PICKER)
        UiDrawPrimitives.fillRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 2.5f, if (addHov) pal.rowHoverBg else pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 2.5f, if (addHov) pal.accent else pal.borderStrong)
        val plusCx = addR.centerX
        val plusCy = addR.centerY
        val plusCol = if (addHov) pal.textPrimary else pal.textSecondary
        canvas.fillRect(plusCx - 3, plusCy, 6, 1, plusCol)
        canvas.fillRect(plusCx, plusCy - 3, 1, 6, plusCol)
        ctx.addClick(addR, UiClickLayer.COLOR_PICKER, onLeft = { controller.saveCurrentColorPreset() })
        if (addHov) {
            ctx.requestTooltip(
                title = "Save Color Preset",
                subtitle = ColorMath.formatHex(curArgb, picker.allowAlpha),
                bodyLines = listOf("Save current color for all color pickers."),
                hint = null,
                avoidRect = addR,
            )
        }

        for ((sr, sCol) in layout.savedPresetRects) {
            val selected = if (picker.allowAlpha) sCol == curArgb else (sCol and 0x00FFFFFF) == curRgb
            val hov = ctx.hoveredInLayer(sr, UiClickLayer.COLOR_PICKER)
            val displayCol = if (picker.allowAlpha) sCol else (0xFF000000.toInt() or (sCol and 0x00FFFFFF))
            if (((displayCol ushr 24) and 0xFF) < 255) {
                canvas.drawAlphaChecker(sr.x, sr.y, sr.w, sr.h)
            }
            UiDrawPrimitives.fillRoundedRect(canvas, sr.x.toFloat(), sr.y.toFloat(), sr.w.toFloat(), sr.h.toFloat(), 2.5f, displayCol)
            if (selected || hov) {
                UiDrawPrimitives.strokeRoundedRect(canvas, sr.x.toFloat(), sr.y.toFloat(), sr.w.toFloat(), sr.h.toFloat(), 2.5f, if (selected) 0xFFFFFFFF.toInt() else pal.borderStrong)
            }
            ctx.addClick(
                sr,
                UiClickLayer.COLOR_PICKER,
                onLeft = {
                    picker.setFromArgb(displayCol)
                    controller.applyColorPickerArgb(picker.currentArgb())
                },
                onRight = {
                    controller.removeColorPreset(sCol)
                },
            )
        }
    }

    // =========================================================================
    // KEYBINDS MODAL
    // =========================================================================

    private fun renderKeybindsModal(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x70060608)
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.KEYBINDS_MODAL, onLeft = {
            controller.keybindsModalOpen = false
            controller.keybindsSearchFocused = false
        })

        val allEntries = controller.allKeybindEntries()
        val q = controller.keybindsSearchQuery.trim().lowercase()
        val entries = allEntries.filter { e ->
            val modeOk = when (controller.keybindsFilter) {
                KeybindFilterMode.ALL -> true
                KeybindFilterMode.KEYBOARD -> e.keyCode > 0
                KeybindFilterMode.MOUSE -> UiTextUtils.isMouseKeyCode(e.keyCode)
                KeybindFilterMode.CONFLICTS -> e.conflictsWith.isNotEmpty()
            }
            val queryOk = q.isEmpty() ||
                e.featureName.lowercase().contains(q) ||
                e.modName.lowercase().contains(q) ||
                e.bindLabel.lowercase().contains(q) ||
                UiTextUtils.formatKeybindChipLabel(e.keyCode).lowercase().contains(q)
            modeOk && queryOk
        }

        val rowH = 24
        val contentH = if (entries.isEmpty()) 28 else entries.size * (rowH + 2)
        val w = min(400, (ctx.viewportWidth - 24).coerceAtLeast(260))
        val desiredH = (86 + contentH + 10).coerceIn(146, 330)
        val h = min(desiredH, (ctx.viewportHeight - 28).coerceAtLeast(146))
        val x = ((ctx.viewportWidth - w) / 2).coerceAtLeast(12)
        val y = ((ctx.viewportHeight - h) / 2).coerceAtLeast(12)
        val box = UiRect(x, y, w, h)

        drawFlatPopup(canvas, box, pal, 5f)
        ctx.addClick(box, UiClickLayer.KEYBINDS_MODAL, onLeft = {})

        val pad = 12
        val innerX = box.x + pad
        val innerW = box.w - pad * 2
        var curY = box.y + 10

        canvas.drawFontText("Keybinds", innerX.toFloat(), curY.toFloat(), pal.textPrimary, 0.90f, shadow = false, family = UiFontFamily.SEMIBOLD)
        val closeR = UiRect(box.right - pad - 14, curY, 14, 14)
        UiDrawPrimitives.drawCloseIcon(canvas, closeR.centerX.toFloat(), closeR.centerY.toFloat(), 3f, pal.textMuted)
        ctx.addClick(closeR, UiClickLayer.KEYBINDS_MODAL, onLeft = {
            controller.keybindsModalOpen = false
            controller.keybindsSearchFocused = false
        })
        curY += 20

        // Filter row
        var fx = innerX
        for (mode in KeybindFilterMode.entries) {
            val active = controller.keybindsFilter == mode
            val tw = canvas.measureFontText(mode.label, 0.72f, if (active) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR)
            val fr = UiRect(fx, curY, tw + 12, 18)
            val hov = ctx.hoveredInLayer(fr, UiClickLayer.KEYBINDS_MODAL)
            if (active || hov) {
                UiDrawPrimitives.fillRoundedRect(canvas, fr.x.toFloat(), fr.y.toFloat(), fr.w.toFloat(), fr.h.toFloat(), 3f, if (active) pal.rowHoverBg else 0x10FFFFFF)
            }
            canvas.drawFontText(mode.label, fr.x + 6f, fr.y + (fr.h - canvas.lineHeight(0.72f)) / 2f, if (active) pal.textPrimary else pal.textMuted, 0.72f, shadow = false, family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR)
            if (active) canvas.fillRect(fr.x + 4, fr.bottom - 2, fr.w - 8, 2, pal.accent)
            ctx.addClick(fr, UiClickLayer.KEYBINDS_MODAL, onLeft = {
                controller.keybindsFilter = mode
                controller.keybindsScrollOffset = 0
            })
            fx += fr.w + 3
        }
        curY += 23

        val searchR = UiRect(innerX, curY, innerW, 19)
        UiDrawPrimitives.fillRoundedRect(canvas, searchR.x.toFloat(), searchR.y.toFloat(), searchR.w.toFloat(), searchR.h.toFloat(), 3f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, searchR.x.toFloat(), searchR.y.toFloat(), searchR.w.toFloat(), searchR.h.toFloat(), 3f, if (controller.keybindsSearchFocused) pal.accent else pal.borderSubtle)
        ClickGuiLayoutMath.drawEditableText(canvas, searchR, controller.keybindsSearchQuery, controller.keybindsSearchCaret.clamp(controller.keybindsSearchQuery), controller.keybindsSearchCaret.selectAll, controller.keybindsSearchFocused, "Search keybinds...", pal, 0.74f)
        ctx.addClick(searchR, UiClickLayer.KEYBINDS_MODAL, onLeft = {
            controller.keybindsSearchFocused = true
            controller.keybindsSearchCaret.syncToEnd(controller.keybindsSearchQuery)
        }, keepsActiveTextEdit = true)
        curY += 24

        val listTop = curY
        val listBottom = box.bottom - 10
        val listH = (listBottom - listTop).coerceAtLeast(36)
        val totalH = entries.size * (rowH + 2)
        controller.keybindsMaxScroll = (totalH - listH).coerceAtLeast(0)
        controller.keybindsScrollOffset = controller.keybindsScrollOffset.coerceIn(0, controller.keybindsMaxScroll)
        ctx.addScroll(UiRect(innerX, listTop, innerW, listH), UiClickLayer.KEYBINDS_MODAL) { d -> controller.scrollKeybinds(d) }

        canvas.pushScissor(innerX, listTop, innerW, listH)
        try {
            if (entries.isEmpty()) {
                canvas.drawFontText("No keybinds", (innerX + 4).toFloat(), (listTop + 8).toFloat(), pal.textMuted, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
            } else {
                var ry = listTop - controller.keybindsScrollOffset
                for (entry in entries) {
                    val rr = UiRect(innerX, ry, innerW, rowH)
                    if (rr.bottom > listTop && rr.y < listBottom) {
                        val hit = UiRect(rr.x, rr.y.coerceAtLeast(listTop), rr.w, (rr.bottom.coerceAtMost(listBottom) - rr.y.coerceAtLeast(listTop)).coerceAtLeast(0))
                        val hov = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.KEYBINDS_MODAL)
                        val hasConf = entry.conflictsWith.isNotEmpty()
                        val modCol = 0xFF000000.toInt() or (entry.modAccentRgb and 0x00FFFFFF)
                        canvas.fillRect(rr.x, rr.y, rr.w, rr.h, if (hov) pal.rowHoverBg else pal.inputBg)
                        UiDrawPrimitives.fillRoundedRect(canvas, (rr.x + 2).toFloat(), (rr.y + (rr.h - 10) / 2f), 2f, 10f, 1f, modCol)

                        val kbW = 42
                        val kbR = UiRect(rr.right - kbW - 4, rr.y + 3, kbW, 18)
                        UiDrawPrimitives.drawKeybindChip(canvas, kbR, entry.keyCode, pal, hov, capturing = false, conflict = hasConf, textScale = 0.68f, compact = true)

                        val textX = rr.x + 8
                        val textMaxW = (kbR.x - textX - 6).coerceAtLeast(48)
                        val title = UiTextUtils.truncate(entry.featureName, textMaxW) { canvas.measureFontText(it, 0.76f, UiFontFamily.MEDIUM) }
                        canvas.drawFontText(title, textX.toFloat(), (rr.y + 2).toFloat(), pal.textPrimary, 0.76f, shadow = false, family = UiFontFamily.MEDIUM)
                        val subTxt = if (hasConf) "Conflicts with ${entry.conflictsWith.first()}" else "${entry.modName} · ${entry.bindLabel}"
                        val sub = UiTextUtils.truncate(subTxt, textMaxW) { canvas.measureFontText(it, 0.66f, UiFontFamily.REGULAR) }
                        canvas.drawFontText(sub, textX.toFloat(), (rr.y + 13).toFloat(), if (hasConf) 0xFFE06C75.toInt() else pal.textMuted, 0.66f, shadow = false, family = UiFontFamily.REGULAR)

                        if (hit.h > 0) {
                            ctx.addClick(hit, UiClickLayer.KEYBINDS_MODAL, onLeft = { controller.beginAuditKeybindCapture(entry) }, onRight = { entry.resetter() })
                        }
                    }
                    ry += rowH + 2
                }
            }
        } finally {
            canvas.popScissor()
        }
    }

    // =========================================================================
    // COMPACT SETTINGS MODAL (NO AI PRESET SLOP)
    // =========================================================================

    private fun renderSettingsModal(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x70060608)
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.THEME_MODAL, onLeft = {
            controller.themeModalOpen = false
        })

        val reports = controller.adapterReportsProvider()
        val adaptersContentH = if (reports.isNotEmpty()) 26 + reports.size * 14 else 0
        val dragModeRowH = if (controller.autoArrangePanels) 22 else 0
        val totalH = 182 + dragModeRowH + adaptersContentH
        val w = min(306, (ctx.viewportWidth - 24).coerceAtLeast(240))
        val h = min(30 + totalH + 10, (ctx.viewportHeight - 28).coerceAtLeast(180))
        val x = ((ctx.viewportWidth - w) / 2).coerceAtLeast(12)
        val y = ((ctx.viewportHeight - h) / 2).coerceAtLeast(12)
        val box = UiRect(x, y, w, h)

        drawFlatPopup(canvas, box, pal, 5f)
        ctx.addClick(box, UiClickLayer.THEME_MODAL, onLeft = {})

        val pad = 12
        val innerX = box.x + pad
        val innerW = box.w - pad * 2
        canvas.drawFontText("Settings", innerX.toFloat(), (box.y + 10).toFloat(), pal.textPrimary, 0.90f, shadow = false, family = UiFontFamily.SEMIBOLD)
        val closeR = UiRect(box.right - pad - 14, box.y + 10, 14, 14)
        UiDrawPrimitives.drawCloseIcon(canvas, closeR.centerX.toFloat(), closeR.centerY.toFloat(), 3f, pal.textMuted)
        ctx.addClick(closeR, UiClickLayer.THEME_MODAL, onLeft = { controller.themeModalOpen = false })

        val bodyTop = box.y + 30
        val bodyBottom = box.bottom - 10
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(60)
        controller.themeMaxScroll = (totalH - bodyH).coerceAtLeast(0)
        controller.themeScrollOffset = controller.themeScrollOffset.coerceIn(0, controller.themeMaxScroll)
        ctx.addScroll(UiRect(box.x, bodyTop, box.w, bodyH), UiClickLayer.THEME_MODAL) { d -> controller.scrollTheme(d) }

        canvas.pushScissor(box.x + 2, bodyTop, box.w - 4, bodyH)
        try {
            var curY = bodyTop - controller.themeScrollOffset

            // Accent Color (custom color picker only, with shared saved presets inside)
            val cfg = controller.configStore.currentConfig()
            val accentRow = UiRect(innerX, curY, innerW, 20)
            val accentHit = UiRect(accentRow.x, accentRow.y.coerceAtLeast(bodyTop), accentRow.w, (accentRow.bottom.coerceAtMost(bodyBottom) - accentRow.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
            val accentHov = accentHit.h > 0 && ctx.hoveredInLayer(accentHit, UiClickLayer.THEME_MODAL)
            if (accentRow.bottom > bodyTop && accentRow.y < bodyBottom) {
                canvas.drawFontText("Accent Color", innerX.toFloat(), accentRow.y + (accentRow.h - canvas.lineHeight(0.76f)) / 2f, pal.textSecondary, 0.76f, shadow = false, family = UiFontFamily.MEDIUM)
                val accentArgb = 0xFF000000.toInt() or (cfg.accentRgb and 0x00FFFFFF)
                val hexText = ColorMath.formatHex(accentArgb, includeAlpha = false)
                val hexW = canvas.measureFontText(hexText, 0.70f, UiFontFamily.MONO)
                val chipW = hexW + 24
                val chipR = UiRect(innerX + innerW - chipW, accentRow.y + 1, chipW, 18)
                UiDrawPrimitives.fillRoundedRect(canvas, chipR.x.toFloat(), chipR.y.toFloat(), chipR.w.toFloat(), chipR.h.toFloat(), 3f, if (accentHov) pal.rowHoverBg else pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, chipR.x.toFloat(), chipR.y.toFloat(), chipR.w.toFloat(), chipR.h.toFloat(), 3f, if (accentHov) pal.borderStrong else pal.borderSubtle)
                UiDrawPrimitives.fillRoundedRect(canvas, (chipR.x + 4).toFloat(), (chipR.y + 4).toFloat(), 10f, 10f, 2.5f, accentArgb)
                UiDrawPrimitives.drawMonoText(canvas, hexText, (chipR.x + 18).toFloat(), chipR.y + (chipR.h - canvas.lineHeight(0.70f)) / 2f, pal.textPrimary, 0.70f)
                if (accentHit.h > 0) {
                    ctx.addClick(
                        accentHit,
                        UiClickLayer.THEME_MODAL,
                        onLeft = { controller.openThemeAccentPicker(chipR.right + 6, chipR.y, flipLeftX = box.x - 6) },
                        onRight = { controller.selectAccentColor(GeneralUiTintConfig.DEFAULT_ACCENT_RGB) },
                    )
                }
            }
            curY += 28

            // Background Opacity slider
            val opNorm = ((cfg.panelOpacity - 0.50) / 0.50).coerceIn(0.0, 1.0)
            drawSimpleSlider(ctx, canvas, UiRect(innerX, curY, innerW, 22), "Panel Opacity", opNorm, "${(cfg.panelOpacity * 100).roundToInt()}%", bodyTop, bodyBottom) { tx, tw, mx ->
                controller.beginThemeOpacitySliderDrag(tx, tw, mx)
            }
            curY += 28

            // ClickGUI Scale slider + quick Auto toggle chip
            val shownScale = controller.pendingScalePreview ?: if (controller.autoScale) 1.0 else controller.clickGuiScale
            val scaleNorm = ((shownScale - ClickGuiController.SCALE_MIN) / (ClickGuiController.SCALE_MAX - ClickGuiController.SCALE_MIN)).coerceIn(0.0, 1.0)
            val scaleRect = UiRect(innerX, curY, innerW, 24)
            if (scaleRect.bottom > bodyTop && scaleRect.y < bodyBottom) {
                canvas.drawFontText("ClickGUI Scale", scaleRect.x.toFloat(), (scaleRect.y + 1).toFloat(), pal.textSecondary, 0.76f, shadow = false, family = UiFontFamily.MEDIUM)

                val autoW = (canvas.measureFontText("Auto", 0.66f, UiFontFamily.MEDIUM) + 10).coerceAtLeast(30)
                val autoR = UiRect(scaleRect.right - autoW, scaleRect.y, autoW, 13)
                val autoActive = controller.autoScale && controller.pendingScalePreview == null
                val autoHit = UiRect(autoR.x, autoR.y.coerceAtLeast(bodyTop), autoR.w, (autoR.bottom.coerceAtMost(bodyBottom) - autoR.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                val autoHov = autoHit.h > 0 && ctx.hoveredInLayer(autoHit, UiClickLayer.THEME_MODAL)
                UiDrawPrimitives.fillRoundedRect(canvas, autoR.x.toFloat(), autoR.y.toFloat(), autoR.w.toFloat(), autoR.h.toFloat(), 3f, if (autoActive) pal.accentSoft else if (autoHov) pal.rowHoverBg else pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, autoR.x.toFloat(), autoR.y.toFloat(), autoR.w.toFloat(), autoR.h.toFloat(), 3f, if (autoActive) pal.accent else pal.borderSubtle)
                val atw = canvas.measureFontText("Auto", 0.66f, UiFontFamily.MEDIUM)
                canvas.drawFontText("Auto", autoR.x + (autoR.w - atw) / 2f, autoR.y + (autoR.h - canvas.lineHeight(0.66f)) / 2f, if (autoActive) pal.textPrimary else pal.textSecondary, 0.66f, shadow = false, family = UiFontFamily.MEDIUM)

                val valText = String.format("%.2fx", shownScale)
                val vw = canvas.measureFontText(valText, 0.70f, UiFontFamily.MONO)
                UiDrawPrimitives.drawMonoText(canvas, valText, (autoR.x - vw - 6).toFloat(), (scaleRect.y + 2).toFloat(), pal.textPrimary, 0.70f)

                val trackY = scaleRect.y + 17
                val fillW = (scaleRect.w * scaleNorm).roundToInt().coerceIn(0, scaleRect.w)
                canvas.fillRect(scaleRect.x, trackY, scaleRect.w, 3, pal.borderSubtle)
                if (fillW > 0) canvas.fillRect(scaleRect.x, trackY, fillW, 3, pal.accent)
                canvas.fillRect((scaleRect.x + fillW - 1).coerceIn(scaleRect.x, scaleRect.right - 2), trackY - 2, 2, 7, 0xFFECECEF.toInt())

                val sliderHit = UiRect(scaleRect.x, scaleRect.y.coerceAtLeast(bodyTop), scaleRect.w, (scaleRect.bottom.coerceAtMost(bodyBottom) - scaleRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                if (sliderHit.h > 0) {
                    ctx.addClick(
                        sliderHit,
                        UiClickLayer.THEME_MODAL,
                        onLeft = { controller.beginThemeScaleSliderDrag(scaleRect.x, scaleRect.w, ctx.mouseX.toDouble()) },
                        onRight = { controller.setAutoScale() },
                    )
                }
                if (autoHit.h > 0) {
                    ctx.addClick(autoHit, UiClickLayer.THEME_MODAL, onLeft = { controller.setAutoScale() })
                }
            }
            curY += 30

            // Plain checkbox options
            val opts = listOf(
                Triple("Show dev modules", controller.configStore.showDevFeatures) {
                    controller.configStore.showDevFeatures = !controller.configStore.showDevFeatures
                },
                Triple("Instant animations", controller.reducedMotion) {
                    controller.reducedMotion = !controller.reducedMotion
                },
                Triple("Auto arrange panels", controller.autoArrangePanels) {
                    controller.autoArrangePanels = !controller.autoArrangePanels
                },
            )
            for ((lbl, state, toggleFn) in opts) {
                val tr = UiRect(innerX, curY, innerW, 19)
                if (tr.bottom > bodyTop && tr.y < bodyBottom) {
                    canvas.drawFontText(lbl, tr.x.toFloat(), tr.y + (tr.h - canvas.lineHeight(0.76f)) / 2f, pal.textPrimary, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
                    drawSimpleCheckbox(canvas, tr.right - 12, tr.y + 4, state, pal)
                    val hit = UiRect(tr.x, tr.y.coerceAtLeast(bodyTop), tr.w, (tr.bottom.coerceAtMost(bodyBottom) - tr.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    if (hit.h > 0) ctx.addClick(hit, UiClickLayer.THEME_MODAL, onLeft = toggleFn)
                }
                curY += 21
            }

            // Drag behavior option while Auto Arrange is enabled
            if (controller.autoArrangePanels) {
                val dragRow = UiRect(innerX, curY, innerW, 20)
                if (dragRow.bottom > bodyTop && dragRow.y < bodyBottom) {
                    canvas.drawFontText(
                        "Drag in auto mode",
                        (dragRow.x + 6).toFloat(),
                        dragRow.y + (dragRow.h - canvas.lineHeight(0.72f)) / 2f,
                        pal.textSecondary,
                        0.72f,
                        shadow = false,
                        family = UiFontFamily.REGULAR,
                    )
                    val modes = listOf(AutoArrangeDragMode.DISABLE_DRAGGING, AutoArrangeDragMode.TURN_OFF_AUTO_ARRANGE)
                    val widths = modes.map { (canvas.measureFontText(it.label, 0.66f, UiFontFamily.MEDIUM) + 12).coerceAtLeast(42) }
                    val gap = 3
                    var bx = dragRow.right - (widths.sum() + gap * (modes.size - 1))
                    for ((idx, mode) in modes.withIndex()) {
                        val bw = widths[idx]
                        val br = UiRect(bx, dragRow.y + 2, bw, 16)
                        val active = controller.autoArrangeDragMode == mode
                        val bHit = UiRect(br.x, br.y.coerceAtLeast(bodyTop), br.w, (br.bottom.coerceAtMost(bodyBottom) - br.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                        val bHov = bHit.h > 0 && ctx.hoveredInLayer(bHit, UiClickLayer.THEME_MODAL)
                        UiDrawPrimitives.fillRoundedRect(canvas, br.x.toFloat(), br.y.toFloat(), br.w.toFloat(), br.h.toFloat(), 3f, if (active) pal.accentSoft else if (bHov) pal.rowHoverBg else pal.inputBg)
                        UiDrawPrimitives.strokeRoundedRect(canvas, br.x.toFloat(), br.y.toFloat(), br.w.toFloat(), br.h.toFloat(), 3f, if (active) pal.accent else pal.borderSubtle)
                        val tw = canvas.measureFontText(mode.label, 0.66f, UiFontFamily.MEDIUM)
                        canvas.drawFontText(
                            mode.label,
                            br.x + (br.w - tw) / 2f,
                            br.y + (br.h - canvas.lineHeight(0.66f)) / 2f,
                            if (active || bHov) pal.textPrimary else pal.textSecondary,
                            0.66f,
                            shadow = false,
                            family = UiFontFamily.MEDIUM,
                        )
                        if (bHit.h > 0) {
                            ctx.addClick(bHit, UiClickLayer.THEME_MODAL, onLeft = { controller.autoArrangeDragMode = mode })
                        }
                        bx += bw + gap
                    }
                }
                curY += 22
            }

            // Reset Panel Layout button (moved here from dock right pill)
            curY += 4
            val resetR = UiRect(innerX, curY, innerW, 19)
            if (resetR.bottom > bodyTop && resetR.y < bodyBottom) {
                val rHit = UiRect(resetR.x, resetR.y.coerceAtLeast(bodyTop), resetR.w, (resetR.bottom.coerceAtMost(bodyBottom) - resetR.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                val rHov = rHit.h > 0 && ctx.hoveredInLayer(rHit, UiClickLayer.THEME_MODAL)
                UiDrawPrimitives.drawActionButton(
                    canvas,
                    resetR,
                    "Reset Panel Layout",
                    if (rHov) pal.rowHoverBg else pal.inputBg,
                    if (rHov) pal.borderStrong else pal.borderSubtle,
                    if (rHov) pal.textPrimary else pal.textSecondary,
                    3f,
                    0.72f,
                )
                if (rHit.h > 0) ctx.addClick(rHit, UiClickLayer.THEME_MODAL, onLeft = { controller.resetPanelLayout() })
            }
            curY += 23

            if (reports.isNotEmpty()) {
                curY += 6
                canvas.fillRect(innerX, curY, innerW, 1, pal.borderSubtle)
                curY += 6
                canvas.drawFontText("Adapters", innerX.toFloat(), curY.toFloat(), pal.textMuted, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)
                curY += 13
                for (rep in reports) {
                    if (curY + 14 > bodyTop && curY < bodyBottom) {
                        val statusText = when (rep.status) {
                            AdapterStatus.LOADED -> "${rep.displayName} (${rep.featureCount})"
                            AdapterStatus.PARTIAL -> "${rep.displayName} (partial)"
                            AdapterStatus.FAILED -> "${rep.displayName} (failed)"
                            AdapterStatus.NOT_INSTALLED -> "${rep.displayName} (not loaded)"
                        }
                        val col = if (rep.status == AdapterStatus.FAILED) 0xFFE06C75.toInt() else pal.textSecondary
                        canvas.drawFontText(statusText, innerX.toFloat(), curY.toFloat(), col, 0.72f, shadow = false, family = UiFontFamily.REGULAR)
                    }
                    curY += 14
                }
            }
        } finally {
            canvas.popScissor()
        }
    }

    private fun drawSimpleSlider(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        rect: UiRect,
        label: String,
        norm: Double,
        valueText: String,
        bodyTop: Int,
        bodyBottom: Int,
        onDrag: (Int, Int, Double) -> Unit,
    ) {
        if (rect.bottom <= bodyTop || rect.y >= bodyBottom) return
        val pal = ctx.palette
        canvas.drawFontText(label, rect.x.toFloat(), (rect.y + 1).toFloat(), pal.textSecondary, 0.76f, shadow = false, family = UiFontFamily.MEDIUM)
        val vw = canvas.measureFontText(valueText, 0.72f, UiFontFamily.MONO)
        UiDrawPrimitives.drawMonoText(canvas, valueText, (rect.right - vw).toFloat(), (rect.y + 1).toFloat(), pal.textPrimary, 0.72f)
        val trackY = rect.y + 15
        val fillW = (rect.w * norm.coerceIn(0.0, 1.0)).roundToInt().coerceIn(0, rect.w)
        canvas.fillRect(rect.x, trackY, rect.w, 3, pal.borderSubtle)
        if (fillW > 0) canvas.fillRect(rect.x, trackY, fillW, 3, pal.accent)
        canvas.fillRect((rect.x + fillW - 1).coerceIn(rect.x, rect.right - 2), trackY - 2, 2, 7, 0xFFECECEF.toInt())
        val hit = UiRect(rect.x, rect.y.coerceAtLeast(bodyTop), rect.w, (rect.bottom.coerceAtMost(bodyBottom) - rect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
        if (hit.h > 0) ctx.addClick(hit, UiClickLayer.THEME_MODAL, onLeft = { onDrag(rect.x, rect.w, ctx.mouseX.toDouble()) })
    }

    // =========================================================================
    // QUICK JUMP (`Ctrl+K`)
    // =========================================================================

    private fun renderCommandPalette(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x70060608)

        val entries = controller.commandPaletteItems()
        val w = min(380, (ctx.viewportWidth - 24).coerceAtLeast(220))
        val rowH = 26
        val maxVisible = min(entries.size, ((ctx.viewportHeight - 100) / rowH).coerceIn(3, 8))
        val listH = if (entries.isEmpty()) 28 else maxVisible * rowH
        val h = 34 + listH + 4
        val x = ((ctx.viewportWidth - w) / 2).coerceAtLeast(12)
        val y = ((ctx.viewportHeight - h) / 3).coerceAtLeast(14)
        val box = UiRect(x, y, w, h)

        drawFlatPopup(canvas, box, pal, 5f)
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.COMMAND_PALETTE, onLeft = { controller.closeCommandPalette() })
        ctx.addClick(box, UiClickLayer.COMMAND_PALETTE, onLeft = {})

        val inputRect = UiRect(box.x + 8, box.y + 5, box.w - 16, 22)
        ClickGuiLayoutMath.drawEditableText(
            canvas, inputRect, controller.commandPaletteQuery, controller.commandPaletteCaret.clamp(controller.commandPaletteQuery),
            controller.commandPaletteCaret.selectAll, true, "Jump to feature or setting...", pal, 0.84f, UiFontFamily.REGULAR,
        )
        canvas.fillRect(box.x + 1, box.y + 31, box.w - 2, 1, pal.borderSubtle)

        val listY = box.y + 34
        if (entries.isEmpty()) {
            canvas.drawFontText("No matches", (box.x + 10).toFloat(), (listY + 7).toFloat(), pal.textMuted, 0.78f, shadow = false, family = UiFontFamily.REGULAR)
        } else {
            val selIdx = controller.commandPaletteSelectedIdx.coerceIn(0, entries.lastIndex)
            val startIdx = (selIdx - maxVisible + 1).coerceAtLeast(0)
            for (vi in 0 until maxVisible) {
                val ei = startIdx + vi
                val entry = entries.getOrNull(ei) ?: break
                val r = UiRect(box.x + 4, listY + vi * rowH, box.w - 8, rowH - 1)
                val selected = ei == selIdx
                val hov = ctx.hoveredInLayer(r, UiClickLayer.COMMAND_PALETTE)
                if (selected || hov) canvas.fillRect(r.x, r.y, r.w, r.h, pal.rowHoverBg)

                val modCol = entry.modAccentRgb?.let { 0xFF000000.toInt() or (it and 0x00FFFFFF) } ?: pal.accent
                UiDrawPrimitives.fillRoundedRect(canvas, (r.x + 2).toFloat(), (r.y + (r.h - 10) / 2f), 2f, 10f, 1f, if (selected) modCol else UiDrawPrimitives.multiplyAlpha(modCol, 0.55))

                var rightX = r.right - 6
                if (entry.stateBadge == "ON") {
                    val tw = canvas.measureFontText("ON", 0.64f, UiFontFamily.MONO)
                    UiDrawPrimitives.drawMonoText(canvas, "ON", (rightX - tw).toFloat(), (r.y + 8).toFloat(), 0xFF73C991.toInt(), 0.64f)
                    rightX -= tw + 8
                }

                val maxTitleW = (rightX - (r.x + 9)).coerceAtLeast(48)
                val tClip = UiTextUtils.truncate(entry.title, maxTitleW) { canvas.measureFontText(it, 0.78f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(tClip, (r.x + 9).toFloat(), (r.y + 2).toFloat(), pal.textPrimary, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
                val sClip = UiTextUtils.truncate(entry.subtitle, maxTitleW) { canvas.measureFontText(it, 0.66f, UiFontFamily.REGULAR) }
                canvas.drawFontText(sClip, (r.x + 9).toFloat(), (r.y + 13).toFloat(), pal.textMuted, 0.66f, shadow = false, family = UiFontFamily.REGULAR)
                ctx.addClick(r, UiClickLayer.COMMAND_PALETTE, onLeft = { entry.onExecute() })
            }
        }
    }

    // =========================================================================
    // TOASTS
    // =========================================================================

    private fun renderToasts(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val toasts = ctx.controller.activeToasts()
        if (toasts.isEmpty()) return
        val pal = ctx.palette
        var y = ctx.dockRect.y - 6
        for (toast in toasts.asReversed()) {
            val msgW = canvas.measureFontText(toast.message, 0.74f, UiFontFamily.REGULAR)
            val w = (msgW + 18).coerceIn(96, min(260, ctx.viewportWidth - 20))
            val h = 20
            y -= h
            val r = UiRect(((ctx.viewportWidth - w) / 2).coerceAtLeast(10), y, w, h)
            drawFlatPopup(canvas, r, pal, 3.5f)
            val clip = UiTextUtils.truncate(toast.message, r.w - 14) { canvas.measureFontText(it, 0.74f, UiFontFamily.REGULAR) }
            canvas.drawFontText(clip, (r.x + 7).toFloat(), r.y + (h - canvas.lineHeight(0.74f)) / 2f, pal.textPrimary, 0.74f, shadow = false, family = UiFontFamily.REGULAR)
            y -= 4
        }
    }
}
