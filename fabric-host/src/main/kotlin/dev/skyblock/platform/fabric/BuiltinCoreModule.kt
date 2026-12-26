package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.FabricHudRenderContext2D
import dev.skyblock.platform.fabric.ui.UiDrawPrimitives
import dev.skyblock.platform.fabric.ui.UiIcon
import dev.skyblock.platform.sdk.ConfigSchema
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
 * Built-in Strata Core module providing flagship 2040 glass Economy & HUD widgets using
 * Strata's native-DPI Inter + Geist Mono typography and analytical SDF surfaces.
 */
class BuiltinCoreModule : SkyblockModule {
    override val id: String = "platform-core"
    override val name: String = StrataBrand.CORE_MODULE_NAME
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
            description = "Glass Strata HP, Defense, and Mana HUD bar with live segmented meters.",
            category = FeatureCategory.ECONOMY_HUD,
            hudAnchors = listOf("hud.stats_bar.main"),
        )

        override fun configSchema(): ConfigSchema = ConfigSchema(
            listOf(
                ToggleField("show_hp", "Show Health (HP)", true),
                ToggleField("show_mid", "Show Defense / FPS", true),
                ToggleField("show_right", "Show Mana / TPS", true),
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
                    val snap = context.skyblockData.snapshot()
                    val bar = snap.player.actionBarText

                    val segments = ArrayList<Triple<String, Int, Float>>(3)
                    if (showHp) {
                        val hpVal: String
                        val hpFrac: Float
                        if (!previewMode && bar.isNotBlank()) {
                            val m = HP_FRAC_REGEX.find(bar)
                            if (m != null) {
                                hpVal = "${m.groupValues[1]} HP"
                                val cur = m.groupValues[1].replace(",", "").toFloatOrNull() ?: 1f
                                val maxV = m.groupValues[2].replace(",", "").toFloatOrNull()?.coerceAtLeast(1f) ?: 1f
                                hpFrac = (cur / maxV).coerceIn(0.08f, 1f)
                            } else {
                                hpVal = "${snap.player.health.toInt()}/${snap.player.maxHealth.toInt()} HP"
                                hpFrac = (snap.player.health / snap.player.maxHealth.coerceAtLeast(1f)).coerceIn(0.08f, 1f)
                            }
                        } else if (!previewMode && snap.player.maxHealth > 0f && !snap.location.inSkyBlock) {
                            hpVal = "${snap.player.health.toInt()}/${snap.player.maxHealth.toInt()} HP"
                            hpFrac = (snap.player.health / snap.player.maxHealth.coerceAtLeast(1f)).coerceIn(0.08f, 1f)
                        } else {
                            hpVal = "14,200 HP"
                            hpFrac = 0.86f
                        }
                        segments.add(Triple(hpVal, 0xFFFF6B6B.toInt(), hpFrac))
                    }

                    if (showMid) {
                        val midVal: String
                        val midFrac: Float
                        var midColor = 0xFF4ADE80.toInt()
                        if (!previewMode && bar.isNotBlank()) {
                            val def = DEF_REGEX.find(bar)?.groupValues?.getOrNull(1)
                            if (def != null) {
                                midVal = "$def DEF"
                                midFrac = 0.72f
                            } else {
                                val fps = snap.player.fps.coerceAtLeast(0)
                                midVal = "$fps FPS"
                                midFrac = (fps / 60f).coerceIn(0.12f, 1f)
                                midColor = when {
                                    fps >= 50 -> 0xFF4ADE80.toInt()
                                    fps >= 30 -> 0xFFFACC15.toInt()
                                    else -> 0xFFF87171.toInt()
                                }
                            }
                        } else if (!previewMode && !snap.location.inSkyBlock) {
                            val fps = snap.player.fps.coerceAtLeast(0)
                            midVal = "$fps FPS"
                            midFrac = (fps / 60f).coerceIn(0.12f, 1f)
                            midColor = when {
                                fps >= 50 -> 0xFF4ADE80.toInt()
                                fps >= 30 -> 0xFFFACC15.toInt()
                                else -> 0xFFF87171.toInt()
                            }
                        } else {
                            midVal = "2,410 DEF"
                            midFrac = 0.74f
                        }
                        segments.add(Triple(midVal, midColor, midFrac))
                    }

                    if (showRight) {
                        val rightVal: String
                        val rightFrac: Float
                        if (!previewMode && bar.isNotBlank()) {
                            val m = MANA_FRAC_REGEX.find(bar)
                            if (m != null) {
                                rightVal = "${m.groupValues[1]} MANA"
                                val cur = m.groupValues[1].replace(",", "").toFloatOrNull() ?: 1f
                                val maxV = m.groupValues[2].replace(",", "").toFloatOrNull()?.coerceAtLeast(1f) ?: 1f
                                rightFrac = (cur / maxV).coerceIn(0.08f, 1f)
                            } else {
                                rightVal = String.format("%.1f TPS", snap.player.serverTps)
                                rightFrac = (snap.player.serverTps / 20.0).toFloat().coerceIn(0.1f, 1f)
                            }
                        } else if (!previewMode && !snap.location.inSkyBlock) {
                            rightVal = String.format("%.1f TPS", snap.player.serverTps)
                            rightFrac = (snap.player.serverTps / 20.0).toFloat().coerceIn(0.1f, 1f)
                        } else {
                            rightVal = "6,840 MANA"
                            rightFrac = 0.92f
                        }
                        segments.add(Triple(rightVal, ctx.theme.hudAccentOrNeutral, rightFrac))
                    }

                    if (segments.isEmpty()) {
                        if (!previewMode) return
                        segments.add(Triple("Stats Off", 0xFF94A3B8.toInt(), 0.25f))
                    }

                    val segW = 72
                    val segGap = 4
                    val startX = 6
                    val w = 12 + segments.size * segW + (segments.size - 1) * segGap

                    val bg = 0xD8111622.toInt()
                    val border = 0x55475569
                    val fabricCtx = ctx as? FabricHudRenderContext2D
                    if (fabricCtx != null) {
                        fabricCtx.drawGlassHudCard(0, 0, w, baseHeight, 7, bg, border)
                    } else {
                        ctx.fillRoundedRect(0, 0, w, baseHeight, 7, bg)
                    }

                    for ((idx, seg) in segments.withIndex()) {
                        val (label, col, frac) = seg
                        val sx = startX + idx * (segW + segGap)
                        if (idx > 0) {
                            ctx.fillRect(sx - 2, 6, 1, baseHeight - 12, 0x26FFFFFF)
                        }
                        if (fabricCtx != null) {
                            val tw = fabricCtx.measureMonoText(label, 0.80f)
                            val tx = sx + ((segW - tw) / 2).coerceAtLeast(0)
                            fabricCtx.drawMonoText(label, tx, 6, col, 0.80f)
                        } else {
                            val tx = sx + ((segW - ctx.textWidth(label)) / 2).coerceAtLeast(0)
                            ctx.drawText(label, tx, 6, col, shadow = false)
                        }
                        val trackX = sx + 4
                        val trackY = baseHeight - 7
                        val trackW = segW - 8
                        ctx.fillRoundedRect(trackX, trackY, trackW, 3, 2, 0x28FFFFFF)
                        val fillW = (trackW * frac).toInt().coerceIn(4, trackW)
                        ctx.fillRoundedRect(trackX, trackY, fillW, 3, 2, col)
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
            description = "Replaces the vanilla sidebar with a glass, repositionable Strata HUD widget.",
            category = FeatureCategory.ECONOMY_HUD,
            hudAnchors = listOf("hud.scoreboard.main"),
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
                    val title = sb.title.ifBlank { "SKYBLOCK" }
                    val lines = if (sb.lines.isNotEmpty()) sb.lines.take(7) else PREVIEW_SCOREBOARD_LINES
                    val cardH = (32 + lines.size * 16 + 8).coerceAtLeast(56)
                    val bg = 0xEB0D121D.toInt()
                    val border = 0x66475569
                    val fabricCtx = ctx as? FabricHudRenderContext2D
                    if (fabricCtx != null) {
                        fabricCtx.drawGlassHudCard(0, 0, baseWidth, cardH, 8, bg, border)
                        UiDrawPrimitives.drawAccentBar(fabricCtx.uiCanvas, 8f, 9f, 2.5f, 11f, ctx.theme.hudAccentOrNeutral)
                        fabricCtx.drawHudIcon(UiIcon.CAT_HUD, 15f, 9f, 10f, ctx.theme.hudAccentOrNeutral)
                        fabricCtx.uiCanvas.drawFontText(title, 29f, 9.5f, 0xFFF8FAFC.toInt(), scale = 0.90f, shadow = false, family = dev.skyblock.platform.fabric.ui.UiFontFamily.SEMIBOLD)
                        ctx.fillRect(10, 25, baseWidth - 20, 1, 0x24FFFFFF)
                    } else {
                        ctx.fillRoundedRect(0, 0, baseWidth, cardH, 8, bg)
                        ctx.drawText(title, 12, 10, 0xFFF8FAFC.toInt(), shadow = false)
                    }
                    var y = 32
                    for (line in lines) {
                        if (fabricCtx != null && !line.contains('§')) {
                            val colonSplit = if (line.any { it.isDigit() } && line.contains(":")) line.split(":", limit = 2) else null
                            val spaceSplit = if (colonSplit == null) DOUBLE_SPACE_NUM_REGEX.matchEntire(line) else null
                            if (colonSplit != null) {
                                fabricCtx.uiCanvas.drawFontText(colonSplit[0] + ":", 10f, y.toFloat(), 0xFFA3B1C6.toInt(), scale = 0.82f, shadow = false, family = dev.skyblock.platform.fabric.ui.UiFontFamily.MEDIUM)
                                val valStr = colonSplit[1].trim()
                                val vw = fabricCtx.measureMonoText(valStr, 0.80f)
                                fabricCtx.drawMonoText(valStr, (baseWidth - 10 - vw).coerceAtLeast(70), y, 0xFFF1F5F9.toInt(), 0.80f)
                            } else if (spaceSplit != null) {
                                val leftStr = spaceSplit.groupValues[1].trim()
                                val rightStr = spaceSplit.groupValues[2].trim()
                                fabricCtx.uiCanvas.drawFontText(leftStr, 10f, y.toFloat(), 0xFFDCE1EA.toInt(), scale = 0.82f, shadow = false, family = dev.skyblock.platform.fabric.ui.UiFontFamily.MEDIUM)
                                val vw = fabricCtx.measureMonoText(rightStr, 0.80f)
                                fabricCtx.drawMonoText(rightStr, (baseWidth - 10 - vw).coerceAtLeast(70), y, 0xFFF1F5F9.toInt(), 0.80f)
                            } else {
                                fabricCtx.uiCanvas.drawFontText(line, 10f, y.toFloat(), 0xFFDCE1EA.toInt(), scale = 0.82f, shadow = false, family = dev.skyblock.platform.fabric.ui.UiFontFamily.MEDIUM)
                            }
                        } else {
                            ctx.drawText(line, 10, y, 0xFFDCE1EA.toInt(), shadow = false)
                        }
                        y += 16
                    }
                }
            })
        }
    }

    companion object {
        private val HP_FRAC_REGEX = Regex("""([0-9,]+)/([0-9,]+)❤""")
        private val DEF_REGEX = Regex("""([0-9,]+)❈\s*Defense""")
        private val MANA_FRAC_REGEX = Regex("""([0-9,]+)/([0-9,]+)✎\s*Mana""")
        private val DOUBLE_SPACE_NUM_REGEX = Regex("""^(.*\S)\s{2,}([0-9,./:%+-]+)$""")
        private val PREVIEW_SCOREBOARD_LINES = listOf(
            "The Catacombs (M7)",
            "Cleared: 100%",
            "Time: 04:12",
            "Secrets: 42/42",
            "[M] Player  14,200",
        )
    }
}
