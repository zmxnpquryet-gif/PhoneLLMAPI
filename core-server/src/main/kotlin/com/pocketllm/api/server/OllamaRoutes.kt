package com.pocketllm.api.server

import com.pocketllm.api.engine.GenerationEvent
import com.pocketllm.api.engine.GenerationMetrics
import com.pocketllm.api.engine.GenerationRequest
import com.pocketllm.api.engine.ModelDescriptor
import com.pocketllm.api.engine.ModelLifecycleManager
import com.pocketllm.api.engine.ModelLoadConfig
import com.pocketllm.api.engine.ModelNotFoundException
import com.pocketllm.api.protocol.ProtocolJson
import com.pocketllm.api.protocol.ThinkingParamParser
import com.pocketllm.api.protocol.ollama.KeepAliveParser
import com.pocketllm.api.protocol.ollama.OllamaChatRequest
import com.pocketllm.api.protocol.ollama.OllamaChatResponse
import com.pocketllm.api.protocol.ollama.OllamaDeleteRequest
import com.pocketllm.api.protocol.ollama.OllamaEmbedRequest
import com.pocketllm.api.protocol.ollama.OllamaEmbedResponse
import com.pocketllm.api.protocol.ollama.OllamaErrorResponse
import com.pocketllm.api.protocol.ollama.OllamaGenerateRequest
import com.pocketllm.api.protocol.ollama.OllamaGenerateResponse
import com.pocketllm.api.protocol.ollama.OllamaLegacyEmbeddingRequest
import com.pocketllm.api.protocol.ollama.OllamaLegacyEmbeddingResponse
import com.pocketllm.api.protocol.ollama.OllamaMessage
import com.pocketllm.api.protocol.ollama.OllamaModelDetails
import com.pocketllm.api.protocol.ollama.OllamaOptions
import com.pocketllm.api.protocol.ollama.OllamaPsResponse
import com.pocketllm.api.protocol.ollama.OllamaPullProgress
import com.pocketllm.api.protocol.ollama.OllamaPullRequest
import com.pocketllm.api.protocol.ollama.OllamaRunningModel
import com.pocketllm.api.protocol.ollama.OllamaShowRequest
import com.pocketllm.api.protocol.ollama.OllamaShowResponse
import com.pocketllm.api.protocol.ollama.OllamaTagModel
import com.pocketllm.api.protocol.ollama.OllamaTagsResponse
import com.pocketllm.api.protocol.ollama.OllamaVersionResponse
import com.pocketllm.api.protocol.prompt.PromptMessage
import com.pocketllm.api.protocol.stream.SseFormatter
import com.pocketllm.api.protocol.systemone.SystemOneRequest
import com.pocketllm.api.protocol.systemone.SystemOneResponse
import com.pocketllm.api.protocol.systemone.SystemOneUsage
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.request.receiveChannel
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.encodeToStream
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.time.Instant
import java.util.UUID

private val NdjsonContentType = ContentType.parse("application/x-ndjson")
private const val INFINITE_EXPIRES_AT = "9999-12-31T23:59:59Z"

