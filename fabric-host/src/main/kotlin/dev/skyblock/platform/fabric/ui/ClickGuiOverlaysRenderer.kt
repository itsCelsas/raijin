package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.hub.AdapterStatus
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Elevated popovers, modals, Command Palette (`Ctrl+K`), Keybinds Overview, Theme Studio,
 * Keybind Capture Dialog, and Toast Queue for Raijin's Unified Dropdown ClickGUI.
 */
internal object ClickGuiOverlaysRenderer {

    fun renderAllOverlays(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val controller = ctx.controller
        if (controller.themeModalOpen) renderThemeModal(ctx, canvas)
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

    // =========================================================================
    // SELECTOR POPOVER
    // =========================================================================

    private fun renderSelectorPopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, pop: SelectorPopoverState) {
        val pal = ctx.palette
        val rowH = 20
        val maxListH = (ctx.viewportHeight - 36).coerceIn(40, 168)
        val totalH = pop.setting.options.size * rowH
        val listH = min(totalH, maxListH).coerceAtLeast(rowH)
        val w = pop.width.coerceIn(96, (ctx.viewportWidth - 16).coerceAtLeast(96))
        val h = listH + 8
        val x = pop.anchorX.coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val y = pop.anchorY.coerceIn(8, (ctx.viewportHeight - h - 8).coerceAtLeast(8))
        val r = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, pal.popoverBg, pal.accentBorder)
        ctx.addClick(r, UiClickLayer.DROPDOWN_POPOVER, onLeft = {})

        val curIdx = pop.setting.getIndex()
        pop.maxScroll = (totalH - listH).coerceAtLeast(0)
        pop.scrollOffset = pop.scrollOffset.coerceIn(0, pop.maxScroll)
        ctx.addScroll(r, UiClickLayer.DROPDOWN_POPOVER) { d ->
            pop.scrollOffset = (pop.scrollOffset + (-d * 18).roundToInt()).coerceIn(0, pop.maxScroll)
            true
        }

        canvas.pushScissor(r.x + 2, r.y + 4, r.w - 4, listH)
        try {
            var ry = r.y + 4 - pop.scrollOffset
            for ((idx, opt) in pop.setting.options.withIndex()) {
                val or = UiRect(r.x + 4, ry, r.w - 8, rowH - 2)
                if (or.bottom > r.y + 4 && or.y < r.y + 4 + listH) {
                    val sel = idx == curIdx
                    val hov = ctx.hoveredInLayer(or, UiClickLayer.DROPDOWN_POPOVER)
                    if (sel || hov) {
                        UiDrawPrimitives.fillRoundedRect(canvas, or.x.toFloat(), or.y.toFloat(), or.w.toFloat(), or.h.toFloat(), 4f, if (sel) pal.accentSoft else pal.rowHoverBg)
                    }
                    val clip = UiTextUtils.truncate(opt, or.w - 14) { canvas.measureFontText(it, 0.76f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(clip, (or.x + 6).toFloat(), or.y + (or.h - canvas.lineHeight(0.76f)) / 2f, if (sel) pal.accent else pal.textPrimary, 0.76f, shadow = false, family = UiFontFamily.MEDIUM)
                    ctx.addClick(or, UiClickLayer.DROPDOWN_POPOVER, onLeft = {
                        pop.setting.setIndex(idx)
                        ctx.controller.selectorPopover = null
                    })
                }
                ry += rowH
            }
        } finally {
            canvas.popScissor()
        }
    }

    // =========================================================================
    // MINECRAFT 16-COLOR CODE POPOVER (`&0`..`&f`)
    // =========================================================================

    private fun renderColorCodePopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, pop: ColorCodePopoverState) {
        val pal = ctx.palette
        val options = pop.setting.options
        val cols = 4
        val rows = (options.size + cols - 1) / cols
        val cellW = 34
        val cellH = 20
        val gap = 4
        val pad = 8
        val w = pad * 2 + cols * cellW + (cols - 1) * gap
        val h = pad * 2 + 16 + rows * cellH + (rows - 1) * gap
        val x = pop.anchorX.coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val y = pop.anchorY.coerceIn(8, (ctx.viewportHeight - h - 8).coerceAtLeast(8))
        val r = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, pal.popoverBg, pal.accentBorder)
        ctx.addClick(r, UiClickLayer.COLOR_CODE_POPOVER, onLeft = {})
        canvas.drawFontText("COLOR CODE", (r.x + pad).toFloat(), (r.y + 6).toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.SEMIBOLD)

