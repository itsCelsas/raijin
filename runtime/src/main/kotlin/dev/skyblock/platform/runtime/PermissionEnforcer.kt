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
import java.net.URI
import java.net.http.HttpClient
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Isolated per-module storage directory that blocks path traversal and symlink escapes.
 */
class ScopedStorageImpl(
    private val moduleId: String,
    rootDir: Path,
) : ScopedStorageApi {

    private val canonicalRoot: Path = run {
        Files.createDirectories(rootDir)
        rootDir.toAbsolutePath().normalize()
    }

    private fun resolveContained(relativePath: String): Path {
        val cleaned = relativePath.trim()
        if (cleaned.startsWith("/") || cleaned.startsWith("\\") || cleaned.contains("..")) {
            throw SecurityException("Path traversal blocked for module '$moduleId': '$relativePath'")
        }
        val resolved = canonicalRoot.resolve(cleaned).normalize()
        if (!resolved.startsWith(canonicalRoot)) {
            throw SecurityException("Storage escape blocked for module '$moduleId': '$relativePath'")
        }
        if (Files.exists(resolved) && Files.isSymbolicLink(resolved)) {
            throw SecurityException("Symlink access blocked in module storage '$moduleId': '$relativePath'")
        }
        return resolved
    }

    override fun readText(relativePath: String): String? {
        val path = resolveContained(relativePath)
        return if (Files.isRegularFile(path)) Files.readString(path, StandardCharsets.UTF_8) else null
    }

    override fun writeText(relativePath: String, content: String) {
        val path = resolveContained(relativePath)
        Files.createDirectories(path.parent)
        Files.writeString(path, content, StandardCharsets.UTF_8)
    }

    override fun readBytes(relativePath: String): ByteArray? {
        val path = resolveContained(relativePath)
        return if (Files.isRegularFile(path)) Files.readAllBytes(path) else null
    }

    override fun writeBytes(relativePath: String, content: ByteArray) {
        val path = resolveContained(relativePath)
        Files.createDirectories(path.parent)
        Files.write(path, content)
    }

    override fun exists(relativePath: String): Boolean = Files.exists(resolveContained(relativePath))

    override fun delete(relativePath: String): Boolean = Files.deleteIfExists(resolveContained(relativePath))

    override fun listFiles(relativeDir: String): List<String> {
        val dir = if (relativeDir.isBlank()) canonicalRoot else resolveContained(relativeDir)
        if (!Files.isDirectory(dir)) return emptyList()
        return Files.list(dir).use { stream ->
            stream.map { it.fileName.toString() }.sorted().toList()
        }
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
        val resp = client.send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString())
        val headers = resp.headers().map().mapValues { it.value.joinToString(",") }
        return HttpResponse(statusCode = resp.statusCode(), body = resp.body(), headers = headers)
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
        if (scheme != "https" && scheme != "http") {
            throw CapabilityDeniedException(moduleId, "http", "Unsupported HTTP scheme '$scheme'")
        }
        val host = uri.host?.lowercase()
            ?: throw CapabilityDeniedException(moduleId, "http", "Missing host in URL '${request.url}'")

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

    override fun sendPartyMessage(message: String): ChatSendResult {
        requirePermission("chat.send.party")
        val sanitized = message.trim()
        assertNotDestructive(sanitized)
        if (!tryAcquire(safeTimestamps, safeBurstLimit)) {
            return ChatSendResult(ChatSendStatus.RATE_LIMITED, "Party chat rate limit reached")
        }
        outgoingSink("/pc $sanitized")
        return ChatSendResult(ChatSendStatus.SENT)
    }

    override fun sendGuildMessage(message: String): ChatSendResult {
        requirePermission("chat.send.guild")
        val sanitized = message.trim()
        assertNotDestructive(sanitized)
        if (!tryAcquire(safeTimestamps, safeBurstLimit)) {
            return ChatSendResult(ChatSendStatus.RATE_LIMITED, "Guild chat rate limit reached")
        }
        outgoingSink("/gc $sanitized")
        return ChatSendResult(ChatSendStatus.SENT)
    }

    override fun sendSafeCommand(command: String): ChatSendResult {
        requirePermission("chat.send.safe_commands")
        val normalized = normalizeCommand(command)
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
        val normalized = text.trim()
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
 */
class HostScheduler(
    private val boundary: FeatureBoundary,
    private val featureKey: FeatureKey,
    private val tracker: FeatureResourceTracker,
    private val sharedAsyncPool: ScheduledExecutorService,
) : SchedulerApi {

    internal data class TickTask(
        val id: String,
        var remainingTicks: Int,
        val periodTicks: Int?,
        val action: () -> Unit,
        val cancelled: AtomicBoolean = AtomicBoolean(false),
    )

    internal val tickTasks = CopyOnWriteArrayList<TickTask>()
    private val seq = AtomicInteger(0)

    override fun runLaterTicks(delayTicks: Int, action: () -> Unit): TaskHandle {
        val task = TickTask("tick-${seq.incrementAndGet()}", delayTicks.coerceAtLeast(1), null, action)
        tickTasks.add(task)
        return wrapTaskHandle("tick-task") {
            task.cancelled.set(true)
            tickTasks.remove(task)
        }
    }

    override fun runRepeatingTicks(initialDelayTicks: Int, periodTicks: Int, action: () -> Unit): TaskHandle {
        val task = TickTask(
            "repeat-${seq.incrementAndGet()}",
            initialDelayTicks.coerceAtLeast(0),
            periodTicks.coerceAtLeast(1),
            action,
        )
        tickTasks.add(task)
        return wrapTaskHandle("repeating-tick-task") {
            task.cancelled.set(true)
            tickTasks.remove(task)
        }
    }

    override fun runAsync(action: () -> Unit): TaskHandle {
        val future = sharedAsyncPool.submit {
            boundary.execute(featureKey, "async-task") { action() }
        }
        return wrapTaskHandle("async-task") {
            future.cancel(true)
        }
    }

    internal fun onHostTick() {
        val iterator = tickTasks.iterator()
        while (iterator.hasNext()) {
            val task = iterator.next()
            if (task.cancelled.get()) {
                tickTasks.remove(task)
                continue
            }
            if (task.remainingTicks <= 0) {
                boundary.execute(featureKey, "scheduled-tick") { task.action() }
                if (task.periodTicks != null && !task.cancelled.get()) {
                    task.remainingTicks = task.periodTicks - 1
                } else {
                    task.cancelled.set(true)
                    tickTasks.remove(task)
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
        fun newDaemonExecutor(): ScheduledExecutorService =
            Executors.newScheduledThreadPool(2) { runnable ->
                Thread(runnable, "skyblock-platform-worker").apply { isDaemon = true }
            }
    }
}
