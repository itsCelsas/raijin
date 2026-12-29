package dev.skyblock.platform.fabric

import com.mojang.blaze3d.platform.InputConstants
import dev.raijin.api.RaijinApi
import dev.raijin.api.RaijinEntrypoint
import dev.skyblock.platform.fabric.hub.AdapterReport
import dev.skyblock.platform.fabric.hub.AdapterStatus
import dev.skyblock.platform.fabric.hub.ModAdapterRegistry
import dev.skyblock.platform.fabric.hub.NoammAddonsModAdapter
import dev.skyblock.platform.fabric.hub.OdinModAdapter
import dev.skyblock.platform.fabric.hub.RaijinBuiltinMod
import dev.skyblock.platform.fabric.hub.RaijinHubConfigStore
import dev.skyblock.platform.fabric.ui.ClickGuiController
import dev.skyblock.platform.fabric.ui.ClickGuiScreen
import dev.skyblock.platform.fabric.ui.GuiGraphicsUiCanvas
import dev.skyblock.platform.fabric.ui.UiSurfaceTextureAtlas
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.fabric.api.resource.v1.ResourceLoader
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.minecraft.sounds.SoundEvent
import org.slf4j.LoggerFactory

/**
 * Main Fabric 26.3 client entrypoint for Raijin — Unified ClickGUI Hub.
 *
 * Safely discovers optional third-party mods (Odin, NoammAddons) after all client
 * entrypoints have run, loads custom `"raijin"` Fabric entrypoints for future mods,
 * and opens Raijin's unified dropdown ClickGUI via `Right Shift` or `/raijin`.
 */
object SkyblockPlatformMod : ClientModInitializer {

    const val MOD_ID = "raijin"
    private val logger = LoggerFactory.getLogger(MOD_ID)

    lateinit var configStore: RaijinHubConfigStore
        private set
    lateinit var clickGuiController: ClickGuiController
        private set
    lateinit var adapterRegistry: ModAdapterRegistry
        private set

    private lateinit var openGuiKey: KeyMapping

    @Volatile
    private var adaptersLoaded = false

