package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.runtime.DiagnosticKind
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.GeneralUiTintConfig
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
    private val onCopyText: (String) -> Unit = {},
    private val devController: DevOverlayController? = null,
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

    private data class PendingTooltip(
        val title: String,
        val subtitle: String?,
        val bodyLines: List<String>,
        val hint: String?,
    )

    val clickRegions: MutableList<ClickRegion> = mutableListOf()
    val scrollZones: MutableList<ScrollZone> = mutableListOf()

    var searchFocused: Boolean = false
    private var pendingTooltip: PendingTooltip? = null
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
        pendingTooltip = null

        controller.layoutForViewport(viewportWidth, viewportHeight)

        val tokens = controller.runtime.currentTokens()
        val density = UiDensityProfile.forViewport(viewportWidth, viewportHeight)
        val activeLayer = controller.activeInputLayer(modalController.activeModal != null)
        val dockRect = controller.computeDockBounds(viewportWidth, viewportHeight)

        // Smooth atmospheric gradient scrim over live world
        canvas.fillGradient(0, 0, viewportWidth, viewportHeight, 0x7A070A12, 0x9405070D.toInt())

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

        if (activeLayer == UiClickLayer.MODULES_OVERLAY || activeLayer == UiClickLayer.DEV_CONSOLE || activeLayer == UiClickLayer.SECURITY_MODAL) {
            canvas.fillRect(0, 0, viewportWidth, viewportHeight, 0x88080A10.toInt())
        }

        // 2a. Floating Dropdown Popover
        controller.dropdownPopover?.let { drop ->
            val dropInteractive = activeLayer == UiClickLayer.DROPDOWN_POPOVER
            if (dropInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, viewportHeight),
                        onLeft = { controller.dropdownPopover = null },
                        onRight = { controller.dropdownPopover = null },
                    )
                )
            }
            renderDropdownPopover(
                canvas = canvas,
                popover = drop,
                tokens = tokens,
                density = density,
                viewportWidth = viewportWidth,
                dockTopY = dockRect.y,
                mouseX = if (dropInteractive) mouseX else -9999,
                mouseY = if (dropInteractive) mouseY else -9999,
                interactive = dropInteractive,
            )
        }

        // 2b. Floating HSV + Alpha + Hex Color Picker Popover
        controller.colorPickerPopover?.let { picker ->
            val pickInteractive = activeLayer == UiClickLayer.COLOR_PICKER
            if (pickInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, viewportHeight),
                        onLeft = { controller.closeColorPicker() },
                        onRight = { controller.closeColorPicker() },
                    )
                )
            }
            renderColorPickerPopover(
                canvas = canvas,
                picker = picker,
                tokens = tokens,
                density = density,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                dockTopY = dockRect.y,
                mouseX = if (pickInteractive) mouseX else -9999,
                mouseY = if (pickInteractive) mouseY else -9999,
                interactive = pickInteractive,
            )
        }

        // 2c. Provider Swap Popover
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

        // 3b. Interactive Dev Console & Profiler Drawer
        if (controller.devConsoleOpen && devController != null) {
            val devInteractive = activeLayer == UiClickLayer.DEV_CONSOLE
            if (devInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, dockRect.y),
                        onLeft = { controller.devConsoleOpen = false },
                        onRight = { controller.devConsoleOpen = false },
                    )
                )
            }
            renderDevConsoleOverlay(
                canvas = canvas,
                devCtrl = devController,
                tokens = tokens,
                density = density,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                dockRect = dockRect,
                mouseX = if (devInteractive) mouseX else -9999,
                mouseY = if (devInteractive) mouseY else -9999,
                interactive = devInteractive,
            )
        }

        // 4. Strata-Branded Bottom Command Dock
        val dockInteractive = activeLayer == UiClickLayer.COLUMNS || activeLayer == UiClickLayer.MODULES_OVERLAY || activeLayer == UiClickLayer.DEV_CONSOLE
        renderBottomDock(
            canvas = canvas,
            dockRect = dockRect,
            tokens = tokens,
            density = density,
            mouseX = if (dockInteractive) mouseX else -9999,
            mouseY = if (dockInteractive) mouseY else -9999,
            interactive = dockInteractive,
        )

        // 4b. Floating Hover Tooltip (only when hovering in COLUMNS layer without obstructing modals)
        if (columnsInteractive && controller.activeDrag == null) {
            pendingTooltip?.let { tip ->
                UiDrawPrimitives.drawTooltip(
                    canvas = canvas,
                    title = tip.title,
                    subtitle = tip.subtitle,
                    bodyLines = tip.bodyLines,
                    hint = tip.hint,
                    mouseX = mouseX,
                    mouseY = mouseY,
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                    accentArgb = tokens.accentColor,
                )
            }
        }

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
        if (controller.colorPickerPopover != null) return true
        if (controller.dropdownPopover != null) return true
        for (zone in scrollZones.asReversed()) {
            if (zone.rect.contains(mouseX, mouseY)) {
                return zone.onScroll(deltaY)
            }
        }
        return false
    }

    // -------------------------------------------------------------------------
    // Flagship Strata Floating Category Columns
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
        val radius = density.panelRadius

        val maxVisualH = min(col.maxHeight, (dockRect.y - 6 - y)).coerceAtLeast(headerH)
        val contentH = if (col.collapsed) 0 else measureColumnContentHeight(col, density)
        val visibleBodyH = if (col.collapsed) 0 else min(contentH, (maxVisualH - headerH).coerceAtLeast(0))
        val panelH = headerH + visibleBodyH
        controller.updateColumnScrollBounds(col.category, contentH, visibleBodyH)

        // Soft elevation shadow + rounded panel surface
        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), panelH.toFloat(), radius, offsetY = 3f, spread = 3f, maxAlpha = 0x4C)
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), panelH.toFloat(), radius, tokens.panelBackground)

        // Header bar with subtle vertical gradient, crisp top accent rail, feature count pill, and collapse chevron
        val hdrRect = UiRect(x, y, w, headerH)
        val hdrHovered = interactive && hdrRect.contains(mouseX.toDouble(), mouseY.toDouble())
        val hdrTop = if (hdrHovered) UiDrawPrimitives.blendOver(tokens.headerBackground, 0xFFFFFF, 0.08) else UiDrawPrimitives.blendOver(tokens.headerBackground, 0xFFFFFF, 0.03)
        val hdrBot = tokens.headerBackground
        if (col.collapsed) {
            UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), headerH.toFloat(), radius, hdrTop)
        } else {
            UiDrawPrimitives.fillTopRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), headerH.toFloat(), radius, hdrTop)
            canvas.fillGradient(x + 1, y + 3, w - 2, (headerH - 4).coerceAtLeast(1), hdrTop, hdrBot)
        }
        // Subtle 2px top accent bar inset cleanly inside top corners
        canvas.fillRect(x + 4, y, (w - 8).coerceAtLeast(4), 2, tokens.accentColor)
        if (!col.collapsed) {
            UiDrawPrimitives.drawHorizontalDivider(canvas, x + 1, y + headerH - 1, w - 2, tokens.panelBorder)
        }

        // Enabled/total badge for category columns (e.g. "4/16")
        val catRows = controller.rowsForCategory(col.category)
        val enabledInCat = catRows.count { it.enabled }
        val badgeText = if (catRows.isNotEmpty()) "$enabledInCat/${catRows.size}" else ""
        val badgeW = if (badgeText.isNotEmpty()) canvas.measureText(badgeText, density.metaTextScale) + 6 else 0
        val chevX = x + w - 9f
        val chevY = y + 1f + headerH / 2f
        UiDrawPrimitives.drawChevron(canvas, chevX, chevY, expanded = !col.collapsed, argb = if (hdrHovered) 0xFFE2E8F0.toInt() else 0xFF7D879B.toInt())

        if (badgeText.isNotEmpty()) {
            val bx = x + w - 16 - badgeW
            val by = y + (headerH - 11) / 2 + 1
            UiDrawPrimitives.fillRoundedRect(canvas, bx.toFloat(), by.toFloat(), badgeW.toFloat(), 11f, 3f, if (enabledInCat > 0) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.20) else 0x1AFFFFFF)
            val btY = by + (11 - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            canvas.drawText(badgeText, (bx + 3).toFloat(), btY, if (enabledInCat > 0) tokens.accentColor else 0xFF7D879B.toInt(), density.metaTextScale)
        }

        val title = col.category.displayName.uppercase()
        val titleMaxW = (w - 22 - badgeW).coerceAtLeast(36)
        val titleY = y + 2 + (headerH - 2 - canvas.lineHeight(density.textScale)) / 2f
        UiDrawPrimitives.drawTextTruncated(canvas, title, (x + 8).toFloat(), titleY, titleMaxW, 0xFFF4F7FC.toInt(), density.textScale, shadow = true)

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

        if (col.collapsed || visibleBodyH <= 0) {
            UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), panelH.toFloat(), radius, tokens.panelBorder, 1f)
            return
        }

        // Scissor-clipped body
        val bodyRect = UiRect(x + 1, y + headerH, w - 2, visibleBodyH)
        canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
        val startY = y + headerH - col.scrollOffset
        val contentW = if (col.maxScroll > 0) w - 5 else w - 2

        if (col.category == FeatureCategory.GENERAL) {
            renderGeneralColumnBody(
                canvas = canvas,
                col = col,
                x = x + 1,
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
                x = x + 1,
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
                x = x + w - 4,
                y = y + headerH + 2,
                trackHeight = (visibleBodyH - 4).coerceAtLeast(10),
                scrollOffset = col.scrollOffset,
                maxScroll = col.maxScroll,
                contentHeight = contentH,
                accentArgb = tokens.accentColor,
            )
        }

        // Crisp rounded 1px panel border on top of body
        UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), panelH.toFloat(), radius, tokens.panelBorder, 1f)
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
        if (row.hasHudAnchor || schema.fields.isNotEmpty()) {
            h += density.settingRowHeight + 2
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

        var cursorY = startY
        for ((idx, row) in rows.withIndex()) {
            val rowH = density.rowHeight
            val rawRowRect = UiRect(x, cursorY, w, rowH)
            val clippedRowRect = intersectRect(rawRowRect, clipRect)
            val isExpanded = controller.expandedFeatureKey?.let { it.first == row.installedModuleId && it.second == row.featureId } == true

            if (clippedRowRect != null) {
                val hovered = interactive && clippedRowRect.contains(mouseX.toDouble(), mouseY.toDouble())
                val baseBg = when {
                    isExpanded -> UiDrawPrimitives.blendOver(tokens.activeRowBackground, tokens.accentColor and 0x00FFFFFF, 0.14)
                    row.enabled -> tokens.activeRowBackground
                    else -> tokens.panelBackground
                }
                val bg = if (hovered) UiDrawPrimitives.blendOver(baseBg, 0xFFFFFF, 0.08) else baseBg
                canvas.fillRect(x, cursorY, w, rowH, bg)

                // Crisp left accent indicator bar for enabled features (prevents rows from merging into one flat blob)
                if (row.enabled) {
                    canvas.fillRect(x, cursorY + 1, 2, (rowH - 2).coerceAtLeast(1), tokens.accentColor)
                } else if (isExpanded) {
                    canvas.fillRect(x, cursorY + 1, 2, (rowH - 2).coerceAtLeast(1), UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.55))
                }

                // Right-side indicators: chevron (if hasSettings) + optional keybind tag / match badge
                var rightEdge = x + w - 6
                if (row.hasSettings) {
                    UiDrawPrimitives.drawChevron(
                        canvas,
                        (rightEdge - 3).toFloat(),
                        cursorY + rowH / 2f,
                        expanded = isExpanded,
                        argb = when {
                            isExpanded -> tokens.accentColor
                            row.enabled -> 0xFFB8C6DE.toInt()
                            hovered -> 0xFF9AA5BA.toInt()
                            else -> 0xFF566074.toInt()
                        },
                    )
                    rightEdge -= 10
                }
                if (row.matchedByNestedField) {
                    UiDrawPrimitives.fillCircle(canvas, (rightEdge - 3).toFloat(), cursorY + rowH / 2f, 2.2f, tokens.accentColor)
                    rightEdge -= 8
                }
                val kb = row.keybindLabel
                if (!kb.isNullOrBlank()) {
                    val kbText = "[$kb]"
                    val kbW = canvas.measureText(kbText, density.metaTextScale)
                    if (rightEdge - kbW - 6 > x + 48) {
                        val kbY = cursorY + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                        canvas.drawText(kbText, (rightEdge - kbW).toFloat(), kbY, if (row.enabled) 0xFF9FB4D4.toInt() else 0xFF636E83.toInt(), density.metaTextScale)
                        rightEdge -= kbW + 4
                    }
                }

                val textColor = when {
                    row.enabled -> 0xFFF4F7FC.toInt()
                    row.installedModuleId == null -> tokens.accentColor
                    hovered -> 0xFFE6EBF5.toInt()
                    else -> 0xFFAEB8C9.toInt()
                }
                val displayText = if (row.installedModuleId == null) "+ ${row.displayName}" else row.displayName
                val textX = (x + 8).toFloat()
                val textY = cursorY + (rowH - canvas.lineHeight(density.textScale)) / 2f + 0.5f
                UiDrawPrimitives.drawTextTruncated(canvas, displayText, textX, textY, (rightEdge - (x + 10)).coerceAtLeast(24), textColor, density.textScale, shadow = row.enabled)

                // Subtle hairline divider between rows
                if (!isExpanded && idx < rows.lastIndex) {
                    UiDrawPrimitives.drawHorizontalDivider(canvas, x + 6, cursorY + rowH - 1, w - 12, 0x16FFFFFF)
                }

                // Queue rich hover tooltip
                if (hovered) {
                    val modRec = row.installedModuleId?.let { controller.runtime.getModule(it) }
                    val sub = if (modRec != null) "${modRec.manifest.name} v${modRec.manifest.version}" else "Available in Registry"
                    val body = buildList {
                        if (row.description.isNotBlank()) add(row.description)
                        if (row.matchedByNestedField) add("Matches nested setting for \"${controller.searchQuery.trim()}\"")
                    }
                    val hint = when {
                        row.installedModuleId == null -> "L-Click to review & install"
                        row.hasSettings -> "L-Click toggle · R-Click settings"
                        else -> "L-Click to toggle"
                    }
                    pendingTooltip = PendingTooltip(row.displayName, sub, body, hint)
                }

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
        val matchedKeys = controller.matchingFieldKeys(modId, row.featureId)

        val totalH = measureInlineFeatureSettingsHeight(row, density)
        if (totalH <= 0) return startY

        canvas.fillRect(x, startY, w, totalH, tokens.expandedBodyBackground)
        canvas.fillRect(x, startY, 2, totalH, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.72))

        var y = startY
        val padX = 8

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
                        controller.openProviderSwap(row.featureId, x + w + 6, providerRowY)
                    })
                )
            }
            y += rowH
        }

        for (field in schema.fields) {
            val isSearchHit = field.key in matchedKeys
            when (field) {
                is ToggleField -> {
                    val rowH = density.settingRowHeight
                    val on = config.getBoolean(field.key, field.defaultValue)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (isSearchHit) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.18))
                    if (hov) {
                        canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)
                        pendingTooltip = PendingTooltip(
                            field.label,
                            if (on) "Enabled" else "Disabled",
                            if (field.description.isNotBlank()) listOf(field.description) else emptyList(),
                            "L-Click toggle · R-Click reset",
                        )
                    }

                    val pillW = 18f
                    val pillH = 9f
                    val px = (x + w - padX - pillW.roundToInt()).toFloat()
                    val py = y + (rowH - pillH) / 2f
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(
                        canvas,
                        field.label,
                        (x + padX).toFloat(),
                        textY,
                        (px.roundToInt() - (x + padX + 5)).coerceAtLeast(24),
                        if (on) 0xFFEDF0F5.toInt() else 0xFF8A94A8.toInt(),
                        density.metaTextScale,
                    )
                    UiDrawPrimitives.drawToggleSwitch(canvas, px, py, pillW, pillH, on, tokens.accentColor, hov)

                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { config.set(field.key, !on) },
                                onRight = { controller.resetFeatureField(modId, row.featureId, field.key) },
                            )
                        )
                    }
                    y += rowH
                }

                is DropdownField -> {
                    val rowH = density.settingRowHeight
                    val current = config.getString(field.key, field.defaultValue)
                    val rowRect = UiRect(x + 2, y, w - 2, rowH)
                    val clipped = intersectRect(rowRect, clipRect)
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (isSearchHit) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.18))
                    if (hov) {
                        canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)
                        pendingTooltip = PendingTooltip(
                            field.label,
                            "Selected: $current",
                            if (field.description.isNotBlank()) listOf(field.description) else listOf("Options: ${field.options.joinToString(", ")}"),
                            "L-Click menu · R-Click cycle",
                        )
                    }

                    val valMaxW = ((w - padX * 2) * 0.48f).roundToInt().coerceAtLeast(32)
                    val shownVal = UiTextUtils.truncate(current, valMaxW) { canvas.measureText(it, density.metaTextScale) }
                    val valW = canvas.measureText(shownVal, density.metaTextScale)
                    val pillW = valW + 12
                    val pillX = x + w - padX - pillW
                    val pillY = y + 2
                    val pillH = rowH - 4
                    UiDrawPrimitives.fillRoundedRect(canvas, pillX.toFloat(), pillY.toFloat(), pillW.toFloat(), pillH.toFloat(), 2.5f, if (hov) 0xFF1F2636.toInt() else 0xFF161B26.toInt())
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, (pillX - (x + padX + 4)).coerceAtLeast(24), 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(shownVal, (pillX + 4).toFloat(), textY, tokens.accentColor, density.metaTextScale)
                    UiDrawPrimitives.drawChevron(canvas, (pillX + pillW - 4).toFloat(), y + rowH / 2f, expanded = true, argb = 0xFF7D899E.toInt())

                    if (interactive && clipped != null) {
                        val anchorY = y.coerceAtLeast(clipRect.y)
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { controller.openDropdownPopover(modId, row.featureId, field, x + w + 6, anchorY, max(124, w - 16)) },
                                onRight = { controller.cycleDropdownField(modId, row.featureId, field, backward = false) },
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
                    val editingNum = controller.activeTextEdit?.let {
                        it.isNumericSlider && it.moduleId == modId && it.featureId == row.featureId && it.fieldKey == field.key
                    } == true

                    if (isSearchHit) canvas.fillRect(x + 2, y, w - 2, rowH, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.16))
                    UiDrawPrimitives.fillRoundedRect(canvas, sx.toFloat(), sy.toFloat(), sw.toFloat(), sh.toFloat(), density.controlRadius, if (hov) 0xFF1F2432.toInt() else 0xFF161A24.toInt())
                    val fillW = (sw * norm).roundToInt().coerceIn(0, sw)
                    if (fillW > 0 && !editingNum) {
                        UiDrawPrimitives.fillRoundedRect(canvas, sx.toFloat(), sy.toFloat(), fillW.toFloat(), sh.toFloat(), density.controlRadius, tokens.sliderFillColor)
                        canvas.fillRect(sx + 1, sy + sh - 2, (fillW - 1).coerceAtLeast(1), 2, tokens.accentColor)
                    }
                    UiDrawPrimitives.strokeRoundedRect(
                        canvas,
                        sx.toFloat(),
                        sy.toFloat(),
                        sw.toFloat(),
                        sh.toFloat(),
                        density.controlRadius,
                        if (editingNum) tokens.accentColor else if (hov) 0xFF343C50.toInt() else 0xFF232836.toInt(),
                    )
                    val caret = if (editingNum && (cursorBlinkFrame / 20L) % 2L == 0L) "|" else ""
                    val valText = if (editingNum) "${controller.activeTextEdit!!.buffer}$caret" else formatSliderNumber(value, field.step, field.unitSuffix)
                    val valW = canvas.measureText(valText, density.metaTextScale)
                    val textY = sy + (sh - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (sx + 5).toFloat(), textY, (sw - valW - 14).coerceAtLeast(24), 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(valText, (sx + sw - 5 - valW).toFloat(), textY, if (editingNum) tokens.accentColor else 0xFFF4F7FC.toInt(), density.metaTextScale)

                    if (hov) {
                        pendingTooltip = PendingTooltip(
                            field.label,
                            "Range: ${formatSliderNumber(field.min, field.step, field.unitSuffix)} .. ${formatSliderNumber(field.max, field.step, field.unitSuffix)}",
                            if (field.description.isNotBlank()) listOf(field.description) else emptyList(),
                            "Drag to scrub · Click value to type · R-Click reset",
                        )
                    }

                    if (interactive && clipped != null) {
                        val valHitX = (sx + sw - valW - 10).coerceAtLeast(sx + sw / 2)
                        val valRect = intersectRect(UiRect(valHitX, sy, sx + sw - valHitX, sh), clipRect)
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = {
                                    controller.beginFeatureSliderDrag(modId, row.featureId, field, sx, sw, lastMouseX.toDouble())
                                },
                                onRight = {
                                    controller.resetFeatureField(modId, row.featureId, field.key)
                                },
                            )
                        )
                        if (valRect != null) {
                            clickRegions.add(
                                ClickRegion(
                                    rect = valRect,
                                    onLeft = { controller.beginSliderNumericEdit(modId, row.featureId, field) },
                                    onRight = { controller.resetFeatureField(modId, row.featureId, field.key) },
                                )
                            )
                        }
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
                    val hov = interactive && clipped != null && clipped.contains(mouseX.toDouble(), mouseY.toDouble())

                    if (isSearchHit) canvas.fillRect(x + 2, y, w - 2, rowH, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.16))
                    UiDrawPrimitives.fillRoundedRect(canvas, sx.toFloat(), sy.toFloat(), sw.toFloat(), sh.toFloat(), density.controlRadius, if (hov) 0xFF1F2432.toInt() else 0xFF161A24.toInt())
                    val leftPx = sx + (sw * minNorm).roundToInt()
                    val rightPx = sx + (sw * maxNorm).roundToInt()
                    canvas.fillRect(leftPx, sy, (rightPx - leftPx).coerceAtLeast(2), sh, tokens.sliderFillColor)
                    canvas.fillRect(leftPx, sy + sh - 2, (rightPx - leftPx).coerceAtLeast(2), 2, tokens.accentColor)

                    val rangeText = "${formatSliderNumber(range.min, field.step, "")}-${formatSliderNumber(range.max, field.step, field.unitSuffix)}"
                    val valW = canvas.measureText(rangeText, density.metaTextScale)
                    val textY = sy + (sh - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (sx + 5).toFloat(), textY, (sw - valW - 12).coerceAtLeast(24), 0xFFD5DBE6.toInt(), density.metaTextScale)
                    canvas.drawText(rangeText, (sx + sw - 5 - valW).toFloat(), textY, 0xFFF4F7FC.toInt(), density.metaTextScale)

                    if (interactive && clipped != null) {
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { controller.beginRangeSliderDrag(modId, row.featureId, field, sx, sw, lastMouseX.toDouble()) },
                                onRight = { controller.resetFeatureField(modId, row.featureId, field.key) },
                            )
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
                    if (isSearchHit) canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.18))
                    if (hov) {
                        canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, 0x16FFFFFF)
                        pendingTooltip = PendingTooltip(
                            field.label,
                            ColorMath.formatHex(color, field.allowAlpha),
                            if (field.description.isNotBlank()) listOf(field.description) else emptyList(),
                            "L-Click HSV/Hex picker · R-Click reset",
                        )
                    }

                    val swSize = 11
                    val swX = x + w - padX - swSize
                    val swY = y + (rowH - swSize) / 2
                    val hexShort = ColorMath.formatHex(color, includeAlpha = false)
                    val hexW = canvas.measureText(hexShort, density.metaTextScale)
                    val hexX = swX - hexW - 5
                    val textY = y + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    val showHex = hexX - (x + padX) >= 48
                    val labelMaxW = if (showHex) hexX - (x + padX + 4) else swX - (x + padX + 4)
                    UiDrawPrimitives.drawTextTruncated(canvas, field.label, (x + padX).toFloat(), textY, labelMaxW.coerceAtLeast(24), 0xFFD5DBE6.toInt(), density.metaTextScale)
                    if (showHex) {
                        canvas.drawText(hexShort, hexX.toFloat(), textY, 0xFF7B869C.toInt(), density.metaTextScale)
                    }
                    UiDrawPrimitives.fillRoundedRect(canvas, swX.toFloat(), swY.toFloat(), swSize.toFloat(), swSize.toFloat(), 2.5f, color)
                    UiDrawPrimitives.strokeRoundedRect(canvas, swX.toFloat(), swY.toFloat(), swSize.toFloat(), swSize.toFloat(), 2.5f, if (hov) 0xFFFFFFFF.toInt() else 0xFF3A4256.toInt())

                    if (interactive && clipped != null) {
                        val anchorY = y.coerceAtLeast(clipRect.y)
                        clickRegions.add(
                            ClickRegion(
                                rect = clipped,
                                onLeft = { controller.openColorPicker(modId, row.featureId, field, x + w + 6, anchorY) },
                                onRight = { controller.resetFeatureField(modId, row.featureId, field.key) },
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

        if (row.hasHudAnchor || schema.fields.isNotEmpty()) {
            val rowH = density.settingRowHeight + 2
            UiDrawPrimitives.drawHorizontalDivider(canvas, x + padX, y, w - padX * 2, 0xFF1D2230.toInt())
            val textY = y + 2 + (rowH - 2 - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f

            if (row.hasHudAnchor) {
                val hudW = canvas.measureText("Edit HUD", density.metaTextScale) + 8
                val hudRect = UiRect(x + padX - 2, y + 2, hudW, rowH - 3)
                val hudClip = intersectRect(hudRect, clipRect)
                val hov = interactive && hudClip != null && hudClip.contains(mouseX.toDouble(), mouseY.toDouble())
                if (hov) UiDrawPrimitives.fillRoundedRect(canvas, hudRect.x.toFloat(), hudRect.y.toFloat(), hudRect.w.toFloat(), hudRect.h.toFloat(), 2.5f, 0x1AFFFFFF)
                canvas.drawText("Edit HUD", (x + padX).toFloat(), textY, tokens.accentColor, density.metaTextScale)
                if (interactive && hudClip != null) {
                    clickRegions.add(ClickRegion(hudClip, onLeft = onOpenHudEditor))
                }
            }
            if (schema.fields.isNotEmpty()) {
                val resLabel = "Reset"
                val resW = canvas.measureText(resLabel, density.metaTextScale)
                val resRect = UiRect(x + w - padX - resW - 4, y + 2, resW + 6, rowH - 3)
                val resClip = intersectRect(resRect, clipRect)
                val hov = interactive && resClip != null && resClip.contains(mouseX.toDouble(), mouseY.toDouble())
                if (hov) UiDrawPrimitives.fillRoundedRect(canvas, resRect.x.toFloat(), resRect.y.toFloat(), resRect.w.toFloat(), resRect.h.toFloat(), 2.5f, 0x1AFFFFFF)
                canvas.drawText(resLabel, (x + w - padX - resW).toFloat(), textY, if (hov) 0xFFF2F5FA.toInt() else 0xFF7B859A.toInt(), density.metaTextScale)
                if (interactive && resClip != null) {
                    clickRegions.add(ClickRegion(resClip, onLeft = { controller.resetAllFeatureFields(modId, row.featureId) }))
                }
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
        val padX = 8

        // ClickGUI Theme row — RIGHT-CLICK opens/closes dropdown (Odin/Noamm convention!)
        val rowH = density.rowHeight
        val hdrRect = UiRect(x, y, w, rowH)
        val hdrClip = intersectRect(hdrRect, clipRect)
        val hdrHov = interactive && hdrClip != null && hdrClip.contains(mouseX.toDouble(), mouseY.toDouble())
        val bg = if (controller.clickGuiThemeExpanded) tokens.activeRowBackground else tokens.panelBackground
        canvas.fillRect(x, y, w, rowH, if (hdrHov) UiDrawPrimitives.blendOver(bg, 0xFFFFFF, 0.08) else bg)
        if (controller.clickGuiThemeExpanded) {
            canvas.fillRect(x, y + 1, 2, (rowH - 2).coerceAtLeast(1), tokens.accentColor)
        }

        val label = "ClickGUI"
        val ly = y + (rowH - canvas.lineHeight(density.textScale)) / 2f + 0.5f
        canvas.drawText(label, (x + 8).toFloat(), ly, if (controller.clickGuiThemeExpanded) 0xFFF4F7FC.toInt() else 0xFFD5DBE6.toInt(), density.textScale, shadow = controller.clickGuiThemeExpanded)
        UiDrawPrimitives.drawChevron(canvas, (x + w - 9).toFloat(), y + rowH / 2f, expanded = controller.clickGuiThemeExpanded, argb = if (controller.clickGuiThemeExpanded) tokens.accentColor else 0xFF6B7489.toInt())
        if (!controller.clickGuiThemeExpanded) {
            UiDrawPrimitives.drawHorizontalDivider(canvas, x + 6, y + rowH - 1, w - 12, 0x16FFFFFF)
        }
        if (hdrHov) {
            pendingTooltip = PendingTooltip(
                "ClickGUI Theme & Scale",
                "Strata Appearance",
                listOf("Customize accent color, surface tint, panel opacity, and interface scaling."),
                "R-Click to expand settings",
            )
        }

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
            canvas.fillRect(x, y, 2, bodyH, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.72))

            // 1. UI Tint swatches + custom HSV picker button
            val swRowH = density.settingRowHeight + 2
            val swSize = 9
            val swGap = 3
            val customW = 11
            val totalSwW = GeneralUiTintConfig.PRESET_SWATCHES.size * (swSize + swGap) + customW
            val startSwX = x + w - padX - totalSwW
            val swY = y + (swRowH - swSize) / 2
            val labelY = y + (swRowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            UiDrawPrimitives.drawTextTruncated(canvas, "Accent", (x + padX).toFloat(), labelY, (startSwX - (x + padX + 4)).coerceAtLeast(24), 0xFFD5DBE6.toInt(), density.metaTextScale)

            GeneralUiTintConfig.PRESET_SWATCHES.forEachIndexed { idx, rgb ->
                val sx = startSwX + idx * (swSize + swGap)
                val selected = (cfg.accentRgb and 0x00FFFFFF) == (rgb and 0x00FFFFFF)
                UiDrawPrimitives.fillRoundedRect(canvas, sx.toFloat(), swY.toFloat(), swSize.toFloat(), swSize.toFloat(), 2f, GeneralUiTintConfig.withAlpha(rgb, 0xFF))
                if (selected) {
                    UiDrawPrimitives.strokeRoundedRect(canvas, (sx - 1).toFloat(), (swY - 1).toFloat(), (swSize + 2).toFloat(), (swSize + 2).toFloat(), 2.5f, 0xFFFFFFFF.toInt())
                }
                val swClip = intersectRect(UiRect(sx - 1, swY - 1, swSize + 2, swSize + 2), clipRect)
                if (interactive && swClip != null) {
                    val captured = rgb
                    clickRegions.add(ClickRegion(swClip, onLeft = { controller.selectAccentColor(captured) }))
                }
            }
            val customX = startSwX + GeneralUiTintConfig.PRESET_SWATCHES.size * (swSize + swGap)
            val customRect = UiRect(customX, swY - 1, customW, swSize + 2)
            val customClip = intersectRect(customRect, clipRect)
            UiDrawPrimitives.fillRoundedRect(canvas, customRect.x.toFloat(), customRect.y.toFloat(), customRect.w.toFloat(), customRect.h.toFloat(), 2f, 0xFF222838.toInt())
            canvas.drawText("+", (customRect.x + 3).toFloat(), (customRect.y + 1).toFloat(), 0xFFD5DBE6.toInt(), density.metaTextScale)
            if (interactive && customClip != null) {
                val anchorY = y.coerceAtLeast(clipRect.y)
                clickRegions.add(ClickRegion(customClip, onLeft = { controller.openThemeAccentPicker(x + w + 6, anchorY) }))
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
            val pillW = 18f
            val pillH = 9f
            val px = (x + w - padX - pillW.roundToInt()).toFloat()
            val py = y + (hudRowH - pillH) / 2f
            UiDrawPrimitives.drawTextTruncated(canvas, "Tint HUDs", (x + padX).toFloat(), y + (hudRowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, (px.roundToInt() - (x + padX + 4)).coerceAtLeast(24), 0xFFD5DBE6.toInt(), density.metaTextScale)
            UiDrawPrimitives.drawToggleSwitch(canvas, px, py, pillW, pillH, cfg.tintModuleHuds, tokens.accentColor, hudHov)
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

        UiDrawPrimitives.fillRoundedRect(canvas, sx.toFloat(), sy.toFloat(), sw.toFloat(), sh.toFloat(), density.controlRadius, if (hov) 0xFF1F2432.toInt() else 0xFF161A24.toInt())
        val fillW = (sw * norm.coerceIn(0.0, 1.0)).roundToInt().coerceIn(0, sw)
        if (fillW > 0) {
            UiDrawPrimitives.fillRoundedRect(canvas, sx.toFloat(), sy.toFloat(), fillW.toFloat(), sh.toFloat(), density.controlRadius, tokens.sliderFillColor)
            canvas.fillRect(sx + 1, sy + sh - 2, (fillW - 1).coerceAtLeast(1), 2, tokens.accentColor)
        }
        UiDrawPrimitives.strokeRoundedRect(canvas, sx.toFloat(), sy.toFloat(), sw.toFloat(), sh.toFloat(), density.controlRadius, if (hov) 0xFF343C50.toInt() else 0xFF232836.toInt())
        val valW = canvas.measureText(valueText, density.metaTextScale)
        val textY = sy + (sh - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
        UiDrawPrimitives.drawTextTruncated(canvas, label, (sx + 5).toFloat(), textY, (sw - valW - 12).coerceAtLeast(24), 0xFFD5DBE6.toInt(), density.metaTextScale)
        canvas.drawText(valueText, (sx + sw - 5 - valW).toFloat(), textY, 0xFFF4F7FC.toInt(), density.metaTextScale)

        if (interactive && clipped != null) {
            clickRegions.add(ClickRegion(clipped, onLeft = { onStartDrag(sx, sw) }))
        }
        return y + rowH
    }

    // -------------------------------------------------------------------------
    // Floating Dropdown Popover
    // -------------------------------------------------------------------------

    private fun renderDropdownPopover(
        canvas: UiCanvas,
        popover: DropdownPopoverState,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        dockTopY: Int,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val current = controller.runtime.getFeatureConfig(popover.moduleId, popover.featureId)
            ?.getString(popover.field.key, popover.field.defaultValue) ?: popover.field.defaultValue
        val rowH = density.settingRowHeight + 1
        val w = popover.width.coerceIn(112, (viewportWidth - 16).coerceAtLeast(112))
        val h = (8 + popover.field.options.size * rowH).coerceAtMost((dockTopY - 16).coerceAtLeast(44))
        val x = popover.anchorX.coerceIn(8, (viewportWidth - w - 8).coerceAtLeast(8))
        val y = popover.anchorY.coerceIn(8, (dockTopY - h - 8).coerceAtLeast(8))
        val popRect = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 5f, offsetY = 4f, spread = 4f, maxAlpha = 0x6A)
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 5f, 0xF8131722.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 5f, 0xFF333C52.toInt())

        if (interactive) {
            clickRegions.add(ClickRegion(popRect))
        }

        var ry = y + 4
        for (opt in popover.field.options) {
            if (ry + rowH > y + h - 2) break
            val optRect = UiRect(x + 4, ry, w - 8, rowH - 1)
            val active = opt == current
            val hov = interactive && optRect.contains(mouseX.toDouble(), mouseY.toDouble())
            when {
                active -> UiDrawPrimitives.fillRoundedRect(canvas, optRect.x.toFloat(), optRect.y.toFloat(), optRect.w.toFloat(), optRect.h.toFloat(), 3f, tokens.activeRowBackground)
                hov -> UiDrawPrimitives.fillRoundedRect(canvas, optRect.x.toFloat(), optRect.y.toFloat(), optRect.w.toFloat(), optRect.h.toFloat(), 3f, 0x1AFFFFFF)
            }
            if (active) {
                canvas.fillRect(optRect.x, optRect.y + 2, 2, (optRect.h - 4).coerceAtLeast(2), tokens.accentColor)
            }
            val ty = optRect.y + (optRect.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            UiDrawPrimitives.drawTextTruncated(
                canvas,
                opt,
                (optRect.x + 7).toFloat(),
                ty,
                optRect.w - 16,
                if (active) 0xFFF4F7FC.toInt() else 0xFFC0C9DA.toInt(),
                density.metaTextScale,
            )
            if (interactive) {
                val captured = opt
                clickRegions.add(ClickRegion(optRect, onLeft = { controller.selectDropdownOption(captured) }))
            }
            ry += rowH
        }
    }

    // -------------------------------------------------------------------------
    // Floating HSV + Alpha + Hex Color Picker Popover
    // -------------------------------------------------------------------------

    private fun renderColorPickerPopover(
        canvas: UiCanvas,
        picker: ColorPickerPopoverState,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        viewportHeight: Int,
        dockTopY: Int,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val layout = picker.computeLayout(viewportWidth, viewportHeight, dockTopY)
        val r = layout.popoverRect
        val curArgb = picker.currentArgb()

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, offsetY = 5f, spread = 5f, maxAlpha = 0x72)
        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, 0xF8121621.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, 0xFF333C52.toInt())

        if (interactive) {
            clickRegions.add(ClickRegion(r, onLeft = { picker.hexFocused = false }))
        }

        // Header: live swatch + label + close button
        UiDrawPrimitives.fillRoundedRect(canvas, (r.x + 8).toFloat(), (r.y + 6).toFloat(), 11f, 11f, 2.5f, curArgb)
        UiDrawPrimitives.strokeRoundedRect(canvas, (r.x + 8).toFloat(), (r.y + 6).toFloat(), 11f, 11f, 2.5f, 0xFF47526A.toInt())
        val hdrTextY = r.y + 6 + (11 - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
        UiDrawPrimitives.drawTextTruncated(canvas, picker.label, (r.x + 24).toFloat(), hdrTextY, r.w - 44, 0xFFF4F7FC.toInt(), density.metaTextScale, shadow = true)
        val closeRect = UiRect(r.right - 18, r.y + 4, 14, 14)
        val closeHov = interactive && closeRect.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawCloseIcon(canvas, closeRect.centerX.toFloat(), closeRect.centerY.toFloat(), 2.5f, if (closeHov) 0xFFFFFFFF.toInt() else 0xFF7D879B.toInt())
        if (interactive) {
            clickRegions.add(ClickRegion(closeRect, onLeft = { controller.closeColorPicker() }))
        }

        // 1. 2D Saturation/Value Canvas (32 smooth GPU vertical gradient slices)
        val sv = layout.svBoxRect
        val cols = 32
        for (i in 0 until cols) {
            val sx0 = sv.x + (sv.w * i) / cols
            val sx1 = sv.x + (sv.w * (i + 1)) / cols
            val sat = (i + 0.5f) / cols.toFloat()
            val topCol = ColorMath.hsvaToArgb(picker.hue, sat, 1f, 255)
            val botCol = 0xFF000000.toInt()
            canvas.fillGradient(sx0, sv.y, (sx1 - sx0).coerceAtLeast(1), sv.h, topCol, botCol)
        }
        UiDrawPrimitives.strokeRoundedRect(canvas, sv.x.toFloat(), sv.y.toFloat(), sv.w.toFloat(), sv.h.toFloat(), 1f, 0xFF2F374A.toInt())

        // SV crosshair cursor
        val curSvX = sv.x + (picker.saturation * sv.w).roundToInt().coerceIn(0, sv.w)
        val curSvY = sv.y + ((1f - picker.value) * sv.h).roundToInt().coerceIn(0, sv.h)
        UiDrawPrimitives.fillCircle(canvas, curSvX.toFloat(), curSvY.toFloat(), 3.6f, 0xFFFFFFFF.toInt())
        UiDrawPrimitives.fillCircle(canvas, curSvX.toFloat(), curSvY.toFloat(), 2.2f, curArgb or 0xFF000000.toInt())
        if (interactive) {
            clickRegions.add(
                ClickRegion(sv, onLeft = {
                    controller.beginColorPickerDrag(ColorPickerDragChannel.SV_BOX, sv, lastMouseX.toDouble(), lastMouseY.toDouble())
                })
            )
        }

        // 2. Hue Rainbow Strip (24 crisp horizontal segments)
        val hue = layout.hueBarRect
        val hueSegs = 24
        for (i in 0 until hueSegs) {
            val hx0 = hue.x + (hue.w * i) / hueSegs
            val hx1 = hue.x + (hue.w * (i + 1)) / hueSegs
            val hCol = ColorMath.hsvaToArgb((i.toFloat() / hueSegs.toFloat()) * 360f, 1f, 1f, 255)
            canvas.fillRect(hx0, hue.y, (hx1 - hx0).coerceAtLeast(1), hue.h, hCol)
        }
        UiDrawPrimitives.strokeRoundedRect(canvas, hue.x.toFloat(), hue.y.toFloat(), hue.w.toFloat(), hue.h.toFloat(), 1f, 0xFF2F374A.toInt())
        val hueKnobX = hue.x + ((picker.hue / 360f) * hue.w).roundToInt().coerceIn(1, hue.w - 2)
        canvas.fillRect(hueKnobX - 1, hue.y - 1, 3, hue.h + 2, 0xFFFFFFFF.toInt())
        if (interactive) {
            clickRegions.add(
                ClickRegion(hue, onLeft = {
                    controller.beginColorPickerDrag(ColorPickerDragChannel.HUE_BAR, hue, lastMouseX.toDouble(), lastMouseY.toDouble())
                })
            )
        }

        // 3. Optional Alpha Strip
        layout.alphaBarRect?.let { alphaR ->
            val rgbOpaque = curArgb and 0x00FFFFFF
            val segs = 12
            for (i in 0 until segs) {
                val ax0 = alphaR.x + (alphaR.w * i) / segs
                val ax1 = alphaR.x + (alphaR.w * (i + 1)) / segs
                val checker = if (i % 2 == 0) 0xFF3A4152.toInt() else 0xFF222734.toInt()
                canvas.fillRect(ax0, alphaR.y, (ax1 - ax0).coerceAtLeast(1), alphaR.h, checker)
                val aVal = ((i + 0.5f) / segs.toFloat() * 255f).roundToInt().coerceIn(0, 255)
                canvas.fillRect(ax0, alphaR.y, (ax1 - ax0).coerceAtLeast(1), alphaR.h, (aVal shl 24) or rgbOpaque)
            }
            UiDrawPrimitives.strokeRoundedRect(canvas, alphaR.x.toFloat(), alphaR.y.toFloat(), alphaR.w.toFloat(), alphaR.h.toFloat(), 1f, 0xFF2F374A.toInt())
            val alphaKnobX = alphaR.x + ((picker.alpha / 255f) * alphaR.w).roundToInt().coerceIn(1, alphaR.w - 2)
            canvas.fillRect(alphaKnobX - 1, alphaR.y - 1, 3, alphaR.h + 2, 0xFFFFFFFF.toInt())
            if (interactive) {
                clickRegions.add(
                    ClickRegion(alphaR, onLeft = {
                        controller.beginColorPickerDrag(ColorPickerDragChannel.ALPHA_BAR, alphaR, lastMouseX.toDouble(), lastMouseY.toDouble())
                    })
                )
            }
        }

        // 4. Hex Input + Copy + Reset
        val hb = layout.hexBoxRect
        UiDrawPrimitives.fillRoundedRect(canvas, hb.x.toFloat(), hb.y.toFloat(), hb.w.toFloat(), hb.h.toFloat(), 2.5f, 0xFF0C0F18.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, hb.x.toFloat(), hb.y.toFloat(), hb.w.toFloat(), hb.h.toFloat(), 2.5f, if (picker.hexFocused) tokens.accentColor else 0xFF2B3244.toInt())
        val caret = if (picker.hexFocused && (cursorBlinkFrame / 20L) % 2L == 0L) "|" else ""
        val hexTy = hb.y + (hb.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
        UiDrawPrimitives.drawTextTruncated(canvas, "${picker.hexBuffer}$caret", (hb.x + 5).toFloat(), hexTy, hb.w - 8, 0xFFF4F7FC.toInt(), density.metaTextScale)
        if (interactive) {
            clickRegions.add(ClickRegion(hb, onLeft = { picker.hexFocused = true }))
        }

        val cp = layout.copyBtnRect
        val cpHov = interactive && cp.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.fillRoundedRect(canvas, cp.x.toFloat(), cp.y.toFloat(), cp.w.toFloat(), cp.h.toFloat(), 2.5f, if (cpHov) 0xFF242D42.toInt() else 0xFF191F2E.toInt())
        val cpW = canvas.measureText("Copy", density.metaTextScale)
        canvas.drawText("Copy", (cp.centerX - cpW / 2).toFloat(), hexTy, if (cpHov) tokens.accentColor else 0xFFC5CEE0.toInt(), density.metaTextScale)
        if (interactive) {
            clickRegions.add(ClickRegion(cp, onLeft = { onCopyText(ColorMath.formatHex(curArgb, picker.allowAlpha)) }))
        }

        val rs = layout.resetBtnRect
        val rsHov = interactive && rs.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.fillRoundedRect(canvas, rs.x.toFloat(), rs.y.toFloat(), rs.w.toFloat(), rs.h.toFloat(), 2.5f, if (rsHov) 0xFF242D42.toInt() else 0xFF191F2E.toInt())
        val rsW = canvas.measureText("Reset", density.metaTextScale)
        canvas.drawText("Reset", (rs.centerX - rsW / 2).toFloat(), hexTy, if (rsHov) 0xFFFFFFFF.toInt() else 0xFF9AA5BA.toInt(), density.metaTextScale)
        if (interactive) {
            clickRegions.add(ClickRegion(rs, onLeft = { controller.resetColorPickerToDefault() }))
        }

        // 5. Quick Preset Swatches
        for ((swRect, swArgb) in layout.swatchRects) {
            val selected = (curArgb and 0x00FFFFFF) == (swArgb and 0x00FFFFFF)
            UiDrawPrimitives.fillRoundedRect(canvas, swRect.x.toFloat(), swRect.y.toFloat(), swRect.w.toFloat(), swRect.h.toFloat(), 2.5f, swArgb)
            if (selected) {
                UiDrawPrimitives.strokeRoundedRect(canvas, (swRect.x - 1).toFloat(), (swRect.y - 1).toFloat(), (swRect.w + 2).toFloat(), (swRect.h + 2).toFloat(), 3f, 0xFFFFFFFF.toInt())
            }
            if (interactive) {
                val captured = swArgb
                clickRegions.add(
                    ClickRegion(swRect, onLeft = {
                        val withCurAlpha = if (picker.allowAlpha) ((picker.alpha and 0xFF) shl 24) or (captured and 0x00FFFFFF) else captured
                        picker.setFromArgb(withCurAlpha)
                        controller.applyColorPickerArgb(withCurAlpha)
                    })
                )
            }
        }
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

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 5f, offsetY = 4f, spread = 4f, maxAlpha = 0x6A)
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 5f, 0xF8131722.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 5f, 0xFF333C52.toInt())

        if (interactive) {
            clickRegions.add(ClickRegion(popRect))
        }

        var ry = y + 5
        for (opt in popover.options) {
            val optRect = UiRect(x + 4, ry, w - 8, rowH - 2)
            val hov = interactive && optRect.contains(mouseX.toDouble(), mouseY.toDouble())
            when {
                opt.active -> UiDrawPrimitives.fillRoundedRect(canvas, optRect.x.toFloat(), optRect.y.toFloat(), optRect.w.toFloat(), optRect.h.toFloat(), 3f, tokens.activeRowBackground)
                hov -> UiDrawPrimitives.fillRoundedRect(canvas, optRect.x.toFloat(), optRect.y.toFloat(), optRect.w.toFloat(), optRect.h.toFloat(), 3f, 0x1AFFFFFF)
            }
            if (opt.verifiedOidc) {
                UiDrawPrimitives.fillCircle(canvas, optRect.x + 7f, optRect.centerY.toFloat(), 2.1f, tokens.semanticVerifiedGreen)
            }
            val right = when {
                opt.active -> "active"
                opt.installed -> opt.version
                else -> "Get"
            }
            val rw = canvas.measureText(right, density.metaTextScale)
            val textY = optRect.y + (optRect.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            val nameOffset = if (opt.verifiedOidc) 14 else 6
            UiDrawPrimitives.drawTextTruncated(
                canvas,
                opt.displayName,
                (optRect.x + nameOffset).toFloat(),
                textY,
                optRect.w - rw - nameOffset - 10,
                if (opt.active) 0xFFF4F7FC.toInt() else 0xFFC7CEDB.toInt(),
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
        val topBarH = if (density.compact) 28 else 34
        val footerH = if (density.compact) 22 else 26

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 6f, offsetY = 5f, spread = 5f, maxAlpha = 0x62)
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 6f, tokens.panelBackground)
        UiDrawPrimitives.fillTopRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), topBarH.toFloat(), 6f, 0xFF151924.toInt())
        canvas.fillRect(x + 5, y, (w - 10).coerceAtLeast(4), 2, tokens.accentColor)
        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 1, y + topBarH, w - 2, 0xFF232838.toInt())

        if (interactive) {
            clickRegions.add(ClickRegion(bounds))
        }

        // Strata emblem on left of Modules Browser top bar
        val embSize = (topBarH - 12).coerceIn(12, 18).toFloat()
        UiDrawPrimitives.drawStrataEmblem(canvas, (x + 10).toFloat(), y + (topBarH - embSize) / 2f + 1f, embSize)

        val tabs = listOf(
            ModulesOverlayTab.INSTALLED to "Installed (${modulesController.installedRows().size})",
            ModulesOverlayTab.REGISTRY to "Registry",
            ModulesOverlayTab.LIBRARIES to "Libraries (${modulesController.libraryModules().size})",
            ModulesOverlayTab.ALPHA to if (controller.runtime.unsafeAlphaEnabled) "Alpha (On)" else "Alpha",
        )
        var tx = x + 16 + embSize.roundToInt()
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
                    val crashed = modulesController.crashedCount(row.record)
                    val rowH = if (density.compact) 28 else 32
                    val rowRect = UiRect(x + 1, ry, contentW - 2, rowH)
                    val rowClip = intersectRect(rowRect, bodyRect)
                    val rowHov = interactive && rowClip != null && rowClip.contains(mouseX.toDouble(), mouseY.toDouble())
                    val rowBg = when {
                        row.expanded -> 0xFF181E2C.toInt()
                        rowHov -> UiDrawPrimitives.blendOver(tokens.panelBackground, 0xFFFFFF, 0.05)
                        else -> tokens.panelBackground
                    }
                    canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, rowBg)
                    if (row.expanded) canvas.fillRect(x + 1, ry, 2, rowH, tokens.accentColor)

                    // Status dot (red if crashed, green if verified, accent blue if local dev)
                    val dotColor = when {
                        crashed > 0 -> tokens.semanticCrashRed
                        row.record.channel == dev.skyblock.platform.registry.ModuleChannel.LOCAL_DEV -> tokens.accentColor
                        else -> tokens.semanticVerifiedGreen
                    }
                    UiDrawPrimitives.fillCircle(canvas, (x + 13).toFloat(), ry + rowH / 2f, 2.6f, dotColor)

                    val chevX = x + contentW - 12f
                    UiDrawPrimitives.drawChevron(canvas, chevX, ry + rowH / 2f, expanded = row.expanded, argb = if (row.expanded) tokens.accentColor else 0xFF6B7489.toInt())

                    val countText = if (crashed > 0) "${row.enabledCount}/${row.totalCount} · $crashed err" else "${row.enabledCount}/${row.totalCount} on"
                    val cntW = canvas.measureText(countText, density.metaTextScale)
                    val cntPillW = cntW + 10
                    val cntX = x + contentW - 22 - cntPillW
                    val cntY = ry + (rowH - 13) / 2
                    UiDrawPrimitives.fillRoundedRect(canvas, cntX.toFloat(), cntY.toFloat(), cntPillW.toFloat(), 13f, 3f, if (crashed > 0) 0x2AF85149 else if (row.enabledCount > 0) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.20) else 0x16FFFFFF)
                    canvas.drawText(countText, (cntX + 5).toFloat(), cntY + (13 - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, if (crashed > 0) tokens.semanticCrashRed else if (row.enabledCount > 0) tokens.accentColor else 0xFF8B95AA.toInt(), density.metaTextScale)

                    val titleY = ry + (rowH - canvas.lineHeight(density.textScale)) / 2f + 0.5f
                    val metaY = ry + (rowH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f

                    val drawnName = UiDrawPrimitives.drawTextTruncated(canvas, mod.name, (x + 22).toFloat(), titleY, (cntX - (x + 30)).coerceAtLeast(52), 0xFFF4F7FC.toInt(), density.textScale, shadow = row.expanded)
                    val repoX = x + 22 + canvas.measureText(drawnName, density.textScale) + 8
                    val repoMaxW = cntX - repoX - 10
                    if (repoMaxW > 48) {
                        val repoSlug = mod.repository.removePrefix("https://").removePrefix("http://")
                        val chanTag = if (row.record.channel == dev.skyblock.platform.registry.ModuleChannel.LOCAL_DEV) "Local" else "Verified"
                        UiDrawPrimitives.drawTextTruncated(canvas, "v${mod.version} · $chanTag · $repoSlug", repoX.toFloat(), metaY, repoMaxW, 0xFF6B758A.toInt(), density.metaTextScale)
                    }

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
                        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 10, ry - 1, contentW - 20, 0xFF1B202C.toInt())
                    }
                }
            }
            ModulesOverlayTab.LIBRARIES -> {
                val libs = modulesController.libraryModules()
                if (libs.isEmpty()) {
                    canvas.drawText("No shared library modules loaded.", (x + 14).toFloat(), (ry + 12).toFloat(), 0xFF7D8596.toInt(), density.metaTextScale)
                }
                for (lib in libs) {
                    val rowH = 34
                    val cardRect = UiRect(x + 10, ry + 3, contentW - 20, rowH - 4)
                    UiDrawPrimitives.fillRoundedRect(canvas, cardRect.x.toFloat(), cardRect.y.toFloat(), cardRect.w.toFloat(), cardRect.h.toFloat(), 4f, 0xFF141824.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, cardRect.x.toFloat(), cardRect.y.toFloat(), cardRect.w.toFloat(), cardRect.h.toFloat(), 4f, 0xFF23293A.toInt())
                    val deps = modulesController.dependentCount(lib.manifest.id)
                    val depText = "$deps dependent${if (deps == 1) "" else "s"}"
                    val dw = canvas.measureText(depText, density.metaTextScale)
                    UiDrawPrimitives.drawTextTruncated(canvas, "${lib.manifest.name} v${lib.manifest.version}", (cardRect.x + 8).toFloat(), (cardRect.y + 5).toFloat(), cardRect.w - dw - 20, 0xFFF4F7FC.toInt(), density.textScale)
                    canvas.drawText(depText, (cardRect.right - 8 - dw).toFloat(), (cardRect.y + 6).toFloat(), tokens.accentColor, density.metaTextScale)
                    UiDrawPrimitives.drawTextTruncated(canvas, "Exports: ${lib.manifest.exportedPackages.joinToString(", ")}", (cardRect.x + 8).toFloat(), (cardRect.y + 18).toFloat(), cardRect.w - 16, 0xFF7D879B.toInt(), density.metaTextScale)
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
        val tileH = if (density.compact) 19 else 22
        val gridRows = if (row.tiles.isEmpty()) 0 else (row.tiles.size + cols - 1) / cols
        val auditBandH = 18
        val actionBarH = 24
        val bodyH = auditBandH + 6 + gridRows * (tileH + 3) + 6 + actionBarH

        canvas.fillRect(x + 1, y, w - 2, bodyH, tokens.expandedBodyBackground)
        canvas.fillRect(x + 1, y, 2, bodyH, tokens.accentSoftColor)

        // Permissions & provenance audit strip
        val commitLabel = if (row.record.commitSha == "localdev") "local" else row.record.commitSha.take(7)
        val auditText = "${mod.license} · $commitLabel · ${modulesController.formatPermissionAudit(row.record)}"
        UiDrawPrimitives.drawTextTruncated(canvas, auditText, (x + 12).toFloat(), (y + 5).toFloat(), w - 24, 0xFF7D899E.toInt(), density.metaTextScale)

        val gridTop = y + auditBandH + 4
        val colW = if (cols == 2) (w - 30) / 2 else (w - 24)
        row.tiles.forEachIndexed { idx, tile ->
            val cx = x + 12 + (idx % cols) * (colW + 6)
            val cy = gridTop + (idx / cols) * (tileH + 3)
            val tileRect = UiRect(cx, cy, colW, tileH)
            val tileClip = intersectRect(tileRect, bodyClip)
            val hov = interactive && tileClip != null && tileClip.contains(mouseX.toDouble(), mouseY.toDouble())
            val fill = if (tile.enabled) tokens.activeRowBackground else 0xFF141822.toInt()
            UiDrawPrimitives.fillRoundedRect(canvas, cx.toFloat(), cy.toFloat(), colW.toFloat(), tileH.toFloat(), 3f, if (hov) UiDrawPrimitives.blendOver(fill, 0xFFFFFF, 0.06) else fill)
            if (tile.enabled) canvas.fillRect(cx, cy + 2, 2, (tileH - 4).coerceAtLeast(2), tokens.accentColor)

            val badge = when {
                tile.enabled -> "on"
                tile.conflictProviderName != null -> "${tile.conflictProviderName}"
                else -> "off"
            }
            val bw = canvas.measureText(badge, density.metaTextScale)
            val ty = cy + (tileH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
            UiDrawPrimitives.drawTextTruncated(canvas, tile.displayName, (cx + 7).toFloat(), ty, colW - bw - 18, if (tile.enabled) 0xFFFFFFFF.toInt() else 0xFF8A94A8.toInt(), density.metaTextScale)
            canvas.drawText(badge, (cx + colW - 6 - bw).toFloat(), ty, if (tile.enabled) tokens.accentColor else if (tile.conflictProviderName != null) tokens.semanticSandboxWarningAmber else 0xFF525B6E.toInt(), density.metaTextScale)
            if (interactive && tileClip != null) {
                val capturedModId = mod.id
                val capturedFeatId = tile.featureId
                clickRegions.add(ClickRegion(tileClip, onLeft = { modulesController.toggleFeatureInPack(capturedModId, capturedFeatId) }))
            }
        }

        val actY = y + bodyH - actionBarH
        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 12, actY, w - 24, 0xFF1E2330.toInt())
        val actTy = actY + (actionBarH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f

        var ax = x + 12
        val enW = canvas.measureText("Enable All", density.metaTextScale)
        val enClip = intersectRect(UiRect(ax - 2, actY + 2, enW + 8, actionBarH - 4), bodyClip)
        canvas.drawText("Enable All", ax.toFloat(), actTy, tokens.accentColor, density.metaTextScale)
        if (interactive && enClip != null) clickRegions.add(ClickRegion(enClip, onLeft = { modulesController.enableWholePack(mod.id) }))
        ax += enW + 14

        val disW = canvas.measureText("Disable All", density.metaTextScale)
        val disClip = intersectRect(UiRect(ax - 2, actY + 2, disW + 6, actionBarH - 4), bodyClip)
        canvas.drawText("Disable All", ax.toFloat(), actTy, 0xFF8A94A8.toInt(), density.metaTextScale)
        if (interactive && disClip != null) clickRegions.add(ClickRegion(disClip, onLeft = { modulesController.disableAll(mod.id) }))
        ax += disW + 14

        val cfgW = canvas.measureText("Configure", density.metaTextScale)
        val cfgClip = intersectRect(UiRect(ax - 2, actY + 2, cfgW + 6, actionBarH - 4), bodyClip)
        canvas.drawText("Configure", ax.toFloat(), actTy, 0xFFC5CEE0.toInt(), density.metaTextScale)
        if (interactive && cfgClip != null) {
            clickRegions.add(
                ClickRegion(cfgClip, onLeft = {
                    controller.searchQuery = mod.name.substringBefore(' ')
                    modulesController.searchFocused = false
                    controller.modulesOverlayOpen = false
                })
            )
        }
        ax += cfgW + 14

        if (row.record.archivePath != null) {
            val relW = canvas.measureText("Reload", density.metaTextScale)
            val relClip = intersectRect(UiRect(ax - 2, actY + 2, relW + 6, actionBarH - 4), bodyClip)
            canvas.drawText("Reload", ax.toFloat(), actTy, tokens.semanticVerifiedGreen, density.metaTextScale)
            if (interactive && relClip != null) clickRegions.add(ClickRegion(relClip, onLeft = { modulesController.reloadModule(mod.id) }))
        }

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
                val rowH = if (density.compact) 28 else 32
                val tileH = if (density.compact) 19 else 22
                modulesController.installedRows().sumOf { row ->
                    var h = rowH
                    if (row.expanded) {
                        val gridRows = if (row.tiles.isEmpty()) 0 else (row.tiles.size + cols - 1) / cols
                        h += 18 + 6 + gridRows * (tileH + 3) + 6 + 24
                    }
                    h
                }.coerceAtLeast(32)
            }
            ModulesOverlayTab.LIBRARIES -> (modulesController.libraryModules().size * 34).coerceAtLeast(32)
            ModulesOverlayTab.REGISTRY -> (modulesController.registryResults().size * 24).coerceAtLeast(32)
            ModulesOverlayTab.ALPHA -> (modulesController.alphaResults().size * 24).coerceAtLeast(46)
        }
    }

    // -------------------------------------------------------------------------
    // Interactive Dev Console & Live Feature Profiler Drawer
    // -------------------------------------------------------------------------

    private fun renderDevConsoleOverlay(
        canvas: UiCanvas,
        devCtrl: DevOverlayController,
        tokens: UiThemeTokens,
        density: UiDensityProfile,
        viewportWidth: Int,
        viewportHeight: Int,
        dockRect: UiRect,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val bounds = devCtrl.computeConsoleBounds(viewportWidth, viewportHeight, dockRect.y)
        val x = bounds.x
        val y = bounds.y
        val w = bounds.w
        val h = bounds.h
        val topBarH = if (density.compact) 28 else 34
        val modStripH = 22
        val footerH = if (density.compact) 22 else 26
        val snap = devCtrl.snapshot()

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 6f, offsetY = 5f, spread = 5f, maxAlpha = 0x62)
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 6f, tokens.panelBackground)
        UiDrawPrimitives.fillTopRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), topBarH.toFloat(), 6f, 0xFF151924.toInt())
        canvas.fillRect(x + 5, y, (w - 10).coerceAtLeast(4), 2, tokens.semanticVerifiedGreen)
        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 1, y + topBarH, w - 2, 0xFF232838.toInt())

        if (interactive) {
            clickRegions.add(ClickRegion(bounds))
        }

        val embSize = (topBarH - 12).coerceIn(12, 18).toFloat()
        UiDrawPrimitives.drawStrataEmblem(canvas, (x + 10).toFloat(), y + (topBarH - embSize) / 2f + 1f, embSize)

        var tx = x + 16 + embSize.roundToInt()
        val tabY = y + 2 + (topBarH - 2 - canvas.lineHeight(density.textScale)) / 2f
        val tabs = listOf(
            DevConsoleTab.PROFILER to "Profiler (${snap.featureHealth.size})",
            DevConsoleTab.DIAGNOSTICS to "Diagnostics (${snap.diagnostics.size})",
        )
        for ((tab, label) in tabs) {
            val active = devCtrl.consoleTab == tab
            val tw = canvas.measureText(label, density.textScale)
            val tRect = UiRect(tx - 4, y + 2, tw + 8, topBarH - 4)
            canvas.drawText(label, tx.toFloat(), tabY, if (active) 0xFFF4F7FC.toInt() else 0xFF7D879B.toInt(), density.textScale)
            if (active) canvas.fillRect(tx, y + topBarH - 2, tw, 2, tokens.accentColor)
            if (interactive) {
                val cap = tab
                clickRegions.add(ClickRegion(tRect, onLeft = { devCtrl.selectConsoleTab(cap) }))
            }
            tx += tw + 14
        }

        // Right controls: HUD Monitor toggle + Reload + Close
        val closeRect = UiRect(x + w - 22, y + 4, 18, topBarH - 8)
        UiDrawPrimitives.drawCloseIcon(canvas, closeRect.centerX.toFloat(), closeRect.centerY.toFloat(), 3f, 0xFF8A94A8.toInt())
        if (interactive) {
            clickRegions.add(ClickRegion(closeRect, onLeft = { controller.devConsoleOpen = false }))
        }

        val relBtnW = 46
        val relRect = UiRect(closeRect.x - relBtnW - 6, y + 5, relBtnW, topBarH - 10)
        val relHov = interactive && relRect.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.fillRoundedRect(canvas, relRect.x.toFloat(), relRect.y.toFloat(), relRect.w.toFloat(), relRect.h.toFloat(), 3f, if (relHov) 0xFF21304A.toInt() else 0xFF192438.toInt())
        val rtw = canvas.measureText("Reload", density.metaTextScale)
        canvas.drawText("Reload", (relRect.centerX - rtw / 2).toFloat(), relRect.y + (relRect.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, tokens.accentColor, density.metaTextScale)
        if (interactive) {
            clickRegions.add(ClickRegion(relRect, onLeft = { devCtrl.reloadActiveDevModule() }))
        }

        val hudLbl = if (controller.devOverlayVisible) "HUD: On" else "HUD: Off"
        val hudW = canvas.measureText(hudLbl, density.metaTextScale) + 12
        val hudRect = UiRect(relRect.x - hudW - 6, y + 5, hudW, topBarH - 10)
        UiDrawPrimitives.fillRoundedRect(canvas, hudRect.x.toFloat(), hudRect.y.toFloat(), hudRect.w.toFloat(), hudRect.h.toFloat(), 3f, if (controller.devOverlayVisible) 0x263FB950 else 0x16FFFFFF)
        val htw = canvas.measureText(hudLbl, density.metaTextScale)
        canvas.drawText(hudLbl, (hudRect.centerX - htw / 2).toFloat(), hudRect.y + (hudRect.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, if (controller.devOverlayVisible) tokens.semanticVerifiedGreen else 0xFF8A94A8.toInt(), density.metaTextScale)
        if (interactive) {
            clickRegions.add(
                ClickRegion(hudRect, onLeft = {
                    controller.devOverlayVisible = !controller.devOverlayVisible
                    onToggleDevOverlay(controller.devOverlayVisible)
                })
            )
        }

        // Module selector strip
        val stripY = y + topBarH + 1
        canvas.fillRect(x + 1, stripY, w - 2, modStripH, 0xFF10131C.toInt())
        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 1, stripY + modStripH, w - 2, 0xFF1E2330.toInt())
        var mx = x + 10
        val modPillY = stripY + 3
        val modPillH = modStripH - 6
        for (modId in devCtrl.availableFeatureModules()) {
            val selected = snap.activeDevModuleId == modId
            val mw = canvas.measureText(modId, density.metaTextScale) + 12
            if (mx + mw > x + w - 70) break
            val mRect = UiRect(mx, modPillY, mw, modPillH)
            UiDrawPrimitives.fillRoundedRect(canvas, mRect.x.toFloat(), mRect.y.toFloat(), mRect.w.toFloat(), mRect.h.toFloat(), 3f, if (selected) tokens.activeRowBackground else 0x14FFFFFF)
            canvas.drawText(modId, (mRect.x + 6).toFloat(), modPillY + (modPillH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, if (selected) tokens.accentColor else 0xFF8A94A8.toInt(), density.metaTextScale)
            if (interactive) {
                val capId = modId
                clickRegions.add(ClickRegion(mRect, onLeft = { devCtrl.selectModule(capId) }))
            }
            mx += mw + 5
        }
        val actLbl = if (devCtrl.consoleTab == DevConsoleTab.PROFILER) "Reset Stats" else "Clear All"
        val actW = canvas.measureText(actLbl, density.metaTextScale)
        val actRect = UiRect(x + w - 14 - actW, modPillY, actW + 6, modPillH)
        canvas.drawText(actLbl, (actRect.x + 2).toFloat(), modPillY + (modPillH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, 0xFF8A94A8.toInt(), density.metaTextScale)
        if (interactive) {
            clickRegions.add(
                ClickRegion(actRect, onLeft = {
                    if (devCtrl.consoleTab == DevConsoleTab.PROFILER) devCtrl.resetProfiler() else devCtrl.clearDiagnostics()
                })
            )
        }

        // Scrollable console body
        val bodyY = stripY + modStripH + 1
        val bodyH = (h - topBarH - modStripH - footerH - 3).coerceAtLeast(40)
        val bodyRect = UiRect(x + 1, bodyY, w - 2, bodyH)
        val contentH = when (devCtrl.consoleTab) {
            DevConsoleTab.PROFILER -> (snap.featureHealth.size * 22 + 8).coerceAtLeast(32)
            DevConsoleTab.DIAGNOSTICS -> (snap.diagnostics.size * 68 + 8).coerceAtLeast(32)
        }
        devCtrl.updateConsoleScrollBounds(contentH, bodyH)
        if (interactive) {
            scrollZones.add(ScrollZone(bodyRect) { delta -> devCtrl.scrollConsole(delta) })
        }

        canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
        val contentW = if (devCtrl.consoleMaxScroll > 0) w - 6 else w - 2
        var cy = bodyY + 4 - devCtrl.consoleScrollOffset

        when (devCtrl.consoleTab) {
            DevConsoleTab.PROFILER -> {
                val sorted = snap.featureHealth.sortedWith(
                    compareByDescending<dev.skyblock.platform.runtime.FeatureHealthSnapshot> {
                        when (it.state) {
                            LifecycleState.CRASHED_PAUSED -> 3
                            LifecycleState.SANDBOX_BLOCKED -> 2
                            LifecycleState.ENABLED -> 1
                            else -> 0
                        }
                    }.thenByDescending { it.avgExecutionMs }
                        .thenByDescending { it.peakExecutionMs }
                )
                for (fh in sorted) {
                    val rowH = 21
                    val rRect = UiRect(x + 8, cy, contentW - 16, rowH - 2)
                    val crashed = fh.state == LifecycleState.CRASHED_PAUSED
                    UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), rRect.h.toFloat(), 3f, if (crashed) 0xFF221418.toInt() else 0xFF131722.toInt())
                    val dotCol = when (fh.state) {
                        LifecycleState.ENABLED -> tokens.semanticVerifiedGreen
                        LifecycleState.CRASHED_PAUSED -> tokens.semanticCrashRed
                        LifecycleState.SANDBOX_BLOCKED -> tokens.semanticSandboxWarningAmber
                        else -> 0xFF5A6378.toInt()
                    }
                    UiDrawPrimitives.fillCircle(canvas, (rRect.x + 8).toFloat(), rRect.centerY.toFloat(), 2.3f, dotCol)

                    val ty = rRect.y + (rRect.h - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f
                    if (crashed) {
                        val retryW = 36
                        val retryRect = UiRect(rRect.right - retryW - 4, rRect.y + 2, retryW, rRect.h - 4)
                        val retryClip = intersectRect(retryRect, bodyRect)
                        UiDrawPrimitives.fillRoundedRect(canvas, retryRect.x.toFloat(), retryRect.y.toFloat(), retryRect.w.toFloat(), retryRect.h.toFloat(), 2.5f, 0xFF3A1A20.toInt())
                        val rtw2 = canvas.measureText("Retry", density.metaTextScale)
                        canvas.drawText("Retry", (retryRect.centerX - rtw2 / 2).toFloat(), ty, 0xFFFFFFFF.toInt(), density.metaTextScale)
                        if (interactive && retryClip != null) {
                            val capKey = fh.key
                            clickRegions.add(ClickRegion(retryClip, onLeft = { devCtrl.retryFeature(capKey.moduleId, capKey.featureId) }))
                        }
                        UiDrawPrimitives.drawTextTruncated(canvas, "${fh.key.featureId} · ${fh.lastErrorSummary ?: "crashed"}", (rRect.x + 16).toFloat(), ty, rRect.w - retryW - 26, tokens.semanticCrashRed, density.metaTextScale)
                    } else {
                        val metricsStr = String.format("avg %.2fms · peak %.2fms · %d res", fh.avgExecutionMs, fh.peakExecutionMs, fh.trackedResources)
                        val mw = canvas.measureText(metricsStr, density.metaTextScale)
                        val barW = 42
                        val barX = rRect.right - mw - barW - 14
                        if (barX > rRect.x + 90) {
                            UiDrawPrimitives.fillRoundedRect(canvas, barX.toFloat(), (rRect.centerY - 2).toFloat(), barW.toFloat(), 4f, 2f, 0xFF1F2433.toInt())
                            val loadNorm = (fh.avgExecutionMs / 2.0).coerceIn(0.0, 1.0)
                            val fillW = (barW * loadNorm).toInt().coerceAtLeast(if (fh.totalCalls > 0) 2 else 0)
                            val barCol = if (fh.avgExecutionMs > 1.0) tokens.semanticSandboxWarningAmber else tokens.accentColor
                            if (fillW > 0) UiDrawPrimitives.fillRoundedRect(canvas, barX.toFloat(), (rRect.centerY - 2).toFloat(), fillW.toFloat(), 4f, 2f, barCol)
                        }
                        val nameMaxW = (barX - (rRect.x + 22)).coerceAtLeast(48)
                        UiDrawPrimitives.drawTextTruncated(canvas, fh.key.featureId.substringAfterLast('.'), (rRect.x + 16).toFloat(), ty, nameMaxW, if (fh.state == LifecycleState.ENABLED) 0xFFF4F7FC.toInt() else 0xFF7D879B.toInt(), density.metaTextScale)
                        canvas.drawText(metricsStr, (rRect.right - 6 - mw).toFloat(), ty, 0xFF8A94A8.toInt(), density.metaTextScale)
                    }
                    cy += rowH
                }
            }

            DevConsoleTab.DIAGNOSTICS -> {
                if (snap.diagnostics.isEmpty()) {
                    canvas.drawText("No diagnostics or crashes recorded. All features healthy.", (x + 14).toFloat(), (cy + 8).toFloat(), tokens.semanticVerifiedGreen, density.metaTextScale)
                }
                for (diag in snap.diagnostics) {
                    val cardH = 64
                    val cRect = UiRect(x + 8, cy, contentW - 16, cardH - 4)
                    val barCol = when (diag.kind) {
                        DiagnosticKind.FEATURE_CRASH -> tokens.semanticCrashRed
                        DiagnosticKind.SANDBOX_VIOLATION -> tokens.semanticSandboxWarningAmber
                        else -> tokens.accentColor
                    }
                    UiDrawPrimitives.fillRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 4f, 0xFF121621.toInt())
                    canvas.fillRect(cRect.x, cRect.y + 3, 2, cRect.h - 6, barCol)

                    // Copy Trace button
                    val cpW = 52
                    val cpRect = UiRect(cRect.right - cpW - 6, cRect.y + 5, cpW, 15)
                    val cpClip = intersectRect(cpRect, bodyRect)
                    UiDrawPrimitives.fillRoundedRect(canvas, cpRect.x.toFloat(), cpRect.y.toFloat(), cpRect.w.toFloat(), cpRect.h.toFloat(), 3f, 0xFF1B2335.toInt())
                    val cpTw = canvas.measureText("Copy", density.metaTextScale)
                    canvas.drawText("Copy", (cpRect.centerX - cpTw / 2).toFloat(), (cpRect.y + 3).toFloat(), tokens.accentColor, density.metaTextScale)
                    if (interactive && cpClip != null) {
                        val capDiag = diag
                        clickRegions.add(
                            ClickRegion(cpClip, onLeft = {
                                onCopyText(devCtrl.formatCrashReport(capDiag))
                                devCtrl.lastConsoleStatus = "Copied stack trace for ${capDiag.moduleId} to clipboard."
                            })
                        )
                    }

                    // Retry button if feature crash
                    var rightBtnEdge = cpRect.x - 4
                    if (diag.featureId != null && diag.kind == DiagnosticKind.FEATURE_CRASH) {
                        val rtW = 40
                        val rtRect = UiRect(rightBtnEdge - rtW, cRect.y + 5, rtW, 15)
                        val rtClip = intersectRect(rtRect, bodyRect)
                        UiDrawPrimitives.fillRoundedRect(canvas, rtRect.x.toFloat(), rtRect.y.toFloat(), rtRect.w.toFloat(), rtRect.h.toFloat(), 3f, 0xFF33181E.toInt())
                        val rtw3 = canvas.measureText("Retry", density.metaTextScale)
                        canvas.drawText("Retry", (rtRect.centerX - rtw3 / 2).toFloat(), (rtRect.y + 3).toFloat(), 0xFFFFFFFF.toInt(), density.metaTextScale)
                        if (interactive && rtClip != null) {
                            val mId = diag.moduleId
                            val fId = diag.featureId!!
                            clickRegions.add(ClickRegion(rtClip, onLeft = { devCtrl.retryFeature(mId, fId) }))
                        }
                        rightBtnEdge = rtRect.x - 4
                    }

                    UiDrawPrimitives.drawTextTruncated(canvas, diag.title, (cRect.x + 10).toFloat(), (cRect.y + 6).toFloat(), (rightBtnEdge - (cRect.x + 12)).coerceAtLeast(48), 0xFFF4F7FC.toInt(), density.metaTextScale)
                    UiDrawPrimitives.drawTextTruncated(canvas, diag.detail, (cRect.x + 10).toFloat(), (cRect.y + 20).toFloat(), cRect.w - 18, barCol, density.metaTextScale)
                    val frameLine = diag.suggestedFix ?: diag.stackFrames.firstOrNull().orEmpty()
                    if (frameLine.isNotEmpty()) {
                        UiDrawPrimitives.drawTextTruncated(canvas, frameLine, (cRect.x + 10).toFloat(), (cRect.y + 34).toFloat(), cRect.w - 18, 0xFF8A94A8.toInt(), density.metaTextScale)
                    }
                    if (diag.sweptResources > 0) {
                        UiDrawPrimitives.drawTextTruncated(canvas, "Swept ${diag.sweptResources} resources cleanly · host unaffected", (cRect.x + 10).toFloat(), (cRect.y + 46).toFloat(), cRect.w - 18, tokens.semanticVerifiedGreen, density.metaTextScale)
                    }
                    cy += cardH
                }
            }
        }
        canvas.popScissor()

        if (devCtrl.consoleMaxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, x + w - 4, bodyRect.y + 2, bodyRect.h - 4, devCtrl.consoleScrollOffset, devCtrl.consoleMaxScroll, contentH, tokens.accentColor)
        }

        val footerY = y + h - footerH
        UiDrawPrimitives.drawHorizontalDivider(canvas, x + 1, footerY, w - 2, 0xFF232838.toInt())
        val portStr = snap.hotReloadPort?.let { "127.0.0.1:$it" } ?: "offline"
        val footText = devCtrl.lastConsoleStatus ?: "Strata Dev · Hot-reload $portStr · Sandbox enforced · Ctrl+R reloads"
        UiDrawPrimitives.drawTextTruncated(canvas, footText, (x + 12).toFloat(), footerY + (footerH - canvas.lineHeight(density.metaTextScale)) / 2f + 0.5f, w - 24, 0xFF7B879E.toInt(), density.metaTextScale)
        UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 6f, tokens.panelBorder, 1f)
    }

    // -------------------------------------------------------------------------
    // Strata-Branded Bottom Command & Search Dock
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
        val dockR = (density.panelRadius + 1f).coerceAtMost(7f)

        UiDrawPrimitives.drawSoftShadow(canvas, dx.toFloat(), dy.toFloat(), dockW.toFloat(), dockH.toFloat(), dockR, offsetY = 4f, spread = 4f, maxAlpha = 0x5E)
        UiDrawPrimitives.fillRoundedRect(canvas, dx.toFloat(), dy.toFloat(), dockW.toFloat(), dockH.toFloat(), dockR, 0xF210141D.toInt())
        UiDrawPrimitives.strokeRoundedRect(
            canvas,
            dx.toFloat(),
            dy.toFloat(),
            dockW.toFloat(),
            dockH.toFloat(),
            dockR,
            if (searchFocused) tokens.accentColor else tokens.panelBorder,
        )

        val scale = density.metaTextScale
        val textY = dy + (dockH - canvas.lineHeight(scale)) / 2f + 0.5f

        // Strata 3-layer isometric emblem on left of dock
        val emblemSize = (dockH - 10).coerceIn(12, 18).toFloat()
        UiDrawPrimitives.drawStrataEmblem(canvas, (dx + 8).toFloat(), dy + (dockH - emblemSize) / 2f, emblemSize)
        val afterEmblemX = dx + 12 + emblemSize.roundToInt()
        UiDrawPrimitives.drawVerticalDivider(canvas, afterEmblemX, dy + 6, dockH - 12, 0xFF232838.toInt())

        val devW = 34
        val profLabel = controller.runtime.activeProfileName
        val profW = (canvas.measureText(profLabel, scale) + 14).coerceIn(32, 62)
        val hudW = 34
        val modsW = 52

        val devX = dx + dockW - devW - 3
        val profX = devX - profW
        val hudX = profX - hudW
        val modsX = hudX - modsW
        val searchEndX = modsX - 3

        // Search input with vector magnifying glass, live match count pill, and clear button
        val searchStartX = afterEmblemX + 6
        UiDrawPrimitives.drawSearchIcon(canvas, (searchStartX + 4).toFloat(), dy + dockH / 2f, if (searchFocused) tokens.accentColor else 0xFF6B7489.toInt())

        val hasQuery = controller.searchQuery.isNotEmpty()
        var rightSearchLimit = searchEndX - 4
        if (hasQuery) {
            val clearRect = UiRect(rightSearchLimit - 12, dy + 4, 12, dockH - 8)
            val clearHov = interactive && clearRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawCloseIcon(canvas, clearRect.centerX.toFloat(), clearRect.centerY.toFloat(), 2.2f, if (clearHov) 0xFFFFFFFF.toInt() else 0xFF7D879B.toInt())
            if (interactive) {
                clickRegions.add(ClickRegion(clearRect, onLeft = { controller.searchQuery = "" }))
            }
            rightSearchLimit -= 14

            val matchCount = controller.totalSearchMatchCount()
            val badge = "$matchCount"
            val bw = canvas.measureText(badge, scale) + 8
            val bx = rightSearchLimit - bw
            val by = dy + (dockH - 13) / 2
            if (bx > searchStartX + 44) {
                UiDrawPrimitives.fillRoundedRect(canvas, bx.toFloat(), by.toFloat(), bw.toFloat(), 13f, 3f, if (matchCount > 0) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24) else 0x28F85149)
                canvas.drawText(badge, (bx + 4).toFloat(), by + (13 - canvas.lineHeight(scale)) / 2f + 0.5f, if (matchCount > 0) tokens.accentColor else tokens.semanticCrashRed, scale)
                rightSearchLimit = bx - 4
            }
        }

        val searchRect = UiRect(searchStartX, dy + 2, (rightSearchLimit - searchStartX).coerceAtLeast(36), dockH - 4)
        val caret = if (searchFocused && (cursorBlinkFrame / 20L) % 2L == 0L) "|" else ""
        val searchText = if (!hasQuery && !searchFocused) "Search Strata..." else "${controller.searchQuery}$caret"
        val searchColor = if (!hasQuery && !searchFocused) 0xFF6B7489.toInt() else 0xFFF4F7FC.toInt()
        UiDrawPrimitives.drawTextTruncated(canvas, searchText, (searchStartX + 13).toFloat(), textY, (searchRect.w - 14).coerceAtLeast(24), searchColor, scale)
        if (interactive) {
            clickRegions.add(ClickRegion(searchRect, onLeft = { searchFocused = true }))
        }

        val divY = dy + 6
        val divH = dockH - 12
        UiDrawPrimitives.drawVerticalDivider(canvas, modsX, divY, divH, 0xFF232838.toInt())
        UiDrawPrimitives.drawVerticalDivider(canvas, hudX, divY, divH, 0xFF232838.toInt())
        UiDrawPrimitives.drawVerticalDivider(canvas, profX, divY, divH, 0xFF232838.toInt())
        UiDrawPrimitives.drawVerticalDivider(canvas, devX, divY, divH, 0xFF232838.toInt())

        // Modules
        val modsRect = UiRect(modsX + 2, dy + 3, modsW - 4, dockH - 6)
        val modsHov = interactive && modsRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (controller.modulesOverlayOpen || modsHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, modsRect.x.toFloat(), modsRect.y.toFloat(), modsRect.w.toFloat(), modsRect.h.toFloat(), 3.5f, if (controller.modulesOverlayOpen) tokens.activeRowBackground else 0x18FFFFFF)
        }
        val mTw = canvas.measureText("Modules", scale)
        canvas.drawText("Modules", (modsRect.centerX - mTw / 2).toFloat(), textY, if (controller.modulesOverlayOpen) tokens.accentColor else 0xFFB8C2D4.toInt(), scale)
        if (interactive) {
            clickRegions.add(
                ClickRegion(modsRect, onLeft = {
                    controller.closePopovers()
                    controller.devConsoleOpen = false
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

        // Dev (L-Click opens Dev Console when wired, R-Click toggles live HUD monitor)
        val devRect = UiRect(devX + 2, dy + 3, devW - 4, dockH - 6)
        val devHov = interactive && devRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (controller.devConsoleOpen || devHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, devRect.x.toFloat(), devRect.y.toFloat(), devRect.w.toFloat(), devRect.h.toFloat(), 3.5f, if (controller.devConsoleOpen) tokens.activeRowBackground else 0x18FFFFFF)
        }
        val dTw = canvas.measureText("Dev", scale)
        canvas.drawText("Dev", (devRect.centerX - dTw / 2).toFloat(), textY, if (controller.devConsoleOpen) tokens.accentColor else if (controller.devOverlayVisible) tokens.semanticVerifiedGreen else 0xFF6B7489.toInt(), scale)
        if (interactive) {
            clickRegions.add(
                ClickRegion(
                    rect = devRect,
                    onLeft = {
                        if (devController != null) {
                            controller.closePopovers()
                            controller.modulesOverlayOpen = false
                            controller.devConsoleOpen = !controller.devConsoleOpen
                        } else {
                            controller.devOverlayVisible = !controller.devOverlayVisible
                            onToggleDevOverlay(controller.devOverlayVisible)
                        }
                    },
                    onRight = {
                        controller.devOverlayVisible = !controller.devOverlayVisible
                        onToggleDevOverlay(controller.devOverlayVisible)
                    },
                )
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
                UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 6f, 0xFF12151E.toInt())
                canvas.fillRect(x + 5, y, (w - 10).coerceAtLeast(4), 2, tokens.accentColor)
                UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 6f, 0xFF2B3244.toInt())

                UiDrawPrimitives.drawStrataEmblem(canvas, (x + pad).toFloat(), (y + pad - 1).toFloat(), 15f)
                val oidcW = canvas.measureText("OIDC OK", metaScale)
                canvas.drawText("OIDC OK", (x + w - pad - oidcW).toFloat(), (y + pad + 1).toFloat(), tokens.semanticVerifiedGreen, metaScale)
                UiDrawPrimitives.drawTextTruncated(canvas, "Install ${modal.release.manifest.name}", (x + pad + 20).toFloat(), (y + pad).toFloat(), w - pad * 2 - oidcW - 30, 0xFFF4F7FC.toInt(), titleScale)
                UiDrawPrimitives.drawTextTruncated(canvas, "${modal.release.manifest.id} @ ${modal.release.shortCommitSha} · Strata sandbox", (x + pad + 20).toFloat(), (y + pad + 15).toFloat(), w - pad * 2 - 20, 0xFF7B879E.toInt(), metaScale)

                val div1Y = y + pad + 29
                UiDrawPrimitives.drawHorizontalDivider(canvas, x + pad, div1Y, w - pad * 2, 0xFF222838.toInt())

                val labelColW = 68
                val valX = x + pad + labelColW
                val valMaxW = w - pad * 2 - labelColW
                var py = div1Y + 10

                canvas.drawText("HTTP", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, modal.networkSummary, valX.toFloat(), py.toFloat(), valMaxW, 0xFFEDF0F5.toInt(), bodyScale)
                py += 17

                if (modal.websocketSummary != "None") {
                    canvas.drawText("WebSocket", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                    UiDrawPrimitives.drawTextTruncated(canvas, modal.websocketSummary, valX.toFloat(), py.toFloat(), valMaxW, tokens.accentColor, bodyScale)
                    py += 17
                }

                canvas.drawText("Chat", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, modal.chatSummary, valX.toFloat(), py.toFloat(), valMaxW, 0xFFEDF0F5.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, "Destructive commands hard-blocked", valX.toFloat(), (py + 11).toFloat(), valMaxW, 0xFF5A6273.toInt(), metaScale)
                py += 25

                canvas.drawText("Clipboard", (x + pad).toFloat(), py.toFloat(), 0xFF7D8596.toInt(), bodyScale)
                UiDrawPrimitives.drawTextTruncated(canvas, modal.clipboardSummary, valX.toFloat(), py.toFloat(), valMaxW, 0xFFEDF0F5.toInt(), bodyScale)
                py += 16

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
