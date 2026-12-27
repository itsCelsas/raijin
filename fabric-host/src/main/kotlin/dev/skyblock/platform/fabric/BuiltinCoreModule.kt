package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.FabricHudRenderContext2D
import dev.skyblock.platform.fabric.ui.UiDrawPrimitives
import dev.skyblock.platform.fabric.ui.UiFontFamily
import dev.skyblock.platform.fabric.ui.UiIcon
import dev.skyblock.platform.runtime.ResolvedHudSurfaceMode
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.ToggleField
import dev.skyblock.platform.sdk.VanillaHudElement
import dev.skyblock.platform.sdk.VanillaHudOverride

/**
 * Built-in Raijin Core module providing flagship 2040 glass Economy & HUD widgets using
 * Raijin's native-DPI Inter + Geist Mono typography and analytical SDF surfaces.
 */
class BuiltinCoreModule : SkyblockModule {
    override val id: String = "raijin-core"
    override val name: String = RaijinBrand.CORE_MODULE_NAME
    override val version: String = "1.0.0"

    override fun features(): List<SkyblockFeature> = listOf(
        StatsBarFeature(),
        HideVanillaHeartsFeature(),
        ScoreboardThemeFeature(),
    )

    private class StatsBarFeature : SkyblockFeature {
        override val descriptor = FeatureDescriptor(
            id = "hud.stats_bar",
            canonical = true,
            name = "Stats Bar",
            description = "Glass Raijin HP, Defense, and Mana HUD bar with live segmented meters.",
            category = FeatureCategory.ECONOMY_HUD,
            hudAnchors = listOf("hud.stats_bar.main"),
        )

        override fun configSchema(): ConfigSchema = ConfigSchema(
            listOf(
                ToggleField("show_hp", "Show Health (HP)", true),
                ToggleField("show_mid", "Show Defense / FPS", true),
                ToggleField("show_right", "Show Mana / TPS", true),
                DropdownField("style", "Surface Style", SURFACE_STYLES, "Glass"),
            )
        )