internal fun Route.installOllamaRoutes(
    lifecycle: ModelLifecycleManager,
    configProvider: () -> ServerConfig,
    guard: DeviceGuardProvider,
    logStore: RequestLogStore,
    catalogBridge: ModelCatalogBridge,
) {
    get("/") {
        call.respondText("Ollama is running", ContentType.Text.Plain, HttpStatusCode.OK)
    }

    head("/") {
        call.respond(HttpStatusCode.OK)
    }

    suspend fun handleHealth(call: ApplicationCall) {
        val cfg = configProvider()
        // Liveness is public. Device and model details always need an actual key,
        // even in a local development configuration with authentication disabled.
        val key = ApiKeyAuthenticator.verifiedKeyIndex(
            call.request.headers[HttpHeaders.Authorization], call.request.headers["X-API-Key"], cfg,
        )
        if (key == null) {
            call.respondText("""{"status":"ok"}""", ContentType.Application.Json, HttpStatusCode.OK)
            return
        }
        val decision = guard.evaluate()
        val loaded = lifecycle.loadedModel.value
        val installed = lifecycle.installedModels.value
        val guardAllowed = decision is DeviceGuardDecision.Allowed
        val guardReason = (decision as? DeviceGuardDecision.Rejected)?.reason
        val payload = buildJsonObject {
            put("status", if (guardAllowed) "ok" else "degraded")
            put("version", cfg.serverVersion)
            if (loaded != null) {
                put("loaded_model", loaded.descriptor.id)
                put("kv_cache_tokens", loaded.kvCacheTokens)
            } else {
                put("loaded_model", JsonPrimitive(null as String?))
            }
            put("installed_model_count", installed.size)
            put("installed_models", buildJsonArray { installed.forEach { add(JsonPrimitive(it.id)) } })
            put("guard_allowed", guardAllowed)
            if (guardReason != null) put("guard_reason", guardReason)
        }
        call.respondText(payload.toString(), ContentType.Application.Json, HttpStatusCode.OK)
    }

    get("/health") { handleHealth(call) }
    get("/v1/health") { handleHealth(call) }

    get("/api/version") {
        val cfg = configProvider()
        call.respondJson(OllamaVersionResponse.serializer(), OllamaVersionResponse(cfg.serverVersion))
    }

    get("/api/tags") {
        val models = lifecycle.installedModels.value.map { it.toOllamaTagModel() }
        call.respondJson(OllamaTagsResponse.serializer(), OllamaTagsResponse(models))
    }

    get("/api/ps") {
        val loaded = lifecycle.loadedModel.value
        val models = if (loaded != null) {
            val expiresAt = loaded.expiresAtEpochMs?.let { Instant.ofEpochMilli(it).toString() }
                ?: INFINITE_EXPIRES_AT
            listOf(
                OllamaRunningModel(
                    name = loaded.descriptor.id,
                    model = loaded.descriptor.id,
                    size = loaded.descriptor.sizeBytes,
                    digest = loaded.descriptor.digest,
                    details = loaded.descriptor.toOllamaDetails(),
                    expiresAt = expiresAt,
                    sizeVram = loaded.estimatedRamBytes,
                    contextLength = loaded.config.contextLength,
                ),
            )
        } else {
            emptyList()
        }
        call.respondJson(OllamaPsResponse.serializer(), OllamaPsResponse(models))
    }

    post("/api/show") {
        val req = call.decodeWireBody(OllamaShowRequest.serializer(), METADATA_BYTES)
        val modelName = req.resolvedModel()
        if (modelName.isBlank()) {
            call.respondOllamaError(HttpStatusCode.BadRequest, "model is required")
            return@post
        }
        val descriptor = lifecycle.findModel(modelName)
            ?: throw ModelNotFoundException(modelName)
        val loaded = lifecycle.loadedModel.value?.takeIf { it.descriptor.id == descriptor.id }
        val meta = loaded?.nativeMetadata
        val modelInfo = buildMap<String, JsonElement> {
            put("general.architecture", JsonPrimitive(meta?.architecture ?: descriptor.family.lowercase()))
            put("general.parameter_count", JsonPrimitive(meta?.parameterCount ?: 0L))
            put("general.file_type", JsonPrimitive(descriptor.quantization))
            put("llama.context_length", JsonPrimitive(meta?.trainContextLength ?: descriptor.contextLength))
            if (meta != null && meta.embeddingDim > 0) {
                put("llama.embedding_length", JsonPrimitive(meta.embeddingDim))
            }
            if (meta != null && meta.layerCount > 0) {
                put("llama.block_count", JsonPrimitive(meta.layerCount))
            }
            if (meta != null && meta.vocabSize > 0) {
                put("tokenizer.vocab_size", JsonPrimitive(meta.vocabSize))
            }
        }
        val capabilities = buildList {
            if (descriptor.isEmbedding) {
                add("embedding")
            } else if (descriptor.isDecisionModel) {
                add("decision")
                add("systemone")
            } else {
                add("completion")
                if (descriptor.supportsThinking) add("thinking")
            }
        }
        val response = OllamaShowResponse(
            modelfile = "FROM ${descriptor.filePath ?: descriptor.id}",
            parameters = "num_ctx ${loaded?.config?.contextLength ?: descriptor.contextLength}",
            template = meta?.chatTemplate ?: "{{ .Prompt }}",
            details = descriptor.toOllamaDetails(),
            modelInfo = modelInfo,
            capabilities = capabilities,
        )
        call.respondJson(OllamaShowResponse.serializer(), response)
    }

    post("/api/generate") {
        val startedMs = System.currentTimeMillis()
        val clientIp = call.request.origin.remoteAddress
        val req = call.decodeWireBody(OllamaGenerateRequest.serializer())
        val configOverride = req.options.toConfigOverride(lifecycle, req.model)
        val cfg = configProvider()
        val keepAliveMs = resolveKeepAlive(req.keepAlive, cfg.defaultKeepAliveMs)

        if (call.rejectDecisionModelInChat(lifecycle, req.model, logStore, "/api/generate", isOpenAi = false, startedMs)) {
            return@post
        }

        // Official Ollama unload convention: empty prompt + keep_alive == 0
        if (req.prompt.isEmpty() && keepAliveMs == 0L) {
            lifecycle.unloadCurrent()
            val done = OllamaGenerateResponse(
                model = req.model,
                createdAt = Instant.now().toString(),
                response = "",
                done = true,
                doneReason = "unload",
            )
            call.respondJson(OllamaGenerateResponse.serializer(), done)
            logStore.record(
                ApiRequestLog(
                    id = UUID.randomUUID().toString(),
                    timestampMs = startedMs,
                    method = "POST",
                    path = "/api/generate",
                    clientIp = clientIp,
                    model = req.model,
                    statusCode = 200,
                    latencyMs = System.currentTimeMillis() - startedMs,
                ),
            )
            return@post
        }

        if (!call.checkDeviceGuard(guard, logStore, "POST", "/api/generate", clientIp, req.model, startedMs, isOpenAi = false)) {
            return@post
        }

        // Official Ollama preload convention: empty prompt loads model into memory
        if (req.prompt.isEmpty()) {
            val loadStart = System.nanoTime()
            lifecycle.ensureLoaded(req.model, configOverride = configOverride, keepAliveMs = keepAliveMs)
            val loadNs = System.nanoTime() - loadStart
            val done = OllamaGenerateResponse(
                model = req.model,
                createdAt = Instant.now().toString(),
                response = "",
                done = true,
                doneReason = "load",
                totalDuration = loadNs,
                loadDuration = loadNs,
            )
            call.respondJson(OllamaGenerateResponse.serializer(), done)
            logStore.record(
                ApiRequestLog(
                    id = UUID.randomUUID().toString(),
                    timestampMs = startedMs,
                    method = "POST",
                    path = "/api/generate",
                    clientIp = clientIp,
                    model = req.model,
                    statusCode = 200,
                    latencyMs = System.currentTimeMillis() - startedMs,
                ),
            )
            return@post
        }

        val genReq = req.toGenerationRequest(cfg)

        if (req.stream) {
            var finalMetrics = GenerationMetrics()
            var streamErr: String? = null
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            try {
                call.respondOutputStream(contentType = NdjsonContentType, status = HttpStatusCode.OK) {
                    val writer = this
                    try {
                        lifecycle.generate(genReq, keepAliveMs = keepAliveMs, configOverride = configOverride)
                            .collect { event ->
                                when (event) {
                                    is GenerationEvent.Token -> {
                                        val chunk = OllamaGenerateResponse(
                                            model = req.model,
                                            createdAt = Instant.now().toString(),
                                            response = event.chunk.text,
                                            thinking = event.chunk.thinking.takeIf { it.isNotEmpty() },
                                            done = false,
                                        )
                                        writer.writeNdjson(
                                            ProtocolJson.json.encodeToString(OllamaGenerateResponse.serializer(), chunk),
                                        )
                                    }
                                    is GenerationEvent.Done -> {
                                        finalMetrics = event.metrics
                                        val doneChunk = OllamaGenerateResponse(
                                            model = req.model,
                                            createdAt = Instant.now().toString(),
                                            response = "",
                                            done = true,
                                            doneReason = event.finishReason,
                                            totalDuration = event.metrics.totalDurationNs,
                                            loadDuration = event.metrics.loadDurationNs,
                                            promptEvalCount = event.metrics.promptEvalCount,
                                            promptEvalDuration = event.metrics.promptEvalDurationNs,
                                            evalCount = event.metrics.evalCount,
                                            evalDuration = event.metrics.evalDurationNs,
                                        )
                                        writer.writeNdjson(
                                            ProtocolJson.json.encodeToString(OllamaGenerateResponse.serializer(), doneChunk),
                                        )
                                    }
                                }
                            }
                    } catch (e: IOException) {
                        streamErr = "client disconnected"
                    } catch (e: CancellationException) {
                        streamErr = "cancelled"
                        throw e
                    } catch (e: Throwable) {
                        streamErr = e.message ?: e::class.simpleName
                        runCatching {
                            val err = OllamaErrorResponse(streamErr ?: "internal error")
                            writer.writeNdjson(ProtocolJson.json.encodeToString(OllamaErrorResponse.serializer(), err))
                        }
                    }
                }
            } finally {
                logStore.record(
                    ApiRequestLog(
                        id = UUID.randomUUID().toString(),
                        timestampMs = startedMs,
                        method = "POST",
                        path = "/api/generate",
                        clientIp = clientIp,
                        model = req.model,
                        statusCode = if (streamErr == null) 200 else 500,
                        latencyMs = System.currentTimeMillis() - startedMs,
                        promptTokens = finalMetrics.promptEvalCount,
                        completionTokens = finalMetrics.evalCount,
                        tokensPerSecond = finalMetrics.tokensPerSecond,
                        kvReusedTokens = finalMetrics.kvCacheReusedTokens,
                        isStreaming = true,
                        errorMessage = streamErr,
                    ),
                )
            }
        } else {
            val contentBuilder = StringBuilder()
            val thinkingBuilder = StringBuilder()
            var finishReason = "stop"
            var metrics = GenerationMetrics()
            lifecycle.generate(genReq, keepAliveMs = keepAliveMs, configOverride = configOverride)
                .collect { event ->
                    when (event) {
                        is GenerationEvent.Token -> {
                            contentBuilder.append(event.chunk.text)
                            thinkingBuilder.append(event.chunk.thinking)
                        }
                        is GenerationEvent.Done -> {
                            finishReason = event.finishReason
                            metrics = event.metrics
                        }
                    }
                }
            val response = OllamaGenerateResponse(
                model = req.model,
                createdAt = Instant.now().toString(),
                response = contentBuilder.toString(),
                thinking = thinkingBuilder.toString().takeIf { it.isNotEmpty() },
                done = true,
                doneReason = finishReason,
                totalDuration = metrics.totalDurationNs,
                loadDuration = metrics.loadDurationNs,
                promptEvalCount = metrics.promptEvalCount,
                promptEvalDuration = metrics.promptEvalDurationNs,
                evalCount = metrics.evalCount,
                evalDuration = metrics.evalDurationNs,
            )
            call.respondJson(OllamaGenerateResponse.serializer(), response)
            logStore.record(
                ApiRequestLog(
                    id = UUID.randomUUID().toString(),
                    timestampMs = startedMs,
                    method = "POST",
                    path = "/api/generate",
                    clientIp = clientIp,
                    model = req.model,
                    statusCode = 200,
                    latencyMs = System.currentTimeMillis() - startedMs,
                    promptTokens = metrics.promptEvalCount,
                    completionTokens = metrics.evalCount,
                    tokensPerSecond = metrics.tokensPerSecond,
                    kvReusedTokens = metrics.kvCacheReusedTokens,
                    isStreaming = false,
                ),
            )
        }
    }

    post("/api/chat") {
        val startedMs = System.currentTimeMillis()
        val clientIp = call.request.origin.remoteAddress
        val req = call.decodeWireBody(OllamaChatRequest.serializer())
        val configOverride = req.options.toConfigOverride(lifecycle, req.model)
        val cfg = configProvider()
        val keepAliveMs = resolveKeepAlive(req.keepAlive, cfg.defaultKeepAliveMs)

        if (call.rejectDecisionModelInChat(lifecycle, req.model, logStore, "/api/chat", isOpenAi = false, startedMs)) {
            return@post
        }

        // Official Ollama unload convention: empty messages + keep_alive == 0
        if (req.messages.isEmpty() && keepAliveMs == 0L) {
            lifecycle.unloadCurrent()
            val done = OllamaChatResponse(
                model = req.model,
                createdAt = Instant.now().toString(),
                message = OllamaMessage(role = "assistant", content = ""),
                done = true,
                doneReason = "unload",
            )
            call.respondJson(OllamaChatResponse.serializer(), done)
            return@post
        }

        if (!call.checkDeviceGuard(guard, logStore, "POST", "/api/chat", clientIp, req.model, startedMs, isOpenAi = false)) {
            return@post
        }

        // Official Ollama preload convention: empty messages loads model into memory
        if (req.messages.isEmpty()) {
            val loadStart = System.nanoTime()
            lifecycle.ensureLoaded(req.model, configOverride = configOverride, keepAliveMs = keepAliveMs)
            val loadNs = System.nanoTime() - loadStart
            val done = OllamaChatResponse(
                model = req.model,
                createdAt = Instant.now().toString(),
                message = OllamaMessage(role = "assistant", content = ""),
                done = true,
                doneReason = "load",
                totalDuration = loadNs,
                loadDuration = loadNs,
            )
            call.respondJson(OllamaChatResponse.serializer(), done)
            return@post
        }

        val genReq = req.toGenerationRequest(cfg)

        if (req.stream) {
            var finalMetrics = GenerationMetrics()
            var streamErr: String? = null
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            try {
                call.respondOutputStream(contentType = NdjsonContentType, status = HttpStatusCode.OK) {
                    val writer = this
                    try {
                        lifecycle.generate(genReq, keepAliveMs = keepAliveMs, configOverride = configOverride)
                            .collect { event ->
                                when (event) {
                                    is GenerationEvent.Token -> {
                                        val chunk = OllamaChatResponse(
                                            model = req.model,
                                            createdAt = Instant.now().toString(),
                                            message = OllamaMessage(
                                                role = "assistant",
                                                content = event.chunk.text,
                                                thinking = event.chunk.thinking.takeIf { it.isNotEmpty() },
                                            ),
                                            done = false,
                                        )
                                        writer.writeNdjson(
                                            ProtocolJson.json.encodeToString(OllamaChatResponse.serializer(), chunk),
                                        )
                                    }
                                    is GenerationEvent.Done -> {
                                        finalMetrics = event.metrics
                                        val doneChunk = OllamaChatResponse(
                                            model = req.model,
                                            createdAt = Instant.now().toString(),
                                            message = OllamaMessage(role = "assistant", content = ""),
                                            done = true,
                                            doneReason = event.finishReason,
                                            totalDuration = event.metrics.totalDurationNs,
                                            loadDuration = event.metrics.loadDurationNs,
                                            promptEvalCount = event.metrics.promptEvalCount,
                                            promptEvalDuration = event.metrics.promptEvalDurationNs,
                                            evalCount = event.metrics.evalCount,
                                            evalDuration = event.metrics.evalDurationNs,
                                        )
                                        writer.writeNdjson(
                                            ProtocolJson.json.encodeToString(OllamaChatResponse.serializer(), doneChunk),
                                        )
                                    }
                                }
                            }
                    } catch (e: IOException) {
                        streamErr = "client disconnected"
                    } catch (e: CancellationException) {
                        streamErr = "cancelled"
                        throw e
                    } catch (e: Throwable) {
                        streamErr = e.message ?: e::class.simpleName
                        runCatching {
                            val err = OllamaErrorResponse(streamErr ?: "internal error")
                            writer.writeNdjson(ProtocolJson.json.encodeToString(OllamaErrorResponse.serializer(), err))
                        }
                    }
                }
            } finally {
                logStore.record(
                    ApiRequestLog(
                        id = UUID.randomUUID().toString(),
                        timestampMs = startedMs,
                        method = "POST",
                        path = "/api/chat",
                        clientIp = clientIp,
                        model = req.model,
                        statusCode = if (streamErr == null) 200 else 500,
                        latencyMs = System.currentTimeMillis() - startedMs,
                        promptTokens = finalMetrics.promptEvalCount,
                        completionTokens = finalMetrics.evalCount,
                        tokensPerSecond = finalMetrics.tokensPerSecond,
                        kvReusedTokens = finalMetrics.kvCacheReusedTokens,
                        isStreaming = true,
                        errorMessage = streamErr,
                    ),
                )
            }
        } else {
            val contentBuilder = StringBuilder()
            val thinkingBuilder = StringBuilder()
            var finishReason = "stop"
            var metrics = GenerationMetrics()
            lifecycle.generate(genReq, keepAliveMs = keepAliveMs, configOverride = configOverride)
                .collect { event ->
                    when (event) {
                        is GenerationEvent.Token -> {
                            contentBuilder.append(event.chunk.text)
                            thinkingBuilder.append(event.chunk.thinking)
                        }
                        is GenerationEvent.Done -> {
                            finishReason = event.finishReason
                            metrics = event.metrics
                        }
                    }
                }
            val response = OllamaChatResponse(
                model = req.model,
                createdAt = Instant.now().toString(),
                message = OllamaMessage(
                    role = "assistant",
                    content = contentBuilder.toString(),
                    thinking = thinkingBuilder.toString().takeIf { it.isNotEmpty() },
                ),
                done = true,
                doneReason = finishReason,
                totalDuration = metrics.totalDurationNs,
                loadDuration = metrics.loadDurationNs,
                promptEvalCount = metrics.promptEvalCount,
                promptEvalDuration = metrics.promptEvalDurationNs,
                evalCount = metrics.evalCount,
                evalDuration = metrics.evalDurationNs,
            )
            call.respondJson(OllamaChatResponse.serializer(), response)
            logStore.record(
                ApiRequestLog(
                    id = UUID.randomUUID().toString(),
                    timestampMs = startedMs,
                    method = "POST",
                    path = "/api/chat",
                    clientIp = clientIp,
                    model = req.model,
                    statusCode = 200,
                    latencyMs = System.currentTimeMillis() - startedMs,
                    promptTokens = metrics.promptEvalCount,
                    completionTokens = metrics.evalCount,
                    tokensPerSecond = metrics.tokensPerSecond,
                    kvReusedTokens = metrics.kvCacheReusedTokens,
                    isStreaming = false,
                ),
            )
        }
    }

    post("/api/systemone") {
        call.handleSystemOneRequest(
            path = "/api/systemone",
            isOpenAi = false,
            lifecycle = lifecycle,
            configProvider = configProvider,
            guard = guard,
            logStore = logStore,
        )
    }

    post("/api/embed") {
        val startedMs = System.currentTimeMillis()
        val clientIp = call.request.origin.remoteAddress
        val req = call.decodeWireBody(OllamaEmbedRequest.serializer(), EMBEDDING_BYTES)
        if (!call.checkDeviceGuard(guard, logStore, "POST", "/api/embed", clientIp, req.model, startedMs, isOpenAi = false)) {
            return@post
        }
        val cfg = configProvider()
        val keepAliveMs = resolveKeepAlive(req.keepAlive, cfg.defaultKeepAliveMs)
        val inputs = req.resolvedInputs()
        val out = lifecycle.embed(req.model, inputs, keepAliveMs = keepAliveMs)
        val response = OllamaEmbedResponse(
            model = req.model,
            embeddings = out.embeddings,
            totalDuration = out.totalDurationNs,
            loadDuration = lifecycle.lastLoadDurationNs.value,
            promptEvalCount = out.promptTokens,
        )
        call.respondEmbedding(OllamaEmbedResponse.serializer(), response)
        logStore.record(
            ApiRequestLog(
                id = UUID.randomUUID().toString(),
                timestampMs = startedMs,
                method = "POST",
                path = "/api/embed",
                clientIp = clientIp,
                model = req.model,
                statusCode = 200,
                latencyMs = System.currentTimeMillis() - startedMs,
                promptTokens = out.promptTokens,
            ),
        )
    }

    post("/api/embeddings") {
        val startedMs = System.currentTimeMillis()
        val clientIp = call.request.origin.remoteAddress
        val req = call.decodeWireBody(OllamaLegacyEmbeddingRequest.serializer(), EMBEDDING_BYTES)
        if (!call.checkDeviceGuard(guard, logStore, "POST", "/api/embeddings", clientIp, req.model, startedMs, isOpenAi = false)) {
            return@post
        }
        val cfg = configProvider()
        val keepAliveMs = resolveKeepAlive(req.keepAlive, cfg.defaultKeepAliveMs)
        val out = lifecycle.embed(req.model, listOf(req.prompt), keepAliveMs = keepAliveMs)
        val response = OllamaLegacyEmbeddingResponse(embedding = out.embeddings.firstOrNull().orEmpty())
        call.respondEmbedding(OllamaLegacyEmbeddingResponse.serializer(), response)
        logStore.record(
            ApiRequestLog(
                id = UUID.randomUUID().toString(),
                timestampMs = startedMs,
                method = "POST",
                path = "/api/embeddings",
                clientIp = clientIp,
                model = req.model,
                statusCode = 200,
                latencyMs = System.currentTimeMillis() - startedMs,
                promptTokens = out.promptTokens,
            ),
        )
    }

    post("/api/pull") {
        val cfg = configProvider()
        if (!cfg.allowModelPull) {
            call.respondOllamaError(HttpStatusCode.Forbidden, "model pull is disabled in server settings")
            return@post
        }
        val req = call.decodeWireBody(OllamaPullRequest.serializer(), METADATA_BYTES)
        val modelName = req.resolvedModel()
        if (modelName.isBlank()) {
            call.respondOllamaError(HttpStatusCode.BadRequest, "model is required")
            return@post
        }
        if (req.stream) {
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            call.respondOutputStream(contentType = NdjsonContentType, status = HttpStatusCode.OK) {
                val writer = this
                try {
                    catalogBridge.pullModel(modelName).collect { progress ->
                        writer.writeNdjson(
                            ProtocolJson.json.encodeToString(OllamaPullProgress.serializer(), progress),
                        )
                    }
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    runCatching {
                        writer.writeNdjson(
                            ProtocolJson.json.encodeToString(
                                OllamaErrorResponse.serializer(),
                                OllamaErrorResponse(e.message ?: "pull failed"),
                            ),
                        )
                    }
                }
            }
        } else {
            var last = OllamaPullProgress(status = "success")
            catalogBridge.pullModel(modelName).collect { last = it }
            call.respondJson(OllamaPullProgress.serializer(), last)
        }
    }

    delete("/api/delete") {
        val req = call.decodeWireBody(OllamaDeleteRequest.serializer(), METADATA_BYTES)
        val modelName = req.resolvedModel()
        if (modelName.isBlank()) {
            call.respondOllamaError(HttpStatusCode.BadRequest, "model is required")
            return@delete
        }
        if (lifecycle.loadedModel.value?.descriptor?.id == modelName) {
            lifecycle.unloadCurrent()
        }
        val deleted = catalogBridge.deleteModel(modelName)
        if (!deleted) {
            throw ModelNotFoundException(modelName)
        }
        call.respond(HttpStatusCode.OK)
    }
}

