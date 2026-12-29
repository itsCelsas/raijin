package dev.skyblock.platform.fabric

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder

/**
 * Actions dispatched by `/raijin` and its `/rj` alias.
 */
data class RaijinCommandActions(
    val openClickGui: () -> Unit,
    val openModFilter: (String) -> Unit = { openClickGui() },
    val openKeybinds: () -> Unit = { openClickGui() },
    val openTheme: () -> Unit = { openClickGui() },
    val resetLayout: () -> Unit = {},
    val saveAll: () -> Unit = {},
    val showStatus: () -> Unit = {},
    val showHelp: () -> Unit = {},
    val modSuggestions: () -> List<String> = { emptyList() },
)

/**
 * Centralized Raijin branding constants and client command registration.
 */
object RaijinBrand {
    const val DISPLAY_NAME: String = "Raijin"
    const val TAGLINE: String = "Unified ClickGUI Hub for Fabric 26.3"
    const val CHAT_PREFIX: String = "[Raijin]"
    const val CLICKGUI_TITLE: String = "Raijin ClickGUI"
    const val PRIMARY_COMMAND: String = "raijin"
    const val SHORT_ALIAS: String = "rj"
    const val ALT_ALIAS: String = "rai"
    val CLIENT_COMMAND_ROOTS: List<String> = listOf(PRIMARY_COMMAND, SHORT_ALIAS, ALT_ALIAS)

    fun <S> registerClientCommands(
        dispatcher: CommandDispatcher<S>,
        literal: (String) -> LiteralArgumentBuilder<S>,
        actions: RaijinCommandActions,
        argument: ((String, ArgumentType<String>) -> RequiredArgumentBuilder<S, String>)? = null,
    ) {
        for (root in CLIENT_COMMAND_ROOTS) {
            val rootBuilder = literal(root)
                .executes { actions.openClickGui(); 1 }
                .then(literal("gui").executes { actions.openClickGui(); 1 })
                .then(literal("keybinds").executes { actions.openKeybinds(); 1 })
                .then(literal("binds").executes { actions.openKeybinds(); 1 })
                .then(literal("theme").executes { actions.openTheme(); 1 })
                .then(literal("settings").executes { actions.openTheme(); 1 })
                .then(literal("reset").executes { actions.resetLayout(); 1 })
                .then(literal("save").executes { actions.saveAll(); 1 })
                .then(literal("status").executes { actions.showStatus(); 1 })
                .then(literal("help").executes { actions.showHelp(); 1 })

            if (argument != null) {
                rootBuilder.then(
                    literal("mod").then(
                        argument("modId", StringArgumentType.word())
                            .suggests { _, builder ->
                                for (id in actions.modSuggestions()) builder.suggest(id)
                                builder.buildFuture()
                            }
                            .executes { ctx ->
                                actions.openModFilter(StringArgumentType.getString(ctx, "modId"))
                                1
                            }
                    )
                )
            }
            dispatcher.register(rootBuilder)
        }
    }
}