        override fun onEnable(context: FeatureContext) {
            context.registerHudWidget(object : HudWidget {
                override val anchorKey = "hud.stats_bar.main"
                override val displayName = "Stats Bar"
                override val defaultX = 16.0
                override val defaultY = 12.0
                override val baseWidth: Int
                    get() {
                        val activeCount = enabledStatCount(context)
                        return if (activeCount <= 0) 84 else 12 + activeCount * 72 + (activeCount - 1) * 4
                    }
                override val baseHeight = 28
                override val sharedCanonical = true

                private fun enabledStatCount(ctx: FeatureContext): Int {
                    var count = 0
                    if (ctx.config.getBoolean("show_hp", true)) count++
                    if (ctx.config.getBoolean("show_mid", true)) count++
                    if (ctx.config.getBoolean("show_right", true)) count++
                    return count
                }

                override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {
                    val showHp = context.config.getBoolean("show_hp", true)
                    val showMid = context.config.getBoolean("show_mid", true)
                    val showRight = context.config.getBoolean("show_right", true)
                    val surfaceStyle = context.config.getString("style", "Glass")
                    val snap = context.skyblockData.snapshot()
                    val bar = snap.player.actionBarText

                    data class StatSegment(val valueText: String, val unitText: String, val accentColor: Int, val frac: Float)
                    val segments = ArrayList<StatSegment>(3)
                    if (showHp) {
                        val hpVal: String
                        val hpFrac: Float
                        if (!previewMode && bar.isNotBlank()) {
                            val m = HP_FRAC_REGEX.find(bar)
                            if (m != null) {
                                hpVal = m.groupValues[1]
                                val cur = m.groupValues[1].replace(",", "").toFloatOrNull() ?: 1f
                                val maxV = m.groupValues[2].replace(",", "").toFloatOrNull()?.coerceAtLeast(1f) ?: 1f
                                hpFrac = (cur / maxV).coerceIn(0.08f, 1f)
                            } else {
                                hpVal = "${snap.player.health.toInt()}/${snap.player.maxHealth.toInt()}"
                                hpFrac = (snap.player.health / snap.player.maxHealth.coerceAtLeast(1f)).coerceIn(0.08f, 1f)
                            }
                        } else if (!previewMode && snap.player.maxHealth > 0f && !snap.location.inSkyBlock) {
                            hpVal = "${snap.player.health.toInt()}/${snap.player.maxHealth.toInt()}"
                            hpFrac = (snap.player.health / snap.player.maxHealth.coerceAtLeast(1f)).coerceIn(0.08f, 1f)
                        } else {
                            hpVal = "14,200"
                            hpFrac = 0.86f
                        }
                        segments.add(StatSegment(hpVal, "HP", 0xFFF87171.toInt(), hpFrac))
                    }

                    if (showMid) {
                        val midVal: String
                        val midUnit: String
                        val midFrac: Float
                        var midColor = 0xFF4ADE80.toInt()
                        if (!previewMode && bar.isNotBlank()) {
                            val def = DEF_REGEX.find(bar)?.groupValues?.getOrNull(1)
                            if (def != null) {
                                midVal = def
                                midUnit = "DEF"
                                midFrac = 0.72f
                            } else {
                                val fps = snap.player.fps.coerceAtLeast(0)
                                midVal = "$fps"
                                midUnit = "FPS"
                                midFrac = (fps / 60f).coerceIn(0.12f, 1f)
                                midColor = when {
                                    fps >= 50 -> 0xFF4ADE80.toInt()
                                    fps >= 30 -> 0xFFFACC15.toInt()
                                    else -> 0xFFF87171.toInt()
                                }
                            }
                        } else if (!previewMode && !snap.location.inSkyBlock) {
                            val fps = snap.player.fps.coerceAtLeast(0)
                            midVal = "$fps"
                            midUnit = "FPS"
                            midFrac = (fps / 60f).coerceIn(0.12f, 1f)
                            midColor = when {
                                fps >= 50 -> 0xFF4ADE80.toInt()
                                fps >= 30 -> 0xFFFACC15.toInt()
                                else -> 0xFFF87171.toInt()
                            }
                        } else {
                            midVal = "2,410"
                            midUnit = "DEF"
                            midFrac = 0.74f
                        }
                        segments.add(StatSegment(midVal, midUnit, midColor, midFrac))
                    }

                    if (showRight) {
                        val rightVal: String
                        val rightUnit: String
                        val rightFrac: Float
                        if (!previewMode && bar.isNotBlank()) {
                            val m = MANA_FRAC_REGEX.find(bar)
                            if (m != null) {
                                rightVal = m.groupValues[1]
                                rightUnit = "MANA"
                                val cur = m.groupValues[1].replace(",", "").toFloatOrNull() ?: 1f
                                val maxV = m.groupValues[2].replace(",", "").toFloatOrNull()?.coerceAtLeast(1f) ?: 1f
                                rightFrac = (cur / maxV).coerceIn(0.08f, 1f)
                            } else {
                                rightVal = String.format("%.1f", snap.player.serverTps)
                                rightUnit = "TPS"
                                rightFrac = (snap.player.serverTps / 20.0).toFloat().coerceIn(0.1f, 1f)
                            }
                        } else if (!previewMode && !snap.location.inSkyBlock) {
                            rightVal = String.format("%.1f", snap.player.serverTps)
                            rightUnit = "TPS"
                            rightFrac = (snap.player.serverTps / 20.0).toFloat().coerceIn(0.1f, 1f)
                        } else {
                            rightVal = "6,840"
                            rightUnit = "MANA"
                            rightFrac = 0.92f
                        }
                        segments.add(StatSegment(rightVal, rightUnit, ctx.theme.hudAccentOrNeutral, rightFrac))
                    }

                    if (segments.isEmpty()) {
                        if (!previewMode) return
                        segments.add(StatSegment("Stats", "OFF", 0xFF94A3B8.toInt(), 0.25f))
                    }

                    val segW = 72
                    val segGap = 4
                    val startX = 6
                    val w = 12 + segments.size * segW + (segments.size - 1) * segGap

                    val fabricCtx = ctx as? FabricHudRenderContext2D
                    val forcedNoBg = fabricCtx != null && fabricCtx.effectiveSurfaceMode != ResolvedHudSurfaceMode.CARD
                    val noBg = forcedNoBg || surfaceStyle == "No Background"
                    val interCtx = if (fabricCtx != null && fabricCtx.effectiveUseRaijinHudFont) fabricCtx else null
                    if (forcedNoBg) {
                        fabricCtx.noteWidgetCardBounds(0, 0, w, baseHeight, 7)
                    } else if (!noBg) {
                        if (fabricCtx != null) {
                            if (surfaceStyle == "Minimal") {
                                fabricCtx.drawMinimalHudCard(0, 0, w, baseHeight, 6)
                            } else {
                                fabricCtx.drawGlassHudCard(0, 0, w, baseHeight, 7, 0xDF0C111C.toInt(), 0x525B6B85)
                            }
                        } else {
                            ctx.fillRoundedRect(0, 0, w, baseHeight, 7, if (surfaceStyle == "Minimal") 0x7A0A0F18 else 0xDF0C111C.toInt())
                        }
                    }

                    for ((idx, seg) in segments.withIndex()) {
                        val sx = startX + idx * (segW + segGap)
                        if (idx > 0 && !noBg) {
                            ctx.fillRect(sx - 2, 6, 1, baseHeight - 12, 0x1EFFFFFF)
                        }
                        if (interCtx != null) {
                            val valW = interCtx.measureMonoText(seg.valueText, 0.80f)
                            val unitW = interCtx.uiCanvas.measureFontText(seg.unitText, 0.68f, UiFontFamily.SEMIBOLD)
                            val gapW = 3
                            val totalW = valW + gapW + unitW
                            val tx = sx + ((segW - totalW) / 2).coerceAtLeast(1)
                            interCtx.uiCanvas.drawFontText(seg.valueText, tx.toFloat(), 6f, 0xFFF8FAFC.toInt(), scale = 0.80f, shadow = noBg, family = UiFontFamily.MONO)
                            interCtx.uiCanvas.drawFontText(seg.unitText, (tx + valW + gapW).toFloat(), 7f, seg.accentColor, scale = 0.68f, shadow = noBg, family = UiFontFamily.SEMIBOLD)
                        } else {
                            val valW = ctx.textWidth(seg.valueText)
                            val unitW = ctx.textWidth(seg.unitText)
                            val gapW = 3
                            val totalW = valW + gapW + unitW
                            val tx = sx + ((segW - totalW) / 2).coerceAtLeast(0)
                            ctx.drawText(seg.valueText, tx, 6, 0xFFF8FAFC.toInt(), shadow = noBg)
                            ctx.drawText(seg.unitText, tx + valW + gapW, 6, seg.accentColor, shadow = noBg)
                        }
                        val trackX = sx + 5
                        val trackY = baseHeight - 6
                        val trackW = segW - 10
                        ctx.fillRoundedRect(trackX, trackY, trackW, 2, 1, 0x24FFFFFF)
                        val fillW = (trackW * seg.frac).toInt().coerceIn(4, trackW)
                        ctx.fillRoundedRect(trackX, trackY, fillW, 2, 1, seg.accentColor)
                    }
                }
            })
        }
    }

