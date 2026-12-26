package dev.skyblock.platform.runtime

import dev.skyblock.platform.registry.ClipboardPermission
import dev.skyblock.platform.registry.PermissionManifest
import dev.skyblock.platform.sdk.CapabilityDeniedException
import dev.skyblock.platform.sdk.ChatApi
import dev.skyblock.platform.sdk.ChatSendResult
import dev.skyblock.platform.sdk.ChatSendStatus
import dev.skyblock.platform.sdk.ClipboardApi
import dev.skyblock.platform.sdk.DestructiveCommandBlockedException
import dev.skyblock.platform.sdk.HttpApi
import dev.skyblock.platform.sdk.HttpRequest
import dev.skyblock.platform.sdk.HttpResponse
import dev.skyblock.platform.sdk.SchedulerApi
import dev.skyblock.platform.sdk.ScopedStorageApi
import dev.skyblock.platform.sdk.SoundApi
import dev.skyblock.platform.sdk.TaskHandle
import dev.skyblock.platform.sdk.WebSocketApi
import dev.skyblock.platform.sdk.WebSocketConnection
import dev.skyblock.platform.sdk.WebSocketListener
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Isolated per-module storage directory that blocks path traversal and symlink escapes,
 * writes atomically via temp file + rename, and enforces a per-module disk quota.
 */
class ScopedStorageImpl(
    private val moduleId: String,
    rootDir: Path,
    private val maxModuleQuotaBytes: Long = DEFAULT_MODULE_QUOTA_BYTES,
) : ScopedStorageApi {

    private val canonicalRoot: Path = run {
        Files.createDirectories(rootDir)
        rootDir.toRealPath()
    }
    private val writeLock = Any()

    private fun resolveContained(relativePath: String): Path {
        val cleaned = relativePath.trim()
        if (cleaned.startsWith("/") || cleaned.startsWith("\\") || cleaned.contains('\u0000')) {
            throw SecurityException("Path traversal blocked for module '$moduleId': '$relativePath'")
        }
        val segments = cleaned.replace('\\', '/').split('/')
        if (segments.any { it == ".." }) {
            throw SecurityException("Path traversal blocked for module '$moduleId': '$relativePath'")
        }
        val resolved = canonicalRoot.resolve(cleaned).normalize()
        if (!resolved.startsWith(canonicalRoot)) {
            throw SecurityException("Storage escape blocked for module '$moduleId': '$relativePath'")
        }
        // Walk every component from root down to target and reject any symlink or real-path escape
        var cursor: Path = canonicalRoot
        val rel = canonicalRoot.relativize(resolved)
        for (part in rel) {
            cursor = cursor.resolve(part)
            if (Files.isSymbolicLink(cursor)) {
                throw SecurityException("Symlink access blocked in module storage '$moduleId': '$relativePath'")
            }
            if (Files.exists(cursor)) {
                val real = cursor.toRealPath()
                if (!real.startsWith(canonicalRoot)) {
                    throw SecurityException("Symlink escape blocked in module storage '$moduleId': '$relativePath'")
                }
            }
        }
        return resolved
    }

    private var cachedDiskUsageBytes: Long = -1L

    private fun currentDiskUsageBytes(): Long {
        if (cachedDiskUsageBytes >= 0L) return cachedDiskUsageBytes
        var total = 0L
        Files.walk(canonicalRoot).use { stream ->
            val it = stream.iterator()
            while (it.hasNext()) {
                val p = it.next()
                if (Files.isRegularFile(p) && !p.fileName.toString().endsWith(".strata.tmp")) {
                    total += runCatching { Files.size(p) }.getOrDefault(0L)
                }
            }
        }
        cachedDiskUsageBytes = total
        return total
    }

    private fun writeAtomicWithQuota(path: Path, bytes: ByteArray) {
        synchronized(writeLock) {
            val existingSize = if (Files.isRegularFile(path)) runCatching { Files.size(path) }.getOrDefault(0L) else 0L
            val currentTotal = currentDiskUsageBytes()
            val projected = (currentTotal - existingSize).coerceAtLeast(0L) + bytes.size.toLong()
            if (projected > maxModuleQuotaBytes) {
                throw IllegalStateException(
                    "Module '$moduleId' storage quota exceeded ($projected > $maxModuleQuotaBytes bytes)"
                )
            }
            Files.createDirectories(path.parent)
            val tmp = path.parent.resolve("${path.fileName}.${UUID.randomUUID()}.strata.tmp")
            try {
                Files.write(tmp, bytes)
                try {
                    Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
                }
                cachedDiskUsageBytes = projected
            } finally {
                runCatching { Files.deleteIfExists(tmp) }
            }
        }
    }

    override fun readText(relativePath: String): String? {
        val path = resolveContained(relativePath)
        return if (Files.isRegularFile(path)) Files.readString(path, StandardCharsets.UTF_8) else null
    }

    override fun writeText(relativePath: String, content: String) {
        val path = resolveContained(relativePath)
        writeAtomicWithQuota(path, content.toByteArray(StandardCharsets.UTF_8))
    }

    override fun readBytes(relativePath: String): ByteArray? {
        val path = resolveContained(relativePath)
        return if (Files.isRegularFile(path)) Files.readAllBytes(path) else null
    }

    override fun writeBytes(relativePath: String, content: ByteArray) {
        val path = resolveContained(relativePath)
        writeAtomicWithQuota(path, content)
    }

    override fun exists(relativePath: String): Boolean = Files.exists(resolveContained(relativePath))

    override fun delete(relativePath: String): Boolean {
        synchronized(writeLock) {
            val path = resolveContained(relativePath)
            val existingSize = if (Files.isRegularFile(path)) runCatching { Files.size(path) }.getOrDefault(0L) else 0L
            val deleted = Files.deleteIfExists(path)
            if (deleted && cachedDiskUsageBytes >= 0L) {
                cachedDiskUsageBytes = (cachedDiskUsageBytes - existingSize).coerceAtLeast(0L)
            }
            return deleted
        }
    }

    override fun listFiles(relativeDir: String): List<String> {
        val dir = if (relativeDir.isBlank()) canonicalRoot else resolveContained(relativeDir)
        if (!Files.isDirectory(dir)) return emptyList()
        return Files.list(dir).use { stream ->
            stream.map { it.fileName.toString() }
                .filter { !it.endsWith(".strata.tmp") }
                .sorted()
                .toList()
        }
    }

    companion object {
        const val DEFAULT_MODULE_QUOTA_BYTES: Long = 16L * 1024 * 1024
    }
}

