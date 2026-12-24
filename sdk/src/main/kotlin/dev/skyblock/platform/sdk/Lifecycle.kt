package dev.skyblock.platform.sdk

/**
 * Lifecycle state of a loaded module or individual feature.
 */
enum class LifecycleState {
    UNLOADED,
    LOADED,
    ENABLED,
    DISABLED,
    CRASHED_PAUSED,
    SANDBOX_BLOCKED,
}

/**
 * Any resource, listener, HUD widget, task, or GPU handle owned by a feature.
 * Automatically tracked and swept by the host on feature disable, reload, or crash.
 */
fun interface Disposable {
    fun dispose()
}

/**
 * Opaque handle for an allocated resource tracked by the host runtime.
 */
interface ResourceHandle : Disposable {
    val resourceId: String
    val kind: String
    val isDisposed: Boolean
}

/**
 * Handle for a scheduled host-managed task bound to a feature lifecycle.
 */
interface TaskHandle : ResourceHandle {
    fun cancel() = dispose()
}

/**
 * Handle for a platform-managed keybind registration.
 */
interface KeybindHandle : ResourceHandle {
    val keybindId: String
    val defaultKeyCode: Int
}

/**
 * Context passed to a module during [SkyblockModule.onLoad] and [SkyblockModule.onUnload].
 */
interface ModuleContext {
    val moduleId: String
    val moduleVersion: String
    val storage: ScopedStorageApi
    val http: HttpApi
    val theme: ThemeTintProvider
    val skyblockData: SkyblockDataProvider
    fun logInfo(message: String)
    fun logWarn(message: String)
    fun logError(message: String, cause: Throwable? = null)
}

fun interface TickListener {
    fun onTick(tickCount: Long)
}

fun interface ThemeTintListener {
    fun onThemeChanged(tokens: UiThemeTokens)
}

fun interface KeybindCallback {
    fun onPress()
}

fun interface CleanupCallback {
    fun cleanup()
}

/**
 * Context passed to an individual feature during lifecycle callbacks.
 * Every registration made through this context is tracked and automatically
 * swept if the feature disables, hot reloads, or trips its crash circuit breaker.
 */
interface FeatureContext {
    val moduleId: String
    val featureId: String
    val config: ConfigValues
    val storage: ScopedStorageApi
    val http: HttpApi
    val webSocket: WebSocketApi
        get() = DisabledWebSocketApi
    val chat: ChatApi
    val sound: SoundApi
    val clipboard: ClipboardApi
    val scheduler: SchedulerApi
    val hooks: HookRegistry
    val skyblockData: SkyblockDataProvider
    val theme: ThemeTintProvider

    fun registerHudWidget(widget: HudWidget): ResourceHandle
    fun registerWorldRenderer(renderer: RenderCallback3D): ResourceHandle
    fun registerKeybind(
        keybindId: String,
        displayName: String,
        defaultKeyCode: Int,
        onPress: KeybindCallback,
    ): KeybindHandle

    fun registerCommand(
        name: String,
        aliases: List<String> = emptyList(),
        handler: ClientCommandHandler,
    ): ResourceHandle

    fun onTick(listener: TickListener): ResourceHandle
    fun onConfigChanged(listener: ConfigChangeListener): ResourceHandle
    fun onThemeChanged(listener: ThemeTintListener): ResourceHandle
    fun trackResource(kind: String, cleanup: CleanupCallback): ResourceHandle
    fun logInfo(message: String)
    fun logWarn(message: String)
}

/**
 * Entry point implemented by every sandboxed SkyBlock module (library or feature module).
 */
interface SkyblockModule {
    val id: String
    val name: String
    val version: String

    fun onLoad(context: ModuleContext) {}
    fun features(): List<SkyblockFeature> = emptyList()
    fun onUnload(context: ModuleContext) {}
}

/**
 * Individual toggleable feature owned by a [SkyblockModule].
 */
interface SkyblockFeature {
    val descriptor: FeatureDescriptor
    fun configSchema(): ConfigSchema = ConfigSchema.EMPTY
    fun onLoad(context: FeatureContext) {}
    fun onEnable(context: FeatureContext) {}
    fun onDisable(context: FeatureContext) {}
}

private object DisabledWebSocketApi : WebSocketApi {
    override fun connect(
        url: String,
        headers: Map<String, String>,
        listener: WebSocketListener,
    ): WebSocketConnection {
        throw CapabilityDeniedException("unknown", "websocket", "WebSocket API is unavailable")
    }
}
