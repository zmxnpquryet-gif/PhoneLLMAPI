package com.pocketllm.api.protocol.ollama

import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Wire model for the 2026 Ollama REST API (https://github.com/ollama/ollama/blob/main/docs/api.md).
 *
 * Ollama accepts both `model` and `name` in several endpoints and answers with snake_case names,
 * hence the explicit [SerialName] annotations. Nullable fields are omitted on the wire because the
 * shared [com.pocketllm.api.protocol.ProtocolJson] has `explicitNulls = false`.
 */

@Serializable
data class OllamaVersionResponse(
    val version: String,
)

@Serializable
data class OllamaModelDetails(
    @SerialName("parent_model") val parentModel: String = "",
    val format: String = "gguf",
    val family: String = "llama",
    val families: List<String> = listOf("llama"),
    @SerialName("parameter_size") val parameterSize: String = "",
    @SerialName("quantization_level") val quantizationLevel: String = "",
)

@Serializable
data class OllamaTagModel(
    val name: String,
    val model: String,
    @SerialName("modified_at") val modifiedAt: String,
    val size: Long,
    val digest: String,
    val details: OllamaModelDetails,
)

@Serializable
data class OllamaTagsResponse(
    val models: List<OllamaTagModel>,
)

@Serializable
data class OllamaRunningModel(
    val name: String,
    val model: String,
    val size: Long,
    val digest: String,
    val details: OllamaModelDetails,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("size_vram") val sizeVram: Long = 0L,
    @SerialName("context_length") val contextLength: Int = 4096,
)

@Serializable
data class OllamaPsResponse(
    val models: List<OllamaRunningModel>,
)

@Serializable
data class OllamaShowRequest(
    val model: String? = null,
    val name: String? = null,
    val verbose: Boolean = false,
) {
    /** Ollama accepts either `model` or the legacy `name`; this picks whichever was provided. */
    fun resolvedModel(): String = model ?: name ?: ""
}

@Serializable
data class OllamaShowResponse(
    val modelfile: String,
    val parameters: String,
    val template: String,
    val details: OllamaModelDetails,
    @SerialName("model_info") val modelInfo: Map<String, JsonElement> = emptyMap(),
    val capabilities: List<String> = listOf("completion"),
)

@Serializable
data class OllamaOptions(
    @SerialName("num_ctx") val numCtx: Int? = null,
    @SerialName("num_predict") val numPredict: Int? = null,
    val temperature: Double? = null,
    @SerialName("top_k") val topK: Int? = null,
    @SerialName("top_p") val topP: Double? = null,
    @SerialName("min_p") val minP: Double? = null,
    @SerialName("repeat_penalty") val repeatPenalty: Double? = null,
    @SerialName("repeat_last_n") val repeatLastN: Int? = null,
    @SerialName("presence_penalty") val presencePenalty: Double? = null,
    @SerialName("frequency_penalty") val frequencyPenalty: Double? = null,
    val seed: Int? = null,
    val stop: List<String>? = null,
    @SerialName("num_thread") val numThread: Int? = null,
    @SerialName("num_batch") val numBatch: Int? = null,
    @SerialName("thinking_budget") val thinkingBudget: Int? = null,
    @SerialName("think_budget") val thinkBudget: Int? = null,
) {
    /** Resolves an optional explicit thinking token cap from either alias. */
    fun resolvedThinkingBudget(): Int? = thinkingBudget ?: thinkBudget
}

@Serializable
data class OllamaToolCallFunction(
    val name: String,
    val arguments: JsonObject,
)

@Serializable
data class OllamaToolCall(
    val function: OllamaToolCallFunction,
)

@Serializable
data class OllamaMessage(
    val role: String,
    val content: String = "",
    val thinking: String? = null,
    val images: List<String>? = null,
    @SerialName("tool_calls") val toolCalls: List<OllamaToolCall>? = null,
    @SerialName("tool_name") val toolName: String? = null,
)

@Serializable
data class OllamaGenerateRequest(
    val model: String,
    val prompt: String = "",
    val suffix: String? = null,
    val system: String? = null,
    val template: String? = null,
    val raw: Boolean = false,
    val format: JsonElement? = null,
    val options: OllamaOptions? = null,
    val stream: Boolean = true,
    @SerialName("keep_alive") val keepAlive: JsonElement? = null,
    /** Boolean (`true`/`false`), effort string (`"low"`/`"medium"`/`"high"`/`"off"`), or token budget. */
    val think: JsonElement? = null,
)

@Serializable
data class OllamaGenerateResponse(
    val model: String,
    @SerialName("created_at") val createdAt: String,
    val response: String,
    val thinking: String? = null,
    val done: Boolean,
    @SerialName("done_reason") val doneReason: String? = null,
    @SerialName("total_duration") val totalDuration: Long? = null,
    @SerialName("load_duration") val loadDuration: Long? = null,
    @SerialName("prompt_eval_count") val promptEvalCount: Int? = null,
    @SerialName("prompt_eval_duration") val promptEvalDuration: Long? = null,
    @SerialName("eval_count") val evalCount: Int? = null,
    @SerialName("eval_duration") val evalDuration: Long? = null,
)

@Serializable
data class OllamaChatRequest(
    val model: String,
    val messages: List<OllamaMessage> = emptyList(),
    val tools: List<JsonElement>? = null,
    val format: JsonElement? = null,
    val options: OllamaOptions? = null,
    val stream: Boolean = true,
    @SerialName("keep_alive") val keepAlive: JsonElement? = null,
    /** Boolean (`true`/`false`), effort string (`"low"`/`"medium"`/`"high"`/`"off"`), or token budget. */
    val think: JsonElement? = null,
)

@Serializable
data class OllamaChatResponse(
    val model: String,
    @SerialName("created_at") val createdAt: String,
    val message: OllamaMessage,
    val done: Boolean,
    @SerialName("done_reason") val doneReason: String? = null,
    @SerialName("total_duration") val totalDuration: Long? = null,
    @SerialName("load_duration") val loadDuration: Long? = null,
    @SerialName("prompt_eval_count") val promptEvalCount: Int? = null,
    @SerialName("prompt_eval_duration") val promptEvalDuration: Long? = null,
    @SerialName("eval_count") val evalCount: Int? = null,
    @SerialName("eval_duration") val evalDuration: Long? = null,
)

@Serializable
data class OllamaEmbedRequest(
    val model: String,
    val input: JsonElement,
    val truncate: Boolean = true,
    val options: OllamaOptions? = null,
    @SerialName("keep_alive") val keepAlive: JsonElement? = null,
) {
    /**
     * Flattens [input] into the list of strings Ollama expects.
     *
     * @throws IllegalArgumentException when [input] is neither a JSON string nor a JSON array of
     *   strings.
     */
    fun resolvedInputs(): List<String> = input.asStringInputs()
}

@Serializable
data class OllamaEmbedResponse(
    val model: String,
    val embeddings: List<List<Float>>,
    @SerialName("total_duration") val totalDuration: Long? = null,
    @SerialName("load_duration") val loadDuration: Long? = null,
    @SerialName("prompt_eval_count") val promptEvalCount: Int? = null,
)

/** `POST /api/embeddings` (legacy, superseded by [OllamaEmbedRequest]). */
@Serializable
data class OllamaLegacyEmbeddingRequest(
    val model: String,
    val prompt: String,
    val options: OllamaOptions? = null,
    @SerialName("keep_alive") val keepAlive: JsonElement? = null,
)

/** Response of the legacy `POST /api/embeddings` endpoint. */
@Serializable
data class OllamaLegacyEmbeddingResponse(
    val embedding: List<Float>,
)

@Serializable
data class OllamaPullRequest(
    val model: String? = null,
    val name: String? = null,
    val stream: Boolean = true,
) {
    fun resolvedModel(): String = model ?: name ?: ""
}

@Serializable
data class OllamaPullProgress(
    val status: String,
    val digest: String? = null,
    val total: Long? = null,
    val completed: Long? = null,
)

@Serializable
data class OllamaDeleteRequest(
    val model: String? = null,
    val name: String? = null,
) {
    fun resolvedModel(): String = model ?: name ?: ""
}

@Serializable
data class OllamaErrorResponse(
    val error: String,
)

/**
 * Parses the `keep_alive` field Ollama accepts on generate/chat/embed calls.
 *
 * Ollama understands three shapes:
 * - a bare number: duration in **seconds** (`0` unloads immediately, negative keeps the model
 *   loaded forever);
 * - a duration string with a unit suffix, possibly compound (`"5m"`, `"1h30m"`, `"500ms"`);
 * - `null`/absent, which falls back to the default five minutes.
 */
object KeepAliveParser {
    /** Ollama's own default keep-alive: five minutes. */
    const val DEFAULT_MS = 5L * 60_000L

    /** Sentinel for "keep the model resident indefinitely" (a negative duration). */
    const val INFINITE_MS = Long.MAX_VALUE

    private val DURATION_PART = Regex("""(\d+(?:\.\d+)?)(ms|s|m|h)""")

    /**
     * @param element raw `keep_alive` value, may be `null`.
     * @param defaultMs value returned when [element] is absent or cannot be understood.
     * @return duration in milliseconds, `0` for "unload now", or [INFINITE_MS].
     */
    fun parseMillis(element: JsonElement?, defaultMs: Long = DEFAULT_MS): Long {
        if (element == null || element is JsonNull) return defaultMs
        val primitive = element as? JsonPrimitive ?: return defaultMs
        val raw = primitive.content.trim()
        if (raw.isEmpty()) return defaultMs

        // Numbers, whether quoted or not, are second counts.
        raw.toDoubleOrNull()?.let { return secondsToMillis(it) }
        if (!primitive.isString) return defaultMs

        return parseDuration(raw, defaultMs)
    }

    private fun secondsToMillis(seconds: Double): Long = when {
        seconds.isNaN() -> DEFAULT_MS
        seconds < 0.0 -> INFINITE_MS
        seconds == 0.0 -> 0L
        else -> (seconds * 1_000.0).roundToLong()
    }

    private fun parseDuration(raw: String, defaultMs: Long): Long {
        val negative = raw.startsWith('-')
        val body = if (negative) raw.substring(1) else raw
        if (body.isEmpty()) return defaultMs

        val parts = DURATION_PART.findAll(body).toList()
        if (parts.isEmpty()) return defaultMs
        // Reject trailing garbage such as "5m!" or "1h-30m".
        if (parts.joinToString(separator = "") { it.value } != body) return defaultMs

        var totalMs = 0.0
        for (part in parts) {
            val amount = part.groupValues[1].toDoubleOrNull() ?: return defaultMs
            val unitMs = when (part.groupValues[2]) {
                "ms" -> 1.0
                "s" -> 1_000.0
                "m" -> 60_000.0
                "h" -> 3_600_000.0
                else -> return defaultMs
            }
            totalMs += amount * unitMs
        }
        if (totalMs.isNaN() || totalMs.isInfinite()) return defaultMs
        if (negative) return if (totalMs > 0.0) INFINITE_MS else 0L
        return totalMs.roundToLong()
    }
}

/**
 * Flattens an embedding input into strings.
 *
 * @throws IllegalArgumentException when this element is neither a JSON string nor an array of
 *   strings.
 */
private fun JsonElement.asStringInputs(): List<String> = when (this) {
    is JsonArray -> mapIndexed { index, element ->
        val item = element as? JsonPrimitive
        if (item == null || !item.isString) {
            throw IllegalArgumentException(
                "Embedding input element at index $index must be a string, but was $element",
            )
        }
        item.content
    }

    is JsonPrimitive -> {
        if (!isString) {
            throw IllegalArgumentException("Embedding input must be a string or an array of strings, but was $this")
        }
        listOf(content)
    }

    else -> throw IllegalArgumentException("Embedding input must be a string or an array of strings, but was $this")
}