fun interface HttpTransport {
    fun execute(request: HttpRequest): HttpResponse
}

class JvmHttpTransport : HttpTransport {
    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER) // Prevent silent redirects to undeclared domains
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    override fun execute(request: HttpRequest): HttpResponse {
        val builder = java.net.http.HttpRequest.newBuilder()
            .uri(URI.create(request.url))
            .timeout(Duration.ofMillis(request.timeoutMs.toLong().coerceIn(500L, 15_000L)))
        for ((k, v) in request.headers) {
            builder.header(k, v)
        }
        val bodyPub = if (request.body != null) {
            java.net.http.HttpRequest.BodyPublishers.ofString(request.body)
        } else {
            java.net.http.HttpRequest.BodyPublishers.noBody()
        }
        builder.method(request.method.uppercase(), bodyPub)
        val resp = client.send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofInputStream())
        val bytes = resp.body().use { input -> readBoundedBytes(input, MAX_RESPONSE_BYTES) }
        val headers = resp.headers().map().mapValues { it.value.joinToString(",") }
        return HttpResponse(
            statusCode = resp.statusCode(),
            body = String(bytes, StandardCharsets.UTF_8),
            headers = headers,
            bodyBytes = bytes,
        )
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalStateException("HTTP response exceeded max allowed size ($maxBytes bytes)")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_RESPONSE_BYTES: Int = 8 * 1024 * 1024
    }
}

