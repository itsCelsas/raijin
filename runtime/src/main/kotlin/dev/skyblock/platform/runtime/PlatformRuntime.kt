package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.DependencyResolver
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleManifest
import dev.skyblock.platform.registry.ModuleTomlParser
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.registry.ProvenanceAttestation
import dev.skyblock.platform.registry.ProvenanceResult
import dev.skyblock.platform.registry.ProvenanceVerifier
import dev.skyblock.platform.registry.SemVer
import dev.skyblock.platform.registry.SemVerRange
import dev.skyblock.platform.sdk.BlockChangeEvent
import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.BlockStateSnapshot
import dev.skyblock.platform.sdk.CanonicalSlots
import dev.skyblock.platform.sdk.ChatInterceptResult
import dev.skyblock.platform.sdk.ChatMessage
import dev.skyblock.platform.sdk.CleanupCallback
import dev.skyblock.platform.sdk.ClientCommandHandler
import dev.skyblock.platform.sdk.ConfigChangeListener
import dev.skyblock.platform.sdk.ConfigProfile
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.ConfigValues
import dev.skyblock.platform.sdk.DoubleRangeValue
import dev.skyblock.platform.sdk.EntityDeathEvent
import dev.skyblock.platform.sdk.EntityMoveEvent
import dev.skyblock.platform.sdk.EntitySnapshot
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.HookRegistry
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.HypixelLocation
import dev.skyblock.platform.sdk.KeybindCallback
import dev.skyblock.platform.sdk.KeybindHandle
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.MapDataSnapshot
import dev.skyblock.platform.sdk.ModuleContext
import dev.skyblock.platform.sdk.PartyInfo
import dev.skyblock.platform.sdk.PlayerTeleportEvent
import dev.skyblock.platform.sdk.RenderCallback3D
import dev.skyblock.platform.sdk.ResourceHandle
import dev.skyblock.platform.sdk.SkyblockDataProvider
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.SkyblockStateSnapshot
import dev.skyblock.platform.sdk.SoundApi
import dev.skyblock.platform.sdk.ThemeTintListener
import dev.skyblock.platform.sdk.ThemeTintProvider
import dev.skyblock.platform.sdk.TickListener
import dev.skyblock.platform.sdk.UiThemeTokens
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.WebSocketApi
import dev.skyblock.platform.sdk.WorldRenderContext3D
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.jar.JarFile

data class ModuleLoadResult(
    val success: Boolean,
    val moduleId: String?,
    val durationMs: Long,
    val message: String,
    val sandboxViolations: List<SandboxViolation> = emptyList(),
)

data class LoadedModuleRecord(
    val manifest: ModuleManifest,
    val instance: SkyblockModule,
    val channel: ModuleChannel,
    val archivePath: Path?,
    val classLoader: IsolatedModuleClassLoader?,
    val commitSha: String,
    val featuresById: Map<String, SkyblockFeature>,
    val lastReloadMs: Long,
)

data class RegisteredHudWidget(
    val key: FeatureKey,
    val widget: HudWidget,
)

data class RegisteredKeybind(
    val key: FeatureKey,
    val keybindId: String,
    val displayName: String,
    val defaultKeyCode: Int,
    val onPress: () -> Unit,
)

data class RegisteredClientCommand(
    val key: FeatureKey,
    val name: String,
    val aliases: List<String>,
    val handler: ClientCommandHandler,
)

/**
 * Mutable in-host SkyBlock data snapshot hub backing [SkyblockDataProvider].
 */
class HostSkyblockDataHub : SkyblockDataProvider {
    @Volatile
    private var currentSnapshot: SkyblockStateSnapshot = SkyblockStateSnapshot()
    @Volatile
    var liveBlockLookup: ((BlockPos3i) -> String?)? = null
    @Volatile
    var liveRaycastLookup: ((Double, Boolean) -> BlockPos3i?)? = null
    @Volatile
    var liveChunkLoadedLookup: ((Int, Int) -> Boolean)? = null
    @Volatile
    var liveBlockStateLookup: ((BlockPos3i) -> BlockStateSnapshot?)? = null
    @Volatile
    var liveHighestYLookup: ((Int, Int, Int, Int, Set<String>) -> Int)? = null
    @Volatile
    var liveColumnIdsLookup: ((Int, Int, Int, Int) -> List<String>)? = null
    @Volatile
    var liveSkullUuidLookup: ((BlockPos3i) -> String?)? = null
    @Volatile
    var liveMapDataLookup: ((Int) -> MapDataSnapshot?)? = null
    @Volatile
    var liveHotbarMapDataLookup: ((Int) -> MapDataSnapshot?)? = null
    @Volatile
    var liveEntitiesInBoxLookup: ((Vec3d, Vec3d) -> List<EntitySnapshot>)? = null

    private val locationListeners = CopyOnWriteArrayList<(HypixelLocation) -> Unit>()
    private val partyListeners = CopyOnWriteArrayList<(PartyInfo) -> Unit>()
    private val chatListeners = CopyOnWriteArrayList<(ChatMessage) -> Unit>()
    private val worldChangeListeners = CopyOnWriteArrayList<() -> Unit>()
    private val serverTickListeners = CopyOnWriteArrayList<(Long) -> Unit>()
    private val blockChangeListeners = CopyOnWriteArrayList<(BlockChangeEvent) -> Unit>()
    private val mapDataListeners = CopyOnWriteArrayList<(MapDataSnapshot) -> Unit>()
    private val entityDeathListeners = CopyOnWriteArrayList<(EntityDeathEvent) -> Unit>()
    private val playerTeleportListeners = CopyOnWriteArrayList<(PlayerTeleportEvent) -> Unit>()
    private val entityMoveListeners = CopyOnWriteArrayList<(EntityMoveEvent) -> Unit>()

    fun updateSnapshot(newSnapshot: SkyblockStateSnapshot) {
        val previous = currentSnapshot
        currentSnapshot = newSnapshot
        if (previous.location != newSnapshot.location) {
            locationListeners.forEach { it(newSnapshot.location) }
        }
        if (previous.party != newSnapshot.party) {
            partyListeners.forEach { it(newSnapshot.party) }
        }
    }

    fun emitChat(message: ChatMessage) {
        chatListeners.forEach { it(message) }
    }

    fun emitWorldChange() {
        worldChangeListeners.forEach { it() }
    }

    fun emitServerTick(serverTick: Long) {
        serverTickListeners.forEach { it(serverTick) }
    }

    fun emitBlockChange(event: BlockChangeEvent) {
        blockChangeListeners.forEach { it(event) }
    }

    fun emitMapData(data: MapDataSnapshot) {
        mapDataListeners.forEach { it(data) }
    }