private const val METADATA_BYTES = 8 * 1024
internal const val EMBEDDING_BYTES = 64 * 1024
private const val PROMPT_BYTES = 256 * 1024

internal class BodyLimitExceeded(val limit: Int) : RuntimeException()

internal suspend fun <T> ApplicationCall.decodeWireBody(
    deserializer: DeserializationStrategy<T>,
    limit: Int = PROMPT_BYTES,
): T {
    request.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.let {
        if (it > limit) throw BodyLimitExceeded(limit)
    }
    // Count bytes on the channel itself. This also covers chunked requests.
    val channel = receiveChannel()
    val buffer = ByteArray(8192)
    val bytes = ByteArrayOutputStream()
    while (true) {
        val count = channel.readAvailable(buffer, 0, minOf(buffer.size, limit - bytes.size() + 1))
        if (count < 0) break
        if (count > limit - bytes.size()) throw BodyLimitExceeded(limit)
        bytes.write(buffer, 0, count)
    }
    val raw = bytes.toString(Charsets.UTF_8.name())
    if (raw.isBlank()) {
        throw IllegalArgumentException("request body must not be empty")
    }
    return ProtocolJson.json.decodeFromString(deserializer, raw)
}

// Emit the bounded vector batch directly without constructing a second large JSON string.
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
internal suspend fun <T> ApplicationCall.respondEmbedding(
    serializer: kotlinx.serialization.SerializationStrategy<T>,
    value: T,
) {
    respondOutputStream(contentType = ContentType.Application.Json, status = HttpStatusCode.OK) {
        ProtocolJson.json.encodeToStream(serializer, value, this)
    }
}