fun interface WebSocketTransport {
    fun connect(
        url: String,
        headers: Map<String, String>,
        listener: WebSocketListener,
    ): WebSocketConnection
}

class JdkWebSocketTransport(
    private val maxInboundMessageChars: Int = DEFAULT_MAX_INBOUND_CHARS,
) : WebSocketTransport {
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    override fun connect(
        url: String,
        headers: Map<String, String>,
        listener: WebSocketListener,
    ): WebSocketConnection {
        val disposed = AtomicBoolean(false)
        val open = AtomicBoolean(false)
        val builder = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
        for ((k, v) in headers) {
            builder.header(k, v)
        }
        val textBuffer = StringBuilder()
        val wsListener = object : WebSocket.Listener {
            override fun onOpen(webSocket: WebSocket) {
                if (disposed.get()) {
                    open.set(false)
                    runCatching { webSocket.abort() }
                    return
                }
                open.set(true)
                listener.onOpen()
                webSocket.request(1)
            }

            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                if (data.length > maxInboundMessageChars - textBuffer.length) {
                    textBuffer.setLength(0)
                    textBuffer.trimToSize()
                    open.set(false)
                    disposed.set(true)
                    try {
                        webSocket.sendClose(1009, "Message too large").whenComplete { _, _ ->
                            try {
                                webSocket.abort()
                            } catch (_: Throwable) {
                            }
                        }
                    } catch (_: Throwable) {
                        try {
                            webSocket.abort()
                        } catch (_: Throwable) {
                        }
                    }
                    listener.onError("Inbound WebSocket message exceeded max size ($maxInboundMessageChars chars)")
                    return null
                }
                textBuffer.append(data)
                if (last) {
                    val complete = textBuffer.toString()
                    textBuffer.setLength(0)
                    if (textBuffer.capacity() > 65_536) {
                        textBuffer.trimToSize()
                    }
                    listener.onMessage(complete)
                }
                webSocket.request(1)
                return null
            }

            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
                textBuffer.setLength(0)
                textBuffer.trimToSize()
                open.set(false)
                disposed.set(true)
                listener.onClosed(statusCode, reason)
                return null
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                textBuffer.setLength(0)
                textBuffer.trimToSize()
                open.set(false)
                listener.onError(error.message ?: error::class.simpleName.orEmpty())
            }
        }
        val wsFuture = builder.buildAsync(URI.create(url), wsListener)
        val pendingOutboundBytes = AtomicLong(0L)
        val id = "ws-${System.nanoTime()}"
        return object : WebSocketConnection {
            override val resourceId: String = id
            override val kind: String = "websocket"
            override val isDisposed: Boolean get() = disposed.get()
            override val isOpen: Boolean get() = open.get() && !disposed.get()

            override fun sendText(message: String): Boolean {
                val ws = wsFuture.getNow(null) ?: return false
                if (!isOpen) return false
                val msgBytes = message.toByteArray(StandardCharsets.UTF_8).size.toLong()
                val nextPending = pendingOutboundBytes.addAndGet(msgBytes)
                if (nextPending > MAX_PENDING_OUTBOUND_BYTES) {
                    pendingOutboundBytes.addAndGet(-msgBytes)
                    return false
                }
                return try {
                    ws.sendText(message, true).whenComplete { _, _ ->
                        pendingOutboundBytes.addAndGet(-msgBytes)
                    }
                    true
                } catch (_: Throwable) {
                    pendingOutboundBytes.addAndGet(-msgBytes)
                    false
                }
            }

            override fun close(code: Int, reason: String) {
                if (disposed.compareAndSet(false, true)) {
                    open.set(false)
                    val ws = wsFuture.getNow(null)
                    if (ws != null) {
                        runCatching { ws.sendClose(code, reason) }
                    } else {
                        wsFuture.cancel(true)
                    }
                }
            }

            override fun dispose() = close()
        }
    }

    companion object {
        const val DEFAULT_MAX_INBOUND_CHARS: Int = 2 * 1024 * 1024
        const val MAX_PENDING_OUTBOUND_BYTES: Long = 1024L * 1024L
    }
}

