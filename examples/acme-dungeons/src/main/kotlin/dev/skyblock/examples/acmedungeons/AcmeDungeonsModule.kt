package dev.skyblock.examples.acmedungeons

import dev.skyblock.examples.dungeoncore.DungeonCoreScanner
import dev.skyblock.examples.dungeoncore.DungeonRunState
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.ToggleField

class AcmeDungeonsModule : SkyblockModule {
    override val id: String = "acme-dungeons"
    override val name: String = "Acme Dungeons"
    override val version: String = "1.2.0"

    override fun features(): List<SkyblockFeature> = listOf(
        AcmeDungeonMapFeature(),
        StarredMobsFeature(),
        ScoreCalloutFeature(),
    )
}

class AcmeDungeonMapFeature : SkyblockFeature {
    override val descriptor = FeatureDescriptor(
        id = "dungeon.map",
        canonical = true,
        name = "Dungeon Map",
        description = "Smooth room map with secret and player markers.",
        category = FeatureCategory.DUNGEONS,
        hudAnchors = listOf("dungeon.map.main"),
        defaultKeybind = "M",
    )

    override fun configSchema(): ConfigSchema = ConfigSchema(
        listOf(
            ToggleField("player_heads", "Player Heads", true),
            ToggleField("darken_uncleared", "Darken Uncleared", true),
            ToggleField("rotate_with_player", "Rotate With Player", false),
            DropdownField("labels", "Labels", listOf("Secrets + Check", "Room Names", "Minimal"), "Secrets + Check"),
            SliderField("scale", "Scale", 1.15, 0.5, 2.0, 0.05, "x"),
            ColorField("cleared_tint", "Cleared Tint", 0xFF3FB950.toInt()),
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
                val runState: DungeonRunState = if (previewMode) {
                    DungeonCoreScanner.defaultPreviewState()
                } else {
                    DungeonCoreScanner.parseFromSnapshot(context.skyblockData.snapshot())
                }

                val clearedTint = context.config.getColor("cleared_tint", 0xFF3FB950.toInt())
                val darkenUncleared = context.config.getBoolean("darken_uncleared", true)
                val showHeads = context.config.getBoolean("player_heads", true)

                ctx.fillRoundedRect(0, 0, baseWidth, baseHeight, 5, ctx.theme.hudSurfaceTint)
                ctx.drawOutlineRect(0, 0, baseWidth, baseHeight, ctx.theme.panelBorder, 1)

                val ox = 14
                val oy = 14
                for (room in runState.rooms) {
                    val rx = ox + room.gridX * 26
                    val ry = oy + room.gridY * 26
                    val rw = room.widthCells * 23 + (room.widthCells - 1) * 3
                    val color = when {
                        !room.cleared && darkenUncleared -> 0xFF282D35.toInt()
                        room.cleared && room.type.name == "ENTRANCE" -> clearedTint
                        else -> room.type.colorArgb
                    }
                    ctx.fillRoundedRect(rx, ry, rw, 23, 2, color)
                }

                if (showHeads) {
                    ctx.fillRoundedRect(ox + 62, oy + 8, 7, 7, 3, 0xFFFFFFFF.toInt())
                    ctx.fillRoundedRect(ox + 34, oy + 34, 7, 7, 3, ctx.theme.hudAccentOrNeutral)
                }

                ctx.drawText("${runState.score} ${runState.rank} · ${runState.secretsFound}/${runState.secretsTotal}", 14, 134, 0xFFE6EDF3.toInt())
                ctx.drawText("${runState.elapsedTime} · ${runState.crypts} Crypts · Acme", 14, 150, 0xFF8B949E.toInt())
            }
        })
    }
}

class StarredMobsFeature : SkyblockFeature {
    override val descriptor = FeatureDescriptor(
        id = "dungeon.starred_mobs",
        canonical = true,
        name = "Starred Mobs",
        description = "Highlights starred dungeon mobs using host entity outline hooks.",
        category = FeatureCategory.DUNGEONS,
    )

    override fun configSchema(): ConfigSchema = ConfigSchema(
        listOf(
            ColorField("glow_color", "Glow Color", 0xFFF59E0B.toInt()),
        )
    )

    override fun onEnable(context: FeatureContext) {
        context.hooks.onEntityRender { entity ->
            val name = entity.customName ?: return@onEntityRender null
            if (name.contains("✯") || name.contains("Shadow Assassin")) {
                EntityRenderOverride(
                    outlineGlowColor = context.config.getColor("glow_color", 0xFFF59E0B.toInt()),
                )
            } else {
                null
            }
        }
    }
}

class ScoreCalloutFeature : SkyblockFeature {
    private var announced = false

    override val descriptor = FeatureDescriptor(
        id = "acme-dungeons.score_callout",
        canonical = false,
        name = "300 Score Callout",
        description = "Posts a party chat message when dungeon score hits 300.",
        category = FeatureCategory.DUNGEONS,
        requiredPermissions = setOf("chat.send.party"),
    )

    override fun configSchema(): ConfigSchema = ConfigSchema(
        listOf(
            ToggleField("send_party_chat", "Send Party Message", true),
            ToggleField("simulate_crash_trigger", "Demo Crash On [CRASH_TEST]", true),
        )
    )

    override fun onEnable(context: FeatureContext) {
        announced = false
        context.hooks.onIncomingChat { msg ->
            if (context.config.getBoolean("simulate_crash_trigger", true) && msg.plainText.contains("[CRASH_TEST]")) {
                throw NullPointerException("Cannot invoke DungeonRoom.getSecrets() because room is null")
            }
            ChatInterceptResult.Pass
        }
        context.onTick { _ ->
            if (!announced) {
                val state = DungeonCoreScanner.parseFromSnapshot(context.skyblockData.snapshot())
                if (state.score >= 300 && context.config.getBoolean("send_party_chat", true)) {
                    announced = true
                    context.chat.sendPartyMessage("300 Score Reached (${state.rank})!")
                }
            }
        }
    }
}