    private class HideVanillaHeartsFeature : SkyblockFeature {
        override val descriptor = FeatureDescriptor(
            id = "hud.hide_vanilla_hearts",
            canonical = true,
            name = "Hide Vanilla Hearts",
            description = "Hides vanilla health and armor bars.",
            category = FeatureCategory.ECONOMY_HUD,
        )

        override fun configSchema(): ConfigSchema = ConfigSchema(
            listOf(
                ToggleField("hide_armor", "Hide Armor Bar", true),
            )
        )

        override fun onEnable(context: FeatureContext) {
            context.hooks.onVanillaHud { element ->
                when (element) {
                    VanillaHudElement.HEARTS -> VanillaHudOverride(hide = true)
                    VanillaHudElement.ARMOR -> VanillaHudOverride(hide = context.config.getBoolean("hide_armor", true))
                    else -> null
                }
            }
        }
    }

    private class ScoreboardThemeFeature : SkyblockFeature {
        override val descriptor = FeatureDescriptor(
            id = "hud.scoreboard_theme",
            canonical = true,
            name = "Scoreboard Theme",
            description = "Replaces the vanilla sidebar with a glass, repositionable Raijin HUD widget.",
            category = FeatureCategory.ECONOMY_HUD,
            hudAnchors = listOf("hud.scoreboard.main"),
        )