    fun emitEntityDeath(event: EntityDeathEvent) {
        entityDeathListeners.forEach { it(event) }
    }

    fun emitPlayerTeleport(event: PlayerTeleportEvent) {
        playerTeleportListeners.forEach { it(event) }
    }

    fun emitEntityMove(event: EntityMoveEvent) {
        entityMoveListeners.forEach { it(event) }
    }

    fun hasBlockChangeListeners(): Boolean = blockChangeListeners.isNotEmpty()

    fun hasChatListeners(): Boolean = chatListeners.isNotEmpty()

    fun hasMapDataListeners(): Boolean = mapDataListeners.isNotEmpty()

    fun hasEntityDeathListeners(): Boolean = entityDeathListeners.isNotEmpty()

    fun hasPlayerTeleportListeners(): Boolean = playerTeleportListeners.isNotEmpty()

    fun hasEntityMoveListeners(): Boolean = entityMoveListeners.isNotEmpty()

    override fun snapshot(): SkyblockStateSnapshot = currentSnapshot

    override fun blockAt(pos: BlockPos3i): String? =
        liveBlockLookup?.invoke(pos) ?: currentSnapshot.world.sampledBlocks[pos]

    override fun raycastBlock(maxDistance: Double, includeFluids: Boolean): BlockPos3i? =
        liveRaycastLookup?.invoke(maxDistance, includeFluids)

    override fun isChunkLoaded(blockX: Int, blockZ: Int): Boolean =
        liveChunkLoadedLookup?.invoke(blockX, blockZ) ?: true

    override fun blockStateAt(pos: BlockPos3i): BlockStateSnapshot? =
        liveBlockStateLookup?.invoke(pos) ?: super.blockStateAt(pos)

    override fun highestNonAirY(
        x: Int,
        z: Int,
        maxY: Int,
        minY: Int,
        ignoreBlockIds: Set<String>,
    ): Int = liveHighestYLookup?.invoke(x, z, maxY, minY, ignoreBlockIds) ?: 0

    override fun columnBlockIds(x: Int, z: Int, minY: Int, maxY: Int): List<String> =
        liveColumnIdsLookup?.invoke(x, z, minY, maxY) ?: emptyList()

    override fun skullOwnerUuidAt(pos: BlockPos3i): String? =
        liveSkullUuidLookup?.invoke(pos)

    override fun mapData(mapId: Int): MapDataSnapshot? =
        liveMapDataLookup?.invoke(mapId)

    override fun hotbarMapData(slotIndex: Int): MapDataSnapshot? =
        liveHotbarMapDataLookup?.invoke(slotIndex)

    override fun entitiesInBox(min: Vec3d, max: Vec3d): List<EntitySnapshot> =
        liveEntitiesInBoxLookup?.invoke(min, max) ?: super.entitiesInBox(min, max)

    override fun subscribeLocation(listener: (HypixelLocation) -> Unit): ResourceHandle =
        SimpleHandle("location-listener") { locationListeners.remove(listener) }.also { locationListeners.add(listener) }

    override fun subscribeParty(listener: (PartyInfo) -> Unit): ResourceHandle =
        SimpleHandle("party-listener") { partyListeners.remove(listener) }.also { partyListeners.add(listener) }

    override fun subscribeChat(listener: (ChatMessage) -> Unit): ResourceHandle =
        SimpleHandle("chat-listener") { chatListeners.remove(listener) }.also { chatListeners.add(listener) }

    override fun subscribeWorldChange(listener: () -> Unit): ResourceHandle =
        SimpleHandle("world-change-listener") { worldChangeListeners.remove(listener) }.also { worldChangeListeners.add(listener) }

    override fun subscribeServerTick(listener: (Long) -> Unit): ResourceHandle =
        SimpleHandle("server-tick-listener") { serverTickListeners.remove(listener) }.also { serverTickListeners.add(listener) }

    override fun subscribeBlockChange(listener: (BlockChangeEvent) -> Unit): ResourceHandle =
        SimpleHandle("block-change-listener") { blockChangeListeners.remove(listener) }.also { blockChangeListeners.add(listener) }

    override fun subscribeMapData(listener: (MapDataSnapshot) -> Unit): ResourceHandle =
        SimpleHandle("map-data-listener") { mapDataListeners.remove(listener) }.also { mapDataListeners.add(listener) }

    override fun subscribeEntityDeath(listener: (EntityDeathEvent) -> Unit): ResourceHandle =
        SimpleHandle("entity-death-listener") { entityDeathListeners.remove(listener) }.also { entityDeathListeners.add(listener) }

    override fun subscribePlayerTeleport(listener: (PlayerTeleportEvent) -> Unit): ResourceHandle =
        SimpleHandle("player-teleport-listener") { playerTeleportListeners.remove(listener) }.also { playerTeleportListeners.add(listener) }

    override fun subscribeEntityMove(listener: (EntityMoveEvent) -> Unit): ResourceHandle =
        SimpleHandle("entity-move-listener") { entityMoveListeners.remove(listener) }.also { entityMoveListeners.add(listener) }

    private class SimpleHandle(override val kind: String, private val onDispose: () -> Unit) : ResourceHandle {
        override val resourceId: String = "$kind-${System.nanoTime()}"
        @Volatile
        override var isDisposed: Boolean = false
        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                onDispose()
            }
        }
    }
}

/**
 * Central platform runtime orchestrating bytecode verification, isolated classloaders,
 * shared library wiring, permission enforcement, crash isolation, canonical slot provider switching,
 * shared HUD anchors, General UI Tint propagation, and hot reload.
 */
