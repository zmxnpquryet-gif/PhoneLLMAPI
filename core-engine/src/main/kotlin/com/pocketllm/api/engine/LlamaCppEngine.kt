package com.pocketllm.api.engine

import com.pocketllm.api.protocol.prompt.ModelPromptMetadata
import com.pocketllm.api.protocol.prompt.PromptFormat
import com.pocketllm.api.protocol.prompt.PromptMessage
import com.pocketllm.api.protocol.prompt.PromptTemplateEngine
import com.pocketllm.api.protocol.stream.StopSequenceFilter
import com.pocketllm.api.protocol.stream.ThinkingDelta
import com.pocketllm.api.protocol.stream.ThinkingStreamParser
import com.pocketllm.api.protocol.systemone.SystemOneRequest
import com.pocketllm.api.protocol.token.TokenEstimator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * [InferenceEngine] backed by a JNI [LlamaBridge].
 *
 * The native call is synchronous and token-driven. All stop-sequence handling and thinking
 * extraction happens on the callback thread without blocking, and the callback returns `false`
 * as soon as the client cancels or a stop sequence matches so the C++ decode loop can abort
 * immediately instead of generating to `maxTokens`.
 */
class LlamaCppEngine(
    private val bridge: LlamaBridge,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) : InferenceEngine {

    override val engineName: String = ENGINE_NAME

    /** Serializes load/unload/generate/embed so native handles are never replaced mid-use. */
    private val operationMutex = Mutex()
    private val stateLock = Any()

    @Volatile
    private var loadedInfo: LoadedModelInfo? = null

    @Volatile
    private var activeHandle: Long = INVALID_HANDLE

    @Volatile
    private var lastLoadDurationNs: Long = 0L

    override fun isLoaded(): Boolean = loadedInfo != null && activeHandle != INVALID_HANDLE

    override fun currentLoadedInfo(): LoadedModelInfo? {
        val snapshot = loadedInfo ?: return null
        val handle = activeHandle
        if (handle == INVALID_HANDLE) return snapshot
        val kvTokens = try {
            bridge.getKvCacheTokenCount(handle)
        } catch (_: Exception) {
            snapshot.kvCacheTokens
        }
        return if (kvTokens == snapshot.kvCacheTokens) {
            snapshot
        } else {
            snapshot.copy(kvCacheTokens = kvTokens.coerceAtLeast(0))
        }
    }

    override suspend fun loadModel(
        descriptor: ModelDescriptor,
        config: ModelLoadConfig,
    ): LoadedModelInfo = operationMutex.withLock {
        val path = descriptor.filePath?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Model '${descriptor.id}' has no file path to load")

        // A single engine owns a single native model. If a caller replaces the model without an
        // explicit unload, release the old context first so the native heap cannot leak.
        releaseCurrentLocked()

        val loadedAt = clock()
        val loadStartNs = System.nanoTime()
        // Cancellation may discard the result on the dispatch back from native IO.
        // Own the handle here until it has been handed over to the engine.
        var pendingHandle = INVALID_HANDLE
        try {
            val (handle, metadata, actualConfig) = withContext(ioDispatcher) {
                // Try the requested GPU offload first. If the device rejects it (driver issue, or
                // the model does not fit in GPU memory), degrade to partial offload before falling
                // back to the CPU. This keeps GPU acceleration usable for larger GGUFs.
                val attempts = if (config.gpuLayers != 0) {
                    listOf(config.gpuLayers, 64, 32, 16, 8, 0).distinct()
                } else {
                    listOf(0)
                }
                var newHandle = INVALID_HANDLE
                var usedConfig = config
                for (layers in attempts) {
                    val candidate = config.copy(gpuLayers = layers)
                    currentCoroutineContext().ensureActive()
                    newHandle = bridge.loadModel(path, candidate)
                    pendingHandle = newHandle
                    if (newHandle != INVALID_HANDLE) {
                        usedConfig = candidate
                        break
                    }
                }
                if (newHandle == INVALID_HANDLE) {
                    throw IllegalStateException("Native llama.cpp loader returned an invalid handle for '${descriptor.id}'")
                }
                val nativeMetadata = try {
                    bridge.getModelMetadata(newHandle)
                } catch (_: Exception) {
                    null
                }
                val effectiveLayers = nativeMetadata?.gpuLayers?.takeIf { it >= 0 } ?: usedConfig.gpuLayers
                Triple(newHandle, nativeMetadata, usedConfig.copy(gpuLayers = effectiveLayers))
            }
            currentCoroutineContext().ensureActive()
            val loadDurationNs = (System.nanoTime() - loadStartNs).coerceAtLeast(0L)

            val info = LoadedModelInfo(
                descriptor = descriptor,
                config = actualConfig,
                loadedAtEpochMs = loadedAt,
                expiresAtEpochMs = null,
                estimatedRamBytes = estimateRamBytes(descriptor, actualConfig, metadata),
                kvCacheTokens = 0,
                nativeMetadata = metadata,
            )
            synchronized(stateLock) {
                activeHandle = handle
                loadedInfo = info
                lastLoadDurationNs = loadDurationNs
            }
            pendingHandle = INVALID_HANDLE
            info
        } finally {
            if (pendingHandle != INVALID_HANDLE) releaseHandle(pendingHandle)
        }
    }

    override suspend fun unloadModel() {
        operationMutex.withLock { releaseCurrentLocked() }
    }

    override fun updateThreads(decodeThreads: Int, prefillThreads: Int, bigCoreMask: Long) {
        val handle = activeHandle
        if (handle == INVALID_HANDLE) return
        bridge.updateThreads(handle, decodeThreads, prefillThreads, bigCoreMask)
        synchronized(stateLock) {
            val info = loadedInfo
            if (info != null && activeHandle == handle) {
                loadedInfo = info.copy(
                    config = info.config.copy(
                        decodeThreads = decodeThreads,
                        prefillThreads = prefillThreads,
                        bigCoreMask = bigCoreMask,
                    ),
                )
            }
        }
    }

    override fun clearKvCache() {
        val handle = activeHandle
        if (handle == INVALID_HANDLE) return
        bridge.clearKvCache(handle)
        synchronized(stateLock) {
            val info = loadedInfo
            if (info != null && activeHandle == handle) {
                loadedInfo = info.copy(kvCacheTokens = 0)
            }
        }
    }

    override fun generate(request: GenerationRequest): Flow<GenerationEvent> =
        channelFlow {
            operationMutex.withLock {
                val info = loadedInfo
                val handle = activeHandle
                if (info == null || handle == INVALID_HANDLE) {
                    throw IllegalStateException("No model is loaded; load a model before generating")
                }

                val format = resolveFormat(info)
                val (thinkOpenTag, thinkCloseTag) = PromptTemplateEngine.thinkingTags(format)
                val messages = buildMessages(request)
                val shouldSuppressThinking = !request.enableThinking &&
                    (request.suppressThinking || info.descriptor.supportsThinking)
                val (promptText, startsInsideThinking) = resolvePromptText(
                    handle = handle,
                    request = request,
                    format = format,
                    messages = messages,
                    suppressThinking = shouldSuppressThinking,
                )
                val stopSequences = resolveStopSequences(request, format)
                val params = buildNativeParams(
                    request = request,
                    thinkOpenTag = thinkOpenTag,
                    thinkCloseTag = thinkCloseTag,
                    startsInsideThinking = startsInsideThinking,
                )
                val promptBytes = promptText.toByteArray(StandardCharsets.UTF_8)

                val stopFilter = StopSequenceFilter(stopSequences)
                val thinkingParser = if (
                    request.enableThinking || info.descriptor.supportsThinking || startsInsideThinking
                ) {
                    ThinkingStreamParser(
                        openTag = thinkOpenTag,
                        closeTag = thinkCloseTag,
                        startsInsideThinking = startsInsideThinking,
                    )
                } else {
                    null
                }
                val decoder = StreamingUtf8Decoder()
                val producer = this
                val decodeActive = AtomicBoolean(true)
                var channelClosed = false
                var pendingTokenDelta = 0

                fun emitDelta(delta: ThinkingDelta) {
                    if (delta.content.isEmpty() && delta.thinking.isEmpty()) return
                    val chunk = GenerationChunk(
                        text = delta.content,
                        thinking = delta.thinking,
                        tokenCountDelta = pendingTokenDelta,
                    )
                    pendingTokenDelta = 0
                    val result = producer.trySend(GenerationEvent.Token(chunk))
                    if (result.isFailure) channelClosed = true
                }

                fun feedFilteredText(text: String) {
                    if (text.isEmpty()) return
                    val delta = thinkingParser?.feed(text) ?: ThinkingDelta(content = text)
                    emitDelta(delta)
                }

                // Cancellation from the consumer closes the producer channel. This handler runs
                // immediately and tells native code to stop; the callback then returns false too.
                producer.invokeOnClose {
                    if (decodeActive.get()) {
                        try {
                            bridge.cancel(handle)
                        } catch (_: Exception) {
                            // Consumer is already gone; nothing else to report.
                        }
                    }
                }

                val startNs = System.nanoTime()
                val stats = try {
                    withContext(ioDispatcher) {
                        try {
                            val callback = NativeTokenCallback { utf8Bytes ->
                                if (!producer.isActive || channelClosed) return@NativeTokenCallback false
                                if (stopFilter.isStopped) return@NativeTokenCallback false

                                val decoded = decoder.decode(utf8Bytes, endOfInput = false)
                                pendingTokenDelta += 1
                                val filtered = stopFilter.feed(decoded)
                                feedFilteredText(filtered)

                                // Returning false is the immediate abort signal to the C++ decode
                                // loop: either a stop sequence matched, or the client went away.
                                !stopFilter.isStopped && !channelClosed && producer.isActive
                            }
                            bridge.generateStream(handle, promptBytes, params, callback)
                        } finally {
                            decodeActive.set(false)
                        }
                    }
                } catch (e: CancellationException) {
                    decodeActive.set(false)
                    try {
                        bridge.cancel(handle)
                    } catch (_: Exception) {
                        // Already cancelling.
                    }
                    throw e
                }

                // Flush filter/parser state that was held back for stop-sequence or tag prefix
                // detection. Never release text after a stop sequence has matched.
                if (!stopFilter.isStopped) {
                    val finalDecoded = decoder.finish()
                    if (finalDecoded.isNotEmpty()) {
                        feedFilteredText(stopFilter.feed(finalDecoded))
                    }
                    if (!stopFilter.isStopped) {
                        feedFilteredText(stopFilter.finish())
                    }
                }
                if (thinkingParser != null) {
                    emitDelta(thinkingParser.finish())
                }

                val elapsedNs = (System.nanoTime() - startNs).coerceAtLeast(0L)
                val finishReason = when {
                    stats.cancelled -> FINISH_CANCELLED
                    stopFilter.isStopped || stats.stoppedByEog -> FINISH_STOP
                    params.maxTokens > 0 && stats.completionTokens >= params.maxTokens -> FINISH_LENGTH
                    else -> FINISH_STOP
                }
                val metrics = GenerationMetrics(
                    loadDurationNs = lastLoadDurationNs,
                    promptEvalCount = stats.promptTokens,
                    promptEvalDurationNs = stats.promptEvalDurationNs,
                    evalCount = stats.completionTokens,
                    evalDurationNs = stats.evalDurationNs,
                    totalDurationNs = max(elapsedNs, stats.promptEvalDurationNs + stats.evalDurationNs),
                    kvCacheReusedTokens = stats.kvReusedTokens,
                )

                refreshKvCacheCount(handle, info)

                if (producer.isActive && !channelClosed) {
                    producer.send(GenerationEvent.Done(finishReason, metrics))
                }
            }
        }.buffer(Channel.UNLIMITED)

    override suspend fun embed(inputs: List<String>): EmbeddingOutput = operationMutex.withLock {
        val info = loadedInfo
        val handle = activeHandle
        if (info == null || handle == INVALID_HANDLE) {
            throw IllegalStateException("No model is loaded; load a model before embedding")
        }

        val startNs = System.nanoTime()
        val embeddings = withContext(ioDispatcher) {
            var remaining = MAX_EMBEDDING_VALUES
            inputs.map { text ->
                val vector = bridge.embed(handle, text.toByteArray(StandardCharsets.UTF_8))
                require(vector.size <= remaining) { "Embedding result exceeds output budget" }
                remaining -= vector.size
                vector.toList()
            }
        }
        val durationNs = (System.nanoTime() - startNs).coerceAtLeast(0L)
        val promptTokens = inputs.sumOf { TokenEstimator.estimateText(it) }
        refreshKvCacheCount(handle, info)

        EmbeddingOutput(
            embeddings = embeddings,
            promptTokens = promptTokens,
            totalDurationNs = durationNs,
        )
    }

    override suspend fun evaluateDecision(
        request: SystemOneRequest,
    ): SystemOneDecisionResult = operationMutex.withLock {
        val info = loadedInfo
        val handle = activeHandle
        if (info == null || handle == INVALID_HANDLE) {
            throw IllegalStateException("No model is loaded; load a model before evaluating System One decisions")
        }
        val format = resolveFormat(info)
        val result = withContext(ioDispatcher) {
            SystemOneDecisionEvaluator.evaluateNative(
                bridge = bridge,
                handle = handle,
                info = info,
                format = format,
                request = request,
            )
        }
        refreshKvCacheCount(handle, info)
        result
    }

    override fun cancelCurrent() {
        val handle = activeHandle
        if (handle == INVALID_HANDLE) return
        try {
            bridge.cancel(handle)
        } catch (_: Exception) {
            // Cancellation is best-effort; the stream itself will still observe cancellation.
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Prompt construction
    // ---------------------------------------------------------------------------------------------

    private fun resolveFormat(info: LoadedModelInfo): PromptFormat {
        val nativeMetadata = info.nativeMetadata
        return PromptTemplateEngine.detectFormat(
            modelId = info.descriptor.id,
            metadata = ModelPromptMetadata(
                name = info.descriptor.displayName.takeIf { it.isNotBlank() },
                architecture = nativeMetadata?.architecture?.takeIf { it.isNotBlank() }
                    ?: info.descriptor.family.takeIf { it.isNotBlank() },
                chatTemplate = nativeMetadata?.chatTemplate,
            ),
        )
    }

    /**
     * Resolves the effective chat messages. A request-level [GenerationRequest.systemPrompt]
     * becomes a leading system message unless the caller's messages already contain one.
     */
    private fun buildMessages(request: GenerationRequest): List<PromptMessage>? {
        val supplied = request.messages
        val system = request.systemPrompt?.takeIf { it.isNotBlank() }
        if (supplied != null) {
            if (system == null) return supplied
            val hasSystem = supplied.any {
                val role = it.role.trim().lowercase()
                role == "system" || role == "developer"
            }
            return if (hasSystem) supplied else listOf(PromptMessage("system", system)) + supplied
        }
        if (system != null) {
            return listOf(
                PromptMessage("system", system),
                PromptMessage("user", request.prompt.orEmpty()),
            )
        }
        return null
    }

    private fun resolvePromptText(
        handle: Long,
        request: GenerationRequest,
        format: PromptFormat,
        messages: List<PromptMessage>?,
        suppressThinking: Boolean,
    ): Pair<String, Boolean> {
        if (request.rawPrompt) {
            val raw = request.prompt ?: messages?.joinToString("\n") { it.content } ?: ""
            return raw to false
        }
        if (messages != null) {
            val roles = Array(messages.size) { messages[it].role }
            val contents = Array(messages.size) { messages[it].content }
            val nativeRendered = try {
                bridge.applyChatTemplate(handle, roles, contents, true)
            } catch (_: Exception) {
                null
            }
            val basePrompt = if (!nativeRendered.isNullOrBlank()) {
                nativeRendered
            } else {
                PromptTemplateEngine.render(
                    messages = messages,
                    format = format,
                    addGenerationPrompt = true,
                    includeBos = false,
                    enableThinking = false,
                    suppressThinking = false,
                )
            }
            return PromptTemplateEngine.applyThinkingDirective(
                renderedPrompt = basePrompt,
                format = format,
                enableThinking = request.enableThinking,
                suppressThinking = suppressThinking,
            )
        }
        // A plain completion prompt is passed through verbatim unless messages were supplied.
        return request.prompt.orEmpty() to false
    }

    private fun resolveStopSequences(request: GenerationRequest, format: PromptFormat): List<String> =
        (request.stopSequences + PromptTemplateEngine.defaultStopSequences(format))
            .filter { it.isNotEmpty() }
            .distinct()

    private fun buildNativeParams(
        request: GenerationRequest,
        thinkOpenTag: String,
        thinkCloseTag: String,
        startsInsideThinking: Boolean,
    ): NativeGenParams = NativeGenParams(
        maxTokens = request.maxTokens,
        temperature = request.temperature,
        topP = request.topP,
        topK = request.topK,
        minP = request.minP,
        repeatPenalty = request.repeatPenalty,
        repeatLastN = request.repeatLastN,
        presencePenalty = request.presencePenalty,
        frequencyPenalty = request.frequencyPenalty,
        seed = request.seed,
        jsonMode = request.jsonMode,
        thinkingBudgetTokens = if (request.enableThinking) request.thinkingBudgetTokens else 0,
        thinkingStartTag = thinkOpenTag,
        thinkingEndTag = thinkCloseTag,
        startsInsideThinking = startsInsideThinking,
    )

    // ---------------------------------------------------------------------------------------------
    // Lifecycle helpers
    // ---------------------------------------------------------------------------------------------

    private suspend fun releaseCurrentLocked() {
        val handle = synchronized(stateLock) {
            val previous = activeHandle
            activeHandle = INVALID_HANDLE
            loadedInfo = null
            lastLoadDurationNs = 0L
            previous
        }
        if (handle != INVALID_HANDLE) releaseHandle(handle)
    }

    private suspend fun releaseHandle(handle: Long) {
        withContext(NonCancellable + ioDispatcher) {
            try {
                bridge.cancel(handle)
            } catch (_: Exception) {
                // Best-effort.
            }
            bridge.unloadModel(handle)
        }
    }

    private suspend fun refreshKvCacheCount(handle: Long, fallbackInfo: LoadedModelInfo) {
        val kvTokens = try {
            withContext(ioDispatcher) { bridge.getKvCacheTokenCount(handle) }
        } catch (_: Exception) {
            fallbackInfo.kvCacheTokens
        }
        synchronized(stateLock) {
            val current = loadedInfo
            if (current != null && activeHandle == handle) {
                loadedInfo = current.copy(kvCacheTokens = kvTokens.coerceAtLeast(0))
            }
        }
    }

    private fun estimateRamBytes(
        descriptor: ModelDescriptor,
        config: ModelLoadConfig,
        metadata: NativeModelMetadata?,
    ): Long {
        val weightBytes = max(descriptor.sizeBytes, metadata?.modelSizeBytes ?: 0L)
        val layers = metadata?.layerCount ?: 0
        val embeddingDim = metadata?.embeddingDim ?: 0
        if (layers <= 0 || embeddingDim <= 0 || config.contextLength <= 0) {
            return weightBytes.coerceAtLeast(0L)
        }
        // K and V caches, two tensors per layer, one element per embedding dimension.
        val kvElementsPerToken = layers.toDouble() * embeddingDim.toDouble() * 2.0
        val kvBytes = (config.contextLength.toDouble() * kvElementsPerToken * config.kvCacheType.bytesPerElem)
            .toLong()
        return weightBytes.coerceAtLeast(0L) + kvBytes.coerceAtLeast(0L)
    }

    /** UTF-8 decoder that keeps incomplete multi-byte sequences across token callbacks. */
    private class StreamingUtf8Decoder {
        private val decoder: CharsetDecoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        private var pending: ByteArray = EMPTY_BYTES
        private var finished: Boolean = false

        fun decode(bytes: ByteArray, endOfInput: Boolean): String {
            if (finished) return ""
            if (bytes.isEmpty() && !endOfInput) return ""

            val data = if (pending.isEmpty()) {
                bytes
            } else {
                ByteArray(pending.size + bytes.size).also { combined ->
                    pending.copyInto(combined)
                    bytes.copyInto(combined, pending.size)
                }
            }
            val input = ByteBuffer.wrap(data)
            // UTF-8 produces at most one UTF-16 code unit per input byte for malformed input and
            // fewer for valid multi-byte sequences; a generous buffer removes any overflow risk.
            val output = CharBuffer.allocate(max(16, data.size * 3 + 4))
            decoder.decode(input, output, endOfInput)
            pending = if (input.hasRemaining()) {
                ByteArray(input.remaining()).also { rest -> input.get(rest) }
            } else {
                EMPTY_BYTES
            }
            if (endOfInput) {
                decoder.flush(output)
                decoder.reset()
                finished = true
            }
            output.flip()
            return output.toString()
        }

        fun finish(): String = decode(EMPTY_BYTES, endOfInput = true)

        private companion object {
            val EMPTY_BYTES = ByteArray(0)
        }
    }

    companion object {
        const val ENGINE_NAME: String = "llama.cpp"
        const val FINISH_STOP: String = "stop"
        const val FINISH_LENGTH: String = "length"
        const val FINISH_CANCELLED: String = "cancelled"
        private const val INVALID_HANDLE: Long = 0L
    }
}