/**
 * Domain-pinned WebSocket client enforcing manifest `websocket_domains`, TLS scheme rules,
 * max outbound/inbound payload size, send rate limits, boundary-isolated callbacks, and automatic
 * close on feature disable/crash.
 */
class DomainPinnedWebSocketClient(
    private val moduleId: String,
    private val permissions: PermissionManifest,
    private val tracker: FeatureResourceTracker,
    private val transport: WebSocketTransport = JdkWebSocketTransport(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val maxMessageBytes: Int = DEFAULT_MAX_MESSAGE_BYTES,
    private val burstLimit: Int = DEFAULT_BURST_LIMIT,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val callbackDispatcher: (String, () -> Unit) -> Unit = { _, block -> block() },
) : WebSocketApi {

    private val allowedDomains: Set<String> = permissions.websocketDomains.map { it.lowercase() }.toSet()

    override fun connect(
        url: String,
        headers: Map<String, String>,
        listener: WebSocketListener,
    ): WebSocketConnection {
        val uri = runCatching { URI.create(url) }.getOrElse {
            throw CapabilityDeniedException(moduleId, "websocket", "Invalid WebSocket URL '$url'")
        }
        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase()
            ?: throw CapabilityDeniedException(moduleId, "websocket", "Missing host in WebSocket URL '$url'")
        val isLocalhost = host == "localhost" || host == "127.0.0.1"
        if (scheme != "wss" && !(scheme == "ws" && isLocalhost)) {
            throw CapabilityDeniedException(
                moduleId = moduleId,
                requiredPermission = "websocket:$host",
                message = "WebSocket scheme '$scheme' is not allowed for host '$host' (use wss://).",
            )
        }
        if (host !in allowedDomains) {
            throw CapabilityDeniedException(
                moduleId = moduleId,
                requiredPermission = "websocket:$host",
                message = "Module '$moduleId' is not permitted to open WebSocket to '$host'. Allowed domains: $allowedDomains",
            )
        }

        val guardedListener = object : WebSocketListener {
            override fun onOpen() = callbackDispatcher("ws:onOpen:$host") { listener.onOpen() }
            override fun onMessage(message: String) = callbackDispatcher("ws:onMessage:$host") { listener.onMessage(message) }
            override fun onClosed(code: Int, reason: String) = callbackDispatcher("ws:onClosed:$host") { listener.onClosed(code, reason) }
            override fun onError(message: String) = callbackDispatcher("ws:onError:$host") { listener.onError(message) }
        }
        val rawConn = transport.connect(url, headers, guardedListener)
        val sendTimestamps = ArrayDeque<Long>()
        val handle = tracker.track("websocket:$host") { rawConn.close() }
        return object : WebSocketConnection {
            override val resourceId: String = handle.resourceId
            override val kind: String = handle.kind
            override val isDisposed: Boolean get() = handle.isDisposed || rawConn.isDisposed
            override val isOpen: Boolean get() = rawConn.isOpen && !handle.isDisposed

            override fun sendText(message: String): Boolean {
                val byteLen = message.toByteArray(StandardCharsets.UTF_8).size
                if (byteLen > maxMessageBytes) {
                    throw IllegalArgumentException(
                        "WebSocket message exceeds max size ($byteLen > $maxMessageBytes bytes)"
                    )
                }
                if (!isOpen) return false
                synchronized(sendTimestamps) {
                    val now = clockMs()
                    while (sendTimestamps.isNotEmpty() && now - sendTimestamps.first() >= windowMs) {
                        sendTimestamps.removeFirst()
                    }
                    if (sendTimestamps.size >= burstLimit) return false
                    sendTimestamps.addLast(now)
                }
                return rawConn.sendText(message)
            }

            override fun close(code: Int, reason: String) {
                rawConn.close(code, reason)
                handle.dispose()
            }

            override fun dispose() = close()
        }
    }

    companion object {
        const val DEFAULT_MAX_MESSAGE_BYTES = 65_536
        const val DEFAULT_BURST_LIMIT = 20
        const val DEFAULT_WINDOW_MS = 10_000L
    }
}

/**
 * Domain-pinned HTTP client enforcing exact manifest `http_domains`.
 */
class DomainPinnedHttpClient(
    private val moduleId: String,
    private val permissions: PermissionManifest,
    private val transport: HttpTransport = JvmHttpTransport(),
) : HttpApi {

    private val allowedDomains: Set<String> = permissions.httpDomains.map { it.lowercase() }.toSet()

    override fun send(request: HttpRequest): HttpResponse {
        val uri = runCatching { URI.create(request.url) }.getOrElse {
            throw CapabilityDeniedException(moduleId, "http", "Invalid URL '${request.url}'")
        }
        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase()
            ?: throw CapabilityDeniedException(moduleId, "http", "Missing host in URL '${request.url}'")
        val isLocalhost = host == "localhost" || host == "127.0.0.1"
        if (scheme != "https" && !(scheme == "http" && isLocalhost)) {
            throw CapabilityDeniedException(
                moduleId = moduleId,
                requiredPermission = "http:$host",
                message = "HTTP scheme '$scheme' is not allowed for host '$host' (use https://).",
            )
        }

        if (host !in allowedDomains) {
            throw CapabilityDeniedException(
                moduleId = moduleId,
                requiredPermission = "http:$host",
                message = "Module '$moduleId' is not permitted to contact '$host'. Allowed domains: $allowedDomains",
            )
        }
        return transport.execute(request)
    }
}

/**
 * Tiered chat gateway with safe-command allowlist, rate limiting, and permanent destructive-command blocklist.
 */
class TieredChatGateway(
    private val moduleId: String,
    private val permissions: PermissionManifest,
    private val localSink: (String) -> Unit,
    private val outgoingSink: (String) -> Unit,
    private val titleSink: (String, String, Int, Int, Int) -> Unit = { _, _, _, _, _ -> },
    private val actionBarSink: (String) -> Unit = {},
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val safeBurstLimit: Int = 5,
    private val highRiskBurstLimit: Int = 2,
    private val windowMs: Long = 10_000L,
    private val richLocalSink: (String, String?, String?, String?) -> Unit = { text, _, _, _ -> localSink(text) },
) : ChatApi {

    private val safeTimestamps = ArrayDeque<Long>()
    private val highRiskTimestamps = ArrayDeque<Long>()

    override fun displayLocalMessage(text: String) {
        localSink(text)
    }

    override fun displayRichLocalMessage(
        text: String,
        hoverText: String?,
        runCommand: String?,
        copyText: String?,
    ) {
        richLocalSink(text, hoverText, runCommand, copyText)
    }

    override fun showTitle(title: String, subtitle: String, fadeInTicks: Int, stayTicks: Int, fadeOutTicks: Int) {
        titleSink(title, subtitle, fadeInTicks, stayTicks, fadeOutTicks)
    }

    override fun showActionBar(text: String) {
        actionBarSink(text)
    }

    private fun sanitizeOutgoingText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch == '\r' || ch == '\n' || ch == '\u0000' || ch.code < 0x20 || ch.code == 0x7F) {
                continue
            }
            sb.append(ch)
        }
        return sb.toString().trim()
    }

    override fun sendPartyMessage(message: String): ChatSendResult {
        requirePermission("chat.send.party")
        val sanitized = sanitizeOutgoingText(message)
        if (sanitized.isEmpty()) return ChatSendResult(ChatSendStatus.BLOCKED_DESTRUCTIVE, "Empty message after sanitization")
        assertNotDestructive(sanitized)
        if (!tryAcquire(safeTimestamps, safeBurstLimit)) {
            return ChatSendResult(ChatSendStatus.RATE_LIMITED, "Party chat rate limit reached")
        }
        outgoingSink("/pc $sanitized")
        return ChatSendResult(ChatSendStatus.SENT)
    }

    override fun sendGuildMessage(message: String): ChatSendResult {
        requirePermission("chat.send.guild")
        val sanitized = sanitizeOutgoingText(message)
        if (sanitized.isEmpty()) return ChatSendResult(ChatSendStatus.BLOCKED_DESTRUCTIVE, "Empty message after sanitization")
        assertNotDestructive(sanitized)
        if (!tryAcquire(safeTimestamps, safeBurstLimit)) {
            return ChatSendResult(ChatSendStatus.RATE_LIMITED, "Guild chat rate limit reached")
        }
        outgoingSink("/gc $sanitized")
        return ChatSendResult(ChatSendStatus.SENT)
    }

    override fun sendSafeCommand(command: String): ChatSendResult {
        requirePermission("chat.send.safe_commands")
        val normalized = normalizeCommand(sanitizeOutgoingText(command))
        if (normalized == "/") return ChatSendResult(ChatSendStatus.BLOCKED_DESTRUCTIVE, "Empty command after sanitization")
        assertNotDestructive(normalized)
        val rootCmd = normalized.substringBefore(' ')
        if (rootCmd !in SAFE_COMMAND_ALLOWLIST) {
            throw CapabilityDeniedException(
                moduleId = moduleId,
                requiredPermission = "chat.send.safe_commands",
                message = "Command '$rootCmd' is not in the safe navigation command allowlist ($SAFE_COMMAND_ALLOWLIST).",
            )
        }
        if (!tryAcquire(safeTimestamps, safeBurstLimit)) {
            return ChatSendResult(ChatSendStatus.RATE_LIMITED, "Safe command rate limit reached")
        }
        outgoingSink(normalized)
        return ChatSendResult(ChatSendStatus.SENT)
    }

    override fun sendHighRiskCommandOrChat(text: String): ChatSendResult {
        requirePermission("chat.send.high_risk")
        val normalized = sanitizeOutgoingText(text)
        if (normalized.isEmpty()) return ChatSendResult(ChatSendStatus.BLOCKED_DESTRUCTIVE, "Empty message after sanitization")
        assertNotDestructive(normalized)
        if (!tryAcquire(highRiskTimestamps, highRiskBurstLimit)) {
            return ChatSendResult(ChatSendStatus.RATE_LIMITED, "High-risk outgoing chat rate limit reached")
        }
        outgoingSink(normalized)
        return ChatSendResult(ChatSendStatus.SENT)
    }

    private fun requirePermission(permission: String) {
        if (permission !in permissions.chat) {
            throw CapabilityDeniedException(
                moduleId = moduleId,
                requiredPermission = permission,
                message = "Module '$moduleId' lacks required chat permission '$permission'.",
            )
        }
    }

    private fun normalizeCommand(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }

    private fun assertNotDestructive(text: String) {
        if (isDestructiveCommand(text)) {
            throw DestructiveCommandBlockedException(moduleId, text.trim())
        }
    }

    @Synchronized
    private fun tryAcquire(bucket: ArrayDeque<Long>, limit: Int): Boolean {
        val now = clockMs()
        while (bucket.isNotEmpty() && now - bucket.first() >= windowMs) {
            bucket.removeFirst()
        }
        if (bucket.size >= limit) return false
        bucket.addLast(now)
        return true
    }

    companion object {
        fun isDestructiveCommand(text: String): Boolean {
            val trimmed = text.trim().lowercase()
            if (!trimmed.startsWith("/")) return false
            val tokens = trimmed.split(Regex("\\s+"))
            val first = tokens.firstOrNull() ?: return false
            val firstTwo = if (tokens.size >= 2) "${tokens[0]} ${tokens[1]}" else first
            return first in DESTRUCTIVE_SINGLE_COMMANDS || firstTwo in DESTRUCTIVE_SUBCOMMANDS
        }

        val SAFE_COMMAND_ALLOWLIST: Set<String> = setOf(
            "/warp",
            "/joininstance",
            "/joindungeon",
            "/instancerequeue",
            "/gfs",
            "/play",
            "/hub",
            "/is",
            "/island",
            "/dh",
            "/dungeonhub",
            "/l",
            "/lobby",
            "/requeue",
            "/downtime",
            "/sacks",
            "/enderchest",
            "/ec",
            "/backpack",
            "/bp",
            "/storage",
            "/pets",
            "/wardrobe",
            "/wd",
            "/eq",
            "/equipment",
            "/p",
            "/party",
            "/pl",
            "/chat",
            "/secrets",
            "/rng",
            "/stats",
        )

        val DESTRUCTIVE_SINGLE_COMMANDS: Set<String> = setOf(
            "/coopadd",
            "/coopkick",
            "/coop",
            "/trade",
            "/salvage",
            "/deleteprofile",
            "/profile",
            "/drop",
            "/ah",
            "/auction",
            "/bz",
            "/bazaar",
            "/bank",
            "/ignore",
            "/account",
            "/linkaccount",
            "/api",
            "/pay",
        )

        val DESTRUCTIVE_SUBCOMMANDS: Set<String> = setOf(
            "/g kick",
            "/g disband",
            "/g transfer",
            "/guild kick",
            "/guild disband",
            "/guild transfer",
            "/p kick",
            "/p disband",
            "/p transfer",
            "/party kick",
            "/party disband",
            "/party transfer",
        )
    }
}

