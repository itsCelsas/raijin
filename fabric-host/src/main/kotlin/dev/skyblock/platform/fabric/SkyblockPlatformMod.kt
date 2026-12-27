package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.Fabric263VersionAdapter
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser
import dev.skyblock.platform.fabric.adapter.FabricWorldRenderContext3D
import dev.skyblock.platform.fabric.adapter.HubMapTextureCache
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
import dev.skyblock.platform.sdk.BossBarSnapshot
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.ContainerClickDecision
import dev.skyblock.platform.sdk.ContainerClickEvent
import dev.skyblock.platform.sdk.ContainerInputResult
import dev.skyblock.platform.sdk.ContainerScreenRenderResult
import dev.skyblock.platform.sdk.ContainerSlot
import dev.skyblock.platform.sdk.ContainerSlotOverlay
import dev.skyblock.platform.sdk.ContainerSnapshot
import dev.skyblock.platform.sdk.EntityCustomNameUpdateEvent
import dev.skyblock.platform.sdk.EntityDeathEvent
import dev.skyblock.platform.sdk.EntityEquipmentUpdateEvent
import dev.skyblock.platform.sdk.EntityLeaveWorldEvent
import dev.skyblock.platform.sdk.EntityMoveEvent
import dev.skyblock.platform.sdk.EntityRenderOverride
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.GuiKeyScrollEvent
import dev.skyblock.platform.sdk.MapDataSnapshot
import dev.skyblock.platform.sdk.OutgoingChatEvent
import dev.skyblock.platform.sdk.ParticleEvent
import dev.skyblock.platform.sdk.PlayerInteractEvent
import dev.skyblock.platform.sdk.PlayerTeleportEvent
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
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.fabricmc.fabric.api.resource.v1.ResourceLoader
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.state.properties.DoorHingeSide
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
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

    val F7_S3_IRON_DOORS: List<Triple<Int, Int, Int>> = buildList {
        for (i in 0..6) {
            if (i != 1) add(Triple(1, 112 + i * 4, 104))
        }
        for (i in 0..5) {
            add(Triple(1, 113 + i * 4, 86))
        }
        for (i in 0..6) {
            add(Triple(1, 112 + i * 4, 68))
        }
    }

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
            localChatSink = { versionAdapter.displayLocalChat(StrataBrand.formatChatMessage(it)) },
            outgoingChatSink = { versionAdapter.sendOutgoingChatOrCommand(it) },
            clipboardReader = { versionAdapter.readClipboard() },
            clipboardWriter = { versionAdapter.writeClipboard(it) },
            soundSink = { id, vol, pitch -> versionAdapter.playSound(id, vol, pitch) },
            titleSink = { title, sub, fi, st, fo -> versionAdapter.showTitle(title, sub, fi, st, fo) },
            actionBarSink = { versionAdapter.showActionBar(it) },
            richLocalChatSink = { text, hover, runCmd, copyText ->
                versionAdapter.displayRichLocalChat(text, hover, runCmd, copyText)
            },
            mainThreadExecutor = { task ->
                val mc = Minecraft.getInstance()
                if (mc.isSameThread) task() else mc.execute(task)
            },
        )
        runtime.hooks.onCustomImageDisposed = { qualifiedKey ->
            Minecraft.getInstance().execute { HubMapTextureCache.releaseIfMatches(qualifiedKey) }
        }
        runtime.hooks.onVisualEnvironmentHooksChanged = {
            mixinBridge.invalidateVisualEnvironmentCache()
        }
        runtime.onConfigOrProfileMutated = {
            mixinBridge.invalidateVisualEnvironmentCache()
        }
        runtime.skyblockDataHub.liveBlockLookup = { pos ->
            FabricSkyblockStateParser.lookupLiveBlock(Minecraft.getInstance(), pos)
        }
        runtime.skyblockDataHub.liveRaycastLookup = { maxDist, fluids ->
            FabricSkyblockStateParser.raycastLiveBlock(Minecraft.getInstance(), maxDist, fluids)
        }
        runtime.skyblockDataHub.liveChunkLoadedLookup = { x, z ->
            FabricSkyblockStateParser.isChunkLoaded(Minecraft.getInstance(), x, z)
        }
        runtime.skyblockDataHub.liveBlockStateLookup = { pos ->
            FabricSkyblockStateParser.lookupLiveBlockState(Minecraft.getInstance(), pos)
        }
        runtime.skyblockDataHub.liveHighestYLookup = { x, z, maxY, minY, ignore ->
            FabricSkyblockStateParser.highestNonAirY(Minecraft.getInstance(), x, z, maxY, minY, ignore)
        }
        runtime.skyblockDataHub.liveColumnIdsLookup = { x, z, minY, maxY ->
            FabricSkyblockStateParser.columnBlockIds(Minecraft.getInstance(), x, z, minY, maxY)
        }
        runtime.skyblockDataHub.liveSkullUuidLookup = { pos ->
            FabricSkyblockStateParser.skullOwnerUuidAt(Minecraft.getInstance(), pos)
        }
        runtime.skyblockDataHub.liveMapDataLookup = { id ->
            FabricSkyblockStateParser.mapData(Minecraft.getInstance(), id)
        }
        runtime.skyblockDataHub.liveHotbarMapDataLookup = { slot ->
            FabricSkyblockStateParser.hotbarMapData(Minecraft.getInstance(), slot)
        }
        runtime.skyblockDataHub.liveEntitiesInBoxLookup = { min, max ->
            FabricSkyblockStateParser.entitiesInBox(Minecraft.getInstance(), min, max)
        }
        runtime.skyblockDataHub.liveLineOfSightLookup = { from, to ->
            FabricSkyblockStateParser.hasLineOfSight(Minecraft.getInstance(), from, to)
        }

        clickGuiController = ClickGuiController(runtime, registry)
        modulesController = ModulesOverlayController(runtime, registry)
        hudEditorController = HudEditorController(runtime)
        securityModalController = SecurityModalController(versionAdapter.versionWindow.runningMinecraftVersion)
        devOverlayController = DevOverlayController(runtime) { hotReloadServer?.port }
        devHudOverlay = DevHudOverlay(devOverlayController)

        // Register built-in Core module and load any local sandboxed JARs
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        if (!runtime.loadedFromExistingConfig) {
            runtime.enableFeature("platform-core", "hud.stats_bar")
        }
        loadDiscoveredModuleJars(dataRoot.resolve("modules"))

        // Restore persisted Dev HUD overlay preference (off by default for normal players)
        val savedDevHud = runtime.getUiPreference("dev.hudOverlayVisible")?.toBooleanStrictOrNull() ?: false
        devOverlayController.visible = savedDevHud
        clickGuiController.devOverlayVisible = savedDevHud

        // Start localhost hot-reload server
        hotReloadServer = HotReloadServer(runtime).also { it.start() }

        // Wire Hypixel Mod API event listeners
        FabricSkyblockStateParser.registerHypixelModApiHandlers()

        // Keybindings (hotReloadKey unbound by default so bare R never conflicts with player binds)
        val keyCategory = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "platform"))
        openGuiKey = KeyMappingHelper.registerKeyMapping(
            KeyMapping("key.skyblock_platform.open_gui", InputConstants.KEY_RSHIFT, keyCategory)
        )
        hotReloadKey = KeyMappingHelper.registerKeyMapping(
            KeyMapping("key.skyblock_platform.hot_reload", InputConstants.UNKNOWN.value, keyCategory)
        )

        // Sync persisted HUD font & reduced-motion preferences on startup
        dev.skyblock.platform.fabric.adapter.FabricHudRenderContext2D.useStrataHudFont =
            (runtime.getUiPreference("hud.useStrataFont") != "false")
        dev.skyblock.platform.fabric.ui.UiMotionEngine.reducedMotion =
            (runtime.getUiPreference("ui.reducedMotion") == "true")

        // World change event
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register { _, _ ->
            mixinBridge.beginRenderFrame()
            runtime.emitWorldChange()
        }

        // Incoming chat rewrite/cancel intercept hooks (evaluate once per message; cleared on tick-end so no stale component leaks)
        var lastChatComponent: Component? = null
        var lastChatResult: ChatInterceptResult? = null
        var lastObservedArea: String = ""

        // Client Tick: update thin parser snapshot, refresh cached visual env, dispatch ticks & auto-area profile switching
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            tickCounter++
            lastChatComponent = null
            lastChatResult = null
            mixinBridge.refreshVisualEnvironmentCache()
            val player = mc.player
            if (player != null) {
                val snap = versionAdapter.extractSkyblockSnapshot()
                runtime.skyblockDataHub.updateSnapshot(snap)
                val area = snap.location.islandType.ifBlank { snap.location.mode }.ifBlank { snap.location.map }
                val areaKey = "${area}|${snap.location.map}"
                if (area.isNotBlank() && !areaKey.equals(lastObservedArea, ignoreCase = true)) {
                    lastObservedArea = areaKey
                    val switched = runtime.applyAutoProfileForArea(area, snap.location.map)
                    if (switched != null) {
                        versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Auto-switched to profile '$switched' ($area).")
                    }
                }
                if (runtime.hooks.hasVisualEnvironmentHooks()) {
                    val env = mixinBridge.dispatchVisualEnvironment()
                    if (env.autoSprint && mc.options.keyUp.isDown && !player.isShiftKeyDown && !player.horizontalCollision) {
                        player.isSprinting = true
                    }
                    if (env.fixF7S3Doors && snap.location.inDungeon) {
                        applyF7S3DoorFix(mc)
                    }
                    if (env.hubMapImageKey == null) {
                        HubMapTextureCache.release()
                    }
                } else {
                    HubMapTextureCache.release()
                }
            }
            runtime.tick(tickCounter)

            while (openGuiKey.consumeClick()) {
                openClickGui()
            }
            while (hotReloadKey.consumeClick()) {
                devOverlayController.reloadActiveDevModule()
            }
        }

        ClientReceiveMessageEvents.ALLOW_GAME.register { message, overlay ->
            lastChatComponent = null
            lastChatResult = null
            if (!overlay) {
                FabricSkyblockStateParser.observePetChatComponent(message)
            }
            if (!runtime.hasIncomingChatListeners()) return@register true
            val raw = FabricSkyblockStateParser.toLegacyFormattedString(message)
            val plain = FabricSkyblockStateParser.stripFormatting(message.string)
            val result = runtime.dispatchIncomingChat(ChatMessage(raw, plain, isActionBar = overlay))
            if (result !is ChatInterceptResult.Cancel) {
                lastChatComponent = message
                lastChatResult = result
                true
            } else {
                false
            }
        }
        ClientReceiveMessageEvents.MODIFY_GAME.register { message, overlay ->
            val cached = if (lastChatComponent === message) lastChatResult else null
            lastChatComponent = null
            lastChatResult = null
            if (!runtime.hooks.hasIncomingChatHooks()) return@register message
            val result = cached ?: run {
                val raw = FabricSkyblockStateParser.toLegacyFormattedString(message)
                val plain = FabricSkyblockStateParser.stripFormatting(message.string)
                runtime.hooks.dispatchIncomingChat(ChatMessage(raw, plain, isActionBar = overlay))
            }
            if (result is ChatInterceptResult.Rewrite) Component.literal(result.replacementText) else message
        }

        // 2D HUD render bridge + opt-in Dev Overlay (auto-suppressed while Strata screens are open)
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "module_huds")) { graphics, deltaTracker ->
            val mc = Minecraft.getInstance()
            val activeScreen = mc.gui.screen()
            val inStrataScreen = activeScreen is ClickGuiScreen || activeScreen is HudEditorScreen
            val tokens = runtime.currentTokens()
            val hudCtx = versionAdapter.createHudContext(graphics, tokens)
            if (runtime.hooks.hasVisualEnvironmentHooks()) {
                val dimAlpha = mixinBridge.dispatchVisualEnvironment().screenDimAlpha
                if (dimAlpha != null && dimAlpha > 0f) {
                    val alphaByte = (dimAlpha.coerceIn(0f, 1f) * 255f).toInt()
                    hudCtx.fillRect(0, 0, hudCtx.viewportWidth, hudCtx.viewportHeight, alphaByte shl 24)
                }
            }
            if (!inStrataScreen) {
                runtime.renderHudWidgets(hudCtx, previewMode = false)
            }
            devOverlayController.visible = clickGuiController.devOverlayVisible
            if (devOverlayController.visible && !inStrataScreen) {
                devHudOverlay.render(graphics, deltaTracker)
            }
        }

        // Reset per-frame entity override cache & record real host frame delta for Dev & Profiler telemetry
        var lastFrameStartNs = 0L
        LevelRenderEvents.START_MAIN.register { _ ->
            val now = System.nanoTime()
            if (lastFrameStartNs > 0L) {
                runtime.boundary.recordHostFrameTimeMs(((now - lastFrameStartNs) / 1_000_000.0).toFloat())
            }
            lastFrameStartNs = now
            mixinBridge.beginRenderFrame()
        }

        // 3D World render bridge (MC 26.3 SubmitNodeCollector + DrawableGizmoPrimitives)
        LevelRenderEvents.COLLECT_SUBMITS.register { context ->
            val hasRenderers = runtime.hasWorldRenderers()
            val hasHighlights = runtime.hooks.hasBlockHighlightHooks()
            if (!hasRenderers && !hasHighlights) return@register
            val cameraState = context.levelState().cameraRenderState
            val camPos = cameraState.pos
            val worldCtx = FabricWorldRenderContext3D(
                Vec3d(camPos.x, camPos.y, camPos.z),
                cameraState.cameraEntityPartialTicks,
                cameraYaw = cameraState.yRot,
                cameraPitch = cameraState.xRot,
            )
            if (hasRenderers) {
                runtime.renderWorldOverlays(worldCtx)
            }
            if (hasHighlights) {
                val highlights = runtime.hooks.dispatchBlockHighlights(runtime.skyblockDataHub.snapshot().world)
                for (hl in highlights) {
                    worldCtx.drawBlockHighlight(
                        pos = hl.pos,
                        fillArgb = hl.fillColor,
                        outlineArgb = hl.outlineColor,
                        throughWall = hl.throughWall,
                    )
                }
            }
            worldCtx.flushTo(context.submitNodeCollector(), cameraState)
        }

        // Client commands: /strata [gui|hud|modules|dev|reload|status|profile|save|help] (with /sbplatform alias)
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            StrataBrand.registerClientCommands(
                dispatcher = dispatcher,
                literal = { name -> ClientCommands.literal(name) },
                argument = { name, type -> ClientCommands.argument(name, type) },
                actions = StrataCommandActions(
                    openClickGui = {
                        clickGuiController.endActiveDrag()
                        clickGuiController.modulesOverlayOpen = false
                        clickGuiController.devConsoleOpen = false
                        clickGuiController.themeViewOpen = false
                        openClickGui()
                    },
                    openHudEditor = {
                        clickGuiController.endActiveDrag()
                        clickGuiController.themeViewOpen = false
                        openHudEditor(returnToClickGui = false)
                    },
                    openModules = {
                        clickGuiController.endActiveDrag()
                        clickGuiController.devConsoleOpen = false
                        clickGuiController.themeViewOpen = false
                        clickGuiController.modulesOverlayOpen = true
                        openClickGui()
                    },
                    toggleDevOverlay = {
                        val next = !clickGuiController.devOverlayVisible
                        clickGuiController.devOverlayVisible = next
                        devOverlayController.visible = next
                        runtime.setUiPreference("dev.hudOverlayVisible", next.toString())
                        runtime.saveConfigAsync()
                        versionAdapter.displayLocalChat(
                            "${StrataBrand.CHAT_PREFIX} Dev HUD monitor ${if (next) "enabled" else "hidden"}."
                        )
                    },
                    openDevConsole = {
                        clickGuiController.endActiveDrag()
                        clickGuiController.modulesOverlayOpen = false
                        clickGuiController.themeViewOpen = false
                        clickGuiController.devConsoleOpen = true
                        openClickGui()
                    },
                    resetLayout = {
                        clickGuiController.resetUiState(960, 540)
                        runtime.saveConfigAsync()
                        versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Reset ClickGUI scale, filters, and layout.")
                    },
                    resetHud = {
                        for (reg in runtime.registeredHudWidgets()) {
                            runtime.resetHudAnchor(reg.widget.anchorKey)
                        }
                        runtime.saveConfigAsync()
                        versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Reset all HUD positions.")
                    },
                    reloadActiveDevModule = {
                        val ok = devOverlayController.reloadActiveDevModule()
                        val msg = devOverlayController.lastConsoleStatus
                            ?: if (ok) "Reloaded active dev module." else "No reloadable dev module found."
                        versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} $msg")
                    },
                    showHelp = {
                        versionAdapter.displayLocalChat(
                            "${StrataBrand.CHAT_PREFIX} /strata [gui|hud|modules|dev [hud|console]|reset [layout|hud]|profile [list|use|create|delete]|reload|status|save]"
                        )
                    },
                    showStatus = {
                        val mods = runtime.loadedModules()
                        val featureMods = mods.count { it.featuresById.isNotEmpty() || !it.manifest.isLibraryModule }
                        val libMods = mods.count { it.manifest.isLibraryModule }
                        val totalCatalogSlots = clickGuiController.totalCatalogSlotCount()
                        val enabledFeatures = mods.sumOf { m ->
                            m.featuresById.keys.count { fid ->
                                runtime.featureState(m.manifest.id, fid) == dev.skyblock.platform.sdk.LifecycleState.ENABLED
                            }
                        }
                        val crashed = mods.sumOf { m ->
                            m.featuresById.keys.count { fid ->
                                runtime.featureState(m.manifest.id, fid) == dev.skyblock.platform.sdk.LifecycleState.CRASHED_PAUSED
                            }
                        }
                        val libPart = if (libMods > 0) " ($libMods lib)" else ""
                        val crashPart = if (crashed > 0) " · $crashed crashed" else ""
                        versionAdapter.displayLocalChat(
                            "${StrataBrand.CHAT_PREFIX} ${runtime.activeProfileName} · ${featureMods} mods${libPart} · $enabledFeatures/$totalCatalogSlots on$crashPart"
                        )
                    },
                    saveConfig = {
                        if (runtime.configReadOnlyFutureSchema) {
                            versionAdapter.displayLocalChat(
                                "${StrataBrand.CHAT_PREFIX} Skipped save: strata-config.json uses a newer schema version (read-only mode)."
                            )
                        } else {
                            val ok = runtime.saveConfig()
                            versionAdapter.displayLocalChat(
                                if (ok) "${StrataBrand.CHAT_PREFIX} Saved strata-config.json." else "${StrataBrand.CHAT_PREFIX} Failed to save config."
                            )
                        }
                    },
                    listProfiles = {
                        val list = runtime.availableProfiles().joinToString(", ") {
                            if (it == runtime.activeProfileName) "*$it" else it
                        }
                        versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Profiles: $list")
                    },
                    switchProfile = { name ->
                        val existing = runtime.availableProfiles()
                        val matched = existing.firstOrNull { it.equals(name, ignoreCase = true) }
                        if (matched == null) {
                            versionAdapter.displayLocalChat(
                                "${StrataBrand.CHAT_PREFIX} Profile '$name' not found. Use '/strata profile create $name' to create it."
                            )
                        } else {
                            runtime.switchProfile(matched)
                            runtime.saveConfigAsync()
                            versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Switched profile to '${runtime.activeProfileName}'.")
                        }
                    },
                    createProfile = { name ->
                        val ok = runtime.createProfile(name, copyFromCurrent = true)
                        if (ok) {
                            runtime.switchProfile(name)
                            runtime.saveConfigAsync()
                            versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Created & switched to profile '$name'.")
                        } else {
                            versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Profile '$name' already exists or is reserved/invalid.")
                        }
                    },
                    deleteProfile = { name ->
                        val ok = runtime.deleteProfile(name)
                        if (ok) {
                            runtime.saveConfigAsync()
                            versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Deleted profile '$name'. Active: '${runtime.activeProfileName}'.")
                        } else {
                            versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} Cannot delete profile '$name'.")
                        }
                    },
                    showProfileUsage = { usage ->
                        versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} $usage")
                    },
                    reloadModuleById = { moduleId ->
                        val ok = devOverlayController.reloadModule(moduleId)
                        val msg = devOverlayController.lastConsoleStatus
                            ?: if (ok) "Reloaded $moduleId." else "Could not reload $moduleId."
                        versionAdapter.displayLocalChat("${StrataBrand.CHAT_PREFIX} $msg")
                    },
                    profileSuggestions = { runtime.availableProfiles() },
                    moduleIdSuggestions = { runtime.loadedModules().filter { it.archivePath != null }.map { it.manifest.id } },
                ),
            )
        }

        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
            Identifier.fromNamespaceAndPath(MOD_ID, "ui_atlas_reload"),
            ResourceManagerReloadListener {
                dev.skyblock.platform.fabric.ui.UiSurfaceTextureAtlas.release()
                dev.skyblock.platform.fabric.ui.GuiGraphicsUiCanvas.clearTextCaches()
                HubMapTextureCache.release()
            },
        )

        ClientLifecycleEvents.CLIENT_STOPPING.register {
            dev.skyblock.platform.fabric.ui.UiSurfaceTextureAtlas.release()
            HubMapTextureCache.release()
            hotReloadServer?.stop()
            runtime.shutdown()
        }
    }

    private fun applyF7S3DoorFix(mc: Minecraft) {
        val level = mc.level ?: return
        val doorState = Blocks.IRON_DOOR.defaultBlockState()
            .setValue(DoorBlock.FACING, Direction.EAST)
            .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER)
            .setValue(DoorBlock.HINGE, DoorHingeSide.LEFT)
            .setValue(DoorBlock.OPEN, false)
        val mp = BlockPos.MutableBlockPos()
        mixinBridge.blockChangeGate.withSuppressed {
            for ((x, y, z) in F7_S3_IRON_DOORS) {
                mp.set(x, y, z)
                val current = level.getBlockState(mp)
                if (!current.isAir && current != doorState) {
                    level.setBlock(mp, doorState, 2)
                }
            }
        }
    }

    fun dispatchEventKeybindPress(encodedCode: Int) = mixinBridge.dispatchEventKeybindPress(encodedCode)

    fun isShortbowItem(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty || !stack.`is`(Items.BOW)) return false
        val lines = stack.get(DataComponents.LORE)?.lines() ?: return false
        return lines.any { it.string.contains("Shortbow: Instantly shoots!") }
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
                onOpenHudEditor = { openHudEditor(returnToClickGui = true) },
                onInstallRelease = { release, featureId -> installApprovedRelease(release, featureId) },
            )
        )
    }

    fun openHudEditor(returnToClickGui: Boolean = false) {
        clickGuiController.endActiveDrag()
        clickGuiController.themeViewOpen = false
        versionAdapter.openScreen(
            HudEditorScreen(
                controller = hudEditorController,
                onDone = {
                    if (returnToClickGui) {
                        openClickGui()
                    } else {
                        versionAdapter.openScreen(null)
                    }
                },
                onOpenSettingsFor = { modId, featId ->
                    clickGuiController.searchQuery = ""
                    clickGuiController.openFeatureInspector(modId, featId)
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
    fun hasPlayerInteractHooks(): Boolean = mixinBridge.hasPlayerInteractHooks()
    fun hasBossBarHooks(): Boolean = mixinBridge.hasBossBarHooks()
    fun hasContainerLifecycleHooks(): Boolean = mixinBridge.hasContainerLifecycleHooks()
    fun hasContainerTooltipRewriteHooks(): Boolean = mixinBridge.hasContainerTooltipRewriteHooks()
    fun hasContainerTooltipAppendHooks(): Boolean = mixinBridge.hasContainerTooltipAppendHooks()
    fun hasContainerSlotOverlayHooks(): Boolean = mixinBridge.hasContainerSlotOverlayHooks()
    fun hasContainerClickHooks(): Boolean = mixinBridge.hasContainerClickHooks()
    fun hasContainerPreRenderHooks(): Boolean = mixinBridge.hasContainerPreRenderHooks()
    fun hasContainerInputHooks(): Boolean = mixinBridge.hasContainerInputHooks()
    fun hasGuiInputHooks(): Boolean = mixinBridge.hasGuiInputHooks()
    fun hasScreenRenderHooks(): Boolean = mixinBridge.hasScreenRenderHooks()
    fun hasSoundHooks(): Boolean = mixinBridge.hasSoundHooks()
    fun hasParticleHooks(): Boolean = mixinBridge.hasParticleHooks()
    fun hasOutgoingChatHooks(): Boolean = mixinBridge.hasOutgoingChatHooks()
    fun hasClientCommands(): Boolean = mixinBridge.hasClientCommands()
    fun hasTabCompletionHooks(): Boolean = mixinBridge.hasTabCompletionHooks()
    fun hasTabListEntryHooks(): Boolean = mixinBridge.hasTabListEntryHooks()
    fun hasTitleHooks(): Boolean = mixinBridge.hasTitleHooks()
    fun hasVanillaHudHooks(): Boolean = mixinBridge.hasVanillaHudHooks()
    fun hasVisualEnvironmentHooks(): Boolean = mixinBridge.hasVisualEnvironmentHooks()
    fun hasCustomImages(): Boolean = mixinBridge.hasCustomImages()
    fun getCustomImageAsset(key: String) = mixinBridge.getCustomImageAsset(key)
    fun getCustomImageBytes(key: String): ByteArray? = mixinBridge.getCustomImageBytes(key)
    fun hasBlockChangeListeners(): Boolean = mixinBridge.hasBlockChangeListeners()
    fun hasMapDataListeners(): Boolean = mixinBridge.hasMapDataListeners()
    fun hasEntityDeathListeners(): Boolean = mixinBridge.hasEntityDeathListeners()
    fun hasPlayerTeleportListeners(): Boolean = mixinBridge.hasPlayerTeleportListeners()
    fun hasEntityMoveListeners(): Boolean = mixinBridge.hasEntityMoveListeners()
    fun hasEntityCustomNameListeners(): Boolean = mixinBridge.hasEntityCustomNameListeners()
    fun hasEntityEquipmentListeners(): Boolean = mixinBridge.hasEntityEquipmentListeners()
    fun hasEntityLeaveWorldListeners(): Boolean = mixinBridge.hasEntityLeaveWorldListeners()
    fun hasHudWidgets(): Boolean = mixinBridge.hasHudWidgets()

    fun dispatchHudWidgetClick(
        screenX: Double,
        screenY: Double,
        button: Int,
        viewportWidth: Int,
        viewportHeight: Int,
    ): Boolean = mixinBridge.dispatchHudWidgetClick(screenX, screenY, button, viewportWidth, viewportHeight)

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

    fun dispatchParticle(event: ParticleEvent): ContainerClickDecision =
        mixinBridge.dispatchParticle(event)

    fun dispatchContainerPreRender(
        container: ContainerSnapshot,
        mouseX: Int,
        mouseY: Int,
        graphics: net.minecraft.client.gui.GuiGraphicsExtractor,
    ): ContainerScreenRenderResult {
        if (!mixinBridge.hasContainerPreRenderHooks()) return ContainerScreenRenderResult()
        val ctx = versionAdapter.createHudContext(graphics, runtime.currentTokens())
        return mixinBridge.dispatchContainerPreRender(container, mouseX, mouseY, ctx)
    }

    fun dispatchContainerInput(container: ContainerSnapshot, event: GuiKeyScrollEvent): ContainerInputResult =
        mixinBridge.dispatchContainerInput(container, event)

    fun dispatchPlayerInteract(event: PlayerInteractEvent): ContainerClickDecision =
        mixinBridge.dispatchPlayerInteract(event)

    fun dispatchBossBar(bossBar: BossBarSnapshot): String? =
        mixinBridge.dispatchBossBar(bossBar)

    fun emitServerTick(serverTick: Long) {
        if (::runtime.isInitialized) runtime.emitServerTick(serverTick)
    }

    fun emitMapData(data: MapDataSnapshot) {
        if (::runtime.isInitialized) runtime.emitMapData(data)
    }

    fun emitEntityDeath(event: EntityDeathEvent) {
        if (::runtime.isInitialized) runtime.emitEntityDeath(event)
    }

    fun emitPlayerTeleport(event: PlayerTeleportEvent) {
        if (::runtime.isInitialized) runtime.emitPlayerTeleport(event)
    }

    fun emitEntityMove(event: EntityMoveEvent) {
        if (::runtime.isInitialized) runtime.emitEntityMove(event)
    }

    fun emitEntityCustomNameUpdate(event: EntityCustomNameUpdateEvent) {
        if (::runtime.isInitialized) runtime.emitEntityCustomNameUpdate(event)
    }

    fun emitEntityEquipmentUpdate(event: EntityEquipmentUpdateEvent) {
        if (::runtime.isInitialized) runtime.emitEntityEquipmentUpdate(event)
    }

    fun emitEntityLeaveWorld(event: EntityLeaveWorldEvent) {
        if (::runtime.isInitialized) runtime.emitEntityLeaveWorld(event)
    }
}
