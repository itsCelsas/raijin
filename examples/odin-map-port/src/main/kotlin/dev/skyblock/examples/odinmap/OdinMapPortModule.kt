package dev.skyblock.examples.odinmap

import dev.skyblock.examples.dungeoncore.DungeonCoreScanner
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.ToggleField

class OdinMapPortModule : SkyblockModule {
    override val id: String = "odin-map-port"
    override val name: String = "OdinMap Port"
    override val version: String = "2.0.0"

    override fun features(): List<SkyblockFeature> = listOf(OdinMapFeature())
}

class OdinMapFeature : SkyblockFeature {
    override val descriptor = FeatureDescriptor(
        id = "dungeon.map",
        canonical = true,
        name = "Dungeon Map",
        description = "Minimalist high-contrast Catacombs room map using shared dungeon-core.",
        category = FeatureCategory.DUNGEONS,
        hudAnchors = listOf("dungeon.map.main"),
        defaultKeybind = "M",
    )

    override fun configSchema(): ConfigSchema = ConfigSchema(
        listOf(
            ToggleField("show_crypts", "Show Crypts", true),
            DropdownField("border_style", "Border Style", listOf("Accent", "Thin", "None"), "Accent"),
            SliderField("scale", "Scale", 1.15, 0.5, 2.0, 0.05, "x"),
        )
    )

    override fun onEnable(context: FeatureContext) {
        context.registerHudWidget(object : HudWidget {
            override val anchorKey = "dungeon.map.main"
            override val displayName = "Dungeon Map"
            override val defaultX = 18.0
            override val defaultY = 18.0
            override val baseWidth = 164
            override val baseHeight = 186
            override val sharedCanonical = true

            override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {
                val state = if (previewMode) {
                    DungeonCoreScanner.defaultPreviewState()
                } else {
                    DungeonCoreScanner.parseFromSnapshot(context.skyblockData.snapshot())
                }
                ctx.fillRoundedRect(0, 0, baseWidth, baseHeight, 5, ctx.theme.hudSurfaceTint)
                val borderStyle = context.config.getString("border_style", "Accent")
                if (borderStyle != "None") {
                    val borderColor = if (borderStyle == "Accent") ctx.theme.hudAccentOrNeutral else ctx.theme.panelBorder
                    ctx.drawOutlineRect(0, 0, baseWidth, baseHeight, borderColor, 1)
                }
                val ox = 16
                val oy = 14
                for (room in state.rooms) {
                    val rx = ox + room.gridX * 26
                    val ry = oy + room.gridY * 26
                    val rw = room.widthCells * 22 + (room.widthCells - 1) * 4
                    ctx.fillRect(rx, ry, rw, 22, room.type.colorArgb)
                }
                ctx.drawText("OdinMap · ${state.score} ${state.rank}", 14, 134, 0xFFE6EDF3.toInt())
                if (context.config.getBoolean("show_crypts", true)) {
                    ctx.drawText("Secrets ${state.secretsFound}/${state.secretsTotal} · ${state.crypts}c", 14, 150, 0xFF8B949E.toInt())
                }
            }
        })
    }
}
