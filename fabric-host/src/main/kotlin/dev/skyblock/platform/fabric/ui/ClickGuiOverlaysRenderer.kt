package dev.skyblock.platform.fabric.ui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Focused renderer for elevated ClickGUI popovers, modals, Command Palette, and Toast queue:
 * - **Color Picker**: 256px band-free SV square, dual-ring inset reticle, composite zero-bleed slider thumbs,
 *   continuous GPU horizontal Alpha ramp over checker, Recent Colors row, and live WCAG contrast badge
 * - **Profile Popover**: anchored directly to `ctx.profileBtnRect.bottom + 4`, active feature count badges,
 *   Duplicate / Rename / Copy Share Code / Import Code / Auto-Area switching
 * - **Command Palette (`Ctrl+K`)**: global fuzzy launcher for features, settings, profiles, views, actions
 * - **Security & Alpha Modals**: top-to-bottom responsive vertical layout fitting cleanly down to `320x240`
 * - **Toast Queue**: bottom-right non-blocking glass notifications with optional 1-click Undo
 */
internal object ClickGuiOverlaysRenderer {

    fun renderAllOverlays(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val controller = ctx.controller
        if (controller.profilePopoverOpen) renderProfilePopover(ctx, canvas)
        controller.providerPopover?.let { renderProviderPopover(ctx, canvas, it) }
        controller.dropdownPopover?.let { renderDropdownPopover(ctx, canvas, it) }
        controller.colorPickerPopover?.let { renderColorPicker(ctx, canvas, it) }
        if (controller.commandPaletteOpen) renderCommandPalette(ctx, canvas)
        controller.keybindCaptureModal()?.let { KeybindCaptureDialog.render(ctx, canvas, it) }
        ctx.modalController.activeModal?.let { renderSecurityModal(ctx, canvas, it) }
        renderToasts(ctx, canvas)
    }

    private fun renderColorPicker(ctx: ClickGuiFrameContext, canvas: UiCanvas, picker: ColorPickerPopoverState) {
        val pal = ctx.palette
        val controller = ctx.controller
        // Soft backdrop scrim separates Color Picker cleanly from underlying bright controls
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x5204060D)
        val maxBottom = (ctx.shellRect.bottom - 6).coerceAtLeast(180).coerceAtMost(ctx.viewportHeight - 6)
        val layout = picker.computeLayout(ctx.viewportWidth, ctx.viewportHeight, maxBottom, controller.recentColors)
        val pop = layout.popoverRect

        UiDrawPrimitives.drawSoftShadow(canvas, pop.x.toFloat(), pop.y.toFloat(), pop.w.toFloat(), pop.h.toFloat(), 9f, offsetY = 6f, spread = 14f, maxAlpha = 0xAA)
        UiDrawPrimitives.drawGlassSurface(canvas, pop.x.toFloat(), pop.y.toFloat(), pop.w.toFloat(), pop.h.toFloat(), 9f, pal.popoverBg, pal.accentBorder, sheenAlpha = 0x10, rimAlpha = 0x24)
        // Register popover background swallow FIRST so interactive controls inside win reverse hit-testing!
        ctx.addClick(pop, UiClickLayer.COLOR_PICKER, onLeft = {})