class HostSoundGateway(
    private val soundSink: (String, Float, Float) -> Unit,
) : SoundApi {
    override fun playSound(soundId: String, volume: Float, pitch: Float) {
        soundSink(soundId, volume.coerceIn(0f, 4f), pitch.coerceIn(0.1f, 4f))
    }
}

/**
 * Split clipboard capability enforcing read and write independently.
 */
class ScopedClipboardImpl(
    private val moduleId: String,
    private val permissions: PermissionManifest,
    private val reader: () -> String?,
    private val writer: (String) -> Unit,
) : ClipboardApi {

    override fun readText(): String? {
        if (ClipboardPermission.READ !in permissions.clipboard) {
            throw CapabilityDeniedException(
                moduleId = moduleId,
                requiredPermission = "clipboard.read",
                message = "Module '$moduleId' lacks 'clipboard.read' permission.",
            )
        }
        return reader()
    }

    override fun writeText(text: String) {
        if (ClipboardPermission.WRITE !in permissions.clipboard) {
            throw CapabilityDeniedException(
                moduleId = moduleId,
                requiredPermission = "clipboard.write",
                message = "Module '$moduleId' lacks 'clipboard.write' permission.",
            )
        }
        writer(text)
    }
}

/**
 * Host-managed scheduler bound to a feature boundary and resource tracker.
 * Automatically disposes tracked handles on one-shot completion and isolates per-module async concurrency.
 */
