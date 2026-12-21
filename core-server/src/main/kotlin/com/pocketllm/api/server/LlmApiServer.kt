package com.pocketllm.api.server

import com.pocketllm.api.engine.InferenceBusyException
import com.pocketllm.api.engine.ModelLifecycleManager
import com.pocketllm.api.engine.ModelLoadException
import com.pocketllm.api.engine.ModelNotFoundException
import com.pocketllm.api.engine.NativeEngineUnavailableException
import com.pocketllm.api.engine.QueueFullException
import com.pocketllm.api.engine.QueueTimeoutException
import com.pocketllm.api.protocol.ProtocolJson
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.routing.routing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** Live lifecycle state of the embedded Ktor CIO server. */
sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState
    data class Running(val host: String, val port: Int, val startedAtMs: Long) : ServerState
    data class Error(val message: String) : ServerState
}

/**
 * Installs PocketLLM's Ollama-first + OpenAI-compatible HTTP API module on any Ktor [Application].
 *
 * Exposed publicly so both [LlmApiServer] (CIO engine) and Ktor `testApplication` integration tests
 * execute the exact same middleware, auth, rate-limiting, CORS, error mapping, and routes.
 */
fun Application.configurePocketLlmApi(
    lifecycle: ModelLifecycleManager,
    configProvider: () -> ServerConfig,
    guard: DeviceGuardProvider = AlwaysAllowDeviceGuard,
    logStore: RequestLogStore = RequestLogStore(),
    catalogBridge: ModelCatalogBridge = UnsupportedModelCatalogBridge,
    rateLimiter: ClientRateLimiter = ClientRateLimiter { configProvider().rateLimitRpm },
) {
    install(CORS) {
        val origins = configProvider().corsAllowedOrigins
        if (origins.isEmpty() || origins.contains("*")) {
            anyHost()
        } else {
            origins.forEach { origin ->
                val clean = origin.removePrefix("https://").removePrefix("http://")
                val scheme = if (origin.startsWith("https://")) "https" else "http"
                allowHost(clean, schemes = listOf(scheme))
            }
        }
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowMethod(HttpMethod.Put)
        allowMethod(HttpMethod.Delete)
        allowMethod(HttpMethod.Options)
        allowMethod(HttpMethod.Head)
        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        allowHeader(HttpHeaders.Accept)
        allowHeader(HttpHeaders.CacheControl)
        allowHeader("X-API-Key")
        allowHeader("X-Requested-With")
        allowHeader("OpenAI-Organization")
        allowHeader("OpenAI-Beta")
        exposeHeader(HttpHeaders.RetryAfter)
        exposeHeader(HttpHeaders.ContentType)
    }

    install(ContentNegotiation) {
        json(ProtocolJson.json)
    }

    install(StatusPages) {
        exception<ModelNotFoundException> { call, cause ->
            val msg = cause.message ?: "model not found"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.NotFound, msg, type = "invalid_request_error", code = "model_not_found")
            } else {
                call.respondOllamaError(HttpStatusCode.NotFound, msg)
            }
        }
        exception<QueueFullException> { call, cause ->
            val msg = cause.message ?: "inference queue full"
            call.response.header(HttpHeaders.RetryAfter, "5")
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.TooManyRequests, msg, type = "rate_limit_error", code = "queue_full")
            } else {
                call.respondOllamaError(HttpStatusCode.TooManyRequests, msg)
            }
        }
        exception<QueueTimeoutException> { call, cause ->
            val msg = cause.message ?: "inference queue timeout"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.GatewayTimeout, msg, type = "server_error", code = "queue_timeout")
            } else {
                call.respondOllamaError(HttpStatusCode.GatewayTimeout, msg)
            }
        }
        exception<InferenceBusyException> { call, cause ->
            val msg = cause.message ?: "inference engine busy"
            call.response.header(HttpHeaders.RetryAfter, "2")
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.ServiceUnavailable, msg, type = "server_error", code = "engine_busy")
            } else {
                call.respondOllamaError(HttpStatusCode.ServiceUnavailable, msg)
            }
        }
        exception<NativeEngineUnavailableException> { call, cause ->
            val msg = cause.message ?: "native llama.cpp engine unavailable"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.ServiceUnavailable, msg, type = "server_error", code = "native_unavailable")
            } else {
                call.respondOllamaError(HttpStatusCode.ServiceUnavailable, msg)
            }
        }
        exception<ModelLoadException> { call, cause ->
            val msg = cause.message ?: "failed to load model"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.InternalServerError, msg, type = "server_error", code = "model_load_failed")
            } else {
                call.respondOllamaError(HttpStatusCode.InternalServerError, msg)
            }
        }
        exception<SerializationException> { call, cause ->
            val msg = "invalid JSON payload: ${cause.message}"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.BadRequest, msg, type = "invalid_request_error", code = "invalid_json")
            } else {
                call.respondOllamaError(HttpStatusCode.BadRequest, msg)
            }
        }
        exception<IllegalArgumentException> { call, cause ->
            val msg = cause.message ?: "invalid request"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.BadRequest, msg, type = "invalid_request_error")
            } else {
                call.respondOllamaError(HttpStatusCode.BadRequest, msg)
            }
        }
        exception<UnsupportedOperationException> { call, cause ->
            val msg = cause.message ?: "operation not supported"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.NotImplemented, msg, type = "server_error")
            } else {
                call.respondOllamaError(HttpStatusCode.NotImplemented, msg)
            }
        }
        exception<Throwable> { call, cause ->
            val msg = cause.message ?: "internal server error"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.InternalServerError, msg, type = "server_error")
            } else {
                call.respondOllamaError(HttpStatusCode.InternalServerError, msg)
            }
        }
    }

    // Authentication and per-client token-bucket rate limiting for /api/* and /v1/*.
    intercept(ApplicationCallPipeline.Plugins) {
        val path = call.request.path()
        val method = call.request.httpMethod
        if (method == HttpMethod.Options) return@intercept
        if (path == "/" || path == "/health" || path == "/v1/health") return@intercept
        if (!path.startsWith("/api/") && !path.startsWith("/v1/")) return@intercept

        val cfg = configProvider()
        val authHeader = call.request.headers[HttpHeaders.Authorization]
        val xApiKey = call.request.headers["X-API-Key"]

        if (!ApiKeyAuthenticator.isAuthorized(authHeader, xApiKey, cfg)) {
            call.response.header(HttpHeaders.WWWAuthenticate, "Bearer realm=\"pocketllm\"")
            val msg = "Invalid or missing API key"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.Unauthorized, msg, type = "authentication_error", code = "invalid_api_key")
            } else {
                call.respondOllamaError(HttpStatusCode.Unauthorized, msg)
            }
            finish()
            return@intercept
        }

        val clientId = ApiKeyAuthenticator.extractToken(authHeader, xApiKey)?.take(12)
            ?: call.request.origin.remoteAddress
        val rate = rateLimiter.check(clientId)
        if (!rate.allowed) {
            call.response.header(HttpHeaders.RetryAfter, rate.retryAfterSeconds.toString())
            val msg = "Rate limit exceeded; retry after ${rate.retryAfterSeconds}s"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.TooManyRequests, msg, type = "rate_limit_error", code = "rate_limit_exceeded")
            } else {
                call.respondOllamaError(HttpStatusCode.TooManyRequests, msg)
            }
            finish()
            return@intercept
        }
    }

    routing {
        installOllamaRoutes(
            lifecycle = lifecycle,
            configProvider = configProvider,
            guard = guard,
            logStore = logStore,
            catalogBridge = catalogBridge,
        )
        installOpenAiCompatRoutes(
            lifecycle = lifecycle,
            configProvider = configProvider,
            guard = guard,
            logStore = logStore,
        )
    }
}

