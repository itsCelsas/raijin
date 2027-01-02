package dev.skyblock.platform.fabric.ui

import dev.raijin.api.UnifiedFeature
import dev.raijin.api.UnifiedSetting
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Compact, flat inline setting controls rendered directly inside an expanded feature dropdown.
 */
internal object ClickGuiSettingRenderer {

    private const val SECTION_HEADER_H = 14
    private const val ROW_H = 18
    private const val SLIDER_ROW_H = 21
    private const val TEXT_ROW_H = 29
    private const val HUD_ROW_H = 20

    internal fun formatSliderValue(value: Double, step: Double, isInteger: Boolean, unitSuffix: String): String {
        if (isInteger) return "${value.roundToInt()}$unitSuffix"
        val absStep = kotlin.math.abs(step)
        val decimals = when {
            absStep >= 1.0 && kotlin.math.abs(value - value.roundToInt()) < 0.005 -> 0
            absStep >= 0.1 - 1e-6 && kotlin.math.abs(value * 10.0 - (value * 10.0).roundToInt()) < 0.02 -> 1
            else -> 2
        }
        val zeroEps = when (decimals) {
            0 -> 0.5
            1 -> 0.05
            else -> 0.005
        }
        val clean = if (kotlin.math.abs(value) < zeroEps) 0.0 else value
        return when (decimals) {
            0 -> "${clean.roundToInt()}$unitSuffix"
            1 -> String.format("%.1f%s", clean, unitSuffix)
            else -> String.format("%.2f%s", clean, unitSuffix)
        }
    }

    fun visibleSettingsFor(feature: UnifiedFeature): List<UnifiedSetting> {
        val out = mutableListOf<UnifiedSetting>()
        for (s in feature.settings()) {
            val vis = try {
                s.isVisible()
            } catch (_: Throwable) {
                true
            }
            if (vis) out.add(s)
        }
        return out
    }

    fun measureExpandedHeight(controller: ClickGuiController, feature: UnifiedFeature): Int {
        val visible = visibleSettingsFor(feature)
        if (visible.isEmpty()) return 20
        var total = 3
        var lastSection: String? = null
        for (s in visible) {
            val sec = s.section?.takeIf { it.isNotBlank() }
            if (sec != null && sec != lastSection) {
                total += SECTION_HEADER_H
                lastSection = sec
            }
            total += settingHeight(controller, feature, s)
        }
        return total + 3
    }

    fun settingHeight(controller: ClickGuiController, feature: UnifiedFeature, s: UnifiedSetting): Int = when (s) {
        is UnifiedSetting.NumberSlider, is UnifiedSetting.RangeSlider -> SLIDER_ROW_H
        is UnifiedSetting.TextInput -> TEXT_ROW_H
        is UnifiedSetting.HudControl -> HUD_ROW_H
        is UnifiedSetting.SectionHeader -> SECTION_HEADER_H + 1
        is UnifiedSetting.MultiCheckbox -> {
            val key = "${feature.qualifiedId}:${s.id}"
            if (controller.expandedMultiCheckboxes.contains(key)) ROW_H + s.options().size * 15 + 3 else ROW_H
        }
        is UnifiedSetting.ListEditor -> {
            val key = "${feature.qualifiedId}:${s.id}"
            if (controller.expandedListEditors.contains(key)) {
                ROW_H + s.getItems().size * 15 + (if (s.canEdit) 19 else 2) + 3
            } else ROW_H
        }
        is UnifiedSetting.MapEditor -> {
            val key = "${feature.qualifiedId}:${s.id}"
            if (controller.expandedMapEditors.contains(key)) {
                ROW_H + s.getEntries().size * 15 + (if (s.canEdit) 19 else 2) + 3
            } else ROW_H
        }
        else -> ROW_H
    }

    private fun clipHit(r: UiRect, clipTop: Int, clipBottom: Int): UiRect {
        val y0 = r.y.coerceAtLeast(clipTop)
        val y1 = r.bottom.coerceAtMost(clipBottom)
        return UiRect(r.x, y0, r.w, (y1 - y0).coerceAtLeast(0))
    }

