package com.pocketllm.api.protocol.openai

import com.pocketllm.api.protocol.ProtocolJson
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Wire model for the OpenAI REST API and its many compatible re-implementations
 * (llama.cpp server, vLLM, LM Studio, LiteLLM, ...).
 *
 * Request/response field names are snake_case on the wire and keep their camelCase Kotlin names.
 * `content` and `stop` are polymorphic: OpenAI accepts either a single string or an array, hence
 * the dedicated serializers below.
 */

/** Content of a chat message: either a plain string or a list of heterogeneous parts. */
sealed interface MessageContent {
    /** Plain text content, sent on the wire as a bare JSON string. */
    data class Text(val value: String) : MessageContent

    /** Multi-part content, sent on the wire as an array of [ContentPart] objects. */
    data class Parts(val parts: List<ContentPart>) : MessageContent
}

/** One element of a multi-part message content (`text`, `image_url`, ...). */
@Serializable
data class ContentPart(
    val type: String,
    val text: String? = null,
    @SerialName("image_url") val imageUrl: ImageUrlContent? = null,
)

/** Remote or `data:` image reference inside a [ContentPart] of type `image_url`. */
@Serializable
data class ImageUrlContent(
    val url: String,
    val detail: String? = null,
)

/**
 * Renders [MessageContent] as a single string, e.g. before forwarding it to a text-only backend.
 *
 * Text parts are concatenated in order; non-text parts (images) contribute nothing.
 */
fun MessageContent.asPlainText(): String = when (this) {
    is MessageContent.Text -> value
    is MessageContent.Parts -> parts.mapNotNull { it.text }.joinToString(separator = "")
}

/**
 * Serializes [MessageContent] to a JSON string *or* a JSON array, and deserializes both forms.
 *
 * Attached to nullable properties, so `null` is passed through unchanged.
 */
object MessageContentSerializer : KSerializer<MessageContent?> {
    override val descriptor: SerialDescriptor = ListSerializer(String.serializer()).descriptor

    override fun serialize(encoder: Encoder, value: MessageContent?) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("MessageContent can only be encoded as JSON")
        when (value) {
            null -> jsonEncoder.encodeJsonElement(JsonNull)
            is MessageContent.Text -> encoder.encodeString(value.value)
            is MessageContent.Parts -> jsonEncoder.encodeJsonElement(
                JsonArray(
                    value.parts.map { part ->
                        ProtocolJson.json.encodeToJsonElement(ContentPart.serializer(), part)
                    },
                ),
            )
        }
    }

    override fun deserialize(decoder: Decoder): MessageContent? {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("MessageContent can only be decoded from JSON")
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonNull -> null
            is JsonArray -> MessageContent.Parts(
                element.mapIndexed { index, part ->
                    if (part !is JsonObject) {
                        throw SerializationException(
                            "Message content part at index $index must be a JSON object, but was $part",
                        )
                    }
                    jsonDecoder.json.decodeFromJsonElement(ContentPart.serializer(), part)
                },
            )
            // Lenient on purpose: some proxies send numbers/booleans as content.
            is JsonPrimitive -> MessageContent.Text(element.content)
            is JsonObject -> throw SerializationException(
                "Message content must be a string or an array of content parts, but was $element",
            )
        }
    }
}

/** Serializes a nullable list of strings as a JSON array, and accepts a bare string too. */
object NullableStringOrArraySerializer : KSerializer<List<String>?> {
    override val descriptor: SerialDescriptor = ListSerializer(String.serializer()).descriptor

    override fun serialize(encoder: Encoder, value: List<String>?) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("String-or-array values can only be encoded as JSON")
        if (value == null) {
            jsonEncoder.encodeJsonElement(JsonNull)
            return
        }
        jsonEncoder.encodeJsonElement(JsonArray(value.map { JsonPrimitive(it) }))
    }

    override fun deserialize(decoder: Decoder): List<String>? {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("String-or-array values can only be decoded from JSON")
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonNull -> null
            is JsonArray -> element.mapIndexed { index, item ->
                val primitive = item as? JsonPrimitive
                if (primitive == null) {
                    throw SerializationException(
                        "Expected a string at index $index, but was $item",
                    )
                }
                primitive.content
            }
            is JsonPrimitive -> {
                if (!element.isString) {
                    throw SerializationException("Expected a string or an array, but was $element")
                }
                listOf(element.content)
            }
            is JsonObject -> throw SerializationException(
                "Expected a string or an array, but was $element",
            )
        }
    }
}

@Serializable
data class ChatMessage(
    val role: String,
    @Serializable(with = MessageContentSerializer::class)
    val content: MessageContent? = null,
    val name: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
)

@Serializable
data class StreamOptions(
    @SerialName("include_usage") val includeUsage: Boolean = false,
)

@Serializable
data class ResponseFormat(
    val type: String,
    @SerialName("json_schema") val jsonSchema: JsonElement? = null,
)