        // Header: Label + Close icon
        val curArgb = picker.currentArgb()
        val labelMax = pop.w - 36
        val titleClip = UiTextUtils.truncate(picker.label, labelMax) { canvas.measureFontText(it, 0.86f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(titleClip, (pop.x + 10).toFloat(), (pop.y + 8).toFloat(), pal.textPrimary, 0.86f, shadow = false, family = UiFontFamily.SEMIBOLD)

        val closeR = UiRect(pop.right - 20, pop.y + 5, 15, 15)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, closeR.x + 2.5f, closeR.y + 2.5f, 10f, pal.textMuted)
        ctx.addClick(closeR, UiClickLayer.COLOR_PICKER, onLeft = { controller.closeColorPicker() })

        // SV Square (256px smooth gradient + crisp border + clipped dual dark+white reticle)
        val sv = layout.svBoxRect
        canvas.drawHsvSvSquare(sv.x, sv.y, sv.w, sv.h, picker.hue)
        val rx = (sv.x + (picker.saturation * sv.w)).coerceIn((sv.x + 4).toFloat(), (sv.right - 4).toFloat())
        val ry = (sv.y + ((1f - picker.value) * sv.h)).coerceIn((sv.y + 4).toFloat(), (sv.bottom - 4).toFloat())
        canvas.pushScissor(sv.x, sv.y, sv.w, sv.h)
        try {
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 5f, 0xCC090D16.toInt())
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 3.8f, 0xFFFFFFFF.toInt())
            UiDrawPrimitives.fillCircle(canvas, rx, ry, 2.2f, (0xFF000000.toInt()) or (curArgb and 0x00FFFFFF))
        } finally {
            canvas.popScissor()
        }
        UiDrawPrimitives.strokeRoundedRect(canvas, sv.x.toFloat(), sv.y.toFloat(), sv.w.toFloat(), sv.h.toFloat(), 3f, 0x66FFFFFF)
        ctx.addClick(sv, UiClickLayer.COLOR_PICKER, onLeft = {
            controller.beginColorPickerDrag(ColorPickerDragChannel.SV_BOX, sv, ctx.mouseX.toDouble(), ctx.mouseY.toDouble())
        })

        // Hue Strip + Composite Zero-Bleed SDF Slider Thumb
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

        // Continuous Zero-Banding GPU Alpha Ramp over Checker + Composite Zero-Bleed Thumb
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

        // Hex input (Geist Mono) + Copy + Reset
        val hexR = layout.hexBoxRect
        UiDrawPrimitives.fillRoundedRect(canvas, hexR.x.toFloat(), hexR.y.toFloat(), hexR.w.toFloat(), hexR.h.toFloat(), 5f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, hexR.x.toFloat(), hexR.y.toFloat(), hexR.w.toFloat(), hexR.h.toFloat(), 5f, if (picker.hexFocused) pal.accent else pal.borderSubtle)
        ClickGuiLayoutMath.drawEditableText(canvas, hexR, picker.hexBuffer, picker.hexCaret.clamp(picker.hexBuffer), picker.hexCaret.selectAll, picker.hexFocused, "#RRGGBB", pal, 0.78f, UiFontFamily.MONO, padLeft = 6, padRight = 6)
        ctx.addClick(hexR, UiClickLayer.COLOR_PICKER, onLeft = {
            picker.hexFocused = true
            picker.hexCaret.syncToEnd(picker.hexBuffer)
        })

        val copied = System.currentTimeMillis() < picker.copiedUntilMs
        UiDrawPrimitives.drawActionButton(canvas, layout.copyBtnRect, if (copied) "OK" else "Copy", pal.inputBg, pal.borderSubtle, if (copied) 0xFF3FB950.toInt() else pal.textSecondary, 4.5f, 0.74f)
        ctx.addClick(layout.copyBtnRect, UiClickLayer.COLOR_PICKER, onLeft = {
            ctx.onCopyText(ColorMath.formatHex(curArgb, picker.allowAlpha))
            picker.copiedUntilMs = System.currentTimeMillis() + 1400L
            controller.showToast("Copied ${ColorMath.formatHex(curArgb, picker.allowAlpha)}")
        })

        UiDrawPrimitives.drawActionButton(canvas, layout.resetBtnRect, "Reset", pal.inputBg, pal.borderSubtle, pal.textSecondary, 4.5f, 0.74f)
        ctx.addClick(layout.resetBtnRect, UiClickLayer.COLOR_PICKER, onLeft = { controller.resetColorPickerToDefault() })

        // Preset Swatches with crisp active selection ring
        val curRgb = curArgb and 0x00FFFFFF
        for ((swRect, swCol) in layout.swatchRects) {
            val selected = (swCol and 0x00FFFFFF) == curRgb && (!picker.allowAlpha || ((swCol ushr 24) and 0xFF) == ((curArgb ushr 24) and 0xFF))
            UiDrawPrimitives.fillRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 3.5f, swCol)
            UiDrawPrimitives.strokeRoundedRect(
                canvas,
                (swRect.x - if (selected) 1 else 0).toFloat(),
                (swRect.y - if (selected) 1 else 0).toFloat(),
                (swRect.w + if (selected) 2 else 0).toFloat(),
                (swRect.h + if (selected) 2 else 0).toFloat(),
                if (selected) 4.5f else 3.5f,
                if (selected) 0xFFFFFFFF.toInt() else 0x44FFFFFF,
            )
            ctx.addClick(swRect, UiClickLayer.COLOR_PICKER, onLeft = {
                picker.setFromArgb(swCol)
                controller.applyColorPickerArgb(picker.currentArgb())
            })
        }

        // Recent Colors Row
        if (layout.recentSwatchRects.isNotEmpty()) {
            val ry = layout.recentSwatchRects.first().first.y
            canvas.drawFontText("Recent", (pop.x + 10).toFloat(), (ry + 2).toFloat(), pal.textMuted, 0.70f, shadow = false, family = UiFontFamily.MEDIUM)
            for ((rr, rCol) in layout.recentSwatchRects) {
                val selected = (rCol and 0x00FFFFFF) == curRgb && (!picker.allowAlpha || rCol == curArgb)
                UiDrawPrimitives.fillRoundedRect(canvas, rr.x.toFloat(), rr.y.toFloat(), rr.w.toFloat(), rr.h.toFloat(), 3f, rCol)
                UiDrawPrimitives.strokeRoundedRect(
                    canvas,
                    (rr.x - if (selected) 1 else 0).toFloat(),
                    (rr.y - if (selected) 1 else 0).toFloat(),
                    (rr.w + if (selected) 2 else 0).toFloat(),
                    (rr.h + if (selected) 2 else 0).toFloat(),
                    if (selected) 4f else 3f,
                    if (selected) 0xFFFFFFFF.toInt() else 0x44FFFFFF,
                )
                ctx.addClick(rr, UiClickLayer.COLOR_PICKER, onLeft = {
                    picker.setFromArgb(rCol)
                    controller.applyColorPickerArgb(picker.currentArgb())
                })
            }
        }
    }

    private fun renderProfilePopover(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        val runtime = controller.runtime
        val profiles = runtime.availableProfiles()
        val anchor = ctx.profileBtnRect
        // Constrain popover cleanly to the sidebar rail width so it never spills across the right-hand Inspector preview!
        val w = max(anchor.w, min(192, ctx.railRect.w - 8)).coerceIn(148, (ctx.viewportWidth - 16).coerceAtLeast(148))
        val rowH = 26
        val autoRowH = 24
        val maxListH = (ctx.viewportHeight - anchor.bottom - 118).coerceIn(52, 156)
        val contentListH = profiles.size * (rowH + 3)
        val listH = min(contentListH, maxListH).coerceAtLeast(rowH)
        val draftOpen = controller.activeTextEdit?.let { it.isNewProfileDraft || it.isProfileRenameDraft || it.isProfileImportDraft } == true
        val footerH = if (draftOpen) (if (controller.newProfileError != null) 56 else 42) else 34
        val totalH = 24 + listH + autoRowH + 4 + footerH + 8

        val px = anchor.x.coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val py = (anchor.bottom + 4).coerceIn(8, (ctx.viewportHeight - totalH - 8).coerceAtLeast(8))
        val pop = UiRect(px, py, w, totalH)

        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x3604060D)
        UiDrawPrimitives.drawSoftShadow(canvas, pop.x.toFloat(), pop.y.toFloat(), pop.w.toFloat(), pop.h.toFloat(), 8f, offsetY = 5f, spread = 10f, maxAlpha = 0x98)
        UiDrawPrimitives.drawGlassSurface(canvas, pop.x.toFloat(), pop.y.toFloat(), pop.w.toFloat(), pop.h.toFloat(), 8f, pal.popoverBg, pal.accentBorder, sheenAlpha = 0x0E, rimAlpha = 0x22)
        ctx.addClick(pop, UiClickLayer.PROFILE_POPOVER, onLeft = {})

        canvas.drawFontText("PROFILES", (pop.x + 10).toFloat(), (pop.y + 8).toFloat(), pal.textMuted, 0.72f, shadow = false, family = UiFontFamily.SEMIBOLD)

        val listTop = pop.y + 22
        val listBottom = listTop + listH
        controller.profilePopoverMaxScroll = (contentListH - listH).coerceAtLeast(0)
        controller.profilePopoverScrollOffset = controller.profilePopoverScrollOffset.coerceIn(0, controller.profilePopoverMaxScroll)
        ctx.addScroll(UiRect(pop.x, listTop, pop.w, listH), UiClickLayer.PROFILE_POPOVER) { d -> controller.scrollProfilePopover(d) }

        canvas.pushScissor(pop.x + 2, listTop, pop.w - 4, listH)
        try {
            var ry = listTop - controller.profilePopoverScrollOffset
            for (name in profiles) {
                val r = UiRect(pop.x + 8, ry, pop.w - 16, rowH)
                if (r.bottom > listTop && r.y < listBottom) {
                    val active = name == runtime.activeProfileName
                    val hov = ctx.hoveredInLayer(r, UiClickLayer.PROFILE_POPOVER)
                    UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 5f, if (active) pal.accentSoft else if (hov) pal.cardHoverBg else 0x00000000)
                    if (active) UiDrawPrimitives.drawAccentBar(canvas, (r.x + 1).toFloat(), (r.y + 5).toFloat(), 2.5f, (r.h - 10).toFloat(), pal.accent)

                    // Subtle always-visible row actions (brighten on hover) for instant discoverability
                    var rx = r.right - 3
                    val isDefault = name.equals("Default", ignoreCase = true)
                    if (!isDefault) {
                        val delArmed = controller.isConfirmDeleteProfileArmed(name)
                        val dw = if (delArmed) 32 else 15
                        val delR = UiRect(rx - dw, r.y + 5, dw, 16)
                        if (delArmed) {
                            UiDrawPrimitives.drawActionButton(canvas, delR, "Del?", 0xFF991B1B.toInt(), 0xFFF85149.toInt(), 0xFFFFFFFF.toInt(), 3.5f, 0.68f, bold = true)
                        } else {
                            UiDrawPrimitives.drawIcon(canvas, UiIcon.TRASH, delR.x + 2.5f, delR.y + 3f, 9.5f, if (hov) 0xFFF85149.toInt() else 0x88F85149.toInt())
                        }
                        ctx.addClick(delR, UiClickLayer.PROFILE_POPOVER, onLeft = {
                            if (controller.isConfirmDeleteProfileArmed(name)) {
                                runtime.deleteProfile(name)
                                controller.clearPendingDeleteProfile()
                                controller.showToast("Deleted profile $name")
                            } else {
                                controller.armConfirmDeleteProfile(name)
                            }
                        })
                        rx = delR.x - 2
                    }
                    if (!isDefault) {
                        val renR = UiRect(rx - 15, r.y + 5, 15, 16)
                        UiDrawPrimitives.drawIcon(canvas, UiIcon.EDIT, renR.x + 2.5f, renR.y + 3f, 9.5f, if (hov) pal.textPrimary else pal.textMuted)
                        ctx.addClick(renR, UiClickLayer.PROFILE_POPOVER, onLeft = { controller.beginRenameProfileEdit(name) }, keepsActiveTextEdit = true)
                        rx = renR.x - 2
                    }
                    val expR = UiRect(rx - 15, r.y + 5, 15, 16)
                    UiDrawPrimitives.drawIcon(canvas, UiIcon.EXPORT, expR.x + 2.5f, expR.y + 3f, 9.5f, if (hov) pal.accent else UiDrawPrimitives.multiplyAlpha(pal.accent, 0.62))
                    ctx.addClick(expR, UiClickLayer.PROFILE_POPOVER, onLeft = {
                        runtime.exportProfileShareCode(name)?.let { code ->
                            ctx.onCopyText(code)
                            controller.showToast("Copied share code for $name", 0xFF3FB950.toInt())
                        }
                    })
                    rx = expR.x - 3

                    val nameMaxW = (rx - r.x - 10).coerceAtLeast(36)
                    val clip = UiTextUtils.truncate(name, nameMaxW) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(clip, (r.x + 8).toFloat(), r.y + 7.5f, if (active) pal.textPrimary else pal.textSecondary, 0.82f, shadow = false, family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM)
                    ctx.addClick(UiRect(r.x, r.y.coerceAtLeast(listTop), (rx - r.x).coerceAtLeast(24), (r.bottom.coerceAtMost(listBottom) - r.y.coerceAtLeast(listTop)).coerceAtLeast(0)), UiClickLayer.PROFILE_POPOVER, onLeft = {
                        runtime.switchProfile(name)
                        controller.profilePopoverOpen = false
                        controller.showToast("Switched to profile $name")
                    })
                }
                ry += rowH + 3
            }
        } finally {
            canvas.popScissor()
        }

        // Self-explanatory island auto-switch selector for the active profile
        val autoY = listBottom + 4
        UiDrawPrimitives.drawHorizontalDivider(canvas, pop.x + 8, autoY - 2, pop.w - 16, pal.borderSubtle)
        val activeAreas = runtime.getProfileAutoAreas(runtime.activeProfileName)
        val areaVal = if (activeAreas.isEmpty()) "Manual" else activeAreas.first()
        val autoRect = UiRect(pop.x + 8, autoY + 2, pop.w - 16, 20)
        val aHov = ctx.hoveredInLayer(autoRect, UiClickLayer.PROFILE_POPOVER)
        if (aHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, autoRect.x.toFloat(), autoRect.y.toFloat(), autoRect.w.toFloat(), autoRect.h.toFloat(), 4.5f, pal.cardHoverBg)
        }
        canvas.drawFontText("Auto-switch", (autoRect.x + 4).toFloat(), autoRect.y + 5f, pal.textMuted, 0.74f, shadow = false, family = UiFontFamily.MEDIUM)
        val valClip = UiTextUtils.truncate(areaVal, (autoRect.w - 78).coerceAtLeast(36)) { canvas.measureFontText(it, 0.74f, UiFontFamily.MEDIUM) }
        val valW = canvas.measureFontText(valClip, 0.74f, UiFontFamily.MEDIUM)
        canvas.drawFontText(valClip, (autoRect.right - valW - 14).toFloat(), autoRect.y + 5f, if (activeAreas.isNotEmpty()) pal.accent else pal.textSecondary, 0.74f, shadow = false, family = UiFontFamily.MEDIUM)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.CHEVRON_RIGHT, (autoRect.right - 11).toFloat(), autoRect.y + 5.5f, 8.5f, pal.textMuted)
        ctx.addClick(autoRect, UiClickLayer.PROFILE_POPOVER, onLeft = {
            val cycle = listOf(emptySet<String>()) + dev.skyblock.platform.runtime.PlatformRuntime.AUTO_AREA_PRESETS.map { setOf(it) }
            val curIdx = cycle.indexOfFirst { it == activeAreas }.let { if (it < 0) 0 else it }
            val next = cycle[(curIdx + 1) % cycle.size]
            runtime.setProfileAutoAreas(runtime.activeProfileName, next)
            controller.showToast(if (next.isEmpty()) "Auto-switch set to Manual" else "Auto-switch ${runtime.activeProfileName} in ${next.first()}")
        })
        if (aHov) {
            ctx.requestTooltip(
                "Auto-switch by Island",
                "${runtime.activeProfileName}: $areaVal",
                listOf("Click to cycle which SkyBlock island automatically activates this profile."),
                null,
                autoRect,
            )
        }

        // Footer: `+ New Profile` & `Import` (or inline input box when creating / renaming / importing)
        val footY = autoRect.bottom + 6
        UiDrawPrimitives.drawHorizontalDivider(canvas, pop.x + 8, footY - 3, pop.w - 16, pal.borderSubtle)
        if (draftOpen) {
            val ed = controller.activeTextEdit!!
            val box = UiRect(pop.x + 8, footY + 2, pop.w - 16, 22)
            UiDrawPrimitives.fillRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 5f, pal.inputBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 5f, pal.accent)
            val ph = when {
                ed.isProfileRenameDraft -> "Rename profile (Enter)..."
                ed.isProfileImportDraft -> "Paste RAIJIN1:... code (Enter)"
                else -> "New profile name (Enter)..."
            }
            ClickGuiLayoutMath.drawEditableText(canvas, box, ed.buffer, ed.caretIndex, ed.selectAll, true, ph, pal, 0.78f)
            ctx.addClick(box, UiClickLayer.PROFILE_POPOVER, onLeft = {}, keepsActiveTextEdit = true)
            controller.newProfileError?.let { err ->
                val eClip = UiTextUtils.truncate(err, pop.w - 16) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(eClip, (pop.x + 10).toFloat(), (box.bottom + 4).toFloat(), 0xFFF85149.toInt(), 0.72f, shadow = false, family = UiFontFamily.MEDIUM)
            }
        } else {
            val halfW = (pop.w - 22) / 2
            val newBtn = UiRect(pop.x + 8, footY + 2, halfW, 22)
            val impBtn = UiRect(newBtn.right + 6, footY + 2, pop.w - 16 - halfW - 6, 22)
            UiDrawPrimitives.drawActionButton(canvas, newBtn, "New Profile", pal.inputBg, pal.borderSubtle, pal.textPrimary, 5f, 0.74f, icon = UiIcon.PLUS)
            ctx.addClick(newBtn, UiClickLayer.PROFILE_POPOVER, onLeft = { controller.beginNewProfileEdit() }, keepsActiveTextEdit = true)
            UiDrawPrimitives.drawActionButton(canvas, impBtn, "Import", pal.inputBg, pal.borderSubtle, pal.textSecondary, 5f, 0.74f, icon = UiIcon.IMPORT)
            ctx.addClick(impBtn, UiClickLayer.PROFILE_POPOVER, onLeft = { controller.beginImportProfileEdit() }, keepsActiveTextEdit = true)
        }
    }

    private fun renderProviderPopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, popover: ProviderSwapPopover) {
        val pal = ctx.palette
        val w = 210
        val rowH = 28
        val h = 24 + popover.options.size * rowH + 8
        val x = popover.anchorX.coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val y = popover.anchorY.coerceIn(8, (ctx.viewportHeight - h - 8).coerceAtLeast(8))
        val r = UiRect(x, y, w, h)
        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, pal.popoverBg, pal.borderStrong)
        ctx.addClick(r, UiClickLayer.PROVIDER_POPOVER, onLeft = {})
        canvas.drawFontText("SELECT PROVIDER", (r.x + 10).toFloat(), (r.y + 7).toFloat(), pal.textMuted, 0.72f, shadow = false, family = UiFontFamily.SEMIBOLD)
        var ry = r.y + 22
        for (opt in popover.options) {
            val or = UiRect(r.x + 6, ry, r.w - 12, rowH - 2)
            val hov = ctx.hoveredInLayer(or, UiClickLayer.PROVIDER_POPOVER)
            UiDrawPrimitives.fillRoundedRect(canvas, or.x.toFloat(), or.y.toFloat(), or.w.toFloat(), or.h.toFloat(), 5f, if (opt.active) pal.accentSoft else if (hov) pal.cardHoverBg else 0x00000000)
            canvas.drawFontText(opt.displayName, (or.x + 8).toFloat(), (or.y + 7).toFloat(), if (opt.active) pal.textPrimary else pal.textSecondary, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)
            val tag = if (opt.active) "Active" else if (opt.installed) opt.version else "+ Get"
            UiDrawPrimitives.drawMonoText(canvas, tag, (or.right - canvas.measureFontText(tag, 0.72f, UiFontFamily.MONO) - 8).toFloat(), (or.y + 8).toFloat(), if (opt.active) pal.accent else pal.textMuted, 0.72f)
            ctx.addClick(or, UiClickLayer.PROVIDER_POPOVER, onLeft = {
                val rel = ctx.controller.selectProviderOption(opt)
                if (rel != null) ctx.modalController.openInstallPrompt(rel, popover.canonicalSlotId)
                else ctx.controller.showToast("Switched provider to ${opt.displayName}")
            })
            ry += rowH
        }
    }

    private fun renderDropdownPopover(ctx: ClickGuiFrameContext, canvas: UiCanvas, pop: DropdownPopoverState) {
        val pal = ctx.palette
        val rowH = 22
        val maxListH = (ctx.viewportHeight - 32).coerceIn(44, 176)
        val totalListH = pop.field.options.size * rowH
        val listH = min(totalListH, maxListH)
        val w = pop.width.coerceIn(96, ctx.viewportWidth - 16)
        val h = listH + 8
        val x = pop.anchorX.coerceIn(8, (ctx.viewportWidth - w - 8).coerceAtLeast(8))
        val y = pop.anchorY.coerceIn(8, (ctx.viewportHeight - h - 8).coerceAtLeast(8))
        val r = UiRect(x, y, w, h)
        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, pal.popoverBg, pal.borderStrong)
        ctx.addClick(r, UiClickLayer.DROPDOWN_POPOVER, onLeft = {})

        val current = ctx.controller.runtime.getFeatureConfig(pop.moduleId, pop.featureId)?.getString(pop.field.key, pop.field.defaultValue)
        pop.maxScroll = (totalListH - listH).coerceAtLeast(0)
        pop.scrollOffset = pop.scrollOffset.coerceIn(0, pop.maxScroll)
        ctx.addScroll(r, UiClickLayer.DROPDOWN_POPOVER) { d ->
            pop.scrollOffset = (pop.scrollOffset + (-d * 20).roundToInt()).coerceIn(0, pop.maxScroll)
            true
        }
        canvas.pushScissor(r.x + 2, r.y + 4, r.w - 4, listH)
        try {
            var ry = r.y + 4 - pop.scrollOffset
            for (opt in pop.field.options) {
                val or = UiRect(r.x + 4, ry, r.w - 8, rowH - 2)
                if (or.bottom > r.y + 4 && or.y < r.y + 4 + listH) {
                    val sel = opt == current
                    val hov = ctx.hoveredInLayer(or, UiClickLayer.DROPDOWN_POPOVER)
                    if (sel || hov) {
                        UiDrawPrimitives.fillRoundedRect(canvas, or.x.toFloat(), or.y.toFloat(), or.w.toFloat(), or.h.toFloat(), 4f, if (sel) pal.accentSoft else pal.cardHoverBg)
                    }
                    val clip = UiTextUtils.truncate(opt, or.w - 16) { canvas.measureFontText(it, 0.80f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(clip, (or.x + 7).toFloat(), (or.y + 5).toFloat(), if (sel) pal.accent else pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.MEDIUM)
                    ctx.addClick(or, UiClickLayer.DROPDOWN_POPOVER, onLeft = { ctx.controller.selectDropdownOption(opt) })
                }
                ry += rowH
            }
        } finally {
            canvas.popScissor()
        }
    }

    // =========================================================================
    // GLOBAL `Ctrl+K` COMMAND PALETTE
    // =========================================================================

    private fun renderCommandPalette(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        // Deep dimming scrim isolates Command Palette cleanly from bright controls underneath
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x8204060D.toInt())

        val entries = controller.commandPaletteItems(ctx.onOpenHudEditor, ctx.devController)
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
        // Register scrim dismiss FIRST, then box swallow, then individual palette items on top!
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.SECURITY_MODAL, onLeft = { controller.closeCommandPalette() })
        ctx.addClick(box, UiClickLayer.SECURITY_MODAL, onLeft = {})

        // Search input header
        UiDrawPrimitives.drawIcon(canvas, UiIcon.COMMAND, box.x + 12f, box.y + 13f, 13f, pal.accent)
        val inputRect = UiRect(box.x + 30, box.y + 6, box.w - 66, 26)
        ClickGuiLayoutMath.drawEditableText(
            canvas, inputRect, controller.commandPaletteQuery, controller.commandPaletteCaret.clamp(controller.commandPaletteQuery),
            controller.commandPaletteCaret.selectAll, true, "Jump to features, settings, profiles, actions...", pal, 0.90f, UiFontFamily.MEDIUM,
        )
        val escChip = UiRect(box.right - 34, box.y + 10, 24, 16)
        UiDrawPrimitives.fillRoundedRect(canvas, escChip.x.toFloat(), escChip.y.toFloat(), escChip.w.toFloat(), escChip.h.toFloat(), 4f, pal.inputBg)
        UiDrawPrimitives.drawMonoText(canvas, "Esc", escChip.x + 4.5f, escChip.y + 4f, pal.textMuted, 0.68f)
        ctx.addClick(escChip, UiClickLayer.SECURITY_MODAL, onLeft = { controller.closeCommandPalette() })

        UiDrawPrimitives.drawHorizontalDivider(canvas, box.x + 1, box.y + 38, box.w - 2, pal.borderSubtle)

        val listY = box.y + 42
        if (entries.isEmpty()) {
            canvas.drawFontText("No commands or features match \"${controller.commandPaletteQuery}\"", (box.x + 14).toFloat(), (listY + 10).toFloat(), pal.textMuted, 0.82f, shadow = false, family = UiFontFamily.REGULAR)
        } else {
            val selIdx = controller.commandPaletteSelectedIdx.coerceIn(0, entries.lastIndex)
            val startIdx = (selIdx - maxVisible + 1).coerceAtLeast(0)
            for (vi in 0 until maxVisible) {
                val ei = startIdx + vi
                val entry = entries.getOrNull(ei) ?: break
                val r = UiRect(box.x + 6, listY + vi * rowH, box.w - 12, rowH - 2)
                val selected = ei == selIdx
                val hov = ctx.hoveredInLayer(r, UiClickLayer.SECURITY_MODAL)
                if (selected || hov) {
                    UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, if (selected) pal.accentSoft else pal.cardHoverBg)
                }
                if (selected) UiDrawPrimitives.drawAccentBar(canvas, (r.x + 1).toFloat(), (r.y + 5).toFloat(), 2.5f, (r.h - 10).toFloat(), pal.accent)
                UiDrawPrimitives.drawIcon(canvas, entry.icon, r.x + 9f, r.y + 8f, 11f, entry.accentArgb ?: if (selected) pal.accent else pal.textMuted)
                val showStatePill = entry.badge == "ON"
                val rightReserve = if (showStatePill) {
                    val bw = canvas.measureFontText("ON", 0.68f, UiFontFamily.MONO) + 10
                    val br = UiRect(r.right - bw - 6, r.y + 7, bw, 14)
                    UiDrawPrimitives.fillRoundedRect(canvas, br.x.toFloat(), br.y.toFloat(), br.w.toFloat(), br.h.toFloat(), 3.5f, 0x243FB950)
                    UiDrawPrimitives.drawMonoText(canvas, "ON", br.x + 5f, br.y + 3f, 0xFF3FB950.toInt(), 0.68f)
                    bw + 14
                } else {
                    10
                }

                val maxTitleW = (r.w - 26 - rightReserve).coerceAtLeast(48)
                val tClip = UiTextUtils.truncate(entry.title, maxTitleW) { canvas.measureFontText(it, 0.84f, UiFontFamily.SEMIBOLD) }
                canvas.drawFontText(tClip, (r.x + 26).toFloat(), (r.y + 4).toFloat(), pal.textPrimary, 0.84f, shadow = false, family = UiFontFamily.SEMIBOLD)
                val sClip = UiTextUtils.truncate(entry.subtitle, maxTitleW) { canvas.measureFontText(it, 0.72f, UiFontFamily.REGULAR) }
                canvas.drawFontText(sClip, (r.x + 26).toFloat(), (r.y + 16).toFloat(), pal.textMuted, 0.72f, shadow = false, family = UiFontFamily.REGULAR)

                ctx.addClick(r, UiClickLayer.SECURITY_MODAL, onLeft = { entry.onExecute() })
            }
        }

        // Bottom hints rendered with crisp styled keycaps matching ESC
        val footY = box.bottom - 18
        var fx = box.x + 12
        val hints = listOf("Up/Dn" to "navigate", "Enter" to "execute", "Esc" to "close")
        for ((cap, desc) in hints) {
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
    // RESPONSIVE SECURITY & ALPHA MIXIN MODALS (320x240 SAFE!)
    // =========================================================================

    private fun renderSecurityModal(ctx: ClickGuiFrameContext, canvas: UiCanvas, modal: ActiveSecurityModal) {
        val pal = ctx.palette
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x8804060D.toInt())
        val r = ctx.modalController.computeBounds(ctx.viewportWidth, ctx.viewportHeight)
        val innerX = r.x + 14
        val innerW = (r.w - 28).coerceAtLeast(120)

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 10f, offsetY = 6f, spread = 14f, maxAlpha = 0xAA)
        val borderCol = if (modal is ActiveSecurityModal.AlphaMixinWarning) 0xCCF59E0B.toInt() else pal.borderStrong
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 10f, pal.popoverBg, borderCol, sheenAlpha = 0x10, rimAlpha = 0x22)
        ctx.addClick(r, UiClickLayer.SECURITY_MODAL, onLeft = {})

        when (modal) {
            is ActiveSecurityModal.StandardPermissionPrompt -> {
                var y = r.y + 14
                UiDrawPrimitives.drawIcon(canvas, UiIcon.SHIELD_CHECK, innerX.toFloat(), y.toFloat(), 13f, pal.accent)
                val stdTitleClip = UiTextUtils.truncate("Install ${modal.release.manifest.name}", innerW - 20) { canvas.measureFontText(it, 0.96f, UiFontFamily.SEMIBOLD) }
                canvas.drawFontText(stdTitleClip, (innerX + 18).toFloat(), y.toFloat(), pal.textPrimary, 0.96f, shadow = false, family = UiFontFamily.SEMIBOLD)
                y += 17
                val subClip = UiTextUtils.truncate("Verified for Raijin sandbox · review declared permissions", innerW) { canvas.measureFontText(it, 0.74f, UiFontFamily.REGULAR) }
                canvas.drawFontText(subClip, innerX.toFloat(), y.toFloat(), pal.textMuted, 0.74f, shadow = false, family = UiFontFamily.REGULAR)
                y += 16
                val rows = listOf(
                    "HTTP Domains" to modal.networkSummary,
                    "WebSocket" to modal.websocketSummary,
                    "Chat" to modal.chatSummary,
                    "Clipboard" to modal.clipboardSummary,
                )
                for ((k, v) in rows) {
                    if (y + 18 > r.bottom - 38) break
                    canvas.drawFontText(k, innerX.toFloat(), y.toFloat(), pal.textMuted, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
                    val clip = UiTextUtils.truncate(v, (innerW - 88).coerceAtLeast(48)) { canvas.measureFontText(it, 0.78f, UiFontFamily.MONO) }
                    UiDrawPrimitives.drawMonoText(canvas, clip, (innerX + 86).toFloat(), y.toFloat(), pal.textPrimary, 0.78f)
                    y += 18
                }
                val btnY = r.bottom - 30
                val cancelR = UiRect(r.right - 166, btnY, 64, 22)
                val okR = UiRect(r.right - 96, btnY, 82, 22)
                UiDrawPrimitives.drawActionButton(canvas, cancelR, "Cancel", pal.inputBg, pal.borderSubtle, pal.textSecondary, 5f, 0.78f)
                UiDrawPrimitives.drawAccessibleAccentButton(canvas, okR, "Approve", pal.accent, ctx.hoveredInLayer(okR, UiClickLayer.SECURITY_MODAL), 5f, 0.78f)
                ctx.addClick(cancelR, UiClickLayer.SECURITY_MODAL, onLeft = { ctx.modalController.dismiss() })
                ctx.addClick(okR, UiClickLayer.SECURITY_MODAL, onLeft = {
                    val rel = modal.release
                    val reqFeat = modal.requestedFeatureId
                    ctx.modalController.dismiss()
                    ctx.onInstallRelease(rel, reqFeat)
                })
            }

            is ActiveSecurityModal.AlphaMixinWarning -> {
                // Top-to-bottom dynamic flow so body text and `lastError` NEVER collide even at 220px height!
                val compact = r.h < 236
                var y = r.y + (if (compact) 10 else 14)
                UiDrawPrimitives.drawIcon(canvas, UiIcon.WARNING, innerX.toFloat(), y.toFloat(), 13f, 0xFFF59E0B.toInt())
                val titleClip = UiTextUtils.truncate("Unsafe Alpha Mixin: ${modal.release.manifest.name}", innerW - 20) { canvas.measureFontText(it, 0.92f, UiFontFamily.SEMIBOLD) }
                canvas.drawFontText(titleClip, (innerX + 18).toFloat(), y.toFloat(), 0xFFFDE68A.toInt(), 0.92f, shadow = false, family = UiFontFamily.SEMIBOLD)
                y += (if (compact) 18 else 22)

                val btnY = r.bottom - (if (compact) 28 else 32)
                val checkY = btnY - (if (compact) 22 else 26)
                val errReserve = if (modal.lastError != null) 22 else 0
                val textBudgetH = (checkY - errReserve - y - 4).coerceAtLeast(24)
                val lineH = 12
                val maxLines = (textBudgetH / lineH).coerceIn(2, 5)
                val warnLines = UiTextUtils.wrapLines(
                    "This Alpha module uses raw Mixins pinned to MC ${modal.targetMcVersion} and bypasses Raijin's bytecode sandbox. Only install from authors you trust.",
                    innerW,
                    { canvas.measureFontText(it, 0.76f, UiFontFamily.REGULAR) },
                    maxLines = maxLines,
                )
                for (l in warnLines) {
                    canvas.drawFontText(l, innerX.toFloat(), y.toFloat(), pal.textSecondary, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
                    y += lineH
                }

                modal.lastError?.let { err ->
                    val errY = (y + 4).coerceAtMost(checkY - 20)
                    val errRect = UiRect(innerX, errY, innerW, 18)
                    UiDrawPrimitives.fillRoundedRect(canvas, errRect.x.toFloat(), errRect.y.toFloat(), errRect.w.toFloat(), errRect.h.toFloat(), 4f, 0x44F85149)
                    val eClip = UiTextUtils.truncate(err, innerW - 12) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(eClip, (errRect.x + 6).toFloat(), (errRect.y + 5).toFloat(), 0xFFFCA5A5.toInt(), 0.72f, shadow = false, family = UiFontFamily.MEDIUM)
                }

                val checkR = UiRect(innerX, checkY, innerW, 18)
                UiDrawPrimitives.fillRoundedRect(canvas, innerX.toFloat(), (checkY + 3).toFloat(), 12f, 12f, 3f, if (modal.riskAcknowledged) 0xFFF59E0B.toInt() else pal.inputBg)
                if (modal.riskAcknowledged) UiDrawPrimitives.drawIcon(canvas, UiIcon.CHECK, innerX + 1.5f, checkY + 4.5f, 9f, 0xFF090D16.toInt())
                else UiDrawPrimitives.strokeRoundedRect(canvas, innerX.toFloat(), (checkY + 3).toFloat(), 12f, 12f, 3f, pal.borderStrong)
                val ackClip = UiTextUtils.truncate("Bypasses Raijin sandbox — I understand the risk", innerW - 20) { canvas.measureFontText(it, 0.76f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(ackClip, (innerX + 18).toFloat(), (checkY + 4).toFloat(), pal.textPrimary, 0.76f, shadow = false, family = UiFontFamily.MEDIUM)
                ctx.addClick(checkR, UiClickLayer.SECURITY_MODAL, onLeft = { ctx.modalController.toggleAlphaRiskCheckbox() })

                val cancelR = UiRect(r.right - 166, btnY, 64, 22)
                val instR = UiRect(r.right - 96, btnY, 82, 22)
                UiDrawPrimitives.drawActionButton(canvas, cancelR, "Cancel", pal.inputBg, pal.borderSubtle, pal.textSecondary, 5f, 0.78f)
                UiDrawPrimitives.drawAccessibleAccentButton(canvas, instR, "Install", 0xFFF59E0B.toInt(), ctx.hoveredInLayer(instR, UiClickLayer.SECURITY_MODAL), 5f, 0.78f)
                ctx.addClick(cancelR, UiClickLayer.SECURITY_MODAL, onLeft = { ctx.modalController.dismiss() })
                ctx.addClick(instR, UiClickLayer.SECURITY_MODAL, onLeft = {
                    val decision = ctx.modalController.confirmAlphaInstall(ctx.controller.runtime.unsafeAlphaEnabled)
                    if (decision.allowed) ctx.onInstallRelease(modal.release, null)
                })
            }
        }
    }

    // =========================================================================
    // BOTTOM-RIGHT TOAST QUEUE (WITH OPTIONAL 1-CLICK UNDO)
    // =========================================================================

    private fun renderToasts(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val toasts = ctx.controller.activeToasts()
        if (toasts.isEmpty()) return
        val pal = ctx.palette
        // Anchor non-blocking toast pills bottom-center so they never cover right-hand Theme toggles or bottom-right cards
        var y = ctx.viewportHeight - 10
        for (toast in toasts.asReversed()) {
            val undoW = if (toast.onUndo != null && toast.undoLabel != null) 44 else 0
            val msgW = canvas.measureFontText(toast.message, 0.80f, UiFontFamily.MEDIUM)
            val w = (msgW + undoW + 30).coerceIn(132, min(320, ctx.viewportWidth - 20))
            val h = 24
            y -= h
            val r = UiRect(((ctx.viewportWidth - w) / 2).coerceAtLeast(10), y, w, h)
            UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, offsetY = 4f, spread = 8f, maxAlpha = 0x80)
            UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, pal.popoverBg, pal.borderStrong)
            UiDrawPrimitives.drawAccentBar(canvas, (r.x + 2).toFloat(), (r.y + 5).toFloat(), 2.5f, (r.h - 10).toFloat(), toast.accentArgb)
            val maxMsgW = (r.w - undoW - 22).coerceAtLeast(48)
            val clip = UiTextUtils.truncate(toast.message, maxMsgW) { canvas.measureFontText(it, 0.80f, UiFontFamily.MEDIUM) }
            canvas.drawFontText(clip, (r.x + 10).toFloat(), r.y + (h - canvas.lineHeight(0.80f)) / 2f, pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.MEDIUM)
            if (toast.onUndo != null && toast.undoLabel != null) {
                val uRect = UiRect(r.right - undoW - 4, r.y + 4, undoW, 18)
                UiDrawPrimitives.drawActionButton(canvas, uRect, toast.undoLabel, pal.accentSoft, pal.accentBorder, pal.accent, 4f, 0.74f, bold = true)
                ctx.addClick(uRect, ctx.activeLayer, onLeft = {
                    toast.onUndo.invoke()
                    ctx.controller.dismissToast(toast.id)
                })
            }
            y -= 6
        }
    }
}
