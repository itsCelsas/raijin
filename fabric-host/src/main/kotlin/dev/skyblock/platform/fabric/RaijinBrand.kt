package dev.skyblock.platform.fabric

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder

/**
 * Actions dispatched by the `/raijin` primary client command and its `/sbplatform` alias.
 */
data class RaijinCommandActions(
    val openClickGui: () -> Unit,
    val openHudEditor: () -> Unit,
    val openModules: () -> Unit,
    val toggleDevOverlay: () -> Unit,
    val reloadActiveDevModule: () -> Unit,
    val showHelp: () -> Unit = {},
    val showStatus: () -> Unit = {},
    val saveConfig: () -> Unit = {},
    val switchProfile: (String) -> Unit = {},
    val listProfiles: () -> Unit = {},
    val createProfile: (String) -> Unit = { switchProfile(it) },
    val deleteProfile: (String) -> Unit = {},
    val showProfileUsage: (String) -> Unit = {},
    val openDevConsole: () -> Unit = {},
    val resetLayout: () -> Unit = {},
    val resetHud: () -> Unit = {},
    val reloadModuleById: (String) -> Unit = { reloadActiveDevModule() },
    val profileSuggestions: () -> List<String> = { emptyList() },
    val moduleIdSuggestions: () -> List<String> = { emptyList() },
)

/**
 * Centralized Raijin user-facing branding constants, chat prefix formatting,
 * and client command registration helper.
 */
object RaijinBrand {
    const val DISPLAY_NAME: String = "Raijin"
    const val TAGLINE: String = "Your home for everything SkyBlock."
    const val CHAT_PREFIX: String = "[Raijin]"
    const val CLICKGUI_TITLE: String = "Raijin ClickGUI"
    const val HUD_EDITOR_TITLE: String = "Raijin HUD Editor"
    const val CORE_MODULE_NAME: String = "Raijin Core"
    const val PRIMARY_COMMAND: String = "raijin"
    const val LEGACY_COMMAND_ALIAS: String = "sbplatform"
    val CLIENT_COMMAND_ROOTS: List<String> = listOf(PRIMARY_COMMAND, LEGACY_COMMAND_ALIAS)

    /**
     * Normalizes runtime host chat messages prefixed with `[Platform]` to `[Raijin]`
     * without altering module-specific chat prefixes.
     */
    fun formatChatMessage(message: String): String =
        if (message.startsWith("[Platform]")) {
            CHAT_PREFIX + message.removePrefix("[Platform]")
        } else {
            message
        }

    /**
     * Registers `/raijin` and the `/sbplatform` compatibility alias on any Brigadier dispatcher.
     */
    fun <S> registerClientCommands(
        dispatcher: CommandDispatcher<S>,
        literal: (String) -> LiteralArgumentBuilder<S>,
        actions: RaijinCommandActions,
        argument: ((String, ArgumentType<String>) -> RequiredArgumentBuilder<S, String>)? = null,
    ) {
        for (root in CLIENT_COMMAND_ROOTS) {
            val reloadNode = literal("reload")
                .executes { actions.reloadActiveDevModule(); 1 }
            if (argument != null) {
                reloadNode.then(
                    argument("moduleId", StringArgumentType.word())
                        .suggests { _, builder ->
                            for (id in actions.moduleIdSuggestions()) builder.suggest(id)
                            builder.buildFuture()
                        }
                        .executes { ctx ->
                            actions.reloadModuleById(StringArgumentType.getString(ctx, "moduleId"))
                            1
                        }
                )
            }

            val devNode = literal("dev")
                .executes { actions.toggleDevOverlay(); 1 }
                .then(literal("hud").executes { actions.toggleDevOverlay(); 1 })
                .then(literal("console").executes { actions.openDevConsole(); 1 })

            val resetNode = literal("reset")
                .executes { actions.resetLayout(); 1 }
                .then(literal("layout").executes { actions.resetLayout(); 1 })
                .then(literal("hud").executes { actions.resetHud(); 1 })

            val rootBuilder = literal(root)
                .executes { actions.openClickGui(); 1 }
                .then(literal("gui").executes { actions.openClickGui(); 1 })
                .then(literal("hud").executes { actions.openHudEditor(); 1 })
                .then(literal("modules").executes { actions.openModules(); 1 })
                .then(devNode)
                .then(resetNode)
                .then(literal("help").executes { actions.showHelp(); 1 })
                .then(literal("status").executes { actions.showStatus(); 1 })
                .then(literal("save").executes { actions.saveConfig(); 1 })
                .then(reloadNode)

            val profileNode = literal("profile")
                .executes { actions.listProfiles(); 1 }
                .then(literal("list").executes { actions.listProfiles(); 1 })
            if (argument != null) {
                profileNode
                    .then(
                        literal("use")
                            .executes { actions.showProfileUsage("Usage: /strata profile use <name>"); 1 }
                            .then(
                                argument("name", StringArgumentType.greedyString())
                                    .suggests { _, builder ->
                                        for (p in actions.profileSuggestions()) builder.suggest(p)
                                        builder.buildFuture()
                                    }
                                    .executes { ctx ->
                                        actions.switchProfile(StringArgumentType.getString(ctx, "name"))
                                        1
                                    }
                            )
                    )
                    .then(
                        literal("create")
                            .executes { actions.showProfileUsage("Usage: /strata profile create <name>"); 1 }
                            .then(
                                argument("name", StringArgumentType.greedyString())
                                    .executes { ctx ->
                                        actions.createProfile(StringArgumentType.getString(ctx, "name"))
                                        1
                                    }
                            )
                    )
                    .then(
                        literal("delete")
                            .executes { actions.showProfileUsage("Usage: /strata profile delete <name>"); 1 }
                            .then(
                                argument("name", StringArgumentType.greedyString())
                                    .suggests { _, builder ->
                                        for (p in actions.profileSuggestions()) builder.suggest(p)
                                        builder.buildFuture()
                                    }
                                    .executes { ctx ->
                                        actions.deleteProfile(StringArgumentType.getString(ctx, "name"))
                                        1
                                    }
                            )
                    )
            }
            rootBuilder.then(profileNode)

            dispatcher.register(rootBuilder)
        }
    }
}