        val curChar = pop.setting.getCodeChar()
        for ((idx, opt) in options.withIndex()) {
            val cx = r.x + pad + (idx % cols) * (cellW + gap)
            val cy = r.y + pad + 16 + (idx / cols) * (cellH + gap)
            val cr = UiRect(cx, cy, cellW, cellH)
            val sel = opt.codeChar.equals(curChar, ignoreCase = true)
            val hov = ctx.hoveredInLayer(cr, UiClickLayer.COLOR_CODE_POPOVER)
            UiDrawPrimitives.fillRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 4f, if (sel) pal.accentSoft else if (hov) pal.rowHoverBg else pal.inputBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 4f, if (sel) pal.accent else pal.borderSubtle)
            UiDrawPrimitives.fillRoundedRect(canvas, (cr.x + 4).toFloat(), (cr.y + 5).toFloat(), 10f, 10f, 2.5f, opt.argb)
            UiDrawPrimitives.drawMonoText(canvas, opt.formattedTag, (cr.x + 17).toFloat(), (cr.y + 5.5f), pal.textPrimary, 0.68f)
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
        val rowH = 20
        val maxListH = (ctx.viewportHeight - 72).coerceIn(60, 176)
        val totalListH = filtered.size * rowH
        val listH = min(totalListH, maxListH).coerceAtLeast(rowH)
        val w = pop.width.coerceIn(148, (ctx.viewportWidth - 16).coerceAtLeast(148))
        val h = 30 + listH + 8
        val x = pop.anchorX.coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val y = pop.anchorY.coerceIn(8, (ctx.viewportHeight - h - 8).coerceAtLeast(8))
        val r = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, pal.popoverBg, pal.accentBorder)
        ctx.addClick(r, UiClickLayer.SOUND_POPOVER, onLeft = {})

        val sBox = UiRect(r.x + 6, r.y + 6, r.w - 12, 20)
        UiDrawPrimitives.fillRoundedRect(canvas, sBox.x.toFloat(), sBox.y.toFloat(), sBox.w.toFloat(), sBox.h.toFloat(), 4.5f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, sBox.x.toFloat(), sBox.y.toFloat(), sBox.w.toFloat(), sBox.h.toFloat(), 4.5f, pal.accent)
        ClickGuiLayoutMath.drawEditableText(canvas, sBox, pop.searchQuery, pop.searchCaret.clamp(pop.searchQuery), pop.searchCaret.selectAll, true, "Filter sounds...", pal, 0.74f)

        val listTop = r.y + 30
        val curId = pop.setting.getSoundId()
        pop.maxScroll = (totalListH - listH).coerceAtLeast(0)
        pop.scrollOffset = pop.scrollOffset.coerceIn(0, pop.maxScroll)
        ctx.addScroll(UiRect(r.x, listTop, r.w, listH), UiClickLayer.SOUND_POPOVER) { d ->
            pop.scrollOffset = (pop.scrollOffset + (-d * 20).roundToInt()).coerceIn(0, pop.maxScroll)
            true
        }

        canvas.pushScissor(r.x + 2, listTop, r.w - 4, listH)
        try {
            var ry = listTop - pop.scrollOffset
            for (opt in filtered) {
                val or = UiRect(r.x + 5, ry, r.w - 10, rowH - 2)
                if (or.bottom > listTop && or.y < listTop + listH) {
                    val sel = opt.id == curId
                    val hov = ctx.hoveredInLayer(or, UiClickLayer.SOUND_POPOVER)
                    if (sel || hov) {
                        UiDrawPrimitives.fillRoundedRect(canvas, or.x.toFloat(), or.y.toFloat(), or.w.toFloat(), or.h.toFloat(), 4f, if (sel) pal.accentSoft else pal.rowHoverBg)
                    }
                    val clip = UiTextUtils.truncate(opt.displayName, or.w - 12) { canvas.measureFontText(it, 0.74f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(clip, (or.x + 6).toFloat(), or.y + (or.h - canvas.lineHeight(0.74f)) / 2f, if (sel) pal.accent else pal.textPrimary, 0.74f, shadow = false, family = UiFontFamily.MEDIUM)
                    ctx.addClick(or, UiClickLayer.SOUND_POPOVER, onLeft = {
                        pop.setting.setSoundId(opt.id)
                        pop.setting.playPreview?.invoke() ?: ctx.onPlaySound(opt.id)
                        ctx.controller.soundPopover = null
                    })
                }
                ry += rowH
            }
        } finally {
            canvas.popScissor()
        }
    }

    // =========================================================================
    // HUD EDITOR PICKER POPOVER
    // =========================================================================

    private fun renderHudPickerPopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, pop: HudPickerPopoverState) {
        val pal = ctx.palette
        val rowH = 30
        val w = 216
        val h = 24 + pop.entries.size * rowH + 6
        val x = (pop.anchorX - w / 2 + 20).coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val y = (pop.anchorY - h).coerceIn(8, (ctx.viewportHeight - h - 8).coerceAtLeast(8))
        val r = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, pal.popoverBg, pal.accentBorder)
        ctx.addClick(r, UiClickLayer.HUD_PICKER_POPOVER, onLeft = {})
        canvas.drawFontText("OPEN HUD EDITOR", (r.x + 10).toFloat(), (r.y + 7).toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.SEMIBOLD)

        var ry = r.y + 22
        for (entry in pop.entries) {
            val er = UiRect(r.x + 6, ry, r.w - 12, rowH - 3)
            val hov = ctx.hoveredInLayer(er, UiClickLayer.HUD_PICKER_POPOVER)
            val accent = 0xFF000000.toInt() or (entry.accentRgb and 0x00FFFFFF)
            if (hov) {
                UiDrawPrimitives.fillRoundedRect(canvas, er.x.toFloat(), er.y.toFloat(), er.w.toFloat(), er.h.toFloat(), 5f, pal.rowHoverBg)
            }
            UiDrawPrimitives.fillCircle(canvas, er.x + 10f, er.centerY.toFloat(), 3.2f, accent)
            val lblClip = UiTextUtils.truncate(entry.label, er.w - 24) { canvas.measureFontText(it, 0.80f, UiFontFamily.SEMIBOLD) }
            canvas.drawFontText(lblClip, (er.x + 19).toFloat(), (er.y + 3).toFloat(), pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.SEMIBOLD)
            val subClip = UiTextUtils.truncate(entry.subtitle, er.w - 24) { canvas.measureFontText(it, 0.68f, UiFontFamily.REGULAR) }
            canvas.drawFontText(subClip, (er.x + 19).toFloat(), (er.y + 15).toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.REGULAR)
            ctx.addClick(er, UiClickLayer.HUD_PICKER_POPOVER, onLeft = {
                ctx.controller.hudPickerPopover = null
                ctx.controller.saveAll()
                entry.onOpen()
            })
            ry += rowH
        }
    }

    // =========================================================================
    // FULL 256PX HSV + ALPHA COLOR PICKER POPOVER
    // =========================================================================

    private fun renderColorPicker(ctx: ClickGuiFrameContext, canvas: UiCanvas, picker: ColorPickerPopoverState) {
        val pal = ctx.palette
        val controller = ctx.controller
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x4804060D)
        val layout = picker.computeLayout(ctx.viewportWidth, ctx.viewportHeight, ctx.viewportHeight - 10, controller.configStore.recentColors)
        val pop = layout.popoverRect

        UiDrawPrimitives.drawSoftShadow(canvas, pop.x.toFloat(), pop.y.toFloat(), pop.w.toFloat(), pop.h.toFloat(), 9f, offsetY = 6f, spread = 14f, maxAlpha = 0xAA)
        UiDrawPrimitives.drawGlassSurface(canvas, pop.x.toFloat(), pop.y.toFloat(), pop.w.toFloat(), pop.h.toFloat(), 9f, pal.popoverBg, pal.accentBorder, sheenAlpha = 0x10, rimAlpha = 0x24)
        ctx.addClick(pop, UiClickLayer.COLOR_PICKER, onLeft = {})

        val curArgb = picker.currentArgb()
        val titleClip = UiTextUtils.truncate(picker.label, pop.w - 36) { canvas.measureFontText(it, 0.84f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(titleClip, (pop.x + 10).toFloat(), (pop.y + 8).toFloat(), pal.textPrimary, 0.84f, shadow = false, family = UiFontFamily.SEMIBOLD)

        val closeR = UiRect(pop.right - 20, pop.y + 5, 15, 15)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, closeR.x + 2.5f, closeR.y + 2.5f, 10f, pal.textMuted)
        ctx.addClick(closeR, UiClickLayer.COLOR_PICKER, onLeft = { controller.closeColorPicker() })

        val sv = layout.svBoxRect
        canvas.drawHsvSvSquare(sv.x, sv.y, sv.w, sv.h, picker.hue)
        val rx = (sv.x + (picker.saturation * sv.w)).coerceIn((sv.x + 4).toFloat(), (sv.right - 4).toFloat())
        val ry = (sv.y + ((1f - picker.value) * sv.h)).coerceIn((sv.y + 4).toFloat(), (sv.bottom - 4).toFloat())
        canvas.pushScissor(sv.x, sv.y, sv.w, sv.h)
        try {
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 5f, 0xCC090D16.toInt())
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 3.8f, 0xFFFFFFFF.toInt())
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 2.2f, 0xFF000000.toInt() or (curArgb and 0x00FFFFFF))
        } finally {
            canvas.popScissor()
        }
        UiDrawPrimitives.strokeRoundedRect(canvas, sv.x.toFloat(), sv.y.toFloat(), sv.w.toFloat(), sv.h.toFloat(), 3f, 0x66FFFFFF)
        ctx.addClick(sv, UiClickLayer.COLOR_PICKER, onLeft = {
            controller.beginColorPickerDrag(ColorPickerDragChannel.SV_BOX, sv, ctx.mouseX.toDouble(), ctx.mouseY.toDouble())
        })

        val hueR = layout.hueBarRect
        canvas.drawHsvHueStrip(hueR.x, hueR.y, hueR.w, hueR.h)
        UiDrawPrimitives.strokeRoundedRect(canvas, hueR.x.toFloat(), hueR.y.toFloat(), hueR.w.toFloat(), hueR.h.toFloat(), 3f, 0x55FFFFFF)
        val hueTx = (hueR.x + (picker.hue / 360f) * hueR.w - 3.5f).coerceIn((hueR.x - 1).toFloat(), (hueR.right - 6).toFloat())
        if (!canvas.drawSliderThumb(hueTx, (hueR.y - 2).toFloat(), 7f, (hueR.h + 4).toFloat(), 0xFFFFFFFF.toInt())) {
            UiDrawPrimitives.fillRoundedRect(canvas, hueTx, (hueR.y - 2).toFloat(), 7f, (hueR.h + 4).toFloat(), 3f, 0xFFFFFFFF.toInt())
        }
        ctx.addClick(hueR, UiClickLayer.COLOR_PICKER, onLeft = {
            controller.beginColorPickerDrag(ColorPickerDragChannel.HUE_BAR, hueR, ctx.mouseX.toDouble(), ctx.mouseY.toDouble())
        })

        layout.alphaBarRect?.let { alphaR ->
            canvas.drawAlphaChecker(alphaR.x, alphaR.y, alphaR.w, alphaR.h)
            if (!canvas.drawHorizontalAlphaRamp(alphaR.x, alphaR.y, alphaR.w, alphaR.h, curArgb)) {
                UiDrawPrimitives.fillRoundedRect(canvas, alphaR.x.toFloat(), alphaR.y.toFloat(), alphaR.w.toFloat(), alphaR.h.toFloat(), 2f, curArgb)
            }
            UiDrawPrimitives.strokeRoundedRect(canvas, alphaR.x.toFloat(), alphaR.y.toFloat(), alphaR.w.toFloat(), alphaR.h.toFloat(), 3f, 0x55FFFFFF)
            val aTx = (alphaR.x + (picker.alpha / 255f) * alphaR.w - 3.5f).coerceIn((alphaR.x - 1).toFloat(), (alphaR.right - 6).toFloat())
            if (!canvas.drawSliderThumb(aTx, (alphaR.y - 2).toFloat(), 7f, (alphaR.h + 4).toFloat(), 0xFFFFFFFF.toInt())) {
                UiDrawPrimitives.fillRoundedRect(canvas, aTx, (alphaR.y - 2).toFloat(), 7f, (alphaR.h + 4).toFloat(), 3f, 0xFFFFFFFF.toInt())
            }
            ctx.addClick(alphaR, UiClickLayer.COLOR_PICKER, onLeft = {
                controller.beginColorPickerDrag(ColorPickerDragChannel.ALPHA_BAR, alphaR, ctx.mouseX.toDouble(), ctx.mouseY.toDouble())
            })
        }

        val hexR = layout.hexBoxRect
        UiDrawPrimitives.fillRoundedRect(canvas, hexR.x.toFloat(), hexR.y.toFloat(), hexR.w.toFloat(), hexR.h.toFloat(), 5f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, hexR.x.toFloat(), hexR.y.toFloat(), hexR.w.toFloat(), hexR.h.toFloat(), 5f, if (picker.hexFocused) pal.accent else pal.borderSubtle)
        ClickGuiLayoutMath.drawEditableText(canvas, hexR, picker.hexBuffer, picker.hexCaret.clamp(picker.hexBuffer), picker.hexCaret.selectAll, picker.hexFocused, "#RRGGBB", pal, 0.76f, UiFontFamily.MONO, padLeft = 5, padRight = 5)
        ctx.addClick(hexR, UiClickLayer.COLOR_PICKER, onLeft = {
            picker.hexFocused = true
            picker.hexCaret.syncToEnd(picker.hexBuffer)
        })

        val copied = System.currentTimeMillis() < picker.copiedUntilMs
        UiDrawPrimitives.drawActionButton(canvas, layout.copyBtnRect, if (copied) "OK" else "Copy", pal.inputBg, pal.borderSubtle, if (copied) 0xFF3FB950.toInt() else pal.textSecondary, 4.5f, 0.72f)
        ctx.addClick(layout.copyBtnRect, UiClickLayer.COLOR_PICKER, onLeft = {
            val hex = ColorMath.formatHex(curArgb, picker.allowAlpha)
            ctx.onCopyText(hex)
            picker.copiedUntilMs = System.currentTimeMillis() + 1400L
            controller.showToast("Copied $hex")
        })

        UiDrawPrimitives.drawActionButton(canvas, layout.resetBtnRect, "Reset", pal.inputBg, pal.borderSubtle, pal.textSecondary, 4.5f, 0.72f)
        ctx.addClick(layout.resetBtnRect, UiClickLayer.COLOR_PICKER, onLeft = { controller.resetColorPickerToDefault() })

        val curRgb = curArgb and 0x00FFFFFF
        for ((swRect, swCol) in layout.swatchRects) {
            val selected = (swCol and 0x00FFFFFF) == curRgb
            UiDrawPrimitives.fillRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 3.5f, swCol)
            UiDrawPrimitives.strokeRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 3.5f, if (selected) 0xFFFFFFFF.toInt() else 0x44FFFFFF)
            ctx.addClick(swRect, UiClickLayer.COLOR_PICKER, onLeft = {
                picker.setFromArgb(swCol)
                controller.applyColorPickerArgb(picker.currentArgb())
            })
        }
    }

    // =========================================================================
    // FLOATING UNIFIED KEYBINDS AUDIT MODAL (ACROSS ALL MODS)
    // =========================================================================

    private fun renderKeybindsModal(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x7A04060E)
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.KEYBINDS_MODAL, onLeft = {
            controller.keybindsModalOpen = false
            controller.keybindsSearchFocused = false
        })

        val w = min(520, (ctx.viewportWidth - 24).coerceAtLeast(280))
        val h = min(380, (ctx.viewportHeight - 28).coerceAtLeast(210))
        val x = ((ctx.viewportWidth - w) / 2).coerceAtLeast(12)
        val y = ((ctx.viewportHeight - h) / 2).coerceAtLeast(12)
        val box = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 11f, offsetY = 8f, spread = 16f, maxAlpha = 0xAA)
        UiDrawPrimitives.drawGlassSurface(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 11f, pal.popoverBg, pal.accentBorder, sheenAlpha = 0x12, rimAlpha = 0x26)
        ctx.addClick(box, UiClickLayer.KEYBINDS_MODAL, onLeft = {})

        val pad = 12
        val innerX = box.x + pad
        val innerW = box.w - pad * 2
        var curY = box.y + 11

        UiDrawPrimitives.drawIcon(canvas, UiIcon.KEYBIND, innerX.toFloat(), (curY + 1).toFloat(), 12f, pal.accent)
        canvas.drawFontText("Unified Keybinds", (innerX + 17).toFloat(), curY.toFloat(), pal.textPrimary, 0.98f, shadow = false, family = UiFontFamily.SEMIBOLD)
        val closeR = UiRect(box.right - pad - 16, curY - 1, 16, 16)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, closeR.x + 3f, closeR.y + 3f, 10f, pal.textMuted)
        ctx.addClick(closeR, UiClickLayer.KEYBINDS_MODAL, onLeft = {
            controller.keybindsModalOpen = false
            controller.keybindsSearchFocused = false
        })
        curY += 22

        // Filter pills + search
        val filters = KeybindFilterMode.entries
        val fWidths = filters.map { (canvas.measureFontText(it.label, 0.72f, UiFontFamily.MEDIUM) + 14).coerceAtLeast(42) }
        val wrapped = ClickGuiLayoutMath.layoutWrappedChips(innerX, curY, innerW, fWidths, rowHeight = 19, gapX = 4, gapY = 4)
        for (wi in wrapped.items) {
            val mode = filters[wi.index]
            val active = controller.keybindsFilter == mode
            val hov = ctx.hoveredInLayer(wi.rect, UiClickLayer.KEYBINDS_MODAL)
            if (active) {
                UiDrawPrimitives.drawAccessibleAccentButton(canvas, wi.rect, mode.label, pal.accent, hov, 4.5f, 0.72f)
            } else {
                UiDrawPrimitives.drawActionButton(canvas, wi.rect, mode.label, if (hov) pal.rowHoverBg else pal.inputBg, pal.borderSubtle, pal.textSecondary, 4.5f, 0.72f)
            }
            ctx.addClick(wi.rect, UiClickLayer.KEYBINDS_MODAL, onLeft = {
                controller.keybindsFilter = mode
                controller.keybindsScrollOffset = 0
            })
        }
        curY += wrapped.totalHeight + 6

        val searchR = UiRect(innerX, curY, innerW, 20)
        UiDrawPrimitives.fillRoundedRect(canvas, searchR.x.toFloat(), searchR.y.toFloat(), searchR.w.toFloat(), searchR.h.toFloat(), 5f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, searchR.x.toFloat(), searchR.y.toFloat(), searchR.w.toFloat(), searchR.h.toFloat(), 5f, if (controller.keybindsSearchFocused) pal.accent else pal.borderSubtle)
        ClickGuiLayoutMath.drawEditableText(canvas, searchR, controller.keybindsSearchQuery, controller.keybindsSearchCaret.clamp(controller.keybindsSearchQuery), controller.keybindsSearchCaret.selectAll, controller.keybindsSearchFocused, "Filter by mod, feature, or key...", pal, 0.76f)
        ctx.addClick(searchR, UiClickLayer.KEYBINDS_MODAL, onLeft = {
            controller.keybindsSearchFocused = true
            controller.keybindsSearchCaret.syncToEnd(controller.keybindsSearchQuery)
        }, keepsActiveTextEdit = true)
        curY += 26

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

        val listTop = curY
        val listBottom = box.bottom - 10
        val listH = (listBottom - listTop).coerceAtLeast(36)
        val rowH = 26
        val totalH = entries.size * (rowH + 4)
        controller.keybindsMaxScroll = (totalH - listH).coerceAtLeast(0)
        controller.keybindsScrollOffset = controller.keybindsScrollOffset.coerceIn(0, controller.keybindsMaxScroll)
        ctx.addScroll(UiRect(innerX, listTop, innerW, listH), UiClickLayer.KEYBINDS_MODAL) { d -> controller.scrollKeybinds(d) }

        canvas.pushScissor(innerX, listTop, innerW, listH)
        try {
            if (entries.isEmpty()) {
                canvas.drawFontText("No keybinds match this filter.", (innerX + 6).toFloat(), (listTop + 10).toFloat(), pal.textMuted, 0.80f, shadow = false, family = UiFontFamily.REGULAR)
            } else {
                var ry = listTop - controller.keybindsScrollOffset
                for (entry in entries) {
                    val rr = UiRect(innerX, ry, innerW - 8, rowH)
                    if (rr.bottom > listTop && rr.y < listBottom) {
                        val hit = UiRect(rr.x, rr.y.coerceAtLeast(listTop), rr.w, (rr.bottom.coerceAtMost(listBottom) - rr.y.coerceAtLeast(listTop)).coerceAtLeast(0))
                        val hov = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.KEYBINDS_MODAL)
                        val hasConf = entry.conflictsWith.isNotEmpty()
                        UiDrawPrimitives.fillRoundedRect(canvas, rr.x.toFloat(), rr.y.toFloat(), rr.w.toFloat(), rr.h.toFloat(), 5.5f, if (hov) pal.rowHoverBg else pal.inputBg)
                        UiDrawPrimitives.strokeRoundedRect(canvas, rr.x.toFloat(), rr.y.toFloat(), rr.w.toFloat(), rr.h.toFloat(), 5.5f, if (hasConf) 0xAAF85149.toInt() else pal.borderSubtle)

                        // Mod badge pill
                        val modCol = 0xFF000000.toInt() or (entry.modAccentRgb and 0x00FFFFFF)
                        val mCode = controller.api.getMod(entry.modId)?.badgeCode ?: entry.modName.take(2).uppercase()
                        val mbR = UiRect(rr.x + 6, rr.y + 6, 22, 14)
                        UiDrawPrimitives.fillRoundedRect(canvas, mbR.x.toFloat(), mbR.y.toFloat(), mbR.w.toFloat(), mbR.h.toFloat(), 3.5f, UiDrawPrimitives.multiplyAlpha(modCol, 0.24))
                        val mbw = canvas.measureFontText(mCode, 0.64f, UiFontFamily.MONO)
                        UiDrawPrimitives.drawMonoText(canvas, mCode, mbR.x + (mbR.w - mbw) / 2f, mbR.y + 3f, modCol, 0.64f)

                        // Keybind chip on right
                        val kbW = 68
                        val kbR = UiRect(rr.right - kbW - 6, rr.y + 4, kbW, 18)
                        UiDrawPrimitives.drawKeybindChip(canvas, kbR, entry.keyCode, pal, hov, capturing = false, conflict = hasConf, textScale = 0.70f, compact = true)

                        val textX = mbR.right + 7
                        val textMaxW = (kbR.x - textX - 8).coerceAtLeast(48)
                        val title = UiTextUtils.truncate(entry.featureName, textMaxW) { canvas.measureFontText(it, 0.78f, UiFontFamily.SEMIBOLD) }
                        canvas.drawFontText(title, textX.toFloat(), (rr.y + 3).toFloat(), pal.textPrimary, 0.78f, shadow = false, family = UiFontFamily.SEMIBOLD)
                        val subTxt = if (hasConf) "Conflict: ${entry.conflictsWith.first()}" else entry.bindLabel
                        val sub = UiTextUtils.truncate(subTxt, textMaxW) { canvas.measureFontText(it, 0.68f, UiFontFamily.REGULAR) }
                        canvas.drawFontText(sub, textX.toFloat(), (rr.y + 14).toFloat(), if (hasConf) 0xFFFCA5A5.toInt() else pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.REGULAR)

                        if (hit.h > 0) {
                            ctx.addClick(
                                hit,
                                UiClickLayer.KEYBINDS_MODAL,
                                onLeft = { controller.beginAuditKeybindCapture(entry) },
                                onRight = { entry.resetter() },
                            )
                        }
                    }
                    ry += rowH + 4
                }
            }
        } finally {
            canvas.popScissor()
        }

        if (controller.keybindsMaxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, box.right - 9, listTop + 2, listH - 4, controller.keybindsScrollOffset, controller.keybindsMaxScroll, totalH, pal.accent)
        }
    }

    // =========================================================================
    // FLOATING THEME & SCALE STUDIO MODAL (WITH ADAPTER DIAGNOSTICS)
    // =========================================================================

    private fun renderThemeModal(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x7A04060E)
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.THEME_MODAL, onLeft = {
            controller.themeModalOpen = false
        })

        val w = min(460, (ctx.viewportWidth - 24).coerceAtLeast(270))
        val h = min(380, (ctx.viewportHeight - 28).coerceAtLeast(210))
        val x = ((ctx.viewportWidth - w) / 2).coerceAtLeast(12)
        val y = ((ctx.viewportHeight - h) / 2).coerceAtLeast(12)
        val box = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 11f, offsetY = 8f, spread = 16f, maxAlpha = 0xAA)
        UiDrawPrimitives.drawGlassSurface(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 11f, pal.popoverBg, pal.accentBorder, sheenAlpha = 0x12, rimAlpha = 0x26)
        ctx.addClick(box, UiClickLayer.THEME_MODAL, onLeft = {})

        val pad = 12
        val innerX = box.x + pad
        val innerW = box.w - pad * 2 - 8
        UiDrawPrimitives.drawIcon(canvas, UiIcon.PALETTE, innerX.toFloat(), (box.y + 12).toFloat(), 12f, pal.accent)
        canvas.drawFontText("Theme, Scale & Hub", (innerX + 17).toFloat(), (box.y + 11).toFloat(), pal.textPrimary, 0.96f, shadow = false, family = UiFontFamily.SEMIBOLD)
        val closeR = UiRect(box.right - pad - 16, box.y + 10, 16, 16)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, closeR.x + 3f, closeR.y + 3f, 10f, pal.textMuted)
        ctx.addClick(closeR, UiClickLayer.THEME_MODAL, onLeft = { controller.themeModalOpen = false })

        val bodyTop = box.y + 32
        val bodyBottom = box.bottom - 10
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(60)

        val reports = controller.adapterReportsProvider()
        val diagH = if (reports.isEmpty()) 0 else (26 + reports.size * 18 + 8)
        val totalH = 92 + 58 + 70 + 54 + 82 + diagH + 12
        controller.themeMaxScroll = (totalH - bodyH).coerceAtLeast(0)
        controller.themeScrollOffset = controller.themeScrollOffset.coerceIn(0, controller.themeMaxScroll)
        ctx.addScroll(UiRect(box.x, bodyTop, box.w, bodyH), UiClickLayer.THEME_MODAL) { d -> controller.scrollTheme(d) }

        canvas.pushScissor(box.x + 4, bodyTop, box.w - 8, bodyH)
        try {
            var curY = bodyTop - controller.themeScrollOffset

            // 1. Material Presets
            canvas.drawFontText("MATERIAL PRESETS", innerX.toFloat(), curY.toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.SEMIBOLD)
            curY += 13
            val cols = if (innerW >= 340) 2 else 1
            val cellW = (innerW - (cols - 1) * 6) / cols
            for ((idx, preset) in ThemeMaterialPreset.entries.withIndex()) {
                val px = innerX + (idx % cols) * (cellW + 6)
                val py = curY + (idx / cols) * 36
                val pr = UiRect(px, py, cellW, 32)
                if (pr.bottom > bodyTop && pr.y < bodyBottom) {
                    val active = controller.configStore.activeThemePresetId == preset.id
                    val pCol = 0xFF000000.toInt() or preset.accentRgb
                    UiDrawPrimitives.fillRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 6f, if (active) pal.rowEnabledBg else pal.inputBg)
                    UiDrawPrimitives.strokeRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 6f, if (active) pCol else pal.borderSubtle)
                    UiDrawPrimitives.fillCircle(canvas, (pr.x + 11).toFloat(), (pr.y + 11).toFloat(), 4f, pCol)
                    canvas.drawFontText(preset.label, (pr.x + 20).toFloat(), (pr.y + 6).toFloat(), pal.textPrimary, 0.78f, shadow = false, family = UiFontFamily.SEMIBOLD)
                    canvas.drawFontText(preset.subtitle, (pr.x + 8).toFloat(), (pr.y + 18).toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.REGULAR)
                    val hit = UiRect(pr.x, pr.y.coerceAtLeast(bodyTop), pr.w, (pr.bottom.coerceAtMost(bodyBottom) - pr.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    if (hit.h > 0) ctx.addClick(hit, UiClickLayer.THEME_MODAL, onLeft = { controller.applyThemePreset(preset) })
                }
            }
            curY += ((ThemeMaterialPreset.entries.size + cols - 1) / cols) * 36 + 8

            // 2. Accent Swatches + Custom
            canvas.drawFontText("ACCENT COLOR", innerX.toFloat(), curY.toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.SEMIBOLD)
            curY += 13
            val swWidths = ColorPickerPopoverState.PRESET_SWATCHES.map { 20 } + listOf(58)
            val swWrap = ClickGuiLayoutMath.layoutWrappedChips(innerX, curY, innerW, swWidths, rowHeight = 20, gapX = 5, gapY = 5)
            for (wi in swWrap.items) {
                val r = wi.rect
                if (r.bottom <= bodyTop || r.y >= bodyBottom) continue
                val hit = UiRect(r.x, r.y.coerceAtLeast(bodyTop), r.w, (r.bottom.coerceAtMost(bodyBottom) - r.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                if (wi.index < ColorPickerPopoverState.PRESET_SWATCHES.size) {
                    val rgb = ColorPickerPopoverState.PRESET_SWATCHES[wi.index]
                    val col = 0xFF000000.toInt() or rgb
                    val sel = (controller.configStore.currentConfig().accentRgb and 0x00FFFFFF) == (rgb and 0x00FFFFFF)
                    UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 4.5f, col)
                    if (sel) UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 4.5f, 0xFFFFFFFF.toInt())
                    if (hit.h > 0) ctx.addClick(hit, UiClickLayer.THEME_MODAL, onLeft = { controller.selectAccentColor(rgb) })
                } else {
                    UiDrawPrimitives.drawActionButton(canvas, r, "Custom", pal.inputBg, pal.borderSubtle, pal.textPrimary, 4.5f, 0.72f)
                    if (hit.h > 0) ctx.addClick(hit, UiClickLayer.THEME_MODAL, onLeft = { controller.openThemeAccentPicker(r.x, r.bottom + 4) })
                }
            }
            curY += swWrap.totalHeight + 10

            // 3. Surface Tint & Glass Opacity Sliders
            val cfg = controller.configStore.currentConfig()
            drawModalSlider(ctx, canvas, UiRect(innerX, curY, innerW, 24), "Surface Tint", cfg.surfaceTintIntensity, "${(cfg.surfaceTintIntensity * 100).roundToInt()}%", bodyTop, bodyBottom) { tx, tw, mx ->
                controller.beginThemeSurfaceSliderDrag(tx, tw, mx)
            }
            curY += 28
            val opNorm = ((cfg.panelOpacity - 0.50) / 0.50).coerceIn(0.0, 1.0)
            drawModalSlider(ctx, canvas, UiRect(innerX, curY, innerW, 24), "Glass Opacity", opNorm, "${(cfg.panelOpacity * 100).roundToInt()}%", bodyTop, bodyBottom) { tx, tw, mx ->
                controller.beginThemeOpacitySliderDrag(tx, tw, mx)
            }
            curY += 32

            // 4. UI Scale
            canvas.drawFontText("UI SCALE", innerX.toFloat(), curY.toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.SEMIBOLD)
            curY += 13
            val scaleLabels = listOf("Auto") + ClickGuiController.SCALE_PRESETS.map { "${it}x" }
            val scWidths = scaleLabels.map { (canvas.measureFontText(it, 0.74f, UiFontFamily.MONO) + 16).coerceAtLeast(42) }
            val scWrap = ClickGuiLayoutMath.layoutWrappedChips(innerX, curY, innerW, scWidths, rowHeight = 20, gapX = 5, gapY = 5)
            for (wi in scWrap.items) {
                val r = wi.rect
                if (r.bottom <= bodyTop || r.y >= bodyBottom) continue
                val isAuto = wi.index == 0
                val active = if (isAuto) controller.autoScale else (!controller.autoScale && abs(controller.clickGuiScale - ClickGuiController.SCALE_PRESETS[wi.index - 1]) < 0.02)
                if (active) UiDrawPrimitives.drawAccessibleAccentButton(canvas, r, scaleLabels[wi.index], pal.accent, false, 4.5f, 0.74f)
                else UiDrawPrimitives.drawActionButton(canvas, r, scaleLabels[wi.index], pal.inputBg, pal.borderSubtle, pal.textSecondary, 4.5f, 0.74f, family = UiFontFamily.MONO)
                val hit = UiRect(r.x, r.y.coerceAtLeast(bodyTop), r.w, (r.bottom.coerceAtMost(bodyBottom) - r.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                if (hit.h > 0) ctx.addClick(hit, UiClickLayer.THEME_MODAL, onLeft = {
                    if (isAuto) controller.setAutoScale() else controller.setClickGuiScale(ClickGuiController.SCALE_PRESETS[wi.index - 1])
                })
            }
            curY += scWrap.totalHeight + 10

            // 5. Hub Behavior Toggles
            val hubToggles = listOf(
                Triple("Merge Categories in All View", controller.configStore.mergeCategoriesInAllView) {
                    controller.configStore.mergeCategoriesInAllView = !controller.configStore.mergeCategoriesInAllView
                },
                Triple("Show Dev Features", controller.configStore.showDevFeatures) {
                    controller.configStore.showDevFeatures = !controller.configStore.showDevFeatures
                },
                Triple("Reduced Motion", controller.reducedMotion) {
                    controller.reducedMotion = !controller.reducedMotion
                },
            )
            for ((lbl, state, toggleFn) in hubToggles) {
                val tr = UiRect(innerX, curY, innerW, 22)
                if (tr.bottom > bodyTop && tr.y < bodyBottom) {
                    UiDrawPrimitives.fillRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), 5f, pal.inputBg)
                    canvas.drawFontText(lbl, (tr.x + 8).toFloat(), tr.y + (tr.h - canvas.lineHeight(0.76f)) / 2f, pal.textPrimary, 0.76f, shadow = false, family = UiFontFamily.MEDIUM)
                    UiDrawPrimitives.drawToggleSwitch(canvas, (tr.right - 30).toFloat(), (tr.y + 5).toFloat(), 24f, 12f, state, pal.accent, false, animKey = "hubtog:$lbl")
                    val hit = UiRect(tr.x, tr.y.coerceAtLeast(bodyTop), tr.w, (tr.bottom.coerceAtMost(bodyBottom) - tr.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    if (hit.h > 0) ctx.addClick(hit, UiClickLayer.THEME_MODAL, onLeft = toggleFn)
                }
                curY += 25
            }

            // 6. Mod Adapter Status Diagnostics
            if (reports.isNotEmpty()) {
                curY += 6
                canvas.drawFontText("MOD ADAPTERS", innerX.toFloat(), curY.toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.SEMIBOLD)
                curY += 13
                for (rep in reports) {
                    val rr = UiRect(innerX, curY, innerW, 16)
                    if (rr.bottom > bodyTop && rr.y < bodyBottom) {
                        val statusCol = when (rep.status) {
                            AdapterStatus.LOADED -> 0xFF3FB950.toInt()
                            AdapterStatus.PARTIAL -> 0xFFF59E0B.toInt()
                            AdapterStatus.FAILED -> 0xFFF85149.toInt()
                            AdapterStatus.NOT_INSTALLED -> pal.textMuted
                        }
                        UiDrawPrimitives.fillCircle(canvas, rr.x + 5f, rr.centerY.toFloat(), 2.8f, statusCol)
                        val info = when (rep.status) {
                            AdapterStatus.LOADED -> "${rep.displayName} · ${rep.featureCount} features, ${rep.settingCount} settings"
                            AdapterStatus.PARTIAL -> "${rep.displayName} · Partial (${rep.warnings.size} warning)"
                            AdapterStatus.FAILED -> "${rep.displayName} · Failed (${rep.error ?: "error"})"
                            AdapterStatus.NOT_INSTALLED -> "${rep.displayName} · Not installed"
                        }
                        val clip = UiTextUtils.truncate(info, rr.w - 16) { canvas.measureFontText(it, 0.72f, UiFontFamily.MONO) }
                        UiDrawPrimitives.drawMonoText(canvas, clip, (rr.x + 12).toFloat(), (rr.y + 3).toFloat(), pal.textSecondary, 0.72f)
                    }
                    curY += 18
                }
            }
        } finally {
            canvas.popScissor()
        }

        if (controller.themeMaxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, box.right - 8, bodyTop + 2, bodyH - 4, controller.themeScrollOffset, controller.themeMaxScroll, totalH, pal.accent)
        }
    }

    private fun drawModalSlider(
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
        UiDrawPrimitives.drawMonoText(canvas, valueText, (rect.right - vw).toFloat(), (rect.y + 2).toFloat(), pal.accent, 0.72f)
        val trackX = rect.x
        val trackW = rect.w
        val trackY = rect.y + 15
        val fillW = (trackW * norm.coerceIn(0.0, 1.0)).roundToInt().coerceIn(3, trackW)
        UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), trackY.toFloat(), trackW.toFloat(), 4f, 2f, pal.inputBg)
        UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), trackY.toFloat(), fillW.toFloat(), 4f, 2f, pal.accent)
        UiDrawPrimitives.fillCircle(canvas, (trackX + fillW).toFloat(), trackY + 2f, 4f, 0xFFFFFFFF.toInt())
        val hit = UiRect(rect.x, rect.y.coerceAtLeast(bodyTop), rect.w, (rect.bottom.coerceAtMost(bodyBottom) - rect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
        if (hit.h > 0) {
            ctx.addClick(hit, UiClickLayer.THEME_MODAL, onLeft = { onDrag(trackX, trackW, ctx.mouseX.toDouble()) })
        }
    }

    // =========================================================================
    // GLOBAL `Ctrl+K` COMMAND PALETTE (WITH MOD PROVENANCE BADGES)
    // =========================================================================

    private fun renderCommandPalette(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x8204060D.toInt())

        val entries = controller.commandPaletteItems()
        val w = min(460, (ctx.viewportWidth - 24).coerceAtLeast(240))
        val rowH = 30
        val maxVisible = min(entries.size, ((ctx.viewportHeight - 110) / rowH).coerceIn(3, 8))
        val listH = if (entries.isEmpty()) 36 else maxVisible * rowH
        val h = 42 + listH + 22
        val x = ((ctx.viewportWidth - w) / 2).coerceAtLeast(12)
        val y = ((ctx.viewportHeight - h) / 3).coerceAtLeast(14)
        val box = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 11f, offsetY = 8f, spread = 16f, maxAlpha = 0xAA)
        UiDrawPrimitives.drawGlassSurface(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 11f, pal.popoverBg, pal.accentBorder, sheenAlpha = 0x12, rimAlpha = 0x28)
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.COMMAND_PALETTE, onLeft = { controller.closeCommandPalette() })
        ctx.addClick(box, UiClickLayer.COMMAND_PALETTE, onLeft = {})

        UiDrawPrimitives.drawIcon(canvas, UiIcon.COMMAND, box.x + 12f, box.y + 13f, 13f, pal.accent)
        val inputRect = UiRect(box.x + 30, box.y + 6, box.w - 66, 26)
        ClickGuiLayoutMath.drawEditableText(
            canvas, inputRect, controller.commandPaletteQuery, controller.commandPaletteCaret.clamp(controller.commandPaletteQuery),
            controller.commandPaletteCaret.selectAll, true, "Jump to any mod, feature, setting, or HUD editor...", pal, 0.88f, UiFontFamily.MEDIUM,
        )
        val escChip = UiRect(box.right - 34, box.y + 10, 24, 16)
        UiDrawPrimitives.fillRoundedRect(canvas, escChip.x.toFloat(), escChip.y.toFloat(), escChip.w.toFloat(), escChip.h.toFloat(), 4f, pal.inputBg)
        UiDrawPrimitives.drawMonoText(canvas, "Esc", escChip.x + 4.5f, escChip.y + 4f, pal.textMuted, 0.68f)
        ctx.addClick(escChip, UiClickLayer.COMMAND_PALETTE, onLeft = { controller.closeCommandPalette() })

        UiDrawPrimitives.drawHorizontalDivider(canvas, box.x + 1, box.y + 38, box.w - 2, pal.borderSubtle)

        val listY = box.y + 42
        if (entries.isEmpty()) {
            canvas.drawFontText("No matches for \"${controller.commandPaletteQuery}\"", (box.x + 14).toFloat(), (listY + 10).toFloat(), pal.textMuted, 0.82f, shadow = false, family = UiFontFamily.REGULAR)
        } else {
            val selIdx = controller.commandPaletteSelectedIdx.coerceIn(0, entries.lastIndex)
            val startIdx = (selIdx - maxVisible + 1).coerceAtLeast(0)
            for (vi in 0 until maxVisible) {
                val ei = startIdx + vi
                val entry = entries.getOrNull(ei) ?: break
                val r = UiRect(box.x + 6, listY + vi * rowH, box.w - 12, rowH - 2)
                val selected = ei == selIdx
                val hov = ctx.hoveredInLayer(r, UiClickLayer.COMMAND_PALETTE)
                if (selected || hov) {
                    UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, if (selected) pal.accentSoft else pal.rowHoverBg)
                }
                if (selected) UiDrawPrimitives.drawAccentBar(canvas, (r.x + 1).toFloat(), (r.y + 5).toFloat(), 2.5f, (r.h - 10).toFloat(), pal.accent)

                val modCol = entry.modAccentRgb?.let { 0xFF000000.toInt() or (it and 0x00FFFFFF) } ?: pal.accent
                UiDrawPrimitives.drawIcon(canvas, entry.icon, r.x + 9f, r.y + 8f, 11f, modCol)

                var rightX = r.right - 6
                if (entry.stateBadge == "ON") {
                    val bw = canvas.measureFontText("ON", 0.66f, UiFontFamily.MONO) + 10
                    val br = UiRect(rightX - bw, r.y + 7, bw, 14)
                    UiDrawPrimitives.fillRoundedRect(canvas, br.x.toFloat(), br.y.toFloat(), br.w.toFloat(), br.h.toFloat(), 3.5f, 0x243FB950)
                    UiDrawPrimitives.drawMonoText(canvas, "ON", br.x + 5f, br.y + 3f, 0xFF3FB950.toInt(), 0.66f)
                    rightX = br.x - 4
                }
                if (entry.modBadge != null) {
                    val bw = (canvas.measureFontText(entry.modBadge, 0.64f, UiFontFamily.MONO) + 8).coerceAtLeast(22)
                    val br = UiRect(rightX - bw, r.y + 7, bw, 14)
                    UiDrawPrimitives.fillRoundedRect(canvas, br.x.toFloat(), br.y.toFloat(), br.w.toFloat(), br.h.toFloat(), 3.5f, UiDrawPrimitives.multiplyAlpha(modCol, 0.22))
                    val tw = canvas.measureFontText(entry.modBadge, 0.64f, UiFontFamily.MONO)
                    UiDrawPrimitives.drawMonoText(canvas, entry.modBadge, br.x + (br.w - tw) / 2f, br.y + 3f, modCol, 0.64f)
                    rightX = br.x - 6
                }

                val maxTitleW = (rightX - (r.x + 26)).coerceAtLeast(48)
                val tClip = UiTextUtils.truncate(entry.title, maxTitleW) { canvas.measureFontText(it, 0.82f, UiFontFamily.SEMIBOLD) }
                canvas.drawFontText(tClip, (r.x + 26).toFloat(), (r.y + 4).toFloat(), pal.textPrimary, 0.82f, shadow = false, family = UiFontFamily.SEMIBOLD)
                val sClip = UiTextUtils.truncate(entry.subtitle, maxTitleW) { canvas.measureFontText(it, 0.70f, UiFontFamily.REGULAR) }
                canvas.drawFontText(sClip, (r.x + 26).toFloat(), (r.y + 16).toFloat(), pal.textMuted, 0.70f, shadow = false, family = UiFontFamily.REGULAR)
                ctx.addClick(r, UiClickLayer.COMMAND_PALETTE, onLeft = { entry.onExecute() })
            }
        }

        val footY = box.bottom - 18
        var fx = box.x + 12
        for ((cap, desc) in listOf("Up/Dn" to "navigate", "Enter" to "open", "Esc" to "close")) {
            val kw = canvas.measureFontText(cap, 0.66f, UiFontFamily.MONO) + 8
            val dw = canvas.measureFontText(desc, 0.68f, UiFontFamily.REGULAR)
            if (fx + kw + dw + 14 > box.right - 8) break
            UiDrawPrimitives.fillRoundedRect(canvas, fx.toFloat(), footY.toFloat(), kw.toFloat(), 13f, 3.5f, pal.inputBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, fx.toFloat(), footY.toFloat(), kw.toFloat(), 13f, 3.5f, pal.borderSubtle)
            UiDrawPrimitives.drawMonoText(canvas, cap, fx + 4f, footY + 3f, pal.textSecondary, 0.66f)
            canvas.drawFontText(desc, (fx + kw + 4).toFloat(), footY + 2.5f, pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.REGULAR)
            fx += kw + dw + 12
        }
    }

    // =========================================================================
    // TOAST QUEUE (ABOVE FLOATING DOCK)
    // =========================================================================

    private fun renderToasts(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val toasts = ctx.controller.activeToasts()
        if (toasts.isEmpty()) return
        val pal = ctx.palette
        var y = ctx.dockRect.y - 8
        for (toast in toasts.asReversed()) {
            val msgW = canvas.measureFontText(toast.message, 0.78f, UiFontFamily.MEDIUM)
            val w = (msgW + 26).coerceIn(120, min(300, ctx.viewportWidth - 20))
            val h = 22
            y -= h
            val r = UiRect(((ctx.viewportWidth - w) / 2).coerceAtLeast(10), y, w, h)
            UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, offsetY = 3f, spread = 6f, maxAlpha = 0x76)
            UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, pal.popoverBg, pal.borderStrong)
            UiDrawPrimitives.drawAccentBar(canvas, (r.x + 2).toFloat(), (r.y + 4).toFloat(), 2.5f, (r.h - 8).toFloat(), toast.accentArgb)
            val clip = UiTextUtils.truncate(toast.message, r.w - 18) { canvas.measureFontText(it, 0.78f, UiFontFamily.MEDIUM) }
            canvas.drawFontText(clip, (r.x + 10).toFloat(), r.y + (h - canvas.lineHeight(0.78f)) / 2f, pal.textPrimary, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
            y -= 5
        }
    }
}
