package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.PreviewField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.SoundField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TextField
import dev.skyblock.platform.sdk.ToggleField
import dev.skyblock.platform.sdk.UiThemeTokens
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean, fast, Odin/Noamm-faithful ClickGUI renderer with zero per-pixel lag
 * and strict layer-gated hit-testing across:
 * - Floating category columns (left-drag header to move, right-click header to collapse,
 *   left-click row to toggle, right-click row to open settings)
 * - Compact Modules overlay drawer
 * - Standard & Alpha Mixin security modals
 */
class ClickGuiRenderer(
    private val controller: ClickGuiController,
    private val modulesController: ModulesOverlayController,
    private val modalController: SecurityModalController,
    private val runningMcVersion: String = "26.3",
    private val onOpenHudEditor: () -> Unit,
    private val onInstallRelease: (RegistryRelease, String?) -> Unit,
    private val onPlaySound: (String) -> Unit = {},
    private val onToggleDevOverlay: (Boolean) -> Unit = {},
) {
    data class ClickRegion(
        val rect: UiRect,
        val onLeft: () -> Unit = {},
        val onRight: () -> Unit = {},
    ) {
        fun contains(mx: Double, my: Double): Boolean = rect.contains(mx, my)
    }

    data class ScrollZone(
        val rect: UiRect,
        val onScroll: (Double) -> Boolean,
    )

    val clickRegions: MutableList<ClickRegion> = mutableListOf()
    val scrollZones: MutableList<ScrollZone> = mutableListOf()

    var searchFocused: Boolean = false
    private var lastMouseX: Int = 0
    private var lastMouseY: Int = 0
    private var lastViewportW: Int = 960
    private var lastViewportH: Int = 540
    private var cursorBlinkFrame: Long = 0L

    fun render(
        canvas: UiCanvas,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        cursorBlinkFrame++
        lastMouseX = mouseX
        lastMouseY = mouseY
        lastViewportW = viewportWidth
        lastViewportH = viewportHeight

        clickRegions.clear()
        scrollZones.clear()

        controller.layoutForViewport(viewportWidth, viewportHeight)

        val tokens = controller.runtime.currentTokens()
        val density = UiDensityProfile.forViewport(viewportWidth, viewportHeight)
        val activeLayer = controller.activeInputLayer(modalController.activeModal != null)
        val dockRect = controller.computeDockBounds(viewportWidth, viewportHeight)

        // Subtle dark backdrop scrim over live world
        canvas.fillRect(0, 0, viewportWidth, viewportHeight, 0x66080A10)

        // 1. Floating category columns (only visible categories, interactive only in COLUMNS layer)
        val columnsInteractive = activeLayer == UiClickLayer.COLUMNS
        val colMouseX = if (columnsInteractive) mouseX else -9999
        val colMouseY = if (columnsInteractive) mouseY else -9999

        for (col in controller.visibleColumns()) {
            renderColumn(
                canvas = canvas,
                col = col,
                tokens = tokens,
                density = density,
                dockRect = dockRect,
                mouseX = colMouseX,
                mouseY = colMouseY,
                interactive = columnsInteractive,
            )
        }

        if (activeLayer == UiClickLayer.MODULES_OVERLAY || activeLayer == UiClickLayer.SECURITY_MODAL) {
            canvas.fillRect(0, 0, viewportWidth, viewportHeight, 0x88080A10.toInt())
        }

        // 2. Provider Swap Popover
        controller.providerPopover?.let { popover ->
            val popInteractive = activeLayer == UiClickLayer.PROVIDER_POPOVER
            if (popInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, viewportHeight),
                        onLeft = { controller.providerPopover = null },
                        onRight = { controller.providerPopover = null },
                    )
                )
            }
            renderProviderPopover(
                canvas = canvas,
                popover = popover,
                tokens = tokens,
                density = density,
                viewportWidth = viewportWidth,
                dockTopY = dockRect.y,
                mouseX = if (popInteractive) mouseX else -9999,
                mouseY = if (popInteractive) mouseY else -9999,
                interactive = popInteractive,
            )
        }

        // 3. Modules Overlay Drawer
        if (controller.modulesOverlayOpen) {
            val modInteractive = activeLayer == UiClickLayer.MODULES_OVERLAY
            if (modInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, dockRect.y),
                        onLeft = {
                            modulesController.searchFocused = false
                            controller.modulesOverlayOpen = false
                        },
                        onRight = {
                            modulesController.searchFocused = false
                            controller.modulesOverlayOpen = false
                        },
                    )
                )
            }
            renderModulesOverlay(
                canvas = canvas,
                tokens = tokens,
                density = density,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                dockRect = dockRect,
                mouseX = if (modInteractive) mouseX else -9999,
                mouseY = if (modInteractive) mouseY else -9999,
                interactive = modInteractive,
            )
        }

        // 4. Minimal Bottom Search & Utility Bar
        val dockInteractive = activeLayer == UiClickLayer.COLUMNS || activeLayer == UiClickLayer.MODULES_OVERLAY
        renderBottomDock(
            canvas = canvas,
            dockRect = dockRect,
            tokens = tokens,
            density = density,
            mouseX = if (dockInteractive) mouseX else -9999,
            mouseY = if (dockInteractive) mouseY else -9999,
            interactive = dockInteractive,
        )

        // 5. Security Modal Overlays
        modalController.activeModal?.let { modal ->
            canvas.fillRect(0, 0, viewportWidth, viewportHeight, 0x9905070B.toInt())
            clickRegions.add(ClickRegion(UiRect(0, 0, viewportWidth, viewportHeight)))
            renderSecurityModal(
                canvas = canvas,
                modal = modal,
                tokens = tokens,
                density = density,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                mouseX = mouseX,
                mouseY = mouseY,
            )
        }
    }

    fun handleMouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        lastMouseX = mouseX.roundToInt()
        lastMouseY = mouseY.roundToInt()

        val prevTextEdit = controller.activeTextEdit
        searchFocused = false
        modulesController.searchFocused = false

        var handled = false
        for (region in clickRegions.asReversed()) {
            if (region.contains(mouseX, mouseY)) {
                if (button == 0) region.onLeft() else if (button == 1) region.onRight()
                handled = true
                break
            }
        }
        if (prevTextEdit != null && controller.activeTextEdit === prevTextEdit && !handled) {
            controller.commitTextEdit()
        }
        return handled
    }

    fun handleMouseDragged(mouseX: Double, mouseY: Double, viewportWidth: Int, viewportHeight: Int): Boolean {
        lastMouseX = mouseX.roundToInt()
        lastMouseY = mouseY.roundToInt()
        return controller.updateActiveDrag(mouseX, mouseY, viewportWidth, viewportHeight)
    }

    fun handleMouseReleased() {
        controller.endActiveDrag()
    }

    fun handleMouseScrolled(mouseX: Double, mouseY: Double, deltaY: Double): Boolean {
        if (modalController.activeModal != null) return true
        if (controller.providerPopover != null) return true
        for (zone in scrollZones.asReversed()) {
            if (zone.rect.contains(mouseX, mouseY)) {
                return zone.onScroll(deltaY)
            }
        }
        return false
    }

    // -------------------------------------------------------------------------
    // Clean Odin/Noamm Category Columns
    // -------------------------------------------------------------------------

    private fun renderColumn(
        canvas: UiCanvas,
        col: ColumnLayoutState,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        dockRect: UiRect,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val x = col.x
        val y = col.y
        val w = col.width
        val headerH = density.headerHeight

        val maxVisualH = min(col.maxHeight, (dockRect.y - 6 - y)).coerceAtLeast(headerH)
        val contentH = if (col.collapsed) 0 else measureColumnContentHeight(col, density)
        val visibleBodyH = if (col.collapsed) 0 else min(contentH, (maxVisualH - headerH).coerceAtLeast(0))
        val panelH = headerH + visibleBodyH
        controller.updateColumnScrollBounds(col.category, contentH, visibleBodyH)

        // Subtle 2-quad shadow
        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), panelH.toFloat(), 2f, offsetY = 2f, spread = 2f, maxAlpha = 0x38)

        // Panel background
        canvas.fillRect(x, y, w, panelH, tokens.panelBackground)

        // Header bar with crisp 2px top accent bar (matches Odin/Noamm style)
        val hdrRect = UiRect(x, y, w, headerH)
        val hdrHovered = interactive && hdrRect.contains(mouseX.toDouble(), mouseY.toDouble())
        val hdrBg = if (hdrHovered) UiDrawPrimitives.blendOver(tokens.headerBackground, 0xFFFFFF, 0.06) else tokens.headerBackground
        canvas.fillRect(x, y, w, headerH, hdrBg)
        canvas.fillRect(x, y, w, 2, tokens.accentColor)

        val title = col.category.displayName.uppercase()
        val titleW = canvas.measureText(title, density.textScale)
        val titleX = (x + (w - titleW) / 2f).coerceAtLeast((x + 6).toFloat())
        val titleY = y + 2 + (headerH - 2 - canvas.lineHeight(density.textScale)) / 2f
        UiDrawPrimitives.drawTextTruncated(canvas, title, titleX, titleY, w - 12, 0xFFF2F5FA.toInt(), density.textScale, shadow = true)

        if (interactive) {
            clickRegions.add(
                ClickRegion(
                    rect = hdrRect,
                    onLeft = { controller.startDraggingColumn(col.category, lastMouseX, lastMouseY) },
                    onRight = { controller.toggleColumnCollapsed(col.category) },
                )
            )
            scrollZones.add(
                ScrollZone(UiRect(x, y, w, panelH)) { delta ->
                    controller.scrollColumn(col.category, delta)
                }
            )
        }

        if (col.collapsed || visibleBodyH <= 0) return

        // Scissor-clipped body
        val bodyRect = UiRect(x, y + headerH, w, visibleBodyH)
        canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
        val startY = y + headerH - col.scrollOffset
        val contentW = if (col.maxScroll > 0) w - 3 else w

        if (col.category == FeatureCategory.GENERAL) {
            renderGeneralColumnBody(
                canvas = canvas,
                col = col,
                x = x,
                startY = startY,
                w = contentW,
                clipRect = bodyRect,
                tokens = tokens,
                density = density,
                mouseX = mouseX,
                mouseY = mouseY,
                interactive = interactive,
            )
        } else {
            renderCategoryFeatureRows(
                canvas = canvas,
                col = col,
                x = x,
                startY = startY,
                w = contentW,
                clipRect = bodyRect,
                tokens = tokens,
                density = density,
                mouseX = mouseX,
                mouseY = mouseY,
                interactive = interactive,
            )
        }
        canvas.popScissor()

        if (col.maxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(
                canvas = canvas,
                x = x + w - 2,
                y = y + headerH,
                trackHeight = visibleBodyH,
                scrollOffset = col.scrollOffset,
                maxScroll = col.maxScroll,
                contentHeight = contentH,
                accentArgb = tokens.accentColor,
            )
        }
    }

    private fun measureClickGuiThemeSettingsHeight(density: UiDensityProfile): Int =
        (density.settingRowHeight + 2) + // UI Tint swatches
            density.sliderRowHeight +     // Surface Tint
            density.sliderRowHeight +     // Opacity
            density.settingRowHeight +    // Tint HUDs
            density.settingRowHeight +    // UI Scale
            density.settingRowHeight      // Reset Layout

    private fun measureColumnContentHeight(col: ColumnLayoutState, density: UiDensityProfile): Int {
        var total = 0
        if (col.category == FeatureCategory.GENERAL) {
            total += density.rowHeight // ClickGUI Theme row
            if (controller.clickGuiThemeExpanded) {
                total += measureClickGuiThemeSettingsHeight(density)
            }
        }
        for (row in controller.rowsForCategory(col.category)) {
            total += density.rowHeight
            val exp = controller.expandedFeatureKey
            if (exp != null && exp.first == row.installedModuleId && exp.second == row.featureId) {
                total += measureInlineFeatureSettingsHeight(row, density)
            }
        }
        return total
    }

    private fun measureInlineFeatureSettingsHeight(row: CatalogFeatureRow, density: UiDensityProfile): Int {
        val modId = row.installedModuleId ?: return 0
        val schema = controller.runtime.getFeatureSchema(modId, row.featureId)
        val config = controller.runtime.getFeatureConfig(modId, row.featureId)
        var h = 0
        if (row.canonical && controller.availableProviderCount(row.featureId) > 1) {
            h += density.settingRowHeight + 2
        }
        for (field in schema.fields) {
            h += when (field) {
                is SliderField, is RangeSliderField, is TextField -> density.sliderRowHeight
                is MultiCheckboxField -> {
                    var mh = density.settingRowHeight
                    if (controller.expandedMultiCheckboxKey == Triple(modId, row.featureId, field.key)) {
                        mh += field.options.size * (density.settingRowHeight - 1)
                    }
                    mh
                }
                is StringListField -> {
                    var sh = density.settingRowHeight
                    if (controller.expandedStringListKey == Triple(modId, row.featureId, field.key)) {
                        val items = config?.getStringList(field.key, field.defaultValue) ?: field.defaultValue
                        sh += items.size * (density.settingRowHeight - 1) + density.sliderRowHeight
                    }
                    sh
                }
                is PreviewField -> field.previewHeight.coerceIn(24, 48) + 4
                else -> density.settingRowHeight
            }
        }
        if (row.hasHudAnchor) {
            h += density.settingRowHeight
        }
        return h
    }

    private fun renderCategoryFeatureRows(
        canvas: UiCanvas,
        col: ColumnLayoutState,
        x: Int,
        startY: Int,
        w: Int,
        clipRect: UiRect,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val rows = controller.rowsForCategory(col.category)
        val accentRgb = tokens.accentColor and 0x00FFFFFF
        val enabledFill = UiDrawPrimitives.blendOver(0xEB10141C.toInt(), accentRgb, 0.56)

        var cursorY = startY
        for (row in rows) {
            val rowH = density.rowHeight
            val rawRowRect = UiRect(x, cursorY, w, rowH)
            val clippedRowRect = intersectRect(rawRowRect, clipRect)
            val isExpanded = controller.expandedFeatureKey?.let { it.first == row.installedModuleId && it.second == row.featureId } == true

            if (clippedRowRect != null) {
                val hovered = interactive && clippedRowRect.contains(mouseX.toDouble(), mouseY.toDouble())
                val baseBg = when {
                    row.enabled -> enabledFill
                    else -> tokens.panelBackground
                }
                val bg = if (hovered) UiDrawPrimitives.blendOver(baseBg, 0xFFFFFF, 0.09) else baseBg
                canvas.fillRect(x, cursorY, w, rowH, bg)

                val textColor = when {
                    row.enabled -> 0xFFFFFFFF.toInt()
                    row.installedModuleId == null -> tokens.accentColor
                    hovered -> 0xFFE6EBF5.toInt()
                    else -> 0xFFB8C0CE.toInt()
                }
                val displayText = if (row.installedModuleId == null) "+ ${row.displayName}" else row.displayName
                val textW = canvas.measureText(displayText, density.textScale)
                val textX = if (textW <= w - 12) x + (w - textW) / 2f else (x + 6).toFloat()
                val textY = cursorY + (rowH - canvas.lineHeight(density.textScale)) / 2f + 0.5f
                UiDrawPrimitives.drawTextTruncated(canvas, displayText, textX, textY, w - 12, textColor, density.textScale, shadow = row.enabled)

                if (interactive) {
                    val capturedRow = row
                    clickRegions.add(
                        ClickRegion(
                            rect = clippedRowRect,
                            onLeft = {
                                controller.bringColumnToFront(col.category)
                                val needsInstall = controller.leftClickFeature(capturedRow)
                                if (needsInstall != null) {
                                    modalController.openInstallPrompt(needsInstall, capturedRow.featureId)
                                }
                            },
                            onRight = {
                                controller.bringColumnToFront(col.category)
                                controller.rightClickFeature(capturedRow)
                            },
                        )
                    )
                }
            }

            cursorY += rowH

            if (isExpanded) {
                cursorY = renderInlineFeatureSettings(
                    canvas = canvas,
                    colCategory = col.category,
                    x = x,
                    startY = cursorY,
                    w = w,
                    row = row,
                    clipRect = clipRect,
                    tokens = tokens,
                    density = density,
                    mouseX = mouseX,
                    mouseY = mouseY,
                    interactive = interactive,
                )
            }
        }
    }

    private fun renderInlineFeatureSettings(
        canvas: UiCanvas,
        colCategory: FeatureCategory,
        x: Int,
        startY: Int,
        w: Int,
        row: CatalogFeatureRow,
        clipRect: UiRect,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ): Int {
        val modId = row.installedModuleId ?: return startY
        val schema = controller.runtime.getFeatureSchema(modId, row.featureId)
        val config = controller.runtime.getFeatureConfig(modId, row.featureId) ?: return startY
        val modRecord = controller.runtime.getModule(modId)

        val totalH = measureInlineFeatureSettingsHeight(row, density)
        if (totalH <= 0) return startY

        canvas.fillRect(x, startY, w, totalH, tokens.expandedBodyBackground)
        canvas.fillRect(x, startY, 2, totalH, tokens.accentColor)

        var y = startY
        val padX = 7

        // Provider row ONLY when >1 provider exists for this canonical slot
        if (row.canonical && controller.availableProviderCount(row.featureId) > 1) {
            val rowH = density.settingRowHeight + 2
            val pRect = UiRect(x + 2, y, w - 2, rowH)
            val clipped = intersectRect(pRect, clipRect)
            val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
            if (hov) canvas.fillRect(pRect.x, pRect.y, pRect.w, pRect.h, 0x16FFFFFF)

            val provName = modRecord?.manifest?.name?.substringBefore(' ') ?: modId
            val provW = canvas.measureText(provName, density.metaTextScale)
            val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            UiDrawPrimitives.drawTextTruncated(canvas, "Provider", (x + padX).toFloat(), textY, w - provW - padX * 2 - 6, 0xFF9AA2B1.toInt(), density.metaTextScale)
            canvas.drawText(provName, (x + w - padX - provW).toFloat(), textY, tokens.accentColor, density.metaTextScale)

            if (interactive && clipped != null) {
                val providerRowY = y.coerceAtLeast(clipRect.y)
                clickRegions.add(
                    ClickRegion(clipped, onLeft = {
                        controller.bringColumnToFront(colCategory)
                        controller.openProviderSwap(row.featureId, x + w + 4, providerRowY)
                    })
                )
            }
            y += rowH
        }

        for (field in schema.fields) {
            when (field) {
                is ToggleField -> {
                    val rowH = density.settingRowHeight
                    val on = config.getBoolean(field.key, field.defaultValue)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (hov) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)

                    val pillW = 14
                    val pillH = 7
                    val px = x + w - padX - pillW
                    val py = y + (rowH - pillH) / 2
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, px - (x + padX + 4), if (on) 0xFFEDF0F5.toInt() else 0xFF8A92A3.toInt(), density.metaTextScale)
                    canvas.fillRect(px, py, pillW, pillH, if (on) tokens.accentColor else 0xFF232732.toInt())
                    val knobX = if (on) px + pillW - 6 else px + 1
                    canvas.fillRect(knobX, py + 1, 5, pillH - 2, 0xFFFFFFFF.toInt())

                    if (interactive && clipped != null) {
                        clickRegions.add(ClickRegion(clipped, onLeft = { config.set(field.key, !on) }))
                    }
                    y += rowH
                }

                is DropdownField -> {
                    val rowH = density.settingRowHeight
                    val current = config.getString(field.key, field.defaultValue)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (hov) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)

                    val valMaxW = ((w - padX * 2) * 0.52f).roundToInt().coerceAtLeast(32)
                    val shownVal = UiTextUtils.truncate(current, valMaxW) { canvas.measureText(it, density.metaTextScale) }
                    val valW = canvas.measureText(shownVal, density.metaTextScale)
                    val valX = x + w - padX - valW
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, valX - (x + padX + 4), 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(shownVal, valX.toFloat(), textY, tokens.accentColor, density.metaTextScale)

                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { controller.cycleDropdownField(modId, row.featureId, field, backward = false) },
                                onRight = { controller.cycleDropdownField(modId, row.featureId, field, backward = true) },
                            )
                        )
                    }
                    y += rowH
                }

                is SliderField -> {
                    val rowH = density.sliderRowHeight
                    val value = config.getDouble(field.key, field.defaultValue)
                    val norm = ((value - field.min) / (field.max - field.min)).coerceIn(0.0, 1.0)
                    val sx = x + padX
                    val sy = y + 2
                    val sw = w - padX * 2
                    val sh = rowH - 4
                    val trackRect = UiRect(sx, sy, sw, sh)
                    val clipped = intersectRect(trackRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())

                    canvas.fillRect(sx, sy, sw, sh, if (hov) 0xFF1E222E.toInt() else 0xFF161922.toInt())
                    val fillW = (sw * norm).roundToInt().coerceIn(0, sw)
                    if (fillW > 0) {
                        canvas.fillRect(sx, sy, fillW, sh, tokens.sliderFillColor)
                        canvas.fillRect(sx + (fillW - 1).coerceAtLeast(0), sy, 1, sh, tokens.accentColor)
                    }
                    val valText = formatSliderNumber(value, field.step, field.unitSuffix)
                    val valW = canvas.measureText(valText, density.metaTextScale)
                    val textY = sy + (sh - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (sx + 4).toFloat(), textY, sw - valW - 10, 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(valText, (sx + sw - 4 - valW).toFloat(), textY, 0xFFF2F5FA.toInt(), density.metaTextScale)

                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(clipped, onLeft = {
                                controller.beginFeatureSliderDrag(modId, row.featureId, field, sx, sw, lastMouseX.toDouble())
                            })
                        )
                    }
                    y += rowH
                }

                is RangeSliderField -> {
                    val rowH = density.sliderRowHeight
                    val range = config.getRange(field.key, field.defaultValue)
                    val span = (field.max - field.min).coerceAtLeast(1e-9)
                    val minNorm = ((range.min - field.min) / span).coerceIn(0.0, 1.0)
                    val maxNorm = ((range.max - field.min) / span).coerceIn(minNorm, 1.0)
                    val sx = x + padX
                    val sy = y + 2
                    val sw = w - padX * 2
                    val sh = rowH - 4
                    val trackRect = UiRect(sx, sy, sw, sh)
                    val clipped = intersectRect(trackRect, clipRect)

                    canvas.fillRect(sx, sy, sw, sh, 0xFF161922.toInt())
                    val leftPx = sx + (sw * minNorm).roundToInt()
                    val rightPx = sx + (sw * maxNorm).roundToInt()
                    canvas.fillRect(leftPx, sy, (rightPx - leftPx).coerceAtLeast(2), sh, tokens.sliderFillColor)
                    canvas.fillRect(leftPx, sy, 1, sh, tokens.accentColor)
                    canvas.fillRect((rightPx - 1).coerceAtLeast(leftPx), sy, 1, sh, tokens.accentColor)

                    val rangeText = "${formatSliderNumber(range.min, field.step, "")}-${formatSliderNumber(range.max, field.step, field.unitSuffix)}"
                    val valW = canvas.measureText(rangeText, density.metaTextScale)
                    val textY = sy + (sh - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (sx + 4).toFloat(), textY, sw - valW - 10, 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(rangeText, (sx + sw - 4 - valW).toFloat(), textY, 0xFFF2F5FA.toInt(), density.metaTextScale)

                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(clipped, onLeft = {
                                controller.beginRangeSliderDrag(modId, row.featureId, field, sx, sw, lastMouseX.toDouble())
                            })
                        )
                    }
                    y += rowH
                }

                is ColorField -> {
                    val rowH = density.settingRowHeight
                    val color = config.getColor(field.key, field.defaultValue)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (hov) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)

                    val swSize = 10
                    val swX = x + w - padX - swSize
                    val swY = y + (rowH - swSize) / 2
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, swX - (x + padX + 4), 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.fillRect(swX, swY, swSize, swSize, color)
                    UiDrawPrimitives.strokeRoundedRect(canvas, swX.toFloat(), swY.toFloat(), swSize.toFloat(), swSize.toFloat(), 0f, if (hov) 0xFFFFFFFF.toInt() else 0xFF2D3340.toInt())

                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { controller.cycleColorField(modId, row.featureId, field, backward = false) },
                                onRight = { controller.cycleColorField(modId, row.featureId, field, backward = true) },
                            )
                        )
                    }
                    y += rowH
                }

                is MultiCheckboxField -> {
                    val rowH = density.settingRowHeight
                    val selected = config.getStringSet(field.key, field.defaultValue)
                    val expanded = controller.expandedMultiCheckboxKey == Triple(modId, row.featureId, field.key)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (hov) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)

                    val summary = "${selected.size}/${field.options.size}"
                    val sumW = canvas.measureText(summary, density.metaTextScale)
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, w - sumW - padX * 2 - 4, 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(summary, (x + w - padX - sumW).toFloat(), textY, tokens.accentColor, density.metaTextScale)

                    // Right-click opens dropdown (Odin/Noamm convention); left-click toggles all
                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { controller.toggleAllMultiCheckbox(modId, row.featureId, field) },
                                onRight = { controller.toggleMultiCheckboxExpanded(modId, row.featureId, field.key) },
                            )
                        )
                    }
                    y += rowH

                    if (expanded) {
                        val subH = rowH - 1
                        for (opt in field.options) {
                            val optOn = opt in selected
                            val optRect = UiRect(x + 6, y, w - 8, subH)
                            val optClip = intersectRect(optRect, clipRect)
                            val optHov = interactive && optClip != null && optClip.contains(mouseX.toDouble(), mouseY.toDouble())
                            if (optHov) canvas.fillRect(optRect.x, optRect.y, optRect.w, optRect.h, 0x14FFFFFF)
                            val optY = y + (subH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                            UiDrawPrimitives.drawTextTruncated(canvas, opt, (x + 10).toFloat(), optY, w - 26, if (optOn) 0xFFFFFFFF.toInt() else 0xFF7A8294.toInt(), density.metaTextScale)
                            canvas.fillRect(x + w - padX - 6, y + (subH - 6) / 2, 6, 6, if (optOn) tokens.accentColor else 0xFF232732.toInt())
                            if (interactive && optClip != null) {
                                val capturedOpt = opt
                                clickRegions.add(ClickRegion(optClip, onLeft = { controller.toggleMultiCheckboxOption(modId, row.featureId, field, capturedOpt) }))
                            }
                            y += subH
                        }
                    }
                }

                is SoundField -> {
                    val rowH = density.settingRowHeight
                    val currentSound = config.getString(field.key, field.defaultValue)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (hov) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)

                    val shortName = currentSound.substringAfterLast('.').substringAfterLast(':')
                    val shown = UiTextUtils.truncate(shortName, ((w - padX * 2) * 0.48f).roundToInt().coerceAtLeast(28)) { canvas.measureText(it, density.metaTextScale) }
                    val sw = canvas.measureText(shown, density.metaTextScale)
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, w - sw - padX * 2 - 4, 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(shown, (x + w - padX - sw).toFloat(), textY, tokens.accentColor, density.metaTextScale)

                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = {
                                    val next = controller.cycleSoundField(modId, row.featureId, field, backward = false)
                                    onPlaySound(next)
                                },
                                onRight = { onPlaySound(currentSound) },
                            )
                        )
                    }
                    y += rowH
                }

                is TextField -> {
                    val rowH = density.sliderRowHeight
                    val editing = controller.activeTextEdit?.let {
                        !it.isStringListDraft && it.moduleId == modId && it.featureId == row.featureId && it.fieldKey == field.key
                    } == true
                    val displayVal = if (editing) controller.activeTextEdit!!.buffer else config.getString(field.key, field.defaultValue)
                    val box = UiRect(x + padX, y + 2, w - padX * 2, rowH - 4)
                    val clipped = intersectRect(box, clipRect)

                    canvas.fillRect(box.x, box.y, box.w, box.h, 0xFF141720.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 0f, if (editing) tokens.accentColor else 0xFF282D3A.toInt())
                    val textY = box.y + (box.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    val caret = if (editing && (cursorBlinkFrame / 20L) % 2L == 0L) "|" else ""
                    val valueShown = if (displayVal.isEmpty() && !editing) field.placeholder.ifEmpty { field.label } else "$displayVal$caret"
                    UiDrawPrimitives.drawTextTruncated(
                        canvas,
                        valueShown,
                        (box.x + 4).toFloat(),
                        textY,
                        box.w - 8,
                        if (displayVal.isEmpty() && !editing) 0xFF5A6273.toInt() else 0xFFEDF0F5.toInt(),
                        density.metaTextScale,
                    )

                    if (interactive && clipped != null) {
                        clickRegions.add(ClickRegion(clipped, onLeft = { controller.beginTextFieldEdit(modId, row.featureId, field) }))
                    }
                    y += rowH
                }

                is StringListField -> {
                    val rowH = density.settingRowHeight
                    val items = config.getStringList(field.key, field.defaultValue)
                    val expanded = controller.expandedStringListKey == Triple(modId, row.featureId, field.key)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (hov) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)

                    val cnt = "${items.size}"
                    val cntW = canvas.measureText(cnt, density.metaTextScale)
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, w - cntW - padX * 2 - 4, 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(cnt, (x + w - padX - cntW).toFloat(), textY, tokens.accentColor, density.metaTextScale)

                    // Right-click opens dropdown (Odin/Noamm convention)
                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { controller.beginStringListDraftEdit(modId, row.featureId, field) },
                                onRight = { controller.toggleStringListExpanded(modId, row.featureId, field.key) },
                            )
                        )
                    }
                    y += rowH

                    if (expanded) {
                        val subH = rowH - 1
                        items.forEachIndexed { idx, item ->
                            val itemY = y + (subH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                            UiDrawPrimitives.drawTextTruncated(canvas, item, (x + 10).toFloat(), itemY, w - 28, 0xFFC7CEDB.toInt(), density.metaTextScale)
                            val delRect = UiRect(x + w - padX - 10, y, 10, subH)
                            val delClip = intersectRect(delRect, clipRect)
                            canvas.drawText("x", (delRect.x + 2).toFloat(), itemY, 0xFF828A9C.toInt(), density.metaTextScale)
                            if (interactive && delClip != null) {
                                val capturedIdx = idx
                                clickRegions.add(ClickRegion(delClip, onLeft = { controller.removeStringListItem(modId, row.featureId, field, capturedIdx) }))
                            }
                            y += subH
                        }

                        val addRowH = density.sliderRowHeight
                        val addEditing = controller.activeTextEdit?.let {
                            it.isStringListDraft && it.moduleId == modId && it.featureId == row.featureId && it.fieldKey == field.key
                        } == true
                        val addBox = UiRect(x + padX + 2, y + 2, w - padX * 2 - 2, addRowH - 4)
                        val addClip = intersectRect(addBox, clipRect)
                        canvas.fillRect(addBox.x, addBox.y, addBox.w, addBox.h, 0xFF141720.toInt())
                        UiDrawPrimitives.strokeRoundedRect(canvas, addBox.x.toFloat(), addBox.y.toFloat(), addBox.w.toFloat(), addBox.h.toFloat(), 0f, if (addEditing) tokens.accentColor else 0xFF282D3A.toInt())
                        val caret = if (addEditing && (cursorBlinkFrame / 20L) % 2L == 0L) "|" else ""
                        val draft = if (addEditing) "${controller.activeTextEdit!!.buffer}$caret" else "+ Add..."
                        val draftY = addBox.y + (addBox.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                        UiDrawPrimitives.drawTextTruncated(canvas, draft, (addBox.x + 4).toFloat(), draftY, addBox.w - 8, if (addEditing) 0xFFEDF0F5.toInt() else 0xFF676F80.toInt(), density.metaTextScale)
                        if (interactive && addClip != null) {
                            clickRegions.add(ClickRegion(addClip, onLeft = { controller.beginStringListDraftEdit(modId, row.featureId, field) }))
                        }
                        y += addRowH
                    }
                }

                is KeybindField -> {
                    val rowH = density.settingRowHeight
                    val capturing = controller.isCapturingKeybind(modId, row.featureId, field.key)
                    val currentKey = config.getKeybind(field.key, field.defaultValue)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (hov) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)

                    val badge = if (capturing) "..." else UiTextUtils.formatKeyCode(currentKey)
                    val bw = canvas.measureText(badge, density.metaTextScale)
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, w - bw - padX * 2 - 4, 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(badge, (x + w - padX - bw).toFloat(), textY, if (capturing) tokens.accentColor else 0xFF9AA2B1.toInt(), density.metaTextScale)

                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { controller.beginKeybindCapture(modId, row.featureId, field) },
                                onRight = { config.set(field.key, -1) },
                            )
                        )
                    }
                    y += rowH
                }

                is PreviewField -> {
                    val ph = field.previewHeight.coerceIn(24, 48)
                    canvas.fillRect(x + padX, y + 2, w - padX * 2, ph, 0xFF151822.toInt())
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX + 4).toFloat(), (y + 6).toFloat(), w - padX * 2 - 8, 0xFF7D8596.toInt(), density.metaTextScale)
                    y += ph + 4
                }
            }
        }

        if (row.hasHudAnchor) {
            val rowH = density.settingRowHeight
            val hudRect = UiRect(x + 2, y, w - 2, rowH)
            val hudClip = intersectRect(hudRect, clipRect)
            val hov = interactive && hudClip != null && hudClip.contains(mouseX.toDouble(), mouseY.toDouble())
            if (hov) canvas.fillRect(hudRect.x, hudRect.y, hudRect.w, hudRect.h, 0x16FFFFFF)
            val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            UiDrawPrimitives.drawTextTruncated(canvas, "Edit HUD", (x + padX).toFloat(), textY, w - padX * 2, tokens.accentColor, density.metaTextScale)
            if (interactive && hudClip != null) {
                clickRegions.add(ClickRegion(hudClip, onLeft = onOpenHudEditor))
            }
            y += rowH
        }
        return y
    }

    // -------------------------------------------------------------------------
    // General Column (Right-click ClickGUI Theme to open settings, Odin style)
    // -------------------------------------------------------------------------

    private fun renderGeneralColumnBody(
        canvas: UiCanvas,
        col: ColumnLayoutState,
        x: Int,
        startY: Int,
        w: Int,
        clipRect: UiRect,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        var y = startY
        val cfg = controller.runtime.currentConfig()
        val padX = 7
        val accentRgb = tokens.accentColor and 0x00FFFFFF
        val enabledFill = UiDrawPrimitives.blendOver(0xEB10141C.toInt(), accentRgb, 0.56)

        // ClickGUI Theme row — RIGHT-CLICK opens/closes dropdown (Odin/Noamm convention!)
        val rowH = density.rowHeight
        val hdrRect = UiRect(x, y, w, rowH)
        val hdrClip = intersectRect(hdrRect, clipRect)
        val hdrHov = interactive && hdrClip != null && hdrClip.contains(mouseX.toDouble(), mouseY.toDouble())
        val bg = if (controller.clickGuiThemeExpanded) enabledFill else tokens.panelBackground
        canvas.fillRect(x, y, w, rowH, if (hdrHov) UiDrawPrimitives.blendOver(bg, 0xFFFFFF, 0.08) else bg)

        val label = "ClickGUI"
        val lw = canvas.measureText(label, density.textScale)
        val lx = x + (w - lw) / 2f
        val ly = y + (rowH - canvas.lineHeight(density.textScale)) / 2f + 0.5f
        canvas.drawText(label, lx, ly, if (controller.clickGuiThemeExpanded) 0xFFFFFFFF.toInt() else 0xFFD5DBE6.toInt(), density.textScale, shadow = controller.clickGuiThemeExpanded)

        if (interactive && hdrClip != null) {
            clickRegions.add(
                ClickRegion(
                    rect = hdrClip,
                    onLeft = { controller.bringColumnToFront(FeatureCategory.GENERAL) },
                    onRight = {
                        controller.bringColumnToFront(FeatureCategory.GENERAL)
                        controller.clickGuiThemeExpanded = !controller.clickGuiThemeExpanded
                    },
                )
            )
        }
        y += rowH
        if (controller.clickGuiThemeExpanded) {
            val bodyH = measureClickGuiThemeSettingsHeight(density)
            canvas.fillRect(x, y, w, bodyH, tokens.expandedBodyBackground)
            canvas.fillRect(x, y, 2, bodyH, tokens.accentColor)

        // 1. UI Tint swatches
        val swRowH = density.settingRowHeight + 2
        val swSize = 8
        val swGap = 4
        val totalSwW = GeneralUiTintConfig.PRESET_SWATCHES.size * swSize + (GeneralUiTintConfig.PRESET_SWATCHES.size - 1) * swGap
        val startSwX = x + w - padX - totalSwW
        val swY = y + (swRowH - swSize) / 2
        val labelY = y + (swRowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
        UiDrawPrimitives.drawTextTruncated(canvas, "Tint", (x + padX).toFloat(), labelY, startSwX - (x + padX + 4), 0xFFD5DBE6.toInt(), density.metaTextScale)

        GeneralUiTintConfig.PRESET_SWATCHES.forEachIndexed { idx, rgb ->
            val sx = startSwX + idx * (swSize + swGap)
            val selected = (cfg.accentRgb and 0x00FFFFFF) == (rgb and 0x00FFFFFF)
            canvas.fillRect(sx, swY, swSize, swSize, GeneralUiTintConfig.withAlpha(rgb, 0xFF))
            if (selected) {
                UiDrawPrimitives.strokeRoundedRect(canvas, (sx - 1).toFloat(), (swY - 1).toFloat(), (swSize + 2).toFloat(), (swSize + 2).toFloat(), 0f, 0xFFFFFFFF.toInt())
            }
            val swClip = intersectRect(UiRect(sx - 1, swY - 1, swSize + 2, swSize + 2), clipRect)
            if (interactive && swClip != null) {
                val captured = rgb
                clickRegions.add(ClickRegion(swClip, onLeft = { controller.selectAccentColor(captured) }))
            }
        }
        y += swRowH

        // 2. Surface Tint slider
        y = renderThemeSliderRow(
            canvas, x, y, w, padX, "Surface", "${(cfg.surfaceTintIntensity * 100).roundToInt()}%",
            cfg.surfaceTintIntensity, clipRect, tokens, density, mouseX, mouseY, interactive,
        ) { sx, sw -> controller.beginThemeSurfaceSliderDrag(sx, sw, lastMouseX.toDouble()) }

        // 3. Opacity slider
        val opNorm = ((cfg.panelOpacity - 0.25) / 0.75).coerceIn(0.0, 1.0)
        y = renderThemeSliderRow(
            canvas, x, y, w, padX, "Opacity", "${(cfg.panelOpacity * 100).roundToInt()}%",
            opNorm, clipRect, tokens, density, mouseX, mouseY, interactive,
        ) { sx, sw -> controller.beginThemeOpacitySliderDrag(sx, sw, lastMouseX.toDouble()) }

        // 4. Tint HUDs toggle
        val hudRowH = density.settingRowHeight
        val hudRect = UiRect(x + 2, y, w - 2, hudRowH)
        val hudClip = intersectRect(hudRect, clipRect)
        val hudHov = interactive && hudClip != null && hudClip.contains(mouseX.toDouble(), mouseY.toDouble())
        if (hudHov) canvas.fillRect(hudRect.x, hudRect.y, hudRect.w, hudRect.h, 0x16FFFFFF)
        val pillW = 14
        val pillH = 7
        val px = x + w - padX - pillW
        val py = y + (hudRowH - pillH) / 2
        UiDrawPrimitives.drawTextTruncated(canvas, "Tint HUDs", (x + padX).toFloat(), y + (hudRowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, px - (x + padX + 4), 0xFFD5DBE6.toInt(), density.metaTextScale)
        canvas.fillRect(px, py, pillW, pillH, if (cfg.tintModuleHuds) tokens.accentColor else 0xFF232732.toInt())
        canvas.fillRect(if (cfg.tintModuleHuds) px + pillW - 6 else px + 1, py + 1, 5, pillH - 2, 0xFFFFFFFF.toInt())
        if (interactive && hudClip != null) {
            clickRegions.add(ClickRegion(hudClip, onLeft = { controller.toggleTintModuleHuds() }))
        }
        y += hudRowH

        // 5. UI Scale cycler
        val scaleRowH = density.settingRowHeight
        val scaleRect = UiRect(x + 2, y, w - 2, scaleRowH)
        val scaleClip = intersectRect(scaleRect, clipRect)
        val scaleHov = interactive && scaleClip != null && scaleClip.contains(mouseX.toDouble(), mouseY.toDouble())
        if (scaleHov) canvas.fillRect(scaleRect.x, scaleRect.y, scaleRect.w, scaleRect.h, 0x16FFFFFF)
        val scaleStr = controller.scaleDisplayLabel()
        val scaleW = canvas.measureText(scaleStr, density.metaTextScale)
        val stY = y + (scaleRowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
        UiDrawPrimitives.drawTextTruncated(canvas, "Scale", (x + padX).toFloat(), stY, w - padX * 2 - scaleW - 4, 0xFFD5DBE6.toInt(), density.metaTextScale)
        canvas.drawText(scaleStr, (x + w - padX - scaleW).toFloat(), stY, tokens.accentColor, density.metaTextScale)
        if (interactive && scaleClip != null) {
            clickRegions.add(ClickRegion(scaleClip, onLeft = { controller.cycleClickGuiScale() }))
        }
        y += scaleRowH

        // 6. Reset Layout
        val resetRowH = density.settingRowHeight
        val resetRect = UiRect(x + 2, y, w - 2, resetRowH)
        val resetClip = intersectRect(resetRect, clipRect)
        val resetHov = interactive && resetClip != null && resetClip.contains(mouseX.toDouble(), mouseY.toDouble())
        if (resetHov) canvas.fillRect(resetRect.x, resetRect.y, resetRect.w, resetRect.h, 0x16FFFFFF)
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            "Reset Layout",
            (x + padX).toFloat(),
            y + (resetRowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f,
            w - padX * 2,
            if (resetHov) tokens.accentColor else 0xFF7D8596.toInt(),
            density.metaTextScale,
        )
        if (interactive && resetClip != null) {
            clickRegions.add(ClickRegion(resetClip, onLeft = { controller.resetLayout(lastViewportW, lastViewportH) }))
        }
        y += resetRowH
        }

        // Render module-provided General features beneath ClickGUI
        renderCategoryFeatureRows(
            canvas = canvas,
            col = col,
            x = x,
            startY = y,
            w = w,
            clipRect = clipRect,
            tokens = tokens,
            density = density,
            mouseX = mouseX,
            mouseY = mouseY,
            interactive = interactive,
        )
    }

    private fun renderThemeSliderRow(
        canvas: UiCanvas,
        x: Int,
        y: Int,
        w: Int,
        padX: Int,
        label: String,
        valueText: String,
        norm: Double,
        clipRect: UiRect,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
        onStartDrag: (Int, Int) -> Unit,
    ): Int {
        val rowH = density.sliderRowHeight
        val sx = x + padX
        val sy = y + 2
        val sw = w - padX * 2
        val sh = rowH - 4
        val trackRect = UiRect(sx, sy, sw, sh)
        val clipped = intersectRect(trackRect, clipRect)
        val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())

        canvas.fillRect(sx, sy, sw, sh, if (hov) 0xFF1E222E.toInt() else 0xFF161922.toInt())
        val fillW = (sw * norm.coerceIn(0.0, 1.0)).roundToInt().coerceIn(0, sw)
        if (fillW > 0) {
            canvas.fillRect(sx, sy, fillW, sh, tokens.sliderFillColor)
            canvas.fillRect(sx, sy + sh - 1, fillW, 1, tokens.accentColor)
        }
        val valW = canvas.measureText(valueText, density.metaTextScale)
        val textY = sy + (sh - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
        UiDrawPrimitives.drawTextTruncated(canvas, label, (sx + 4).toFloat(), textY, sw - valW - 10, 0xFFD5DBE6.toInt(), density.metaTextScale)
        canvas.drawText(valueText, (sx + sw - 4 - valW).toFloat(), textY, 0xFFF2F5FA.toInt(), density.metaTextScale)

        if (interactive && clipped != null) {
            clickRegions.add(ClickRegion(clipped, onLeft = { onStartDrag(sx, sw) }))
        }
        return y + rowH
    }

    // -------------------------------------------------------------------------
    // Compact Provider Swap Popover
    // -------------------------------------------------------------------------

    private fun renderProviderPopover(
        canvas: UiCanvas,
        popover: ProviderSwapPopover,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        dockTopY: Int,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val rowH = density.rowHeight + 2
        val w = 186.coerceAtMost(viewportWidth - 16)
        val h = 10 + popover.options.size.coerceAtLeast(1) * rowH + 18
        val x = popover.anchorX.coerceIn(8, (viewportWidth - w - 8).coerceAtLeast(8))
        val y = popover.anchorY.coerceIn(8, (dockTopY - h - 8).coerceAtLeast(8))
        val popRect = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 2f)
        canvas.fillRect(x, y, w, h, 0xF5161922.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 2f, 0xFF3A4358.toInt())

        if (interactive) {
            clickRegions.add(ClickRegion(popRect))
        }

        var ry = y + 5
        for (opt in popover.options) {
            val optRect = UiRect(x + 4, ry, w - 8, rowH - 2)
            val hov = interactive && optRect.contains(mouseX.toDouble(), mouseY.toDouble())
            when {
                opt.active -> canvas.fillRect(optRect.x, optRect.y, optRect.w, optRect.h, 0xFF21293A.toInt())
                hov -> canvas.fillRect(optRect.x, optRect.y, optRect.w, optRect.h, 0xFF1C2230.toInt())
            }
            val right = when {
                opt.active -> "active"
                opt.installed -> opt.version
                else -> "Get"
            }
            val rw = canvas.measureText(right, density.metaTextScale)
            val textY = optRect.y + (optRect.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            UiDrawPrimitives.drawTextTruncated(
                canvas,
                opt.displayName,
                (optRect.x + 6).toFloat(),
                textY,
                optRect.w - rw - 16,
                if (opt.active) 0xFFF2F5FA.toInt() else 0xFFC7CEDB.toInt(),
                density.metaTextScale,
            )
            canvas.drawText(right, (optRect.right - 6 - rw).toFloat(), textY, if (opt.active || !opt.installed) tokens.accentColor else 0xFF676F80.toInt(), density.metaTextScale)

            if (interactive) {
                val captured = opt
                clickRegions.add(
                    ClickRegion(optRect, onLeft = {
                        val needsInstall = controller.selectProviderOption(captured)
                        if (needsInstall != null) {
                            modalController.openInstallPrompt(needsInstall, popover.canonicalSlotId)
                        }
                    })
                )
            }
            ry += rowH
        }
        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 6, ry + 1, w - 12, 0xFF252B3B.toInt())
        UiDrawPrimitives.drawTextTruncated(canvas, "Shared HUD anchor preserved", (x + 8).toFloat(), (ry + 5).toFloat(), w - 16, 0xFF6F788A.toInt(), density.metaTextScale)
    }

    // -------------------------------------------------------------------------
    // Compact Modules Overlay Drawer
    // -------------------------------------------------------------------------

    private fun renderModulesOverlay(
        canvas: UiCanvas,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        viewportHeight: Int,
        dockRect: UiRect,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val bounds = modulesController.computeBounds(viewportWidth, viewportHeight, dockRect.y)
        val x = bounds.x
        val y = bounds.y
        val w = bounds.w
        val h = bounds.h
        val topBarH = if (density.compact) 26 else 32
        val footerH = if (density.compact) 20 else 24

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 3f, offsetY = 4f, spread = 4f, maxAlpha = 0x55)
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 3f, tokens.panelBackground)
        canvas.fillRect(x, y, w, topBarH, 0xFF16181F.toInt())
        canvas.fillRect(x, y, w, 2, tokens.accentColor)
        UiDrawPrimitives.drawHorizontalDivider(canvas, x, y + topBarH, w, 0xFF232732.toInt())

        if (interactive) {
            clickRegions.add(ClickRegion(bounds))
        }

        val tabs = listOf(
            ModulesOverlayTab.INSTALLED to "Installed (${modulesController.installedRows().size})",
            ModulesOverlayTab.REGISTRY to "Registry",
            ModulesOverlayTab.LIBRARIES to "Libraries (${modulesController.libraryModules().size})",
            ModulesOverlayTab.ALPHA to if (controller.runtime.unsafeAlphaEnabled) "Alpha (On)" else "Alpha",
        )
        var tx = x + 12
        val tabTextY = y + 2 + (topBarH - 2 - canvas.lineHeight(density.textScale)) / 2f
        for ((tab, label) in tabs) {
            val active = modulesController.activeTab == tab
            val tw = canvas.measureText(label, density.textScale)
            val tabRect = UiRect(tx - 4, y + 2, tw + 8, topBarH - 4)
            val hov = interactive && tabRect.contains(mouseX.toDouble(), mouseY.toDouble())
            canvas.drawText(
                label,
                tx.toFloat(),
                tabTextY,
                when {
                    active -> 0xFFF2F5FA.toInt()
                    hov -> 0xFFC7CEDB.toInt()
                    else -> 0xFF7D8596.toInt()
                },
                density.textScale,
            )
            if (active) canvas.fillRect(tx, y + topBarH - 2, tw, 2, tokens.accentColor)
            if (interactive) {
                val captured = tab
                clickRegions.add(ClickRegion(tabRect, onLeft = { modulesController.selectTab(captured) }))
            }
            tx += tw + 12
        }

        val closeRect = UiRect(x + w - 22, y + 3, 18, topBarH - 6)
        val closeHov = interactive && closeRect.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawCloseIcon(canvas, closeRect.centerX.toFloat(), closeRect.centerY.toFloat(), 3f, if (closeHov) 0xFFFFFFFF.toInt() else 0xFF7D8596.toInt())
        if (interactive) {
            clickRegions.add(
                ClickRegion(closeRect, onLeft = {
                    modulesController.searchFocused = false
                    controller.modulesOverlayOpen = false
                })
            )
        }

        val searchBoxX = tx + 6
        val searchBoxW = (closeRect.x - 6) - searchBoxX
        if (searchBoxW >= 96) {
            val sbH = (topBarH - 8).coerceAtLeast(16)
            val sbY = y + (topBarH - sbH) / 2 + 1
            val sbRect = UiRect(searchBoxX, sbY, searchBoxW, sbH)
            canvas.fillRect(sbRect.x, sbRect.y, sbRect.w, sbRect.h, 0xFF0F1015.toInt())
            UiDrawPrimitives.strokeRoundedRect(canvas, sbRect.x.toFloat(), sbRect.y.toFloat(), sbRect.w.toFloat(), sbRect.h.toFloat(), 0f, if (modulesController.searchFocused) tokens.accentColor else 0xFF262A35.toInt())
            val caret = if (modulesController.searchFocused && (cursorBlinkFrame / 20L) % 2L == 0L) "|" else ""
            val sbText = if (modulesController.searchOrGitUrl.isEmpty() && !modulesController.searchFocused) "Search or Git URL..." else "${modulesController.searchOrGitUrl}$caret"
            val sbTextY = sbY + (sbH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            UiDrawPrimitives.drawTextTruncated(canvas, sbText, (sbRect.x + 6).toFloat(), sbTextY, sbRect.w - 10, if (modulesController.searchOrGitUrl.isEmpty() && !modulesController.searchFocused) 0xFF676F80.toInt() else 0xFFEDF0F5.toInt(), density.metaTextScale)
            if (interactive) {
                clickRegions.add(ClickRegion(sbRect, onLeft = { modulesController.searchFocused = true }))
            }
        }

        val bodyRect = UiRect(x + 1, y + topBarH + 1, w - 2, (h - topBarH - footerH - 2).coerceAtLeast(32))
        val contentH = measureModulesTabContentHeight(w, density)
        modulesController.updateScrollBounds(contentH, bodyRect.h)

        if (interactive) {
            scrollZones.add(ScrollZone(bodyRect) { delta -> modulesController.scroll(delta) })
        }

        canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
        val contentW = if (modulesController.maxScroll > 0) w - 5 else w
        var ry = bodyRect.y - modulesController.scrollOffset

        when (modulesController.activeTab) {
            ModulesOverlayTab.INSTALLED -> {
                for (row in modulesController.installedRows()) {
                    val mod = row.record.manifest
                    val rowH = if (density.compact) 24 else 28
                    val rowRect = UiRect(x + 1, ry, contentW - 2, rowH)
                    val rowClip = intersectRect(rowRect, bodyRect)
                    val rowHov = interactive && rowClip != null && rowClip.contains(mouseX.toDouble(), mouseY.toDouble())
                    val rowBg = when {
                        row.expanded -> 0xFF181C26.toInt()
                        rowHov -> UiDrawPrimitives.blendOver(tokens.panelBackground, 0xFFFFFF, 0.05)
                        else -> tokens.panelBackground
                    }
                    canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, rowBg)
                    if (row.expanded) canvas.fillRect(x + 1, ry, 2, rowH, tokens.accentColor)

                    val countText = "${row.enabledCount}/${row.totalCount}"
                    val cntW = canvas.measureText(countText, density.metaTextScale)
                    val cntX = x + contentW - 12 - cntW
                    val titleY = ry + (rowH - canvas.lineHeight(density.textScale)) / 2f + 0.5f
                    val metaY = ry + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f

                    val drawnName = UiDrawPrimitives.drawTextTruncated(canvas, mod.name, (x + 12).toFloat(), titleY, (cntX - (x + 20)).coerceAtLeast(48), 0xFFF2F5FA.toInt(), density.textScale)
                    val repoX = x + 12 + canvas.measureText(drawnName, density.textScale) + 8
                    val repoMaxW = cntX - repoX - 10
                    if (repoMaxW > 48) {
                        UiDrawPrimitives.drawTextTruncated(canvas, "v${mod.version}", repoX.toFloat(), metaY, repoMaxW, 0xFF676F80.toInt(), density.metaTextScale)
                    }
                    canvas.drawText(countText, cntX.toFloat(), metaY, 0xFF9AA2B1.toInt(), density.metaTextScale)

                    if (interactive && rowClip != null) {
                        val capturedId = mod.id
                        clickRegions.add(
                            ClickRegion(
                                rect = rowClip,
                                onLeft = { modulesController.toggleAccordion(capturedId) },
                                onRight = { modulesController.toggleAccordion(capturedId) },
                            )
                        )
                    }
                    ry += rowH

                    if (row.expanded) {
                        ry = renderExpandedModuleBody(canvas, row, x, ry, contentW, bodyRect, tokens, density, mouseX, mouseY, interactive)
                    } else {
                        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 10, ry - 1, contentW - 20, 0xFF1B1E27.toInt())
                    }
                }
            }
            ModulesOverlayTab.LIBRARIES -> {
                for (lib in modulesController.libraryModules()) {
                    val rowH = 22
                    UiDrawPrimitives.drawTextTruncated(canvas, "${lib.manifest.name} v${lib.manifest.version} · ${lib.manifest.exportedPackages.joinToString()}", (x + 12).toFloat(), (ry + 6).toFloat(), contentW - 24, 0xFFDCE1EA.toInt(), density.metaTextScale)
                    ry += rowH
                }
            }
            ModulesOverlayTab.REGISTRY -> {
                val results = modulesController.registryResults()
                if (results.isEmpty()) {
                    canvas.drawText("Paste a Git repo URL above and press Enter.", (x + 12).toFloat(), (ry + 10).toFloat(), 0xFF7D8596.toInt(), density.metaTextScale)
                }
                for (rel in results) {
                    val rowH = 24
                    val btnRect = UiRect(x + contentW - 56, ry + 3, 46, rowH - 6)
                    val btnClip = intersectRect(btnRect, bodyRect)
                    canvas.fillRect(btnRect.x, btnRect.y, btnRect.w, btnRect.h, 0xFF1A2436.toInt())
                    val iw = canvas.measureText("Install", density.metaTextScale)
                    canvas.drawText("Install", (btnRect.centerX - iw / 2).toFloat(), btnRect.y + (btnRect.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, tokens.accentColor, density.metaTextScale)
                    UiDrawPrimitives.drawTextTruncated(canvas, "${rel.manifest.name} v${rel.manifest.version}", (x + 12).toFloat(), ry + (rowH - canvas.lineHeight(density.textScale)) / 2f, btnRect.x - (x + 18), 0xFFDCE1EA.toInt(), density.textScale)
                    if (interactive && btnClip != null) {
                        val captured = rel
                        clickRegions.add(ClickRegion(btnClip, onLeft = { modalController.openInstallPrompt(captured) }))
                    }
                    ry += rowH
                }
            }
            ModulesOverlayTab.ALPHA -> {
                if (!controller.runtime.unsafeAlphaEnabled) {
                    val card = UiRect(x + 12, ry + 8, contentW - 24, 30)
                    val cardClip = intersectRect(card, bodyRect)
                    canvas.fillRect(card.x, card.y, card.w, card.h, 0xFF1E1316.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, card.x.toFloat(), card.y.toFloat(), card.w.toFloat(), card.h.toFloat(), 0f, 0xFF5C2329.toInt())
                    UiDrawPrimitives.drawTextTruncated(canvas, "Alpha Mixin channel is OFF. Click to enable (unsandboxed).", (card.x + 10).toFloat(), card.y + (card.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, card.w - 20, tokens.semanticCrashRed, density.metaTextScale)
                    if (interactive && cardClip != null) {
                        clickRegions.add(ClickRegion(cardClip, onLeft = { controller.runtime.unsafeAlphaEnabled = true }))
                    }
                } else {
                    for (rel in modulesController.alphaResults()) {
                        val rowH = 24
                        val btnRect = UiRect(x + contentW - 56, ry + 3, 46, rowH - 6)
                        val btnClip = intersectRect(btnRect, bodyRect)
                        canvas.fillRect(btnRect.x, btnRect.y, btnRect.w, btnRect.h, 0xFF3A1A1E.toInt())
                        val rw = canvas.measureText("Review", density.metaTextScale)
                        canvas.drawText("Review", (btnRect.centerX - rw / 2).toFloat(), btnRect.y + (btnRect.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, 0xFFFFFFFF.toInt(), density.metaTextScale)
                        UiDrawPrimitives.drawTextTruncated(canvas, "${rel.manifest.name} (${rel.manifest.alphaMixins?.corePr})", (x + 12).toFloat(), ry + (rowH - canvas.lineHeight(density.textScale)) / 2f, btnRect.x - (x + 18), tokens.semanticCrashRed, density.textScale)
                        if (interactive && btnClip != null) {
                            val captured = rel
                            clickRegions.add(ClickRegion(btnClip, onLeft = { modalController.openInstallPrompt(captured) }))
                        }
                        ry += rowH
                    }
                }
            }
        }
        canvas.popScissor()

        if (modulesController.maxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, x + w - 4, bodyRect.y + 2, bodyRect.h - 4, modulesController.scrollOffset, modulesController.maxScroll, contentH, tokens.accentColor)
        }

        val footerY = y + h - footerH
        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 1, footerY, w - 2, 0xFF222530.toInt())
        val statusText = modulesController.lastStatusMessage ?: "Strata · Fabric $runningMcVersion · ${modulesController.installedRows().size} modules"
        UiDrawPrimitives.drawTextTruncated(canvas, statusText, (x + 12).toFloat(), footerY + (footerH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, w - 24, 0xFF676F80.toInt(), density.metaTextScale)
        UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 3f, 0xFF262A35.toInt())
    }

    private fun renderExpandedModuleBody(
        canvas: UiCanvas,
        row: InstalledModuleAccordionRow,
        x: Int,
        y: Int,
        w: Int,
        bodyClip: UiRect,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ): Int {
        val mod = row.record.manifest
        val cols = modulesController.featureTileColumnsForWidth(w)
        val tileH = if (density.compact) 18 else 21
        val gridRows = if (row.tiles.isEmpty()) 0 else (row.tiles.size + cols - 1) / cols
        val actionBarH = 22
        val bodyH = 8 + gridRows * (tileH + 3) + 6 + actionBarH

        canvas.fillRect(x + 1, y, w - 2, bodyH, tokens.expandedBodyBackground)
        canvas.fillRect(x + 1, y, 2, bodyH, tokens.accentSoftColor)

        val colW = if (cols == 2) (w - 30) / 2 else (w - 24)
        row.tiles.forEachIndexed { idx, tile ->
            val cx = x + 12 + (idx % cols) * (colW + 6)
            val cy = y + 6 + (idx / cols) * (tileH + 3)
            val tileRect = UiRect(cx, cy, colW, tileH)
            val tileClip = intersectRect(tileRect, bodyClip)
            val hov = interactive && tileClip != null && tileClip.contains(mouseX.toDouble(), mouseY.toDouble())
            val fill = if (tile.enabled) tokens.activeRowBackground else 0xFF14171F.toInt()
            canvas.fillRect(cx, cy, colW, tileH, if (hov) UiDrawPrimitives.blendOver(fill, 0xFFFFFF, 0.06) else fill)
            if (tile.enabled) canvas.fillRect(cx, cy, 2, tileH, tokens.accentColor)

            val badge = when {
                tile.enabled -> "on"
                tile.conflictProviderName != null -> "${tile.conflictProviderName}"
                else -> "off"
            }
            val bw = canvas.measureText(badge, density.metaTextScale)
            val ty = cy + (tileH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            UiDrawPrimitives.drawTextTruncated(canvas, tile.displayName, (cx + 6).toFloat(), ty, colW - bw - 16, if (tile.enabled) 0xFFFFFFFF.toInt() else 0xFF828A9C.toInt(), density.metaTextScale)
            canvas.drawText(badge, (cx + colW - 6 - bw).toFloat(), ty, if (tile.enabled) tokens.accentColor else if (tile.conflictProviderName != null) tokens.semanticSandboxWarningAmber else 0xFF4F5666.toInt(), density.metaTextScale)
            if (interactive && tileClip != null) {
                val capturedModId = mod.id
                val capturedFeatId = tile.featureId
                clickRegions.add(ClickRegion(tileClip, onLeft = { modulesController.toggleFeatureInPack(capturedModId, capturedFeatId) }))
            }
        }

        val actY = y + bodyH - actionBarH
        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 12, actY, w - 24, 0xFF1B1E27.toInt())
        val actTy = actY + (actionBarH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f

        val enW = canvas.measureText("Enable All", density.metaTextScale)
        val enClip = intersectRect(UiRect(x + 10, actY + 2, enW + 8, actionBarH - 4), bodyClip)
        canvas.drawText("Enable All", (x + 12).toFloat(), actTy, tokens.accentColor, density.metaTextScale)
        if (interactive && enClip != null) clickRegions.add(ClickRegion(enClip, onLeft = { modulesController.enableWholePack(mod.id) }))

        val disX = x + 12 + enW + 14
        val disW = canvas.measureText("Disable All", density.metaTextScale)
        val disClip = intersectRect(UiRect(disX - 2, actY + 2, disW + 6, actionBarH - 4), bodyClip)
        canvas.drawText("Disable All", disX.toFloat(), actTy, 0xFF828A9C.toInt(), density.metaTextScale)
        if (interactive && disClip != null) clickRegions.add(ClickRegion(disClip, onLeft = { modulesController.disableAll(mod.id) }))

        val unW = canvas.measureText("Uninstall", density.metaTextScale)
        val unX = x + w - 12 - unW
        val unClip = intersectRect(UiRect(unX - 4, actY + 2, unW + 8, actionBarH - 4), bodyClip)
        canvas.drawText("Uninstall", unX.toFloat(), actTy, tokens.semanticCrashRed, density.metaTextScale)
        if (interactive && unClip != null) clickRegions.add(ClickRegion(unClip, onLeft = { modulesController.uninstallModule(mod.id) }))

        return y + bodyH
    }

    private fun measureModulesTabContentHeight(overlayWidth: Int, density: UiDensityProfile): Int {
        return when (modulesController.activeTab) {
            ModulesOverlayTab.INSTALLED -> {
                val cols = modulesController.featureTileColumnsForWidth(overlayWidth)
                val rowH = if (density.compact) 24 else 28
                val tileH = if (density.compact) 18 else 21
                modulesController.installedRows().sumOf { row ->
                    var h = rowH
                    if (row.expanded) {
                        val gridRows = if (row.tiles.isEmpty()) 0 else (row.tiles.size + cols - 1) / cols
                        h += 8 + gridRows * (tileH + 3) + 6 + 22
                    }
                    h
                }.coerceAtLeast(32)
            }
            ModulesOverlayTab.LIBRARIES -> (modulesController.libraryModules().size * 22).coerceAtLeast(32)
            ModulesOverlayTab.REGISTRY -> (modulesController.registryResults().size * 24).coerceAtLeast(32)
            ModulesOverlayTab.ALPHA -> (modulesController.alphaResults().size * 24).coerceAtLeast(46)
        }
    }

    // -------------------------------------------------------------------------
    // Minimal Bottom Search & Utility Bar (Odin/Noamm clean style)
    // -------------------------------------------------------------------------

    private fun renderBottomDock(
        canvas: UiCanvas,
        dockRect: UiRect,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val dx = dockRect.x
        val dy = dockRect.y
        val dockW = dockRect.w
        val dockH = dockRect.h

        canvas.fillRect(dx, dy, dockW, dockH, 0xEC111318.toInt())
        UiDrawPrimitives.strokeRoundedRect(
            canvas,
            dx.toFloat(),
            dy.toFloat(),
            dockW.toFloat(),
            dockH.toFloat(),
            2f,
            if (searchFocused) tokens.accentColor else 0xFF252832.toInt(),
        )

        val scale = density.metaTextScale
        val textY = dy + (dockH - canvas.lineHeight(scale)) / 2f + 0.5f

        val devW = 30
        val profLabel = controller.runtime.activeProfileName
        val profW = (canvas.measureText(profLabel, scale) + 12).coerceIn(30, 56)
        val hudW = 32
        val modsW = 48

        val devX = dx + dockW - devW
        val profX = devX - profW
        val hudX = profX - hudW
        val modsX = hudX - modsW
        val searchEndX = modsX - 2

        // Clean Search... field (matches Odin/Noamm bottom search bar)
        val searchRect = UiRect(dx + 2, dy + 2, (searchEndX - dx - 4).coerceAtLeast(48), dockH - 4)
        val caret = if (searchFocused && (cursorBlinkFrame / 20L) % 2L == 0L) "|" else ""
        val searchText = if (controller.searchQuery.isEmpty() && !searchFocused) "Search Strata..." else "${controller.searchQuery}$caret"
        val searchColor = if (controller.searchQuery.isEmpty() && !searchFocused) 0xFF6B7280.toInt() else 0xFFF2F5FA.toInt()
        UiDrawPrimitives.drawTextTruncated(canvas, searchText, (dx + 10).toFloat(), textY, searchRect.w - 14, searchColor, scale)
        if (interactive) {
            clickRegions.add(ClickRegion(searchRect, onLeft = { searchFocused = true }))
        }

        val divY = dy + 5
        val divH = dockH - 10
        UiDrawPrimitives.drawVerticalDivider(canvas, modsX, divY, divH, 0xFF232732.toInt())
        UiDrawPrimitives.drawVerticalDivider(canvas, hudX, divY, divH, 0xFF232732.toInt())
        UiDrawPrimitives.drawVerticalDivider(canvas, profX, divY, divH, 0xFF232732.toInt())
        UiDrawPrimitives.drawVerticalDivider(canvas, devX, divY, divH, 0xFF232732.toInt())

        // Modules
        val modsRect = UiRect(modsX + 2, dy + 2, modsW - 4, dockH - 4)
        val modsHov = interactive && modsRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (controller.modulesOverlayOpen || modsHov) canvas.fillRect(modsRect.x, modsRect.y, modsRect.w, modsRect.h, if (controller.modulesOverlayOpen) 0xFF1C2434.toInt() else 0x16FFFFFF)
        val mTw = canvas.measureText("Modules", scale)
        canvas.drawText("Modules", (modsRect.centerX - mTw / 2).toFloat(), textY, if (controller.modulesOverlayOpen) tokens.accentColor else 0xFFB8C0CE.toInt(), scale)
        if (interactive) {
            clickRegions.add(
                ClickRegion(modsRect, onLeft = {
                    controller.providerPopover = null
                    controller.modulesOverlayOpen = !controller.modulesOverlayOpen
                    if (!controller.modulesOverlayOpen) modulesController.searchFocused = false
                })
            )
        }

        // HUD
        val hudRect = UiRect(hudX + 2, dy + 2, hudW - 4, dockH - 4)
        val hudHov = interactive && hudRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (hudHov) canvas.fillRect(hudRect.x, hudRect.y, hudRect.w, hudRect.h, 0x16FFFFFF)
        val hTw = canvas.measureText("HUD", scale)
        canvas.drawText("HUD", (hudRect.centerX - hTw / 2).toFloat(), textY, if (hudHov) 0xFFFFFFFF.toInt() else 0xFFB8C0CE.toInt(), scale)
        if (interactive && !controller.modulesOverlayOpen) {
            clickRegions.add(ClickRegion(hudRect, onLeft = onOpenHudEditor))
        }

        // Profile
        val profRect = UiRect(profX + 2, dy + 2, profW - 4, dockH - 4)
        val profHov = interactive && profRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (profHov) canvas.fillRect(profRect.x, profRect.y, profRect.w, profRect.h, 0x16FFFFFF)
        val pTw = canvas.measureText(profLabel, scale)
        canvas.drawText(profLabel, (profRect.centerX - pTw / 2).toFloat(), textY, if (profHov) 0xFFFFFFFF.toInt() else 0xFF8A92A3.toInt(), scale)
        if (interactive && !controller.modulesOverlayOpen) {
            clickRegions.add(ClickRegion(profRect, onLeft = { controller.cycleProfile() }))
        }

        // Dev
        val devRect = UiRect(devX + 2, dy + 2, devW - 4, dockH - 4)
        val devHov = interactive && devRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (devHov) canvas.fillRect(devRect.x, devRect.y, devRect.w, devRect.h, 0x16FFFFFF)
        val dTw = canvas.measureText("Dev", scale)
        canvas.drawText("Dev", (devRect.centerX - dTw / 2).toFloat(), textY, if (controller.devOverlayVisible) tokens.semanticVerifiedGreen else 0xFF5A6273.toInt(), scale)
        if (interactive && !controller.modulesOverlayOpen) {
            clickRegions.add(
                ClickRegion(devRect, onLeft = {
                    controller.devOverlayVisible = !controller.devOverlayVisible
                    onToggleDevOverlay(controller.devOverlayVisible)
                })
            )
        }
    }

    // -------------------------------------------------------------------------
    // Security Modals
    // -------------------------------------------------------------------------

    private fun renderSecurityModal(
        canvas: UiCanvas,
        modal: ActiveSecurityModal,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val bounds = modalController.computeBounds(viewportWidth, viewportHeight)
        val x = bounds.x
        val y = bounds.y
        val w = bounds.w
        val h = bounds.h
        val pad = 16
        val titleScale = 1.0f
        val bodyScale = density.textScale
        val metaScale = density.metaTextScale

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 3f, offsetY = 4f, spread = 4f, maxAlpha = 0x60)

        when (modal) {
            is ActiveSecurityModal.StandardPermissionPrompt -> {
                UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 3f, 0xFF121317.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 3f, 0xFF272B36.toInt())

                val oidcW = canvas.measureText("OIDC OK", metaScale)
                canvas.drawText("OIDC OK", (x + w - pad - oidcW).toFloat(), (y + pad + 1).toFloat(), tokens.semanticVerifiedGreen, metaScale)
                UiDrawPrimitives.drawTextTruncated(canvas, "Install ${modal.release.manifest.name}", (x + pad).toFloat(), (y + pad).toFloat(), w - pad * 2 - oidcW - 10, 0xFFF2F5FA.toInt(), titleScale)
                UiDrawPrimitives.drawTextTruncated(canvas, "${modal.release.manifest.id} @ ${modal.release.shortCommitSha} · Strata sandbox", (x + pad).toFloat(), (y + pad + 15).toFloat(), w - pad * 2, 0xFF676F80.toInt(), metaScale)

                val div1Y = y + pad + 29
                UiDrawPrimitives.drawHorizontalDivider(canvas, x + pad, div1Y, w - pad * 2, 0xFF1F222C.toInt())

                val labelColW = 64
                val valX = x + pad + labelColW
                val valMaxW = w - pad * 2 - labelColW
                var py = div1Y + 11

                canvas.drawText("Network", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, modal.networkSummary, valX.toFloat(), py.toFloat(), valMaxW, 0xFFEDF0F5.toInt(), bodyScale)
                py += 20

                canvas.drawText("Chat", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, modal.chatSummary, valX.toFloat(), py.toFloat(), valMaxW, 0xFFEDF0F5.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, "Destructive commands hard-blocked", valX.toFloat(), (py + 11).toFloat(), valMaxW, 0xFF5A6273.toInt(), metaScale)
                py += 28

                canvas.drawText("Clipboard", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, modal.clipboardSummary, valX.toFloat(), py.toFloat(), valMaxW, 0xFFEDF0F5.toInt(), bodyScale)
                py += 18

                UiDrawPrimitives.drawHorizontalDivider(canvas, x + pad, py, w - pad * 2, 0xFF1F222C.toInt())
                val summary = if (modal.requestedFeatureName != null) {
                    val others = if (modal.otherFeaturesCount == 1) "1 other feature stays off." else "${modal.otherFeaturesCount} other features stay off."
                    "Enables ${modal.requestedFeatureName} only. $others"
                } else {
                    "All features stay off until enabled."
                }
                val summaryLines = UiTextUtils.wrapLines(summary, w - pad * 2, { canvas.measureText(it, metaScale) }, maxLines = 2)
                summaryLines.forEachIndexed { i, line ->
                    canvas.drawText(line, (x + pad).toFloat(), (py + 9 + i * 11).toFloat(), 0xFF828A9C.toInt(), metaScale)
                }

                val btnH = 24
                val btnY = y + h - 34
                UiDrawPrimitives.drawHorizontalDivider(canvas, x + 1, btnY - 8, w - 2, 0xFF1F222C.toInt())
                val allowRect = UiRect(x + w - pad - 88, btnY, 88, btnH)
                val cancelRect = UiRect(allowRect.x - 70, btnY, 62, btnH)
                val cancelHov = cancelRect.contains(mouseX.toDouble(), mouseY.toDouble())
                val allowHov = allowRect.contains(mouseX.toDouble(), mouseY.toDouble())

                canvas.fillRect(cancelRect.x, cancelRect.y, cancelRect.w, cancelRect.h, if (cancelHov) 0xFF232632.toInt() else 0xFF181A22.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, cancelRect.x.toFloat(), cancelRect.y.toFloat(), cancelRect.w.toFloat(), cancelRect.h.toFloat(), 0f, 0xFF282C38.toInt())
                val cW = canvas.measureText("Cancel", bodyScale)
                canvas.drawText("Cancel", (cancelRect.centerX - cW / 2).toFloat(), btnY + (btnH - canvas.lineHeight(bodyScale)) / 2f + 0.5f, 0xFFC7CEDB.toInt(), bodyScale)
                clickRegions.add(ClickRegion(cancelRect, onLeft = { modalController.dismiss() }))

                canvas.fillRect(allowRect.x, allowRect.y, allowRect.w, allowRect.h, if (allowHov) UiDrawPrimitives.blendOver(tokens.accentColor, 0xFFFFFF, 0.14) else tokens.accentColor)
                val aW = canvas.measureText("Allow", bodyScale)
                canvas.drawText("Allow", (allowRect.centerX - aW / 2).toFloat(), btnY + (btnH - canvas.lineHeight(bodyScale)) / 2f + 0.5f, 0xFFFFFFFF.toInt(), bodyScale)
                clickRegions.add(
                    ClickRegion(allowRect, onLeft = {
                        onInstallRelease(modal.release, modal.requestedFeatureId)
                        modalController.dismiss()
                    })
                )
            }

            is ActiveSecurityModal.AlphaMixinWarning -> {
                UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 3f, 0xFF121317.toInt())
                canvas.fillRect(x, y, w, 3, tokens.semanticAlphaDangerRed)
                UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 3f, 0xFF5C2329.toInt())

                val rstW = canvas.measureText("RESTART", metaScale)
                canvas.drawText("RESTART", (x + w - pad - rstW).toFloat(), (y + pad + 1).toFloat(), tokens.semanticCrashRed, metaScale)
                UiDrawPrimitives.drawTextTruncated(canvas, "Unsandboxed Alpha Mixin", (x + pad).toFloat(), (y + pad).toFloat(), w - pad * 2 - rstW - 10, 0xFFF2F5FA.toInt(), titleScale)
                val alpha = modal.release.manifest.alphaMixins
                UiDrawPrimitives.drawTextTruncated(canvas, "${modal.release.manifest.id} · Fabric ${alpha?.mcVersion ?: "?"} only", (x + pad).toFloat(), (y + pad + 15).toFloat(), w - pad * 2, 0xFF828A9C.toInt(), metaScale)

                val div1Y = y + pad + 29
                UiDrawPrimitives.drawHorizontalDivider(canvas, x + pad, div1Y, w - pad * 2, 0xFF241B20.toInt())

                var py = div1Y + 10
                val targetName = alpha?.targets?.firstOrNull()?.substringAfterLast('.') ?: "Minecraft"
                UiDrawPrimitives.drawTextTruncated(canvas, "Ships raw Mixins targeting $targetName.", (x + pad).toFloat(), py.toFloat(), w - pad * 2, 0xFFEDF0F5.toInt(), bodyScale)
                py += 13
                UiDrawPrimitives.drawTextTruncated(canvas, "Bypasses Strata sandbox and permissions.", (x + pad).toFloat(), py.toFloat(), w - pad * 2, 0xFFC7CEDB.toInt(), bodyScale)
                py += 18

                canvas.drawText("Core PR", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, alpha?.corePr ?: "N/A", (x + pad + 56).toFloat(), py.toFloat(), w - pad * 2 - 56, tokens.accentColor, bodyScale)
                py += 15
                canvas.drawText("Commit", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, "${modal.release.manifest.id} @ ${modal.release.shortCommitSha}", (x + pad + 56).toFloat(), py.toFloat(), w - pad * 2 - 56, 0xFFC7CEDB.toInt(), metaScale)
                py += 16

                UiDrawPrimitives.drawHorizontalDivider(canvas, x + pad, py, w - pad * 2, 0xFF241B20.toInt())

                val cbY = py + 9
                val cbSize = 12
                val cbRowRect = UiRect(x + pad, cbY - 2, w - pad * 2, cbSize + 6)
                canvas.fillRect(x + pad, cbY, cbSize, cbSize, if (modal.riskAcknowledged) tokens.semanticAlphaDangerRed else 0xFF181A22.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, (x + pad).toFloat(), cbY.toFloat(), cbSize.toFloat(), cbSize.toFloat(), 0f, tokens.semanticAlphaDangerRed)
                if (modal.riskAcknowledged) {
                    UiDrawPrimitives.drawCheckmark(canvas, (x + pad).toFloat(), cbY.toFloat(), cbSize.toFloat(), 0xFFFFFFFF.toInt())
                }
                UiDrawPrimitives.drawTextTruncated(canvas, "I read the source and accept unsandboxed risk", (x + pad + cbSize + 7).toFloat(), cbY + (cbSize - canvas.lineHeight(metaScale)) / 2f + 0.5f, w - pad * 2 - cbSize - 10, 0xFFEDF0F5.toInt(), metaScale)
                clickRegions.add(ClickRegion(cbRowRect, onLeft = { modalController.toggleAlphaRiskCheckbox() }))

                val btnH = 24
                val btnY = y + h - 34
                UiDrawPrimitives.drawHorizontalDivider(canvas, x + 1, btnY - 8, w - 2, 0xFF241B20.toInt())
                val installRect = UiRect(x + w - pad - 112, btnY, 112, btnH)
                val cancelRect = UiRect(installRect.x - 70, btnY, 62, btnH)
                val cancelHov = cancelRect.contains(mouseX.toDouble(), mouseY.toDouble())
                val installHov = modal.riskAcknowledged && installRect.contains(mouseX.toDouble(), mouseY.toDouble())

                canvas.fillRect(cancelRect.x, cancelRect.y, cancelRect.w, cancelRect.h, if (cancelHov) 0xFF232632.toInt() else 0xFF181A22.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, cancelRect.x.toFloat(), cancelRect.y.toFloat(), cancelRect.w.toFloat(), cancelRect.h.toFloat(), 0f, 0xFF282C38.toInt())
                val cW = canvas.measureText("Cancel", bodyScale)
                canvas.drawText("Cancel", (cancelRect.centerX - cW / 2).toFloat(), btnY + (btnH - canvas.lineHeight(bodyScale)) / 2f + 0.5f, 0xFFC7CEDB.toInt(), bodyScale)
                clickRegions.add(ClickRegion(cancelRect, onLeft = { modalController.dismiss() }))

                val btnColor = when {
                    installHov -> UiDrawPrimitives.blendOver(tokens.semanticAlphaDangerRed, 0xFFFFFF, 0.14)
                    modal.riskAcknowledged -> tokens.semanticAlphaDangerRed
                    else -> 0xFF3A2326.toInt()
                }
                canvas.fillRect(installRect.x, installRect.y, installRect.w, installRect.h, btnColor)
                val iW = canvas.measureText("Install & Restart", bodyScale)
                canvas.drawText("Install & Restart", (installRect.centerX - iW / 2).toFloat(), btnY + (btnH - canvas.lineHeight(bodyScale)) / 2f + 0.5f, if (modal.riskAcknowledged) 0xFFFFFFFF.toInt() else 0xFF8C7074.toInt(), bodyScale)
                clickRegions.add(
                    ClickRegion(installRect, onLeft = {
                        val decision = modalController.confirmAlphaInstall(controller.runtime.unsafeAlphaEnabled)
                        if (decision.allowed) {
                            onInstallRelease(modal.release, null)
                        }
                    })
                )
            }
        }
    }

    private fun intersectRect(a: UiRect, b: UiRect): UiRect? {
        val x1 = max(a.x, b.x)
        val y1 = max(a.y, b.y)
        val x2 = min(a.right, b.right)
        val y2 = min(a.bottom, b.bottom)
        return if (x2 > x1 && y2 > y1) UiRect(x1, y1, x2 - x1, y2 - y1) else null
    }

    private fun formatSliderNumber(value: Double, step: Double, suffix: String): String {
        val decimals = when {
            step >= 1.0 -> 0
            step >= 0.1 -> 1
            else -> 2
        }
        return String.format("%.${decimals}f%s", value, suffix)
    }
}
