package dev.skyblock.platform.fabric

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
 * Built-in Strata Core module providing baseline Economy & HUD features using the exact same SDK APIs
 * as external sandboxed modules.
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
            description = "Compact Strata HP, Defense, and Mana HUD bar.",
            category = FeatureCategory.ECONOMY_HUD,
            hudAnchors = listOf("hud.stats_bar.main"),
        )

        override fun onEnable(context: FeatureContext) {
            context.registerHudWidget(object : HudWidget {
                override val anchorKey = "hud.stats_bar.main"
                override val displayName = "Stats Bar"
                override val defaultX = 186.0
                override val defaultY = 10.0
                override val baseWidth = 216
                override val baseHeight = 20
                override val sharedCanonical = true

                override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {
                    val snap = context.skyblockData.snapshot()
                    val bar = snap.player.actionBarText
                    val hpStr = if (!previewMode && bar.isNotBlank()) {
                        HP_REGEX.find(bar)?.groupValues?.getOrNull(1)?.let { "$it HP" }
                            ?: "${snap.player.health.toInt()}/${snap.player.maxHealth.toInt()} HP"
                    } else if (!previewMode && snap.player.maxHealth > 0f && !snap.location.inSkyBlock) {
                        "${snap.player.health.toInt()}/${snap.player.maxHealth.toInt()} HP"
                    } else {
                        "14,200 HP"
                    }
                    val midStr = if (!previewMode && bar.isNotBlank()) {
                        DEF_REGEX.find(bar)?.groupValues?.getOrNull(1)?.let { "$it DEF" }
                            ?: "${snap.player.fps.coerceAtLeast(0)} FPS"
                    } else if (!previewMode && !snap.location.inSkyBlock) {
                        "${snap.player.fps.coerceAtLeast(0)} FPS"
                    } else {
                        "2,410 DEF"
                    }
                    val rightStr = if (!previewMode && bar.isNotBlank()) {
                        MANA_REGEX.find(bar)?.groupValues?.getOrNull(1)?.let { "$it MANA" }
                            ?: String.format("%.1f TPS", snap.player.serverTps)
                    } else if (!previewMode && !snap.location.inSkyBlock) {
                        String.format("%.1f TPS", snap.player.serverTps)
                    } else {
                        "6,840 MANA"
                    }

                    ctx.fillRoundedRect(0, 0, baseWidth, baseHeight, 4, ctx.theme.hudSurfaceTint)
                    ctx.drawOutlineRect(0, 0, baseWidth, baseHeight, ctx.theme.panelBorder, 1)
                    // Subtle colored bottom accent segments per stat with horizontally centered values
                    ctx.fillRect(4, baseHeight - 2, 64, 2, 0xFFF85149.toInt())
                    ctx.fillRect(76, baseHeight - 2, 64, 2, 0xFF3FB950.toInt())
                    ctx.fillRect(148, baseHeight - 2, 64, 2, ctx.theme.hudAccentOrNeutral)

                    val hpX = 4 + ((64 - ctx.textWidth(hpStr)) / 2).coerceAtLeast(0)
                    val midX = 76 + ((64 - ctx.textWidth(midStr)) / 2).coerceAtLeast(0)
                    val rightX = 148 + ((64 - ctx.textWidth(rightStr)) / 2).coerceAtLeast(0)
                    ctx.drawText(hpStr, hpX, 5, 0xFFF85149.toInt())
                    ctx.drawText(midStr, midX, 5, 0xFF3FB950.toInt())
                    ctx.drawText(rightStr, rightX, 5, ctx.theme.hudAccentOrNeutral)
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
            description = "Replaces the vanilla sidebar with a themed, repositionable Strata HUD widget.",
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
                override val defaultX = 1072.0
                override val defaultY = 218.0
                override val baseWidth = 190
                override val baseHeight = 152
                override val sharedCanonical = true

                override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {
                    val sb = context.skyblockData.snapshot().scoreboard
                    val title = sb.title.ifBlank { "SKYBLOCK" }
                    val lines = sb.lines.ifEmpty {
                        listOf(
                            "The Catacombs (M7)",
                            "Cleared: 100%",
                            "Time: 04:12",
                            "[M] Player  14,200",
                        )
                    }
                    ctx.fillRoundedRect(0, 0, baseWidth, baseHeight, 4, ctx.theme.hudSurfaceTint)
                    ctx.drawOutlineRect(0, 0, baseWidth, baseHeight, ctx.theme.panelBorder, 1)
                    ctx.drawText(title, 58, 10, 0xFFD29922.toInt())
                    var y = 30
                    for (line in lines.take(7)) {
                        ctx.drawText(line, 10, y, 0xFFDCE1EA.toInt())
                        y += 16
                    }
                }
            })
        }
    }

    companion object {
        private val HP_REGEX = Regex("""([0-9,]+)/[0-9,]+❤""")
        private val DEF_REGEX = Regex("""([0-9,]+)❈\s*Defense""")
        private val MANA_REGEX = Regex("""([0-9,]+)/[0-9,]+✎\s*Mana""")
    }
}
