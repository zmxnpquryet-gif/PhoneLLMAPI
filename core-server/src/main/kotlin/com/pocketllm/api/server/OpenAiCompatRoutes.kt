package com.pocketllm.api.server

import com.pocketllm.api.engine.GenerationEvent
import com.pocketllm.api.engine.GenerationMetrics
import com.pocketllm.api.engine.GenerationRequest
import com.pocketllm.api.engine.ModelLifecycleManager
import com.pocketllm.api.engine.ModelNotFoundException
import com.pocketllm.api.protocol.ProtocolJson
import com.pocketllm.api.protocol.ThinkingParamParser
import com.pocketllm.api.protocol.openai.ChatChoice
import com.pocketllm.api.protocol.openai.ChatChunkChoice
import com.pocketllm.api.protocol.openai.ChatCompletionChunk
import com.pocketllm.api.protocol.openai.ChatCompletionRequest
import com.pocketllm.api.protocol.openai.ChatCompletionResponse
import com.pocketllm.api.protocol.openai.ChatDelta
import com.pocketllm.api.protocol.openai.ChatMessage
import com.pocketllm.api.protocol.openai.CompletionChoice
import com.pocketllm.api.protocol.openai.CompletionRequest
import com.pocketllm.api.protocol.openai.CompletionResponse
import com.pocketllm.api.protocol.openai.EmbeddingData
import com.pocketllm.api.protocol.openai.EmbeddingRequest
import com.pocketllm.api.protocol.openai.EmbeddingResponse
import com.pocketllm.api.protocol.openai.EmbeddingUsage
import com.pocketllm.api.protocol.openai.MessageContent
import com.pocketllm.api.protocol.openai.ModelListResponse
import com.pocketllm.api.protocol.openai.ModelObject
import com.pocketllm.api.protocol.openai.OpenAiErrorBody
import com.pocketllm.api.protocol.openai.OpenAiErrorResponse
import com.pocketllm.api.protocol.openai.Usage
import com.pocketllm.api.protocol.openai.asPlainText
import com.pocketllm.api.protocol.prompt.PromptMessage
import com.pocketllm.api.protocol.stream.SseFormatter
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.response.header
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.time.Instant
import java.util.UUID

