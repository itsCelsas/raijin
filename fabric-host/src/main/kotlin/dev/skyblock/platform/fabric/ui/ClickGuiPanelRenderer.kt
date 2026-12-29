package dev.skyblock.platform.fabric.ui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean, flat matte dropdown category panels matching Odin and NoammAddons ergonomics.
 */
internal object ClickGuiPanelRenderer {

    const val HEADER_H = 22
    const val FEATURE_ROW_H = 19

    internal fun computeMaxBodyHeight(panelY: Int, dockTopY: Int): Int {
        val maxAllowedBottom = dockTopY - 10
        return (maxAllowedBottom - (panelY + HEADER_H)).coerceAtLeast(FEATURE_ROW_H)
    }

    fun renderAllPanels(ctx: ClickGuiFrameContext, canvas: UiCanvas, panels: List<PanelViewModel>) {
        if (panels.isEmpty()) {
            val pal = ctx.palette
            val q = ctx.controller.searchQuery.trim()
            val msg = if (q.isNotEmpty()) "No matches for \"$q\"" else "No features in this view"
            val tw = canvas.measureFontText(msg, 0.86f, UiFontFamily.MEDIUM)
            canvas.drawFontText(msg, (ctx.viewportWidth - tw) / 2f, ctx.viewportHeight * 0.42f, pal.textMuted, 0.86f, shadow = false, family = UiFontFamily.MEDIUM)
            return
        }

        val draggingId = (ctx.controller.activeDrag as? ActiveDragTarget.PanelDrag)?.panelId
        for (vm in panels) {
            if (vm.state.panelId != draggingId) {
                renderPanel(ctx, canvas, vm)
            }
        }
        if (draggingId != null) {
            panels.firstOrNull { it.state.panelId == draggingId }?.let { renderPanel(ctx, canvas, it) }
        }
    }

    private fun renderPanel(ctx: ClickGuiFrameContext, canvas: UiCanvas, vm: PanelViewModel) {
        val st = vm.state
        val pal = ctx.palette
        val controller = ctx.controller
        val searching = controller.searchQuery.isNotBlank()
        val multiMod = controller.isShowingMultipleMods()
        val effectiveCollapsed = st.collapsed && !searching

        val panelAccent = pal.accent
        val openProgress = UiMotionEngine.animate(
            key = "panel:open:${st.panelId}",
            target = if (effectiveCollapsed) 0f else 1f,
            rate = 20f,
            initial = if (effectiveCollapsed) 0f else 1f,
        )

        var totalContentH = 0
        val featureAnimHeights = IntArray(vm.features.size)
        for ((idx, feat) in vm.features.withIndex()) {
            val expanded = controller.isFeatureExpanded(feat)
            val targetH = if (expanded) ClickGuiSettingRenderer.measureExpandedHeight(controller, feat) else 0
            val animProgress = UiMotionEngine.animate(
                key = "feat:open:${feat.qualifiedId}",
                target = if (expanded) 1f else 0f,
                rate = 22f,
                initial = if (expanded) 1f else 0f,
            )
            val curH = if (expanded) {
                max(1, (targetH * animProgress).roundToInt())
            } else if (animProgress > 0.02f) {
                (ClickGuiSettingRenderer.measureExpandedHeight(controller, feat) * animProgress).roundToInt()
            } else {
                0
            }
            featureAnimHeights[idx] = curH
            totalContentH += FEATURE_ROW_H + curH
        }

        val maxBodyH = computeMaxBodyHeight(st.y, ctx.dockRect.y)
        val visibleBodyH = min(totalContentH, maxBodyH)
        val animatedBodyH = (visibleBodyH * openProgress).roundToInt()

        st.maxScroll = (totalContentH - visibleBodyH).coerceAtLeast(0)
        st.scrollOffset = st.scrollOffset.coerceIn(0, st.maxScroll)

        val totalPanelH = HEADER_H + animatedBodyH
        val panelRect = UiRect(st.x, st.y, st.width, totalPanelH)
        val headerRect = UiRect(st.x, st.y, st.width, HEADER_H)
        val radius = 4f

        UiDrawPrimitives.drawSoftShadow(
            canvas,
            panelRect.x.toFloat(),
            panelRect.y.toFloat(),
            panelRect.w.toFloat(),
            panelRect.h.toFloat(),
            radius,
            offsetY = 3f,
            spread = 6f,
            maxAlpha = 0x52,
        )

        if (animatedBodyH > 0) {
            UiDrawPrimitives.fillRoundedRect(
                canvas,
                st.x.toFloat(),
                (st.y + HEADER_H - 1).toFloat(),
                st.width.toFloat(),
                (animatedBodyH + 1).toFloat(),
                radius,
                pal.panelBg,
                roundTop = false,
                roundBottom = true,
            )
        }

        val headerHover = ctx.hoveredInLayer(headerRect, UiClickLayer.PANELS)
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            headerRect.x.toFloat(),
            headerRect.y.toFloat(),
            headerRect.w.toFloat(),
            headerRect.h.toFloat(),
            radius,
            if (headerHover) pal.rowHoverBg else pal.headerBg,
            roundTop = true,
            roundBottom = animatedBodyH <= 0,
        )
        // Clean edge-to-edge 1.5px top accent line (NoammAddons/Odin classic)
        canvas.fillRect(headerRect.x + 1, headerRect.y, headerRect.w - 2, 2, panelAccent)

