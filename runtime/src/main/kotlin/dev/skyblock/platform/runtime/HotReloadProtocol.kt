package dev.skyblock.platform.runtime

import com.google.gson.Gson
import com.sun.net.httpserver.HttpServer
import dev.skyblock.platform.registry.ModuleChannel
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class HotReloadRequest(
    val moduleId: String,
    val archivePath: String,
)

data class HotReloadReply(
    val success: Boolean,
    val moduleId: String?,
    val durationMs: Long,
    val message: String,
    val violationCount: Int = 0,
)

/**
 * Localhost-only (127.0.0.1) hot-reload daemon embedded in the platform host.
 * Accepts authenticated reload triggers from Gradle tasks or file watchers and enforces
 * the full bytecode sandbox in local dev mode.
 */
class HotReloadServer(
    private val runtime: PlatformRuntime,
    requestedPort: Int = 0,
    val authToken: String = UUID.randomUUID().toString(),
) {
    private val gson = Gson()
    private val server: HttpServer = HttpServer.create(
        InetSocketAddress(InetAddress.getLoopbackAddress(), requestedPort),
        0,
    )
    private val running = AtomicBoolean(false)

    val port: Int get() = server.address.port
    val isRunning: Boolean get() = running.get()

    init {
        server.createContext("/health") { exchange ->
            val body = gson.toJson(mapOf("status" to "ok", "sandbox" to "enforced"))
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        server.createContext("/reload") { exchange ->
            if (!exchange.requestMethod.equals("POST", ignoreCase = true)) {
                exchange.sendResponseHeaders(405, -1)
                exchange.close()
                return@createContext
            }
            val tokenHeader = exchange.requestHeaders.getFirst("X-Platform-Dev-Token")
            if (tokenHeader != authToken) {
                exchange.sendResponseHeaders(403, -1)
                exchange.close()
                return@createContext
            }

            val reqBody = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            val req = gson.fromJson(reqBody, HotReloadRequest::class.java)
            val result = runtime.loadModuleFromArchive(
                archivePath = Path.of(req.archivePath),
                channel = ModuleChannel.LOCAL_DEV,
            )
            val reply = HotReloadReply(
                success = result.success,
                moduleId = result.moduleId,
                durationMs = result.durationMs,
                message = result.message,
                violationCount = result.sandboxViolations.size,
            )
            val bytes = gson.toJson(reply).toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (result.success) 200 else 422, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "skyblock-hot-reload").apply { isDaemon = true }
        }
    }

    fun start() {
        if (running.compareAndSet(false, true)) {
            server.start()
        }
    }

    fun stop() {
        if (running.compareAndSet(true, false)) {
            server.stop(0)
        }
    }
}

/**
 * Localhost client used by Gradle tasks or external dev tools to trigger hot reloads.
 */
class HotReloadClient(
    private val port: Int,
    private val token: String,
) {
    private val gson = Gson()
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()

    fun triggerReload(moduleId: String, archivePath: Path): HotReloadReply {
        val payload = gson.toJson(HotReloadRequest(moduleId, archivePath.toAbsolutePath().toString()))
        val request = HttpRequest.newBuilder()
            .uri(URI.create("http://127.0.0.1:$port/reload"))
            .header("Content-Type", "application/json")
            .header("X-Platform-Dev-Token", token)
            .POST(HttpRequest.BodyPublishers.ofString(payload))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        return gson.fromJson(response.body(), HotReloadReply::class.java)
    }
}

/**
 * File watcher monitoring a local module build output directory and automatically
 * invoking sandboxed hot reload when a module JAR is updated.
 */
class LocalWorkspaceWatcher(
    private val watchDir: Path,
    private val moduleId: String,
    private val targetFileName: String,
    private val onReload: (ModuleLoadResult) -> Unit,
    private val runtime: PlatformRuntime,
) : AutoCloseable {

    private val watchService = FileSystems.getDefault().newWatchService()
    private val active = AtomicBoolean(false)
    private var thread: Thread? = null

    fun start() {
        if (!active.compareAndSet(false, true)) return
        watchDir.register(
            watchService,
            StandardWatchEventKinds.ENTRY_CREATE,
            StandardWatchEventKinds.ENTRY_MODIFY,
        )
        thread = Thread({
            while (active.get()) {
                val key = try {
                    watchService.take()
                } catch (_: Throwable) {
                    break
                }
                for (event in key.pollEvents()) {
                    val changed = event.context() as? Path ?: continue
                    if (changed.fileName.toString() == targetFileName) {
                        val result = runtime.loadModuleFromArchive(
                            watchDir.resolve(changed),
                            ModuleChannel.LOCAL_DEV,
                        )
                        onReload(result)
                    }
                }
                if (!key.reset()) break
            }
        }, "skyblock-workspace-watcher-$moduleId").apply {
            isDaemon = true
            start()
        }
    }

    override fun close() {
        active.set(false)
        try {
            watchService.close()
        } catch (_: Throwable) {
        }
        thread?.interrupt()
    }
}