internal fun Route.installOpenAiCompatRoutes(
    lifecycle: ModelLifecycleManager,
    configProvider: () -> ServerConfig,
    guard: DeviceGuardProvider,
    logStore: RequestLogStore,
) {
    get("/v1/models") {
        if (!configProvider().allowOpenAiCompat) {
            call.respondOpenAiError(HttpStatusCode.NotFound, "OpenAI compatibility endpoints are disabled")
            return@get
        }
        val models = lifecycle.installedModels.value.map { descriptor ->
            val createdEpoch = runCatching { Instant.parse(descriptor.modifiedAtIso).epochSecond }
                .getOrElse { System.currentTimeMillis() / 1000L }
            ModelObject(
                id = descriptor.id,
                created = createdEpoch,
                ownedBy = "pocketllm",
            )
        }
        call.respondJson(ModelListResponse.serializer(), ModelListResponse(data = models))
    }

    get("/v1/models/{id}") {
        if (!configProvider().allowOpenAiCompat) {
            call.respondOpenAiError(HttpStatusCode.NotFound, "OpenAI compatibility endpoints are disabled")
            return@get
        }
        val id = call.parameters["id"].orEmpty()
        val descriptor = lifecycle.findModel(id) ?: throw ModelNotFoundException(id)
        val createdEpoch = runCatching { Instant.parse(descriptor.modifiedAtIso).epochSecond }
            .getOrElse { System.currentTimeMillis() / 1000L }
        call.respondJson(
            ModelObject.serializer(),
            ModelObject(id = descriptor.id, created = createdEpoch, ownedBy = "pocketllm"),
        )
    }

    post("/v1/chat/completions") {
        val startedMs = System.currentTimeMillis()
        val clientIp = call.request.origin.remoteAddress
        val cfg = configProvider()
        if (!cfg.allowOpenAiCompat) {
            call.respondOpenAiError(HttpStatusCode.NotFound, "OpenAI compatibility endpoints are disabled")
            return@post
        }

        val req = call.decodeWireBody(ChatCompletionRequest.serializer())
        if (call.rejectDecisionModelInChat(lifecycle, req.model, logStore, "/v1/chat/completions", isOpenAi = true, startedMs)) {
            return@post
        }
        if (req.messages.isEmpty()) {
            call.respondOpenAiError(HttpStatusCode.BadRequest, "messages must not be empty", type = "invalid_request_error")
            return@post
        }

        if (!call.checkDeviceGuard(guard, logStore, "POST", "/v1/chat/completions", clientIp, req.model, startedMs, isOpenAi = true)) {
            return@post
        }

        val completionId = "chatcmpl-${UUID.randomUUID().toString().replace("-", "").take(24)}"
        val createdSec = startedMs / 1000L
        val keepAliveMs = resolveKeepAlive(null, cfg.defaultKeepAliveMs)
        val jsonMode = req.responseFormat?.type?.let {
            it.equals("json_object", ignoreCase = true) || it.equals("json_schema", ignoreCase = true)
        } ?: false
        val maxTok = (req.maxCompletionTokens ?: req.maxTokens ?: 512).coerceIn(1, 16_384)
        val descriptor = lifecycle.findModel(req.model)
        val thinking = ThinkingParamParser.resolve(
            think = req.think,
            reasoningEffort = req.reasoningEffort,
            enableThinking = req.enableThinking,
            thinkingBudget = req.thinkingBudget,
            defaultEnabled = cfg.defaultThinkingEnabled && (descriptor?.supportsThinking != false),
            defaultBudgetTokens = cfg.defaultThinkingBudgetTokens,
        )
        val genReq = GenerationRequest(
            modelId = req.model,
            messages = req.messages.map { PromptMessage(role = it.role, content = it.content?.asPlainText().orEmpty()) },
            maxTokens = maxTok,
            temperature = req.temperature?.toFloat() ?: 0.7f,
            topP = req.topP?.toFloat() ?: 0.9f,
            presencePenalty = req.presencePenalty?.toFloat() ?: 0.0f,
            frequencyPenalty = req.frequencyPenalty?.toFloat() ?: 0.0f,
            seed = req.seed ?: -1,
            stopSequences = req.stop.orEmpty(),
            jsonMode = jsonMode,
            enableThinking = thinking.enabled,
            thinkingBudgetTokens = thinking.budgetTokens,
            suppressThinking = thinking.explicitlyDisabled,
        )

        if (req.stream) {
            var finalMetrics = GenerationMetrics()
            var streamErr: String? = null
            val includeUsage = req.streamOptions?.includeUsage == true
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            call.response.header(HttpHeaders.Connection, "keep-alive")
            try {
                call.respondOutputStream(contentType = ContentType.Text.EventStream, status = HttpStatusCode.OK) {
                    val writer = this
                    try {
                        // First SSE frame establishes assistant role.
                        val roleChunk = ChatCompletionChunk(
                            id = completionId,
                            created = createdSec,
                            model = req.model,
                            choices = listOf(ChatChunkChoice(index = 0, delta = ChatDelta(role = "assistant"), finishReason = null)),
                            systemFingerprint = "pocketllm",
                        )
                        writer.writeSse(ProtocolJson.json.encodeToString(ChatCompletionChunk.serializer(), roleChunk))

                        lifecycle.generate(genReq, keepAliveMs = keepAliveMs).collect { event ->
                            when (event) {
                                is GenerationEvent.Token -> {
                                    val delta = ChatDelta(
                                        content = event.chunk.text.takeIf { it.isNotEmpty() },
                                        reasoningContent = event.chunk.thinking.takeIf { it.isNotEmpty() },
                                    )
                                    if (delta.content != null || delta.reasoningContent != null) {
                                        val chunk = ChatCompletionChunk(
                                            id = completionId,
                                            created = createdSec,
                                            model = req.model,
                                            choices = listOf(ChatChunkChoice(index = 0, delta = delta, finishReason = null)),
                                            systemFingerprint = "pocketllm",
                                        )
                                        writer.writeSse(ProtocolJson.json.encodeToString(ChatCompletionChunk.serializer(), chunk))
                                    }
                                }
                                is GenerationEvent.Done -> {
                                    finalMetrics = event.metrics
                                    val finishChunk = ChatCompletionChunk(
                                        id = completionId,
                                        created = createdSec,
                                        model = req.model,
                                        choices = listOf(
                                            ChatChunkChoice(
                                                index = 0,
                                                delta = ChatDelta(),
                                                finishReason = event.finishReason,
                                            ),
                                        ),
                                        systemFingerprint = "pocketllm",
                                    )
                                    writer.writeSse(ProtocolJson.json.encodeToString(ChatCompletionChunk.serializer(), finishChunk))

                                    if (includeUsage) {
                                        val usageChunk = ChatCompletionChunk(
                                            id = completionId,
                                            created = createdSec,
                                            model = req.model,
                                            choices = emptyList(),
                                            usage = Usage(
                                                promptTokens = event.metrics.promptEvalCount,
                                                completionTokens = event.metrics.evalCount,
                                                totalTokens = event.metrics.promptEvalCount + event.metrics.evalCount,
                                            ),
                                            systemFingerprint = "pocketllm",
                                        )
                                        writer.writeSse(ProtocolJson.json.encodeToString(ChatCompletionChunk.serializer(), usageChunk))
                                    }
                                    writer.write(SseFormatter.formatDone().toByteArray(Charsets.UTF_8))
                                    writer.flush()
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
                            val errObj = OpenAiErrorResponse(
                                OpenAiErrorBody(message = streamErr ?: "internal error", type = "server_error"),
                            )
                            writer.writeSse(ProtocolJson.json.encodeToString(OpenAiErrorResponse.serializer(), errObj))
                            writer.write(SseFormatter.formatDone().toByteArray(Charsets.UTF_8))
                            writer.flush()
                        }
                    }
                }
            } finally {
                logStore.record(
                    ApiRequestLog(
                        id = completionId,
                        timestampMs = startedMs,
                        method = "POST",
                        path = "/v1/chat/completions",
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
            val reasoningBuilder = StringBuilder()
            var finishReason = "stop"
            var metrics = GenerationMetrics()
            lifecycle.generate(genReq, keepAliveMs = keepAliveMs).collect { event ->
                when (event) {
                    is GenerationEvent.Token -> {
                        contentBuilder.append(event.chunk.text)
                        reasoningBuilder.append(event.chunk.thinking)
                    }
                    is GenerationEvent.Done -> {
                        finishReason = event.finishReason
                        metrics = event.metrics
                    }
                }
            }
            val response = ChatCompletionResponse(
                id = completionId,
                created = createdSec,
                model = req.model,
                choices = listOf(
                    ChatChoice(
                        index = 0,
                        message = ChatMessage(
                            role = "assistant",
                            content = MessageContent.Text(contentBuilder.toString()),
                            reasoningContent = reasoningBuilder.toString().takeIf { it.isNotEmpty() },
                        ),
                        finishReason = finishReason,
                    ),
                ),
                usage = Usage(
                    promptTokens = metrics.promptEvalCount,
                    completionTokens = metrics.evalCount,
                    totalTokens = metrics.promptEvalCount + metrics.evalCount,
                ),
                systemFingerprint = "pocketllm",
            )
            call.respondJson(ChatCompletionResponse.serializer(), response)
            logStore.record(
                ApiRequestLog(
                    id = completionId,
                    timestampMs = startedMs,
                    method = "POST",
                    path = "/v1/chat/completions",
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

    post("/v1/completions") {
        val startedMs = System.currentTimeMillis()
        val clientIp = call.request.origin.remoteAddress
        val cfg = configProvider()
        if (!cfg.allowOpenAiCompat) {
            call.respondOpenAiError(HttpStatusCode.NotFound, "OpenAI compatibility endpoints are disabled")
            return@post
        }

        val req = call.decodeWireBody(CompletionRequest.serializer())
        if (call.rejectDecisionModelInChat(lifecycle, req.model, logStore, "/v1/completions", isOpenAi = true, startedMs)) {
            return@post
        }
        val promptText = req.prompt?.joinToString(separator = "\n").orEmpty()
        if (!call.checkDeviceGuard(guard, logStore, "POST", "/v1/completions", clientIp, req.model, startedMs, isOpenAi = true)) {
            return@post
        }

        val completionId = "cmpl-${UUID.randomUUID().toString().replace("-", "").take(24)}"
        val createdSec = startedMs / 1000L
        val keepAliveMs = resolveKeepAlive(null, cfg.defaultKeepAliveMs)
        val genReq = GenerationRequest(
            modelId = req.model,
            prompt = promptText,
            rawPrompt = true,
            maxTokens = (req.maxTokens ?: 256).coerceIn(1, 16_384),
            temperature = req.temperature?.toFloat() ?: 0.7f,
            topP = req.topP?.toFloat() ?: 0.9f,
            presencePenalty = req.presencePenalty?.toFloat() ?: 0.0f,
            frequencyPenalty = req.frequencyPenalty?.toFloat() ?: 0.0f,
            seed = req.seed ?: -1,
            stopSequences = req.stop.orEmpty(),
        )

        if (req.stream) {
            var finalMetrics = GenerationMetrics()
            var streamErr: String? = null
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            try {
                call.respondOutputStream(contentType = ContentType.Text.EventStream, status = HttpStatusCode.OK) {
                    val writer = this
                    try {
                        lifecycle.generate(genReq, keepAliveMs = keepAliveMs).collect { event ->
                            when (event) {
                                is GenerationEvent.Token -> {
                                    if (event.chunk.text.isNotEmpty()) {
                                        val chunk = CompletionResponse(
                                            id = completionId,
                                            created = createdSec,
                                            model = req.model,
                                            choices = listOf(CompletionChoice(text = event.chunk.text, index = 0, finishReason = null)),
                                        )
                                        writer.writeSse(ProtocolJson.json.encodeToString(CompletionResponse.serializer(), chunk))
                                    }
                                }
                                is GenerationEvent.Done -> {
                                    finalMetrics = event.metrics
                                    val end = CompletionResponse(
                                        id = completionId,
                                        created = createdSec,
                                        model = req.model,
                                        choices = listOf(CompletionChoice(text = "", index = 0, finishReason = event.finishReason)),
                                        usage = if (req.streamOptions?.includeUsage == true) {
                                            Usage(
                                                promptTokens = event.metrics.promptEvalCount,
                                                completionTokens = event.metrics.evalCount,
                                                totalTokens = event.metrics.promptEvalCount + event.metrics.evalCount,
                                            )
                                        } else {
                                            null
                                        },
                                    )
                                    writer.writeSse(ProtocolJson.json.encodeToString(CompletionResponse.serializer(), end))
                                    writer.write(SseFormatter.formatDone().toByteArray(Charsets.UTF_8))
                                    writer.flush()
                                }
                            }
                        }
                    } catch (e: IOException) {
                        streamErr = "client disconnected"
                    } catch (e: CancellationException) {
                        streamErr = "cancelled"
                        throw e
                    }
                }
            } finally {
                logStore.record(
                    ApiRequestLog(
                        id = completionId,
                        timestampMs = startedMs,
                        method = "POST",
                        path = "/v1/completions",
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
            val sb = StringBuilder()
            if (req.echo) sb.append(promptText)
            var finishReason = "stop"
            var metrics = GenerationMetrics()
            lifecycle.generate(genReq, keepAliveMs = keepAliveMs).collect { event ->
                when (event) {
                    is GenerationEvent.Token -> sb.append(event.chunk.text)
                    is GenerationEvent.Done -> {
                        finishReason = event.finishReason
                        metrics = event.metrics
                    }
                }
            }
            val resp = CompletionResponse(
                id = completionId,
                created = createdSec,
                model = req.model,
                choices = listOf(CompletionChoice(text = sb.toString(), index = 0, finishReason = finishReason)),
                usage = Usage(
                    promptTokens = metrics.promptEvalCount,
                    completionTokens = metrics.evalCount,
                    totalTokens = metrics.promptEvalCount + metrics.evalCount,
                ),
            )
            call.respondJson(CompletionResponse.serializer(), resp)
            logStore.record(
                ApiRequestLog(
                    id = completionId,
                    timestampMs = startedMs,
                    method = "POST",
                    path = "/v1/completions",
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

    post("/v1/embeddings") {
        val startedMs = System.currentTimeMillis()
        val clientIp = call.request.origin.remoteAddress
        val cfg = configProvider()
        if (!cfg.allowOpenAiCompat) {
            call.respondOpenAiError(HttpStatusCode.NotFound, "OpenAI compatibility endpoints are disabled")
            return@post
        }

        val req = call.decodeWireBody(EmbeddingRequest.serializer(), EMBEDDING_BYTES)
        if (!call.checkDeviceGuard(guard, logStore, "POST", "/v1/embeddings", clientIp, req.model, startedMs, isOpenAi = true)) {
            return@post
        }

        val keepAliveMs = resolveKeepAlive(null, cfg.defaultKeepAliveMs)
        val inputs = req.resolvedInputs()
        val out = lifecycle.embed(req.model, inputs, keepAliveMs = keepAliveMs)
        val response = EmbeddingResponse(
            data = out.embeddings.mapIndexed { idx, vec -> EmbeddingData(embedding = vec, index = idx) },
            model = req.model,
            usage = EmbeddingUsage(promptTokens = out.promptTokens, totalTokens = out.promptTokens),
        )
        call.respondEmbedding(EmbeddingResponse.serializer(), response)
        logStore.record(
            ApiRequestLog(
                id = UUID.randomUUID().toString(),
                timestampMs = startedMs,
                method = "POST",
                path = "/v1/embeddings",
                clientIp = clientIp,
                model = req.model,
                statusCode = 200,
                latencyMs = System.currentTimeMillis() - startedMs,
                promptTokens = out.promptTokens,
            ),
        )
    }

    post("/v1/systemone") {
        call.handleSystemOneRequest(
            path = "/v1/systemone",
            isOpenAi = true,
            lifecycle = lifecycle,
            configProvider = configProvider,
            guard = guard,
            logStore = logStore,
        )
    }
}

internal suspend fun ApplicationCall.respondOpenAiError(
    status: HttpStatusCode,
    message: String,
    type: String = "invalid_request_error",
    code: String? = null,
) {
    respondJson(
        OpenAiErrorResponse.serializer(),
        OpenAiErrorResponse(OpenAiErrorBody(message = message, type = type, code = code)),
        status,
    )
}

private fun java.io.OutputStream.writeSse(jsonPayload: String) {
    write(SseFormatter.formatData(jsonPayload).toByteArray(Charsets.UTF_8))
    flush()
}
