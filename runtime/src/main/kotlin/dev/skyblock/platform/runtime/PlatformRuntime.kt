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
import dev.skyblock.platform.sdk.EntityCustomNameUpdateEvent
import dev.skyblock.platform.sdk.EntityDeathEvent
import dev.skyblock.platform.sdk.EntityEquipmentUpdateEvent
import dev.skyblock.platform.sdk.EntityLeaveWorldEvent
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
import dev.skyblock.platform.sdk.KeybindField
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
    val moduleContext: ModuleContext? = null,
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
    @Volatile
    var liveLineOfSightLookup: ((Vec3d, Vec3d) -> Boolean)? = null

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
    private val entityCustomNameListeners = CopyOnWriteArrayList<(EntityCustomNameUpdateEvent) -> Unit>()
    private val entityEquipmentListeners = CopyOnWriteArrayList<(EntityEquipmentUpdateEvent) -> Unit>()
    private val entityLeaveWorldListeners = CopyOnWriteArrayList<(EntityLeaveWorldEvent) -> Unit>()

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

    fun emitEntityCustomNameUpdate(event: EntityCustomNameUpdateEvent) {
        entityCustomNameListeners.forEach { it(event) }
    }

    fun emitEntityEquipmentUpdate(event: EntityEquipmentUpdateEvent) {
        entityEquipmentListeners.forEach { it(event) }
    }

    fun emitEntityLeaveWorld(event: EntityLeaveWorldEvent) {
        entityLeaveWorldListeners.forEach { it(event) }
    }

    fun hasBlockChangeListeners(): Boolean = blockChangeListeners.isNotEmpty()

    fun hasChatListeners(): Boolean = chatListeners.isNotEmpty()

    fun hasMapDataListeners(): Boolean = mapDataListeners.isNotEmpty()

    fun hasEntityDeathListeners(): Boolean = entityDeathListeners.isNotEmpty()

    fun hasPlayerTeleportListeners(): Boolean = playerTeleportListeners.isNotEmpty()

    fun hasEntityMoveListeners(): Boolean = entityMoveListeners.isNotEmpty()

    fun hasEntityCustomNameListeners(): Boolean = entityCustomNameListeners.isNotEmpty()

    fun hasEntityEquipmentListeners(): Boolean = entityEquipmentListeners.isNotEmpty()

    fun hasEntityLeaveWorldListeners(): Boolean = entityLeaveWorldListeners.isNotEmpty()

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

    override fun hasLineOfSight(from: Vec3d, to: Vec3d): Boolean =
        liveLineOfSightLookup?.invoke(from, to) ?: true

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

    override fun subscribeEntityCustomNameUpdate(listener: (EntityCustomNameUpdateEvent) -> Unit): ResourceHandle =
        SimpleHandle("entity-name-listener") { entityCustomNameListeners.remove(listener) }.also { entityCustomNameListeners.add(listener) }

    override fun subscribeEntityEquipmentUpdate(listener: (EntityEquipmentUpdateEvent) -> Unit): ResourceHandle =
        SimpleHandle("entity-equipment-listener") { entityEquipmentListeners.remove(listener) }.also { entityEquipmentListeners.add(listener) }

    override fun subscribeEntityLeaveWorld(listener: (EntityLeaveWorldEvent) -> Unit): ResourceHandle =
        SimpleHandle("entity-leave-listener") { entityLeaveWorldListeners.remove(listener) }.also { entityLeaveWorldListeners.add(listener) }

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
    private val mainThreadExecutor: ((() -> Unit) -> Unit)? = null,
) : ThemeTintProvider {

    val bytecodeVerifier = BytecodeSandboxVerifier()
    val skyblockDataHub = HostSkyblockDataHub()

    private val diagSeq = AtomicInteger(0)
    private val diagnosticEntries = CopyOnWriteArrayList<DiagnosticEntry>()
    private val asyncExecutor = HostScheduler.newDaemonExecutor()
    private val moduleAsyncPermits = ConcurrentHashMap<String, java.util.concurrent.Semaphore>()
    private val modulePendingAsyncCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val moduleStorages = ConcurrentHashMap<String, ScopedStorageImpl>()
    private val pendingMainThreadFutures = ConcurrentHashMap.newKeySet<java.util.concurrent.CompletableFuture<*>>()
    @Volatile
    private var shuttingDown: Boolean = false
    private val configWriterExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "raijin-config-writer").apply { isDaemon = true }
    }
    private val configSaveLock = Any()
    private val configWriteLock = Any()
    private val configMutationSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private var configSaveSeq: Long = 0L
    private var lastQueuedMutationSeq: Long = 0L
    private var lastWrittenSaveSeq: Long = 0L
    @Volatile
    private var lastWrittenMutationSeq: Long = 0L
    private val moduleTrackers = ConcurrentHashMap<String, FeatureResourceTracker>()
    private val featureMultiKeybindsSeen = ConcurrentHashMap<FeatureKey, Boolean>()

    @Volatile
    var configReadOnlyFutureSchema: Boolean = false
        private set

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

    private val profiles = linkedMapOf(
        RaijinConfigStore.DEFAULT_PROFILE_NAME to RaijinConfigStore.newThreadSafeProfile(RaijinConfigStore.DEFAULT_PROFILE_NAME),
        "M7" to RaijinConfigStore.newThreadSafeProfile("M7"),
    )
    private val uiPreferences = linkedMapOf<String, String>()
    @Volatile
    var activeProfileName: String = RaijinConfigStore.DEFAULT_PROFILE_NAME
        private set

    @Volatile
    var loadedFromExistingConfig: Boolean = false
        private set

    @Volatile
    var onConfigOrProfileMutated: (() -> Unit)? = null

    fun <T> runOnMainThreadBlocking(timeoutSeconds: Long = 10L, block: () -> T): T {
        if (shuttingDown) throw IllegalStateException("PlatformRuntime is shutting down")
        val exec = mainThreadExecutor ?: return block()
        val future = java.util.concurrent.CompletableFuture<T>()
        pendingMainThreadFutures.add(future)
        try {
            exec {
                if (shuttingDown || future.isCancelled) {
                    future.cancel(true)
                    return@exec
                }
                try {
                    future.complete(block())
                } catch (t: Throwable) {
                    future.completeExceptionally(t)
                }
            }
            return future.get(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
            if (!future.isDone) {
                future.cancel(true)
            }
            pendingMainThreadFutures.remove(future)
        }
    }

    @Volatile
    private var uiTintConfig: GeneralUiTintConfig = GeneralUiTintConfig()

    @Volatile
    private var uiThemeTokens: UiThemeTokens = uiTintConfig.toTokens()

    @Volatile
    var unsafeAlphaEnabled: Boolean = false

    @Volatile
    private var lastConfigSaveMs: Long = 0L

    init {
        loadConfigFromDisk()
    }

    val activeProfile: ConfigProfile
        get() = synchronized(profiles) {
            profiles.getOrPut(activeProfileName) { RaijinConfigStore.newThreadSafeProfile(activeProfileName) }
        }

    fun availableProfiles(): List<String> = synchronized(profiles) { profiles.keys.toList() }

    @Synchronized
    fun createProfile(profileName: String, copyFromCurrent: Boolean = false): Boolean {
        val clean = profileName.trim()
        if (clean.isEmpty() || clean.lowercase() in RESERVED_PROFILE_NAMES) return false
        synchronized(profiles) {
            if (profiles.keys.any { it.equals(clean, ignoreCase = true) }) return false
            profiles[clean] = if (copyFromCurrent) {
                RaijinConfigStore.snapshotProfile(activeProfile).copy(name = clean)
            } else {
                RaijinConfigStore.newThreadSafeProfile(clean)
            }
            if (copyFromCurrent) {
                synchronized(uiPreferences) {
                    val srcStylePrefix = "$HUD_STYLE_PREFIX$activeProfileName."
                    val dstStylePrefix = "$HUD_STYLE_PREFIX$clean."
                    val copiedStyles = uiPreferences.entries
                        .filter { it.key.startsWith(srcStylePrefix) }
                        .map { it.key.removePrefix(srcStylePrefix) to it.value }
                    for ((styleKey, encoded) in copiedStyles) {
                        uiPreferences["$dstStylePrefix$styleKey"] = encoded
                    }
                }
            }
        }
        markConfigDirty()
        return true
    }

    @Synchronized
    fun deleteProfile(profileName: String): Boolean {
        val clean = profileName.trim()
        if (clean.isEmpty() || clean.equals(RaijinConfigStore.DEFAULT_PROFILE_NAME, ignoreCase = true)) return false
        val actualKey: String
        val remaining = synchronized(profiles) {
            actualKey = profiles.keys.firstOrNull { it.equals(clean, ignoreCase = true) } ?: return false
            if (profiles.size <= 1) return false
            profiles.remove(actualKey)
            profiles.keys.first()
        }
        synchronized(uiPreferences) {
            uiPreferences.remove("$PROFILE_AUTO_AREAS_PREFIX$actualKey")
            val relPrefix = "$HUD_REL_ANCHOR_PREFIX$actualKey."
            uiPreferences.keys.removeIf { it.startsWith(relPrefix) }
            val stylePrefix = "$HUD_STYLE_PREFIX$actualKey."
            uiPreferences.keys.removeIf { it.startsWith(stylePrefix) }
        }
        if (activeProfileName == actualKey) {
            switchProfile(remaining)
        }
        markConfigDirty()
        return true
    }

    @Synchronized
    fun renameProfile(oldName: String, newName: String): Boolean {
        val cleanOld = oldName.trim()
        val cleanNew = newName.trim()
        if (cleanOld.isEmpty() || cleanNew.isEmpty()) return false
        if (cleanOld.equals(RaijinConfigStore.DEFAULT_PROFILE_NAME, ignoreCase = true)) return false
        if (cleanNew.lowercase() in RESERVED_PROFILE_NAMES) return false
        synchronized(profiles) {
            val actualOld = profiles.keys.firstOrNull { it.equals(cleanOld, ignoreCase = true) } ?: return false
            if (profiles.keys.any { it.equals(cleanNew, ignoreCase = true) && it != actualOld }) return false
            val existing = profiles.remove(actualOld) ?: return false
            val renamed = existing.copy(name = cleanNew)
            profiles[cleanNew] = renamed
            if (activeProfileName == actualOld) {
                activeProfileName = cleanNew
            }
            synchronized(uiPreferences) {
                val areas = uiPreferences.remove("$PROFILE_AUTO_AREAS_PREFIX$actualOld")
                if (areas != null) uiPreferences["$PROFILE_AUTO_AREAS_PREFIX$cleanNew"] = areas
                val oldRelPrefix = "$HUD_REL_ANCHOR_PREFIX$actualOld."
                val newRelPrefix = "$HUD_REL_ANCHOR_PREFIX$cleanNew."
                val migrated = uiPreferences.entries
                    .filter { it.key.startsWith(oldRelPrefix) }
                    .map { it.key.removePrefix(oldRelPrefix) to it.value }
                uiPreferences.keys.removeIf { it.startsWith(oldRelPrefix) }
                for ((anchorKey, encoded) in migrated) {
                    uiPreferences["$newRelPrefix$anchorKey"] = encoded
                }
                val oldStylePrefix = "$HUD_STYLE_PREFIX$actualOld."
                val newStylePrefix = "$HUD_STYLE_PREFIX$cleanNew."
                val migratedStyles = uiPreferences.entries
                    .filter { it.key.startsWith(oldStylePrefix) }
                    .map { it.key.removePrefix(oldStylePrefix) to it.value }
                uiPreferences.keys.removeIf { it.startsWith(oldStylePrefix) }
                for ((styleKey, encoded) in migratedStyles) {
                    uiPreferences["$newStylePrefix$styleKey"] = encoded
                }
            }
        }
        markConfigDirty()
        return true
    }

    @Synchronized
    fun duplicateProfile(sourceName: String, targetName: String): Boolean {
        val cleanSrc = sourceName.trim()
        val cleanTarget = targetName.trim()
        if (cleanSrc.isEmpty() || cleanTarget.isEmpty() || cleanTarget.lowercase() in RESERVED_PROFILE_NAMES) return false
        synchronized(profiles) {
            val actualSrc = profiles.keys.firstOrNull { it.equals(cleanSrc, ignoreCase = true) } ?: return false
            if (profiles.keys.any { it.equals(cleanTarget, ignoreCase = true) }) return false
            val src = profiles[actualSrc] ?: return false
            profiles[cleanTarget] = RaijinConfigStore.snapshotProfile(src).copy(name = cleanTarget)
            synchronized(uiPreferences) {
                val srcRelPrefix = "$HUD_REL_ANCHOR_PREFIX$actualSrc."
                val dstRelPrefix = "$HUD_REL_ANCHOR_PREFIX$cleanTarget."
                val copied = uiPreferences.entries
                    .filter { it.key.startsWith(srcRelPrefix) }
                    .map { it.key.removePrefix(srcRelPrefix) to it.value }
                for ((anchorKey, encoded) in copied) {
                    uiPreferences["$dstRelPrefix$anchorKey"] = encoded
                }
                val srcStylePrefix = "$HUD_STYLE_PREFIX$actualSrc."
                val dstStylePrefix = "$HUD_STYLE_PREFIX$cleanTarget."
                val copiedStyles = uiPreferences.entries
                    .filter { it.key.startsWith(srcStylePrefix) }
                    .map { it.key.removePrefix(srcStylePrefix) to it.value }
                for ((styleKey, encoded) in copiedStyles) {
                    uiPreferences["$dstStylePrefix$styleKey"] = encoded
                }
            }
        }
        markConfigDirty()
        return true
    }

    fun nextAvailableImportedProfileName(base: String = "Imported"): String {
        val existing = availableProfiles()
        var idx = 1
        while (true) {
            val candidate = "$base $idx"
            if (existing.none { it.equals(candidate, ignoreCase = true) }) return candidate
            idx++
        }
    }

    fun profileEnabledCount(profileName: String): Int = synchronized(profiles) {
        val actual = profiles.keys.firstOrNull { it.equals(profileName, ignoreCase = true) } ?: return@synchronized 0
        profiles[actual]?.enabledFeatures?.size ?: 0
    }

    fun exportProfileShareCode(profileName: String = activeProfileName): String? {
        val triple = synchronized(profiles) {
            val actual = profiles.keys.firstOrNull { it.equals(profileName, ignoreCase = true) } ?: return@synchronized null
            val snap = profiles[actual]?.let { RaijinConfigStore.snapshotProfile(it) } ?: return@synchronized null
            val relPrefix = "$HUD_REL_ANCHOR_PREFIX$actual."
            val stylePrefix = "$HUD_STYLE_PREFIX$actual."
            val (rels, styles) = synchronized(uiPreferences) {
                val r = uiPreferences.entries
                    .filter { it.key.startsWith(relPrefix) }
                    .associate { it.key.removePrefix(relPrefix) to it.value }
                val s = uiPreferences.entries
                    .filter { it.key.startsWith(stylePrefix) }
                    .associate { it.key.removePrefix(stylePrefix) to it.value }
                r to s
            }
            Triple(snap, rels, styles)
        } ?: return null
        val json = RaijinConfigStore.serializeProfileJson(triple.first, triple.second, triple.third)
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(baos).use { gz ->
            gz.write(json.toByteArray(StandardCharsets.UTF_8))
        }
        val b64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(baos.toByteArray())
        return "$SHARE_CODE_PREFIX$b64"
    }

    @Synchronized
    fun importProfileShareCode(
        shareCode: String,
        targetProfileName: String,
        allowOverwrite: Boolean = false,
    ): Result<String> {
        val trimmed = shareCode.trim()
        if (!trimmed.startsWith(SHARE_CODE_PREFIX)) {
            return Result.failure(IllegalArgumentException("Invalid share code (expected $SHARE_CODE_PREFIX...)"))
        }
        val cleanName = targetProfileName.trim()
        if (cleanName.isEmpty() || cleanName.lowercase() in RESERVED_PROFILE_NAMES) {
            return Result.failure(IllegalArgumentException("Invalid target profile name"))
        }
        if (!allowOverwrite) {
            val exists = synchronized(profiles) {
                profiles.keys.any { it.equals(cleanName, ignoreCase = true) }
            }
            if (exists) {
                return Result.failure(IllegalArgumentException("Profile '$cleanName' already exists"))
            }
        }
        return runCatching {
            val encoded = trimmed.removePrefix(SHARE_CODE_PREFIX)
            if (encoded.length > MAX_SHARE_CODE_CHARS) {
                throw IllegalArgumentException("Share code exceeds maximum size")
            }
            val compressed = java.util.Base64.getUrlDecoder().decode(encoded)
            val jsonBytes = java.util.zip.GZIPInputStream(java.io.ByteArrayInputStream(compressed)).use { gz ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val n = gz.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_SHARE_JSON_BYTES) {
                        throw IllegalArgumentException("Decoded profile exceeds maximum size")
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            val (decoded, relAnchors, hudStyles) = RaijinConfigStore.deserializeProfileWithMetadata(
                cleanName,
                String(jsonBytes, StandardCharsets.UTF_8),
            )
            val finalName: String
            synchronized(profiles) {
                finalName = profiles.keys.firstOrNull { it.equals(cleanName, ignoreCase = true) } ?: cleanName
                profiles[finalName] = decoded.copy(name = finalName)
                synchronized(uiPreferences) {
                    val relPrefix = "$HUD_REL_ANCHOR_PREFIX$finalName."
                    uiPreferences.keys.removeIf { it.startsWith(relPrefix) }
                    for ((anchorKey, relValue) in relAnchors) {
                        uiPreferences["$relPrefix$anchorKey"] = relValue
                    }
                    val stylePrefix = "$HUD_STYLE_PREFIX$finalName."
                    uiPreferences.keys.removeIf { it.startsWith(stylePrefix) }
                    for ((styleKey, styleValue) in hudStyles) {
                        uiPreferences["$stylePrefix$styleKey"] = styleValue
                    }
                }
            }
            if (finalName == activeProfileName) {
                // Force rebind & two-pass reconciliation
                activeProfileName = ""
            }
            switchProfile(finalName)
            markConfigDirty()
            finalName
        }
    }

    fun getProfileAutoAreas(profileName: String): Set<String> {
        val raw = getUiPreference("$PROFILE_AUTO_AREAS_PREFIX$profileName") ?: return emptySet()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun setProfileAutoAreas(profileName: String, areas: Set<String>) {
        val cleaned = areas.map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString(",")
        synchronized(uiPreferences) {
            if (cleaned.isEmpty()) {
                uiPreferences.remove("$PROFILE_AUTO_AREAS_PREFIX$profileName")
            } else {
                uiPreferences["$PROFILE_AUTO_AREAS_PREFIX$profileName"] = cleaned
            }
        }
        markConfigDirty()
    }

    fun applyAutoProfileForArea(areaName: String, mapName: String = ""): String? {
        val candidates = canonicalAreaAliases(areaName, mapName)
        if (candidates.isEmpty()) return null
        val match = availableProfiles().firstOrNull { name ->
            getProfileAutoAreas(name).any { tag ->
                candidates.any { cand -> tag.equals(cand, ignoreCase = true) }
            }
        } ?: return null
        if (!match.equals(activeProfileName, ignoreCase = true)) {
            switchProfile(match)
            return match
        }
        return null
    }

    fun favoriteFeatures(): Set<String> {
        val raw = getUiPreference(FAVORITES_PREF_KEY) ?: return emptySet()
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun isFavoriteFeature(moduleId: String, featureId: String): Boolean =
        FeatureKey(moduleId, featureId).toString() in favoriteFeatures()

    fun toggleFavoriteFeature(moduleId: String, featureId: String): Boolean {
        val key = FeatureKey(moduleId, featureId).toString()
        val next = favoriteFeatures().toMutableSet()
        val nowFav = if (key in next) {
            next.remove(key)
            false
        } else {
            next.add(key)
            true
        }
        setUiPreference(FAVORITES_PREF_KEY, next.sorted().joinToString("\n"))
        return nowFav
    }

    fun getUiPreference(key: String): String? = synchronized(uiPreferences) { uiPreferences[key] }

    fun setUiPreference(key: String, value: String) {
        synchronized(uiPreferences) { uiPreferences[key] = value }
        markConfigDirty()
    }

    fun removeUiPreference(key: String) {
        val removed = synchronized(uiPreferences) { uiPreferences.remove(key) != null }
        if (removed) markConfigDirty()
    }

    fun markConfigDirty() {
        configMutationSeq.incrementAndGet()
        onConfigOrProfileMutated?.invoke()
    }

    private fun capturePersistedStateSnapshot(): PersistedRaijinState {
        val profileSnapshots = synchronized(profiles) {
            LinkedHashMap<String, ConfigProfile>().apply {
                for ((k, p) in profiles) {
                    put(k, RaijinConfigStore.snapshotProfile(p))
                }
            }
        }
        return PersistedRaijinState(
            activeProfileName = activeProfileName,
            uiTint = uiTintConfig,
            profiles = profileSnapshots,
            uiPreferences = synchronized(uiPreferences) { LinkedHashMap(uiPreferences) },
        )
    }

    private fun writePersistedState(state: PersistedRaijinState): Boolean {
        return try {
            RaijinConfigStore.save(dataRoot, state)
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

    private fun writePersistedStateGuarded(seq: Long, snapshotMutationSeq: Long, state: PersistedRaijinState): Boolean {
        if (configReadOnlyFutureSchema) return false
        synchronized(configWriteLock) {
            if (seq < lastWrittenSaveSeq) {
                // Newer snapshot already hit disk; skip stale overwrite
                return true
            }
            val ok = writePersistedState(state)
            if (ok) {
                lastWrittenSaveSeq = seq
                if (snapshotMutationSeq > lastWrittenMutationSeq) {
                    lastWrittenMutationSeq = snapshotMutationSeq
                }
            }
            return ok
        }
    }

    /**
     * Snapshots config synchronously under a serialized lock and offloads JSON encoding, disk write,
     * and `fsync` to a dedicated single-threaded background writer so the render/tick thread never stalls,
     * out-of-order snapshots never overwrite newer writes, and concurrent mutations during save never lose
     * pending writes.
     */
    fun saveConfigAsync() {
        if (configReadOnlyFutureSchema) return
        val seq: Long
        val snapshotMutation: Long
        val state: PersistedRaijinState
        synchronized(configSaveLock) {
            // Read mutation seq BEFORE capturing snapshot so any concurrent mutation increments past snapshotMutation
            snapshotMutation = configMutationSeq.get()
            seq = ++configSaveSeq
            state = capturePersistedStateSnapshot()
            lastQueuedMutationSeq = maxOf(lastQueuedMutationSeq, snapshotMutation)
            lastConfigSaveMs = System.currentTimeMillis()
            if (!configWriterExecutor.isShutdown) {
                try {
                    configWriterExecutor.execute {
                        if (!writePersistedStateGuarded(seq, snapshotMutation, state)) {
                            synchronized(configSaveLock) {
                                lastQueuedMutationSeq = lastWrittenMutationSeq
                            }
                        }
                    }
                    return
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    // Fall through to guarded sync write during shutdown
                }
            }
        }
        if (!writePersistedStateGuarded(seq, snapshotMutation, state)) {
            synchronized(configSaveLock) {
                lastQueuedMutationSeq = lastWrittenMutationSeq
            }
        }
    }

    fun saveConfig(): Boolean {
        if (configReadOnlyFutureSchema) return false
        val seq: Long
        val snapshotMutation: Long
        val state: PersistedRaijinState
        synchronized(configSaveLock) {
            snapshotMutation = configMutationSeq.get()
            seq = ++configSaveSeq
            state = capturePersistedStateSnapshot()
            lastQueuedMutationSeq = maxOf(lastQueuedMutationSeq, snapshotMutation)
        }
        val ok = writePersistedStateGuarded(seq, snapshotMutation, state)
        if (!ok) {
            synchronized(configSaveLock) {
                lastQueuedMutationSeq = lastWrittenMutationSeq
            }
        }
        return ok
    }

    @Synchronized
    private fun loadConfigFromDisk() {
        val outcome = RaijinConfigStore.loadWithOutcome(dataRoot) { backupPath, err ->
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
        }
        if (outcome.unsupportedFutureSchemaVersion != null) {
            configReadOnlyFutureSchema = true
            recordDiagnostic(
                DiagnosticEntry(
                    id = diagSeq.incrementAndGet(),
                    kind = DiagnosticKind.INFO,
                    moduleId = "raijin-core",
                    featureId = null,
                    title = "Newer raijin-config.json schema (v${outcome.unsupportedFutureSchemaVersion})",
                    detail = "Running in read-only config mode to avoid overwriting your newer Raijin config.",
                )
            )
            return
        }
        val loaded = outcome.state ?: return

        synchronized(profiles) {
            profiles.clear()
            profiles.putAll(loaded.profiles)
        }
        activeProfileName = loaded.activeProfileName
        loadedFromExistingConfig = true
        uiTintConfig = loaded.uiTint
        uiThemeTokens = loaded.uiTint.toTokens()
        synchronized(uiPreferences) {
            uiPreferences.clear()
            uiPreferences.putAll(loaded.uiPreferences)
        }
    }

    @Synchronized
    fun switchProfile(profileName: String) {
        val rawName = profileName.trim().ifEmpty { return }
        val resolvedName: String
        val newProfile = synchronized(profiles) {
            resolvedName = profiles.keys.firstOrNull { it.equals(rawName, ignoreCase = true) } ?: rawName
            if (resolvedName == activeProfileName && profiles.containsKey(resolvedName)) return
            profiles.computeIfAbsent(resolvedName) { RaijinConfigStore.newThreadSafeProfile(resolvedName) }
        }
        activeProfileName = resolvedName

        // Rebind live feature ConfigValues to target profile maps and notify changed keys
        for ((key, ctx) in featureContexts) {
            val feature = getModule(key.moduleId)?.featuresById?.get(key.featureId)
            val newMap = newProfile.featureConfigs.computeIfAbsent(key.toString()) {
                ConcurrentHashMap<String, Any>().apply {
                    feature?.configSchema()?.fields?.forEach { field ->
                        val def = field.defaultValue
                        if (def != null && def != Unit) put(field.key, def)
                    }
                }
            }
            ctx.config.rebind(newMap)
        }

        // Reconcile enabled features in TWO passes: disable outgoing features first so mutually
        // exclusive canonical providers are NEVER simultaneously enabled during a profile switch!
        val modsSnapshot = loadedModules()
        for (mod in modsSnapshot) {
            for (fid in mod.featuresById.keys) {
                val keyStr = FeatureKey(mod.manifest.id, fid).toString()
                val shouldBeOn = keyStr in newProfile.enabledFeatures
                val isOn = featureState(mod.manifest.id, fid) == LifecycleState.ENABLED
                if (!shouldBeOn && isOn) {
                    disableFeature(mod.manifest.id, fid)
                }
            }
        }
        for (mod in modsSnapshot) {
            for (fid in mod.featuresById.keys) {
                val keyStr = FeatureKey(mod.manifest.id, fid).toString()
                val shouldBeOn = keyStr in newProfile.enabledFeatures
                val isOn = featureState(mod.manifest.id, fid) == LifecycleState.ENABLED
                if (shouldBeOn && !isOn) {
                    enableFeature(mod.manifest.id, fid)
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
            val verification = try {
                bytecodeVerifier.verifyArchive(archivePath)
            } catch (t: Throwable) {
                val msg = "Malformed class bytecode in ${manifest.id}: ${t.message ?: t::class.simpleName}"
                recordDiagnostic(
                    DiagnosticEntry(
                        id = diagSeq.incrementAndGet(),
                        kind = DiagnosticKind.SANDBOX_VIOLATION,
                        moduleId = manifest.id,
                        featureId = null,
                        title = "${manifest.id} rejected (corrupt bytecode)",
                        detail = msg,
                    )
                )
                return ModuleLoadResult(false, manifest.id, elapsedMs(startNs), msg)
            }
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
            val dep = getModule(depId)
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

        // 4. ATOMIC HOT-RELOAD STAGING: construct isolated ClassLoader, instantiate entrypoint,
        // and validate features BEFORE unloading the previously healthy revision.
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

        val stagedFeatures = try {
            moduleInstance.features()
        } catch (t: Throwable) {
            try {
                loader.close()
            } catch (_: Throwable) {
            }
            return ModuleLoadResult(
                false,
                manifest.id,
                elapsedMs(startNs),
                "Failed to enumerate features for '${manifest.id}': ${t.message ?: t::class.simpleName}",
            )
        }

        // Stage moduleInstance.onLoad BEFORE unloading the previous healthy revision so an onLoad
        // failure preserves the currently running module with zero outage gap.
        val stagedTracker = FeatureResourceTracker(FeatureKey(manifest.id, "_module"))
        val stagedModCtx = createModuleContext(manifest, stagedTracker)
        try {
            moduleInstance.onLoad(stagedModCtx)
        } catch (t: Throwable) {
            stagedTracker.sweepAll()
            try {
                loader.close()
            } catch (_: Throwable) {
            }
            recordDiagnostic(
                DiagnosticEntry(
                    id = diagSeq.incrementAndGet(),
                    kind = DiagnosticKind.INFO,
                    moduleId = manifest.id,
                    featureId = null,
                    title = "Failed to load ${manifest.id} (${t::class.simpleName})",
                    detail = t.message ?: "Unhandled exception in module onLoad",
                )
            )
            return ModuleLoadResult(
                false,
                manifest.id,
                elapsedMs(startNs),
                "Module '${manifest.id}' failed during onLoad: ${t.message ?: t::class.simpleName}",
            )
        }

        // Remember previously enabled features if hot-reloading an already loaded module
        val existingRecord = getModule(manifest.id)
        val previouslyEnabled = existingRecord?.let { existing ->
            existing.featuresById.keys.filter { fid ->
                val state = boundary.stateOf(FeatureKey(manifest.id, fid))
                state == LifecycleState.ENABLED || state == LifecycleState.CRASHED_PAUSED
            }
        }.orEmpty()

        val isReload = existingRecord != null
        if (isReload) {
            unloadModuleInternal(manifest.id, preserveEnabledState = true)
        }
        moduleTrackers[manifest.id] = stagedTracker

        val duration = elapsedMs(startNs)
        val registered = try {
            registerModuleInternal(
                manifest = manifest,
                instance = moduleInstance,
                channel = channel,
                archivePath = archivePath,
                classLoader = loader,
                commitSha = verifiedCommit,
                reloadDurationMs = duration,
                skipAutoEnable = isReload,
                precomputedFeatures = stagedFeatures,
                preloadedModuleContext = stagedModCtx,
            )
            true
        } catch (t: Throwable) {
            rollbackFailedModuleRegistration(manifest.id, loader)
            recordDiagnostic(
                DiagnosticEntry(
                    id = diagSeq.incrementAndGet(),
                    kind = DiagnosticKind.INFO,
                    moduleId = manifest.id,
                    featureId = null,
                    title = "Failed to load ${manifest.id} (${t::class.simpleName})",
                    detail = t.message ?: "Unhandled exception in module registration",
                )
            )
            return ModuleLoadResult(
                false,
                manifest.id,
                elapsedMs(startNs),
                "Module '${manifest.id}' failed during registration: ${t.message ?: t::class.simpleName}",
            )
        }

        // Restore previously enabled features on hot reload (runs onEnable at most once per feature)
        if (registered && isReload) {
            val persisted = activeProfile.enabledFeatures.toSet()
            val toRestore = linkedSetOf<String>()
            toRestore.addAll(previouslyEnabled)
            val reloadedRecord = getModule(manifest.id)
            reloadedRecord?.featuresById?.keys?.forEach { fid ->
                if (FeatureKey(manifest.id, fid).toString() in persisted) {
                    toRestore.add(fid)
                }
            }
            for (fid in toRestore) {
                if (reloadedRecord?.featuresById?.containsKey(fid) == true) {
                    enableFeature(manifest.id, fid)
                }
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
                    suggestedFix = "Install the required library dependency into config/raijin/modules/.",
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
        val featureList = module.features()
        val manifest = ModuleManifest(
            id = module.id,
            name = module.name,
            version = SemVer.parse(module.version),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/itsCelsas/${module.id}",
            license = "MIT",
            entrypoint = module::class.java.name,
            exportedPackages = exportedPackages,
            permissions = permissions,
            features = featureList.map { it.descriptor },
        )
        val hadExisting = getModule(manifest.id) != null
        try {
            registerModuleInternal(manifest, module, channel, null, null, commitSha, 0L, precomputedFeatures = featureList)
        } catch (t: Throwable) {
            if (!hadExisting) {
                rollbackFailedModuleRegistration(manifest.id, null)
            }
            throw t
        }
    }

    private fun rollbackFailedModuleRegistration(moduleId: String, loader: IsolatedModuleClassLoader?) {
        val partial = synchronized(loadedModules) { loadedModules.remove(moduleId) }
        partial?.featuresById?.keys?.forEach { fid ->
            val fKey = FeatureKey(moduleId, fid)
            boundary.removeFeature(fKey)
            featureContexts.remove(fKey)
            activeSchedulers.remove(fKey)
            featureMultiKeybindsSeen.remove(fKey)
        }
        featureContexts.keys.filter { it.moduleId == moduleId }.forEach { fKey ->
            boundary.removeFeature(fKey)
            featureContexts.remove(fKey)
            activeSchedulers.remove(fKey)
            featureMultiKeybindsSeen.remove(fKey)
        }
        moduleTrackers.remove(moduleId)?.sweepAll()
        if (loader != null) {
            try {
                loader.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun registerModuleInternal(
        manifest: ModuleManifest,
        instance: SkyblockModule,
        channel: ModuleChannel,
        archivePath: Path?,
        classLoader: IsolatedModuleClassLoader?,
        commitSha: String,
        reloadDurationMs: Long,
        skipAutoEnable: Boolean = false,
        precomputedFeatures: List<SkyblockFeature>? = null,
        preloadedModuleContext: ModuleContext? = null,
    ) {
        val modCtx = preloadedModuleContext ?: createModuleContext(manifest).also {
            instance.onLoad(it)
        }
        val features = (precomputedFeatures ?: instance.features()).associateBy { it.descriptor.id }
        val record = LoadedModuleRecord(
            manifest = manifest,
            instance = instance,
            channel = channel,
            archivePath = archivePath,
            classLoader = classLoader,
            commitSha = commitSha,
            featuresById = features,
            lastReloadMs = reloadDurationMs,
            moduleContext = modCtx,
        )
        synchronized(loadedModules) {
            loadedModules[manifest.id] = record
        }

        for ((fid, feature) in features) {
            val key = FeatureKey(manifest.id, fid)
            val fCtx = createFeatureContext(manifest, feature)
            featureContexts[key] = fCtx
            boundary.setState(key, LifecycleState.LOADED)
            boundary.executeLifecycle(key, "onLoad") { feature.onLoad(fCtx) }
            boundary.setState(key, LifecycleState.DISABLED)
        }

        if (!skipAutoEnable) {
            // Auto-restore features persisted as enabled in the active profile
            val persistedEnabled = activeProfile.enabledFeatures.toSet()
            for (fid in features.keys) {
                val keyStr = FeatureKey(manifest.id, fid).toString()
                if (keyStr in persistedEnabled) {
                    enableFeature(manifest.id, fid)
                }
            }
        }
    }

    @Synchronized
    fun unloadModule(moduleId: String) {
        unloadModuleInternal(moduleId, preserveEnabledState = false)
    }

    private fun unloadModuleInternal(moduleId: String, preserveEnabledState: Boolean) {
        val record = getModule(moduleId) ?: return
        for (fid in record.featuresById.keys) {
            disableFeatureInternal(moduleId, fid, removeFromProfile = !preserveEnabledState)
            val key = FeatureKey(moduleId, fid)
            boundary.removeFeature(key)
            featureContexts.remove(key)
            activeSchedulers.remove(key)
            featureMultiKeybindsSeen.remove(key)
        }
        moduleTrackers.remove(moduleId)?.sweepAll()
        synchronized(loadedModules) {
            loadedModules.remove(moduleId)
        }
        if (!preserveEnabledState) {
            synchronized(profiles) {
                for (profile in profiles.values) {
                    profile.activeSlotProviders.entries.removeIf { it.value == moduleId }
                }
            }
            moduleAsyncPermits.remove(moduleId)
            modulePendingAsyncCounts.remove(moduleId)
            moduleStorages.remove(moduleId)
        }
        try {
            record.instance.onUnload(record.moduleContext ?: createModuleContext(record.manifest))
        } catch (_: Throwable) {
        }
        try {
            record.classLoader?.close()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun enableFeature(moduleId: String, featureId: String): Boolean {
        val record = getModule(moduleId) ?: return false
        val feature = record.featuresById[featureId] ?: return false
        val key = FeatureKey(moduleId, featureId)
        if (boundary.stateOf(key) == LifecycleState.ENABLED) {
            return true
        }

        // Enforce mutual exclusion on canonical feature slots
        val canonicalSlot = CanonicalSlots.find(featureId)
        var previousProvider: String? = null
        var previousWasEnabled = false
        if (canonicalSlot != null && canonicalSlot.mutuallyExclusive) {
            previousProvider = activeProfile.activeSlotProviders[canonicalSlot.id]
            if (previousProvider != null && previousProvider != moduleId) {
                previousWasEnabled = featureState(previousProvider, canonicalSlot.id) == LifecycleState.ENABLED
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
        } else if (canonicalSlot != null && canonicalSlot.mutuallyExclusive) {
            if (previousProvider != null && previousProvider != moduleId) {
                activeProfile.activeSlotProviders[canonicalSlot.id] = previousProvider
                if (previousWasEnabled) {
                    enableFeature(previousProvider, canonicalSlot.id)
                }
            } else {
                activeProfile.activeSlotProviders.remove(canonicalSlot.id, moduleId)
            }
        }
        return ok
    }

    @Synchronized
    fun disableFeature(moduleId: String, featureId: String): Int =
        disableFeatureInternal(moduleId, featureId, removeFromProfile = true)

    private fun disableFeatureInternal(moduleId: String, featureId: String, removeFromProfile: Boolean): Int {
        val record = getModule(moduleId) ?: return 0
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
        featureMultiKeybindsSeen.remove(key)
        boundary.setState(key, LifecycleState.DISABLED)
        if (removeFromProfile) {
            activeProfile.enabledFeatures.remove(key.toString())
            markConfigDirty()
        }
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
        val record = getModule(moduleId) ?: return
        for (fid in record.featuresById.keys) {
            enableFeature(moduleId, fid)
        }
    }

    @Synchronized
    fun disableAllInPack(moduleId: String) {
        val record = getModule(moduleId) ?: return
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
        for (mod in loadedModules()) {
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
        activeProfile.activeSlotProviders[resolved]?.let { savedModId ->
            if (getModule(savedModId)?.featuresById?.containsKey(resolved) == true) {
                return savedModId
            }
        }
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
        val cfg = getFeatureConfig(moduleId, featureId) ?: return false
        if (configKey == FEATURE_TOGGLE_KEYBIND_KEY) {
            cfg.set(FEATURE_TOGGLE_KEYBIND_KEY, UNSET_KEYBIND_SENTINEL)
            return true
        }
        val field = getFeatureSchema(moduleId, featureId).field(configKey) ?: return false
        val def = if (field is KeybindField) {
            normalizeLegacyKeybindDefault(field.label, field.defaultValue)
        } else {
            field.defaultValue
        } ?: return false
        if (def == Unit) return false
        cfg.set(configKey, def)
        return true
    }

    fun resetFeatureConfig(moduleId: String, featureId: String): Int {
        val schema = getFeatureSchema(moduleId, featureId)
        val cfg = getFeatureConfig(moduleId, featureId) ?: return 0
        var count = 0
        for (field in schema.fields) {
            val def = if (field is KeybindField) {
                normalizeLegacyKeybindDefault(field.label, field.defaultValue)
            } else {
                field.defaultValue
            }
            if (def != null && def != Unit) {
                cfg.set(field.key, def)
                count++
            }
        }
        if (cfg.getKeybind(FEATURE_TOGGLE_KEYBIND_KEY, UNSET_KEYBIND_SENTINEL) != UNSET_KEYBIND_SENTINEL) {
            cfg.set(FEATURE_TOGGLE_KEYBIND_KEY, UNSET_KEYBIND_SENTINEL)
            count++
        }
        return count
    }

    // --- Shared HUD Anchors ---

    fun registeredHudWidgets(): List<RegisteredHudWidget> = activeHudWidgets.toList()

    fun hasHudWidgets(): Boolean = activeHudWidgets.isNotEmpty()

    fun dispatchHudWidgetClick(
        screenX: Double,
        screenY: Double,
        button: Int,
        viewportWidth: Int,
        viewportHeight: Int,
    ): Boolean {
        if (activeHudWidgets.isEmpty()) return false
        val snapshot = activeHudWidgets.toList()
        for (i in snapshot.lastIndex downTo 0) {
            val entry = snapshot[i]
            val rawAnchor = activeProfile.hudAnchors[entry.widget.anchorKey] ?: HudAnchor(
                anchorKey = entry.widget.anchorKey,
                x = entry.widget.defaultX,
                y = entry.widget.defaultY,
                scale = 1.0,
                visible = true,
                sharedCanonical = entry.widget.sharedCanonical,
            )
            if (!rawAnchor.visible) continue
            val anchor = if (viewportWidth > 0 && viewportHeight > 0) {
                rawAnchor.clamped(
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                    widgetWidth = entry.widget.baseWidth.toDouble(),
                    widgetHeight = entry.widget.baseHeight.toDouble(),
                )
            } else {
                rawAnchor.copy(scale = rawAnchor.scale.coerceIn(0.5, 3.0))
            }
            val scaledW = entry.widget.baseWidth * anchor.scale
            val scaledH = entry.widget.baseHeight * anchor.scale
            if (scaledW <= 0.0 || scaledH <= 0.0) continue
            if (screenX < anchor.x || screenX > anchor.x + scaledW || screenY < anchor.y || screenY > anchor.y + scaledH) {
                continue
            }
            val localX = (screenX - anchor.x) / anchor.scale
            val localY = (screenY - anchor.y) / anchor.scale
            val handled = boundary.execute(entry.key, "hud-click") {
                entry.widget.onClick(localX, localY, button)
            } == true
            if (handled) return true
        }
        return false
    }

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
        removeUiPreference(relativeHudAnchorPrefKey(anchorKey))
        markConfigDirty()
    }

    fun relativeHudAnchorPrefKey(anchorKey: String): String = "hud.rel.$activeProfileName.$anchorKey"

    // --- Native HUD Font & Surface Style Options ---

    var globalUseRaijinHudFont: Boolean
        get() = getUiPreference(PREF_HUD_USE_RAIJIN_FONT) != "false"
        set(value) {
            setUiPreference(PREF_HUD_USE_RAIJIN_FONT, value.toString())
        }

    var globalInvisibleHudBackgrounds: Boolean
        get() = getUiPreference(PREF_HUD_INVISIBLE_BACKGROUNDS) == "true"
        set(value) {
            setUiPreference(PREF_HUD_INVISIBLE_BACKGROUNDS, value.toString())
        }

    var globalMapBorderOnInvisible: Boolean
        get() = getUiPreference(PREF_HUD_MAP_BORDER_ON_INVISIBLE) != "false"
        set(value) {
            setUiPreference(PREF_HUD_MAP_BORDER_ON_INVISIBLE, value.toString())
        }

    fun hudFontPrefKey(anchorKey: String): String = "$HUD_STYLE_PREFIX$activeProfileName.$anchorKey.font"

    fun hudSurfacePrefKey(anchorKey: String): String = "$HUD_STYLE_PREFIX$activeProfileName.$anchorKey.surface"

    fun hudFontMode(anchorKey: String): HudFontMode =
        HudFontMode.fromPref(getUiPreference(hudFontPrefKey(anchorKey)))

    fun setHudFontMode(anchorKey: String, mode: HudFontMode) {
        val key = hudFontPrefKey(anchorKey)
        if (mode == HudFontMode.GLOBAL) {
            removeUiPreference(key)
        } else {
            setUiPreference(key, mode.prefValue)
        }
    }

    fun hudSurfaceMode(anchorKey: String): HudSurfaceMode =
        HudSurfaceMode.fromPref(getUiPreference(hudSurfacePrefKey(anchorKey)))

    fun setHudSurfaceMode(anchorKey: String, mode: HudSurfaceMode) {
        val key = hudSurfacePrefKey(anchorKey)
        if (mode == HudSurfaceMode.GLOBAL) {
            removeUiPreference(key)
        } else {
            setUiPreference(key, mode.prefValue)
        }
    }

    fun resolveHudUseInterFont(anchorKey: String): Boolean = when (hudFontMode(anchorKey)) {
        HudFontMode.INTER -> true
        HudFontMode.PACK -> false
        HudFontMode.GLOBAL -> globalUseRaijinHudFont
    }

    fun resolveHudSurfaceMode(anchorKey: String, displayName: String): ResolvedHudSurfaceMode = when (hudSurfaceMode(anchorKey)) {
        HudSurfaceMode.CARD -> ResolvedHudSurfaceMode.CARD
        HudSurfaceMode.BORDER -> ResolvedHudSurfaceMode.BORDER
        HudSurfaceMode.INVISIBLE -> ResolvedHudSurfaceMode.INVISIBLE
        HudSurfaceMode.GLOBAL -> {
            if (!globalInvisibleHudBackgrounds) {
                ResolvedHudSurfaceMode.CARD
            } else if (globalMapBorderOnInvisible && HudStyleResolver.isMapHudWidget(anchorKey, displayName)) {
                ResolvedHudSurfaceMode.BORDER
            } else {
                ResolvedHudSurfaceMode.INVISIBLE
            }
        }
    }

    /**
     * Canonical HUD anchor resolution shared by both live [renderHudWidgets] and [HudEditorController],
     * guaranteeing pixel-for-pixel bounds parity across all GUI scales (1, 2, 3, 4) and 9-point relative anchors.
     */
    fun resolveEffectiveHudAnchor(
        entry: RegisteredHudWidget,
        viewportWidth: Int,
        viewportHeight: Int,
    ): HudAnchor {
        val raw = activeProfile.hudAnchors[entry.widget.anchorKey] ?: HudAnchor(
            anchorKey = entry.widget.anchorKey,
            x = entry.widget.defaultX,
            y = entry.widget.defaultY,
            scale = 1.0,
            visible = true,
            sharedCanonical = entry.widget.sharedCanonical,
        )
        val clampedScale = raw.scale.coerceIn(0.5, 3.0)
        if (viewportWidth <= 0 || viewportHeight <= 0) {
            return if (clampedScale != raw.scale) raw.copy(scale = clampedScale) else raw
        }
        val w = entry.widget.baseWidth * clampedScale
        val h = entry.widget.baseHeight * clampedScale
        var projectedX = raw.x
        var projectedY = raw.y
        val stored = getUiPreference(relativeHudAnchorPrefKey(raw.anchorKey))
        if (!stored.isNullOrBlank()) {
            val parts = stored.split(':')
            if (parts.size == 6) {
                val refW = parts[4].toIntOrNull()
                val refH = parts[5].toIntOrNull()
                val valX = parts[2].toDoubleOrNull()
                val valY = parts[3].toDoubleOrNull()
                if (refW != null && refH != null && valX != null && valY != null && (refW != viewportWidth || refH != viewportHeight)) {
                    projectedX = when (parts[0]) {
                        "R" -> viewportWidth - w - valX
                        "C" -> viewportWidth / 2.0 + valX - w / 2.0
                        else -> valX
                    }
                    projectedY = when (parts[1]) {
                        "B" -> viewportHeight - h - valY
                        "M" -> viewportHeight / 2.0 + valY - h / 2.0
                        else -> valY
                    }
                }
            }
        }
        val safePad = 4.0
        val maxX = (viewportWidth - w - safePad).coerceAtLeast(safePad)
        val maxY = (viewportHeight - h - safePad).coerceAtLeast(safePad)
        return raw.copy(
            x = projectedX.coerceIn(safePad, maxX),
            y = projectedY.coerceIn(safePad, maxY),
            scale = clampedScale,
        )
    }

    // --- Host Tick, Render, Chat, and Keybind Dispatch ---

    fun tick(tickCount: Long) {
        for ((key, listener) in activeTickListeners) {
            boundary.execute(key, "tick") { listener.onTick(tickCount) }
        }
        for (scheduler in activeSchedulers.values) {
            scheduler.onHostTick()
        }
        if (tickCount % 40L == 0L && hasUnqueuedConfigMutations()) {
            val now = System.currentTimeMillis()
            if (now - lastConfigSaveMs >= 1500L) {
                saveConfigAsync()
            }
        }
    }

    private fun hasUnqueuedConfigMutations(): Boolean = synchronized(configSaveLock) {
        !configReadOnlyFutureSchema && configMutationSeq.get() > lastQueuedMutationSeq
    }

    fun hasUnsavedConfigMutations(): Boolean =
        !configReadOnlyFutureSchema && configMutationSeq.get() > lastWrittenMutationSeq

    fun renderHudWidgets(ctx: HudRenderContext2D, previewMode: Boolean = false) {
        val styledCtx = ctx as? HudStyledRenderContext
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
            val effective = resolveEffectiveHudAnchor(entry, ctx.viewportWidth, ctx.viewportHeight)
            val useInter = resolveHudUseInterFont(entry.widget.anchorKey)
            val surfaceMode = resolveHudSurfaceMode(entry.widget.anchorKey, entry.widget.displayName)
            boundary.execute(entry.key, "hud-render") {
                ctx.pushMatrix()
                ctx.translate(effective.x.toFloat(), effective.y.toFloat())
                ctx.scale(effective.scale.toFloat(), effective.scale.toFloat())
                styledCtx?.beginHudWidgetStyle(
                    anchorKey = entry.widget.anchorKey,
                    displayName = entry.widget.displayName,
                    baseWidth = entry.widget.baseWidth,
                    baseHeight = entry.widget.baseHeight,
                    useInterFont = useInter,
                    surfaceMode = surfaceMode,
                )
                try {
                    entry.widget.render(ctx, previewMode)
                } finally {
                    styledCtx?.endHudWidgetStyle()
                    ctx.popMatrix()
                }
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

    fun emitEntityCustomNameUpdate(event: EntityCustomNameUpdateEvent) {
        skyblockDataHub.emitEntityCustomNameUpdate(event)
    }

    fun emitEntityEquipmentUpdate(event: EntityEquipmentUpdateEvent) {
        skyblockDataHub.emitEntityEquipmentUpdate(event)
    }

    fun emitEntityLeaveWorld(event: EntityLeaveWorldEvent) {
        skyblockDataHub.emitEntityLeaveWorld(event)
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

    fun resolveEffectiveKeybindCode(kb: RegisteredKeybind): Int {
        val cfg = getFeatureConfig(kb.key.moduleId, kb.key.featureId)
        val schema = getFeatureSchema(kb.key.moduleId, kb.key.featureId)
        val kbFields = schema.fields.filterIsInstance<KeybindField>()
        val exactMatch = kbFields.firstOrNull { it.key == kb.keybindId }
        val matchingField = if (exactMatch != null) {
            exactMatch
        } else {
            val multiSeen = featureMultiKeybindsSeen[kb.key] == true
            val featureRegisteredCount = activeKeybinds.count { it.key == kb.key }
            if (!multiSeen && featureRegisteredCount <= 1 && kbFields.size == 1) kbFields.first() else null
        }
        if (matchingField != null && cfg != null) {
            val canonicalDefault = normalizeLegacyKeybindDefault(matchingField.label, matchingField.defaultValue)
            return cfg.getKeybind(matchingField.key, canonicalDefault)
        }
        return kb.defaultKeyCode
    }

    fun resolveFeatureToggleKeyCode(moduleId: String, featureId: String): Int {
        // Inactive canonical providers must NEVER hijack default or toggle keybinds from the active provider
        val canonicalSlot = CanonicalSlots.find(featureId)
        if (canonicalSlot != null && activeProviderForSlot(canonicalSlot.id) != moduleId) {
            return -1
        }
        val cfg = getFeatureConfig(moduleId, featureId) ?: return -1
        val explicitToggle = cfg.getKeybind(FEATURE_TOGGLE_KEYBIND_KEY, UNSET_KEYBIND_SENTINEL)
        if (explicitToggle != UNSET_KEYBIND_SENTINEL) {
            return explicitToggle
        }
        val schema = getFeatureSchema(moduleId, featureId)
        // Features with explicit KeybindFields manage their own action binds; only fall back to descriptor defaultKeybind when none exist
        if (schema.fields.any { it is KeybindField }) {
            return -1
        }
        val defaultBind = getModule(moduleId)?.featuresById?.get(featureId)?.descriptor?.defaultKeybind
        return parseDefaultKeybindName(defaultBind)
    }

    /**
     * Collects all currently bound input codes across registered feature keybinds,
     * active-provider default keybinds, and universal feature-toggle keybinds
     * (`_raijin_toggle_keybind`), including negative encoded SDL3 mouse buttons.
     */
    fun activeEncodedKeybindCodes(): Set<Int> {
        val codes = linkedSetOf<Int>()
        for (kb in activeKeybinds) {
            val code = resolveEffectiveKeybindCode(kb)
            if (isBindableCode(code)) codes.add(code)
        }
        for (mod in loadedModules()) {
            for (fid in mod.featuresById.keys) {
                val toggleCode = resolveFeatureToggleKeyCode(mod.manifest.id, fid)
                if (isBindableCode(toggleCode)) codes.add(toggleCode)
            }
        }
        return codes
    }

    fun dispatchKeybindPress(keyCode: Int) {
        if (!isBindableCode(keyCode)) return
        val handledFeatures = hashSetOf<FeatureKey>()
        for (kb in activeKeybinds) {
            if (resolveEffectiveKeybindCode(kb) == keyCode) {
                handledFeatures.add(kb.key)
                boundary.execute(kb.key, "keybind:${kb.keybindId}") { kb.onPress() }
            }
        }
        // Snapshot toggle targets BEFORE mutating feature/provider state so one toggle cannot cascade into another
        val toggleTargets = mutableListOf<FeatureKey>()
        for (mod in loadedModules()) {
            for (fid in mod.featuresById.keys) {
                val fKey = FeatureKey(mod.manifest.id, fid)
                if (fKey in handledFeatures) continue
                if (resolveFeatureToggleKeyCode(mod.manifest.id, fid) == keyCode) {
                    toggleTargets.add(fKey)
                }
            }
        }
        for (target in toggleTargets) {
            toggleFeature(target.moduleId, target.featureId)
        }
    }

    private fun isBindableCode(code: Int): Boolean =
        code > 0 || (code in -108..-101)

    fun shutdown() {
        shuttingDown = true
        for (f in pendingMainThreadFutures.toList()) {
            f.cancel(true)
        }
        pendingMainThreadFutures.clear()
        synchronized(configSaveLock) {
            configWriterExecutor.shutdown()
        }
        try {
            configWriterExecutor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (hasUnsavedConfigMutations()) {
            saveConfig()
        }
        loadedModules().map { it.manifest.id }.forEach { unloadModule(it) }
        asyncExecutor.shutdownNow()
    }

    private fun readManifestFromArchive(archivePath: Path): ModuleManifest {
        val bytes = if (Files.isDirectory(archivePath)) {
            val file = archivePath.resolve("module.toml")
            if (!Files.exists(file)) error("Missing module.toml in $archivePath")
            val size = Files.size(file)
            if (size > MAX_MANIFEST_BYTES) {
                error("module.toml exceeds maximum allowed size ($size > $MAX_MANIFEST_BYTES bytes)")
            }
            Files.newInputStream(file).use { readBoundedBytes(it, MAX_MANIFEST_BYTES) }
        } else {
            JarFile(archivePath.toFile()).use { jar ->
                val entry = jar.getJarEntry("module.toml")
                    ?: error("Missing module.toml at root of archive $archivePath")
                if (entry.size > MAX_MANIFEST_BYTES) {
                    error("module.toml exceeds maximum allowed size (${entry.size} > $MAX_MANIFEST_BYTES bytes)")
                }
                jar.getInputStream(entry).use { readBoundedBytes(it, MAX_MANIFEST_BYTES) }
            }
        }
        return ModuleTomlParser.parse(String(bytes, StandardCharsets.UTF_8))
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                error("module.toml exceeds maximum allowed size ($maxBytes bytes)")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun storageForModule(moduleId: String): ScopedStorageImpl =
        moduleStorages.computeIfAbsent(moduleId) {
            ScopedStorageImpl(moduleId, dataRoot.resolve("modules").resolve(moduleId))
        }

    private fun createModuleContext(
        manifest: ModuleManifest,
        explicitTracker: FeatureResourceTracker? = null,
    ): ModuleContext {
        val storage = storageForModule(manifest.id)
        val http = DomainPinnedHttpClient(manifest.id, manifest.permissions, httpTransport)
        val modTracker = explicitTracker ?: moduleTrackers.computeIfAbsent(manifest.id) {
            FeatureResourceTracker(FeatureKey(manifest.id, "_module"))
        }
        val scopedData = ModuleScopedSkyblockDataProvider(skyblockDataHub, manifest.id, modTracker) { op, err ->
            recordDiagnostic(
                DiagnosticEntry(
                    id = diagSeq.incrementAndGet(),
                    kind = DiagnosticKind.INFO,
                    moduleId = manifest.id,
                    featureId = null,
                    title = "Module listener error ($op)",
                    detail = err.message ?: err::class.simpleName ?: "Unhandled exception",
                )
            )
        }
        return object : ModuleContext {
            override val moduleId: String = manifest.id
            override val moduleVersion: String = manifest.version.toString()
            override val storage = storage
            override val http = http
            override val theme: ThemeTintProvider = this@PlatformRuntime
            override val skyblockData: SkyblockDataProvider = scopedData
            override fun logInfo(message: String) = localChatSink("[${manifest.id}] $message")
            override fun logWarn(message: String) = localChatSink("[${manifest.id} WARN] $message")
            override fun logError(message: String, cause: Throwable?) =
                localChatSink("[${manifest.id} ERROR] $message ${cause?.message ?: ""}".trim())
        }
    }

    private fun createFeatureContext(manifest: ModuleManifest, feature: SkyblockFeature): RuntimeFeatureContext {
        val key = FeatureKey(manifest.id, feature.descriptor.id)
        val tracker = boundary.trackerFor(key)
        val storage = storageForModule(manifest.id)
        val http = DomainPinnedHttpClient(manifest.id, manifest.permissions, httpTransport)
        val webSocket = DomainPinnedWebSocketClient(
            moduleId = manifest.id,
            permissions = manifest.permissions,
            tracker = tracker,
            transport = webSocketTransport,
            callbackDispatcher = { op, block -> boundary.execute(key, op) { block() } },
        )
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
        val permits = moduleAsyncPermits.computeIfAbsent(manifest.id) {
            java.util.concurrent.Semaphore(HostScheduler.MAX_CONCURRENT_ASYNC_PER_MODULE)
        }
        val pendingCount = modulePendingAsyncCounts.computeIfAbsent(manifest.id) { AtomicInteger(0) }
        val scheduler = HostScheduler(
            boundary = boundary,
            featureKey = key,
            tracker = tracker,
            sharedAsyncPool = asyncExecutor,
            moduleAsyncPermits = permits,
            modulePendingAsyncCount = pendingCount,
            onAsyncRejected = { reason ->
                recordDiagnostic(
                    DiagnosticEntry(
                        id = diagSeq.incrementAndGet(),
                        kind = DiagnosticKind.INFO,
                        moduleId = manifest.id,
                        featureId = feature.descriptor.id,
                        title = "Async task dropped (${manifest.id})",
                        detail = reason,
                    )
                )
            },
        )
        activeSchedulers[key] = scheduler

        val schemaFields = feature.configSchema().fields
        val legacyKeybindMap = linkedMapOf<String, Pair<Int, Int>>()
        for (field in schemaFields) {
            if (field is KeybindField) {
                val canonical = normalizeLegacyKeybindDefault(field.label, field.defaultValue)
                if (canonical != field.defaultValue) {
                    legacyKeybindMap[field.key] = field.defaultValue to canonical
                }
            }
        }

        val configMap = activeProfile.featureConfigs.computeIfAbsent(key.toString()) {
            ConcurrentHashMap<String, Any>().apply {
                for (field in schemaFields) {
                    val def = if (field is KeybindField) {
                        normalizeLegacyKeybindDefault(field.label, field.defaultValue)
                    } else {
                        field.defaultValue
                    }
                    if (def != null && def != Unit) put(field.key, def)
                }
            }
        }
        // One-time migration of untouched legacy GLFW keybind defaults (e.g. L=76 -> 15, R=82 -> 21) into canonical SDL3 scancodes.
        // Marked per profile+feature so deliberate player binds to SDL3 Delete (76) or Up (82) are preserved across restarts.
        if (legacyKeybindMap.isNotEmpty()) {
            val migKey = "$LEGACY_KB_MIGRATED_PREFIX${activeProfileName}.$key"
            if (getUiPreference(migKey) == null) {
                for ((fieldKey, pair) in legacyKeybindMap) {
                    val cur = (configMap[fieldKey] as? Number)?.toInt()
                    if (cur == pair.first) {
                        configMap[fieldKey] = pair.second
                    }
                }
                setUiPreference(migKey, "1")
            }
        }
        val configValues = ProfileBackedConfigValues(
            backing = configMap,
            legacyKeybindDefaults = legacyKeybindMap,
            onMutate = { markConfigDirty() },
            dispatchChange = { listener, k, v ->
                boundary.execute(key, "config-changed:$k") { listener.onChanged(k, v) }
            },
        )
        val scopedData = FeatureScopedSkyblockDataProvider(skyblockDataHub, boundary, key, tracker)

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
            skyblockData = scopedData,
            theme = this,
            tracker = tracker,
            key = key,
        )
    }

    /**
     * Module-scoped [SkyblockDataProvider] wrapper for [ModuleContext.skyblockData] so module-level
     * subscriptions are automatically swept on module unload/reload and cannot crash host threads.
     */
    private class ModuleScopedSkyblockDataProvider(
        private val delegate: SkyblockDataProvider,
        private val moduleId: String,
        private val tracker: FeatureResourceTracker,
        private val onError: (String, Throwable) -> Unit,
    ) : SkyblockDataProvider by delegate {

        private inline fun safeRun(op: String, block: () -> Unit) {
            try {
                block()
            } catch (t: Throwable) {
                onError(op, t)
            }
        }

        override fun subscribeLocation(listener: (HypixelLocation) -> Unit): ResourceHandle {
            val raw = delegate.subscribeLocation { loc -> safeRun("module-data:location") { listener(loc) } }
            return tracker.track("module-data:$moduleId:location") { raw.dispose() }
        }

        override fun subscribeParty(listener: (PartyInfo) -> Unit): ResourceHandle {
            val raw = delegate.subscribeParty { party -> safeRun("module-data:party") { listener(party) } }
            return tracker.track("module-data:$moduleId:party") { raw.dispose() }
        }

        override fun subscribeChat(listener: (ChatMessage) -> Unit): ResourceHandle {
            val raw = delegate.subscribeChat { msg -> safeRun("module-data:chat") { listener(msg) } }
            return tracker.track("module-data:$moduleId:chat") { raw.dispose() }
        }

        override fun subscribeWorldChange(listener: () -> Unit): ResourceHandle {
            val raw = delegate.subscribeWorldChange { safeRun("module-data:world-change") { listener() } }
            return tracker.track("module-data:$moduleId:world-change") { raw.dispose() }
        }

        override fun subscribeServerTick(listener: (Long) -> Unit): ResourceHandle {
            val raw = delegate.subscribeServerTick { tick -> safeRun("module-data:server-tick") { listener(tick) } }
            return tracker.track("module-data:$moduleId:server-tick") { raw.dispose() }
        }

        override fun subscribeBlockChange(listener: (BlockChangeEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeBlockChange { ev -> safeRun("module-data:block-change") { listener(ev) } }
            return tracker.track("module-data:$moduleId:block-change") { raw.dispose() }
        }

        override fun subscribeMapData(listener: (MapDataSnapshot) -> Unit): ResourceHandle {
            val raw = delegate.subscribeMapData { data -> safeRun("module-data:map-data") { listener(data) } }
            return tracker.track("module-data:$moduleId:map-data") { raw.dispose() }
        }

        override fun subscribeEntityDeath(listener: (EntityDeathEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityDeath { ev -> safeRun("module-data:entity-death") { listener(ev) } }
            return tracker.track("module-data:$moduleId:entity-death") { raw.dispose() }
        }

        override fun subscribePlayerTeleport(listener: (PlayerTeleportEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribePlayerTeleport { ev -> safeRun("module-data:player-teleport") { listener(ev) } }
            return tracker.track("module-data:$moduleId:player-teleport") { raw.dispose() }
        }

        override fun subscribeEntityMove(listener: (EntityMoveEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityMove { ev -> safeRun("module-data:entity-move") { listener(ev) } }
            return tracker.track("module-data:$moduleId:entity-move") { raw.dispose() }
        }

        override fun subscribeEntityCustomNameUpdate(listener: (EntityCustomNameUpdateEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityCustomNameUpdate { ev -> safeRun("module-data:entity-name") { listener(ev) } }
            return tracker.track("module-data:$moduleId:entity-name") { raw.dispose() }
        }

        override fun subscribeEntityEquipmentUpdate(listener: (EntityEquipmentUpdateEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityEquipmentUpdate { ev -> safeRun("module-data:entity-equipment") { listener(ev) } }
            return tracker.track("module-data:$moduleId:entity-equipment") { raw.dispose() }
        }

        override fun subscribeEntityLeaveWorld(listener: (EntityLeaveWorldEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityLeaveWorld { ev -> safeRun("module-data:entity-leave") { listener(ev) } }
            return tracker.track("module-data:$moduleId:entity-leave") { raw.dispose() }
        }
    }

    /**
     * Per-feature [SkyblockDataProvider] wrapper that tracks every subscription inside
     * [FeatureResourceTracker] and executes every callback inside [FeatureBoundary] so
     * disabled/crashed/reloaded features never leak listeners or crash host threads.
     */
    private class FeatureScopedSkyblockDataProvider(
        private val delegate: SkyblockDataProvider,
        private val boundary: FeatureBoundary,
        private val key: FeatureKey,
        private val tracker: FeatureResourceTracker,
    ) : SkyblockDataProvider by delegate {

        override fun subscribeLocation(listener: (HypixelLocation) -> Unit): ResourceHandle {
            val raw = delegate.subscribeLocation { loc ->
                boundary.execute(key, "data:location") { listener(loc) }
            }
            return tracker.track("data-sub:location") { raw.dispose() }
        }

        override fun subscribeParty(listener: (PartyInfo) -> Unit): ResourceHandle {
            val raw = delegate.subscribeParty { party ->
                boundary.execute(key, "data:party") { listener(party) }
            }
            return tracker.track("data-sub:party") { raw.dispose() }
        }

        override fun subscribeChat(listener: (ChatMessage) -> Unit): ResourceHandle {
            val raw = delegate.subscribeChat { msg ->
                boundary.execute(key, "data:chat") { listener(msg) }
            }
            return tracker.track("data-sub:chat") { raw.dispose() }
        }

        override fun subscribeWorldChange(listener: () -> Unit): ResourceHandle {
            val raw = delegate.subscribeWorldChange {
                boundary.execute(key, "data:world-change") { listener() }
            }
            return tracker.track("data-sub:world-change") { raw.dispose() }
        }

        override fun subscribeServerTick(listener: (Long) -> Unit): ResourceHandle {
            val raw = delegate.subscribeServerTick { tick ->
                boundary.execute(key, "data:server-tick") { listener(tick) }
            }
            return tracker.track("data-sub:server-tick") { raw.dispose() }
        }

        override fun subscribeBlockChange(listener: (BlockChangeEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeBlockChange { ev ->
                boundary.execute(key, "data:block-change") { listener(ev) }
            }
            return tracker.track("data-sub:block-change") { raw.dispose() }
        }

        override fun subscribeMapData(listener: (MapDataSnapshot) -> Unit): ResourceHandle {
            val raw = delegate.subscribeMapData { data ->
                boundary.execute(key, "data:map-data") { listener(data) }
            }
            return tracker.track("data-sub:map-data") { raw.dispose() }
        }

        override fun subscribeEntityDeath(listener: (EntityDeathEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityDeath { ev ->
                boundary.execute(key, "data:entity-death") { listener(ev) }
            }
            return tracker.track("data-sub:entity-death") { raw.dispose() }
        }

        override fun subscribePlayerTeleport(listener: (PlayerTeleportEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribePlayerTeleport { ev ->
                boundary.execute(key, "data:player-teleport") { listener(ev) }
            }
            return tracker.track("data-sub:player-teleport") { raw.dispose() }
        }

        override fun subscribeEntityMove(listener: (EntityMoveEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityMove { ev ->
                boundary.execute(key, "data:entity-move") { listener(ev) }
            }
            return tracker.track("data-sub:entity-move") { raw.dispose() }
        }

        override fun subscribeEntityCustomNameUpdate(listener: (EntityCustomNameUpdateEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityCustomNameUpdate { ev ->
                boundary.execute(key, "data:entity-name") { listener(ev) }
            }
            return tracker.track("data-sub:entity-name") { raw.dispose() }
        }

        override fun subscribeEntityEquipmentUpdate(listener: (EntityEquipmentUpdateEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityEquipmentUpdate { ev ->
                boundary.execute(key, "data:entity-equipment") { listener(ev) }
            }
            return tracker.track("data-sub:entity-equipment") { raw.dispose() }
        }

        override fun subscribeEntityLeaveWorld(listener: (EntityLeaveWorldEvent) -> Unit): ResourceHandle {
            val raw = delegate.subscribeEntityLeaveWorld { ev ->
                boundary.execute(key, "data:entity-leave") { listener(ev) }
            }
            return tracker.track("data-sub:entity-leave") { raw.dispose() }
        }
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
            if (activeKeybinds.count { it.key == key } > 1) {
                featureMultiKeybindsSeen[key] = true
            }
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
        private val legacyKeybindDefaults: Map<String, Pair<Int, Int>> = emptyMap(),
        private val onMutate: () -> Unit = {},
        private val dispatchChange: (ConfigChangeListener, String, Any?) -> Unit = { l, k, v -> l.onChanged(k, v) },
    ) : ConfigValues {
        private val listeners = CopyOnWriteArrayList<ConfigChangeListener>()
        private val swapLock = Any()

        fun rebind(newBacking: MutableMap<String, Any>) {
            val diffs = mutableListOf<Pair<String, Any?>>()
            synchronized(swapLock) {
                val oldSnapshot = backing.toMap()
                backing = newBacking
                if (listeners.isNotEmpty()) {
                    val keys = oldSnapshot.keys + newBacking.keys
                    for (k in keys) {
                        val oldVal = oldSnapshot[k]
                        val newVal = newBacking[k]
                        if (oldVal != newVal) diffs.add(k to newVal)
                    }
                }
            }
            for ((k, newVal) in diffs) {
                listeners.forEach { dispatchChange(it, k, newVal) }
            }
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

        override fun getKeybind(key: String, default: Int): Int {
            val stored = (backing[key] as? Number)?.toInt()
            if (stored != null) return stored
            val legacy = legacyKeybindDefaults[key]
            if (legacy != null && default == legacy.first) return legacy.second
            return default
        }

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
            synchronized(swapLock) {
                backing[key] = value
            }
            onMutate()
            listeners.forEach { dispatchChange(it, key, value) }
        }

        override fun snapshot(): Map<String, Any> = synchronized(swapLock) { backing.toMap() }
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L

    companion object {
        const val MAX_MANIFEST_BYTES: Int = 256 * 1024
        const val FEATURE_TOGGLE_KEYBIND_KEY: String = "_raijin_toggle_keybind"
        const val UNSET_KEYBIND_SENTINEL: Int = -9999
        const val SHARE_CODE_PREFIX: String = "RAIJIN1:"
        const val MAX_SHARE_CODE_CHARS: Int = 256 * 1024
        const val MAX_SHARE_JSON_BYTES: Int = 512 * 1024
        const val PROFILE_AUTO_AREAS_PREFIX: String = "profile.autoAreas."
        const val HUD_REL_ANCHOR_PREFIX: String = "hud.rel."
        const val HUD_STYLE_PREFIX: String = "hud.style."
        const val PREF_HUD_USE_RAIJIN_FONT: String = "hud.useRaijinFont"
        const val PREF_HUD_INVISIBLE_BACKGROUNDS: String = "hud.invisibleBackgrounds"
        const val PREF_HUD_MAP_BORDER_ON_INVISIBLE: String = "hud.mapBorderOnInvisible"
        const val LEGACY_KB_MIGRATED_PREFIX: String = "migrated.legacyKb."
        const val FAVORITES_PREF_KEY: String = "clickgui.favorites"
        val RESERVED_PROFILE_NAMES: Set<String> = setOf("list", "use", "create", "delete", "rename", "duplicate", "export", "import")
        val AUTO_AREA_PRESETS: List<String> = listOf("Catacombs", "Kuudra", "Hub", "Garden", "Mining", "Crimson Isle")
        private val LEGACY_KEYCODE_ANNOTATION_REGEX = Regex("""\s*\(([A-Za-z0-9_]+)=(\d+)\)\s*""")

        /**
         * Strips raw internal GLFW/keycode hints such as `(L=76)` or `(R=82)` from user-facing keybind labels.
         */
        fun cleanKeybindLabel(label: String): String =
            LEGACY_KEYCODE_ANNOTATION_REGEX.replace(label, " ").replace(Regex("\\s{2,}"), " ").trim()

        /**
         * Converts legacy GLFW keycode defaults (for example `(L=76)` -> SDL3 `15`, `(R=82)` -> SDL3 `21`,
         * or GLFW extended codes `256..348`) into canonical Minecraft 26.3 SDL3 USB HID scancodes.
         */
        fun normalizeLegacyKeybindDefault(label: String, defaultValue: Int): Int {
            if (defaultValue <= 0) return defaultValue
            val match = LEGACY_KEYCODE_ANNOTATION_REGEX.find(label)
            if (match != null) {
                val annotatedKey = match.groupValues[1]
                val annotatedCode = match.groupValues[2].toIntOrNull()
                if (annotatedCode == defaultValue) {
                    val canonical = parseDefaultKeybindName(annotatedKey)
                    if (canonical > 0) return canonical
                }
            }
            return when (defaultValue) {
                256 -> 41 // GLFW Escape -> SDL3 Esc
                257 -> 40 // GLFW Enter -> SDL3 Enter
                258 -> 43 // GLFW Tab -> SDL3 Tab
                259 -> 42 // GLFW Backspace -> SDL3 Bksp
                260 -> 73 // GLFW Insert -> SDL3 Ins
                261 -> 76 // GLFW Delete -> SDL3 Del
                262 -> 79 // GLFW Right -> SDL3 Right
                263 -> 80 // GLFW Left -> SDL3 Left
                264 -> 81 // GLFW Down -> SDL3 Down
                265 -> 82 // GLFW Up -> SDL3 Up
                266 -> 75 // GLFW PageUp -> SDL3 PgUp
                267 -> 78 // GLFW PageDown -> SDL3 PgDn
                268 -> 74 // GLFW Home -> SDL3 Home
                269 -> 77 // GLFW End -> SDL3 End
                in 290..301 -> 58 + (defaultValue - 290) // GLFW F1..F12 -> SDL3 F1..F12
                340 -> 225 // GLFW LShift -> SDL3 LShift
                341 -> 224 // GLFW LCtrl -> SDL3 LCtrl
                342 -> 226 // GLFW LAlt -> SDL3 LAlt
                344 -> 229 // GLFW RShift -> SDL3 RShift
                345 -> 228 // GLFW RCtrl -> SDL3 RCtrl
                346 -> 230 // GLFW RAlt -> SDL3 RAlt
                else -> defaultValue
            }
        }

        /**
         * Normalizes Hypixel Mod API `mode` and `map` identifiers into human area tags used by Auto-Area profiles.
         */
        fun canonicalAreaAliases(areaName: String, mapName: String = ""): Set<String> {
            val out = linkedSetOf<String>()
            val a = areaName.trim()
            val m = mapName.trim()
            if (a.isNotEmpty()) out.add(a)
            if (m.isNotEmpty()) out.add(m)
            val combined = "${a.lowercase()} ${m.lowercase()}"
            when {
                "dungeon" in combined || "catacomb" in combined -> out.add("Catacombs")
                "kuudra" in combined || ("instanced" in combined && "dungeon" !in combined) -> out.add("Kuudra")
                a.equals("hub", ignoreCase = true) || m.equals("hub", ignoreCase = true) -> out.add("Hub")
                "garden" in combined -> out.add("Garden")
                "mining_" in combined || "dwarven" in combined || "crystal_hollows" in combined || "crystal hollows" in combined || "glacite" in combined -> out.add("Mining")
                "crimson_isle" in combined || "crimson isle" in combined -> out.add("Crimson Isle")
                "combat_" in combined || "the end" in combined || "spider" in combined -> out.add("Combat")
                a.equals("dynamic", ignoreCase = true) || "private island" in combined -> out.add("Private Island")
            }
            return out
        }

        fun parseDefaultKeybindName(raw: String?): Int {
            val clean = raw?.trim()?.uppercase()?.ifEmpty { null } ?: return -1
            if (clean.length == 1) {
                val c = clean[0]
                return when (c) {
                    in 'A'..'Z' -> 4 + (c - 'A')
                    in '1'..'9' -> 30 + (c - '1')
                    '0' -> 39
                    else -> -1
                }
            }
            return when (clean) {
                "SPACE" -> 44
                "TAB" -> 43
                "ENTER", "RETURN" -> 40
                "ESC", "ESCAPE" -> 41
                "BACKSPACE", "BKSP" -> 42
                "INSERT", "INS" -> 73
                "HOME" -> 74
                "PAGEUP", "PGUP" -> 75
                "DELETE", "DEL" -> 76
                "END" -> 77
                "PAGEDOWN", "PGDN" -> 78
                "RIGHT_ARROW" -> 79
                "LEFT" -> 80
                "DOWN" -> 81
                "UP" -> 82
                "LSHIFT" -> 225
                "RSHIFT" -> 229
                "LCTRL" -> 224
                "RCTRL" -> 228
                "LALT" -> 226
                "RALT" -> 230
                "LMB", "M1", "MOUSE1", "LCLICK", "LEFT_CLICK" -> -101
                "MIDDLE", "MMB", "M3", "MOUSE3", "MIDDLE_CLICK" -> -102
                "RIGHT", "RMB", "M2", "MOUSE2", "RCLICK", "RIGHT_CLICK" -> -103
                "MOUSE4", "M4" -> -104
                "MOUSE5", "M5" -> -105
                "MOUSE6", "M6" -> -106
                "MOUSE7", "M7" -> -107
                "MOUSE8", "M8" -> -108
                else -> if (clean.startsWith("F")) {
                    val n = clean.removePrefix("F").toIntOrNull()
                    when {
                        n != null && n in 1..12 -> 57 + n
                        n != null && n in 13..24 -> 91 + n
                        else -> -1
                    }
                } else -1
            }
        }
    }
}