class PlatformRuntime(
    private val dataRoot: Path,
    private val provenanceVerifier: ProvenanceVerifier? = null,
    private val localChatSink: (String) -> Unit = {},
    private val outgoingChatSink: (String) -> Unit = {},
    private val clipboardReader: () -> String? = { null },
    private val clipboardWriter: (String) -> Unit = {},
    private val httpTransport: HttpTransport = JvmHttpTransport(),
    private val webSocketTransport: WebSocketTransport = JdkWebSocketTransport(),
    private val soundSink: (String, Float, Float) -> Unit = { _, _, _ -> },
    private val titleSink: (String, String, Int, Int, Int) -> Unit = { _, _, _, _, _ -> },
    private val actionBarSink: (String) -> Unit = {},
    private val richLocalChatSink: (String, String?, String?, String?) -> Unit = { text, _, _, _ -> localChatSink(text) },
) : ThemeTintProvider {

    val bytecodeVerifier = BytecodeSandboxVerifier()
    val skyblockDataHub = HostSkyblockDataHub()

    private val diagSeq = AtomicInteger(0)
    private val diagnosticEntries = CopyOnWriteArrayList<DiagnosticEntry>()
    private val asyncExecutor = HostScheduler.newDaemonExecutor()

    val boundary = FeatureBoundary(
        onFeatureTrip = { key, error, swept ->
            localChatSink("[Platform] ${key.featureId} paused due to ${error::class.simpleName} (swept $swept resources)")
        },
        onDiagnostic = { entry ->
            recordDiagnostic(entry)
        },
    )
    val hooks = HostHookDispatcher(boundary)

    private val loadedModules = linkedMapOf<String, LoadedModuleRecord>()
    private val featureContexts = ConcurrentHashMap<FeatureKey, RuntimeFeatureContext>()
    private val activeTickListeners = CopyOnWriteArrayList<Pair<FeatureKey, TickListener>>()
    private val activeHudWidgets = CopyOnWriteArrayList<RegisteredHudWidget>()
    private val activeWorldRenderers = CopyOnWriteArrayList<Pair<FeatureKey, RenderCallback3D>>()
    private val activeKeybinds = CopyOnWriteArrayList<RegisteredKeybind>()
    private val activeCommands = CopyOnWriteArrayList<RegisteredClientCommand>()
    private val activeThemeListeners = CopyOnWriteArrayList<Pair<FeatureKey, ThemeTintListener>>()
    private val activeSchedulers = ConcurrentHashMap<FeatureKey, HostScheduler>()

    private val profiles = linkedMapOf("M7" to ConfigProfile("M7"), "Default" to ConfigProfile("Default"))
    private val uiPreferences = linkedMapOf<String, String>()
    @Volatile
    var activeProfileName: String = "M7"
        private set

    @Volatile
    private var uiTintConfig: GeneralUiTintConfig = GeneralUiTintConfig()

    @Volatile
    private var uiThemeTokens: UiThemeTokens = uiTintConfig.toTokens()

    @Volatile
    var unsafeAlphaEnabled: Boolean = false

    @Volatile
    private var configDirty: Boolean = false

    @Volatile
    private var lastConfigSaveMs: Long = 0L

    init {
        loadConfigFromDisk()
    }

    val activeProfile: ConfigProfile
        get() = profiles.getOrPut(activeProfileName) { ConfigProfile(activeProfileName) }

    fun availableProfiles(): List<String> = profiles.keys.toList()

    fun getUiPreference(key: String): String? = synchronized(uiPreferences) { uiPreferences[key] }

    fun setUiPreference(key: String, value: String) {
        synchronized(uiPreferences) { uiPreferences[key] = value }
        markConfigDirty()
    }

    fun markConfigDirty() {
        configDirty = true
    }

    @Synchronized
    fun saveConfig(): Boolean {
        return try {
            val state = PersistedRaijinState(
                activeProfileName = activeProfileName,
                uiTint = uiTintConfig,
                profiles = LinkedHashMap(profiles),
                uiPreferences = synchronized(uiPreferences) { LinkedHashMap(uiPreferences) },
            )
            RaijinConfigStore.save(dataRoot, state)
            configDirty = false
            lastConfigSaveMs = System.currentTimeMillis()
            true
        } catch (t: Throwable) {
            recordDiagnostic(
                DiagnosticEntry(
                    id = diagSeq.incrementAndGet(),
                    kind = DiagnosticKind.INFO,
                    moduleId = "raijin-core",
                    featureId = null,
                    title = "Failed to save raijin-config.json",
                    detail = t.message ?: t::class.simpleName ?: "IO error",
                )
            )
            false
        }
    }

    @Synchronized
    private fun loadConfigFromDisk() {
        val loaded = RaijinConfigStore.load(dataRoot) { backupPath, err ->
            recordDiagnostic(
                DiagnosticEntry(
                    id = diagSeq.incrementAndGet(),
                    kind = DiagnosticKind.INFO,
                    moduleId = "raijin-core",
                    featureId = null,
                    title = "Recovered corrupt config (backed up to ${backupPath.fileName})",
                    detail = err.message ?: err::class.simpleName ?: "Malformed JSON",
                )
            )
        } ?: return

        profiles.clear()
        profiles.putAll(loaded.profiles)
        activeProfileName = loaded.activeProfileName
        uiTintConfig = loaded.uiTint
        uiThemeTokens = loaded.uiTint.toTokens()
        synchronized(uiPreferences) {
            uiPreferences.clear()
            uiPreferences.putAll(loaded.uiPreferences)
        }
    }

    @Synchronized
    fun switchProfile(profileName: String) {
        val targetName = profileName.trim().ifEmpty { return }
        if (targetName == activeProfileName && profiles.containsKey(targetName)) return
        val newProfile = profiles.computeIfAbsent(targetName) { ConfigProfile(targetName) }
        activeProfileName = targetName

        // Rebind live feature ConfigValues to target profile maps
        for ((key, ctx) in featureContexts) {
            val feature = loadedModules[key.moduleId]?.featuresById?.get(key.featureId)
            val newMap = newProfile.featureConfigs.getOrPut(key.toString()) {
                mutableMapOf<String, Any>().apply {
                    feature?.configSchema()?.fields?.forEach { field ->
                        val def = field.defaultValue
                        if (def != null && def != Unit) put(field.key, def)
                    }
                }
            }
            ctx.config.rebind(newMap)
        }

        // Reconcile enabled features only when target profile already has explicit saved feature choices
        if (newProfile.enabledFeatures.isNotEmpty() || newProfile.activeSlotProviders.isNotEmpty()) {
            for (mod in loadedModules.values.toList()) {
                for (fid in mod.featuresById.keys) {
                    val keyStr = FeatureKey(mod.manifest.id, fid).toString()
                    val shouldBeOn = keyStr in newProfile.enabledFeatures
                    val isOn = featureState(mod.manifest.id, fid) == LifecycleState.ENABLED
                    if (shouldBeOn && !isOn) {
                        enableFeature(mod.manifest.id, fid)
                    } else if (!shouldBeOn && isOn) {
                        disableFeature(mod.manifest.id, fid)
                    }
                }
            }
        }
        markConfigDirty()
    }

    override fun currentConfig(): GeneralUiTintConfig = uiTintConfig

    override fun currentTokens(): UiThemeTokens = uiThemeTokens

    fun updateUiTint(newConfig: GeneralUiTintConfig) {
        uiTintConfig = newConfig
        uiThemeTokens = newConfig.toTokens()
        markConfigDirty()
        for ((key, listener) in activeThemeListeners) {
            boundary.execute(key, "theme-changed") { listener.onThemeChanged(uiThemeTokens) }
        }
    }

    fun diagnostics(): List<DiagnosticEntry> = diagnosticEntries.toList()

    fun clearDiagnostics() = diagnosticEntries.clear()

    private fun recordDiagnostic(entry: DiagnosticEntry) {
        diagnosticEntries.add(entry)
        while (diagnosticEntries.size > 100) {
            diagnosticEntries.removeAt(0)
        }
    }

    fun loadedModules(): List<LoadedModuleRecord> = synchronized(loadedModules) { loadedModules.values.toList() }

    fun getModule(moduleId: String): LoadedModuleRecord? = synchronized(loadedModules) { loadedModules[moduleId] }

    fun classLoaderFor(moduleId: String): IsolatedModuleClassLoader? = getModule(moduleId)?.classLoader

    fun featureState(moduleId: String, featureId: String): LifecycleState =
        boundary.stateOf(FeatureKey(moduleId, featureId))

    fun featureHealthForModule(moduleId: String): List<FeatureHealthSnapshot> {
        val record = getModule(moduleId) ?: return emptyList()
        return record.featuresById.keys.map { fid -> boundary.healthSnapshot(FeatureKey(moduleId, fid)) }
    }

    /**
     * Loads (or reloads) a module archive (JAR or class directory) after provenance and ASM bytecode verification.
     * Local dev mode STILL enforces the bytecode sandbox and emits actionable diagnostics on violation.
     */
    @Synchronized
    fun loadModuleFromArchive(
        archivePath: Path,
        channel: ModuleChannel,
        attestation: ProvenanceAttestation? = null,
        commitSha: String = "localdev",
    ): ModuleLoadResult {
        val startNs = System.nanoTime()
        val manifest = runCatching { readManifestFromArchive(archivePath) }.getOrElse { err ->
            return ModuleLoadResult(false, null, elapsedMs(startNs), "Failed to read module.toml: ${err.message}")
        }

        // 1. Supply chain OIDC provenance verification for non-dev verified releases
        var verifiedCommit = commitSha
        if (channel == ModuleChannel.STANDARD_VERIFIED && provenanceVerifier != null) {
            val archiveBytes = Files.readAllBytes(archivePath)
            when (val prov = provenanceVerifier.verify(manifest, archiveBytes, attestation)) {
                is ProvenanceResult.Rejected -> {
                    return ModuleLoadResult(false, manifest.id, elapsedMs(startNs), "Provenance rejected (${prov.code}): ${prov.reason}")
                }
                is ProvenanceResult.Verified -> {
                    verifiedCommit = prov.shortCommitSha
                }
            }
        }

        // 2. Static ASM Bytecode Sandbox Verification (ALWAYS active for standard AND local dev!)
        if (channel != ModuleChannel.ALPHA_MIXIN) {
            val verification = bytecodeVerifier.verifyArchive(archivePath)
            if (!verification.passed) {
                for (v in verification.violations) {
                    recordDiagnostic(
                        DiagnosticEntry(
                            id = diagSeq.incrementAndGet(),
                            kind = DiagnosticKind.SANDBOX_VIOLATION,
                            moduleId = manifest.id,
                            featureId = null,
                            title = "${manifest.id} blocked by sandbox (${v.locationLabel})",
                            detail = "Forbidden API: ${v.forbiddenApi}",
                            suggestedFix = "Fix: ${v.suggestedFix}",
                        )
                    )
                }
                return ModuleLoadResult(
                    success = false,
                    moduleId = manifest.id,
                    durationMs = elapsedMs(startNs),
                    message = "Sandbox verifier rejected ${manifest.id}: ${verification.violations.first().forbiddenApi}",
                    sandboxViolations = verification.violations,
                )
            }
        }

        // 3. Validate shared library dependencies
        val bindings = mutableListOf<ExportedLibraryBinding>()
        for ((depId, requiredRange) in manifest.dependencies) {
            val dep = loadedModules[depId]
                ?: return ModuleLoadResult(false, manifest.id, elapsedMs(startNs), "Missing library dependency '$depId' ($requiredRange)")
            if (!requiredRange.matches(dep.manifest.version)) {
                return ModuleLoadResult(
                    false,
                    manifest.id,
                    elapsedMs(startNs),
                    "Dependency '$depId' version ${dep.manifest.version} does not match required $requiredRange",
                )
            }
            val depLoader = dep.classLoader
            if (depLoader != null && dep.manifest.exportedPackages.isNotEmpty()) {
                bindings.add(ExportedLibraryBinding(depId, dep.manifest.exportedPackages, depLoader))
            }
        }

        // Remember previously enabled features if hot-reloading an already loaded module
        val previouslyEnabled = loadedModules[manifest.id]?.let { existing ->
            existing.featuresById.keys.filter { fid ->
                val state = boundary.stateOf(FeatureKey(manifest.id, fid))
                state == LifecycleState.ENABLED || state == LifecycleState.CRASHED_PAUSED
            }
        }.orEmpty()

        if (loadedModules.containsKey(manifest.id)) {
            unloadModule(manifest.id)
        }

        // 4. Construct isolated child-first ClassLoader and instantiate module entrypoint
        val loader = IsolatedModuleClassLoader(
            moduleId = manifest.id,
            urls = arrayOf(archivePath.toUri().toURL()),
            hostParent = SkyblockModule::class.java.classLoader,
            libraryBindings = bindings,
        )

        val moduleInstance = try {
            val cls = loader.loadClass(manifest.entrypoint)
            cls.getDeclaredConstructor().newInstance() as SkyblockModule
        } catch (t: Throwable) {
            try {
                loader.close()
            } catch (_: Throwable) {
            }
            return ModuleLoadResult(false, manifest.id, elapsedMs(startNs), "Failed to instantiate entrypoint '${manifest.entrypoint}': ${t.message}")
        }

        val duration = elapsedMs(startNs)
        registerModuleInternal(
            manifest = manifest,
            instance = moduleInstance,
            channel = channel,
            archivePath = archivePath,
            classLoader = loader,
            commitSha = verifiedCommit,
            reloadDurationMs = duration,
        )

        // Restore previously enabled features on hot reload (resets crashed circuit breakers too!)
        for (fid in previouslyEnabled) {
            if (loadedModules[manifest.id]?.featuresById?.containsKey(fid) == true) {
                enableFeature(manifest.id, fid)
            }
        }

        if (previouslyEnabled.isNotEmpty()) {
            recordDiagnostic(
                DiagnosticEntry(
                    id = diagSeq.incrementAndGet(),
                    kind = DiagnosticKind.HOT_RELOAD,
                    moduleId = manifest.id,
                    featureId = null,
                    title = "Hot reloaded ${manifest.id} in ${duration}ms",
                    detail = "Restored ${previouslyEnabled.size} feature(s) with persisted config and fresh ClassLoader.",
                )
            )
        }

        return ModuleLoadResult(true, manifest.id, duration, "Loaded ${manifest.id} v${manifest.version} in ${duration}ms")
    }

    /**
     * Loads a batch of archives in dependency order (shared libraries first) with full per-module
     * fault isolation: a corrupt JAR, missing dependency, or cycle never prevents healthy sibling
     * modules from loading.
     */
    fun loadArchivesInOrder(
        archives: List<Pair<Path, ModuleChannel>>,
    ): List<ModuleLoadResult> {
        val results = mutableListOf<ModuleLoadResult>()
        val manifestMap = linkedMapOf<String, Pair<Path, ModuleChannel>>()
        val parsedManifests = mutableListOf<ModuleManifest>()

        for ((path, channel) in archives) {
            val parsed = runCatching { readManifestFromArchive(path) }
            if (parsed.isFailure) {
                val err = parsed.exceptionOrNull()
                val msg = "Failed to read module.toml from ${path.fileName}: ${err?.message ?: err?.javaClass?.simpleName}"
                recordDiagnostic(
                    DiagnosticEntry(
                        id = diagSeq.incrementAndGet(),
                        kind = DiagnosticKind.INFO,
                        moduleId = path.fileName.toString(),
                        featureId = null,
                        title = "Skipped invalid module archive ${path.fileName}",
                        detail = msg,
                    )
                )
                results.add(ModuleLoadResult(false, null, 0L, msg))
                continue
            }
            val manifest = parsed.getOrThrow()
            manifestMap[manifest.id] = path to channel
            parsedManifests.add(manifest)
        }

        val alreadyLoaded = synchronized(loadedModules) {
            loadedModules.mapValues { it.value.manifest.version }
        }
        val resolution = DependencyResolver.resolveLoadOrderPartitioned(parsedManifests, alreadyLoaded)

        for ((failedId, reason) in resolution.failures) {
            recordDiagnostic(
                DiagnosticEntry(
                    id = diagSeq.incrementAndGet(),
                    kind = DiagnosticKind.INFO,
                    moduleId = failedId,
                    featureId = null,
                    title = "Could not load $failedId (dependency error)",
                    detail = reason,
                    suggestedFix = "Install the required library dependency into config/skyblock-platform/modules/.",
                )
            )
            results.add(ModuleLoadResult(false, failedId, 0L, reason))
        }

        for (m in resolution.ordered) {
            val (path, channel) = manifestMap.getValue(m.id)
            results.add(loadModuleFromArchive(path, channel))
        }
        return results
    }

    /**
     * Registers an in-memory module instance (useful for core built-in features and unit tests).
     */
    @Synchronized
    fun registerInMemoryModule(
        module: SkyblockModule,
        channel: ModuleChannel = ModuleChannel.STANDARD_VERIFIED,
        permissions: PermissionManifest = PermissionManifest(),
        commitSha: String = "builtin",
        exportedPackages: List<String> = emptyList(),
    ) {
        val manifest = ModuleManifest(
            id = module.id,
            name = module.name,
            version = SemVer.parse(module.version),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/skyblock-platform/${module.id}",
            license = "MIT",
            entrypoint = module::class.java.name,
            exportedPackages = exportedPackages,
            permissions = permissions,
            features = module.features().map { it.descriptor },
        )
        registerModuleInternal(manifest, module, channel, null, null, commitSha, 0L)
    }

    private fun registerModuleInternal(
        manifest: ModuleManifest,
        instance: SkyblockModule,
        channel: ModuleChannel,
        archivePath: Path?,
        classLoader: IsolatedModuleClassLoader?,
        commitSha: String,
        reloadDurationMs: Long,
    ) {
        val modCtx = createModuleContext(manifest)
        instance.onLoad(modCtx)
        val features = instance.features().associateBy { it.descriptor.id }
        val record = LoadedModuleRecord(
            manifest = manifest,
            instance = instance,
            channel = channel,
            archivePath = archivePath,
            classLoader = classLoader,
            commitSha = commitSha,
            featuresById = features,
            lastReloadMs = reloadDurationMs,
        )
        loadedModules[manifest.id] = record

        for ((fid, feature) in features) {
            val key = FeatureKey(manifest.id, fid)
            val fCtx = createFeatureContext(manifest, feature)
            featureContexts[key] = fCtx
            boundary.setState(key, LifecycleState.LOADED)
            boundary.executeLifecycle(key, "onLoad") { feature.onLoad(fCtx) }
            boundary.setState(key, LifecycleState.DISABLED)
        }

        // Auto-restore features persisted as enabled in the active profile
        val persistedEnabled = activeProfile.enabledFeatures.toSet()
        for (fid in features.keys) {
            val keyStr = FeatureKey(manifest.id, fid).toString()
            if (keyStr in persistedEnabled) {
                enableFeature(manifest.id, fid)
            }
        }
    }

    @Synchronized
    fun unloadModule(moduleId: String) {
        val record = loadedModules.remove(moduleId) ?: return
        for (fid in record.featuresById.keys) {
            disableFeature(moduleId, fid)
            val key = FeatureKey(moduleId, fid)
            boundary.removeFeature(key)
            featureContexts.remove(key)
            activeSchedulers.remove(key)
        }
        try {
            record.instance.onUnload(createModuleContext(record.manifest))
        } catch (_: Throwable) {
        }
        try {
            record.classLoader?.close()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun enableFeature(moduleId: String, featureId: String): Boolean {
        val record = loadedModules[moduleId] ?: return false
        val feature = record.featuresById[featureId] ?: return false
        val key = FeatureKey(moduleId, featureId)

        // Enforce mutual exclusion on canonical feature slots
        val canonicalSlot = CanonicalSlots.find(featureId)
        if (canonicalSlot != null && canonicalSlot.mutuallyExclusive) {
            val previousProvider = activeProfile.activeSlotProviders[canonicalSlot.id]
            if (previousProvider != null && previousProvider != moduleId) {
                disableFeature(previousProvider, canonicalSlot.id)
            }
            activeProfile.activeSlotProviders[canonicalSlot.id] = moduleId
        }

        val ctx = featureContexts.getOrPut(key) { createFeatureContext(record.manifest, feature) }
        boundary.setState(key, LifecycleState.ENABLED)
        val ok = boundary.executeLifecycle(key, "onEnable") { feature.onEnable(ctx) }
        if (ok) {
            activeProfile.enabledFeatures.add(key.toString())
            markConfigDirty()
        }
        return ok
    }

    @Synchronized
    fun disableFeature(moduleId: String, featureId: String): Int {
        val record = loadedModules[moduleId] ?: return 0
        val feature = record.featuresById[featureId] ?: return 0
        val key = FeatureKey(moduleId, featureId)
        val ctx = featureContexts[key]
        if (ctx != null && boundary.stateOf(key) == LifecycleState.ENABLED) {
            try {
                feature.onDisable(ctx)
            } catch (_: Throwable) {
            }
        }
        val swept = boundary.trackerFor(key).sweepAll()
        boundary.setState(key, LifecycleState.DISABLED)
        activeProfile.enabledFeatures.remove(key.toString())
        markConfigDirty()
        return swept
    }

    @Synchronized
    fun toggleFeature(moduleId: String, featureId: String): Boolean {
        val state = featureState(moduleId, featureId)
        return if (state == LifecycleState.ENABLED) {
            disableFeature(moduleId, featureId)
            false
        } else {
            enableFeature(moduleId, featureId)
        }
    }

    @Synchronized
    fun enableWholePack(moduleId: String) {
        val record = loadedModules[moduleId] ?: return
        for (fid in record.featuresById.keys) {
            enableFeature(moduleId, fid)
        }
    }

    @Synchronized
    fun disableAllInPack(moduleId: String) {
        val record = loadedModules[moduleId] ?: return
        for (fid in record.featuresById.keys) {
            disableFeature(moduleId, fid)
        }
    }

    /**
     * Switches the active provider for a canonical feature slot while preserving shared HUD anchors.
     */
    @Synchronized
    fun switchCanonicalProvider(canonicalSlotId: String, newModuleId: String): Boolean {
        val resolvedSlot = CanonicalSlots.resolveCanonicalId(canonicalSlotId)
        val currentProvider = activeProfile.activeSlotProviders[resolvedSlot]
        if (currentProvider != null && currentProvider != newModuleId) {
            disableFeature(currentProvider, resolvedSlot)
        }
        for (mod in loadedModules.values) {
            if (mod.manifest.id != newModuleId &&
                mod.featuresById.containsKey(resolvedSlot) &&
                featureState(mod.manifest.id, resolvedSlot) == LifecycleState.ENABLED
            ) {
                disableFeature(mod.manifest.id, resolvedSlot)
            }
        }
        activeProfile.activeSlotProviders[resolvedSlot] = newModuleId
        return enableFeature(newModuleId, resolvedSlot)
    }

    fun activeProviderForSlot(canonicalSlotId: String): String? {
        val resolved = CanonicalSlots.resolveCanonicalId(canonicalSlotId)
        activeProfile.activeSlotProviders[resolved]?.let { return it }
        val candidates = loadedModules().filter { mod -> mod.featuresById.containsKey(resolved) }
        return candidates.firstOrNull { mod ->
            featureState(mod.manifest.id, resolved) == LifecycleState.ENABLED
        }?.manifest?.id ?: candidates.firstOrNull()?.manifest?.id
    }

    fun installedProvidersForSlot(canonicalSlotId: String): List<LoadedModuleRecord> {
        val resolved = CanonicalSlots.resolveCanonicalId(canonicalSlotId)
        return loadedModules().filter { it.featuresById.containsKey(resolved) }
    }

    @Synchronized
    fun retryCrashedFeature(moduleId: String, featureId: String): Boolean {
        val key = FeatureKey(moduleId, featureId)
        boundary.trackerFor(key).sweepAll()
        return enableFeature(moduleId, featureId)
    }

    fun setFeatureConfig(moduleId: String, featureId: String, configKey: String, value: Any) {
        val key = FeatureKey(moduleId, featureId)
        val ctx = featureContexts[key] ?: return
        ctx.config.set(configKey, value)
    }

    fun getFeatureConfig(moduleId: String, featureId: String): ConfigValues? =
        featureContexts[FeatureKey(moduleId, featureId)]?.config

    fun getFeatureSchema(moduleId: String, featureId: String): ConfigSchema =
        getModule(moduleId)?.featuresById?.get(featureId)?.configSchema() ?: ConfigSchema.EMPTY

    fun resetFeatureConfigKey(moduleId: String, featureId: String, configKey: String): Boolean {
        val field = getFeatureSchema(moduleId, featureId).field(configKey) ?: return false
        val def = field.defaultValue ?: return false
        if (def == Unit) return false
        val cfg = getFeatureConfig(moduleId, featureId) ?: return false
        cfg.set(configKey, def)
        return true
    }

    fun resetFeatureConfig(moduleId: String, featureId: String): Int {
        val schema = getFeatureSchema(moduleId, featureId)
        val cfg = getFeatureConfig(moduleId, featureId) ?: return 0
        var count = 0
        for (field in schema.fields) {
            val def = field.defaultValue
            if (def != null && def != Unit) {
                cfg.set(field.key, def)
                count++
            }
        }
        return count
    }

    // --- Shared HUD Anchors ---

    fun registeredHudWidgets(): List<RegisteredHudWidget> = activeHudWidgets.toList()

    fun hudAnchor(anchorKey: String): HudAnchor? = activeProfile.hudAnchors[anchorKey]

    fun updateHudAnchor(anchor: HudAnchor) {
        activeProfile.hudAnchors[anchor.anchorKey] = anchor
        markConfigDirty()
    }

    fun resetHudAnchor(anchorKey: String) {
        val widget = activeHudWidgets.firstOrNull { it.widget.anchorKey == anchorKey }?.widget ?: return
        activeProfile.hudAnchors[anchorKey] = HudAnchor(
            anchorKey = widget.anchorKey,
            x = widget.defaultX,
            y = widget.defaultY,
            scale = 1.0,
            visible = true,
            sharedCanonical = widget.sharedCanonical,
        )
        markConfigDirty()
    }

    // --- Host Tick, Render, Chat, and Keybind Dispatch ---

    fun tick(tickCount: Long) {
        for ((key, listener) in activeTickListeners) {
            boundary.execute(key, "tick") { listener.onTick(tickCount) }
        }
        for (scheduler in activeSchedulers.values) {
            scheduler.onHostTick()
        }
        if (configDirty && tickCount % 40L == 0L) {
            val now = System.currentTimeMillis()
            if (now - lastConfigSaveMs >= 1500L) {
                saveConfig()
            }
        }
    }

    fun renderHudWidgets(ctx: HudRenderContext2D, previewMode: Boolean = false) {
        for (entry in activeHudWidgets) {
            val anchor = activeProfile.hudAnchors.getOrPut(entry.widget.anchorKey) {
                HudAnchor(
                    anchorKey = entry.widget.anchorKey,
                    x = entry.widget.defaultX,
                    y = entry.widget.defaultY,
                    scale = 1.0,
                    visible = true,
                    sharedCanonical = entry.widget.sharedCanonical,
                )
            }
            if (!anchor.visible) continue
            val effective = if (ctx.viewportWidth > 0 && ctx.viewportHeight > 0) {
                anchor.clamped(
                    ctx.viewportWidth,
                    ctx.viewportHeight,
                    entry.widget.baseWidth.toDouble(),
                    entry.widget.baseHeight.toDouble(),
                )
            } else {
                anchor
            }
            boundary.execute(entry.key, "hud-render") {
                ctx.pushMatrix()
                ctx.translate(effective.x.toFloat(), effective.y.toFloat())
                ctx.scale(effective.scale.toFloat(), effective.scale.toFloat())
                entry.widget.render(ctx, previewMode)
                ctx.popMatrix()
            }
        }
    }

    fun renderWorldOverlays(ctx: WorldRenderContext3D) {
        for ((key, callback) in activeWorldRenderers) {
            boundary.execute(key, "world-render-3d") { callback.renderWorld(ctx) }
        }
    }

    fun dispatchIncomingChat(message: ChatMessage): ChatInterceptResult {
        skyblockDataHub.emitChat(message)
        return hooks.dispatchIncomingChat(message)
    }

    fun emitWorldChange() {
        skyblockDataHub.emitWorldChange()
    }

    fun emitServerTick(serverTick: Long) {
        skyblockDataHub.emitServerTick(serverTick)
    }

    fun emitBlockChange(event: BlockChangeEvent) {
        skyblockDataHub.emitBlockChange(event)
        hooks.dispatchBlockChange(event)
    }

    fun emitMapData(data: MapDataSnapshot) {
        skyblockDataHub.emitMapData(data)
    }

    fun emitEntityDeath(event: EntityDeathEvent) {
        skyblockDataHub.emitEntityDeath(event)
    }

    fun emitPlayerTeleport(event: PlayerTeleportEvent) {
        skyblockDataHub.emitPlayerTeleport(event)
    }

    fun emitEntityMove(event: EntityMoveEvent) {
        skyblockDataHub.emitEntityMove(event)
    }

    fun hasBlockChangeListeners(): Boolean =
        skyblockDataHub.hasBlockChangeListeners() || hooks.hasBlockChangeHooks()

    fun hasIncomingChatListeners(): Boolean =
        skyblockDataHub.hasChatListeners() || hooks.hasIncomingChatHooks()

    fun hasParticleHooks(): Boolean = hooks.hasParticleHooks()

    fun hasClientCommands(): Boolean = activeCommands.isNotEmpty()

    fun hasWorldRenderers(): Boolean = activeWorldRenderers.isNotEmpty()

    fun activeKeybinds(): List<RegisteredKeybind> = activeKeybinds.toList()

    fun dispatchClientCommand(rawCommandLine: String): Boolean {
        val trimmed = rawCommandLine.trim().removePrefix("/")
        if (trimmed.isEmpty()) return false
        val parts = trimmed.split(Regex("\\s+"))
        val root = parts.first().lowercase()
        val args = parts.drop(1)
        val cmd = activeCommands.firstOrNull { registered ->
            registered.name.equals(root, ignoreCase = true) ||
                registered.aliases.any { it.equals(root, ignoreCase = true) }
        } ?: return false
        boundary.execute(cmd.key, "command:/$root") { cmd.handler.execute(args) }
        return true
    }

    fun registeredClientCommands(): List<RegisteredClientCommand> = activeCommands.toList()

    fun dispatchKeybindPress(keyCode: Int) {
        for (kb in activeKeybinds) {
            if (kb.defaultKeyCode == keyCode) {
                boundary.execute(kb.key, "keybind:${kb.keybindId}") { kb.onPress() }
            }
        }
    }

    fun shutdown() {
        if (configDirty) {
            saveConfig()
        }
        loadedModules().map { it.manifest.id }.forEach { unloadModule(it) }
        asyncExecutor.shutdownNow()
    }

    private fun readManifestFromArchive(archivePath: Path): ModuleManifest {
        val text = if (Files.isDirectory(archivePath)) {
            val file = archivePath.resolve("module.toml")
            if (!Files.exists(file)) error("Missing module.toml in $archivePath")
            Files.readString(file, StandardCharsets.UTF_8)
        } else {
            JarFile(archivePath.toFile()).use { jar ->
                val entry = jar.getJarEntry("module.toml")
                    ?: error("Missing module.toml at root of archive $archivePath")
                jar.getInputStream(entry).readBytes().toString(StandardCharsets.UTF_8)
            }
        }
        return ModuleTomlParser.parse(text)
    }

    private fun createModuleContext(manifest: ModuleManifest): ModuleContext {
        val storage = ScopedStorageImpl(manifest.id, dataRoot.resolve("modules").resolve(manifest.id))
        val http = DomainPinnedHttpClient(manifest.id, manifest.permissions, httpTransport)
        return object : ModuleContext {
            override val moduleId: String = manifest.id
            override val moduleVersion: String = manifest.version.toString()
            override val storage = storage
            override val http = http
            override val theme: ThemeTintProvider = this@PlatformRuntime
            override val skyblockData: SkyblockDataProvider = skyblockDataHub
            override fun logInfo(message: String) = localChatSink("[${manifest.id}] $message")
            override fun logWarn(message: String) = localChatSink("[${manifest.id} WARN] $message")
            override fun logError(message: String, cause: Throwable?) =
                localChatSink("[${manifest.id} ERROR] $message ${cause?.message ?: ""}".trim())
        }
    }

    private fun createFeatureContext(manifest: ModuleManifest, feature: SkyblockFeature): RuntimeFeatureContext {
        val key = FeatureKey(manifest.id, feature.descriptor.id)
        val tracker = boundary.trackerFor(key)
        val storage = ScopedStorageImpl(manifest.id, dataRoot.resolve("modules").resolve(manifest.id))
        val http = DomainPinnedHttpClient(manifest.id, manifest.permissions, httpTransport)
        val webSocket = DomainPinnedWebSocketClient(manifest.id, manifest.permissions, tracker, webSocketTransport)
        val chat = TieredChatGateway(
            moduleId = manifest.id,
            permissions = manifest.permissions,
            localSink = localChatSink,
            richLocalSink = richLocalChatSink,
            outgoingSink = outgoingChatSink,
            titleSink = titleSink,
            actionBarSink = actionBarSink,
        )
        val sound = HostSoundGateway(soundSink)
        val clipboard = ScopedClipboardImpl(manifest.id, manifest.permissions, clipboardReader, clipboardWriter)
        val scheduler = HostScheduler(boundary, key, tracker, asyncExecutor)
        activeSchedulers[key] = scheduler

        val configMap = activeProfile.featureConfigs.getOrPut(key.toString()) {
            mutableMapOf<String, Any>().apply {
                for (field in feature.configSchema().fields) {
                    val def = field.defaultValue
                    if (def != null && def != Unit) put(field.key, def)
                }
            }
        }
        val configValues = ProfileBackedConfigValues(configMap) { markConfigDirty() }

        return RuntimeFeatureContext(
            moduleId = manifest.id,
            featureId = feature.descriptor.id,
            config = configValues,
            storage = storage,
            http = http,
            webSocket = webSocket,
            chat = chat,
            sound = sound,
            clipboard = clipboard,
            scheduler = scheduler,
            hooks = hooks.registryFor(key, tracker),
            skyblockData = skyblockDataHub,
            theme = this,
            tracker = tracker,
            key = key,
        )
    }

    private inner class RuntimeFeatureContext(
        override val moduleId: String,
        override val featureId: String,
        override val config: ProfileBackedConfigValues,
        override val storage: ScopedStorageImpl,
        override val http: DomainPinnedHttpClient,
        override val webSocket: WebSocketApi,
        override val chat: TieredChatGateway,
        override val sound: SoundApi,
        override val clipboard: ScopedClipboardImpl,
        override val scheduler: HostScheduler,
        override val hooks: HookRegistry,
        override val skyblockData: SkyblockDataProvider,
        override val theme: ThemeTintProvider,
        private val tracker: FeatureResourceTracker,
        private val key: FeatureKey,
    ) : FeatureContext {

        override fun registerHudWidget(widget: HudWidget): ResourceHandle {
            val reg = RegisteredHudWidget(key, widget)
            activeHudWidgets.add(reg)
            // Seed anchor only if not already positioned by player (preserves shared canonical anchors!)
            activeProfile.hudAnchors.putIfAbsent(
                widget.anchorKey,
                HudAnchor(
                    anchorKey = widget.anchorKey,
                    x = widget.defaultX,
                    y = widget.defaultY,
                    scale = 1.0,
                    visible = true,
                    sharedCanonical = widget.sharedCanonical,
                ),
            )
            return tracker.track("hud-widget:${widget.anchorKey}") {
                activeHudWidgets.remove(reg)
            }
        }

        override fun registerWorldRenderer(renderer: RenderCallback3D): ResourceHandle {
            val pair = key to renderer
            activeWorldRenderers.add(pair)
            return tracker.track("world-renderer-3d") {
                activeWorldRenderers.remove(pair)
            }
        }

        override fun registerKeybind(
            keybindId: String,
            displayName: String,
            defaultKeyCode: Int,
            onPress: KeybindCallback,
        ): KeybindHandle {
            val reg = RegisteredKeybind(key, keybindId, displayName, defaultKeyCode) { onPress.onPress() }
            activeKeybinds.add(reg)
            val h = tracker.track("keybind:$keybindId") { activeKeybinds.remove(reg) }
            return object : KeybindHandle {
                override val keybindId: String = keybindId
                override val defaultKeyCode: Int = defaultKeyCode
                override val resourceId: String = h.resourceId
                override val kind: String = h.kind
                override val isDisposed: Boolean get() = h.isDisposed
                override fun dispose() = h.dispose()
            }
        }

        override fun registerCommand(
            name: String,
            aliases: List<String>,
            handler: ClientCommandHandler,
        ): ResourceHandle {
            val reg = RegisteredClientCommand(key, name.removePrefix("/"), aliases.map { it.removePrefix("/") }, handler)
            activeCommands.add(reg)
            return tracker.track("command:${reg.name}") { activeCommands.remove(reg) }
        }

        override fun onTick(listener: TickListener): ResourceHandle {
            val pair = key to listener
            activeTickListeners.add(pair)
            return tracker.track("tick-listener") { activeTickListeners.remove(pair) }
        }

        override fun onConfigChanged(listener: ConfigChangeListener): ResourceHandle {
            config.addListener(listener)
            return tracker.track("config-listener") { config.removeListener(listener) }
        }

        override fun onThemeChanged(listener: ThemeTintListener): ResourceHandle {
            val pair = key to listener
            activeThemeListeners.add(pair)
            return tracker.track("theme-listener") { activeThemeListeners.remove(pair) }
        }

        override fun trackResource(kind: String, cleanup: CleanupCallback): ResourceHandle =
            tracker.track(kind) { cleanup.cleanup() }

        override fun logInfo(message: String) = localChatSink("[$featureId] $message")
        override fun logWarn(message: String) = localChatSink("[$featureId WARN] $message")
    }

    private class ProfileBackedConfigValues(
        @Volatile private var backing: MutableMap<String, Any>,
        private val onMutate: () -> Unit = {},
    ) : ConfigValues {
        private val listeners = CopyOnWriteArrayList<ConfigChangeListener>()

        fun rebind(newBacking: MutableMap<String, Any>) {
            backing = newBacking
        }

        fun addListener(listener: ConfigChangeListener) = listeners.add(listener)
        fun removeListener(listener: ConfigChangeListener) = listeners.remove(listener)

        override fun getBoolean(key: String, default: Boolean): Boolean =
            (backing[key] as? Boolean) ?: default

        override fun getDouble(key: String, default: Double): Double =
            (backing[key] as? Number)?.toDouble() ?: default

        override fun getString(key: String, default: String): String =
            (backing[key] as? String) ?: default

        override fun getColor(key: String, default: Int): Int =
            (backing[key] as? Number)?.toInt() ?: default

        override fun getKeybind(key: String, default: Int): Int =
            (backing[key] as? Number)?.toInt() ?: default

        override fun getStringSet(key: String, default: Set<String>): Set<String> {
            val raw = backing[key] ?: return default
            return when (raw) {
                is Set<*> -> raw.filterIsInstance<String>().toSet()
                is Collection<*> -> raw.filterIsInstance<String>().toSet()
                else -> default
            }
        }

        override fun getStringList(key: String, default: List<String>): List<String> {
            val raw = backing[key] ?: return default
            return when (raw) {
                is List<*> -> raw.filterIsInstance<String>()
                is Collection<*> -> raw.filterIsInstance<String>().toList()
                else -> default
            }
        }

        override fun getRange(key: String, default: DoubleRangeValue): DoubleRangeValue =
            (backing[key] as? DoubleRangeValue) ?: default

        override fun set(key: String, value: Any) {
            backing[key] = value
            onMutate()
            listeners.forEach { it.onChanged(key, value) }
        }

        override fun snapshot(): Map<String, Any> = backing.toMap()
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L
}