class HostScheduler(
    private val boundary: FeatureBoundary,
    private val featureKey: FeatureKey,
    private val tracker: FeatureResourceTracker,
    private val sharedAsyncPool: ExecutorService,
    private val moduleAsyncPermits: Semaphore = Semaphore(MAX_CONCURRENT_ASYNC_PER_MODULE),
    private val modulePendingAsyncCount: AtomicInteger = AtomicInteger(0),
    private val onAsyncRejected: (String) -> Unit = {},
) : SchedulerApi {

    internal data class TickTask(
        val id: String,
        var remainingTicks: Int,
        val periodTicks: Int?,
        val action: () -> Unit,
        val cancelled: AtomicBoolean = AtomicBoolean(false),
        val handleRef: AtomicReference<TaskHandle?> = AtomicReference(null),
    )

    internal val tickTasks = CopyOnWriteArrayList<TickTask>()
    private val seq = AtomicInteger(0)

    override fun runLaterTicks(delayTicks: Int, action: () -> Unit): TaskHandle {
        val task = TickTask("tick-${seq.incrementAndGet()}", delayTicks.coerceAtLeast(1), null, action)
        tickTasks.add(task)
        val handle = wrapTaskHandle("tick-task") {
            task.cancelled.set(true)
            tickTasks.remove(task)
        }
        task.handleRef.set(handle)
        return handle
    }

    override fun runRepeatingTicks(initialDelayTicks: Int, periodTicks: Int, action: () -> Unit): TaskHandle {
        val task = TickTask(
            "repeat-${seq.incrementAndGet()}",
            initialDelayTicks.coerceAtLeast(0),
            periodTicks.coerceAtLeast(1),
            action,
        )
        tickTasks.add(task)
        val handle = wrapTaskHandle("repeating-tick-task") {
            task.cancelled.set(true)
            tickTasks.remove(task)
        }
        task.handleRef.set(handle)
        return handle
    }

    override fun runAsync(action: () -> Unit): TaskHandle {
        val currentPending = modulePendingAsyncCount.incrementAndGet()
        if (currentPending > MAX_PENDING_ASYNC_PER_MODULE) {
            modulePendingAsyncCount.decrementAndGet()
            onAsyncRejected("Async task queue limit ($MAX_PENDING_ASYNC_PER_MODULE) exceeded for ${featureKey.moduleId}")
            return NO_OP_TASK_HANDLE
        }
        val handleRef = AtomicReference<TaskHandle?>(null)
        val releasedPending = AtomicBoolean(false)
        fun releasePendingOnce() {
            if (releasedPending.compareAndSet(false, true)) {
                modulePendingAsyncCount.decrementAndGet()
            }
        }
        val future = try {
            sharedAsyncPool.submit {
                var acquired = false
                try {
                    moduleAsyncPermits.acquire()
                    acquired = true
                    boundary.execute(featureKey, "async-task") { action() }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } finally {
                    if (acquired) moduleAsyncPermits.release()
                    releasePendingOnce()
                    handleRef.get()?.dispose()
                }
            }
        } catch (t: Throwable) {
            releasePendingOnce()
            throw t
        }
        val handle = wrapTaskHandle("async-task") {
            if (future.cancel(true)) {
                releasePendingOnce()
            }
        }
        handleRef.set(handle)
        if (future.isDone) handle.dispose()
        return handle
    }

    internal fun onHostTick() {
        val iterator = tickTasks.iterator()
        while (iterator.hasNext()) {
            val task = iterator.next()
            if (task.cancelled.get()) {
                tickTasks.remove(task)
                task.handleRef.get()?.dispose()
                continue
            }
            if (task.remainingTicks <= 0) {
                boundary.execute(featureKey, "scheduled-tick") { task.action() }
                if (task.periodTicks != null && !task.cancelled.get()) {
                    task.remainingTicks = task.periodTicks - 1
                } else {
                    task.cancelled.set(true)
                    tickTasks.remove(task)
                    task.handleRef.get()?.dispose()
                }
            } else {
                task.remainingTicks--
            }
        }
    }

    private fun wrapTaskHandle(kind: String, cleanup: () -> Unit): TaskHandle {
        val handle = tracker.track(kind, cleanup)
        return object : TaskHandle {
            override val resourceId: String = handle.resourceId
            override val kind: String = handle.kind
            override val isDisposed: Boolean get() = handle.isDisposed
            override fun dispose() = handle.dispose()
        }
    }

    companion object {
        const val MAX_CONCURRENT_ASYNC_PER_MODULE: Int = 4
        const val MAX_PENDING_ASYNC_PER_MODULE: Int = 64

        private val NO_OP_TASK_HANDLE: TaskHandle = object : TaskHandle {
            override val resourceId: String = "rejected-async-task"
            override val kind: String = "async-task"
            override val isDisposed: Boolean = true
            override fun dispose() = Unit
        }

        fun newDaemonExecutor(): ExecutorService =
            Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("skyblock-platform-vworker-", 0L).factory()
            )
    }
}