internal suspend fun <T> ApplicationCall.respondJson(
    serializer: kotlinx.serialization.SerializationStrategy<T>,
    value: T,
    status: HttpStatusCode = HttpStatusCode.OK,
) {
    val encoded = ProtocolJson.json.encodeToString(serializer, value)
    respondText(encoded, ContentType.Application.Json, status)
}

internal suspend fun ApplicationCall.respondOllamaError(status: HttpStatusCode, message: String) {
    respondJson(OllamaErrorResponse.serializer(), OllamaErrorResponse(message), status)
}

internal fun java.io.OutputStream.writeNdjson(jsonLine: String) {
    write(SseFormatter.formatNdjsonLine(jsonLine).toByteArray(Charsets.UTF_8))
    flush()
}

internal fun resolveKeepAlive(element: JsonElement?, configDefaultMs: Long): Long {
    val normalizedDefault = when {
        configDefaultMs < 0L -> KeepAliveParser.INFINITE_MS
        else -> configDefaultMs
    }
    return KeepAliveParser.parseMillis(element, defaultMs = normalizedDefault)
}

internal suspend fun ApplicationCall.checkDeviceGuard(
    guard: DeviceGuardProvider,
    logStore: RequestLogStore,
    method: String,
    path: String,
    clientIp: String,
    model: String?,
    startedMs: Long,
    isOpenAi: Boolean,
): Boolean {
    return when (val decision = guard.evaluate()) {
        is DeviceGuardDecision.Allowed -> true
        is DeviceGuardDecision.Rejected -> {
            val status = HttpStatusCode.fromValue(decision.statusCode)
            response.header(HttpHeaders.RetryAfter, decision.retryAfterSeconds.coerceAtLeast(1).toString())
            if (isOpenAi) {
                respondOpenAiError(status, decision.reason, type = "server_error", code = "device_guard")
            } else {
                respondOllamaError(status, decision.reason)
            }
            logStore.record(
                ApiRequestLog(
                    id = UUID.randomUUID().toString(),
                    timestampMs = startedMs,
                    method = method,
                    path = path,
                    clientIp = clientIp,
                    model = model,
                    statusCode = decision.statusCode,
                    latencyMs = System.currentTimeMillis() - startedMs,
                    errorMessage = decision.reason,
                ),
            )
            false
        }
    }
}

