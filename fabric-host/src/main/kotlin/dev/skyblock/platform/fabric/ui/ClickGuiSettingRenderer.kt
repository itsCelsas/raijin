package dev.skyblock.platform.fabric.ui

import dev.raijin.api.UnifiedFeature
import dev.raijin.api.UnifiedSetting
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Compact, high-precision inline setting controls rendered directly inside an expanded
 * feature dropdown in a vertical category panel (`136..156px` wide).
 *
 * Covers the full setting surface of Odin, NoammAddons, and future public-API mods:
 * Toggle, NumberSlider, RangeSlider, Selector, DropdownGroup, MultiCheckbox, Color,
 * ColorCode, Keybind, TextInput, Action, Sound, HudControl, ListEditor, MapEditor, SectionHeader.
 */
internal object ClickGuiSettingRenderer {

    private const val SECTION_HEADER_H = 14
    private const val ROW_H = 19
    private const val SLIDER_ROW_H = 22
    private const val TEXT_ROW_H = 30
    private const val HUD_ROW_H = 21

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
        if (visible.isEmpty()) return 22
        var total = 4
        var lastSection: String? = null
        for (s in visible) {
            val sec = s.section?.takeIf { it.isNotBlank() }
            if (sec != null && sec != lastSection) {
                total += SECTION_HEADER_H
                lastSection = sec
            }
            total += settingHeight(controller, feature, s)
        }
        return total + 4
    }

    fun settingHeight(controller: ClickGuiController, feature: UnifiedFeature, s: UnifiedSetting): Int = when (s) {
        is UnifiedSetting.NumberSlider, is UnifiedSetting.RangeSlider -> SLIDER_ROW_H
        is UnifiedSetting.TextInput -> TEXT_ROW_H
        is UnifiedSetting.HudControl -> HUD_ROW_H
        is UnifiedSetting.SectionHeader -> SECTION_HEADER_H + 2
        is UnifiedSetting.MultiCheckbox -> {
            val key = "${feature.qualifiedId}:${s.id}"
            if (controller.expandedMultiCheckboxes.contains(key)) {
                ROW_H + s.options().size * 15 + 4
            } else {
                ROW_H
            }
        }
        is UnifiedSetting.ListEditor -> {
            val key = "${feature.qualifiedId}:${s.id}"
            if (controller.expandedListEditors.contains(key)) {
                val items = s.getItems()
                ROW_H + items.size * 15 + (if (s.canEdit) 20 else 2) + 4
            } else {
                ROW_H
            }
        }
        is UnifiedSetting.MapEditor -> {
            val key = "${feature.qualifiedId}:${s.id}"
            if (controller.expandedMapEditors.contains(key)) {
                val entries = s.getEntries()
                ROW_H + entries.size * 15 + (if (s.canEdit) 20 else 2) + 4
            } else {
                ROW_H
            }
        }
        else -> ROW_H
    }

    private fun clipHit(r: UiRect, clipTop: Int, clipBottom: Int): UiRect {
        val y0 = r.y.coerceAtLeast(clipTop)
        val y1 = r.bottom.coerceAtMost(clipBottom)
        return UiRect(r.x, y0, r.w, (y1 - y0).coerceAtLeast(0))
    }

    fun renderExpandedSettings(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        feature: UnifiedFeature,
        x: Int,
        startY: Int,
        width: Int,
        clipTop: Int,
        clipBottom: Int,
    ): Int {
        val pal = ctx.palette
        val controller = ctx.controller
        val visible = visibleSettingsFor(feature)
        val totalH = measureExpandedHeight(controller, feature)

        // Recessed dropdown container backdrop + subtle left accent rail
        val containerTop = startY.coerceAtLeast(clipTop)
        val containerBot = (startY + totalH).coerceAtMost(clipBottom)
        if (containerBot > containerTop) {
            canvas.fillRect(x, containerTop, width, containerBot - containerTop, pal.dropdownBodyBg)
            val railColor = UiDrawPrimitives.multiplyAlpha(0xFF000000.toInt() or (feature.modAccentRgb and 0x00FFFFFF), 0.72)
            canvas.fillRect(x + 2, containerTop, 2, containerBot - containerTop, railColor)
        }

        if (visible.isEmpty()) {
            val emptyY = startY + 6
            if (emptyY + 12 > clipTop && emptyY < clipBottom) {
                canvas.drawFontText("No settings", (x + 10).toFloat(), emptyY.toFloat(), pal.textDisabled, 0.72f, shadow = false, family = UiFontFamily.REGULAR)
            }
            return totalH
        }

        var y = startY + 3
        val innerX = x + 7
        val innerW = (width - 12).coerceAtLeast(60)
        var lastSection: String? = null

        for (setting in visible) {
            val sec = setting.section?.takeIf { it.isNotBlank() }
            if (sec != null && sec != lastSection) {
                if (y + SECTION_HEADER_H > clipTop && y < clipBottom) {
                    val clip = UiTextUtils.truncate(sec.uppercase(), innerW) { canvas.measureFontText(it, 0.64f, UiFontFamily.SEMIBOLD) }
                    canvas.drawFontText(clip, innerX.toFloat(), (y + 3).toFloat(), pal.textMuted, 0.64f, shadow = false, family = UiFontFamily.SEMIBOLD)
                    canvas.fillRect(innerX, y + SECTION_HEADER_H - 1, innerW, 1, pal.borderSubtle)
                }
                y += SECTION_HEADER_H
                lastSection = sec
            }

            val rh = settingHeight(controller, feature, setting)
            if (y + rh > clipTop && y < clipBottom) {
                renderSettingRow(ctx, canvas, feature, setting, innerX, y, innerW, rh, clipTop, clipBottom)
            }
            y += rh
        }

        return totalH
    }

    private fun renderSettingRow(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        feature: UnifiedFeature,
        setting: UnifiedSetting,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        clipTop: Int,
        clipBottom: Int,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        val rowRect = UiRect(x, y, w, h)
        val hit = clipHit(rowRect, clipTop, clipBottom)
        val hovered = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.PANELS)

        if (hovered && setting !is UnifiedSetting.SectionHeader) {
            UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), (h - 1).toFloat(), 4f, 0x16FFFFFF)
        }

        fun maybeTooltip(summary: String? = null) {
            if (!hovered) return
            if (setting.description.isBlank() && summary == null) return
            ctx.requestTooltip(
                title = setting.name,
                subtitle = summary,
                bodyLines = if (setting.description.isNotBlank()) listOf(setting.description) else emptyList(),
                hint = if (setting is UnifiedSetting.Action) "L-Click run" else "R-Click reset",
                avoidRect = rowRect,
            )
        }

        when (setting) {
            is UnifiedSetting.SectionHeader -> {
                val clip = UiTextUtils.truncate(setting.name.uppercase(), w) { canvas.measureFontText(it, 0.66f, UiFontFamily.SEMIBOLD) }
                canvas.drawFontText(clip, x.toFloat(), (y + 4).toFloat(), pal.accent, 0.66f, shadow = false, family = UiFontFamily.SEMIBOLD)
                canvas.fillRect(x, y + h - 2, w, 1, pal.borderSubtle)
            }

            is UnifiedSetting.Toggle -> {
                val value = setting.get()
                val togW = 22
                val togH = 11
                val togX = x + w - togW - 2
                val togY = y + (h - togH) / 2
                val labelMaxW = (togX - x - 5).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.74f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(
                    clip,
                    (x + 2).toFloat(),
                    y + (h - canvas.lineHeight(0.74f)) / 2f,
                    if (value) pal.textPrimary else pal.textSecondary,
                    0.74f,
                    shadow = false,
                    family = UiFontFamily.MEDIUM,
                )
                UiDrawPrimitives.drawToggleSwitch(
                    canvas = canvas,
                    x = togX.toFloat(),
                    y = togY.toFloat(),
                    w = togW.toFloat(),
                    h = togH.toFloat(),
                    enabled = value,
                    accentArgb = pal.accent,
                    hovered = hovered,
                    animKey = "tog:${feature.qualifiedId}:${setting.id}",
                )
                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = { setting.set(!value) },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip(if (value) "Enabled" else "Disabled")
            }

            is UnifiedSetting.DropdownGroup -> {
                val expanded = setting.isExpanded()
                UiDrawPrimitives.fillRoundedRect(
                    canvas,
                    x.toFloat(),
                    (y + 1).toFloat(),
                    w.toFloat(),
                    (h - 2).toFloat(),
                    4f,
                    if (expanded) pal.accentSoft else 0x12FFFFFF,
                )
                UiDrawPrimitives.drawIcon(
                    canvas,
                    if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT,
                    (x + w - 12).toFloat(),
                    y + (h - 8.5f) / 2f,
                    8.5f,
                    if (expanded) pal.accent else pal.textMuted,
                )
                val clip = UiTextUtils.truncate(setting.name, (w - 18).coerceAtLeast(24)) { canvas.measureFontText(it, 0.74f, UiFontFamily.SEMIBOLD) }
                canvas.drawFontText(
                    clip,
                    (x + 4).toFloat(),
                    y + (h - canvas.lineHeight(0.74f)) / 2f,
                    if (expanded) pal.textPrimary else pal.textSecondary,
                    0.74f,
                    shadow = false,
                    family = UiFontFamily.SEMIBOLD,
                )
                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = { setting.setExpanded(!expanded) },
                        onRight = { setting.setExpanded(!expanded) },
                    )
                }
                maybeTooltip(if (expanded) "Expanded group" else "Collapsed group")
            }

            is UnifiedSetting.NumberSlider -> {
                val cur = setting.get()
                val ownerKey = "num:${feature.qualifiedId}:${setting.id}"
                val editing = controller.activeTextEdit?.ownerKey == ownerKey
                val formatted = setting.formatValue?.invoke(cur) ?: if (setting.isInteger) {
                    "${cur.roundToInt()}${setting.unitSuffix}"
                } else {
                    String.format("%.2f%s", cur, setting.unitSuffix)
                }
                val valW = (canvas.measureFontText(formatted, 0.68f, UiFontFamily.MONO) + 6).coerceIn(26, w / 2)
                val valRect = UiRect(x + w - valW - 1, y + 1, valW, 11)
                val labelMaxW = (valRect.x - x - 4).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), (y + 2).toFloat(), pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)

                if (editing) {
                    val ed = controller.activeTextEdit!!
                    UiDrawPrimitives.fillRoundedRect(canvas, valRect.x.toFloat(), valRect.y.toFloat(), valRect.w.toFloat(), valRect.h.toFloat(), 3f, pal.inputBg)
                    UiDrawPrimitives.strokeRoundedRect(canvas, valRect.x.toFloat(), valRect.y.toFloat(), valRect.w.toFloat(), valRect.h.toFloat(), 3f, pal.accent)
                    ClickGuiLayoutMath.drawEditableText(canvas, valRect, ed.buffer, ed.caretIndex, ed.selectAll, true, "", pal, 0.68f, UiFontFamily.MONO, padLeft = 2, padRight = 2)
                } else {
                    val tw = canvas.measureFontText(formatted, 0.68f, UiFontFamily.MONO)
                    UiDrawPrimitives.drawMonoText(canvas, formatted, (valRect.right - tw - 1).toFloat(), (y + 2.5f), pal.accent, 0.68f)
                }

                // Sleek full-width slider bar below label
                val trackX = x + 2
                val trackW = (w - 4).coerceAtLeast(36)
                val trackY = y + h - 7
                val norm = ((cur - setting.min) / (setting.max - setting.min).coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
                val fillW = (trackW * norm).roundToInt().coerceIn(2, trackW)
                UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), trackY.toFloat(), trackW.toFloat(), 3.5f, 1.8f, pal.inputBg)
                UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), trackY.toFloat(), fillW.toFloat(), 3.5f, 1.8f, pal.accent)
                UiDrawPrimitives.fillCircle(canvas, (trackX + fillW).toFloat(), trackY + 1.8f, 3.2f, 0xFFFFFFFF.toInt())

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = { controller.beginNumberSliderDrag(setting, trackX, trackW, ctx.mouseX.toDouble()) },
                        onRight = { setting.reset() },
                    )
                    val valHit = clipHit(valRect, clipTop, clipBottom)
                    if (valHit.h > 0) {
                        ctx.addClick(
                            valHit,
                            UiClickLayer.PANELS,
                            onLeft = {
                                val initStr = if (setting.isInteger) cur.roundToInt().toString() else String.format("%.2f", cur)
                                controller.beginInlineTextEdit(ownerKey, initStr, 16) { raw ->
                                    raw.trim().toDoubleOrNull()?.let { parsed ->
                                        setting.set(parsed.coerceIn(setting.min, setting.max))
                                    }
                                }
                            },
                            onRight = { setting.reset() },
                            keepsActiveTextEdit = editing,
                            cancelsActiveTextEditOnRight = true,
                        )
                    }
                }
                maybeTooltip("$formatted (${setting.min}..${setting.max})")
            }

            is UnifiedSetting.RangeSlider -> {
                val lo = setting.getStart()
                val hi = setting.getEnd()
                val rangeLabel = if (setting.isInteger) {
                    "${lo.roundToInt()}-${hi.roundToInt()}${setting.unitSuffix}"
                } else {
                    String.format("%.1f-%.1f%s", lo, hi, setting.unitSuffix)
                }
                val lw = canvas.measureFontText(rangeLabel, 0.66f, UiFontFamily.MONO)
                val labelMaxW = (w - lw - 8).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), (y + 2).toFloat(), pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawMonoText(canvas, rangeLabel, (x + w - lw - 2).toFloat(), (y + 2.5f), pal.accent, 0.66f)

                val trackX = x + 2
                val trackW = (w - 4).coerceAtLeast(36)
                val trackY = y + h - 7
                val span = (setting.max - setting.min).coerceAtLeast(1e-9)
                val x1 = trackX + (((lo - setting.min) / span).coerceIn(0.0, 1.0) * trackW).roundToInt()
                val x2 = trackX + (((hi - setting.min) / span).coerceIn(0.0, 1.0) * trackW).roundToInt()
                UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), trackY.toFloat(), trackW.toFloat(), 3.5f, 1.8f, pal.inputBg)
                UiDrawPrimitives.fillRoundedRect(canvas, x1.toFloat(), trackY.toFloat(), max(3, x2 - x1).toFloat(), 3.5f, 1.8f, pal.accent)
                UiDrawPrimitives.fillCircle(canvas, x1.toFloat(), trackY + 1.8f, 3f, 0xFFFFFFFF.toInt())
                UiDrawPrimitives.fillCircle(canvas, x2.toFloat(), trackY + 1.8f, 3f, 0xFFFFFFFF.toInt())

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = { controller.beginRangeSliderDrag(setting, trackX, trackW, ctx.mouseX.toDouble()) },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip(rangeLabel)
            }

            is UnifiedSetting.Selector -> {
                val curOpt = setting.currentOption()
                val chipW = (canvas.measureFontText(curOpt, 0.68f, UiFontFamily.MEDIUM) + 16).coerceIn(38, (w * 0.54f).roundToInt())
                val chipRect = UiRect(x + w - chipW - 1, y + 2, chipW, h - 4)
                val labelMaxW = (chipRect.x - x - 5).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (h - canvas.lineHeight(0.72f)) / 2f, pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)

                UiDrawPrimitives.fillRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3.5f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3.5f, if (hovered) pal.accentBorder else pal.borderSubtle)
                val optClip = UiTextUtils.truncate(curOpt, (chipRect.w - 14).coerceAtLeast(16)) { canvas.measureFontText(it, 0.68f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(optClip, (chipRect.x + 4).toFloat(), chipRect.y + (chipRect.h - canvas.lineHeight(0.68f)) / 2f, pal.textPrimary, 0.68f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawIcon(canvas, UiIcon.CHEVRON_DOWN, (chipRect.right - 10).toFloat(), chipRect.y + (chipRect.h - 7.5f) / 2f, 7.5f, pal.textMuted)

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            controller.closePopovers()
                            controller.selectorPopover = SelectorPopoverState(
                                featureQualifiedId = feature.qualifiedId,
                                setting = setting,
                                anchorX = chipRect.x,
                                anchorY = chipRect.bottom + 2,
                                width = max(chipRect.w, 108),
                            )
                        },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip(curOpt)
            }

            is UnifiedSetting.Color -> {
                val argb = setting.getArgb()
                val swW = 24
                val swRect = UiRect(x + w - swW - 2, y + 3, swW, h - 6)
                val labelMaxW = (swRect.x - x - 5).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (h - canvas.lineHeight(0.72f)) / 2f, pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)

                if (setting.allowAlpha) canvas.drawAlphaChecker(swRect.x, swRect.y, swRect.w, swRect.h)
                UiDrawPrimitives.fillRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 3.5f, argb)
                UiDrawPrimitives.strokeRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 3.5f, if (hovered) 0xFFFFFFFF.toInt() else 0x66FFFFFF)

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            controller.openColorPicker(feature.modId, feature.id, setting, swRect.right + 6, swRect.y, x - 6)
                        },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip(ColorMath.formatHex(argb, setting.allowAlpha))
            }

            is UnifiedSetting.ColorCode -> {
                val opt = setting.currentOption()
                val chipW = 36
                val chipRect = UiRect(x + w - chipW - 2, y + 2, chipW, h - 4)
                val labelMaxW = (chipRect.x - x - 5).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (h - canvas.lineHeight(0.72f)) / 2f, pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)

                UiDrawPrimitives.fillRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3.5f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3.5f, if (hovered) pal.accentBorder else pal.borderSubtle)
                UiDrawPrimitives.fillRoundedRect(canvas, (chipRect.x + 3).toFloat(), (chipRect.y + 3).toFloat(), 9f, 9f, 2f, opt.argb)
                UiDrawPrimitives.drawMonoText(canvas, opt.formattedTag, (chipRect.x + 15).toFloat(), chipRect.y + 3.5f, pal.textPrimary, 0.68f)

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            controller.closePopovers()
                            controller.colorCodePopover = ColorCodePopoverState(
                                featureQualifiedId = feature.qualifiedId,
                                setting = setting,
                                anchorX = chipRect.right + 6,
                                anchorY = chipRect.y,
                            )
                        },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip("${opt.name} (${opt.formattedTag})")
            }

            is UnifiedSetting.Keybind -> {
                val kb = setting.getKeybind()
                val code = kb.encodedCode
                val hasConflict = controller.conflictsForKeybind(feature.modId, feature.id, setting.id, code).isNotEmpty()
                val label = UiTextUtils.formatKeybindChipLabel(code)
                val chipW = (canvas.measureFontText(label, 0.66f, UiFontFamily.MONO) + (if (kb.isMouse) 18 else 12)).coerceIn(32, 64)
                val chipRect = UiRect(x + w - chipW - 1, y + 2, chipW, h - 4)
                val labelMaxW = (chipRect.x - x - 5).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (h - canvas.lineHeight(0.72f)) / 2f, pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)

                UiDrawPrimitives.drawKeybindChip(
                    canvas = canvas,
                    rect = chipRect,
                    keyCode = code,
                    pal = pal,
                    hovered = hovered,
                    capturing = false,
                    conflict = hasConflict,
                    textScale = 0.66f,
                    compact = true,
                )
                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = { controller.beginSettingKeybindCapture(feature, setting) },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip(if (kb.isBound) "Bound: $label" else "Unbound")
            }

            is UnifiedSetting.TextInput -> {
                val cur = setting.get()
                val ownerKey = "txt:${feature.qualifiedId}:${setting.id}"
                val editing = controller.activeTextEdit?.ownerKey == ownerKey
                val clip = UiTextUtils.truncate(setting.name, w - 4) { canvas.measureFontText(it, 0.70f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), (y + 1).toFloat(), pal.textMuted, 0.70f, shadow = false, family = UiFontFamily.MEDIUM)

                val box = UiRect(x + 1, y + 11, w - 2, 16)
                UiDrawPrimitives.fillRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 4f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 4f, if (editing) pal.accent else pal.borderSubtle)
                val ed = if (editing) controller.activeTextEdit else null
                ClickGuiLayoutMath.drawEditableText(
                    canvas = canvas,
                    rect = box,
                    text = ed?.buffer ?: cur,
                    caretIndex = ed?.caretIndex ?: cur.length,
                    selectAll = ed?.selectAll == true,
                    focused = editing,
                    placeholder = setting.placeholder.ifBlank { "Type value..." },
                    palette = pal,
                    scale = 0.72f,
                    padLeft = 4,
                    padRight = 4,
                )
                val boxHit = clipHit(box, clipTop, clipBottom)
                if (boxHit.h > 0) {
                    ctx.addClick(
                        boxHit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            controller.beginInlineTextEdit(ownerKey, cur, setting.maxLength) { updated ->
                                setting.set(updated)
                            }
                        },
                        onRight = { setting.reset() },
                        keepsActiveTextEdit = editing,
                        cancelsActiveTextEditOnRight = true,
                    )
                }
                maybeTooltip(cur.ifBlank { "(empty)" })
            }

            is UnifiedSetting.Action -> {
                val btnR = UiRect(x + 1, y + 2, w - 2, h - 4)
                UiDrawPrimitives.drawActionButton(
                    canvas = canvas,
                    rect = btnR,
                    label = setting.buttonLabel,
                    bgArgb = if (hovered) pal.accentSoft else pal.inputBg,
                    borderArgb = if (hovered) pal.accentBorder else pal.borderSubtle,
                    textArgb = if (hovered) pal.textPrimary else pal.textSecondary,
                    radius = 4f,
                    scale = 0.72f,
                )
                if (hit.h > 0) {
                    ctx.addClick(hit, UiClickLayer.PANELS, onLeft = {
                        setting.invoke()
                        controller.showToast("Ran ${setting.name}")
                    })
                }
                maybeTooltip()
            }

            is UnifiedSetting.Sound -> {
                val pretty = setting.getPrettyName()
                val chipW = (canvas.measureFontText(pretty, 0.66f, UiFontFamily.MEDIUM) + 14).coerceIn(44, (w * 0.56f).roundToInt())
                val chipRect = UiRect(x + w - chipW - 1, y + 2, chipW, h - 4)
                val labelMaxW = (chipRect.x - x - 4).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (h - canvas.lineHeight(0.72f)) / 2f, pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)

                UiDrawPrimitives.fillRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3.5f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 3.5f, if (hovered) pal.accentBorder else pal.borderSubtle)
                val sClip = UiTextUtils.truncate(pretty, chipRect.w - 8) { canvas.measureFontText(it, 0.66f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(sClip, (chipRect.x + 4).toFloat(), chipRect.y + (chipRect.h - canvas.lineHeight(0.66f)) / 2f, pal.textPrimary, 0.66f, shadow = false, family = UiFontFamily.MEDIUM)

                if (hit.h > 0) {
                    ctx.addClick(
                        hit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            val opts = setting.availableSounds()
                            if (opts.isNotEmpty()) {
                                controller.closePopovers()
                                controller.soundPopover = SoundPopoverState(
                                    featureQualifiedId = feature.qualifiedId,
                                    setting = setting,
                                    anchorX = chipRect.x,
                                    anchorY = chipRect.bottom + 2,
                                    width = 166,
                                )
                            } else {
                                setting.playPreview?.invoke() ?: ctx.onPlaySound(setting.getSoundId())
                            }
                        },
                        onRight = { setting.reset() },
                    )
                }
                maybeTooltip(setting.getSoundId().ifBlank { pretty })
            }

            is UnifiedSetting.HudControl -> {
                val hudOn = setting.isHudEnabled()
                val editW = if (setting.openHudEditor != null) 34 else 0
                val togW = if (setting.isToggleable) 22 else 0
                val rightReserve = editW + (if (editW > 0 && togW > 0) 4 else 0) + togW + 4
                val labelMaxW = (w - rightReserve - 4).coerceAtLeast(24)
                val clip = UiTextUtils.truncate(setting.name, labelMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (h - canvas.lineHeight(0.72f)) / 2f, pal.textPrimary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)

                var rx = x + w - 2
                if (setting.isToggleable) {
                    val tr = UiRect(rx - togW, y + (h - 11) / 2, togW, 11)
                    UiDrawPrimitives.drawToggleSwitch(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), hudOn, pal.accent, hovered, animKey = "hud:${feature.qualifiedId}:${setting.id}")
                    val tHit = clipHit(tr, clipTop, clipBottom)
                    if (tHit.h > 0) ctx.addClick(tHit, UiClickLayer.PANELS, onLeft = { setting.setHudEnabled(!hudOn) }, onRight = { setting.reset() })
                    rx = tr.x - 4
                }
                val openHudFn = setting.openHudEditor
                if (openHudFn != null) {
                    val er = UiRect(rx - editW, y + 3, editW, h - 6)
                    val eHit = clipHit(er, clipTop, clipBottom)
                    val eHov = eHit.h > 0 && ctx.hoveredInLayer(eHit, UiClickLayer.PANELS)
                    UiDrawPrimitives.drawActionButton(canvas, er, "HUD", if (eHov) pal.accentSoft else pal.inputBg, if (eHov) pal.accentBorder else pal.borderSubtle, pal.accent, 3.5f, 0.66f)
                    if (eHit.h > 0) {
                        ctx.addClick(eHit, UiClickLayer.PANELS, onLeft = {
                            controller.saveAll()
                            openHudFn()
                        })
                    }
                }
                maybeTooltip(setting.summary().ifBlank { "HUD element" })
            }

            is UnifiedSetting.MultiCheckbox -> {
                val key = "${feature.qualifiedId}:${setting.id}"
                val expanded = controller.expandedMultiCheckboxes.contains(key)
                val opts = setting.options()
                val checkedCount = opts.count { setting.isChecked(it) }
                val headR = UiRect(x, y, w, ROW_H)
                val headHit = clipHit(headR, clipTop, clipBottom)
                val badge = "$checkedCount/${opts.size}"
                val bw = canvas.measureFontText(badge, 0.66f, UiFontFamily.MONO)
                val clip = UiTextUtils.truncate(setting.name, (w - bw - 18).coerceAtLeast(24)) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (ROW_H - canvas.lineHeight(0.72f)) / 2f, pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawMonoText(canvas, badge, (x + w - bw - 14).toFloat(), y + (ROW_H - canvas.lineHeight(0.66f)) / 2f, pal.accent, 0.66f)
                UiDrawPrimitives.drawIcon(canvas, if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT, (x + w - 11).toFloat(), y + 5.5f, 8f, pal.textMuted)
                if (headHit.h > 0) {
                    ctx.addClick(
                        headHit,
                        UiClickLayer.PANELS,
                        onLeft = {
                            if (expanded) controller.expandedMultiCheckboxes.remove(key)
                            else controller.expandedMultiCheckboxes.add(key)
                        },
                        onRight = { setting.reset() },
                    )
                }
                if (expanded) {
                    var oy = y + ROW_H + 1
                    for (opt in opts) {
                        val or = UiRect(x + 4, oy, w - 6, 14)
                        val oHit = clipHit(or, clipTop, clipBottom)
                        if (oHit.h > 0) {
                            val on = setting.isChecked(opt)
                            UiDrawPrimitives.fillRoundedRect(canvas, (or.x + 1).toFloat(), (or.y + 2).toFloat(), 9.5f, 9.5f, 2.5f, if (on) pal.accentFill else pal.inputBg)
                            if (on) UiDrawPrimitives.drawIcon(canvas, UiIcon.CHECK, or.x + 2f, or.y + 3f, 7.5f, pal.accentInk)
                            else UiDrawPrimitives.strokeRoundedRect(canvas, (or.x + 1).toFloat(), (or.y + 2).toFloat(), 9.5f, 9.5f, 2.5f, pal.borderStrong)
                            val oClip = UiTextUtils.truncate(opt, or.w - 15) { canvas.measureFontText(it, 0.68f, UiFontFamily.REGULAR) }
                            canvas.drawFontText(oClip, (or.x + 14).toFloat(), (or.y + 3).toFloat(), if (on) pal.textPrimary else pal.textSecondary, 0.68f, shadow = false, family = UiFontFamily.REGULAR)
                            ctx.addClick(oHit, UiClickLayer.PANELS, onLeft = { setting.setChecked(opt, !on) })
                        }
                        oy += 15
                    }
                }
                maybeTooltip("$checkedCount of ${opts.size} enabled")
            }

            is UnifiedSetting.ListEditor -> {
                val key = "${feature.qualifiedId}:${setting.id}"
                val expanded = controller.expandedListEditors.contains(key)
                val items = setting.getItems()
                val headR = UiRect(x, y, w, ROW_H)
                val headHit = clipHit(headR, clipTop, clipBottom)
                val badge = "${items.size}"
                val bw = canvas.measureFontText(badge, 0.66f, UiFontFamily.MONO)
                val clip = UiTextUtils.truncate(setting.name, (w - bw - 18).coerceAtLeast(24)) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (ROW_H - canvas.lineHeight(0.72f)) / 2f, pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawMonoText(canvas, badge, (x + w - bw - 14).toFloat(), y + (ROW_H - canvas.lineHeight(0.66f)) / 2f, pal.accent, 0.66f)
                UiDrawPrimitives.drawIcon(canvas, if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT, (x + w - 11).toFloat(), y + 5.5f, 8f, pal.textMuted)
                if (headHit.h > 0) {
                    ctx.addClick(headHit, UiClickLayer.PANELS, onLeft = {
                        if (expanded) controller.expandedListEditors.remove(key)
                        else controller.expandedListEditors.add(key)
                    })
                }
                if (expanded) {
                    var iy = y + ROW_H + 1
                    for ((idx, item) in items.withIndex()) {
                        val ir = UiRect(x + 4, iy, w - 6, 14)
                        val iHit = clipHit(ir, clipTop, clipBottom)
                        if (iHit.h > 0) {
                            UiDrawPrimitives.fillRoundedRect(canvas, ir.x.toFloat(), ir.y.toFloat(), ir.w.toFloat(), ir.h.toFloat(), 3f, pal.inputBg)
                            val ic = UiTextUtils.truncate(item, ir.w - 16) { canvas.measureFontText(it, 0.68f, UiFontFamily.REGULAR) }
                            canvas.drawFontText(ic, (ir.x + 4).toFloat(), (ir.y + 3).toFloat(), pal.textSecondary, 0.68f, shadow = false, family = UiFontFamily.REGULAR)
                            if (setting.canEdit) {
                                val delR = UiRect(ir.right - 13, ir.y + 1, 12, 12)
                                UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, delR.x + 2f, delR.y + 2f, 8f, 0xFFF85149.toInt())
                                val dHit = clipHit(delR, clipTop, clipBottom)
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
                        val addR = UiRect(x + 4, iy + 1, w - 6, 16)
                        val aHit = clipHit(addR, clipTop, clipBottom)
                        if (aHit.h > 0) {
                            UiDrawPrimitives.fillRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 3.5f, pal.inputBg)
                            UiDrawPrimitives.strokeRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 3.5f, if (editing) pal.accent else pal.borderSubtle)
                            val ed = if (editing) controller.activeTextEdit else null
                            ClickGuiLayoutMath.drawEditableText(canvas, addR, ed?.buffer ?: "", ed?.caretIndex ?: 0, ed?.selectAll == true, editing, "+ Add item...", pal, 0.68f, padLeft = 4, padRight = 4)
                            ctx.addClick(aHit, UiClickLayer.PANELS, onLeft = {
                                controller.beginInlineTextEdit(addKey, "", 128) { raw ->
                                    val trimmed = raw.trim()
                                    if (trimmed.isNotEmpty()) {
                                        setting.setItems(setting.getItems() + trimmed)
                                    }
                                }
                            }, keepsActiveTextEdit = editing)
                        }
                    }
                }
            }

            is UnifiedSetting.MapEditor -> {
                val key = "${feature.qualifiedId}:${setting.id}"
                val expanded = controller.expandedMapEditors.contains(key)
                val entries = setting.getEntries()
                val headR = UiRect(x, y, w, ROW_H)
                val headHit = clipHit(headR, clipTop, clipBottom)
                val badge = "${entries.size}"
                val bw = canvas.measureFontText(badge, 0.66f, UiFontFamily.MONO)
                val clip = UiTextUtils.truncate(setting.name, (w - bw - 18).coerceAtLeast(24)) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clip, (x + 2).toFloat(), y + (ROW_H - canvas.lineHeight(0.72f)) / 2f, pal.textSecondary, 0.72f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawMonoText(canvas, badge, (x + w - bw - 14).toFloat(), y + (ROW_H - canvas.lineHeight(0.66f)) / 2f, pal.accent, 0.66f)
                UiDrawPrimitives.drawIcon(canvas, if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT, (x + w - 11).toFloat(), y + 5.5f, 8f, pal.textMuted)
                if (headHit.h > 0) {
                    ctx.addClick(headHit, UiClickLayer.PANELS, onLeft = {
                        if (expanded) controller.expandedMapEditors.remove(key)
                        else controller.expandedMapEditors.add(key)
                    })
                }
                if (expanded) {
                    var iy = y + ROW_H + 1
                    for ((ek, ev) in entries) {
                        val ir = UiRect(x + 4, iy, w - 6, 14)
                        val iHit = clipHit(ir, clipTop, clipBottom)
                        if (iHit.h > 0) {
                            UiDrawPrimitives.fillRoundedRect(canvas, ir.x.toFloat(), ir.y.toFloat(), ir.w.toFloat(), ir.h.toFloat(), 3f, pal.inputBg)
                            val txt = "$ek=$ev"
                            val ic = UiTextUtils.truncate(txt, ir.w - 16) { canvas.measureFontText(it, 0.66f, UiFontFamily.MONO) }
                            UiDrawPrimitives.drawMonoText(canvas, ic, (ir.x + 4).toFloat(), (ir.y + 3).toFloat(), pal.textSecondary, 0.66f)
                            if (setting.canEdit) {
                                val delR = UiRect(ir.right - 13, ir.y + 1, 12, 12)
                                UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, delR.x + 2f, delR.y + 2f, 8f, 0xFFF85149.toInt())
                                val dHit = clipHit(delR, clipTop, clipBottom)
                                if (dHit.h > 0) ctx.addClick(dHit, UiClickLayer.PANELS, onLeft = { setting.removeEntry(ek) })
                            }
                        }
                        iy += 15
                    }
                    if (setting.canEdit) {
                        val addKey = "mapadd:$key"
                        val editing = controller.activeTextEdit?.ownerKey == addKey
                        val addR = UiRect(x + 4, iy + 1, w - 6, 16)
                        val aHit = clipHit(addR, clipTop, clipBottom)
                        if (aHit.h > 0) {
                            UiDrawPrimitives.fillRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 3.5f, pal.inputBg)
                            UiDrawPrimitives.strokeRoundedRect(canvas, addR.x.toFloat(), addR.y.toFloat(), addR.w.toFloat(), addR.h.toFloat(), 3.5f, if (editing) pal.accent else pal.borderSubtle)
                            val ed = if (editing) controller.activeTextEdit else null
                            ClickGuiLayoutMath.drawEditableText(canvas, addR, ed?.buffer ?: "", ed?.caretIndex ?: 0, ed?.selectAll == true, editing, "+ key=value...", pal, 0.68f, padLeft = 4, padRight = 4)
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
            }
        }
    }
}
