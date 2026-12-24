package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.Fabric263VersionAdapter
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser
import dev.skyblock.platform.fabric.adapter.FabricWorldRenderContext3D
import dev.skyblock.platform.fabric.adapter.MinecraftVersionAdapter
import dev.skyblock.platform.fabric.ui.ClickGuiController
import dev.skyblock.platform.fabric.ui.ClickGuiScreen
import dev.skyblock.platform.fabric.ui.DevHudOverlay
import dev.skyblock.platform.fabric.ui.DevOverlayController
import dev.skyblock.platform.fabric.ui.HudEditorController
import dev.skyblock.platform.fabric.ui.HudEditorScreen
import dev.skyblock.platform.fabric.ui.ModulesOverlayController
import dev.skyblock.platform.fabric.ui.SecurityModalController
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.runtime.HotReloadServer
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.BlockChangeEvent
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerClickEvent
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.GuiKeyScrollEvent
import dev.skyblock.platform.sdk.OutgoingChatEvent
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SoundEvent
import dev.skyblock.platform.sdk.SoundInterceptResult
import dev.skyblock.platform.sdk.TabCompletionContext
import dev.skyblock.platform.sdk.TabCompletionResult
import dev.skyblock.platform.sdk.TitleEvent
import dev.skyblock.platform.sdk.VanillaHudElement
import dev.skyblock.platform.sdk.VanillaHudOverride
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.VisualEnvironmentOverride
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Entity
import com.mojang.blaze3d.platform.InputConstants
import java.nio.file.Files
import java.nio.file.Path

/**
 * Main Fabric client host mod entrypoint.
 * Owns production Mixins, the thin SkyBlock parser, sandboxed module runtime,
 * localhost hot reload server, and the unified ClickGUI / HUD Editor / Dev Overlay.
 */
object SkyblockPlatformMod : ClientModInitializer {

    const val MOD_ID = "skyblock-platform"

    val versionAdapter: MinecraftVersionAdapter = Fabric263VersionAdapter()
    val registry = ModuleRegistryIndex()
    val mixinBridge = HostMixinBridge { if (::runtime.isInitialized) runtime else null }

    lateinit var runtime: PlatformRuntime
        private set
    lateinit var clickGuiController: ClickGuiController
        private set
    lateinit var modulesController: ModulesOverlayController
        private set
    lateinit var hudEditorController: HudEditorController
        private set
    lateinit var securityModalController: SecurityModalController
        private set
    lateinit var devOverlayController: DevOverlayController
        private set

    private var hotReloadServer: HotReloadServer? = null
    private lateinit var devHudOverlay: DevHudOverlay
    private lateinit var openGuiKey: KeyMapping
    private lateinit var hotReloadKey: KeyMapping
    private var tickCounter: Long = 0L

