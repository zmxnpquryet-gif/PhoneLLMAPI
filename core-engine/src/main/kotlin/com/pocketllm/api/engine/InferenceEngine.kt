package com.pocketllm.api.engine

import com.pocketllm.api.protocol.systemone.SystemOneRequest
import kotlinx.coroutines.flow.Flow

/**
 * High-level inference contract shared by the llama.cpp engine and the built-in diagnostic engine.
 *
 * Models are loaded one at a time. Callers are expected to serialize load/unload/generate; the
 * implementations additionally guard state so lifecycle calls cannot race with an active stream.
 */
interface InferenceEngine {
    val engineName: String

    fun isLoaded(): Boolean

    fun currentLoadedInfo(): LoadedModelInfo?

    suspend fun loadModel(descriptor: ModelDescriptor, config: ModelLoadConfig): LoadedModelInfo

    suspend fun unloadModel()

    fun updateThreads(decodeThreads: Int, prefillThreads: Int, bigCoreMask: Long)

    suspend fun clearKvCache()

    /**
     * Cold flow of token events followed by a single [GenerationEvent.Done].
     * Cancelling collection aborts native decoding as soon as possible.
     */
    fun generate(request: GenerationRequest): Flow<GenerationEvent>

    suspend fun embed(inputs: List<String>): EmbeddingOutput

    /** Evaluates a System One typed decision request (`choice`, `score`, `noul`). */
    suspend fun evaluateDecision(request: SystemOneRequest): SystemOneDecisionResult

    /** Requests cancellation of the currently running generation, if any. */
    fun cancelCurrent()
}
