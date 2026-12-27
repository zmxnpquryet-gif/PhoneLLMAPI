package com.pocketllm.api.engine

import com.pocketllm.api.protocol.prompt.PromptMessage
import com.pocketllm.api.protocol.systemone.SystemOneAnswer

/**
 * KV cache element storage type used by the native llama.cpp context.
 *
 * [bytesPerElem] is the approximate number of bytes per cached K/V element and is used for RAM
 * estimates only; the native bridge does the actual allocation.
 */
enum class KvCacheType(
    val nativeCode: Int,
    val displayLabel: String,
    val bytesPerElem: Float,
) {
    F16(0, "FP16 (High Precision)", 2.0f),
    Q8_0(1, "Q8_0 (Balanced)", 1.06f),
    Q4_0(2, "Q4_0 (Compact)", 0.56f),
}

/** High-level tuning presets exposed in the UI. */
enum class OptimizationProfile(val displayName: String) {
    EXTREME_SPEED("Speed"),
    BALANCED("Balanced"),
    ULTRA_LOW_RAM("Low RAM"),
    QUALITY("Quality"),
}

/** Everything the engine needs to know about a model before loading it. */
data class ModelDescriptor(
    val id: String,
    val displayName: String,
    val filePath: String? = null,
    val sizeBytes: Long,
    val digest: String,
    val modifiedAtIso: String,
    val family: String = "llama",
    val parameterSize: String = "",
    val quantization: String = "Q4_K_M",
    val contextLength: Int = 4096,
    val supportsThinking: Boolean = false,
    val isEmbedding: Boolean = false,
    val isDecisionModel: Boolean = false,
    val isBuiltInDiagnostic: Boolean = false,
)

/** Native context / scheduling configuration for loading a model. */
data class ModelLoadConfig(
    val contextLength: Int = 4096,
    val batchSize: Int = 512,
    val ubatchSize: Int = 256,
    val decodeThreads: Int = 4,
    val prefillThreads: Int = 6,
    val kvCacheType: KvCacheType = KvCacheType.Q8_0,
    val flashAttention: Boolean = true,
    val useMmap: Boolean = true,
    val pinBigCores: Boolean = true,
    val bigCoreMask: Long = 0L,
    val embeddingsEnabled: Boolean = false,
    /** `0` keeps every layer on the CPU; `> 0` offloads up to that many layers to a GPU. */
    val gpuLayers: Int = 0,
)

/** A chat or completion request handed to an [InferenceEngine]. */
data class GenerationRequest(
    val modelId: String,
    val prompt: String? = null,
    val messages: List<PromptMessage>? = null,
    val systemPrompt: String? = null,
    val rawPrompt: Boolean = false,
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
    val stopSequences: List<String> = emptyList(),
    val jsonMode: Boolean = false,
    val enableThinking: Boolean = false,
    /** `0` = off, `-1` = unlimited when enabled, `> 0` = max thinking tokens before closing. */
    val thinkingBudgetTokens: Int = -1,
    /** Explicitly suppress `<think>` on thinking-capable models when [enableThinking] is false. */
    val suppressThinking: Boolean = false,
)

/**
 * One streamed piece of output. [text] is user-visible content, [thinking] is reasoning content
 * extracted from `<think>...</think>` blocks, and [tokenCountDelta] is the number of model tokens
 * represented by this chunk (it may be greater than one when output was buffered).
 */
data class GenerationChunk(
    val text: String,
    val thinking: String = "",
    val tokenCountDelta: Int = 1,
)

/** Generation telemetry. Durations are nanoseconds; counts are model tokens. */
data class GenerationMetrics(
    val loadDurationNs: Long = 0L,
    val promptEvalCount: Int = 0,
    val promptEvalDurationNs: Long = 0L,
    val evalCount: Int = 0,
    val evalDurationNs: Long = 0L,
    val totalDurationNs: Long = 0L,
    val kvCacheReusedTokens: Int = 0,
) {
    val tokensPerSecond: Double
        get() = if (evalDurationNs > 0 && evalCount > 0) {
            evalCount * 1_000_000_000.0 / evalDurationNs
        } else {
            0.0
        }
}

/** Events produced by [InferenceEngine.generate]. */
sealed interface GenerationEvent {
    /** Incremental output. */
    data class Token(val chunk: GenerationChunk) : GenerationEvent

    /** Terminal event carrying the reason and generation telemetry. */
    data class Done(
        val finishReason: String,
        val metrics: GenerationMetrics,
    ) : GenerationEvent
}

/** Result of embedding one or more inputs. */
data class EmbeddingOutput(
    val embeddings: List<List<Float>>,
    val promptTokens: Int,
    val totalDurationNs: Long,
)

/** Result of a System One typed decision request (`POST /v1/systemone`). */
data class SystemOneDecisionResult(
    val answers: Map<String, SystemOneAnswer>,
    val inputTokens: Int,
    val outputTokens: Int = 1,
    val totalDurationNs: Long = 0L,
)

/** Metadata reported by the native llama.cpp model loader. */
data class NativeModelMetadata(
    val vocabSize: Int = 0,
    val trainContextLength: Int = 4096,
    val embeddingDim: Int = 0,
    val layerCount: Int = 0,
    val parameterCount: Long = 0L,
    val modelSizeBytes: Long = 0L,
    val chatTemplate: String? = null,
    val architecture: String? = null,
    val description: String? = null,
    /** Value of `<arch>.decision.type` for System One models (`laya`, `lfm2-d1`, `vllm-d3`, `lev`, ...). */
    val decisionType: String? = null,
    /** Value of `<arch>.decision.max_head_tokens` for marker-based encoder decision models. */
    val decisionMaxHeadTokens: Int = 0,
    /** Temperature table from `<arch>.decision.temperature.*` keys. */
    val decisionTemperatures: Map<String, Float> = emptyMap(),
    /** Special token spellings for marker-based decision models (`bos`, `sep`, `mask`). */
    val decisionBosToken: String? = null,
    val decisionSepToken: String? = null,
    val decisionMaskToken: String? = null,
    /** Actual number of layers offloaded to the GPU; `-1` when the backend did not report it. */
    val gpuLayers: Int = -1,
    /** First-layer attention geometry and the context settings that survived native fallback. */
    val attentionHeads: Int = 0,
    val kvHeads: Int = 0,
    val effectiveContextLength: Int = 0,
    val effectiveKvCacheType: KvCacheType? = null,
)

/** State of the model currently held by an [InferenceEngine]. */
data class LoadedModelInfo(
    val descriptor: ModelDescriptor,
    val config: ModelLoadConfig,
    val loadedAtEpochMs: Long,
    val expiresAtEpochMs: Long?,
    val estimatedRamBytes: Long,
    val kvCacheTokens: Int = 0,
    val nativeMetadata: NativeModelMetadata? = null,
)