        val chevronRect = UiRect(headerRect.right - 16, headerRect.y + 3, 14, HEADER_H - 6)
        UiDrawPrimitives.drawChevron(
            canvas,
            chevronRect.centerX.toFloat(),
            chevronRect.centerY.toFloat(),
            expanded = !effectiveCollapsed,
            argb = if (headerHover) pal.textPrimary else pal.textMuted,
        )

        val titleX = headerRect.x + 8
        val titleMaxW = (chevronRect.x - titleX - 4).coerceAtLeast(36)
        val titleClip = UiTextUtils.truncate(st.title, titleMaxW) { canvas.measureFontText(it, 0.82f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(
            titleClip,
            titleX.toFloat(),
            headerRect.y + (HEADER_H - canvas.lineHeight(0.82f)) / 2f + 1f,
            pal.textPrimary,
            0.82f,
            shadow = false,
            family = UiFontFamily.SEMIBOLD,
        )

        ctx.addClick(
            headerRect,
            UiClickLayer.PANELS,
            onLeft = { controller.beginPanelDrag(st, ctx.mouseX.toDouble(), ctx.mouseY.toDouble()) },
            onRight = { controller.togglePanelCollapsed(st) },
        )
        ctx.addClick(
            chevronRect,
            UiClickLayer.PANELS,
            onLeft = { controller.togglePanelCollapsed(st) },
            onRight = { controller.togglePanelCollapsed(st) },
        )

        if (animatedBodyH > 0) {
            val bodyTop = st.y + HEADER_H
            val bodyBottom = bodyTop + animatedBodyH
            val bodyRect = UiRect(st.x, bodyTop, st.width, animatedBodyH)

            canvas.fillRect(st.x + 1, bodyTop, st.width - 2, 1, pal.borderSubtle)
            if (st.maxScroll > 0) {
                ctx.addScroll(bodyRect, UiClickLayer.PANELS) { delta -> controller.scrollPanel(st, delta) }
            }

            val showScrollbar = st.maxScroll > 0 && openProgress > 0.9f
            val rowW = if (showScrollbar) st.width - 5 else st.width - 2

            canvas.pushScissor(st.x + 1, bodyTop, st.width - 2, animatedBodyH)
            try {
                var curY = bodyTop - st.scrollOffset
                val q = controller.searchQuery.trim()
                for ((idx, feat) in vm.features.withIndex()) {
                    val rowRect = UiRect(st.x + 1, curY, rowW, FEATURE_ROW_H)
                    val expanded = controller.isFeatureExpanded(feat)
                    val dropH = featureAnimHeights[idx]

                    if (rowRect.bottom > bodyTop && rowRect.y < bodyBottom) {
                        val hitTop = rowRect.y.coerceAtLeast(bodyTop)
                        val hitBot = rowRect.bottom.coerceAtMost(bodyBottom)
                        val hitRect = UiRect(rowRect.x, hitTop, rowRect.w, (hitBot - hitTop).coerceAtLeast(0))
                        val rowHover = hitRect.h > 0 && ctx.hoveredInLayer(hitRect, UiClickLayer.PANELS)
                        val enabled = feat.isEnabled()
                        val modColor = 0xFF000000.toInt() or (feat.modAccentRgb and 0x00FFFFFF)
                        val toggleAccent = pal.accent

                        val enabledFill = UiDrawPrimitives.blendOver(pal.panelBg, toggleAccent and 0x00FFFFFF, 0.24)
                        val hoverFill = UiDrawPrimitives.blendOver(pal.panelBg, toggleAccent and 0x00FFFFFF, if (enabled) 0.32 else 0.08)
                        val rowBg = when {
                            enabled && rowHover -> hoverFill
                            enabled -> enabledFill
                            rowHover -> hoverFill
                            else -> 0x00000000
                        }
                        if (((rowBg ushr 24) and 0xFF) > 0) {
                            canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, rowBg)
                        }

                        // Small mod-color indicator on the left edge; main toggle state uses the user's accent color
                        val pipAlpha = if (enabled) 0.90 else 0.45
                        UiDrawPrimitives.fillRoundedRect(
                            canvas,
                            (rowRect.x + 2).toFloat(),
                            (rowRect.y + (rowRect.h - 9) / 2f),
                            2f,
                            9f,
                            1f,
                            UiDrawPrimitives.multiplyAlpha(modColor, pipAlpha),
                        )

                        var rightEdge = rowRect.right - 4
                        val hasSettings = feat.settings().isNotEmpty()
                        val chevRect = if (hasSettings) UiRect(rightEdge - 11, rowRect.y + 3, 11, rowRect.h - 6) else null
                        if (chevRect != null && (expanded || rowHover)) {
                            UiDrawPrimitives.drawChevron(
                                canvas,
                                chevRect.centerX.toFloat(),
                                chevRect.centerY.toFloat(),
                                expanded = expanded,
                                argb = if (expanded) toggleAccent else pal.textMuted,
                            )
                            rightEdge = chevRect.x - 2
                        }

                        val toggleKb = feat.toggleKeybind?.invoke()
                        val kbRect = if (toggleKb != null && toggleKb.isBound) {
                            val kbTxt = UiTextUtils.formatKeybindChipLabel(toggleKb.encodedCode)
                            val kw = (canvas.measureFontText(kbTxt, 0.62f, UiFontFamily.MONO) + 6).coerceIn(15, 38)
                            val kr = UiRect(rightEdge - kw, rowRect.y + 3, kw, rowRect.h - 6)
                            UiDrawPrimitives.fillRoundedRect(canvas, kr.x.toFloat(), kr.y.toFloat(), kr.w.toFloat(), kr.h.toFloat(), 2.5f, 0x1AFFFFFF)
                            val tw = canvas.measureFontText(kbTxt, 0.62f, UiFontFamily.MONO)
                            UiDrawPrimitives.drawMonoText(canvas, kbTxt, kr.x + (kr.w - tw) / 2f, kr.y + (kr.h - canvas.lineHeight(0.62f)) / 2f, pal.textSecondary, 0.62f)
                            rightEdge = kr.x - 3
                            kr
                        } else null

                        val nameX = rowRect.x + 8
                        val nameMaxW = (rightEdge - nameX - 2).coerceAtLeast(28)
                        val nameColor = if (enabled || rowHover) pal.textPrimary else pal.textSecondary
                        if (q.isNotEmpty() && feat.name.contains(q, ignoreCase = true)) {
                            UiDrawPrimitives.drawTextTruncatedHighlighted(
                                canvas,
                                feat.name,
                                q,
                                nameX.toFloat(),
                                rowRect.y + (rowRect.h - canvas.lineHeight(0.76f)) / 2f,
                                nameMaxW,
                                nameColor,
                                toggleAccent,
                                0.76f,
                                bold = enabled,
                            )
                        } else {
                            val clipName = UiTextUtils.truncate(feat.name, nameMaxW) { canvas.measureFontText(it, 0.76f, if (enabled) UiFontFamily.MEDIUM else UiFontFamily.REGULAR) }
                            canvas.drawFontText(
                                clipName,
                                nameX.toFloat(),
                                rowRect.y + (rowRect.h - canvas.lineHeight(0.76f)) / 2f,
                                nameColor,
                                0.76f,
                                shadow = false,
                                family = if (enabled) UiFontFamily.MEDIUM else UiFontFamily.REGULAR,
                            )
                        }

                        if (hitRect.h > 0) {
                            ctx.addClick(
                                hitRect,
                                UiClickLayer.PANELS,
                                onLeft = {
                                    controller.bringPanelToFront(st)
                                    if (feat.alwaysActive) controller.toggleFeatureExpanded(feat) else feat.toggle()
                                },
                                onRight = {
                                    controller.bringPanelToFront(st)
                                    if (hasSettings) controller.toggleFeatureExpanded(feat)
                                },
                                onMiddle = {
                                    controller.bringPanelToFront(st)
                                    if (feat.toggleKeybind != null && feat.setToggleKeybind != null) {
                                        controller.beginFeatureToggleKeybindCapture(feat)
                                    }
                                },
                            )
                            if (chevRect != null && (expanded || rowHover)) {
                                val chHit = UiRect(chevRect.x, chevRect.y.coerceAtLeast(bodyTop), chevRect.w, (chevRect.bottom.coerceAtMost(bodyBottom) - chevRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                                if (chHit.h > 0) {
                                    ctx.addClick(chHit, UiClickLayer.PANELS, onLeft = {
                                        controller.bringPanelToFront(st)
                                        controller.toggleFeatureExpanded(feat)
                                    })
                                }
                            }
                            if (kbRect != null) {
                                val kHit = UiRect(kbRect.x, kbRect.y.coerceAtLeast(bodyTop), kbRect.w, (kbRect.bottom.coerceAtMost(bodyBottom) - kbRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                                if (kHit.h > 0) {
                                    ctx.addClick(kHit, UiClickLayer.PANELS, onLeft = {
                                        controller.beginFeatureToggleKeybindCapture(feat)
                                    })
                                }
                            }
                            if (rowHover && feat.description.isNotBlank()) {
                                ctx.requestTooltip(
                                    title = feat.name,
                                    subtitle = if (multiMod) feat.modName else null,
                                    bodyLines = listOf(feat.description),
                                    hint = null,
                                    avoidRect = rowRect,
                                )
                            }
                        }
                    }

                    curY += FEATURE_ROW_H

                    if (dropH > 0) {
                        val dropClipTop = max(bodyTop, curY)
                        val dropClipBot = min(bodyBottom, curY + dropH)
                        if (dropClipBot > dropClipTop) {
                            canvas.pushScissor(st.x + 1, dropClipTop, rowW, dropClipBot - dropClipTop)
                            try {
                                ClickGuiSettingRenderer.renderExpandedSettings(
                                    ctx = ctx,
                                    canvas = canvas,
                                    feature = feat,
                                    x = st.x + 1,
                                    startY = curY,
                                    width = rowW,
                                    clipTop = dropClipTop,
                                    clipBottom = dropClipBot,
                                )
                            } finally {
                                canvas.popScissor()
                            }
                        }
                        curY += dropH
                    }
                }
            } finally {
                canvas.popScissor()
            }

            if (showScrollbar) {
                val trackH = (animatedBodyH - 4).coerceAtLeast(10)
                val thumbH = max(14, ((animatedBodyH.toFloat() / totalContentH.coerceAtLeast(1)) * trackH).roundToInt())
                val thumbY = bodyTop + 2 + ((st.scrollOffset.toFloat() / st.maxScroll.coerceAtLeast(1)) * (trackH - thumbH)).roundToInt()
                canvas.fillRect(st.x + st.width - 3, thumbY, 2, thumbH, 0x55FFFFFF)
            }
        }

        UiDrawPrimitives.strokeRoundedRect(
            canvas,
            panelRect.x.toFloat(),
            panelRect.y.toFloat(),
            panelRect.w.toFloat(),
            panelRect.h.toFloat(),
            radius,
            if (headerHover) pal.borderStrong else pal.borderSubtle,
            1f,
        )
    }
}
