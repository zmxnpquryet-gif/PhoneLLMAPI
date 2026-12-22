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
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.routing.routing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import java.util.concurrent.Semaphore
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
    val origins = configProvider().corsAllowedOrigins
    if (origins.isNotEmpty()) install(CORS) {
        if (origins.contains("*")) {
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
        exception<BodyLimitExceeded> { call, cause ->
            val msg = "Request exceeds ${cause.limit} bytes"
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.PayloadTooLarge, msg, type = "invalid_request_error")
            } else {
                call.respondOllamaError(HttpStatusCode.PayloadTooLarge, msg)
            }
        }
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

    // Bound processing before any body is read, including simultaneous streaming requests.
    val slots = Semaphore(16)
    intercept(ApplicationCallPipeline.Plugins) {
        if (!slots.tryAcquire()) {
            call.response.header(HttpHeaders.RetryAfter, "2")
            if (call.isOpenAiPath()) {
                call.respondOpenAiError(HttpStatusCode.ServiceUnavailable, "Server busy", type = "server_error")
            } else {
                call.respondOllamaError(HttpStatusCode.ServiceUnavailable, "Server busy")
            }
            finish()
            return@intercept
        }
        try {
            proceed()
        } finally {
            slots.release()
        }
    }

    // Protect all routes except explicit liveness checks and CORS preflight.
    intercept(ApplicationCallPipeline.Plugins) {
        val path = call.request.path()
        val method = call.request.httpMethod
        if (method == HttpMethod.Options) return@intercept
        if (path == "/" || path == "/health" || path == "/v1/health") return@intercept

        val cfg = configProvider()
        val authHeader = call.request.headers[HttpHeaders.Authorization]
        val xApiKey = call.request.headers["X-API-Key"]

        val keyIndex = if (cfg.requireAuth) ApiKeyAuthenticator.verifiedKeyIndex(authHeader, xApiKey, cfg) else null
        if (cfg.requireAuth && keyIndex == null) {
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

        val clientId = if (keyIndex != null) "key:$keyIndex" else {
            val address = call.request.local.remoteAddress.lowercase().removePrefix("::ffff:").substringBefore('%')
            "ip:$address"
        }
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

    init {
        lifecycle.updateQueueLimits(initialConfig.maxQueueSize, initialConfig.queueTimeoutMs)
    }

    fun updateConfig(newConfig: ServerConfig) {
        synchronized(lock) {
            lifecycle.updateQueueLimits(newConfig.maxQueueSize, newConfig.queueTimeoutMs)
            configRef.set(newConfig)
        }
    }

    fun start(config: ServerConfig = configRef.get()) {
        synchronized(lock) {
            updateConfig(config)
            if (engine != null) return
            _state.value = ServerState.Starting
            try {
                val created = startLoopbackServer(config)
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

    private fun startLoopbackServer(
        config: ServerConfig,
    ): EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration> {
        require(config.host == "127.0.0.1" || config.host == "::1") {
            "HTTP requires a loopback address. Use an authenticated encrypted tunnel for remote access."
        }
        val created = embeddedServer(
            factory = CIO,
            configure = {
                reuseAddress = true
                connectionIdleTimeoutSeconds = 60
                connector {
                    host = config.host
                    port = config.port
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
