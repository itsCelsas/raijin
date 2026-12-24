package dev.skyblock.platform.sdk

/**
 * Thrown when module code attempts a capability not declared or approved in its permission manifest.
 */
open class CapabilityDeniedException(
    val moduleId: String,
    val requiredPermission: String,
    message: String,
) : SecurityException(message)

/**
 * Thrown when module code attempts a hard-blocked destructive Hypixel account/economy command.
 */
class DestructiveCommandBlockedException(
    moduleId: String,
    val command: String,
) : CapabilityDeniedException(
    moduleId = moduleId,
    requiredPermission = "HARD_BLOCKED",
    message = "Destructive command '$command' is permanently hard-blocked by the platform host.",
)

/**
 * Thrown when an outgoing chat or HTTP call exceeds host rate limits.
 */
class RateLimitExceededException(
    val moduleId: String,
    val bucket: String,
    val retryAfterMs: Long,
) : RuntimeException("Rate limit exceeded for $moduleId on bucket $bucket (retry in ${retryAfterMs}ms)")

/**
 * Isolated per-module storage directory. Path traversal outside the module root is impossible.
 */
interface ScopedStorageApi {
    fun readText(relativePath: String): String?
    fun writeText(relativePath: String, content: String)
    fun readBytes(relativePath: String): ByteArray?
    fun writeBytes(relativePath: String, content: ByteArray)
    fun exists(relativePath: String): Boolean
    fun delete(relativePath: String): Boolean
    fun listFiles(relativeDir: String = ""): List<String>
}

data class HttpRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val timeoutMs: Int = 5000,
)

data class HttpResponse(
    val statusCode: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
    val bodyBytes: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HttpResponse) return false
        return statusCode == other.statusCode &&
            body == other.body &&
            headers == other.headers &&
            ((bodyBytes == null && other.bodyBytes == null) ||
                (bodyBytes != null && other.bodyBytes != null && bodyBytes.contentEquals(other.bodyBytes)))
    }

    override fun hashCode(): Int {
        var result = statusCode
        result = 31 * result + body.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + (bodyBytes?.contentHashCode() ?: 0)
        return result
    }
}

/**
 * Domain-pinned HTTP client. Requests to any host not approved in the module manifest fail at runtime.
 */
interface HttpApi {
    fun send(request: HttpRequest): HttpResponse
    fun get(url: String, headers: Map<String, String> = emptyMap()): HttpResponse =
        send(HttpRequest(url = url, method = "GET", headers = headers))
}

interface WebSocketConnection : ResourceHandle {
    val isOpen: Boolean
    fun sendText(message: String): Boolean
    fun close(code: Int = 1000, reason: String = "")
}

interface WebSocketListener {
    fun onOpen() {}
    fun onMessage(text: String) {}
    fun onClosed(code: Int, reason: String) {}
    fun onError(message: String) {}
}

/**
 * Domain-pinned WebSocket client. Connections to hosts not approved in the module manifest fail at runtime.
 */
interface WebSocketApi {
    fun connect(
        url: String,
        headers: Map<String, String> = emptyMap(),
        listener: WebSocketListener,
    ): WebSocketConnection
}

enum class ChatSendStatus {
    SENT,
    DENIED_PERMISSION,
    BLOCKED_DESTRUCTIVE,
    RATE_LIMITED,
}

data class ChatSendResult(
    val status: ChatSendStatus,
    val detail: String = "",
)

/**
 * Tiered chat API enforcing vanilla-only legit boundaries, scoped subpermissions,
 * host rate limits, and hard-blocked destructive commands.
 */
interface ChatApi {
    /** Client-side display only; requires no permission. */
    fun displayLocalMessage(text: String)

    /** Client-side display with optional hover text, run command, or copy-to-clipboard action. */
    fun displayRichLocalMessage(
        text: String,
        hoverText: String? = null,
        runCommand: String? = null,
        copyText: String? = null,
    ) = displayLocalMessage(text)

    /** Client-side title display only; requires no permission. */
    fun showTitle(
        title: String,
        subtitle: String = "",
        fadeInTicks: Int = 5,
        stayTicks: Int = 40,
        fadeOutTicks: Int = 10,
    ) {}

    /** Client-side action bar display only; requires no permission. */
    fun showActionBar(text: String) {}

    /** Requires `chat.send.party`. Rate-limited. */
    fun sendPartyMessage(message: String): ChatSendResult

    /** Requires `chat.send.guild`. Rate-limited. */
    fun sendGuildMessage(message: String): ChatSendResult

    /** Requires `chat.send.safe_commands` and command must match safe allowlist (e.g. /warp, /joininstance, /gfs). */
    fun sendSafeCommand(command: String): ChatSendResult

    /** Requires `chat.send.high_risk`. Strictly rate-limited; destructive commands remain hard-blocked. */
    fun sendHighRiskCommandOrChat(text: String): ChatSendResult
}

/**
 * Purely client-side local sound playback API. Requires no special permission.
 */
interface SoundApi {
    fun playSound(soundId: String, volume: Float = 1.0f, pitch: Float = 1.0f)
}

fun interface ClientCommandHandler {
    fun execute(args: List<String>)
}

/**
 * Split clipboard API so copy buttons do not grant clipboard snooping.
 */
interface ClipboardApi {
    /** Requires `clipboard.read`. */
    fun readText(): String?

    /** Requires `clipboard.write`. */
    fun writeText(text: String)
}

/**
 * Host-managed scheduler replacing raw Thread / ExecutorService creation inside sandboxed modules.
 */
interface SchedulerApi {
    fun runLaterTicks(delayTicks: Int, action: () -> Unit): TaskHandle
    fun runRepeatingTicks(initialDelayTicks: Int, periodTicks: Int, action: () -> Unit): TaskHandle
    fun runAsync(action: () -> Unit): TaskHandle
}
