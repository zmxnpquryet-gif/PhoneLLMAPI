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

    fun getBackendInfo(): String
}