private fun io.ktor.server.application.ApplicationCall.isOpenAiPath(): Boolean =
    request.path().startsWith("/v1/")

/**
 * Embedded Ktor CIO HTTP API server running directly on the Android device.
 */
class LlmApiServer(
    private val lifecycle: ModelLifecycleManager,
    initialConfig: ServerConfig = ServerConfig(),
    private val guard: DeviceGuardProvider = AlwaysAllowDeviceGuard,
    val logStore: RequestLogStore = RequestLogStore(),
    private val catalogBridge: ModelCatalogBridge = UnsupportedModelCatalogBridge,
) {
    private val lock = Any()
    private val configRef = AtomicReference(initialConfig)
    private val rateLimiter = ClientRateLimiter { configRef.get().rateLimitRpm }
    private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state: StateFlow<ServerState> = _state.asStateFlow()

    val currentConfig: ServerConfig
        get() = configRef.get()

    fun updateConfig(newConfig: ServerConfig) {
        configRef.set(newConfig)
    }

    fun start(config: ServerConfig = configRef.get()) {
        synchronized(lock) {
            configRef.set(config)
            if (engine != null) return
            _state.value = ServerState.Starting
            try {
                val created = startServerWithDualStackFallback(config)
                engine = created
                _state.value = ServerState.Running(
                    host = config.host,
                    port = config.port,
                    startedAtMs = System.currentTimeMillis(),
                )
            } catch (t: Throwable) {
                engine = null
                _state.value = ServerState.Error(t.message ?: "Failed to bind ${config.host}:${config.port}")
                throw t
            }
        }
    }

    /**
     * Binds Ktor CIO with `reuseAddress = true` and dual-stack wildcard support when
     * [ServerConfig.host] is `0.0.0.0`.
     *
     * On Android/Linux with `net.ipv6.bindv6only=0`, binding `"::"` accepts BOTH IPv4
     * (`192.168.x.x` LAN, `100.x.x.x` Tailscale, `127.0.0.1` loopback) and IPv6
     * (`fd7a:115c:a1e0::...` Tailscale IPv6 / MagicDNS `*.ts.net`). If IPv6 is unavailable
     * on the host kernel, we transparently fall back to IPv4 `0.0.0.0`.
     */
    private fun startServerWithDualStackFallback(
        config: ServerConfig,
    ): EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration> {
        val bindHost = config.host.trim()
        val isWildcardIpv4 = bindHost.isEmpty() || bindHost == "0.0.0.0" || bindHost == "*"
        val preferIpv4Only = System.getProperty("java.net.preferIPv4Stack").equals("true", ignoreCase = true)

        fun launchWithHosts(hosts: List<String>): EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration> {
            val created = embeddedServer(
                factory = CIO,
                configure = {
                    reuseAddress = true
                    // Keep idle keep-alive connections open. A short CIO idle timeout caused
                    // clients that poll infrequently to see the API as closed even though the
                    // listening socket was healthy.
                    connectionIdleTimeoutSeconds = 3_600
                    for (h in hosts) {
                        connector {
                            host = h
                            port = config.port
                        }
                    }
                },
            ) {
                configurePocketLlmApi(
                    lifecycle = lifecycle,
                    configProvider = { configRef.get() },
                    guard = guard,
                    logStore = logStore,
                    catalogBridge = catalogBridge,
                    rateLimiter = rateLimiter,
                )
            }
            try {
                created.start(wait = false)
                return created
            } catch (t: Throwable) {
                runCatching { created.stop(100L, 500L) }
                throw t
            }
        }

        if (isWildcardIpv4 && !preferIpv4Only) {
            val v6Only = isKernelBindV6Only()
            val dualHosts = if (v6Only && config.port > 0) listOf("0.0.0.0", "::") else listOf("::")
            val dualAttempt = runCatching { launchWithHosts(dualHosts) }
            if (dualAttempt.isSuccess) return dualAttempt.getOrThrow()
        }
        return launchWithHosts(listOf(if (bindHost.isEmpty() || bindHost == "*") "0.0.0.0" else bindHost))
    }

    private fun isKernelBindV6Only(): Boolean = runCatching {
        val file = File("/proc/sys/net/ipv6/bindv6only")
        file.isFile && file.readText().trim() == "1"
    }.getOrDefault(false)

    fun stop(gracePeriodMillis: Long = 500L, timeoutMillis: Long = 2000L) {
        val toStop = synchronized(lock) {
            val current = engine
            engine = null
            _state.value = ServerState.Stopped
            current
        }
        runCatching { toStop?.stop(gracePeriodMillis, timeoutMillis) }
    }

    suspend fun resolvedPort(): Int {
        val current = synchronized(lock) { engine } ?: return configRef.get().port
        val bound = runCatching { current.engine.resolvedConnectors().firstOrNull()?.port }.getOrNull()
        val effective = bound ?: configRef.get().port
        val currentState = _state.value
        if (currentState is ServerState.Running && currentState.port != effective) {
            _state.value = currentState.copy(port = effective)
        }
        return effective
    }
}