    override fun onInitializeClient() {
        val configFile = FabricLoader.getInstance().configDir.resolve(MOD_ID).resolve("hub-config.json")
        configStore = RaijinHubConfigStore(configFile)

        adapterRegistry = ModAdapterRegistry(
            isModLoaded = { modId -> FabricLoader.getInstance().isModLoaded(modId) },
            openScreen = { screenObj ->
                if (screenObj is Screen) {
                    openScreen(screenObj)
                }
            },
            playSound = { soundId -> playSound(soundId, 0.8f, 1.0f) },
        )

        clickGuiController = ClickGuiController(
            configStore = configStore,
            api = RaijinApi,
            adapterReportsProvider = { adapterRegistry.reports() },
        )

        RaijinApi.installHostHooks(
            onOpenClickGui = { openClickGui() },
            themeTintProvider = configStore,
        )

        // Register built-in Raijin Hub settings mod via public DSL
        RaijinApi.registerMod(
            RaijinBuiltinMod.create(
                configStore = configStore,
                onResetLayout = { clickGuiController.resetPanelLayout() },
                onOpenTheme = {
                    clickGuiController.closeAllOverlays()
                    clickGuiController.themeModalOpen = true
                    openClickGui()
                },
                onOpenKeybinds = {
                    clickGuiController.closeAllOverlays()
                    clickGuiController.keybindsModalOpen = true
                    openClickGui()
                },
            )
        )

        // Discover external Fabric mods implementing the `"raijin"` custom entrypoint
        discoverPublicApiEntrypoints()

        // Defer optional third-party mod adapters until CLIENT_STARTED so Odin & NoammAddons
        // have finished initializing their ModuleManager / FeatureManager registries!
        ClientLifecycleEvents.CLIENT_STARTED.register {
            ensureAdaptersLoaded()
        }

        // Keybind to open Raijin ClickGUI (Right Shift by default)
        val keyCategory = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "platform"))
        openGuiKey = KeyMappingHelper.registerKeyMapping(
            KeyMapping("key.raijin.open_gui", InputConstants.KEY_RSHIFT, keyCategory)
        )

        ClientTickEvents.END_CLIENT_TICK.register {
            while (openGuiKey.consumeClick()) {
                openClickGui()
            }
        }

        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            RaijinBrand.registerClientCommands(
                dispatcher = dispatcher,
                literal = { name -> ClientCommands.literal(name) },
                argument = { name, type -> ClientCommands.argument(name, type) },
                actions = RaijinCommandActions(
                    openClickGui = { openClickGui() },
                    openModFilter = { modId ->
                        ensureAdaptersLoaded()
                        val matched = if (modId.equals("all", ignoreCase = true)) {
                            RaijinHubConfigStore.MOD_FILTER_ALL
                        } else {
                            RaijinApi.mods().firstOrNull {
                                it.id.equals(modId, ignoreCase = true) || it.name.equals(modId, ignoreCase = true)
                            }?.id
                        }
                        if (matched != null) {
                            clickGuiController.selectModFilter(matched)
                            openClickGui()
                        } else {
                            displayLocalChat("${RaijinBrand.CHAT_PREFIX} Mod '$modId' is not registered. Available: ${RaijinApi.mods().joinToString(", ") { it.id }}")
                        }
                    },
                    openKeybinds = {
                        clickGuiController.closeAllOverlays()
                        clickGuiController.keybindsModalOpen = true
                        openClickGui()
                    },
                    openTheme = {
                        clickGuiController.closeAllOverlays()
                        clickGuiController.themeModalOpen = true
                        openClickGui()
                    },
                    resetLayout = {
                        clickGuiController.resetPanelLayout()
                        displayLocalChat("${RaijinBrand.CHAT_PREFIX} Reset panel positions.")
                    },
                    saveAll = {
                        clickGuiController.saveAll()
                        displayLocalChat("${RaijinBrand.CHAT_PREFIX} Saved Raijin and all registered mod configs.")
                    },
                    showStatus = {
                        ensureAdaptersLoaded()
                        val mods = RaijinApi.mods()
                        val totalFeats = mods.sumOf { it.allFeatures().size }
                        val summary = mods.joinToString(", ") { "${it.name} (${it.allFeatures().size})" }
                        displayLocalChat("${RaijinBrand.CHAT_PREFIX} ${mods.size} mods, $totalFeats features: $summary")
                    },
                    showHelp = {
                        displayLocalChat("${RaijinBrand.CHAT_PREFIX} /rj (or /raijin, /rai) [gui|mod <id>|binds|settings|reset|save|status]")
                    },
                    modSuggestions = {
                        listOf("all") + RaijinApi.mods().map { it.id }
                    },
                ),
            )
        }

        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
            Identifier.fromNamespaceAndPath(MOD_ID, "ui_atlas_reload"),
            ResourceManagerReloadListener {
                UiSurfaceTextureAtlas.release()
                GuiGraphicsUiCanvas.clearTextCaches()
            },
        )

        ClientLifecycleEvents.CLIENT_STOPPING.register {
            UiSurfaceTextureAtlas.release()
            RaijinApi.saveAll()
            configStore.shutdown()
        }
    }

    private fun discoverPublicApiEntrypoints() {
        try {
            val entrypoints = FabricLoader.getInstance().getEntrypoints("raijin", RaijinEntrypoint::class.java)
            for (ep in entrypoints) {
                try {
                    ep.register(RaijinApi)
                } catch (t: Throwable) {
                    logger.warn("Raijin entrypoint {} failed to register: {}", ep.javaClass.name, t.message)
                }
            }
        } catch (t: Throwable) {
            logger.warn("Failed to scan 'raijin' entrypoints: {}", t.message)
        }
    }

    fun ensureAdaptersLoaded(): List<AdapterReport> {
        if (adaptersLoaded) return adapterRegistry.reports()
        adaptersLoaded = true
        val reports = adapterRegistry.loadAdapters(
            adapters = listOf(
                OdinModAdapter(),
                NoammAddonsModAdapter(),
            ),
            api = RaijinApi,
        )
        for (rep in reports) {
            when (rep.status) {
                AdapterStatus.LOADED -> logger.info(
                    "Raijin integrated {} ({} features, {} settings)",
                    rep.displayName, rep.featureCount, rep.settingCount,
                )
                AdapterStatus.PARTIAL -> logger.warn(
                    "Raijin partially integrated {} ({} features; warnings: {})",
                    rep.displayName, rep.featureCount, rep.warnings.joinToString("; "),
                )
                AdapterStatus.FAILED -> logger.warn(
                    "Raijin adapter for {} failed safely: {}",
                    rep.displayName, rep.error,
                )
                AdapterStatus.NOT_INSTALLED -> logger.debug("Raijin skipped optional mod {} (not installed)", rep.displayName)
            }
        }
        return reports
    }

    fun openClickGui() {
        ensureAdaptersLoaded()
        openScreen(ClickGuiScreen(controller = clickGuiController))
    }

    fun dispatchEventKeybindPress(encodedCode: Int) {
        RaijinApi.dispatchInputKeybind(encodedCode)
    }

    fun openScreen(screen: Screen?) {
        val mc = Minecraft.getInstance()
        mc.execute { mc.gui.setScreen(screen) }
    }

    fun displayLocalChat(text: String) {
        val mc = Minecraft.getInstance()
        mc.execute { mc.player?.sendSystemMessage(Component.literal(text)) }
    }

    fun playSound(soundId: String, volume: Float, pitch: Float) {
        val mc = Minecraft.getInstance()
        val id = Identifier.tryParse(soundId) ?: return
        val soundEvent = BuiltInRegistries.SOUND_EVENT.getOptional(id).orElseGet {
            SoundEvent.createVariableRangeEvent(id)
        }
        mc.execute {
            mc.soundManager.play(SimpleSoundInstance.forUI(soundEvent, pitch, volume))
        }
    }

    fun readClipboard(): String? = try {
        Minecraft.getInstance().keyboardHandler.clipboard
    } catch (_: Throwable) {
        null
    }

    fun writeClipboard(text: String) {
        try {
            Minecraft.getInstance().keyboardHandler.clipboard = text
        } catch (_: Throwable) {
        }
    }
}
