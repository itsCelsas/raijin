package dev.skyblock.platform.fabric

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder

/**
 * Actions dispatched by the `/strata` primary client command and its `/sbplatform` alias.
 */
data class StrataCommandActions(
    val openClickGui: () -> Unit,
    val openHudEditor: () -> Unit,
    val openModules: () -> Unit,
    val toggleDevOverlay: () -> Unit,
    val reloadActiveDevModule: () -> Unit,
)

/**
 * Centralized Strata user-facing branding constants, chat prefix formatting,
 * and client command registration helper.
 */
object StrataBrand {
    const val DISPLAY_NAME: String = "Strata"
    const val TAGLINE: String = "One host. Sandboxed SkyBlock modules."
    const val CHAT_PREFIX: String = "[Strata]"
    const val CLICKGUI_TITLE: String = "Strata ClickGUI"
    const val HUD_EDITOR_TITLE: String = "Strata HUD Editor"
    const val CORE_MODULE_NAME: String = "Strata Core"
    const val PRIMARY_COMMAND: String = "strata"
    const val LEGACY_COMMAND_ALIAS: String = "sbplatform"
    val CLIENT_COMMAND_ROOTS: List<String> = listOf(PRIMARY_COMMAND, LEGACY_COMMAND_ALIAS)

    /**
     * Normalizes runtime host chat messages prefixed with `[Platform]` to `[Strata]`
     * without altering module-specific chat prefixes.
     */
    fun formatChatMessage(message: String): String =
        if (message.startsWith("[Platform]")) {
            CHAT_PREFIX + message.removePrefix("[Platform]")
        } else {
            message
        }

    /**
     * Registers `/strata` and the `/sbplatform` compatibility alias on any Brigadier dispatcher.
     */
    fun <S> registerClientCommands(
        dispatcher: CommandDispatcher<S>,
        literal: (String) -> LiteralArgumentBuilder<S>,
        actions: StrataCommandActions,
    ) {
        for (root in CLIENT_COMMAND_ROOTS) {
            dispatcher.register(
                literal(root)
                    .executes { actions.openClickGui(); 1 }
                    .then(literal("gui").executes { actions.openClickGui(); 1 })
                    .then(literal("hud").executes { actions.openHudEditor(); 1 })
                    .then(literal("modules").executes { actions.openModules(); 1 })
                    .then(literal("dev").executes { actions.toggleDevOverlay(); 1 })
                    .then(literal("reload").executes { actions.reloadActiveDevModule(); 1 })
            )
        }
    }
}