private fun ModelDescriptor.toOllamaDetails(): OllamaModelDetails = OllamaModelDetails(
    parentModel = "",
    format = if (isBuiltInDiagnostic) "diagnostic" else "gguf",
    family = family,
    families = listOf(family),
    parameterSize = parameterSize,
    quantizationLevel = quantization,
)

private fun ModelDescriptor.toOllamaTagModel(): OllamaTagModel = OllamaTagModel(
    name = id,
    model = id,
    modifiedAt = modifiedAtIso,
    size = sizeBytes,
    digest = digest,
    details = toOllamaDetails(),
)

private fun JsonElement?.isJsonFormatRequested(): Boolean = when (this) {
    null -> false
    is JsonPrimitive -> content.equals("json", ignoreCase = true)
    is JsonObject -> true
    is JsonArray -> false
}

private fun OllamaOptions?.toConfigOverride(lifecycle: ModelLifecycleManager, model: String): ModelLoadConfig? {
    if (this == null || (numCtx == null && numBatch == null && numThread == null)) return null
    // Only the on-device settings may change native allocation sizes. Reject conflicting
    // overrides before entering a stream, handling keep_alive=0, or detaching any engine.
    val base = lifecycle.localLoadConfig(model)
    require(numCtx == null || numCtx == base.contextLength) { "Set num_ctx on the device" }
    require(numBatch == null || numBatch == base.batchSize) { "Set num_batch on the device" }
    val threads = numThread?.coerceIn(1, 16) ?: return null
    return base.copy(decodeThreads = threads, prefillThreads = threads)
}