    private fun drawCheckbox(canvas: UiCanvas, x: Int, y: Int, checked: Boolean, accent: Int, pal: RaijinPalette, hovered: Boolean = false) {
        val sz = 10f
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), sz, sz, 2.5f, if (checked) accent else if (hovered) pal.rowHoverBg else pal.inputBg)
        if (checked) {
            UiDrawPrimitives.drawCheckmark(canvas, x.toFloat(), y.toFloat(), sz, ColorMath.accessibleInkOn(accent))
        } else {
            UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), sz, sz, 2.5f, if (hovered) accent else pal.borderStrong)
        }
    }

    private fun drawSettingLabel(
        canvas: UiCanvas,
        text: String,
        query: String,
        x: Float,
        y: Float,
        maxWidth: Int,
        color: Int,
        accent: Int,
        scale: Float = 0.72f,
        family: UiFontFamily = UiFontFamily.REGULAR,
    ) {
        if (query.isNotEmpty() && text.contains(query, ignoreCase = true)) {
            UiDrawPrimitives.drawTextTruncatedHighlighted(
                canvas,
                text,
                query,
                x,
                y,
                maxWidth,
                color,
                accent,
                scale,
                bold = family == UiFontFamily.SEMIBOLD || family == UiFontFamily.BOLD,
            )
        } else {
            val clip = UiTextUtils.truncate(text, maxWidth) { canvas.measureFontText(it, scale, family) }
            canvas.drawFontText(clip, x, y, color, scale, shadow = false, family = family)
        }
    }

    fun renderExpandedSettings(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        panelId: String,
        feature: UnifiedFeature,
        x: Int,
        startY: Int,
        width: Int,
        clipTop: Int,
        clipBottom: Int,
        roundBottom: Boolean = false,
        hasFollowingRow: Boolean = false,
    ): Int {
        val pal = ctx.palette
        val controller = ctx.controller
        val visible = visibleSettingsFor(feature)
        val totalH = measureExpandedHeight(controller, feature)
        val controlAccent = pal.accent

        val containerTop = startY.coerceAtLeast(clipTop)
        val containerBot = (startY + totalH).coerceAtMost(clipBottom)
        if (containerBot > containerTop) {
            val containerH = containerBot - containerTop
            if (roundBottom && containerH >= 4) {
                UiDrawPrimitives.fillRoundedRect(
                    canvas,
                    x.toFloat(),
                    containerTop.toFloat(),
                    width.toFloat(),
                    containerH.toFloat(),
                    3f,
                    pal.dropdownBodyBg,
                    roundTop = false,
                    roundBottom = true,
                )
            } else {
                canvas.fillRect(x, containerTop, width, containerH, pal.dropdownBodyBg)
            }
            val guideTop = (startY + 2).coerceAtLeast(containerTop)
            val guideBot = (startY + totalH - 2).coerceAtMost(containerBot)
            if (guideBot > guideTop) {
                canvas.fillRect(x + 2, guideTop, 1, guideBot - guideTop, UiDrawPrimitives.multiplyAlpha(controlAccent, 0.36))
            }
            if (hasFollowingRow && startY + totalH - 1 in containerTop until containerBot) {
                canvas.fillRect(x + 2, startY + totalH - 1, (width - 4).coerceAtLeast(0), 1, pal.borderSubtle)
            }
        }

        if (visible.isEmpty()) {
            val emptyY = startY + 5
            if (emptyY + 12 > clipTop && emptyY < clipBottom) {
                canvas.drawFontText("No settings", (x + 8).toFloat(), emptyY.toFloat(), pal.textDisabled, 0.72f, shadow = false, family = UiFontFamily.REGULAR)
            }
            return totalH
        }

        var y = startY + 3
        val innerX = x + 6
        val innerW = (width - 10).coerceAtLeast(60)
        var lastSection: String? = null

        for (setting in visible) {
            val sec = setting.section?.takeIf { it.isNotBlank() }
            if (sec != null && sec != lastSection) {
                if (y + SECTION_HEADER_H > clipTop && y < clipBottom) {
                    val clip = UiTextUtils.truncate(sec, innerW) { canvas.measureFontText(it, 0.66f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(clip, (innerX + 1).toFloat(), (y + 3).toFloat(), pal.textMuted, 0.66f, shadow = false, family = UiFontFamily.MEDIUM)
                    canvas.fillRect(innerX, y + SECTION_HEADER_H - 1, innerW, 1, pal.borderSubtle)
                }
                y += SECTION_HEADER_H
                lastSection = sec
            }

            val rh = settingHeight(controller, feature, setting)
            if (y + rh > clipTop && y < clipBottom) {
                renderSettingRow(ctx, canvas, panelId, feature, setting, controlAccent, innerX, y, innerW, rh, clipTop, clipBottom)
            }
            y += rh
        }

        return totalH
    }

    private fun renderSettingRow(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        panelId: String,
        feature: UnifiedFeature,
        setting: UnifiedSetting,
        accent: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        clipTop: Int,
        clipBottom: Int,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        val q = controller.searchQuery.trim()
        val rowRect = UiRect(x, y, w, h)
        val hit = clipHit(rowRect, clipTop, clipBottom)
        val hovered = hit.h > 0 && ctx.hoveredInPanel(panelId, hit)
        val isCompound = setting is UnifiedSetting.MultiCheckbox || setting is UnifiedSetting.ListEditor || setting is UnifiedSetting.MapEditor

        if (hovered && setting !is UnifiedSetting.SectionHeader && !isCompound) {
            canvas.fillRect(x, y, w, h, 0x10FFFFFF)
        }

        fun maybeTooltip(triggerHovered: Boolean = hovered, anchorRect: UiRect = rowRect) {
            if (!triggerHovered) return
            val modified = try { setting.isModified() } catch (_: Throwable) { false }
            val hasDesc = setting.description.isNotBlank()
            if (!hasDesc && !modified) return
            ctx.requestTooltip(
                title = setting.name,
                subtitle = null,
                bodyLines = if (hasDesc) listOf(setting.description) else emptyList(),
                hint = if (modified) "R-Click to reset" else null,
                avoidRect = anchorRect,
            )
        }

        when (setting) {
            is UnifiedSetting.SectionHeader -> {
                val clip = UiTextUtils.truncate(setting.name, w) { canvas.measureFontText(it, 0.68f, UiFontFamily.SEMIBOLD) }
                canvas.drawFontText(clip, (x + 1).toFloat(), (y + 3).toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.SEMIBOLD)
                canvas.fillRect(x, y + h - 1, w, 1, pal.borderSubtle)
            }

            is UnifiedSetting.Toggle -> {
                val value = setting.get()
                val boxX = x + w - 12
                val boxY = y + (h - 10) / 2
                val labelMaxW = (boxX - x - 5).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.72f)) / 2f,
                    labelMaxW,
                    if (value || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                )
                drawCheckbox(canvas, boxX, boxY, value, accent, pal, hovered)
                if (hit.h > 0) {
                    ctx.addClick(hit, UiClickLayer.PANELS, onLeft = { setting.set(!value) }, onRight = { setting.reset() })
                }
                maybeTooltip()
            }

            is UnifiedSetting.DropdownGroup -> {
                val expanded = setting.isExpanded()
                if (!hovered) {
                    canvas.fillRect(x, y, w, h - 1, 0x09FFFFFF)
                }
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.72f)) / 2f,
                    (w - 16).coerceAtLeast(24),
                    if (expanded || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                    family = UiFontFamily.SEMIBOLD,
                )
                UiDrawPrimitives.drawChevron(canvas, (x + w - 7).toFloat(), (y + h / 2).toFloat(), expanded, if (expanded) accent else if (hovered) pal.textPrimary else pal.textMuted)
                canvas.fillRect(x + 1, y + h - 1, w - 2, 1, pal.borderSubtle)
                if (hit.h > 0) {
                    ctx.addClick(hit, UiClickLayer.PANELS, onLeft = { setting.setExpanded(!expanded) }, onRight = { setting.setExpanded(!expanded) })
                }
                maybeTooltip()
            }

            is UnifiedSetting.NumberSlider -> {
                val cur = setting.get()
                val ownerKey = "num:${feature.qualifiedId}:${setting.id}"
                val editing = controller.activeTextEdit?.ownerKey == ownerKey
                val draggingThis = (controller.activeDrag as? ActiveDragTarget.NumberSliderDrag)?.setting === setting
                val formatted = setting.formatValue?.invoke(cur) ?: formatSliderValue(cur, setting.step, setting.isInteger, setting.unitSuffix)
                val valW = (canvas.measureFontText(formatted, 0.68f, UiFontFamily.MONO) + 6).coerceIn(26, w / 2)
                val valRect = UiRect(x + w - valW - 1, y + 1, valW, 12)
                val valHit = clipHit(valRect, clipTop, clipBottom)
                val valHov = valHit.h > 0 && ctx.hoveredInPanel(panelId, valHit)
                val labelMaxW = (valRect.x - x - 4).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    (y + 2).toFloat(),
                    labelMaxW,
                    if (draggingThis || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                )

                if (editing) {
                    val ed = controller.activeTextEdit!!
                    UiDrawPrimitives.fillRoundedRect(canvas, valRect.x.toFloat(), valRect.y.toFloat(), valRect.w.toFloat(), valRect.h.toFloat(), 2.5f, pal.inputBg)
                    UiDrawPrimitives.strokeRoundedRect(canvas, valRect.x.toFloat(), valRect.y.toFloat(), valRect.w.toFloat(), valRect.h.toFloat(), 2.5f, accent)
                    ClickGuiLayoutMath.drawEditableText(canvas, valRect, ed.buffer, ed.caretIndex, ed.selectAll, true, "", pal, 0.68f, UiFontFamily.MONO, padLeft = 2, padRight = 2)
                } else {
                    if (valHov && !draggingThis) {
                        UiDrawPrimitives.fillRoundedRect(canvas, valRect.x.toFloat(), valRect.y.toFloat(), valRect.w.toFloat(), valRect.h.toFloat(), 2.5f, 0x1EFFFFFF)
                    }
                    val tw = canvas.measureFontText(formatted, 0.68f, UiFontFamily.MONO)
                    UiDrawPrimitives.drawMonoText(canvas, formatted, (valRect.right - tw - 2).toFloat(), (y + 2f), if (valHov || draggingThis) 0xFFFFFFFF.toInt() else pal.textPrimary, 0.68f)
                }

                // Clean slim flat slider bar with responsive tick handle
                val trackX = x + 2
                val trackW = (w - 4).coerceAtLeast(36)
                val trackY = y + h - 6
                val norm = ((cur - setting.min) / (setting.max - setting.min).coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
                val fillW = (trackW * norm).roundToInt().coerceIn(0, trackW)
                canvas.fillRect(trackX, trackY, trackW, 3, pal.borderSubtle)
                if (fillW > 0) canvas.fillRect(trackX, trackY, fillW, 3, accent)
                val handleW = if (draggingThis || (hovered && !valHov)) 3 else 2
                val handleX = (trackX + fillW - handleW / 2).coerceIn(trackX, trackX + trackW - handleW)
                canvas.fillRect(handleX, trackY - 2, handleW, 7, if (draggingThis) 0xFFFFFFFF.toInt() else 0xFFECECEF.toInt())

                if (hit.h > 0) {
                    ctx.addClick(hit, UiClickLayer.PANELS, onLeft = { controller.beginNumberSliderDrag(setting, trackX, trackW, ctx.mouseX.toDouble()) }, onRight = { setting.reset() })
                    if (valHit.h > 0) {
                        ctx.addClick(
                            valHit,
                            UiClickLayer.PANELS,
                            onLeft = {
                                val initStr = formatSliderValue(cur, setting.step, setting.isInteger, "")
                                controller.beginInlineTextEdit(ownerKey, initStr, 16) { raw ->
                                    raw.trim().toDoubleOrNull()?.let { parsed -> setting.set(parsed.coerceIn(setting.min, setting.max)) }
                                }
                                controller.selectAllTextEdit()
                            },
                            onRight = { setting.reset() },
                            keepsActiveTextEdit = editing,
                            cancelsActiveTextEditOnRight = true,
                        )
                    }
                }
                maybeTooltip()
            }

            is UnifiedSetting.RangeSlider -> {
                val lo = setting.getStart()
                val hi = setting.getEnd()
                val draggingThis = (controller.activeDrag as? ActiveDragTarget.RangeSliderDrag)?.setting === setting
                val rangeLabel = if (setting.isInteger) {
                    "${lo.roundToInt()}-${hi.roundToInt()}${setting.unitSuffix}"
                } else {
                    String.format("%.1f-%.1f%s", lo, hi, setting.unitSuffix)
                }
                val lw = canvas.measureFontText(rangeLabel, 0.66f, UiFontFamily.MONO)
                val labelMaxW = (w - lw - 8).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    (y + 2).toFloat(),
                    labelMaxW,
                    if (draggingThis || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                )
                UiDrawPrimitives.drawMonoText(canvas, rangeLabel, (x + w - lw - 2).toFloat(), (y + 2f), pal.textPrimary, 0.66f)

                val trackX = x + 2
                val trackW = (w - 4).coerceAtLeast(36)
                val trackY = y + h - 6
                val span = (setting.max - setting.min).coerceAtLeast(1e-9)
                val x1 = (trackX + (((lo - setting.min) / span).coerceIn(0.0, 1.0) * trackW).roundToInt()).coerceIn(trackX, trackX + trackW)
                val x2 = (trackX + (((hi - setting.min) / span).coerceIn(0.0, 1.0) * trackW).roundToInt()).coerceIn(x1, trackX + trackW)
                canvas.fillRect(trackX, trackY, trackW, 3, pal.borderSubtle)
                if (x2 > x1) {
                    canvas.fillRect(x1, trackY, (x2 - x1).coerceAtLeast(1), 3, accent)
                }
                val handleW = if (draggingThis || hovered) 3 else 2
                canvas.fillRect(x1.coerceIn(trackX, trackX + trackW - handleW), trackY - 2, handleW, 7, 0xFFECECEF.toInt())
                canvas.fillRect((x2 - 1).coerceIn(trackX, trackX + trackW - handleW), trackY - 2, handleW, 7, 0xFFECECEF.toInt())

                if (hit.h > 0) {
                    ctx.addClick(hit, UiClickLayer.PANELS, onLeft = { controller.beginRangeSliderDrag(setting, trackX, trackW, ctx.mouseX.toDouble()) }, onRight = { setting.reset() })
                }
                maybeTooltip()
            }

            is UnifiedSetting.Selector -> {
                val curOpt = setting.currentOption()
                val isOpen = controller.selectorPopover?.let { it.featureQualifiedId == feature.qualifiedId && it.setting === setting } == true
                val chipW = (canvas.measureFontText(curOpt, 0.68f, UiFontFamily.MEDIUM) + 18).coerceIn(38, (w * 0.56f).roundToInt())
                val chipRect = UiRect(x + w - chipW - 1, y + 2, chipW, h - 4)
                val labelMaxW = (chipRect.x - x - 5).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.72f)) / 2f,
                    labelMaxW,
                    if (isOpen || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                )

                UiDrawPrimitives.fillRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3f, if (hovered) pal.rowHoverBg else pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3f, if (isOpen) accent else if (hovered) pal.borderStrong else pal.borderSubtle)
                val optClip = UiTextUtils.truncate(curOpt, (chipRect.w - 16).coerceAtLeast(14)) { canvas.measureFontText(it, 0.68f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(optClip, (chipRect.x + 4).toFloat(), chipRect.y + (chipRect.h - canvas.lineHeight(0.68f)) / 2f, pal.textPrimary, 0.68f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawChevron(canvas, (chipRect.right - 6).toFloat(), chipRect.centerY.toFloat(), expanded = true, argb = if (isOpen) accent else if (hovered) pal.textSecondary else pal.textMuted)

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            if (isOpen) {
                                controller.selectorPopover = null
                            } else {
                                controller.closePopovers()
                                controller.selectorPopover = SelectorPopoverState(
                                    featureQualifiedId = feature.qualifiedId,
                                    setting = setting,
                                    anchorX = chipRect.x,
                                    anchorY = chipRect.bottom + 2,
                                    width = max(chipRect.w, 108),
                                    anchorTopY = chipRect.y - 2,
                                )
                            }
                        },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip()
            }

            is UnifiedSetting.Color -> {
                val argb = setting.getArgb()
                val isOpen = (controller.colorPickerPopover?.target as? ColorPickerTarget.SettingColor)?.let {
                    it.modId == feature.modId && it.featureId == feature.id && it.setting === setting
                } == true
                val swW = 20
                val swRect = UiRect(x + w - swW - 2, y + 3, swW, h - 6)
                val labelMaxW = (swRect.x - x - 5).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.72f)) / 2f,
                    labelMaxW,
                    if (isOpen || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                )

                if (setting.allowAlpha) canvas.drawAlphaChecker(swRect.x, swRect.y, swRect.w, swRect.h)
                UiDrawPrimitives.fillRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 2.5f, argb)
                UiDrawPrimitives.strokeRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 2.5f, if (isOpen) accent else if (hovered) 0xFFFFFFFF.toInt() else pal.borderStrong)

                if (hit.h > 0) {
                    ctx.addClick(hit, UiClickLayer.PANELS, onLeft = { controller.openColorPicker(feature.modId, feature.id, setting, swRect.right + 6, swRect.y, x - 6) }, onRight = { setting.reset() })
                }
                maybeTooltip()
            }

            is UnifiedSetting.ColorCode -> {
                val opt = setting.currentOption()
                val isOpen = controller.colorCodePopover?.let { it.featureQualifiedId == feature.qualifiedId && it.setting === setting } == true
                val chipW = 34
                val chipRect = UiRect(x + w - chipW - 2, y + 2, chipW, h - 4)
                val labelMaxW = (chipRect.x - x - 5).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.72f)) / 2f,
                    labelMaxW,
                    if (isOpen || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                )

                UiDrawPrimitives.fillRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 2.5f, if (hovered) pal.rowHoverBg else pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 2.5f, if (isOpen) accent else if (hovered) pal.borderStrong else pal.borderSubtle)
                UiDrawPrimitives.fillRoundedRect(canvas, (chipRect.x + 3).toFloat(), (chipRect.y + 3).toFloat(), 8f, 8f, 2f, opt.argb)
                UiDrawPrimitives.drawMonoText(canvas, opt.formattedTag, (chipRect.x + 14).toFloat(), chipRect.y + (chipRect.h - canvas.lineHeight(0.66f)) / 2f, pal.textPrimary, 0.66f)

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            if (isOpen) {
                                controller.colorCodePopover = null
                            } else {
                                controller.closePopovers()
                                controller.colorCodePopover = ColorCodePopoverState(feature.qualifiedId, setting, chipRect.right + 6, chipRect.y)
                            }
                        },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip()
            }

            is UnifiedSetting.Keybind -> {
                val kb = setting.getKeybind()
                val code = kb.encodedCode
                val isCapturing = controller.capturingKeybind?.let {
                    it.modId == feature.modId && it.featureId == feature.id && it.settingId == setting.id
                } == true
                val hasConflict = controller.conflictsForKeybind(feature.modId, feature.id, setting.id, code).isNotEmpty()
                val label = UiTextUtils.formatKeybindChipLabel(code)
                val chipW = (canvas.measureFontText(label, 0.66f, UiFontFamily.MONO) + 10).coerceIn(30, 60)
                val chipRect = UiRect(x + w - chipW - 1, y + 2, chipW, h - 4)
                val labelMaxW = (chipRect.x - x - 5).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.72f)) / 2f,
                    labelMaxW,
                    if (isCapturing || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                )

                UiDrawPrimitives.drawKeybindChip(canvas, chipRect, code, pal, hovered, capturing = isCapturing, conflict = hasConflict, textScale = 0.66f, compact = true)
                if (hit.h > 0) {
                    ctx.addClick(hit, UiClickLayer.PANELS, onLeft = { controller.beginSettingKeybindCapture(feature, setting) }, onRight = { setting.reset() })
                }
                maybeTooltip()
            }

            is UnifiedSetting.TextInput -> {
                val cur = setting.get()
                val ownerKey = "txt:${feature.qualifiedId}:${setting.id}"
                val editing = controller.activeTextEdit?.ownerKey == ownerKey
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    (y + 1).toFloat(),
                    w - 4,
                    if (editing || hovered) pal.textSecondary else pal.textMuted,
                    accent,
                    scale = 0.70f,
                )

                val box = UiRect(x + 1, y + 11, w - 2, 15)
                val boxHit = clipHit(box, clipTop, clipBottom)
                val boxHov = boxHit.h > 0 && ctx.hoveredInPanel(panelId, boxHit)
                UiDrawPrimitives.fillRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 3f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 3f, if (editing) accent else if (boxHov) pal.borderStrong else pal.borderSubtle)
                val ed = if (editing) controller.activeTextEdit else null
                ClickGuiLayoutMath.drawEditableText(canvas, box, ed?.buffer ?: cur, ed?.caretIndex ?: cur.length, ed?.selectAll == true, editing, setting.placeholder.ifBlank { "..." }, pal, 0.70f, padLeft = 4, padRight = 4)
                if (boxHit.h > 0) {
                    ctx.addClick(
                        boxHit,
                        UiClickLayer.PANELS,
                        onLeft = { controller.beginInlineTextEdit(ownerKey, cur, setting.maxLength) { setting.set(it) } },
                        onRight = { setting.reset() },
                        keepsActiveTextEdit = editing,
                        cancelsActiveTextEditOnRight = true,
                    )
                }
                maybeTooltip()
            }

            is UnifiedSetting.Action -> {
                val btnR = UiRect(x + 1, y + 2, w - 2, h - 4)
                UiDrawPrimitives.drawActionButton(
                    canvas,
                    btnR,
                    setting.buttonLabel,
                    if (hovered) pal.rowHoverBg else pal.inputBg,
                    if (hovered) pal.borderStrong else pal.borderSubtle,
                    if (hovered) pal.textPrimary else pal.textSecondary,
                    3f,
                    0.72f,
                )
                if (hit.h > 0) {
                    ctx.addClick(hit, UiClickLayer.PANELS, onLeft = { setting.invoke() })
                }
                maybeTooltip()
            }

            is UnifiedSetting.Sound -> {
                val pretty = setting.getPrettyName()
                val hasPicker = setting.availableSounds().isNotEmpty()
                val isOpen = controller.soundPopover?.let { it.featureQualifiedId == feature.qualifiedId && it.setting === setting } == true
                val chevReserve = if (hasPicker) 12 else 0
                val chipW = (canvas.measureFontText(pretty, 0.66f, UiFontFamily.REGULAR) + 12 + chevReserve).coerceIn(44, (w * 0.56f).roundToInt())
                val chipRect = UiRect(x + w - chipW - 1, y + 2, chipW, h - 4)
                val labelMaxW = (chipRect.x - x - 4).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.72f)) / 2f,
                    labelMaxW,
                    if (isOpen || hovered) pal.textPrimary else pal.textSecondary,
                    accent,
                )

                UiDrawPrimitives.fillRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3f, if (hovered) pal.rowHoverBg else pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3f, if (isOpen) accent else if (hovered) pal.borderStrong else pal.borderSubtle)
                val sClip = UiTextUtils.truncate(pretty, (chipRect.w - 8 - chevReserve).coerceAtLeast(14)) { canvas.measureFontText(it, 0.66f, UiFontFamily.REGULAR) }
                canvas.drawFontText(sClip, (chipRect.x + 4).toFloat(), chipRect.y + (chipRect.h - canvas.lineHeight(0.66f)) / 2f, pal.textPrimary, 0.66f, shadow = false, family = UiFontFamily.REGULAR)
                if (hasPicker) {
                    UiDrawPrimitives.drawChevron(canvas, (chipRect.right - 6).toFloat(), chipRect.centerY.toFloat(), expanded = true, argb = if (isOpen) accent else if (hovered) pal.textSecondary else pal.textMuted)
                }

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            if (hasPicker) {
                                if (isOpen) {
                                    controller.soundPopover = null
                                } else {
                                    controller.closePopovers()
                                    val available = setting.availableSounds()
                                    val curId = setting.getSoundId()
                                    val curIdx = available.indexOfFirst { it.id == curId }.coerceAtLeast(0)
                                    controller.soundPopover = SoundPopoverState(
                                        featureQualifiedId = feature.qualifiedId,
                                        setting = setting,
                                        anchorX = chipRect.x,
                                        anchorY = chipRect.bottom + 2,
                                        width = 160,
                                        anchorTopY = chipRect.y - 2,
                                        highlightedIndex = curIdx,
                                    )
                                }
                            } else {
                                setting.playPreview?.invoke() ?: ctx.onPlaySound(setting.getSoundId())
                            }
                        },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip()
            }

            is UnifiedSetting.HudControl -> {
                val hudOn = setting.isHudEnabled()
                val editW = if (setting.openHudEditor != null) 30 else 0
                val togW = if (setting.isToggleable) 10 else 0
                val rightReserve = editW + (if (editW > 0 && togW > 0) 6 else 0) + togW + 4
                val labelMaxW = (w - rightReserve - 4).coerceAtLeast(24)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.72f)) / 2f,
                    labelMaxW,
                    pal.textPrimary,
                    accent,
                )

                var rx = x + w - 2
                if (setting.isToggleable) {
                    val tr = UiRect(rx - 10, y + (h - 10) / 2, 10, 10)
                    val tHit = clipHit(tr, clipTop, clipBottom)
                    val tHov = tHit.h > 0 && ctx.hoveredInPanel(panelId, tHit)
                    drawCheckbox(canvas, tr.x, tr.y, hudOn, accent, pal, tHov)
                    if (tHit.h > 0) ctx.addClick(tHit, UiClickLayer.PANELS, onLeft = { setting.setHudEnabled(!hudOn) }, onRight = { setting.reset() })
                    rx = tr.x - 5
                }
                val openHudFn = setting.openHudEditor
                if (openHudFn != null) {
                    val er = UiRect(rx - editW, y + 3, editW, h - 6)
                    val eHit = clipHit(er, clipTop, clipBottom)
                    val eHov = eHit.h > 0 && ctx.hoveredInPanel(panelId, eHit)
                    UiDrawPrimitives.drawActionButton(canvas, er, "Edit", if (eHov) pal.rowHoverBg else pal.inputBg, if (eHov) pal.borderStrong else pal.borderSubtle, if (eHov) pal.textPrimary else pal.textSecondary, 2.5f, 0.66f)
                    if (eHit.h > 0) {
                        ctx.addClick(eHit, UiClickLayer.PANELS, onLeft = {
                            controller.saveAll()
                            openHudFn()
                        })
                    }
                }
                maybeTooltip()
            }

            is UnifiedSetting.MultiCheckbox -> {
                val key = "${feature.qualifiedId}:${setting.id}"
                val expanded = controller.expandedMultiCheckboxes.contains(key)
                val opts = setting.options()
                val checkedCount = opts.count { setting.isChecked(it) }
                val headR = UiRect(x, y, w, ROW_H)
                val headHit = clipHit(headR, clipTop, clipBottom)
                val headHov = headHit.h > 0 && ctx.hoveredInPanel(panelId, headHit)
                if (headHov) {
                    canvas.fillRect(headR.x, headR.y, headR.w, headR.h, 0x10FFFFFF)
                }
                val badge = "$checkedCount/${opts.size}"
                val bw = canvas.measureFontText(badge, 0.66f, UiFontFamily.MONO)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (ROW_H - canvas.lineHeight(0.72f)) / 2f,
                    (w - bw - 18).coerceAtLeast(24),
                    if (headHov) pal.textPrimary else pal.textSecondary,
                    accent,
                )
                UiDrawPrimitives.drawMonoText(canvas, badge, (x + w - bw - 13).toFloat(), y + (ROW_H - canvas.lineHeight(0.66f)) / 2f, pal.textMuted, 0.66f)
                UiDrawPrimitives.drawChevron(canvas, (x + w - 7).toFloat(), (y + ROW_H / 2).toFloat(), expanded, if (expanded) accent else pal.textMuted)
                if (headHit.h > 0) {
                    ctx.addClick(
                        headHit,
                        UiClickLayer.PANELS,
                        onLeft = { if (expanded) controller.expandedMultiCheckboxes.remove(key) else controller.expandedMultiCheckboxes.add(key) },
                        onRight = { setting.reset() },
                    )
                }
                if (expanded) {
                    var oy = y + ROW_H + 1
                    for (opt in opts) {
                        val or = UiRect(x + 4, oy, w - 6, 14)
                        val oHit = clipHit(or, clipTop, clipBottom)
                        if (oHit.h > 0) {
                            val oHov = ctx.hoveredInPanel(panelId, oHit)
                            if (oHov) {
                                canvas.fillRect(or.x, or.y, or.w, or.h, 0x10FFFFFF)
                            }
                            val on = setting.isChecked(opt)
                            drawCheckbox(canvas, or.x + 1, or.y + 2, on, accent, pal, oHov)
                            val oClip = UiTextUtils.truncate(opt, or.w - 15) { canvas.measureFontText(it, 0.68f, UiFontFamily.REGULAR) }
                            canvas.drawFontText(oClip, (or.x + 14).toFloat(), or.y + (or.h - canvas.lineHeight(0.68f)) / 2f, if (on || oHov) pal.textPrimary else pal.textSecondary, 0.68f, shadow = false, family = UiFontFamily.REGULAR)
                            ctx.addClick(oHit, UiClickLayer.PANELS, onLeft = { setting.setChecked(opt, !on) })
                        }
                        oy += 15
                    }
                }
                maybeTooltip(headHov, headR)
            }

            is UnifiedSetting.ListEditor -> {
                val key = "${feature.qualifiedId}:${setting.id}"
                val expanded = controller.expandedListEditors.contains(key)
                val items = setting.getItems()
                val headR = UiRect(x, y, w, ROW_H)
                val headHit = clipHit(headR, clipTop, clipBottom)
                val headHov = headHit.h > 0 && ctx.hoveredInPanel(panelId, headHit)
                if (headHov) {
                    canvas.fillRect(headR.x, headR.y, headR.w, headR.h, 0x10FFFFFF)
                }
                val badge = "${items.size}"
                val bw = canvas.measureFontText(badge, 0.66f, UiFontFamily.MONO)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (ROW_H - canvas.lineHeight(0.72f)) / 2f,
                    (w - bw - 18).coerceAtLeast(24),
                    if (headHov) pal.textPrimary else pal.textSecondary,
                    accent,
                )
                UiDrawPrimitives.drawMonoText(canvas, badge, (x + w - bw - 13).toFloat(), y + (ROW_H - canvas.lineHeight(0.66f)) / 2f, pal.textMuted, 0.66f)
                UiDrawPrimitives.drawChevron(canvas, (x + w - 7).toFloat(), (y + ROW_H / 2).toFloat(), expanded, if (expanded) accent else pal.textMuted)
                if (headHit.h > 0) {
                    ctx.addClick(headHit, UiClickLayer.PANELS, onLeft = { if (expanded) controller.expandedListEditors.remove(key) else controller.expandedListEditors.add(key) })
                }
                if (expanded) {
                    var iy = y + ROW_H + 1
                    for ((idx, item) in items.withIndex()) {
                        val ir = UiRect(x + 4, iy, w - 6, 14)
                        val iHit = clipHit(ir, clipTop, clipBottom)
                        if (iHit.h > 0) {
                            canvas.fillRect(ir.x, ir.y, ir.w, ir.h, if (ctx.hoveredInPanel(panelId, iHit)) pal.rowHoverBg else pal.inputBg)
                            val ic = UiTextUtils.truncate(item, ir.w - 14) { canvas.measureFontText(it, 0.68f, UiFontFamily.REGULAR) }
                            canvas.drawFontText(ic, (ir.x + 4).toFloat(), ir.y + (ir.h - canvas.lineHeight(0.68f)) / 2f, pal.textSecondary, 0.68f, shadow = false, family = UiFontFamily.REGULAR)
                            if (setting.canEdit) {
                                val delR = UiRect(ir.right - 12, ir.y + 1, 11, 12)
                                val dHit = clipHit(delR, clipTop, clipBottom)
                                val dHov = dHit.h > 0 && ctx.hoveredInPanel(panelId, dHit)
                                if (dHov) {
                                    UiDrawPrimitives.fillRoundedRect(canvas, delR.x.toFloat(), delR.y.toFloat(), delR.w.toFloat(), delR.h.toFloat(), 2f, 0x33E06C75)
                                }
                                UiDrawPrimitives.drawCloseIcon(canvas, delR.centerX.toFloat(), delR.centerY.toFloat(), 2.5f, if (dHov) 0xFFFFFFFF.toInt() else 0xFFE06C75.toInt())
                                if (dHit.h > 0) {
                                    ctx.addClick(dHit, UiClickLayer.PANELS, onLeft = {
                                        val next = items.toMutableList().apply { removeAt(idx) }
                                        setting.setItems(next)
                                    })
                                }
                            }
                        }
                        iy += 15
                    }
                    if (setting.canEdit) {
                        val addKey = "listadd:$key"
                        val editing = controller.activeTextEdit?.ownerKey == addKey
                        val addR = UiRect(x + 4, iy + 1, w - 6, 15)
                        val aHit = clipHit(addR, clipTop, clipBottom)
                        if (aHit.h > 0) {
                            val aHov = ctx.hoveredInPanel(panelId, aHit)
                            UiDrawPrimitives.fillRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 2.5f, pal.inputBg)
                            UiDrawPrimitives.strokeRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 2.5f, if (editing) accent else if (aHov) pal.borderStrong else pal.borderSubtle)
                            val ed = if (editing) controller.activeTextEdit else null
                            ClickGuiLayoutMath.drawEditableText(canvas, addR, ed?.buffer ?: "", ed?.caretIndex ?: 0, ed?.selectAll == true, editing, "Add item...", pal, 0.68f, padLeft = 4, padRight = 4)
                            ctx.addClick(aHit, UiClickLayer.PANELS, onLeft = {
                                controller.beginInlineTextEdit(addKey, "", 128) { raw ->
                                    val t = raw.trim()
                                    if (t.isNotEmpty()) setting.setItems(setting.getItems() + t)
                                }
                            }, keepsActiveTextEdit = editing)
                        }
                    }
                }
                maybeTooltip(headHov, headR)
            }

            is UnifiedSetting.MapEditor -> {
                val key = "${feature.qualifiedId}:${setting.id}"
                val expanded = controller.expandedMapEditors.contains(key)
                val entries = setting.getEntries()
                val headR = UiRect(x, y, w, ROW_H)
                val headHit = clipHit(headR, clipTop, clipBottom)
                val headHov = headHit.h > 0 && ctx.hoveredInPanel(panelId, headHit)
                if (headHov) {
                    canvas.fillRect(headR.x, headR.y, headR.w, headR.h, 0x10FFFFFF)
                }
                val badge = "${entries.size}"
                val bw = canvas.measureFontText(badge, 0.66f, UiFontFamily.MONO)
                drawSettingLabel(
                    canvas,
                    setting.name,
                    q,
                    (x + 2).toFloat(),
                    y + (ROW_H - canvas.lineHeight(0.72f)) / 2f,
                    (w - bw - 18).coerceAtLeast(24),
                    if (headHov) pal.textPrimary else pal.textSecondary,
                    accent,
                )
                UiDrawPrimitives.drawMonoText(canvas, badge, (x + w - bw - 13).toFloat(), y + (ROW_H - canvas.lineHeight(0.66f)) / 2f, pal.textMuted, 0.66f)
                UiDrawPrimitives.drawChevron(canvas, (x + w - 7).toFloat(), (y + ROW_H / 2).toFloat(), expanded, if (expanded) accent else pal.textMuted)
                if (headHit.h > 0) {
                    ctx.addClick(headHit, UiClickLayer.PANELS, onLeft = { if (expanded) controller.expandedMapEditors.remove(key) else controller.expandedMapEditors.add(key) })
                }
                if (expanded) {
                    var iy = y + ROW_H + 1
                    for ((ek, ev) in entries) {
                        val ir = UiRect(x + 4, iy, w - 6, 14)
                        val iHit = clipHit(ir, clipTop, clipBottom)
                        if (iHit.h > 0) {
                            canvas.fillRect(ir.x, ir.y, ir.w, ir.h, if (ctx.hoveredInPanel(panelId, iHit)) pal.rowHoverBg else pal.inputBg)
                            val ic = UiTextUtils.truncate("$ek=$ev", ir.w - 14) { canvas.measureFontText(it, 0.66f, UiFontFamily.MONO) }
                            UiDrawPrimitives.drawMonoText(canvas, ic, (ir.x + 4).toFloat(), ir.y + (ir.h - canvas.lineHeight(0.66f)) / 2f, pal.textSecondary, 0.66f)
                            if (setting.canEdit) {
                                val delR = UiRect(ir.right - 12, ir.y + 1, 11, 12)
                                val dHit = clipHit(delR, clipTop, clipBottom)
                                val dHov = dHit.h > 0 && ctx.hoveredInPanel(panelId, dHit)
                                if (dHov) {
                                    UiDrawPrimitives.fillRoundedRect(canvas, delR.x.toFloat(), delR.y.toFloat(), delR.w.toFloat(), delR.h.toFloat(), 2f, 0x33E06C75)
                                }
                                UiDrawPrimitives.drawCloseIcon(canvas, delR.centerX.toFloat(), delR.centerY.toFloat(), 2.5f, if (dHov) 0xFFFFFFFF.toInt() else 0xFFE06C75.toInt())
                                if (dHit.h > 0) ctx.addClick(dHit, UiClickLayer.PANELS, onLeft = { setting.removeEntry(ek) })
                            }
                        }
                        iy += 15
                    }
                    if (setting.canEdit) {
                        val addKey = "mapadd:$key"
                        val editing = controller.activeTextEdit?.ownerKey == addKey
                        val addR = UiRect(x + 4, iy + 1, w - 6, 15)
                        val aHit = clipHit(addR, clipTop, clipBottom)
                        if (aHit.h > 0) {
                            val aHov = ctx.hoveredInPanel(panelId, aHit)
                            UiDrawPrimitives.fillRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 2.5f, pal.inputBg)
                            UiDrawPrimitives.strokeRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 2.5f, if (editing) accent else if (aHov) pal.borderStrong else pal.borderSubtle)
                            val ed = if (editing) controller.activeTextEdit else null
                            ClickGuiLayoutMath.drawEditableText(canvas, addR, ed?.buffer ?: "", ed?.caretIndex ?: 0, ed?.selectAll == true, editing, "key=value...", pal, 0.68f, padLeft = 4, padRight = 4)
                            ctx.addClick(aHit, UiClickLayer.PANELS, onLeft = {
                                controller.beginInlineTextEdit(addKey, "", 160) { raw ->
                                    val eq = raw.indexOf('=')
                                    if (eq > 0) {
                                        val k = raw.substring(0, eq).trim()
                                        val v = raw.substring(eq + 1).trim()
                                        if (k.isNotEmpty()) setting.setEntry(k, v)
                                    }
                                }
                            }, keepsActiveTextEdit = editing)
                        }
                    }
                }
                maybeTooltip(headHov, headR)
            }
        }
    }
}