    override fun onInitializeClient() {
        val dataRoot = FabricLoader.getInstance().configDir.resolve(MOD_ID)
        Files.createDirectories(dataRoot.resolve("modules"))

        runtime = PlatformRuntime(
            dataRoot = dataRoot,
            localChatSink = { versionAdapter.displayLocalChat(it) },
            outgoingChatSink = { versionAdapter.sendOutgoingChatOrCommand(it) },
            clipboardReader = { versionAdapter.readClipboard() },
            clipboardWriter = { versionAdapter.writeClipboard(it) },
            soundSink = { id, vol, pitch -> versionAdapter.playSound(id, vol, pitch) },
            titleSink = { title, sub, fi, st, fo -> versionAdapter.showTitle(title, sub, fi, st, fo) },
            actionBarSink = { versionAdapter.showActionBar(it) },
        )
        runtime.skyblockDataHub.liveBlockLookup = { pos ->
            FabricSkyblockStateParser.lookupLiveBlock(Minecraft.getInstance(), pos)
        }
        runtime.skyblockDataHub.liveRaycastLookup = { maxDist, fluids ->
            FabricSkyblockStateParser.raycastLiveBlock(Minecraft.getInstance(), maxDist, fluids)
        }

        clickGuiController = ClickGuiController(runtime, registry)
        modulesController = ModulesOverlayController(runtime, registry)
        hudEditorController = HudEditorController(runtime)
        securityModalController = SecurityModalController(versionAdapter.versionWindow.runningMinecraftVersion)
        devOverlayController = DevOverlayController(runtime) { hotReloadServer?.port }
        devHudOverlay = DevHudOverlay(devOverlayController)

        // Register built-in Core module and load any local sandboxed JARs
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("platform-core", "hud.stats_bar")
        loadDiscoveredModuleJars(dataRoot.resolve("modules"))

        // Start localhost hot-reload server
        hotReloadServer = HotReloadServer(runtime).also { it.start() }

        // Wire Hypixel Mod API event listeners
        FabricSkyblockStateParser.registerHypixelModApiHandlers()

        // Keybindings
        val keyCategory = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "platform"))
        openGuiKey = KeyMappingHelper.registerKeyMapping(
            KeyMapping("key.skyblock_platform.open_gui", InputConstants.KEY_RSHIFT, keyCategory)
        )
        hotReloadKey = KeyMappingHelper.registerKeyMapping(
            KeyMapping("key.skyblock_platform.hot_reload", InputConstants.KEY_R, keyCategory)
        )

        // Client Tick: update thin parser snapshot, dispatch ticks, check keybinds
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            tickCounter++
            if (mc.player != null) {
                runtime.skyblockDataHub.updateSnapshot(versionAdapter.extractSkyblockSnapshot())
            }
            runtime.tick(tickCounter)

            while (openGuiKey.consumeClick()) {
                openClickGui()
            }
            while (hotReloadKey.consumeClick()) {
                val ctrlDown = mc.hasControlDown()
                if (ctrlDown) {
                    devOverlayController.reloadActiveDevModule()
                }
            }
        }

        // Incoming chat rewrite/cancel intercept hooks
        ClientReceiveMessageEvents.ALLOW_GAME.register { message, overlay ->
            if (!runtime.hasIncomingChatListeners()) return@register true
            val plain = FabricSkyblockStateParser.stripFormatting(message.string)
            val result = runtime.dispatchIncomingChat(ChatMessage(message.string, plain, isActionBar = overlay))
            result !is ChatInterceptResult.Cancel
        }
        ClientReceiveMessageEvents.MODIFY_GAME.register { message, overlay ->
            if (!runtime.hooks.hasIncomingChatHooks()) return@register message
            val plain = FabricSkyblockStateParser.stripFormatting(message.string)
            val result = runtime.hooks.dispatchIncomingChat(ChatMessage(message.string, plain, isActionBar = overlay))
            if (result is ChatInterceptResult.Rewrite) Component.literal(result.replacementText) else message
        }

        // 2D HUD render bridge + live Dev Overlay
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "module_huds")) { graphics, deltaTracker ->
            val tokens = runtime.currentTokens()
            val hudCtx = versionAdapter.createHudContext(graphics, tokens)
            runtime.renderHudWidgets(hudCtx, previewMode = false)
            devOverlayController.visible = clickGuiController.devOverlayVisible
            if (devOverlayController.visible) {
                devHudOverlay.render(graphics, deltaTracker)
            }
        }

        // 3D World render bridge
        LevelRenderEvents.END_MAIN.register { _ ->
            if (!runtime.hasWorldRenderers()) return@register
            val mc = Minecraft.getInstance()
            val player = mc.player ?: return@register
            val worldCtx = FabricWorldRenderContext3D(
                Vec3d(player.x, player.y, player.z),
                0f,
                cameraYaw = player.yRot,
                cameraPitch = player.xRot,
            )
            runtime.renderWorldOverlays(worldCtx)
        }

        // Client commands: /sbplatform [gui|hud|modules|dev|reload]
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(
                ClientCommands.literal("sbplatform")
                    .executes { openClickGui(); 1 }
                    .then(ClientCommands.literal("gui").executes { openClickGui(); 1 })
                    .then(ClientCommands.literal("hud").executes { openHudEditor(); 1 })
                    .then(ClientCommands.literal("modules").executes {
                        clickGuiController.modulesOverlayOpen = true
                        openClickGui()
                        1
                    })
                    .then(ClientCommands.literal("dev").executes {
                        devOverlayController.visible = !devOverlayController.visible
                        clickGuiController.devOverlayVisible = devOverlayController.visible
                        1
                    })
                    .then(ClientCommands.literal("reload").executes {
                        devOverlayController.reloadActiveDevModule()
                        1
                    })
            )
        }

        ClientLifecycleEvents.CLIENT_STOPPING.register {
            hotReloadServer?.stop()
            runtime.shutdown()
        }
    }

    private fun loadDiscoveredModuleJars(modulesDir: Path) {
        if (!Files.isDirectory(modulesDir)) return
        val jars = Files.list(modulesDir).use { stream ->
            stream.filter { it.toString().endsWith(".jar") }.toList()
        }
        if (jars.isEmpty()) return
        try {
            runtime.loadArchivesInOrder(jars.map { it to ModuleChannel.LOCAL_DEV })
        } catch (_: Throwable) {
            // Individual load diagnostics are recorded inside PlatformRuntime
        }
    }

    fun openClickGui() {
        versionAdapter.openScreen(
            ClickGuiScreen(
                controller = clickGuiController,
                modulesController = modulesController,
                modalController = securityModalController,
                onOpenHudEditor = { openHudEditor() },
                onInstallRelease = { release, featureId -> installApprovedRelease(release, featureId) },
            )
        )
    }

    fun openHudEditor() {
        versionAdapter.openScreen(
            HudEditorScreen(
                controller = hudEditorController,
                onDone = { openClickGui() },
                onOpenSettingsFor = { modId, featId ->
                    clickGuiController.expandedFeatureKey = modId to featId
                    openClickGui()
                },
            )
        )
    }

    private fun installApprovedRelease(release: RegistryRelease, requestedFeatureId: String?) {
        val archive = release.archivePath ?: return
        val res = runtime.loadModuleFromArchive(archive, release.channel, release.attestation, release.commitSha)
        if (res.success && requestedFeatureId != null) {
            runtime.enableFeature(release.manifest.id, requestedFeatureId)
        }
    }

    // --- Mixin Bridge Entrypoints (Java-callable) ---

    fun hasEntityRenderHooks(): Boolean = mixinBridge.hasEntityRenderHooks()
    fun hasContainerLifecycleHooks(): Boolean = mixinBridge.hasContainerLifecycleHooks()
    fun hasContainerTooltipRewriteHooks(): Boolean = mixinBridge.hasContainerTooltipRewriteHooks()
    fun hasContainerTooltipAppendHooks(): Boolean = mixinBridge.hasContainerTooltipAppendHooks()
    fun hasContainerSlotOverlayHooks(): Boolean = mixinBridge.hasContainerSlotOverlayHooks()
    fun hasContainerClickHooks(): Boolean = mixinBridge.hasContainerClickHooks()
    fun hasScreenRenderHooks(): Boolean = mixinBridge.hasScreenRenderHooks()
    fun hasSoundHooks(): Boolean = mixinBridge.hasSoundHooks()
    fun hasOutgoingChatHooks(): Boolean = mixinBridge.hasOutgoingChatHooks()
    fun hasClientCommands(): Boolean = mixinBridge.hasClientCommands()
    fun hasTabCompletionHooks(): Boolean = mixinBridge.hasTabCompletionHooks()
    fun hasTabListEntryHooks(): Boolean = mixinBridge.hasTabListEntryHooks()
    fun hasTitleHooks(): Boolean = mixinBridge.hasTitleHooks()
    fun hasVanillaHudHooks(): Boolean = mixinBridge.hasVanillaHudHooks()
    fun hasBlockChangeListeners(): Boolean = mixinBridge.hasBlockChangeListeners()

    fun dispatchVanillaHud(element: VanillaHudElement): VanillaHudOverride =
        mixinBridge.dispatchVanillaHud(element)

    fun dispatchContainerTooltip(item: SkyblockItem, existing: List<String>): List<String> =
        mixinBridge.dispatchContainerTooltip(item, existing)

    fun dispatchContainerTooltipRewrite(
        containerTitle: String,
        slotIndex: Int?,
        item: SkyblockItem,
        existing: List<String>,
    ): List<String> =
        mixinBridge.dispatchContainerTooltipRewrite(containerTitle, slotIndex, item, existing)

    fun dispatchContainerSlotOverlay(container: ContainerSnapshot, slot: ContainerSlot, afterItem: Boolean = false): ContainerSlotOverlay? =
        mixinBridge.dispatchContainerSlotOverlay(container, slot, afterItem)

    fun dispatchContainerOpen(container: ContainerSnapshot) =
        mixinBridge.dispatchContainerOpen(container)

    fun dispatchContainerClose(containerTitle: String) =
        mixinBridge.dispatchContainerClose(containerTitle)

    fun dispatchContainerClick(event: ContainerClickEvent): ContainerClickDecision =
        mixinBridge.dispatchContainerClick(event)

    fun dispatchScreenRender(screenTitle: String, mouseX: Int, mouseY: Int, graphics: net.minecraft.client.gui.GuiGraphicsExtractor) {
        if (!mixinBridge.hasScreenRenderHooks()) return
        val ctx = versionAdapter.createHudContext(graphics, runtime.currentTokens())
        runtime.hooks.dispatchScreenRender(screenTitle, mouseX, mouseY, ctx)
    }

    fun dispatchGuiInput(event: GuiKeyScrollEvent): Boolean =
        mixinBridge.dispatchGuiInput(event)

    fun dispatchSound(event: SoundEvent): SoundInterceptResult =
        mixinBridge.dispatchSound(event)

    fun dispatchOutgoingChat(message: String, isCommand: Boolean): ChatInterceptResult =
        mixinBridge.dispatchOutgoingChat(message, isCommand)

    fun dispatchTabPlayerNames(names: Collection<String>): Collection<String> =
        mixinBridge.dispatchTabPlayerNames(names)

    fun dispatchCommandSuggestions(context: TabCompletionContext): TabCompletionResult =
        mixinBridge.dispatchCommandSuggestions(context)

    fun dispatchTabListEntry(rawEntry: String): String =
        mixinBridge.dispatchTabListEntry(rawEntry)

    fun dispatchEntityRenderFor(entity: Entity): EntityRenderOverride? =
        mixinBridge.dispatchEntityRenderFor(entity)

    fun dispatchEntityRender(entity: EntitySnapshot): EntityRenderOverride? =
        mixinBridge.dispatchEntityRender(entity)

    fun dispatchTitle(event: TitleEvent): ChatInterceptResult =
        mixinBridge.dispatchTitle(event)

    fun dispatchBlockChange(event: BlockChangeEvent) =
        mixinBridge.dispatchBlockChange(event)

    fun dispatchVisualEnvironment(): VisualEnvironmentOverride =
        mixinBridge.dispatchVisualEnvironment()
}
