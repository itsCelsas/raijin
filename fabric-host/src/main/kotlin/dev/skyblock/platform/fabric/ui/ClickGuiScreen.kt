package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.SkyblockPlatformMod
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.SoundField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TextField
import dev.skyblock.platform.sdk.ToggleField
import dev.skyblock.platform.sdk.UiThemeTokens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import com.mojang.blaze3d.platform.InputConstants

/**
 * Unified floating ClickGUI screen implementing:
 * - `01-feature-catalog-clickgui.svg` (draggable columns, inline settings, provider swap, General UI Tint, bottom dock)
 * - `02-modules-browser-clickgui.svg` (compact accordion Modules overlay)
 * - `04-permission-prompt-and-alpha-warning.svg` (standard permission prompt & opt-in alpha Mixin modal)
 */
class ClickGuiScreen(
    private val controller: ClickGuiController,
    private val modulesController: ModulesOverlayController,
    private val modalController: SecurityModalController,
    private val onOpenHudEditor: () -> Unit,
    private val onInstallRelease: (RegistryRelease, String?) -> Unit,
) : Screen(Component.literal("SkyBlock Platform ClickGUI")) {

    private var searchFocused: Boolean = false
    private var draggingSliderKey: Triple<String, String, SliderField>? = null
    private var draggingThemeSlider: String? = null // "surface" or "opacity"

    private data class ClickRegion(val x: Int, val y: Int, val w: Int, val h: Int, val onLeft: () -> Unit, val onRight: () -> Unit = {}) {
        fun contains(mx: Double, my: Double): Boolean = mx >= x && mx <= x + w && my >= y && my <= y + h
    }

    private val clickRegions = mutableListOf<ClickRegion>()
    private val sliderRegions = mutableListOf<SliderHitRegion>()

    private data class SliderHitRegion(
        val x: Int,
        val y: Int,
        val w: Int,
        val h: Int,
        val applyNormalized: (Double) -> Unit,
        val onStartDrag: () -> Unit,
    ) {
        fun contains(mx: Double, my: Double): Boolean = mx >= x && mx <= x + w && my >= y && my <= y + h
    }

    override fun isPauseScreen(): Boolean = false

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        clickRegions.clear()
        sliderRegions.clear()

        val tokens = controller.runtime.currentTokens()
        val font = Minecraft.getInstance().font

        // Subtle dark scrim over live Minecraft world
        graphics.fill(0, 0, width, height, 0x880B0E14.toInt())

        // Render floating category columns
        for (col in controller.columns) {
            renderColumn(graphics, font, col, tokens)
        }

        // Provider swap popover (renders above columns)
        controller.providerPopover?.let { popover ->
            renderProviderPopover(graphics, font, popover, tokens)
        }

        // Compact Modules overlay drawer (02)
        if (controller.modulesOverlayOpen) {
            renderModulesOverlay(graphics, font, tokens)
        }

        // Slim bottom utility dock (consistent across 01 and 02)
        renderBottomDock(graphics, font, tokens)

        // Security modal overlays (04)
        modalController.activeModal?.let { modal ->
            renderSecurityModal(graphics, font, modal, tokens)
        }
    }

    private fun renderColumn(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        col: ColumnLayoutState,
        tokens: UiThemeTokens,
    ) {
        val headerH = 32
        val x = col.x
        val y = col.y
        val w = col.width

        // Header bar
        g.fill(x, y, x + w, y + headerH, tokens.headerBackground)
        g.outline(x, y, w, headerH, tokens.panelBorder)
        g.text(font, col.category.displayName, x + 12, y + 12, 0xFFEDF0F5.toInt(), false)
        g.text(font, if (col.collapsed) ">" else "v", x + w - 16, y + 12, 0xFF676F80.toInt(), false)

        clickRegions.add(
            ClickRegion(
                x, y, w, headerH,
                onLeft = { controller.startDraggingColumn(col.category, lastMouseX, lastMouseY) },
                onRight = { controller.toggleColumnCollapsed(col.category) },
            )
        )

        if (col.collapsed) return

        var cursorY = y + headerH
        if (col.category == FeatureCategory.GENERAL) {
            cursorY = renderGeneralThemeColumnBody(g, font, x, cursorY, w, tokens)
        } else {
            val rows = controller.rowsForCategory(col.category)
            for (row in rows) {
                val rowH = 29
                val bg = if (row.enabled) tokens.activeRowBackground else tokens.panelBackground
                g.fill(x, cursorY, x + w, cursorY + rowH, bg)
                if (row.enabled) {
                    g.fill(x, cursorY, x + 3, cursorY + rowH, tokens.accentColor)
                }

                val nameColor = when {
                    row.enabled -> 0xFFF4F7FB.toInt()
                    row.installedModuleId == null -> 0xFF636B7C.toInt()
                    else -> 0xFF7A8294.toInt()
                }
                g.text(font, row.displayName, x + 12, cursorY + 10, nameColor, false)

                // Custom non-canonical dot indicator (amber)
                if (!row.canonical) {
                    val dotX = x + 12 + font.width(row.displayName) + 6
                    g.fill(dotX, cursorY + 12, dotX + 4, cursorY + 16, tokens.semanticSandboxWarningAmber)
                }

                val rightLabel = row.providerLabel
                val rightColor = if (row.installedModuleId == null) tokens.accentColor else 0xFF6B7486.toInt()
                g.text(font, rightLabel, x + w - 12 - font.width(rightLabel), cursorY + 10, rightColor, false)

                val capturedRow = row
                clickRegions.add(
                    ClickRegion(
                        x, cursorY, w, rowH,
                        onLeft = {
                            val needsInstall = controller.leftClickFeature(capturedRow)
                            if (needsInstall != null) {
                                modalController.openInstallPrompt(needsInstall, capturedRow.featureId)
                            }
                        },
                        onRight = { controller.rightClickFeature(capturedRow) },
                    )
                )
                cursorY += rowH

                // Inline settings expansion on right-click
                val expanded = controller.expandedFeatureKey
                if (expanded != null && expanded.first == row.installedModuleId && expanded.second == row.featureId) {
                    cursorY = renderInlineFeatureSettings(g, font, x, cursorY, w, row, tokens)
                }
            }
        }

        // Column outer border
        g.outline(x, y, w, (cursorY - y).coerceAtLeast(headerH), tokens.panelBorder)
    }

    private fun renderInlineFeatureSettings(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        x: Int,
        startY: Int,
        w: Int,
        row: CatalogFeatureRow,
        tokens: UiThemeTokens,
    ): Int {
        val modId = row.installedModuleId ?: return startY
        val schema = controller.runtime.getFeatureSchema(modId, row.featureId)
        val config = controller.runtime.getFeatureConfig(modId, row.featureId) ?: return startY
        val modRecord = controller.runtime.getModule(modId)

        var y = startY
        val bodyStartY = y

        // Provider selector pill (click opens compact Provider Swap popover)
        val provY = y + 8
        g.fill(x, y, x + w, provY + 30, tokens.expandedBodyBackground)
        g.fill(x, y, x + 3, provY + 30, tokens.accentSoftColor)
        g.fill(x + 10, provY, x + w - 10, provY + 24, 0xFF171B24.toInt())
        g.outline(x + 10, provY, w - 20, 24, tokens.accentColor)
        g.fill(x + 18, provY + 9, x + 23, provY + 14, tokens.semanticVerifiedGreen)
        g.text(font, modRecord?.manifest?.name ?: modId, x + 28, provY + 8, 0xFFEDF0F5.toInt(), false)
        g.text(font, ">", x + w - 20, provY + 8, 0xFF8B94A6.toInt(), false)

        if (row.canonical) {
            clickRegions.add(
                ClickRegion(
                    x + 10, provY, w - 20, 24,
                    onLeft = { controller.openProviderSwap(row.featureId, x + w + 6, bodyStartY) },
                )
            )
        }
        y = provY + 30

        for (field in schema.fields) {
            when (field) {
                is ToggleField -> {
                    val on = config.getBoolean(field.key, field.defaultValue)
                    g.fill(x, y, x + w, y + 24, tokens.expandedBodyBackground)
                    g.fill(x, y, x + 3, y + 24, tokens.accentSoftColor)
                    g.text(font, field.label, x + 12, y + 8, if (on) 0xFFD5DBE6.toInt() else 0xFF7A8294.toInt(), false)
                    val boxX = x + w - 22
                    val boxY = y + 6
                    g.fill(boxX, boxY, boxX + 12, boxY + 12, if (on) tokens.accentColor else 0xFF181A22.toInt())
                    g.outline(boxX, boxY, 12, 12, if (on) tokens.accentColor else 0xFF323745.toInt())
                    clickRegions.add(ClickRegion(x, y, w, 24, onLeft = { config.set(field.key, !on) }))
                    y += 24
                }
                is DropdownField -> {
                    val current = config.getString(field.key, field.defaultValue)
                    g.fill(x, y, x + w, y + 24, tokens.expandedBodyBackground)
                    g.fill(x, y, x + 3, y + 24, tokens.accentSoftColor)
                    g.text(font, field.label, x + 12, y + 8, 0xFFD5DBE6.toInt(), false)
                    g.text(font, current, x + w - 12 - font.width(current), y + 8, tokens.accentColor, false)
                    clickRegions.add(
                        ClickRegion(x, y, w, 24, onLeft = {
                            val nextIdx = (field.options.indexOf(current) + 1) % field.options.size
                            config.set(field.key, field.options[nextIdx])
                        })
                    )
                    y += 24
                }
                is SliderField -> {
                    val value = config.getDouble(field.key, field.defaultValue)
                    val norm = ((value - field.min) / (field.max - field.min)).coerceIn(0.0, 1.0)
                    g.fill(x, y, x + w, y + 28, tokens.expandedBodyBackground)
                    g.fill(x, y, x + 3, y + 28, tokens.accentSoftColor)
                    val sx = x + 10
                    val sy = y + 2
                    val sw = w - 20
                    val sh = 24
                    g.fill(sx, sy, sx + sw, sy + sh, 0xFF151820.toInt())
                    val fillW = (sw * norm).toInt()
                    g.fill(sx, sy, sx + fillW, sy + sh, tokens.sliderFillColor)
                    g.fill(sx + fillW.coerceAtLeast(1) - 1, sy, sx + fillW.coerceAtLeast(1) + 1, sy + sh, tokens.sliderEdgeColor)
                    g.text(font, field.label, sx + 8, sy + 8, 0xFFD5DBE6.toInt(), false)
                    val valText = String.format("%.2f%s", value, field.unitSuffix)
                    g.text(font, valText, sx + sw - 8 - font.width(valText), sy + 8, 0xFFEDF0F5.toInt(), false)

                    val applyNorm: (Double) -> Unit = { t ->
                        val raw = field.min + t.coerceIn(0.0, 1.0) * (field.max - field.min)
                        val stepped = Math.round(raw / field.step) * field.step
                        config.set(field.key, field.clamp(stepped))
                    }
                    sliderRegions.add(
                        SliderHitRegion(sx, sy, sw, sh, applyNorm) {
                            draggingSliderKey = Triple(modId, row.featureId, field)
                        }
                    )
                    y += 28
                }
                is ColorField -> {
                    val color = config.getColor(field.key, field.defaultValue)
                    g.fill(x, y, x + w, y + 24, tokens.expandedBodyBackground)
                    g.fill(x, y, x + 3, y + 24, tokens.accentSoftColor)
                    g.text(font, field.label, x + 12, y + 8, 0xFFD5DBE6.toInt(), false)
                    val swX = x + w - 24
                    g.fill(swX, y + 5, swX + 14, y + 19, color)
                    g.outline(swX, y + 5, 14, 14, 0xFF2D3340.toInt())
                    clickRegions.add(
                        ClickRegion(x, y, w, 24, onLeft = {
                            val palette = GeneralUiTintConfig.PRESET_SWATCHES.map { GeneralUiTintConfig.withAlpha(it, 0xFF) }
                            val idx = (palette.indexOf(color) + 1) % palette.size
                            config.set(field.key, palette[idx])
                        })
                    )
                    y += 24
                }
                is MultiCheckboxField -> {
                    val selected = config.getStringSet(field.key, field.defaultValue)
                    g.fill(x, y, x + w, y + 24, tokens.expandedBodyBackground)
                    g.fill(x, y, x + 3, y + 24, tokens.accentSoftColor)
                    g.text(font, field.label, x + 12, y + 8, 0xFFD5DBE6.toInt(), false)
                    val summary = "${selected.size}/${field.options.size}"
                    g.text(font, summary, x + w - 12 - font.width(summary), y + 8, tokens.accentColor, false)
                    clickRegions.add(
                        ClickRegion(x, y, w, 24, onLeft = {
                            val next = if (selected.size == field.options.size) emptySet() else field.options.toSet()
                            config.set(field.key, next)
                        })
                    )
                    y += 24
                }
                is RangeSliderField -> {
                    val range = config.getRange(field.key, field.defaultValue)
                    g.fill(x, y, x + w, y + 24, tokens.expandedBodyBackground)
                    g.fill(x, y, x + 3, y + 24, tokens.accentSoftColor)
                    g.text(font, field.label, x + 12, y + 8, 0xFFD5DBE6.toInt(), false)
                    val rangeText = String.format("%.0f-%.0f%s", range.min, range.max, field.unitSuffix)
                    g.text(font, rangeText, x + w - 12 - font.width(rangeText), y + 8, tokens.accentColor, false)
                    y += 24
                }
                is SoundField -> {
                    val currentSound = config.getString(field.key, field.defaultValue)
                    g.fill(x, y, x + w, y + 24, tokens.expandedBodyBackground)
                    g.fill(x, y, x + 3, y + 24, tokens.accentSoftColor)
                    g.text(font, field.label, x + 12, y + 8, 0xFFD5DBE6.toInt(), false)
                    val shortName = currentSound.substringAfterLast('.')
                    g.text(font, shortName, x + w - 12 - font.width(shortName), y + 8, tokens.accentColor, false)
                    y += 24
                }
                is StringListField -> {
                    val items = config.getStringList(field.key, field.defaultValue)
                    g.fill(x, y, x + w, y + 24, tokens.expandedBodyBackground)
                    g.fill(x, y, x + 3, y + 24, tokens.accentSoftColor)
                    g.text(font, field.label, x + 12, y + 8, 0xFFD5DBE6.toInt(), false)
                    val count = "${items.size} items"
                    g.text(font, count, x + w - 12 - font.width(count), y + 8, 0xFF9AA2B1.toInt(), false)
                    y += 24
                }
                else -> {
                    g.fill(x, y, x + w, y + 22, tokens.expandedBodyBackground)
                    g.text(font, field.label, x + 12, y + 7, 0xFF9AA2B1.toInt(), false)
                    y += 22
                }
            }
        }

        // Quiet Footer: Jump to HUD + Commit SHA
        g.fill(x, y, x + w, y + 26, tokens.expandedBodyBackground)
        g.fill(x + 10, y + 2, x + w - 10, y + 3, 0xFF1B1E27.toInt())
        if (row.hasHudAnchor) {
            g.text(font, "Jump to HUD", x + 12, y + 10, tokens.accentColor, false)
            clickRegions.add(ClickRegion(x + 10, y + 4, 90, 20, onLeft = onOpenHudEditor))
        }
        val sha = row.commitSha ?: "local"
        g.text(font, sha, x + w - 12 - font.width(sha), y + 10, 0xFF5A6273.toInt(), false)
        y += 26
        return y
    }

    private fun renderGeneralThemeColumnBody(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        x: Int,
        startY: Int,
        w: Int,
        tokens: UiThemeTokens,
    ): Int {
        var y = startY
        val cfg = controller.runtime.currentConfig()

        // ClickGUI Theme row
        g.fill(x, y, x + w, y + 29, tokens.activeRowBackground)
        g.fill(x, y, x + 3, y + 29, tokens.accentColor)
        g.text(font, "ClickGUI Theme", x + 12, y + 10, 0xFFF4F7FB.toInt(), false)
        g.text(font, if (controller.clickGuiThemeExpanded) "v" else ">", x + w - 16, y + 10, tokens.accentColor, false)
        clickRegions.add(
            ClickRegion(x, y, w, 29, onLeft = { controller.clickGuiThemeExpanded = !controller.clickGuiThemeExpanded })
        )
        y += 29
        if (!controller.clickGuiThemeExpanded) return y

        // UI Tint swatches row
        g.fill(x, y, x + w, y + 28, tokens.expandedBodyBackground)
        g.fill(x, y, x + 3, y + 28, tokens.accentSoftColor)
        g.text(font, "UI Tint", x + 12, y + 10, 0xFFD5DBE6.toInt(), false)
        var swX = x + 114
        for (rgb in GeneralUiTintConfig.PRESET_SWATCHES) {
            val selected = (cfg.accentRgb and 0x00FFFFFF) == (rgb and 0x00FFFFFF)
            g.fill(swX, y + 8, swX + 11, y + 19, GeneralUiTintConfig.withAlpha(rgb, 0xFF))
            if (selected) g.outline(swX - 1, y + 7, 13, 13, 0xFFFFFFFF.toInt())
            val captured = rgb
            clickRegions.add(ClickRegion(swX - 1, y + 6, 14, 15, onLeft = { controller.selectAccentColor(captured) }))
            swX += 18
        }
        y += 28

        // Surface Tint slider
        g.fill(x, y, x + w, y + 27, tokens.expandedBodyBackground)
        g.fill(x, y, x + 3, y + 27, tokens.accentSoftColor)
        val sx = x + 10
        val sw = w - 20
        val surfaceFill = (sw * cfg.surfaceTintIntensity).toInt()
        g.fill(sx, y + 2, sx + sw, y + 24, 0xFF151820.toInt())
        g.fill(sx, y + 2, sx + surfaceFill, y + 24, tokens.sliderFillColor)
        g.fill(sx, y + 22, sx + surfaceFill, y + 24, tokens.accentColor)
        g.text(font, "Surface Tint", sx + 8, y + 9, 0xFFD5DBE6.toInt(), false)
        val surfPct = "${(cfg.surfaceTintIntensity * 100).toInt()}%"
        g.text(font, surfPct, sx + sw - 8 - font.width(surfPct), y + 9, 0xFFEDF0F5.toInt(), false)
        sliderRegions.add(
            SliderHitRegion(sx, y + 2, sw, 22, { t -> controller.setSurfaceTintIntensity(t) }) {
                draggingThemeSlider = "surface"
            }
        )
        y += 27

        // Panel Opacity slider
        g.fill(x, y, x + w, y + 27, tokens.expandedBodyBackground)
        g.fill(x, y, x + 3, y + 27, tokens.accentSoftColor)
        val opNorm = ((cfg.panelOpacity - 0.25) / 0.75).coerceIn(0.0, 1.0)
        val opFill = (sw * opNorm).toInt()
        g.fill(sx, y + 2, sx + sw, y + 24, 0xFF151820.toInt())
        g.fill(sx, y + 2, sx + opFill, y + 24, tokens.sliderFillColor)
        g.fill(sx, y + 22, sx + opFill, y + 24, tokens.accentColor)
        g.text(font, "Opacity", sx + 8, y + 9, 0xFFD5DBE6.toInt(), false)
        val opPct = "${(cfg.panelOpacity * 100).toInt()}%"
        g.text(font, opPct, sx + sw - 8 - font.width(opPct), y + 9, 0xFFEDF0F5.toInt(), false)
        sliderRegions.add(
            SliderHitRegion(sx, y + 2, sw, 22, { t -> controller.setPanelOpacity(0.25 + t * 0.75) }) {
                draggingThemeSlider = "opacity"
            }
        )
        y += 27

        // Tint Module HUDs toggle
        g.fill(x, y, x + w, y + 26, tokens.expandedBodyBackground)
        g.fill(x, y, x + 3, y + 26, tokens.accentSoftColor)
        g.text(font, "Tint Module HUDs", x + 12, y + 8, 0xFF9AA2B1.toInt(), false)
        val bx = x + w - 22
        g.fill(bx, y + 7, bx + 11, y + 18, if (cfg.tintModuleHuds) tokens.accentColor else 0xFF181A22.toInt())
        g.outline(bx, y + 7, 11, 11, if (cfg.tintModuleHuds) tokens.accentColor else 0xFF323745.toInt())
        clickRegions.add(ClickRegion(x, y, w, 26, onLeft = { controller.toggleTintModuleHuds() }))
        y += 26

        return y
    }

    private fun renderProviderPopover(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        popover: ProviderSwapPopover,
        tokens: UiThemeTokens,
    ) {
        val w = 220
        val h = 36 + popover.options.size * 27
        val x = popover.anchorX.coerceAtMost(width - w - 10)
        val y = popover.anchorY.coerceAtMost(height - h - 50)

        g.fill(x, y, x + w, y + h, 0xF5161922.toInt())
        g.outline(x, y, w, h, 0xFF3A4358.toInt())

        var ry = y + 6
        for (opt in popover.options) {
            if (opt.active) {
                g.fill(x + 6, ry, x + w - 6, ry + 25, 0xFF21293A.toInt())
            }
            val dotColor = if (opt.installed && opt.verifiedOidc) tokens.semanticVerifiedGreen else 0xFF4F5666.toInt()
            g.fill(x + 14, ry + 10, x + 19, ry + 15, dotColor)
            g.text(font, opt.displayName, x + 26, ry + 8, if (opt.active) 0xFFF2F5FA.toInt() else 0xFFC7CEDB.toInt(), false)
            val right = when {
                opt.active -> "active"
                opt.installed -> opt.version
                else -> "Get"
            }
            val rightColor = if (opt.active || !opt.installed) tokens.accentColor else 0xFF676F80.toInt()
            g.text(font, right, x + w - 12 - font.width(right), ry + 8, rightColor, false)

            val captured = opt
            clickRegions.add(
                ClickRegion(x + 6, ry, w - 12, 25, onLeft = {
                    val needsInstall = controller.selectProviderOption(captured)
                    if (needsInstall != null) {
                        modalController.openInstallPrompt(needsInstall, popover.canonicalSlotId)
                    }
                })
            )
            ry += 27
        }
        g.fill(x + 8, ry + 2, x + w - 8, ry + 3, 0xFF252B3B.toInt())
        g.text(font, "Shared HUD position preserved", x + 14, ry + 9, 0xFF6F788A.toInt(), false)
    }

    private fun renderModulesOverlay(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        tokens: UiThemeTokens,
    ) {
        val w = 680.coerceAtMost(width - 40)
        val h = 440.coerceAtMost(height - 96)
        val x = (width - w) / 2
        val y = ((height - h - 48) / 2).coerceAtLeast(24)

        g.fill(x, y, x + w, y + h, tokens.panelBackground)
        g.fill(x, y, x + w, y + 36, tokens.headerBackground)
        g.outline(x, y, w, h, tokens.panelBorder)

        val tabs = listOf(
            ModulesOverlayTab.INSTALLED to "Installed (${modulesController.installedRows().size})",
            ModulesOverlayTab.REGISTRY to "Registry",
            ModulesOverlayTab.LIBRARIES to "Libraries (${modulesController.libraryModules().size})",
            ModulesOverlayTab.ALPHA to if (controller.runtime.unsafeAlphaEnabled) "Alpha (On)" else "Alpha (Off)",
        )
        var tx = x + 16
        for ((tab, label) in tabs) {
            val active = modulesController.activeTab == tab
            g.text(font, label, tx, y + 14, if (active) 0xFFF2F5FA.toInt() else 0xFF7D8596.toInt(), false)
            val tw = font.width(label)
            if (active) g.fill(tx, y + 34, tx + tw, y + 36, tokens.accentColor)
            val captured = tab
            clickRegions.add(ClickRegion(tx - 4, y + 4, tw + 8, 28, onLeft = { modulesController.activeTab = captured }))
            tx += tw + 18
        }

        // Close button
        g.text(font, "x", x + w - 18, y + 14, 0xFF676F80.toInt(), false)
        clickRegions.add(ClickRegion(x + w - 26, y + 4, 22, 28, onLeft = { controller.modulesOverlayOpen = false }))

        var ry = y + 44
        when (modulesController.activeTab) {
            ModulesOverlayTab.INSTALLED -> {
                for (row in modulesController.installedRows()) {
                    if (ry > y + h - 56) break
                    val mod = row.record.manifest
                    g.fill(x + 1, ry, x + w - 1, ry + 32, if (row.expanded) 0xFF181C26.toInt() else tokens.panelBackground)
                    if (row.expanded) g.fill(x + 1, ry, x + 4, ry + 32, tokens.accentColor)
                    g.fill(x + 14, ry + 13, x + 20, ry + 19, tokens.semanticVerifiedGreen)
                    g.text(font, "${mod.name}  v${mod.version}", x + 28, ry + 12, 0xFFF2F5FA.toInt(), false)
                    val countText = "${row.enabledCount}/${row.totalCount} on"
                    g.text(font, countText, x + w - 34 - font.width(countText), ry + 12, 0xFF9AA2B1.toInt(), false)
                    g.text(font, if (row.expanded) "v" else ">", x + w - 18, ry + 12, tokens.accentColor, false)

                    val capturedId = mod.id
                    clickRegions.add(ClickRegion(x + 1, ry, w - 2, 32, onLeft = { modulesController.toggleAccordion(capturedId) }))
                    ry += 32

                    if (row.expanded) {
                        val bodyTop = ry
                        val gridRows = (row.tiles.size + 1) / 2
                        val bodyH = 68 + gridRows * 28
                        g.fill(x + 1, ry, x + w - 1, ry + bodyH, tokens.expandedBodyBackground)
                        g.text(font, "OIDC OK", x + 16, ry + 8, tokens.semanticVerifiedGreen, false)
                        val meta = "${row.record.commitSha} · 26.3+26.4 · perms: ${mod.permissions.httpDomains.ifEmpty { listOf("none") }.joinToString()}"
                        g.text(font, meta, x + 70, ry + 8, 0xFF7D8596.toInt(), false)

                        val colW = (w - 48) / 2
                        row.tiles.forEachIndexed { idx, tile ->
                            val cx = x + 16 + (idx % 2) * (colW + 16)
                            val cy = ry + 26 + (idx / 2) * 28
                            g.fill(cx, cy, cx + colW, cy + 24, if (tile.enabled) tokens.activeRowBackground else 0xFF13151B.toInt())
                            if (tile.enabled) g.fill(cx, cy, cx + 2, cy + 24, tokens.accentColor)
                            g.text(font, tile.displayName, cx + 10, cy + 8, if (tile.enabled) 0xFFEDF0F5.toInt() else 0xFF828A9C.toInt(), false)
                            val badge = when {
                                tile.enabled -> "on"
                                tile.conflictProviderName != null -> "${tile.conflictProviderName} active"
                                else -> "off"
                            }
                            val badgeCol = when {
                                tile.enabled -> tokens.accentColor
                                tile.conflictProviderName != null -> tokens.semanticSandboxWarningAmber
                                else -> 0xFF4F5666.toInt()
                            }
                            g.text(font, badge, cx + colW - 8 - font.width(badge), cy + 8, badgeCol, false)
                            clickRegions.add(
                                ClickRegion(cx, cy, colW, 24, onLeft = { modulesController.toggleFeatureInPack(capturedId, tile.featureId) })
                            )
                        }

                        val actionY = bodyTop + bodyH - 24
                        g.text(font, "Enable Whole Pack", x + 16, actionY, tokens.accentColor, false)
                        clickRegions.add(ClickRegion(x + 14, actionY - 4, 115, 20, onLeft = { modulesController.enableWholePack(capturedId) }))
                        g.text(font, "Disable All", x + 146, actionY, 0xFF828A9C.toInt(), false)
                        clickRegions.add(ClickRegion(x + 144, actionY - 4, 70, 20, onLeft = { modulesController.disableAll(capturedId) }))
                        g.text(font, "Uninstall", x + w - 70, actionY, tokens.semanticCrashRed, false)
                        clickRegions.add(ClickRegion(x + w - 74, actionY - 4, 62, 20, onLeft = { modulesController.uninstallModule(capturedId) }))
                        ry += bodyH + 2
                    }
                }
            }
            ModulesOverlayTab.LIBRARIES -> {
                for (lib in modulesController.libraryModules()) {
                    g.text(font, "${lib.manifest.name} v${lib.manifest.version}  exports: ${lib.manifest.exportedPackages.joinToString()}", x + 18, ry + 8, 0xFFDCE1EA.toInt(), false)
                    ry += 26
                }
            }
            ModulesOverlayTab.REGISTRY -> {
                for (rel in modulesController.registryResults()) {
                    g.text(font, "${rel.manifest.name} v${rel.manifest.version} · ${rel.manifest.repository}", x + 18, ry + 8, 0xFFDCE1EA.toInt(), false)
                    g.text(font, "Install", x + w - 58, ry + 8, tokens.accentColor, false)
                    val captured = rel
                    clickRegions.add(ClickRegion(x + w - 64, ry + 4, 52, 20, onLeft = { modalController.openInstallPrompt(captured) }))
                    ry += 26
                }
            }
            ModulesOverlayTab.ALPHA -> {
                if (!controller.runtime.unsafeAlphaEnabled) {
                    g.text(font, "Unsafe Alpha Mixin channel is OFF. Click here to enable (unsandboxed, restart required).", x + 18, ry + 10, tokens.semanticAlphaDangerRed, false)
                    clickRegions.add(ClickRegion(x + 16, ry + 6, w - 32, 24, onLeft = { controller.runtime.unsafeAlphaEnabled = true }))
                } else {
                    for (rel in modulesController.alphaResults()) {
                        g.text(font, "${rel.manifest.name} (${rel.manifest.alphaMixins?.corePr}) · Fabric ${rel.manifest.alphaMixins?.mcVersion}", x + 18, ry + 8, tokens.semanticCrashRed, false)
                        g.text(font, "Review", x + w - 58, ry + 8, tokens.semanticAlphaDangerRed, false)
                        val captured = rel
                        clickRegions.add(ClickRegion(x + w - 64, ry + 4, 52, 20, onLeft = { modalController.openInstallPrompt(captured) }))
                        ry += 26
                    }
                }
            }
        }

        // Status footer
        g.fill(x, y + h - 30, x + w, y + h - 29, tokens.panelBorder)
        val status = "Fabric ${SkyblockPlatformMod.versionAdapter.versionWindow.runningMinecraftVersion} · ${modulesController.installedRows().size} modules OIDC verified · ${modulesController.libraryModules().size} shared libraries active"
        g.text(font, status, x + 16, y + h - 20, 0xFF676F80.toInt(), false)
    }

    private fun renderBottomDock(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        tokens: UiThemeTokens,
    ) {
        val dockW = 536.coerceAtMost(width - 24)
        val dockH = 36
        val dx = (width - dockW) / 2
        val dy = height - 56

        g.fill(dx, dy, dx + dockW, dy + dockH, tokens.panelBackground)
        g.outline(dx, dy, dockW, dockH, tokens.panelBorder)

        val searchText = controller.searchQuery.ifEmpty { "Search features or settings..." }
        val searchColor = if (controller.searchQuery.isEmpty()) 0xFF676F80.toInt() else 0xFFEDF0F5.toInt()
        g.text(font, searchText, dx + 18, dy + 14, searchColor, false)
        clickRegions.add(ClickRegion(dx + 4, dy + 4, 240, 28, onLeft = { searchFocused = true }))

        val modsX = dx + dockW - 270
        if (controller.modulesOverlayOpen) {
            g.fill(modsX - 4, dy + 5, modsX + 60, dy + 31, 0xFF1C2434.toInt())
        }
        g.text(font, "Modules", modsX + 6, dy + 14, if (controller.modulesOverlayOpen) tokens.accentColor else 0xFFC7CEDB.toInt(), false)
        clickRegions.add(ClickRegion(modsX - 4, dy + 4, 64, 28, onLeft = { controller.modulesOverlayOpen = !controller.modulesOverlayOpen }))

        val hudX = dx + dockW - 196
        g.text(font, "HUD", hudX + 10, dy + 14, 0xFFC7CEDB.toInt(), false)
        clickRegions.add(ClickRegion(hudX, dy + 4, 52, 28, onLeft = onOpenHudEditor))

        val profX = dx + dockW - 134
        g.text(font, "${controller.runtime.activeProfileName} v", profX + 8, dy + 14, 0xFF9AA2B1.toInt(), false)
        clickRegions.add(ClickRegion(profX, dy + 4, 64, 28, onLeft = { controller.cycleProfile() }))

        val devX = dx + dockW - 60
        g.fill(devX + 6, dy + 15, devX + 11, dy + 20, tokens.semanticVerifiedGreen)
        g.text(font, "Dev", devX + 16, dy + 14, 0xFF9AA2B1.toInt(), false)
        clickRegions.add(ClickRegion(devX, dy + 4, 56, 28, onLeft = { controller.devOverlayVisible = !controller.devOverlayVisible }))
    }

    private fun renderSecurityModal(
        g: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        modal: ActiveSecurityModal,
        tokens: UiThemeTokens,
    ) {
        g.fill(0, 0, width, height, 0x99000000.toInt())
        val w = 396
        val h = 264
        val x = (width - w) / 2
        val y = (height - h) / 2

        when (modal) {
            is ActiveSecurityModal.StandardPermissionPrompt -> {
                g.fill(x, y, x + w, y + h, tokens.panelBackground)
                g.outline(x, y, w, h, tokens.panelBorder)
                g.text(font, "Install ${modal.release.manifest.name}", x + 18, y + 18, 0xFFF2F5FA.toInt(), false)
                g.text(font, "OIDC OK", x + w - 64, y + 18, tokens.semanticVerifiedGreen, false)
                g.text(font, "${modal.release.manifest.id} @ ${modal.release.shortCommitSha} · sandboxed", x + 18, y + 36, 0xFF676F80.toInt(), false)

                g.text(font, "Network: ${modal.networkSummary}", x + 18, y + 70, 0xFFEDF0F5.toInt(), false)
                g.text(font, "Chat: ${modal.chatSummary}", x + 18, y + 96, 0xFFEDF0F5.toInt(), false)
                g.text(font, "Destructive commands hard-blocked", x + 18, y + 112, 0xFF5A6273.toInt(), false)
                g.text(font, "Clipboard: ${modal.clipboardSummary}", x + 18, y + 136, 0xFFEDF0F5.toInt(), false)

                val summary = if (modal.requestedFeatureName != null) {
                    "Enables ${modal.requestedFeatureName} only. ${modal.otherFeaturesCount} other features stay off."
                } else {
                    "All features stay off until enabled."
                }
                g.text(font, summary, x + 18, y + 174, 0xFF828A9C.toInt(), false)

                // Cancel / Allow buttons
                g.fill(x + w - 186, y + h - 42, x + w - 118, y + h - 16, 0xFF181A22.toInt())
                g.text(font, "Cancel", x + w - 170, y + h - 33, 0xFFC7CEDB.toInt(), false)
                clickRegions.add(ClickRegion(x + w - 186, y + h - 42, 68, 26, onLeft = { modalController.dismiss() }))

                g.fill(x + w - 110, y + h - 42, x + w - 16, y + h - 16, tokens.accentColor)
                g.text(font, "Allow", x + w - 78, y + h - 33, 0xFFFFFFFF.toInt(), false)
                clickRegions.add(
                    ClickRegion(x + w - 110, y + h - 42, 94, 26, onLeft = {
                        onInstallRelease(modal.release, modal.requestedFeatureId)
                        modalController.dismiss()
                    })
                )
            }
            is ActiveSecurityModal.AlphaMixinWarning -> {
                g.fill(x, y, x + w, y + h, tokens.panelBackground)
                g.fill(x, y, x + w, y + 3, tokens.semanticAlphaDangerRed)
                g.outline(x, y, w, h, 0xFF5C2329.toInt())
                g.text(font, "Unsandboxed Alpha Mixin", x + 18, y + 18, 0xFFF2F5FA.toInt(), false)
                g.text(font, "RESTART", x + w - 64, y + 18, tokens.semanticCrashRed, false)
                val alpha = modal.release.manifest.alphaMixins
                g.text(font, "${modal.release.manifest.id} · Fabric ${alpha?.mcVersion ?: "?"} only", x + 18, y + 36, 0xFF828A9C.toInt(), false)
                g.text(font, "Ships raw Mixins: ${alpha?.targets?.firstOrNull()?.substringAfterLast('.') ?: "Minecraft"}", x + 18, y + 70, 0xFFEDF0F5.toInt(), false)
                g.text(font, "Bypasses sandbox and permissions completely.", x + 18, y + 88, 0xFFC7CEDB.toInt(), false)
                g.text(font, "Core PR: ${alpha?.corePr ?: "N/A"}", x + 18, y + 118, tokens.accentColor, false)

                // Mandatory acknowledgement checkbox
                val cbX = x + 18
                val cbY = y + 162
                g.fill(cbX, cbY, cbX + 14, cbY + 14, if (modal.riskAcknowledged) tokens.semanticAlphaDangerRed else 0xFF181A22.toInt())
                g.outline(cbX, cbY, 14, 14, tokens.semanticAlphaDangerRed)
                g.text(font, "I read the source and accept unsandboxed risk", cbX + 22, cbY + 3, 0xFFEDF0F5.toInt(), false)
                clickRegions.add(ClickRegion(cbX, cbY - 2, w - 36, 20, onLeft = { modalController.toggleAlphaRiskCheckbox() }))

                g.fill(x + w - 210, y + h - 42, x + w - 142, y + h - 16, 0xFF181A22.toInt())
                g.text(font, "Cancel", x + w - 194, y + h - 33, 0xFFC7CEDB.toInt(), false)
                clickRegions.add(ClickRegion(x + w - 210, y + h - 42, 68, 26, onLeft = { modalController.dismiss() }))

                val btnColor = if (modal.riskAcknowledged) tokens.semanticAlphaDangerRed else 0xFF3A2326.toInt()
                g.fill(x + w - 134, y + h - 42, x + w - 16, y + h - 16, btnColor)
                g.text(font, "Install & Restart", x + w - 122, y + h - 33, 0xFFFFFFFF.toInt(), false)
                clickRegions.add(
                    ClickRegion(x + w - 134, y + h - 42, 118, 26, onLeft = {
                        val decision = modalController.confirmAlphaInstall(controller.runtime.unsafeAlphaEnabled)
                        if (decision.allowed) {
                            onInstallRelease(modal.release, null)
                        }
                    })
                )
            }
        }
    }

    private var lastMouseX: Int = 0
    private var lastMouseY: Int = 0

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = event.x()
        val my = event.y()
        lastMouseX = mx.toInt()
        lastMouseY = my.toInt()
        searchFocused = false

        if (event.button() == 0) {
            for (slider in sliderRegions.reversed()) {
                if (slider.contains(mx, my)) {
                    slider.onStartDrag()
                    slider.applyNormalized(((mx - slider.x) / slider.w.toDouble()).coerceIn(0.0, 1.0))
                    return true
                }
            }
        }

        for (region in clickRegions.reversed()) {
            if (region.contains(mx, my)) {
                if (event.button() == 0) region.onLeft() else if (event.button() == 1) region.onRight()
                return true
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val mx = event.x()
        val my = event.y()
        if (controller.draggingColumn != null) {
            controller.dragColumnTo(mx.toInt(), my.toInt(), width, height)
            return true
        }
        if (draggingSliderKey != null || draggingThemeSlider != null) {
            for (slider in sliderRegions) {
                if (my >= slider.y - 12 && my <= slider.y + slider.h + 12) {
                    slider.applyNormalized(((mx - slider.x) / slider.w.toDouble()).coerceIn(0.0, 1.0))
                    return true
                }
            }
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        controller.stopDraggingColumn()
        draggingSliderKey = null
        draggingThemeSlider = null
        return super.mouseReleased(event)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            if (modalController.activeModal != null) {
                modalController.dismiss()
                return true
            }
            if (controller.providerPopover != null) {
                controller.providerPopover = null
                return true
            }
            if (controller.modulesOverlayOpen) {
                controller.modulesOverlayOpen = false
                return true
            }
            onClose()
            return true
        }
        if (event.key() == InputConstants.KEY_SLASH && !searchFocused) {
            searchFocused = true
            return true
        }
        if (searchFocused && event.key() == InputConstants.KEY_BACKSPACE && controller.searchQuery.isNotEmpty()) {
            controller.searchQuery = controller.searchQuery.dropLast(1)
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (searchFocused) {
            val ch = event.codepointAsString()
            if (ch.isNotEmpty() && !ch[0].isISOControl()) {
                controller.searchQuery += ch
                return true
            }
        }
        return super.charTyped(event)
    }
}