@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double? = null,
    @SerialName("top_p") val topP: Double? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    @SerialName("max_completion_tokens") val maxCompletionTokens: Int? = null,
    val stream: Boolean = false,
    @SerialName("stream_options") val streamOptions: StreamOptions? = null,
    @Serializable(with = NullableStringOrArraySerializer::class)
    val stop: List<String>? = null,
    val seed: Int? = null,
    @SerialName("presence_penalty") val presencePenalty: Double? = null,
    @SerialName("frequency_penalty") val frequencyPenalty: Double? = null,
    @SerialName("response_format") val responseFormat: ResponseFormat? = null,
    val user: String? = null,
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    @SerialName("enable_thinking") val enableThinking: Boolean? = null,
    val think: JsonElement? = null,
    @SerialName("thinking_budget") val thinkingBudget: Int? = null,
)

@Serializable
data class Usage(
    @SerialName("prompt_tokens") val promptTokens: Int = 0,
    @SerialName("completion_tokens") val completionTokens: Int = 0,
    @SerialName("total_tokens") val totalTokens: Int = 0,
)

@Serializable
data class ChatChoice(
    val index: Int,
    val message: ChatMessage,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class ChatCompletionResponse(
    val id: String,
    val created: Long,
    val model: String,
    val choices: List<ChatChoice>,
    @SerialName("object") val objectType: String = "chat.completion",
    val usage: Usage? = null,
    @SerialName("system_fingerprint") val systemFingerprint: String? = null,
)

@Serializable
data class ChatDelta(
    val role: String? = null,
    val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
)

@Serializable
data class ChatChunkChoice(
    val index: Int,
    val delta: ChatDelta,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class ChatCompletionChunk(
    val id: String,
    val created: Long,
    val model: String,
    val choices: List<ChatChunkChoice>,
    @SerialName("object") val objectType: String = "chat.completion.chunk",
    val usage: Usage? = null,
    @SerialName("system_fingerprint") val systemFingerprint: String? = null,
)

@Serializable
data class CompletionRequest(
    val model: String,
    @Serializable(with = NullableStringOrArraySerializer::class)
    val prompt: List<String>? = null,
    val temperature: Double? = null,
    @SerialName("top_p") val topP: Double? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    val stream: Boolean = false,
    @SerialName("stream_options") val streamOptions: StreamOptions? = null,
    @Serializable(with = NullableStringOrArraySerializer::class)
    val stop: List<String>? = null,
    val seed: Int? = null,
    val echo: Boolean = false,
    @SerialName("presence_penalty") val presencePenalty: Double? = null,
    @SerialName("frequency_penalty") val frequencyPenalty: Double? = null,
    val suffix: String? = null,
)

@Serializable
data class CompletionChoice(
    val text: String,
    val index: Int,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class CompletionResponse(
    val id: String,
    val created: Long,
    val model: String,
    val choices: List<CompletionChoice>,
    @SerialName("object") val objectType: String = "text_completion",
    val usage: Usage? = null,
)

@Serializable
data class EmbeddingRequest(
    val model: String,
    val input: JsonElement,
    @SerialName("encoding_format") val encodingFormat: String? = null,
    val user: String? = null,
) {
    /**
     * Flattens [input] into the list of strings OpenAI expects.
     *
     * @throws IllegalArgumentException when [input] is neither a JSON string nor a JSON array of
     *   strings.
     */
    fun resolvedInputs(): List<String> = when (val element = input) {
        is JsonArray -> element.mapIndexed { index, item ->
            val primitive = item as? JsonPrimitive
            if (primitive == null || !primitive.isString) {
                throw IllegalArgumentException(
                    "Embedding input element at index $index must be a string, but was $item",
                )
            }
            primitive.content
        }
        is JsonPrimitive -> {
            if (!element.isString) {
                throw IllegalArgumentException(
                    "Embedding input must be a string or an array of strings, but was $element",
                )
            }
            listOf(element.content)
        }
        else -> throw IllegalArgumentException(
            "Embedding input must be a string or an array of strings, but was $element",
        )
    }
}

@Serializable
data class EmbeddingData(
    val embedding: List<Float>,
    val index: Int,
    @SerialName("object") val objectType: String = "embedding",
)

@Serializable
data class EmbeddingUsage(
    @SerialName("prompt_tokens") val promptTokens: Int,
    @SerialName("total_tokens") val totalTokens: Int,
)

@Serializable
data class EmbeddingResponse(
    val data: List<EmbeddingData>,
    val model: String,
    val usage: EmbeddingUsage,
    @SerialName("object") val objectType: String = "list",
)

@Serializable
data class ModelObject(
    val id: String,
    val created: Long,
    @SerialName("owned_by") val ownedBy: String = "pocketllm",
    @SerialName("object") val objectType: String = "model",
)

@Serializable
data class ModelListResponse(
    val data: List<ModelObject>,
    @SerialName("object") val objectType: String = "list",
)

@Serializable
data class OpenAiErrorBody(
    val message: String,
    val type: String,
    val param: String? = null,
    val code: String? = null,
)

@Serializable
data class OpenAiErrorResponse(
    val error: OpenAiErrorBody,
)
