package com.pocketllm.api.engine

import com.pocketllm.api.protocol.stream.StopSequenceFilter
import com.pocketllm.api.protocol.stream.ThinkingDelta
import com.pocketllm.api.protocol.stream.ThinkingStreamParser
import com.pocketllm.api.protocol.systemone.SystemOneRequest
import com.pocketllm.api.protocol.token.TokenEstimator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Built-in, zero-download smoke-test engine for `pocketllm-diagnostic:latest`.
 *
 * It needs no GGUF and no native library, so API routes, streaming, cancellation, stop sequences,
 * JSON mode, thinking extraction, embeddings, and the whole UI pipeline can be exercised before a
 * real model is downloaded. The model itself is simulated with deterministic text, but the engine
 * obeys the same [InferenceEngine] contract as [LlamaCppEngine].
 *
 * @param tokenDelayMs artificial delay between streamed tokens. Use `0L` in automated tests.
 */
class DiagnosticLocalEngine(
    private val tokenDelayMs: Long = DEFAULT_TOKEN_DELAY_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : InferenceEngine {

    override val engineName: String = ENGINE_NAME

    private val operationMutex = Mutex()
    private val stateLock = Any()

    @Volatile
    private var loadedInfo: LoadedModelInfo? = null

    @Volatile
    private var lastLoadDurationNs: Long = 0L

    @Volatile
    private var activeRequest: ActiveRequest? = null

    private class ActiveRequest {
        val cancelled: AtomicBoolean = AtomicBoolean(false)
    }

    override fun isLoaded(): Boolean = loadedInfo != null

    override fun currentLoadedInfo(): LoadedModelInfo? = loadedInfo

    override suspend fun loadModel(
        descriptor: ModelDescriptor,
        config: ModelLoadConfig,
    ): LoadedModelInfo = operationMutex.withLock {
        val loadStartNs = System.nanoTime()
        val metadata = NativeModelMetadata(
            vocabSize = DEFAULT_VOCAB_SIZE,
            trainContextLength = config.contextLength.coerceAtLeast(1),
            embeddingDim = EMBEDDING_DIM,
            layerCount = DEFAULT_LAYER_COUNT,
            parameterCount = 0L,
            modelSizeBytes = VIRTUAL_SIZE_BYTES,
            chatTemplate = null,
            architecture = "diagnostic-local",
            description = "Built-in zero-download diagnostic and smoke-test engine",
        )
        val info = LoadedModelInfo(
            descriptor = descriptor,
            config = config,
            loadedAtEpochMs = clock(),
            expiresAtEpochMs = null,
            estimatedRamBytes = VIRTUAL_SIZE_BYTES,
            kvCacheTokens = 0,
            nativeMetadata = metadata,
        )
        val loadDurationNs = (System.nanoTime() - loadStartNs).coerceAtLeast(0L)
        synchronized(stateLock) {
            loadedInfo = info
            lastLoadDurationNs = loadDurationNs
        }
        info
    }

    override suspend fun unloadModel() {
        operationMutex.withLock {
            activeRequest?.cancelled?.set(true)
            synchronized(stateLock) {
                loadedInfo = null
                lastLoadDurationNs = 0L
                activeRequest = null
            }
        }
    }

    override fun updateThreads(decodeThreads: Int, prefillThreads: Int, bigCoreMask: Long) {
        synchronized(stateLock) {
            val info = loadedInfo ?: return
            loadedInfo = info.copy(
                config = info.config.copy(
                    decodeThreads = decodeThreads,
                    prefillThreads = prefillThreads,
                    bigCoreMask = bigCoreMask,
                ),
            )
        }
    }

    override suspend fun clearKvCache() {
        synchronized(stateLock) {
            val info = loadedInfo ?: return
            loadedInfo = info.copy(kvCacheTokens = 0)
        }
    }

    override fun generate(request: GenerationRequest): Flow<GenerationEvent> =
        channelFlow {
            operationMutex.withLock {
                val info = loadedInfo
                    ?: throw IllegalStateException("No model is loaded; load a model before generating")
                val active = ActiveRequest()
                activeRequest = active

                try {
                    val startNs = System.nanoTime()
                    val promptInput = resolveInput(request)
                    val promptTokens = estimatePromptTokens(request, promptInput)
                    val promptEvalDurationNs = if (promptTokens > 0) {
                        promptTokens.toLong() * PROMPT_NS_PER_TOKEN
                    } else {
                        0L
                    }

                    val rawOutput = buildRawOutput(request, promptInput)
                    val allTokens = tokenize(rawOutput)
                    val maxTokens = request.maxTokens.coerceAtLeast(0)
                    val generatedTokens = allTokens.take(maxTokens)
                    val hitMaxTokens = generatedTokens.size < allTokens.size

                    val stopFilter = StopSequenceFilter(
                        request.stopSequences.filter { it.isNotEmpty() }.distinct(),
                    )
                    val thinkingParser = if (request.enableThinking || info.descriptor.supportsThinking) {
                        ThinkingStreamParser()
                    } else {
                        null
                    }
                    val producer = this
                    var pendingTokenDelta = 0
                    var evalCount = 0
                    var cancelled = false

                    fun emitDelta(delta: ThinkingDelta) {
                        if (delta.content.isEmpty() && delta.thinking.isEmpty()) return
                        val chunk = GenerationChunk(
                            text = delta.content,
                            thinking = delta.thinking,
                            tokenCountDelta = pendingTokenDelta,
                        )
                        pendingTokenDelta = 0
                        producer.trySend(GenerationEvent.Token(chunk))
                    }

                    fun feedFilteredText(text: String) {
                        if (text.isEmpty()) return
                        val delta = thinkingParser?.feed(text) ?: ThinkingDelta(content = text)
                        emitDelta(delta)
                    }

                    val evalStartNs = System.nanoTime()
                    for (token in generatedTokens) {
                        if (active.cancelled.get()) {
                            cancelled = true
                            break
                        }
                        if (tokenDelayMs > 0L) {
                            delay(tokenDelayMs)
                        }
                        if (active.cancelled.get()) {
                            cancelled = true
                            break
                        }
                        evalCount += 1
                        pendingTokenDelta += 1
                        val filtered = stopFilter.feed(token)
                        feedFilteredText(filtered)
                        if (stopFilter.isStopped) break
                    }
                    var evalDurationNs = (System.nanoTime() - evalStartNs).coerceAtLeast(0L)

                    if (!stopFilter.isStopped) {
                        feedFilteredText(stopFilter.finish())
                    }
                    if (thinkingParser != null) {
                        emitDelta(thinkingParser.finish())
                    }

                    evalDurationNs = if (evalCount > 0) maxOf(evalDurationNs, 1L) else evalDurationNs
                    val totalDurationNs = maxOf(
                        (System.nanoTime() - startNs).coerceAtLeast(0L),
                        promptEvalDurationNs + evalDurationNs,
                    )
                    val finishReason = when {
                        cancelled -> LlamaCppEngine.FINISH_CANCELLED
                        stopFilter.isStopped -> LlamaCppEngine.FINISH_STOP
                        hitMaxTokens -> LlamaCppEngine.FINISH_LENGTH
                        else -> LlamaCppEngine.FINISH_STOP
                    }
                    val metrics = GenerationMetrics(
                        loadDurationNs = lastLoadDurationNs,
                        promptEvalCount = promptTokens,
                        promptEvalDurationNs = promptEvalDurationNs,
                        evalCount = evalCount,
                        evalDurationNs = evalDurationNs,
                        totalDurationNs = totalDurationNs,
                        kvCacheReusedTokens = 0,
                    )

                    synchronized(stateLock) {
                        val current = loadedInfo
                        if (current != null) {
                            val kv = (current.kvCacheTokens + promptTokens + evalCount)
                                .coerceAtMost(current.config.contextLength.coerceAtLeast(0))
                            loadedInfo = current.copy(kvCacheTokens = kv)
                        }
                    }

                    producer.send(GenerationEvent.Done(finishReason, metrics))
                } finally {
                    synchronized(stateLock) {
                        if (activeRequest === active) activeRequest = null
                    }
                }
            }
        }.buffer(Channel.UNLIMITED)

    override suspend fun embed(inputs: List<String>): EmbeddingOutput = operationMutex.withLock {
        val info = loadedInfo
            ?: throw IllegalStateException("No model is loaded; load a model before embedding")

        val startNs = System.nanoTime()
        val embeddings = withContext(ioDispatcher) {
            inputs.map { text -> deterministicEmbedding(text).toList() }
        }
        val durationNs = (System.nanoTime() - startNs).coerceAtLeast(0L)
        val promptTokens = inputs.sumOf { TokenEstimator.estimateText(it) }

        synchronized(stateLock) {
            val current = loadedInfo
            if (current != null) {
                loadedInfo = current.copy(
                    kvCacheTokens = promptTokens.coerceAtMost(current.config.contextLength.coerceAtLeast(0)),
                )
            }
        }

        EmbeddingOutput(
            embeddings = embeddings,
            promptTokens = promptTokens,
            totalDurationNs = durationNs,
        )
    }

    override suspend fun evaluateDecision(
        request: SystemOneRequest,
    ): SystemOneDecisionResult = operationMutex.withLock {
        loadedInfo ?: throw IllegalStateException("No model is loaded; load a model before evaluating System One decisions")
        withContext(ioDispatcher) {
            SystemOneDecisionEvaluator.evaluateDiagnostic(request)
        }
    }

    override fun cancelCurrent() {
        activeRequest?.cancelled?.set(true)
    }

    // ---------------------------------------------------------------------------------------------
    // Output synthesis
    // ---------------------------------------------------------------------------------------------

    private fun resolveInput(request: GenerationRequest): String {
        if (request.rawPrompt) {
            return request.prompt
                ?: request.messages?.joinToString("\n") { it.content }
                ?: request.systemPrompt
                ?: ""
        }
        val messages = request.messages
        if (messages != null) {
            val lastUser = messages.lastOrNull {
                val role = it.role.trim().lowercase()
                role == "user" || role == "human"
            }
            if (lastUser != null) return lastUser.content
            messages.lastOrNull()?.let { return it.content }
        }
        return request.prompt
            ?: request.systemPrompt
            ?: ""
    }

    private fun buildRawOutput(request: GenerationRequest, input: String): String {
        val echo = sanitizeEcho(input.trim().take(MAX_ECHO_CHARS))
        val content = if (request.jsonMode) {
            buildJsonObject {
                put("engine", JsonPrimitive(ENGINE_NAME))
                put("model", JsonPrimitive(MODEL_ID))
                put("ok", JsonPrimitive(true))
                put("diagnostic", JsonPrimitive(true))
                put("echo", JsonPrimitive(echo))
                put("max_tokens", JsonPrimitive(request.maxTokens))
                put("thinking", JsonPrimitive(request.enableThinking))
            }.toString()
        } else if (echo.isEmpty()) {
            "[$ENGINE_NAME] $MODEL_ID is ready. Streaming, cancellation, stop sequences, " +
                "JSON mode, thinking mode, and embeddings are available."
        } else {
            "[$ENGINE_NAME] $MODEL_ID is working. You said: \"$echo\""
        }

        if (!request.enableThinking) return content

        // The parser in the stream loop converts this block into GenerationChunk.thinking, exactly
        // like a real reasoning model's `<think>` output.
        val fullReasoning = buildString {
            append("The PocketLLM diagnostic engine received the request")
            if (request.jsonMode) append(" in JSON mode")
            if (request.thinkingBudgetTokens > 0) {
                append(" with a thinking budget of ${request.thinkingBudgetTokens} tokens")
            }
            append(". No real neural network is running; this deterministic response confirms ")
            append("that streaming and the API pipeline are connected.")
        }
        val reasoning = if (request.thinkingBudgetTokens in 1..64) {
            fullReasoning.split(' ').take(request.thinkingBudgetTokens.coerceAtLeast(4)).joinToString(" ")
        } else {
            fullReasoning
        }
        return "<think>$reasoning</think>\n$content"
    }

    private fun sanitizeEcho(text: String): String =
        text.replace("<think>", "< think >", ignoreCase = true)
            .replace("</think>", "< /think >", ignoreCase = true)

    private fun estimatePromptTokens(request: GenerationRequest, input: String): Int {
        var total = 0
        request.systemPrompt?.takeIf { it.isNotBlank() }?.let {
            total += TokenEstimator.estimateText(it)
        }
        val messages = request.messages
        if (messages != null) {
            messages.forEach { total += TokenEstimator.estimateText(it.content) + MESSAGE_OVERHEAD_TOKENS }
        } else {
            total += TokenEstimator.estimateText(input)
        }
        return total.coerceAtLeast(0)
    }

    private fun tokenize(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        return TOKEN_REGEX.findAll(text).map { it.value }.toList()
    }

    // ---------------------------------------------------------------------------------------------
    // Deterministic embeddings
    // ---------------------------------------------------------------------------------------------

    private fun deterministicEmbedding(
        text: String,
        dimensions: Int = EMBEDDING_DIM,
    ): FloatArray {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        // FNV-1a 64-bit hash gives a stable seed for the same input on every platform/run.
        var hash: ULong = FNV_OFFSET_BASIS
        for (byte in bytes) {
            hash = (hash xor (byte.toULong() and 0xFFuL)) * FNV_PRIME
        }

        var state = hash.toLong()
        val raw = FloatArray(dimensions) {
            state += GOLDEN_GAMMA
            var z = state
            z = (z xor (z ushr 30)) * MIX1
            z = (z xor (z ushr 27)) * MIX2
            z = z xor (z ushr 31)
            val unit = (z ushr 11).toDouble() / TWO_POW_53
            (unit * 2.0 - 1.0).toFloat()
        }

        var sumSq = 0.0
        for (value in raw) sumSq += value.toDouble() * value.toDouble()
        if (sumSq > 0.0 && sumSq.isFinite()) {
            val inverseNorm = (1.0 / sqrt(sumSq)).toFloat()
            for (index in raw.indices) raw[index] *= inverseNorm
        } else if (raw.isNotEmpty()) {
            raw[0] = 1.0f
        }
        return raw
    }

    companion object {
        const val ENGINE_NAME: String = "diagnostic-local"
        const val MODEL_ID: String = "pocketllm-diagnostic:latest"
        const val DIAGNOSTIC_MODEL_ID: String = MODEL_ID
        const val VIRTUAL_SIZE_BYTES: Long = 12L * 1024L * 1024L
        const val DIAGNOSTIC_VIRTUAL_SIZE_BYTES: Long = VIRTUAL_SIZE_BYTES
        const val EMBEDDING_DIM: Int = 384
        const val DEFAULT_TOKEN_DELAY_MS: Long = 12L

        private const val DEFAULT_VOCAB_SIZE: Int = 32_000
        private const val DEFAULT_LAYER_COUNT: Int = 1
        private const val MAX_ECHO_CHARS: Int = 300
        private const val MESSAGE_OVERHEAD_TOKENS: Int = 4
        private const val PROMPT_NS_PER_TOKEN: Long = 50_000L
        private const val TWO_POW_53: Double = 9_007_199_254_740_992.0

        private val TOKEN_REGEX: Regex = Regex("\\s+|\\S+")

        private val FNV_OFFSET_BASIS: ULong = 0xcbf29ce484222325uL
        private val FNV_PRIME: ULong = 0x100000001b3uL
        private const val GOLDEN_GAMMA: Long = -7046029254386353131L // 0x9E3779B97F4A7C15
        private const val MIX1: Long = -4658895280553007687L // 0xBF58476D1CE4E5B9
        private const val MIX2: Long = -7723592293110705685L // 0x94D049BB133111EB
    }
}