        override fun configSchema(): ConfigSchema = ConfigSchema(
            listOf(
                DropdownField("style", "Surface Style", SURFACE_STYLES, "Glass"),
            )
        )

        override fun onEnable(context: FeatureContext) {
            context.hooks.onVanillaHud { element ->
                if (element == VanillaHudElement.SCOREBOARD) VanillaHudOverride(hide = true) else null
            }
            context.registerHudWidget(object : HudWidget {
                override val anchorKey = "hud.scoreboard.main"
                override val displayName = "SkyBlock Scoreboard"
                override val defaultX = 754.0
                override val defaultY = 180.0
                override val baseWidth = 192
                override val baseHeight: Int
                    get() {
                        val liveCount = context.skyblockData.snapshot().scoreboard.lines.take(7).size
                        val rowCount = if (liveCount > 0) liveCount else PREVIEW_SCOREBOARD_LINES.size
                        return (32 + rowCount * 16 + 8).coerceAtLeast(56)
                    }
                override val sharedCanonical = true

                override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {
                    val sb = context.skyblockData.snapshot().scoreboard
                    if (!previewMode && sb.lines.isEmpty()) return
                    val surfaceStyle = context.config.getString("style", "Glass")
                    val title = sb.title.ifBlank { "SKYBLOCK" }
                    val lines = if (sb.lines.isNotEmpty()) sb.lines.take(7) else PREVIEW_SCOREBOARD_LINES
                    val cardH = (32 + lines.size * 16 + 8).coerceAtLeast(56)
                    val fabricCtx = ctx as? FabricHudRenderContext2D
                    val forcedNoBg = fabricCtx != null && fabricCtx.effectiveSurfaceMode != ResolvedHudSurfaceMode.CARD
                    val noBg = forcedNoBg || surfaceStyle == "No Background"
                    val interCtx = if (fabricCtx != null && fabricCtx.effectiveUseRaijinHudFont) fabricCtx else null
                    val accent = ctx.theme.hudAccentOrNeutral
                    if (forcedNoBg) {
                        fabricCtx.noteWidgetCardBounds(0, 0, baseWidth, cardH, 8)
                    } else if (!noBg) {
                        if (fabricCtx != null) {
                            if (surfaceStyle == "Minimal") {
                                fabricCtx.drawMinimalHudCard(0, 0, baseWidth, cardH, 7)
                            } else {
                                fabricCtx.drawGlassHudCard(0, 0, baseWidth, cardH, 8, 0xE60C111C.toInt(), 0x565B6B85)
                            }
                        } else {
                            ctx.fillRoundedRect(0, 0, baseWidth, cardH, 8, if (surfaceStyle == "Minimal") 0x7A0A0F18 else 0xE60C111C.toInt())
                        }
                    }
                    if (fabricCtx != null) {
                        UiDrawPrimitives.drawAccentBar(fabricCtx.uiCanvas, 9f, 8.5f, 2f, 11f, accent)
                        fabricCtx.drawHudIcon(UiIcon.CAT_HUD, 15f, 9f, 10f, accent)
                        if (interCtx != null) {
                            interCtx.uiCanvas.drawFontText(title, 29f, 9.5f, 0xFFF8FAFC.toInt(), scale = 0.88f, shadow = noBg, family = UiFontFamily.SEMIBOLD)
                        } else {
                            ctx.drawText(title, 29, 10, 0xFFF8FAFC.toInt(), shadow = noBg)
                        }
                        if (!noBg) {
                            ctx.fillRect(10, 25, baseWidth - 20, 1, 0x1EFFFFFF)
                        }
                    } else {
                        ctx.drawText(title, 12, 10, 0xFFF8FAFC.toInt(), shadow = noBg)
                    }
                    var y = 32
                    for (line in lines) {
                        if (!line.contains('§')) {
                            val colonSplit = if (line.any { it.isDigit() } && line.contains(":")) line.split(":", limit = 2) else null
                            val spaceSplit = if (colonSplit == null) DOUBLE_SPACE_NUM_REGEX.matchEntire(line) else null
                            if (colonSplit != null) {
                                val cleanKey = colonSplit[0].trim()
                                val valStr = colonSplit[1].trim()
                                val valColor = if (valStr == "100%" || valStr.matches(FULL_RATIO_REGEX)) 0xFF4ADE80.toInt() else 0xFFF8FAFC.toInt()
                                if (interCtx != null) {
                                    interCtx.uiCanvas.drawFontText(cleanKey, 10f, y.toFloat(), 0xFF94A3B8.toInt(), scale = 0.80f, shadow = noBg, family = UiFontFamily.MEDIUM)
                                    val vw = interCtx.measureMonoText(valStr, 0.78f)
                                    interCtx.uiCanvas.drawFontText(valStr, (baseWidth - 10 - vw).coerceAtLeast(70).toFloat(), y.toFloat(), valColor, scale = 0.78f, shadow = noBg, family = UiFontFamily.MONO)
                                } else {
                                    ctx.drawText(cleanKey, 10, y, 0xFF94A3B8.toInt(), shadow = noBg)
                                    ctx.drawText(valStr, (baseWidth - 10 - ctx.textWidth(valStr)).coerceAtLeast(70), y, valColor, shadow = noBg)
                                }
                            } else if (spaceSplit != null) {
                                val leftStr = spaceSplit.groupValues[1].trim()
                                val rightStr = spaceSplit.groupValues[2].trim()
                                if (interCtx != null) {
                                    interCtx.uiCanvas.drawFontText(leftStr, 10f, y.toFloat(), 0xFFE2E8F0.toInt(), scale = 0.80f, shadow = noBg, family = UiFontFamily.MEDIUM)
                                    val vw = interCtx.measureMonoText(rightStr, 0.78f)
                                    interCtx.uiCanvas.drawFontText(rightStr, (baseWidth - 10 - vw).coerceAtLeast(70).toFloat(), y.toFloat(), 0xFFF8FAFC.toInt(), scale = 0.78f, shadow = noBg, family = UiFontFamily.MONO)
                                } else {
                                    ctx.drawText(leftStr, 10, y, 0xFFE2E8F0.toInt(), shadow = noBg)
                                    ctx.drawText(rightStr, (baseWidth - 10 - ctx.textWidth(rightStr)).coerceAtLeast(70), y, 0xFFF8FAFC.toInt(), shadow = noBg)
                                }
                            } else {
                                if (interCtx != null) {
                                    interCtx.uiCanvas.drawFontText(line, 10f, y.toFloat(), 0xFFCBD5E1.toInt(), scale = 0.80f, shadow = noBg, family = UiFontFamily.MEDIUM)
                                } else {
                                    ctx.drawText(line, 10, y, 0xFFCBD5E1.toInt(), shadow = noBg)
                                }
                            }
                        } else {
                            ctx.drawText(line, 10, y, 0xFFE2E8F0.toInt(), shadow = noBg)
                        }
                        y += 16
                    }
                }
            })
        }
    }

    companion object {
        private val SURFACE_STYLES = listOf("Glass", "Minimal", "No Background")
        private val HP_FRAC_REGEX = Regex("""([0-9,]+)/([0-9,]+)❤""")
        private val DEF_REGEX = Regex("""([0-9,]+)❈\s*Defense""")
        private val MANA_FRAC_REGEX = Regex("""([0-9,]+)/([0-9,]+)✎\s*Mana""")
        private val DOUBLE_SPACE_NUM_REGEX = Regex("""^(.*\S)\s{2,}([0-9,./:%+-]+)$""")
        private val FULL_RATIO_REGEX = Regex("""^(\d+)/\1$""")
        private val PREVIEW_SCOREBOARD_LINES = listOf(
            "The Catacombs (M7)",
            "Cleared: 100%",
            "Time: 04:12",
            "Secrets: 42/42",
            "[M] Player  14,200",
        )
    }
}