private fun OllamaGenerateRequest.toGenerationRequest(cfg: ServerConfig): GenerationRequest {
    val opts = options
    val maxTok = when (val n = opts?.numPredict) {
        null -> 512
        -1 -> 4096
        -2 -> 4096
        else -> n.coerceIn(1, 16_384)
    }
    val thinking = ThinkingParamParser.resolve(
        think = think,
        thinkingBudget = opts?.resolvedThinkingBudget(),
        defaultEnabled = cfg.defaultThinkingEnabled,
        defaultBudgetTokens = cfg.defaultThinkingBudgetTokens,
    )
    return GenerationRequest(
        modelId = model,
        prompt = prompt,
        messages = null,
        systemPrompt = system,
        rawPrompt = raw,
        maxTokens = maxTok,
        temperature = opts?.temperature?.toFloat() ?: 0.7f,
        topP = opts?.topP?.toFloat() ?: 0.9f,
        topK = opts?.topK ?: 40,
        minP = opts?.minP?.toFloat() ?: 0.05f,
        repeatPenalty = opts?.repeatPenalty?.toFloat() ?: 1.1f,
        repeatLastN = opts?.repeatLastN ?: 64,
        presencePenalty = opts?.presencePenalty?.toFloat() ?: 0.0f,
        frequencyPenalty = opts?.frequencyPenalty?.toFloat() ?: 0.0f,
        seed = opts?.seed ?: -1,
        stopSequences = opts?.stop.orEmpty(),
        jsonMode = format.isJsonFormatRequested(),
        enableThinking = thinking.enabled,
        thinkingBudgetTokens = thinking.budgetTokens,
        suppressThinking = thinking.explicitlyDisabled,
    )
}

