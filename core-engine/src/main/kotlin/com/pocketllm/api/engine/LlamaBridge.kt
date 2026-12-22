package com.pocketllm.api.engine

/**
 * Sampling and generation parameters passed straight to the native llama.cpp layer.
 * Stop sequences are intentionally absent: the Kotlin engine enforces them in the token callback
 * so decode can be aborted immediately.
 */
data class NativeGenParams(
    val maxTokens: Int = 512,
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.1f,
    val repeatLastN: Int = 64,
    val presencePenalty: Float = 0.0f,
    val frequencyPenalty: Float = 0.0f,
    val seed: Int = -1,
    val jsonMode: Boolean = false,
    /** `-1` = unlimited when thinking is enabled, `0` = disabled, `> 0` = max thinking tokens. */
    val thinkingBudgetTokens: Int = -1,
    val thinkingStartTag: String = "<think>",
    val thinkingEndTag: String = "</think>",
    val startsInsideThinking: Boolean = false,
)

/** Statistics returned by a native generation call. */
data class NativeGenStats(
    val promptTokens: Int,
    val completionTokens: Int,
    val kvReusedTokens: Int,
    val promptEvalDurationNs: Long,
    val evalDurationNs: Long,
    val stoppedByEog: Boolean,
    val cancelled: Boolean,
)

/**
 * Token callback invoked synchronously by [LlamaBridge.generateStream].
 * Returning `false` asks the native loop to stop decoding immediately.
 */
fun interface NativeTokenCallback {
    fun onToken(utf8Bytes: ByteArray): Boolean
}

/**
 * JNI-facing native backend contract. Implementations are expected to be thread-safe enough for
 * one generation per handle with cancellation from another thread.
 */
interface LlamaBridge {
    fun isNativeLibraryLoaded(): Boolean

    fun initBackend(nativeLibDir: String?): Boolean

    /** Loads a GGUF model and returns a non-zero native handle. */
    fun loadModel(path: String, config: ModelLoadConfig): Long

    fun unloadModel(handle: Long)

    /** Discard the idle context and its cache, retaining model weights and tuning. */
    fun releaseInferenceContext(handle: Long): Boolean

    /** Idempotent. Failure leaves the model loaded and the context retryable. */
    fun ensureInferenceContext(handle: Long): Boolean

    fun isContextReady(handle: Long): Boolean

    fun getModelMetadata(handle: Long): NativeModelMetadata

    fun updateThreads(handle: Long, decodeThreads: Int, prefillThreads: Int, bigCoreMask: Long)

    fun clearKvCache(handle: Long)

    fun getKvCacheTokenCount(handle: Long): Int

    /**
     * Applies the model's chat template from GGUF metadata.
     * Returns `null` when the model has no usable template.
     */
    fun applyChatTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean,
    ): String?

    fun generateStream(
        handle: Long,
        promptUtf8: ByteArray,
        params: NativeGenParams,
        callback: NativeTokenCallback,
    ): NativeGenStats

    fun cancel(handle: Long)

    /** Returns the embedding for one input; implementations should mean-pool and normalize. */
    fun embed(handle: Long, textUtf8: ByteArray): FloatArray

    /**
     * Runs a single forward pass over [promptUtf8] (no generation) and reads the last-token logits
     * for each option in [labelCandidates]. Each entry may list comma-separated single-token
     * spelling variants (e.g. `"yes,Yes,YES"`), taking the maximum logit across variants.
     *
     * Returns `[promptTokenCount.toFloat(), score_0, score_1, ...]`, or empty if unavailable.
     */
    fun scoreNextTokenLogits(
        handle: Long,
        promptUtf8: ByteArray,
        labelCandidates: Array<String>,
    ): FloatArray = FloatArray(0)

    /**
     * Runs an encoder/marker forward pass over [promptUtf8] for Laya/Julia-1 style System One
     * models and returns `[promptTokenCount.toFloat(), score_0, score_1, ...]` read from column
     * [columnIndex] (`0` = choice, `1` = score, `2` = noul) at each mask marker position.
     */
    fun scoreMarkerEmbeddings(
        handle: Long,
        promptUtf8: ByteArray,
        columnIndex: Int,
        maxHeadTokens: Int = 0,
    ): FloatArray = FloatArray(0)

    fun getBackendInfo(): String
}
