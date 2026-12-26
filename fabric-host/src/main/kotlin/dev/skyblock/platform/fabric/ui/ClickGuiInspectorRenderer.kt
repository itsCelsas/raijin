package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigField
import dev.skyblock.platform.sdk.ConfigValues
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.PreviewField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.SoundField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TextField
import dev.skyblock.platform.sdk.ToggleField
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Focused renderer for the Feature Inspector pane:
 * - Multi-row wrapping header (zero overflow into sidebar down to `320x240`)
 * - Disabled-feature top banner with one-click Enable CTA + subtly muted child controls
 * - 4-second `Confirm?` Reset guard + Undo stack & toast
 * - In-inspector quick filter when feature has >10 settings
 * - Live interactive Dungeon Map preview for `dungeon.map`
 * - Capped slider label column (no 350px empty gap), dirty-from-default dot + hover reset icon
 * - Non-obscuring smart tooltips (suppressed when field has no description & isn't truncated)
 */
internal object ClickGuiInspectorRenderer {

    fun render(ctx: ClickGuiFrameContext, canvas: UiCanvas, moduleId: String, featureId: String) {
        val pane = ctx.contentRect
        val pal = ctx.palette
        val controller = ctx.controller
        val runtime = controller.runtime
        val pad = if (pane.w < 320) 10 else 16
        val innerX = pane.x + pad
        val innerW = (pane.w - pad * 2).coerceAtLeast(120)
        val compact = pane.w < 340 || pane.h < 280

        val mod = runtime.getModule(moduleId)
        val feature = mod?.featuresById?.get(featureId)
        if (mod == null || feature == null) {
            controller.expandedFeatureKey = null
            return
        }

        val canonicalSlot = CanonicalSlots.find(featureId)
        val rawName = canonicalSlot?.displayName ?: feature.descriptor.name
        val displayName = controller.cleanDisplayName(rawName)
        val enabled = runtime.featureState(moduleId, featureId) == LifecycleState.ENABLED
        val schema = runtime.getFeatureSchema(moduleId, featureId)
        val config = runtime.getFeatureConfig(moduleId, featureId)
        val hasHud = feature.descriptor.hudAnchors.isNotEmpty() || (canonicalSlot?.sharedHudAnchors?.isNotEmpty() == true)
        val multiProvider = canonicalSlot != null && controller.availableProviderCount(canonicalSlot.id) > 1
        val toggleBindCode = runtime.resolveFeatureToggleKeyCode(moduleId, featureId)
        val toggleBindLabel = if (UiTextUtils.isBoundKeyCode(toggleBindCode)) UiTextUtils.formatKeybindChipLabel(toggleBindCode) else "Bind"
        val toggleBindConflict = controller.conflictsForKeybind(moduleId, featureId, ClickGuiController.FEATURE_TOGGLE_KEYBIND_CONFIG_KEY, toggleBindCode).isNotEmpty()
        val capturingToggle = controller.isCapturingKeybind(moduleId, featureId, ClickGuiController.FEATURE_TOGGLE_KEYBIND_CONFIG_KEY)
        val resetArmed = controller.isConfirmResetFeatureArmed(moduleId, featureId)

        // 1. Top Row: Back icon button + Feature Title + Spring Master Toggle
        var curY = pane.y + (if (compact) 8 else 12)
        val backW = if (compact) 26 else 56
        val backRect = UiRect(innerX, curY, backW, 20)
        val backHov = ctx.hoveredInLayer(backRect, UiClickLayer.COLUMNS)
        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = backRect,
            label = if (compact) "" else "Back",
            bgArgb = if (backHov) pal.cardHoverBg else pal.inputBg,
            borderArgb = if (backHov) pal.borderStrong else pal.borderSubtle,
            textArgb = if (backHov) pal.textPrimary else pal.textSecondary,
            radius = 5f,
            scale = 0.78f,
            icon = UiIcon.BACK,
        )
        ctx.addClick(backRect, UiClickLayer.COLUMNS, onLeft = {
            controller.expandedFeatureKey = null
            controller.inspectorSearchFocused = false
            controller.clearPendingResetFeature()
        })

        val masterToggleW = 32
        val masterToggleRect = UiRect(innerX + innerW - masterToggleW, curY + 2, masterToggleW, 16)
        val masterTogHov = ctx.hoveredInLayer(masterToggleRect, UiClickLayer.COLUMNS)
        UiDrawPrimitives.drawToggleSwitch(
            canvas = canvas,
            x = masterToggleRect.x.toFloat(),
            y = masterToggleRect.y.toFloat(),
            w = masterToggleRect.w.toFloat(),
            h = masterToggleRect.h.toFloat(),
            enabled = enabled,
            accentArgb = pal.accent,
            hovered = masterTogHov,
            animKey = "insp:$moduleId:$featureId",
        )
        ctx.addClick(masterToggleRect, UiClickLayer.COLUMNS, onLeft = {
            runtime.toggleFeature(moduleId, featureId)
        })

        val titleX = backRect.right + 8
        val titleMaxW = (masterToggleRect.x - titleX - 8).coerceAtLeast(36)
        val titleScale = if (compact) 0.98f else 1.15f
        val clipTitle = UiTextUtils.truncate(displayName, titleMaxW) { canvas.measureFontText(it, titleScale, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(
            clipTitle,
            titleX.toFloat(),
            curY + (20 - canvas.lineHeight(titleScale)) / 2f,
            pal.textPrimary,
            titleScale,
            shadow = false,
            family = UiFontFamily.SEMIBOLD,
        )
        curY += 25

        // 2. Responsive Wrapping Action Bar (Provider, HUD, Toggle Bind, Reset — NEVER overflows into sidebar!)
        data class HeaderAction(val w: Int, val draw: (UiRect) -> Unit)
        val actions = mutableListOf<HeaderAction>()
        if (multiProvider) {
            val slot = canonicalSlot
            val provLabel = "Provider: ${mod.manifest.name.substringBefore(' ')}"
            val pw = (canvas.measureFontText(provLabel, 0.76f, UiFontFamily.MEDIUM) + 22).coerceIn(72, innerW)
            actions.add(HeaderAction(pw) { r ->
                val h = ctx.hoveredInLayer(r, UiClickLayer.COLUMNS)
                UiDrawPrimitives.drawActionButton(canvas, r, provLabel, if (h) pal.cardHoverBg else pal.inputBg, if (h) pal.accentBorder else pal.borderSubtle, pal.textPrimary, 5f, 0.76f, icon = UiIcon.PACKAGES)
                ctx.addClick(r, UiClickLayer.COLUMNS, onLeft = {
                    controller.openProviderSwap(slot.id, r.x, r.bottom + 4)
                })
            })
        }
        if (hasHud) {
            actions.add(HeaderAction(66) { r ->
                val h = ctx.hoveredInLayer(r, UiClickLayer.COLUMNS)
                UiDrawPrimitives.drawActionButton(canvas, r, "Edit HUD", if (h) pal.cardHoverBg else pal.inputBg, if (h) pal.accentBorder else pal.borderSubtle, pal.textSecondary, 5f, 0.76f, icon = UiIcon.LAYOUT)
                ctx.addClick(r, UiClickLayer.COLUMNS, onLeft = { ctx.onOpenHudEditor() })
            })
        }
        val bindText = if (capturingToggle) "Listening..." else "Toggle: $toggleBindLabel"
        val mouseExtraW = if (UiTextUtils.isMouseKeyCode(toggleBindCode) && !capturingToggle) 12 else 0
        val bindW = (canvas.measureFontText(bindText, 0.76f, UiFontFamily.MONO) + 18 + mouseExtraW).coerceIn(78, innerW)
        actions.add(HeaderAction(bindW) { r ->
            val h = ctx.hoveredInLayer(r, UiClickLayer.COLUMNS)
            UiDrawPrimitives.drawKeybindChip(
                canvas = canvas,
                rect = r,
                keyCode = toggleBindCode,
                pal = pal,
                hovered = h,
                capturing = capturingToggle,
                conflict = toggleBindConflict,
                prefix = "Toggle: ",
                textScale = 0.74f,
            )
            ctx.addClick(
                r,
                UiClickLayer.COLUMNS,
                onLeft = { controller.beginFeatureToggleKeybindCapture(moduleId, featureId) },
                onRight = {
                    controller.resetFeatureField(moduleId, featureId, ClickGuiController.FEATURE_TOGGLE_KEYBIND_CONFIG_KEY)
                },
            )
            if (h) {
                val longCur = if (UiTextUtils.isMouseKeyCode(toggleBindCode)) UiTextUtils.formatMouseLongLabel(toggleBindCode) else toggleBindLabel
                ctx.requestTooltip(
                    "Feature Toggle Keybind",
                    "Currently: $longCur",
                    listOf("Press this key or mouse button in-game to toggle $displayName."),
                    "L-Click bind · R-Click clear",
                    r,
                )
            }
        })
        val resetLabel = if (resetArmed) "Confirm?" else "Reset"
        val resetW = if (resetArmed) 68 else 58
        actions.add(HeaderAction(resetW) { r ->
            val h = ctx.hoveredInLayer(r, UiClickLayer.COLUMNS)
            val bg = if (resetArmed) 0xFF991B1B.toInt() else if (h) pal.cardHoverBg else pal.inputBg
            val border = if (resetArmed) 0xFFF85149.toInt() else if (h) pal.borderStrong else pal.borderSubtle
            val ink = if (resetArmed) 0xFFFFFFFF.toInt() else pal.textSecondary
            UiDrawPrimitives.drawActionButton(canvas, r, resetLabel, bg, border, ink, 5f, 0.76f, bold = resetArmed, icon = UiIcon.RESET)
            ctx.addClick(r, UiClickLayer.COLUMNS, onLeft = {
                if (controller.isConfirmResetFeatureArmed(moduleId, featureId)) {
                    controller.resetAllFeatureFields(moduleId, featureId)
                } else {
                    controller.armConfirmResetFeature(moduleId, featureId)
                }
            })
        })

        val wrappedHeader = ClickGuiLayoutMath.layoutWrappedChips(
            startX = innerX,
            startY = curY,
            maxWidth = innerW,
            itemWidths = actions.map { it.w },
            rowHeight = 20,
            gapX = 6,
            gapY = 5,
        )
        for (wi in wrappedHeader.items) {
            actions[wi.index].draw(wi.rect)
        }
        curY += wrappedHeader.totalHeight + 8

        // 3. Disabled-Feature Status Banner with One-Click Enable CTA
        if (!enabled) {
            val banH = 26
            val banRect = UiRect(innerX, curY, innerW, banH)
            UiDrawPrimitives.drawGlassSurface(
                canvas,
                banRect.x.toFloat(),
                banRect.y.toFloat(),
                banRect.w.toFloat(),
                banRect.h.toFloat(),
                6f,
                UiDrawPrimitives.multiplyAlpha(0xFF1F2937.toInt(), 0.90),
                0xFF475569.toInt(),
                sheenAlpha = 0x08,
                rimAlpha = 0x14,
            )
            UiDrawPrimitives.drawIcon(canvas, UiIcon.WARNING, banRect.x + 8f, banRect.y + 8f, 10f, 0xFFF59E0B.toInt())
            val enBtnW = 58
            val enBtnRect = UiRect(banRect.right - enBtnW - 6, banRect.y + 4, enBtnW, 18)
            val enHov = ctx.hoveredInLayer(enBtnRect, UiClickLayer.COLUMNS)
            UiDrawPrimitives.drawAccessibleAccentButton(canvas, enBtnRect, "Enable", pal.accent, enHov, radius = 4.5f, scale = 0.76f)
            ctx.addClick(enBtnRect, UiClickLayer.COLUMNS, onLeft = { runtime.enableFeature(moduleId, featureId) })
            val msgMaxW = (enBtnRect.x - banRect.x - 28).coerceAtLeast(36)
            val msg = UiTextUtils.truncate("$displayName is currently disabled.", msgMaxW) { canvas.measureFontText(it, 0.80f, UiFontFamily.MEDIUM) }
            canvas.drawFontText(msg, (banRect.x + 22).toFloat(), banRect.y + (banH - canvas.lineHeight(0.80f)) / 2f, pal.textSecondary, 0.80f, shadow = false, family = UiFontFamily.MEDIUM)
            curY += banH + 7
        }

        // 4. In-Inspector Quick Filter for heavy features (>10 fields)
        val nonHeaderCount = schema.fields.size
        if (nonHeaderCount > 10) {
            val fRect = UiRect(innerX, curY, innerW, 22)
            val fHov = ctx.hoveredInLayer(fRect, UiClickLayer.COLUMNS)
            UiDrawPrimitives.drawGlassSurface(
                canvas,
                fRect.x.toFloat(),
                fRect.y.toFloat(),
                fRect.w.toFloat(),
                fRect.h.toFloat(),
                5.5f,
                pal.inputBg,
                if (controller.inspectorSearchFocused) pal.accent else if (fHov) pal.borderStrong else pal.borderSubtle,
                sheenAlpha = 0x05,
                rimAlpha = 0x0E,
            )
            UiDrawPrimitives.drawIcon(canvas, UiIcon.FILTER, fRect.x + 7f, fRect.y + 6f, 10f, if (controller.inspectorSearchFocused) pal.accent else pal.textMuted)
            val clrReserve = if (controller.inspectorSearchQuery.isNotEmpty()) 20 else 6
            ClickGuiLayoutMath.drawEditableText(
                canvas = canvas,
                rect = UiRect(fRect.x + 19, fRect.y, (fRect.w - 19 - clrReserve).coerceAtLeast(24), fRect.h),
                text = controller.inspectorSearchQuery,
                caretIndex = controller.inspectorSearchCaret.clamp(controller.inspectorSearchQuery),
                selectAll = controller.inspectorSearchCaret.selectAll,
                focused = controller.inspectorSearchFocused,
                placeholder = "Filter $nonHeaderCount settings...",
                palette = pal,
                scale = 0.78f,
                family = UiFontFamily.MEDIUM,
                padLeft = 2,
                padRight = 2,
            )
            ctx.addClick(fRect, UiClickLayer.COLUMNS, onLeft = {
                controller.inspectorSearchFocused = true
                controller.inspectorSearchCaret.syncToEnd(controller.inspectorSearchQuery)
            })
            if (controller.inspectorSearchQuery.isNotEmpty()) {
                val clr = UiRect(fRect.right - 18, fRect.y + 3, 16, 16)
                UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, clr.x + 3f, clr.y + 3f, 10f, pal.textMuted)
                ctx.addClick(clr, UiClickLayer.COLUMNS, onLeft = {
                    controller.inspectorSearchQuery = ""
                    controller.inspectorSearchCaret.syncToEnd("")
                    controller.inspectorScrollOffset = 0
                })
            }
            curY += 28
        }

        // 5. Scrollable Settings Body (with subtle muting when master feature is OFF)
        val bodyTop = curY
        val bodyBottom = pane.bottom - 10
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(36)
        val bodyViewport = UiRect(pane.x + 4, bodyTop, pane.w - 8, bodyH)
        val contentW = (innerW - 10).coerceAtLeast(100)
        val q = controller.inspectorSearchQuery.trim().lowercase()

        val filteredFields = if (q.isEmpty()) {
            schema.fields
        } else {
            schema.fields.filter { field ->
                field.label.lowercase().contains(q) ||
                    field.key.lowercase().contains(q) ||
                    field.description.lowercase().contains(q)
            }
        }

        // Group consecutive ToggleFields into clean 2-column pairs when wide enough
        val showMapPreview = featureId == "dungeon.map" && q.isEmpty() && pane.w >= 340
        val previewH = if (showMapPreview) 76 else 0

        // Single-pass height measurement matching exact render stride
        val twoColToggles = contentW >= 380
        var totalH = previewH + (if (previewH > 0) 8 else 0)
        var i = 0
        while (i < filteredFields.size) {
            val f = filteredFields[i]
            if (twoColToggles && f is ToggleField && i + 1 < filteredFields.size && filteredFields[i + 1] is ToggleField) {
                totalH += 30
                i += 2
            } else {
                totalH += fieldRowHeight(controller, moduleId, featureId, f)
                i++
            }
        }
        totalH += 8

        controller.inspectorMaxScroll = (totalH - bodyH).coerceAtLeast(0)
        controller.inspectorScrollOffset = controller.inspectorScrollOffset.coerceIn(0, controller.inspectorMaxScroll)
        ctx.addScroll(bodyViewport, UiClickLayer.COLUMNS) { delta -> controller.scrollInspector(delta) }

        val dimAlpha = if (enabled) 1.0 else 0.68

        canvas.pushScissor(pane.x + 4, bodyTop, pane.w - 8, bodyH)
        try {
            var y = bodyTop - controller.inspectorScrollOffset

            // Live Interactive Dungeon Map Preview Card
            if (showMapPreview) {
                val pRect = UiRect(innerX, y, contentW, previewH)
                if (pRect.bottom > bodyTop && pRect.y < bodyBottom) {
                    renderDungeonMapPreview(canvas, pRect, pal, config, enabled)
                }
                y += previewH + 8
            }

            if (filteredFields.isEmpty()) {
                val emptyMsg = if (q.isNotEmpty()) "No settings match \"$q\"" else "This feature has no configurable settings."
                canvas.drawFontText(emptyMsg, innerX.toFloat(), (y + 10).toFloat(), pal.textMuted, 0.84f, shadow = false, family = UiFontFamily.REGULAR)
            }

            var idx = 0
            while (idx < filteredFields.size) {
                val field = filteredFields[idx]
                if (twoColToggles && field is ToggleField && idx + 1 < filteredFields.size && filteredFields[idx + 1] is ToggleField) {
                    val rightField = filteredFields[idx + 1] as ToggleField
                    val colW = (contentW - 8) / 2
                    val leftRect = UiRect(innerX, y, colW, 26)
                    val rightRect = UiRect(innerX + colW + 8, y, contentW - colW - 8, 26)
                    if (leftRect.bottom > bodyTop && leftRect.y < bodyBottom) {
                        renderToggleRow(ctx, canvas, moduleId, featureId, field, config, leftRect, bodyTop, bodyBottom, dimAlpha)
                        renderToggleRow(ctx, canvas, moduleId, featureId, rightField, config, rightRect, bodyTop, bodyBottom, dimAlpha)
                    }
                    y += 30
                    idx += 2
                } else {
                    val rh = fieldRowHeight(controller, moduleId, featureId, field)
                    val rowRect = UiRect(innerX, y, contentW, rh - 4)
                    if (rowRect.bottom > bodyTop && rowRect.y < bodyBottom) {
                        renderSingleField(ctx, canvas, moduleId, featureId, field, config, rowRect, bodyTop, bodyBottom, dimAlpha)
                    }
                    y += rh
                    idx++
                }
            }
        } finally {
            canvas.popScissor()
        }

        if (controller.inspectorMaxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(
                canvas = canvas,
                x = pane.right - 7,
                y = bodyTop + 2,
                trackHeight = (bodyH - 4).coerceAtLeast(16),
                scrollOffset = controller.inspectorScrollOffset,
                maxScroll = controller.inspectorMaxScroll,
                contentHeight = totalH,
                accentArgb = pal.accent,
            )
        }
    }

    private fun renderDungeonMapPreview(
        canvas: UiCanvas,
        rect: UiRect,
        pal: StrataPalette,
        config: ConfigValues?,
        enabled: Boolean,
    ) {
        UiDrawPrimitives.drawGlassSurface(
            canvas,
            rect.x.toFloat(),
            rect.y.toFloat(),
            rect.w.toFloat(),
            rect.h.toFloat(),
            8f,
            pal.inputBg,
            if (enabled) pal.accentBorder else pal.borderSubtle,
            sheenAlpha = 0x0A,
            rimAlpha = 0x16,
        )
        // Mini 5x4 Dungeon Map graphic on the left
        val mapBox = UiRect(rect.x + 10, rect.y + 8, 60, 60)
        UiDrawPrimitives.fillRoundedRect(canvas, mapBox.x.toFloat(), mapBox.y.toFloat(), mapBox.w.toFloat(), mapBox.h.toFloat(), 5f, 0xE6080B12.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, mapBox.x.toFloat(), mapBox.y.toFloat(), mapBox.w.toFloat(), mapBox.h.toFloat(), 5f, pal.borderStrong)

        val cell = 9
        val gap = 2
        val ox = mapBox.x + 4
        val oy = mapBox.y + 4
        val roomColors = arrayOf(
            intArrayOf(0, 0xFF3FB950.toInt(), 0xFF8B5E3C.toInt(), 0xFF8B5E3C.toInt(), 0xFFEF4444.toInt()),
            intArrayOf(0xFFF59E0B.toInt(), 0xFF8B5E3C.toInt(), 0xFF8B5E3C.toInt(), 0xFF38BDF8.toInt(), 0),
            intArrayOf(0, 0xFF8B5E3C.toInt(), 0xFFA855F7.toInt(), 0xFF8B5E3C.toInt(), 0xFF8B5E3C.toInt()),
            intArrayOf(0, 0, 0xFF8B5E3C.toInt(), 0xFFEC4899.toInt(), 0),
        )
        for (r in roomColors.indices) {
            for (c in roomColors[r].indices) {
                val col = roomColors[r][c]
                if (col != 0) {
                    val rx = ox + c * (cell + gap)
                    val ry = oy + r * (cell + gap)
                    val drawCol = if (enabled) col else UiDrawPrimitives.multiplyAlpha(col, 0.45)
                    UiDrawPrimitives.fillRoundedRect(canvas, rx.toFloat(), ry.toFloat(), cell.toFloat(), cell.toFloat(), 2f, drawCol)
                }
            }
        }
        // Player dot
        UiDrawPrimitives.fillCircle(canvas, (ox + 2 * (cell + gap) + 4.5f), (oy + 1 * (cell + gap) + 4.5f), 2.5f, 0xFFFFFFFF.toInt())

        // Right metadata readout reflecting live config values
        val tx = (mapBox.right + 12).toFloat()
        val maxW = (rect.right - mapBox.right - 22).coerceAtLeast(48)
        canvas.drawFontText("Live Dungeon Map Preview", tx, (rect.y + 12).toFloat(), pal.textPrimary, 0.90f, shadow = false, family = UiFontFamily.SEMIBOLD)
        val hideInBoss = config?.getBoolean("hideInBoss", false) == true
        val cheater = config?.getBoolean("cheaterMap", false) == true
        val statusLine = "Cleared 100% · Secrets 42/42 · ${if (cheater) "Reveal ON" else "Legit Scan"}"
        val clippedStatus = UiTextUtils.truncate(statusLine, maxW) { canvas.measureFontText(it, 0.78f, UiFontFamily.MONO) }
        UiDrawPrimitives.drawMonoText(canvas, clippedStatus, tx, (rect.y + 30).toFloat(), pal.accent, 0.78f)
        val sub = if (hideInBoss) "Auto-hides in Boss room · Reposition in HUD Editor" else "Visible in Boss room · Changes apply instantaneously"
        val clippedSub = UiTextUtils.truncate(sub, maxW) { canvas.measureFontText(it, 0.76f, UiFontFamily.REGULAR) }
        canvas.drawFontText(clippedSub, tx, (rect.y + 47).toFloat(), pal.textMuted, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
    }

    private fun fieldRowHeight(
        controller: ClickGuiController,
        moduleId: String,
        featureId: String,
        field: ConfigField<*>,
    ): Int = when (field) {
        is PreviewField -> field.previewHeight.coerceIn(32, 96) + 22
        is MultiCheckboxField -> {
            val expanded = controller.expandedMultiCheckboxKey == Triple(moduleId, featureId, field.key)
            if (expanded) 34 + ((field.options.size + 1) / 2) * 20 + 6 else 32
        }
        is StringListField -> {
            val expanded = controller.expandedStringListKey == Triple(moduleId, featureId, field.key)
            val count = controller.runtime.getFeatureConfig(moduleId, featureId)?.getStringList(field.key, field.defaultValue)?.size ?: 0
            if (expanded) 34 + count * 20 + 28 else 32
        }
        else -> 32
    }

    private fun clipHit(rect: UiRect, top: Int, bottom: Int): UiRect = UiRect(
        rect.x,
        rect.y.coerceAtLeast(top),
        rect.w,
        (rect.bottom.coerceAtMost(bottom) - rect.y.coerceAtLeast(top)).coerceAtLeast(0),
    )

    private fun drawDirtyAndReset(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        moduleId: String,
        featureId: String,
        field: ConfigField<*>,
        rowRect: UiRect,
        hovered: Boolean,
        labelX: Int,
        top: Int,
        bottom: Int,
    ) {
        val modified = ctx.controller.isFieldModified(moduleId, featureId, field)
        if (!modified) return
        val dotY = rowRect.y + rowRect.h / 2f
        if (hovered) {
            val resetRect = UiRect(labelX - 12, rowRect.y + (rowRect.h - 12) / 2, 12, 12)
            val hit = clipHit(resetRect, top, bottom)
            UiDrawPrimitives.drawIcon(canvas, UiIcon.RESET, resetRect.x + 1f, resetRect.y + 1f, 9.5f, ctx.palette.accent)
            if (hit.h > 0) {
                ctx.addClick(
                    hit,
                    UiClickLayer.COLUMNS,
                    onLeft = { ctx.controller.resetFeatureField(moduleId, featureId, field.key) },
                    cancelsActiveTextEditOnRight = true,
                )
            }
        } else {
            UiDrawPrimitives.fillCircle(canvas, (labelX - 6).toFloat(), dotY, 2f, ctx.palette.accent)
        }
    }

    private fun maybeRequestFieldTooltip(
        ctx: ClickGuiFrameContext,
        field: ConfigField<*>,
        wasTruncated: Boolean,
        rowRect: UiRect,
        valueSummary: String? = null,
    ) {
        // Suppress redundant tooltips when a field has no description AND its label fits cleanly!
        if (field.description.isBlank() && !wasTruncated) return
        val lines = buildList {
            if (field.description.isNotBlank()) add(field.description)
        }
        ctx.requestTooltip(
            title = field.label,
            subtitle = valueSummary,
            bodyLines = lines,
            hint = "R-Click to reset to default",
            avoidRect = rowRect,
        )
    }

    private fun renderToggleRow(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        moduleId: String,
        featureId: String,
        field: ToggleField,
        config: ConfigValues?,
        rect: UiRect,
        bodyTop: Int,
        bodyBottom: Int,
        dimAlpha: Double,
    ) {
        val pal = ctx.palette
        val hit = clipHit(rect, bodyTop, bodyBottom)
        val hovered = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.COLUMNS)
        val value = config?.getBoolean(field.key, field.defaultValue) ?: field.defaultValue

        UiDrawPrimitives.drawGlassSurface(
            canvas,
            rect.x.toFloat(),
            rect.y.toFloat(),
            rect.w.toFloat(),
            rect.h.toFloat(),
            6f,
            if (hovered) pal.cardHoverBg else pal.cardBg,
            if (hovered) pal.borderStrong else pal.borderSubtle,
            sheenAlpha = 0x08,
            rimAlpha = 0x12,
        )

        val labelX = rect.x + 14
        drawDirtyAndReset(ctx, canvas, moduleId, featureId, field, rect, hovered, labelX, bodyTop, bodyBottom)

        val togW = 26
        val togH = 14
        val togRect = UiRect(rect.right - togW - 8, rect.y + (rect.h - togH) / 2, togW, togH)
        val labelMaxW = (togRect.x - labelX - 6).coerceAtLeast(24)
        val clipped = UiTextUtils.truncate(field.label, labelMaxW) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
        val textCol = UiDrawPrimitives.multiplyAlpha(if (hovered) pal.textPrimary else pal.textSecondary, dimAlpha)
        canvas.drawFontText(clipped, labelX.toFloat(), rect.y + (rect.h - canvas.lineHeight(0.82f)) / 2f, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)

        UiDrawPrimitives.drawToggleSwitch(
            canvas = canvas,
            x = togRect.x.toFloat(),
            y = togRect.y.toFloat(),
            w = togRect.w.toFloat(),
            h = togRect.h.toFloat(),
            enabled = value,
            accentArgb = UiDrawPrimitives.multiplyAlpha(pal.accent, dimAlpha),
            hovered = hovered,
            animKey = "fld:$moduleId:$featureId:${field.key}",
        )

        if (hit.h > 0) {
            ctx.addClick(
                hit,
                UiClickLayer.COLUMNS,
                onLeft = {
                    ctx.controller.pushConfigUndoSnapshot(moduleId, featureId, field.label)
                    config?.set(field.key, !value)
                },
                onRight = { ctx.controller.resetFeatureField(moduleId, featureId, field.key) },
            )
            if (hovered) {
                maybeRequestFieldTooltip(ctx, field, clipped != field.label, rect, if (value) "Enabled" else "Disabled")
            }
        }
    }

    private fun renderSingleField(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        moduleId: String,
        featureId: String,
        field: ConfigField<*>,
        config: ConfigValues?,
        rect: UiRect,
        bodyTop: Int,
        bodyBottom: Int,
        dimAlpha: Double,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        val hit = clipHit(rect, bodyTop, bodyBottom)
        val hovered = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.COLUMNS)

        if (field is ToggleField) {
            renderToggleRow(ctx, canvas, moduleId, featureId, field, config, rect, bodyTop, bodyBottom, dimAlpha)
            return
        }

        UiDrawPrimitives.drawGlassSurface(
            canvas,
            rect.x.toFloat(),
            rect.y.toFloat(),
            rect.w.toFloat(),
            rect.h.toFloat(),
            6f,
            if (hovered) pal.cardHoverBg else pal.cardBg,
            if (hovered) pal.borderStrong else pal.borderSubtle,
            sheenAlpha = 0x08,
            rimAlpha = 0x12,
        )

        val labelX = rect.x + 14
        drawDirtyAndReset(ctx, canvas, moduleId, featureId, field, rect, hovered, labelX, bodyTop, bodyBottom)

        // Cap label column width so sliders/controls NEVER sit across a 350px empty gap!
        val cappedLabelW = min(176, (rect.w * 0.42f).roundToInt()).coerceAtLeast(68)
        val textCol = UiDrawPrimitives.multiplyAlpha(if (hovered) pal.textPrimary else pal.textSecondary, dimAlpha)
        val labelY = rect.y + (28 - canvas.lineHeight(0.82f)) / 2f

        when (field) {
            is SliderField -> {
                val cur = config?.getDouble(field.key, field.defaultValue) ?: field.defaultValue
                val editing = controller.activeTextEdit?.let {
                    it.isNumericSlider && it.moduleId == moduleId && it.featureId == featureId && it.fieldKey == field.key
                } == true
                val pillW = 54
                val pillRect = UiRect(rect.right - pillW - 8, rect.y + 4, pillW, 20)
                val trackX = labelX + cappedLabelW + 8
                val trackW = (pillRect.x - trackX - 10).coerceAtLeast(44)
                val trackRect = UiRect(trackX, rect.y + 4, trackW, 20)
                val clipped = UiTextUtils.truncate(field.label, cappedLabelW) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)

                // Track + fill + circular thumb
                val norm = ((cur - field.min) / (field.max - field.min).coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
                val ty = rect.y + 12
                UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), ty.toFloat(), trackW.toFloat(), 4f, 2f, pal.inputBg)
                val fillW = (trackW * norm).roundToInt().coerceIn(3, trackW)
                UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), ty.toFloat(), fillW.toFloat(), 4f, 2f, UiDrawPrimitives.multiplyAlpha(pal.accent, dimAlpha))
                UiDrawPrimitives.fillCircle(canvas, (trackX + fillW).toFloat(), ty + 2f, 5f, 0xFFFFFFFF.toInt())

                val trackHit = clipHit(trackRect, bodyTop, bodyBottom)
                if (trackHit.h > 0) {
                    ctx.addClick(
                        trackHit,
                        UiClickLayer.COLUMNS,
                        onLeft = {
                            controller.pushConfigUndoSnapshot(moduleId, featureId, field.label)
                            controller.beginFeatureSliderDrag(moduleId, featureId, field, trackX, trackW, ctx.mouseX.toDouble())
                        },
                        onRight = { controller.resetFeatureField(moduleId, featureId, field.key) },
                    )
                }

                // Numeric pill in Geist Mono (click to type exact value, right-click to reset without spurious intermediate commit!)
                UiDrawPrimitives.fillRoundedRect(canvas, pillRect.x.toFloat(), pillRect.y.toFloat(), pillRect.w.toFloat(), pillRect.h.toFloat(), 4.5f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, pillRect.x.toFloat(), pillRect.y.toFloat(), pillRect.w.toFloat(), pillRect.h.toFloat(), 4.5f, if (editing) pal.accent else pal.borderSubtle)
                val formatted = if (field.step >= 1.0) "${cur.roundToInt()}${field.unitSuffix}" else String.format("%.2f%s", cur, field.unitSuffix)
                if (editing) {
                    val ed = controller.activeTextEdit!!
                    ClickGuiLayoutMath.drawEditableText(canvas, pillRect, ed.buffer, ed.caretIndex, ed.selectAll, true, "", pal, 0.78f, UiFontFamily.MONO, padLeft = 4, padRight = 4)
                } else {
                    val tw = canvas.measureFontText(formatted, 0.78f, UiFontFamily.MONO)
                    UiDrawPrimitives.drawMonoText(canvas, formatted, pillRect.x + (pillRect.w - tw) / 2f, pillRect.y + (pillRect.h - canvas.lineHeight(0.78f)) / 2f, pal.textPrimary, 0.78f)
                }
                val pillHit = clipHit(pillRect, bodyTop, bodyBottom)
                if (pillHit.h > 0) {
                    ctx.addClick(
                        pillHit,
                        UiClickLayer.COLUMNS,
                        onLeft = { controller.beginSliderNumericEdit(moduleId, featureId, field) },
                        onRight = { controller.resetFeatureField(moduleId, featureId, field.key) },
                        keepsActiveTextEdit = editing,
                        cancelsActiveTextEditOnRight = true,
                    )
                }
                if (hovered) maybeRequestFieldTooltip(ctx, field, clipped != field.label, rect, formatted)
            }

            is RangeSliderField -> {
                val cur = config?.getRange(field.key, field.defaultValue) ?: field.defaultValue
                val pillW = 74
                val pillRect = UiRect(rect.right - pillW - 8, rect.y + 4, pillW, 20)
                val trackX = labelX + cappedLabelW + 8
                val trackW = (pillRect.x - trackX - 10).coerceAtLeast(44)
                val clipped = UiTextUtils.truncate(field.label, cappedLabelW) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)

                val span = (field.max - field.min).coerceAtLeast(1e-9)
                val nMin = ((cur.min - field.min) / span).coerceIn(0.0, 1.0)
                val nMax = ((cur.max - field.min) / span).coerceIn(0.0, 1.0)
                val ty = rect.y + 12
                val x1 = trackX + (trackW * nMin).roundToInt()
                val x2 = trackX + (trackW * nMax).roundToInt()
                UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), ty.toFloat(), trackW.toFloat(), 4f, 2f, pal.inputBg)
                UiDrawPrimitives.fillRoundedRect(canvas, x1.toFloat(), ty.toFloat(), max(3, x2 - x1).toFloat(), 4f, 2f, UiDrawPrimitives.multiplyAlpha(pal.accent, dimAlpha))
                UiDrawPrimitives.fillCircle(canvas, x1.toFloat(), ty + 2f, 4.5f, 0xFFFFFFFF.toInt())
                UiDrawPrimitives.fillCircle(canvas, x2.toFloat(), ty + 2f, 4.5f, 0xFFFFFFFF.toInt())

                val labelTxt = "${cur.min.roundToInt()}–${cur.max.roundToInt()}${field.unitSuffix}"
                val lw = canvas.measureFontText(labelTxt, 0.76f, UiFontFamily.MONO)
                UiDrawPrimitives.fillRoundedRect(canvas, pillRect.x.toFloat(), pillRect.y.toFloat(), pillRect.w.toFloat(), pillRect.h.toFloat(), 4.5f, pal.inputBg)
                UiDrawPrimitives.drawMonoText(canvas, labelTxt, pillRect.x + (pillRect.w - lw) / 2f, pillRect.y + 6f, pal.textPrimary, 0.76f)

                val trackHit = clipHit(UiRect(trackX, rect.y + 4, trackW, 20), bodyTop, bodyBottom)
                if (trackHit.h > 0) {
                    ctx.addClick(
                        trackHit,
                        UiClickLayer.COLUMNS,
                        onLeft = { controller.beginRangeSliderDrag(moduleId, featureId, field, trackX, trackW, ctx.mouseX.toDouble()) },
                        onRight = { controller.resetFeatureField(moduleId, featureId, field.key) },
                    )
                }
                if (hovered) maybeRequestFieldTooltip(ctx, field, clipped != field.label, rect, labelTxt)
            }

            is DropdownField -> {
                val cur = config?.getString(field.key, field.defaultValue) ?: field.defaultValue
                val btnW = min(148, (rect.w * 0.44f).roundToInt()).coerceAtLeast(72)
                val btnRect = UiRect(rect.right - btnW - 8, rect.y + 4, btnW, 20)
                val clipped = UiTextUtils.truncate(field.label, (btnRect.x - labelX - 8).coerceAtLeast(36)) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)

                val bHov = ctx.hoveredInLayer(btnRect, UiClickLayer.COLUMNS)
                UiDrawPrimitives.fillRoundedRect(canvas, btnRect.x.toFloat(), btnRect.y.toFloat(), btnRect.w.toFloat(), btnRect.h.toFloat(), 5f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, btnRect.x.toFloat(), btnRect.y.toFloat(), btnRect.w.toFloat(), btnRect.h.toFloat(), 5f, if (bHov) pal.accentBorder else pal.borderSubtle)
                val valClip = UiTextUtils.truncate(cur, btnRect.w - 22) { canvas.measureFontText(it, 0.78f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(valClip, (btnRect.x + 7).toFloat(), btnRect.y + 5.5f, pal.textPrimary, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawIcon(canvas, UiIcon.CHEVRON_DOWN, (btnRect.right - 14).toFloat(), btnRect.y + 5.5f, 9f, pal.textMuted)
                val btnHit = clipHit(btnRect, bodyTop, bodyBottom)
                if (btnHit.h > 0) {
                    ctx.addClick(
                        btnHit,
                        UiClickLayer.COLUMNS,
                        onLeft = { controller.openDropdownPopover(moduleId, featureId, field, btnRect.x, btnRect.bottom + 3, btnRect.w, btnRect.x) },
                        onRight = { controller.resetFeatureField(moduleId, featureId, field.key) },
                    )
                }
                if (hovered) maybeRequestFieldTooltip(ctx, field, clipped != field.label, rect, cur)
            }

            is ColorField -> {
                val cur = config?.getColor(field.key, field.defaultValue) ?: field.defaultValue
                val hex = ColorMath.formatHex(cur, field.allowAlpha)
                val chipW = 84
                val chipRect = UiRect(rect.right - chipW - 8, rect.y + 4, chipW, 20)
                val clipped = UiTextUtils.truncate(field.label, (chipRect.x - labelX - 8).coerceAtLeast(36)) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)

                val cHov = ctx.hoveredInLayer(chipRect, UiClickLayer.COLUMNS)
                UiDrawPrimitives.fillRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 5f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 5f, if (cHov) pal.accentBorder else pal.borderSubtle)
                val swRect = UiRect(chipRect.x + 4, chipRect.y + 4, 12, 12)
                if (field.allowAlpha) canvas.drawAlphaChecker(swRect.x, swRect.y, swRect.w, swRect.h)
                UiDrawPrimitives.fillRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 3f, cur)
                UiDrawPrimitives.strokeRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 3f, 0x55FFFFFF)
                UiDrawPrimitives.drawMonoText(canvas, hex, (swRect.right + 5).toFloat(), chipRect.y + 6f, pal.textPrimary, 0.72f, chipRect.w - 22)

                val chipHit = clipHit(chipRect, bodyTop, bodyBottom)
                if (chipHit.h > 0) {
                    ctx.addClick(
                        chipHit,
                        UiClickLayer.COLUMNS,
                        onLeft = { controller.openColorPicker(moduleId, featureId, field, chipRect.x, chipRect.bottom + 4, chipRect.x) },
                        onRight = { controller.resetFeatureField(moduleId, featureId, field.key) },
                    )
                }
                if (hovered) maybeRequestFieldTooltip(ctx, field, clipped != field.label, rect, hex)
            }

            is KeybindField -> {
                val canonicalDefault = dev.skyblock.platform.runtime.PlatformRuntime.normalizeLegacyKeybindDefault(field.label, field.defaultValue)
                val cur = config?.getKeybind(field.key, canonicalDefault) ?: canonicalDefault
                val capturing = controller.isCapturingKeybind(moduleId, featureId, field.key)
                val hasConflict = controller.conflictsForKeybind(moduleId, featureId, field.key, cur).isNotEmpty()
                val kbText = if (capturing) "Listening..." else UiTextUtils.formatKeybindChipLabel(cur)
                val btnW = 82
                val btnRect = UiRect(rect.right - btnW - 8, rect.y + 4, btnW, 20)
                val cleanLabel = dev.skyblock.platform.runtime.PlatformRuntime.cleanKeybindLabel(field.label)
                val clipped = UiTextUtils.truncate(cleanLabel, (btnRect.x - labelX - 8).coerceAtLeast(36)) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)

                val bHov = ctx.hoveredInLayer(btnRect, UiClickLayer.COLUMNS)
                UiDrawPrimitives.drawKeybindChip(
                    canvas = canvas,
                    rect = btnRect,
                    keyCode = cur,
                    pal = pal,
                    hovered = bHov,
                    capturing = capturing,
                    conflict = hasConflict,
                    textScale = 0.76f,
                )
                val btnHit = clipHit(btnRect, bodyTop, bodyBottom)
                if (btnHit.h > 0) {
                    ctx.addClick(
                        btnHit,
                        UiClickLayer.COLUMNS,
                        onLeft = { controller.beginKeybindCapture(moduleId, featureId, field) },
                        onRight = { controller.resetFeatureField(moduleId, featureId, field.key) },
                    )
                }
                if (hovered) maybeRequestFieldTooltip(ctx, field, clipped != field.label, rect, kbText)
            }

            is TextField -> {
                val cur = config?.getString(field.key, field.defaultValue) ?: field.defaultValue
                val editing = controller.activeTextEdit?.let {
                    !it.isNumericSlider && !it.isStringListDraft && it.moduleId == moduleId && it.featureId == featureId && it.fieldKey == field.key
                } == true
                val boxW = min(168, (rect.w * 0.48f).roundToInt()).coerceAtLeast(76)
                val boxRect = UiRect(rect.right - boxW - 8, rect.y + 4, boxW, 20)
                val clipped = UiTextUtils.truncate(field.label, (boxRect.x - labelX - 8).coerceAtLeast(36)) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)

                UiDrawPrimitives.fillRoundedRect(canvas, boxRect.x.toFloat(), boxRect.y.toFloat(), boxRect.w.toFloat(), boxRect.h.toFloat(), 5f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, boxRect.x.toFloat(), boxRect.y.toFloat(), boxRect.w.toFloat(), boxRect.h.toFloat(), 5f, if (editing) pal.accent else pal.borderSubtle)
                val ed = if (editing) controller.activeTextEdit else null
                ClickGuiLayoutMath.drawEditableText(
                    canvas = canvas,
                    rect = boxRect,
                    text = ed?.buffer ?: cur,
                    caretIndex = ed?.caretIndex ?: cur.length,
                    selectAll = ed?.selectAll == true,
                    focused = editing,
                    placeholder = field.placeholder.ifBlank { "Type value..." },
                    palette = pal,
                    scale = 0.78f,
                )
                val boxHit = clipHit(boxRect, bodyTop, bodyBottom)
                if (boxHit.h > 0) {
                    ctx.addClick(
                        boxHit,
                        UiClickLayer.COLUMNS,
                        onLeft = { controller.beginTextFieldEdit(moduleId, featureId, field) },
                        onRight = { controller.resetFeatureField(moduleId, featureId, field.key) },
                        keepsActiveTextEdit = editing,
                        cancelsActiveTextEditOnRight = true,
                    )
                }
                if (hovered) maybeRequestFieldTooltip(ctx, field, clipped != field.label, rect, cur)
            }

            is SoundField -> {
                val cur = config?.getString(field.key, field.defaultValue) ?: field.defaultValue
                val shortSound = cur.substringAfterLast('.').substringAfterLast(':')
                val btnW = min(148, (rect.w * 0.44f).roundToInt()).coerceAtLeast(72)
                val btnRect = UiRect(rect.right - btnW - 8, rect.y + 4, btnW, 20)
                val clipped = UiTextUtils.truncate(field.label, (btnRect.x - labelX - 8).coerceAtLeast(36)) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawActionButton(canvas, btnRect, shortSound, pal.inputBg, pal.borderSubtle, pal.textPrimary, 5f, 0.76f)
                val btnHit = clipHit(btnRect, bodyTop, bodyBottom)
                if (btnHit.h > 0) {
                    ctx.addClick(
                        btnHit,
                        UiClickLayer.COLUMNS,
                        onLeft = {
                            val next = controller.cycleSoundField(moduleId, featureId, field)
                            ctx.onPlaySound(next)
                        },
                        onRight = { controller.resetFeatureField(moduleId, featureId, field.key) },
                    )
                }
                if (hovered) maybeRequestFieldTooltip(ctx, field, clipped != field.label, rect, cur)
            }

            is PreviewField -> {
                canvas.drawFontText(field.label, labelX.toFloat(), (rect.y + 6).toFloat(), pal.textMuted, 0.76f, shadow = false, family = UiFontFamily.SEMIBOLD)
                val box = UiRect(rect.x + 10, rect.y + 18, rect.w - 20, (rect.h - 24).coerceAtLeast(18))
                UiDrawPrimitives.fillRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 5f, pal.inputBg)
                UiDrawPrimitives.strokeRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 5f, pal.borderSubtle)
                val sample = field.description.ifBlank { "Live preview surface" }
                val clip = UiTextUtils.truncate(sample, box.w - 16) { canvas.measureFontText(it, 0.80f, UiFontFamily.MONO) }
                UiDrawPrimitives.drawMonoText(canvas, clip, (box.x + 8).toFloat(), box.y + (box.h - canvas.lineHeight(0.80f)) / 2f, pal.accent, 0.80f)
            }

            is MultiCheckboxField -> {
                val selected = config?.getStringSet(field.key, field.defaultValue) ?: field.defaultValue
                val expanded = controller.expandedMultiCheckboxKey == Triple(moduleId, featureId, field.key)
                val headerRect = UiRect(rect.x, rect.y, rect.w, 28)
                val clipped = UiTextUtils.truncate(field.label, (rect.w - 92).coerceAtLeast(36)) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)
                val badge = "${selected.size}/${field.options.size}"
                UiDrawPrimitives.drawMonoText(canvas, badge, (rect.right - 46).toFloat(), labelY + 1f, pal.accent, 0.76f)
                UiDrawPrimitives.drawIcon(canvas, if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT, (rect.right - 18).toFloat(), rect.y + 9f, 10f, pal.textMuted)
                val hHit = clipHit(headerRect, bodyTop, bodyBottom)
                if (hHit.h > 0) {
                    ctx.addClick(hHit, UiClickLayer.COLUMNS, onLeft = { controller.toggleMultiCheckboxExpanded(moduleId, featureId, field.key) })
                }
                if (expanded) {
                    val colW = (rect.w - 28) / 2
                    for ((oi, opt) in field.options.withIndex()) {
                        val ox = rect.x + 12 + (oi % 2) * (colW + 4)
                        val oy = rect.y + 30 + (oi / 2) * 20
                        val oRect = UiRect(ox, oy, colW, 17)
                        val on = opt in selected
                        UiDrawPrimitives.fillRoundedRect(canvas, ox.toFloat(), (oy + 3).toFloat(), 11f, 11f, 3f, if (on) pal.accentFill else pal.inputBg)
                        if (on) UiDrawPrimitives.drawIcon(canvas, UiIcon.CHECK, ox + 1.5f, oy + 4.5f, 8f, pal.accentInk)
                        else UiDrawPrimitives.strokeRoundedRect(canvas, ox.toFloat(), (oy + 3).toFloat(), 11f, 11f, 3f, pal.borderStrong)
                        val oClip = UiTextUtils.truncate(opt, colW - 18) { canvas.measureFontText(it, 0.76f, UiFontFamily.REGULAR) }
                        canvas.drawFontText(oClip, (ox + 16).toFloat(), (oy + 4).toFloat(), pal.textSecondary, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
                        val oHit = clipHit(oRect, bodyTop, bodyBottom)
                        if (oHit.h > 0) {
                            ctx.addClick(oHit, UiClickLayer.COLUMNS, onLeft = { controller.toggleMultiCheckboxOption(moduleId, featureId, field, opt) })
                        }
                    }
                }
            }

            is StringListField -> {
                val items = config?.getStringList(field.key, field.defaultValue) ?: field.defaultValue
                val expanded = controller.expandedStringListKey == Triple(moduleId, featureId, field.key)
                val headerRect = UiRect(rect.x, rect.y, rect.w, 28)
                val clipped = UiTextUtils.truncate(field.label, (rect.w - 92).coerceAtLeast(36)) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(clipped, labelX.toFloat(), labelY, textCol, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawMonoText(canvas, "${items.size} items", (rect.right - 66).toFloat(), labelY + 1f, pal.accent, 0.74f)
                UiDrawPrimitives.drawIcon(canvas, if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT, (rect.right - 18).toFloat(), rect.y + 9f, 10f, pal.textMuted)
                val hHit = clipHit(headerRect, bodyTop, bodyBottom)
                if (hHit.h > 0) {
                    ctx.addClick(hHit, UiClickLayer.COLUMNS, onLeft = { controller.toggleStringListExpanded(moduleId, featureId, field.key) })
                }
                if (expanded) {
                    var iy = rect.y + 30
                    for ((ii, item) in items.withIndex()) {
                        val iRect = UiRect(rect.x + 12, iy, rect.w - 24, 17)
                        if (iRect.bottom > bodyTop && iRect.y < bodyBottom) {
                            UiDrawPrimitives.fillRoundedRect(canvas, iRect.x.toFloat(), iRect.y.toFloat(), iRect.w.toFloat(), iRect.h.toFloat(), 4f, pal.inputBg)
                            val iClip = UiTextUtils.truncate(item, iRect.w - 24) { canvas.measureFontText(it, 0.76f, UiFontFamily.REGULAR) }
                            canvas.drawFontText(iClip, (iRect.x + 6).toFloat(), (iRect.y + 4).toFloat(), pal.textSecondary, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
                            val delRect = UiRect(iRect.right - 16, iRect.y + 1, 15, 15)
                            UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, delRect.x + 3f, delRect.y + 3f, 9f, 0xFFF85149.toInt())
                            val dHit = clipHit(delRect, bodyTop, bodyBottom)
                            if (dHit.h > 0) {
                                ctx.addClick(dHit, UiClickLayer.COLUMNS, onLeft = { controller.removeStringListItem(moduleId, featureId, field, ii) })
                            }
                        }
                        iy += 20
                    }
                    val addRect = UiRect(rect.x + 12, iy + 2, rect.w - 24, 20)
                    val editingDraft = controller.activeTextEdit?.let {
                        it.isStringListDraft && it.moduleId == moduleId && it.featureId == featureId && it.fieldKey == field.key
                    } == true
                    UiDrawPrimitives.fillRoundedRect(canvas, addRect.x.toFloat(), addRect.y.toFloat(), addRect.w.toFloat(), addRect.h.toFloat(), 4.5f, pal.inputBg)
                    UiDrawPrimitives.strokeRoundedRect(canvas, addRect.x.toFloat(), addRect.y.toFloat(), addRect.w.toFloat(), addRect.h.toFloat(), 4.5f, if (editingDraft) pal.accent else pal.borderSubtle)
                    val ed = if (editingDraft) controller.activeTextEdit else null
                    ClickGuiLayoutMath.drawEditableText(canvas, addRect, ed?.buffer ?: "", ed?.caretIndex ?: 0, ed?.selectAll == true, editingDraft, "+ Add item (Enter)...", pal, 0.76f)
                    val aHit = clipHit(addRect, bodyTop, bodyBottom)
                    if (aHit.h > 0) {
                        ctx.addClick(aHit, UiClickLayer.COLUMNS, onLeft = { controller.beginStringListDraftEdit(moduleId, featureId, field) }, keepsActiveTextEdit = editingDraft)
                    }
                }
            }
        }
    }
}