private fun OllamaChatRequest.toGenerationRequest(cfg: ServerConfig): GenerationRequest {
    val opts = options
    val maxTok = when (val n = opts?.numPredict) {
        null -> 512
        -1 -> 4096
        -2 -> 4096
        else -> n.coerceIn(1, 16_384)
    }
    val thinking = ThinkingParamParser.resolve(
        think = think,
        thinkingBudget = opts?.resolvedThinkingBudget(),
        defaultEnabled = cfg.defaultThinkingEnabled,
        defaultBudgetTokens = cfg.defaultThinkingBudgetTokens,
    )
    return GenerationRequest(
        modelId = model,
        prompt = null,
        messages = messages.map { PromptMessage(role = it.role, content = it.content) },
        systemPrompt = null,
        rawPrompt = false,
        maxTokens = maxTok,
        temperature = opts?.temperature?.toFloat() ?: 0.7f,
        topP = opts?.topP?.toFloat() ?: 0.9f,
        topK = opts?.topK ?: 40,
        minP = opts?.minP?.toFloat() ?: 0.05f,
        repeatPenalty = opts?.repeatPenalty?.toFloat() ?: 1.1f,
        repeatLastN = opts?.repeatLastN ?: 64,
        presencePenalty = opts?.presencePenalty?.toFloat() ?: 0.0f,
        frequencyPenalty = opts?.frequencyPenalty?.toFloat() ?: 0.0f,
        seed = opts?.seed ?: -1,
        stopSequences = opts?.stop.orEmpty(),
        jsonMode = format.isJsonFormatRequested(),
        enableThinking = thinking.enabled,
        thinkingBudgetTokens = thinking.budgetTokens,
        suppressThinking = thinking.explicitlyDisabled,
    )
}

internal suspend fun ApplicationCall.handleSystemOneRequest(
    path: String,
    isOpenAi: Boolean,
    lifecycle: ModelLifecycleManager,
    configProvider: () -> ServerConfig,
    guard: DeviceGuardProvider,
    logStore: RequestLogStore,
) {
    val startedMs = System.currentTimeMillis()
    val clientIp = request.origin.remoteAddress
    val cfg = configProvider()
    val req = decodeWireBody(SystemOneRequest.serializer())
    if (req.model.isBlank()) {
        if (isOpenAi) {
            respondOpenAiError(HttpStatusCode.BadRequest, "model must not be empty", type = "invalid_request_error")
        } else {
            respondOllamaError(HttpStatusCode.BadRequest, "model must not be empty")
        }
        return
    }
    if (req.questions.isEmpty()) {
        if (isOpenAi) {
            respondOpenAiError(HttpStatusCode.BadRequest, "questions must not be empty", type = "invalid_request_error")
        } else {
            respondOllamaError(HttpStatusCode.BadRequest, "questions must not be empty")
        }
        return
    }
    if (!checkDeviceGuard(guard, logStore, "POST", path, clientIp, req.model, startedMs, isOpenAi = isOpenAi)) {
        return
    }

    val keepAliveMs = resolveKeepAlive(req.keepAlive, cfg.defaultKeepAliveMs)
    val result = lifecycle.evaluateDecision(req, keepAliveMs = keepAliveMs)
    val response = SystemOneResponse(
        model = req.model,
        answers = result.answers,
        usage = SystemOneUsage(
            inputTokens = result.inputTokens,
            outputTokens = result.outputTokens,
        ),
    )
    respondJson(SystemOneResponse.serializer(), response)
    val durationNs = result.totalDurationNs.coerceAtLeast(1L)
    // A System One request generates one answer token per question in a single forward pass.
    // Report that answer throughput so the dashboard/logs show a meaningful tok/s value.
    val generatedTokens = result.outputTokens.coerceAtLeast(0)
    logStore.record(
        ApiRequestLog(
            id = UUID.randomUUID().toString(),
            timestampMs = startedMs,
            method = "POST",
            path = path,
            clientIp = clientIp,
            model = req.model,
            statusCode = 200,
            latencyMs = System.currentTimeMillis() - startedMs,
            promptTokens = result.inputTokens,
            completionTokens = result.outputTokens,
            tokensPerSecond = generatedTokens * 1_000_000_000.0 / durationNs,
            isStreaming = false,
        ),
    )
}
