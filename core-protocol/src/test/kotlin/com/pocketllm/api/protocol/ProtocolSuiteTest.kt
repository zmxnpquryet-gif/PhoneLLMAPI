package com.pocketllm.api.protocol

import com.pocketllm.api.protocol.ollama.*
import com.pocketllm.api.protocol.openai.*
import com.pocketllm.api.protocol.prompt.*
import com.pocketllm.api.protocol.stream.*
import com.pocketllm.api.protocol.systemone.*
import com.pocketllm.api.protocol.token.*
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import org.junit.Test
import kotlin.test.*

/**
 * Protocol-level regression suite for `:core-protocol`.
 *
 * The tests pin the wire shapes (snake_case JSON, polymorphic content/stop fields), the prompt
 * templates for every supported model family, and the two streaming filters that are sensitive to
 * chunk boundaries.
 */
class ProtocolSuiteTest {

    private val conversation = listOf(
        PromptMessage("system", "You are helpful."),
        PromptMessage("user", "Hi"),
        PromptMessage("assistant", "Hello"),
        PromptMessage("user", "How are you?"),
    )

    // ---------------------------------------------------------------------------------------------
    // Ollama DTOs and keep-alive parsing
    // ---------------------------------------------------------------------------------------------

    @Test
    fun keepAliveParserParsesNumericSeconds() {
        assertEquals(0L, KeepAliveParser.parseMillis(JsonPrimitive(0)))
        assertEquals(0L, KeepAliveParser.parseMillis(JsonPrimitive("0")))
        assertEquals(1_000L, KeepAliveParser.parseMillis(JsonPrimitive(1)))
        assertEquals(30_000L, KeepAliveParser.parseMillis(JsonPrimitive(30)))
        assertEquals(500L, KeepAliveParser.parseMillis(JsonPrimitive(0.5)))
        assertEquals(500L, KeepAliveParser.parseMillis(JsonPrimitive("0.5")))
        assertEquals(1_234L, KeepAliveParser.parseMillis(JsonPrimitive(1.234)))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(null))
        assertEquals(42L, KeepAliveParser.parseMillis(null, defaultMs = 42L))
    }

    @Test
    fun keepAliveParserParsesDurationStrings() {
        assertEquals(300_000L, KeepAliveParser.parseMillis(JsonPrimitive("5m")))
        assertEquals(5_400_000L, KeepAliveParser.parseMillis(JsonPrimitive("1h30m")))
        assertEquals(500L, KeepAliveParser.parseMillis(JsonPrimitive("500ms")))
        assertEquals(90_000L, KeepAliveParser.parseMillis(JsonPrimitive("1.5m")))
        assertEquals(90_000L, KeepAliveParser.parseMillis(JsonPrimitive("1m30s")))
        assertEquals(7_200_000L, KeepAliveParser.parseMillis(JsonPrimitive("2h")))
        assertEquals(5_400_500L, KeepAliveParser.parseMillis(JsonPrimitive("1h30m500ms")))
        assertEquals(300_000L, KeepAliveParser.parseMillis(JsonPrimitive(" 5m ")))
        assertEquals(0L, KeepAliveParser.parseMillis(JsonPrimitive("-0m")))
    }

    @Test
    fun keepAliveParserFallsBackOnMissingAndInvalidValues() {
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonNull))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive("")))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive("   ")))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive("abc")))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive("5m!")))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive("1h-30m")))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive("5x")))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive("m")))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive(true)))
        assertEquals(KeepAliveParser.DEFAULT_MS, KeepAliveParser.parseMillis(JsonPrimitive("true")))
        assertEquals(
            KeepAliveParser.DEFAULT_MS,
            KeepAliveParser.parseMillis(JsonObject(emptyMap<String, JsonElement>())),
        )
        assertEquals(
            KeepAliveParser.DEFAULT_MS,
            KeepAliveParser.parseMillis(JsonArray(emptyList<JsonElement>())),
        )

        val customDefault = 12_345L
        assertEquals(customDefault, KeepAliveParser.parseMillis(null, customDefault))
        assertEquals(customDefault, KeepAliveParser.parseMillis(JsonPrimitive("nonsense"), customDefault))
        assertEquals(300_000L, KeepAliveParser.parseMillis(JsonPrimitive("5m"), customDefault))
    }

    @Test
    fun keepAliveParserTreatsNegativeValuesAsInfinite() {
        assertEquals(KeepAliveParser.INFINITE_MS, KeepAliveParser.parseMillis(JsonPrimitive(-1)))
        assertEquals(KeepAliveParser.INFINITE_MS, KeepAliveParser.parseMillis(JsonPrimitive("-1")))
        assertEquals(KeepAliveParser.INFINITE_MS, KeepAliveParser.parseMillis(JsonPrimitive(-0.5)))
        assertEquals(KeepAliveParser.INFINITE_MS, KeepAliveParser.parseMillis(JsonPrimitive(-2.5)))
        assertEquals(KeepAliveParser.INFINITE_MS, KeepAliveParser.parseMillis(JsonPrimitive("-5m")))
        assertEquals(KeepAliveParser.INFINITE_MS, KeepAliveParser.parseMillis(JsonPrimitive("-1.5s")))
        assertEquals(0L, KeepAliveParser.parseMillis(JsonPrimitive(0)))
        assertEquals(5L * 60L * 1_000L, KeepAliveParser.DEFAULT_MS)
        assertEquals(Long.MAX_VALUE, KeepAliveParser.INFINITE_MS)
    }

    @Test
    fun ollamaEmbedResolvedInputsHandlesStringAndArray() {
        assertEquals(
            listOf("hello"),
            OllamaEmbedRequest(model = "nomic-embed-text", input = JsonPrimitive("hello")).resolvedInputs(),
        )
        assertEquals(
            listOf("first", "second"),
            OllamaEmbedRequest(
                model = "nomic-embed-text",
                input = JsonArray(listOf(JsonPrimitive("first"), JsonPrimitive("second"))),
            ).resolvedInputs(),
        )
        assertEquals(
            emptyList(),
            OllamaEmbedRequest(model = "m", input = JsonArray(emptyList<JsonElement>())).resolvedInputs(),
        )
        assertEquals(
            listOf(""),
            OllamaEmbedRequest(model = "m", input = JsonPrimitive("")).resolvedInputs(),
        )
    }

    @Test
    fun ollamaEmbedResolvedInputsRejectsInvalidShapes() {
        assertFailsWith<IllegalArgumentException> {
            OllamaEmbedRequest(model = "m", input = JsonPrimitive(42)).resolvedInputs()
        }
        assertFailsWith<IllegalArgumentException> {
            OllamaEmbedRequest(
                model = "m",
                input = JsonArray(listOf(JsonPrimitive("ok"), JsonPrimitive(7))),
            ).resolvedInputs()
        }
        assertFailsWith<IllegalArgumentException> {
            OllamaEmbedRequest(
                model = "m",
                input = JsonArray(listOf(JsonObject(mapOf("text" to JsonPrimitive("x"))))),
            ).resolvedInputs()
        }
        assertFailsWith<IllegalArgumentException> {
            OllamaEmbedRequest(
                model = "m",
                input = JsonObject(mapOf("text" to JsonPrimitive("x"))),
            ).resolvedInputs()
        }
    }

    @Test
    fun ollamaChatResponseDecodesSnakeCaseAndThinking() {
        val json = """
            {
              "model": "qwen3:1.7b",
              "created_at": "2026-12-18T06:00:00.000Z",
              "message": {
                "role": "assistant",
                "content": "The answer is 42.",
                "thinking": "Let me compute.",
                "images": ["aGVsbG8="],
                "tool_calls": [
                  {"function": {"name": "lookup", "arguments": {"q": "meaning"}}}
                ],
                "tool_name": "lookup"
              },
              "done": true,
              "done_reason": "stop",
              "total_duration": 1000,
              "load_duration": 100,
              "prompt_eval_count": 12,
              "prompt_eval_duration": 200,
              "eval_count": 34,
              "eval_duration": 300,
              "vendor_extension": {"ignored": true}
            }
        """.trimIndent()
        val response = ProtocolJson.json.decodeFromString(OllamaChatResponse.serializer(), json)

        assertEquals("qwen3:1.7b", response.model)
        assertEquals("2026-12-18T06:00:00.000Z", response.createdAt)
        assertEquals("assistant", response.message.role)
        assertEquals("The answer is 42.", response.message.content)
        assertEquals("Let me compute.", response.message.thinking)
        assertEquals(listOf("aGVsbG8="), response.message.images)
        assertEquals("lookup", response.message.toolName)
        assertEquals(
            OllamaToolCall(
                OllamaToolCallFunction(
                    name = "lookup",
                    arguments = JsonObject(mapOf("q" to JsonPrimitive("meaning"))),
                ),
            ),
            response.message.toolCalls?.single(),
        )
        assertTrue(response.done)
        assertEquals("stop", response.doneReason)
        assertEquals(1000L, response.totalDuration)
        assertEquals(100L, response.loadDuration)
        assertEquals(12, response.promptEvalCount)
        assertEquals(200L, response.promptEvalDuration)
        assertEquals(34, response.evalCount)
        assertEquals(300L, response.evalDuration)
    }

    @Test
    fun ollamaChatResponseRoundTripsSnakeCase() {
        val original = OllamaChatResponse(
            model = "llama3.2:3b",
            createdAt = "2026-01-02T03:04:05Z",
            message = OllamaMessage(role = "assistant", content = "Hi", thinking = "short thought"),
            done = false,
        )
        val encoded = ProtocolJson.json.encodeToString(OllamaChatResponse.serializer(), original)
        val obj = ProtocolJson.json.parseToJsonElement(encoded).jsonObject

        assertEquals("llama3.2:3b", obj["model"]!!.jsonPrimitive.content)
        assertEquals("2026-01-02T03:04:05Z", obj["created_at"]!!.jsonPrimitive.content)
        assertEquals(false, obj["done"]!!.jsonPrimitive.boolean)
        assertEquals(
            "short thought",
            obj["message"]!!.jsonObject["thinking"]!!.jsonPrimitive.content,
        )
        assertFalse("createdAt" in obj)
        assertFalse("done_reason" in obj)
        assertFalse("total_duration" in obj)
        assertFalse("eval_count" in obj)
        assertEquals(
            original,
            ProtocolJson.json.decodeFromString(OllamaChatResponse.serializer(), encoded),
        )
    }

    @Test
    fun ollamaGenerateResponseRoundTripsWithThinking() {
        val json = """
            {
              "model": "deepseek-r1:1.5b",
              "created_at": "2026-12-18T06:30:00Z",
              "response": "42",
              "thinking": "6 times 7 is 42",
              "done": true,
              "done_reason": "stop",
              "eval_count": 7,
              "eval_duration": 123
            }
        """.trimIndent()
        val decoded = ProtocolJson.json.decodeFromString(OllamaGenerateResponse.serializer(), json)
        assertEquals("42", decoded.response)
        assertEquals("6 times 7 is 42", decoded.thinking)
        assertEquals("stop", decoded.doneReason)
        assertEquals(7, decoded.evalCount)
        assertEquals(123L, decoded.evalDuration)
        assertTrue(decoded.done)

        val withoutThinking = OllamaGenerateResponse(
            model = "m",
            createdAt = "t",
            response = "answer",
            done = true,
        )
        val noThinkingJson = ProtocolJson.json.encodeToString(
            OllamaGenerateResponse.serializer(),
            withoutThinking,
        )
        assertFalse("thinking" in ProtocolJson.json.parseToJsonElement(noThinkingJson).jsonObject)
        assertEquals(
            withoutThinking,
            ProtocolJson.json.decodeFromString(OllamaGenerateResponse.serializer(), noThinkingJson),
        )

        val withThinking = withoutThinking.copy(thinking = "reasoning")
        val withThinkingJson = ProtocolJson.json.encodeToString(
            OllamaGenerateResponse.serializer(),
            withThinking,
        )
        val withThinkingObj = ProtocolJson.json.parseToJsonElement(withThinkingJson).jsonObject
        assertEquals("reasoning", withThinkingObj["thinking"]!!.jsonPrimitive.content)
        assertEquals("answer", withThinkingObj["response"]!!.jsonPrimitive.content)
        assertEquals(
            withThinking,
            ProtocolJson.json.decodeFromString(OllamaGenerateResponse.serializer(), withThinkingJson),
        )
    }

    @Test
    fun ollamaGenerateRequestEncodesSnakeCaseOptionsAndKeepAlive() {
        val request = OllamaGenerateRequest(
            model = "qwen3:1.7b",
            prompt = "Hello",
            options = OllamaOptions(
                numCtx = 4096,
                numPredict = 128,
                temperature = 0.7,
                topK = 40,
                repeatPenalty = 1.1,
                stop = listOf("\n"),
            ),
            stream = false,
            keepAlive = JsonPrimitive("5m"),
            think = JsonPrimitive(true),
        )
        val encoded = ProtocolJson.json.encodeToString(OllamaGenerateRequest.serializer(), request)
        val obj = ProtocolJson.json.parseToJsonElement(encoded).jsonObject
        val options = obj["options"]!!.jsonObject

        assertEquals("Hello", obj["prompt"]!!.jsonPrimitive.content)
        assertEquals(false, obj["stream"]!!.jsonPrimitive.boolean)
        assertEquals(true, obj["think"]!!.jsonPrimitive.boolean)
        assertEquals("5m", obj["keep_alive"]!!.jsonPrimitive.content)
        assertEquals(4096, options["num_ctx"]!!.jsonPrimitive.int)
        assertEquals(128, options["num_predict"]!!.jsonPrimitive.int)
        assertEquals(40, options["top_k"]!!.jsonPrimitive.int)
        assertEquals(0.7, options["temperature"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(1.1, options["repeat_penalty"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(JsonArray(listOf(JsonPrimitive("\n"))), options["stop"])
        assertFalse("num_thread" in options)
        assertFalse("top_p" in options)
        assertFalse("system" in obj)
        assertEquals(
            request,
            ProtocolJson.json.decodeFromString(OllamaGenerateRequest.serializer(), encoded),
        )
    }

    @Test
    fun ollamaShowPullDeleteResolveLegacyName() {
        assertEquals("m", OllamaShowRequest(model = "m").resolvedModel())
        assertEquals("legacy", OllamaShowRequest(name = "legacy").resolvedModel())
        assertEquals("preferred", OllamaShowRequest(model = "preferred", name = "legacy").resolvedModel())
        assertEquals("", OllamaShowRequest().resolvedModel())

        assertEquals("m", OllamaPullRequest(model = "m").resolvedModel())
        assertEquals("legacy", OllamaPullRequest(name = "legacy").resolvedModel())
        assertEquals("", OllamaPullRequest().resolvedModel())

        assertEquals("m", OllamaDeleteRequest(model = "m").resolvedModel())
        assertEquals("legacy", OllamaDeleteRequest(name = "legacy").resolvedModel())
        assertEquals("", OllamaDeleteRequest().resolvedModel())

        val showJson = ProtocolJson.json.encodeToString(
            OllamaShowRequest.serializer(),
            OllamaShowRequest(name = "legacy"),
        )
        val showObj = ProtocolJson.json.parseToJsonElement(showJson).jsonObject
        assertEquals("legacy", showObj["name"]!!.jsonPrimitive.content)
        assertFalse("model" in showObj)
        assertEquals(false, showObj["verbose"]!!.jsonPrimitive.boolean)
    }

    // ---------------------------------------------------------------------------------------------
    // OpenAI-compatible DTOs
    // ---------------------------------------------------------------------------------------------

    @Test
    fun messageContentEncodesAndDecodesStringForm() {
        val message = ChatMessage(role = "user", content = MessageContent.Text("Hello"))
        val encoded = ProtocolJson.json.encodeToString(ChatMessage.serializer(), message)
        val obj = ProtocolJson.json.parseToJsonElement(encoded).jsonObject
        assertEquals("user", obj["role"]!!.jsonPrimitive.content)
        assertTrue(obj["content"]!!.jsonPrimitive.isString)
        assertEquals("Hello", obj["content"]!!.jsonPrimitive.content)
        assertFalse("name" in obj)
        assertFalse("reasoning_content" in obj)
        assertEquals(message, ProtocolJson.json.decodeFromString(ChatMessage.serializer(), encoded))

        val decoded = ProtocolJson.json.decodeFromString(
            ChatMessage.serializer(),
            """{"role":"assistant","content":"Hi"}""",
        )
        assertEquals(MessageContent.Text("Hi"), decoded.content)

        val decodedNull = ProtocolJson.json.decodeFromString(
            ChatMessage.serializer(),
            """{"role":"assistant","content":null,"reasoning_content":"deeper"}""",
        )
        assertNull(decodedNull.content)
        assertEquals("deeper", decodedNull.reasoningContent)

        val numericContent = ProtocolJson.json.decodeFromString(
            ChatMessage.serializer(),
            """{"role":"user","content":42}""",
        )
        assertEquals(MessageContent.Text("42"), numericContent.content)
    }

    @Test
    fun messageContentEncodesAndDecodesMultiPartForm() {
        val original = ChatMessage(
            role = "user",
            content = MessageContent.Parts(
                listOf(
                    ContentPart(type = "text", text = "What is in this image?"),
                    ContentPart(
                        type = "image_url",
                        imageUrl = ImageUrlContent(url = "data:image/png;base64,AAAA", detail = "high"),
                    ),
                    ContentPart(type = "text", text = " Answer briefly."),
                ),
            ),
        )
        val encoded = ProtocolJson.json.encodeToString(ChatMessage.serializer(), original)
        val content = ProtocolJson.json.parseToJsonElement(encoded).jsonObject["content"]!!.jsonArray
        assertEquals(3, content.size)

        val first = content[0].jsonObject
        assertEquals("text", first["type"]!!.jsonPrimitive.content)
        assertEquals("What is in this image?", first["text"]!!.jsonPrimitive.content)
        assertFalse("image_url" in first)

        val second = content[1].jsonObject
        assertEquals("image_url", second["type"]!!.jsonPrimitive.content)
        assertFalse("text" in second)
        val imageUrl = second["image_url"]!!.jsonObject
        assertEquals("data:image/png;base64,AAAA", imageUrl["url"]!!.jsonPrimitive.content)
        assertEquals("high", imageUrl["detail"]!!.jsonPrimitive.content)

        val third = content[2].jsonObject
        assertEquals(" Answer briefly.", third["text"]!!.jsonPrimitive.content)

        assertEquals(original, ProtocolJson.json.decodeFromString(ChatMessage.serializer(), encoded))

        val fromJson = ProtocolJson.json.decodeFromString(
            ChatMessage.serializer(),
            """
                {
                  "role": "user",
                  "content": [
                    {"type": "text", "text": "hi"},
                    {"type": "image_url", "image_url": {"url": "https://example.com/a.png"}}
                  ]
                }
            """.trimIndent(),
        )
        val parts = (fromJson.content as MessageContent.Parts).parts
        assertEquals(2, parts.size)
        assertEquals("hi", parts[0].text)
        assertEquals("https://example.com/a.png", parts[1].imageUrl?.url)
        assertNull(parts[1].imageUrl?.detail)
        assertNull(parts[1].text)
    }

    @Test
    fun messageContentPlainTextFlattensParts() {
        assertEquals("Hello", MessageContent.Text("Hello").asPlainText())

        val parts = MessageContent.Parts(
            listOf(
                ContentPart(type = "text", text = "Hello "),
                ContentPart(
                    type = "image_url",
                    imageUrl = ImageUrlContent(url = "https://example.com/a.png"),
                ),
                ContentPart(type = "text", text = "world"),
            ),
        )
        assertEquals("Hello world", parts.asPlainText())
        assertEquals("", MessageContent.Parts(emptyList()).asPlainText())
        assertEquals("", MessageContent.Parts(listOf(ContentPart(type = "text"))).asPlainText())
        assertEquals(
            "",
            MessageContent.Parts(
                listOf(
                    ContentPart(
                        type = "image_url",
                        imageUrl = ImageUrlContent(url = "data:image/png;base64,AAAA"),
                    ),
                ),
            ).asPlainText(),
        )
    }

    @Test
    fun messageContentDecodeRejectsInvalidShapes() {
        assertFailsWith<SerializationException> {
            ProtocolJson.json.decodeFromString(
                ChatMessage.serializer(),
                """{"role":"user","content":{"nested":true}}""",
            )
        }
        assertFailsWith<SerializationException> {
            ProtocolJson.json.decodeFromString(
                ChatMessage.serializer(),
                """{"role":"user","content":["not-an-object"]}""",
            )
        }
        assertFailsWith<SerializationException> {
            ProtocolJson.json.decodeFromString(
                ChatMessage.serializer(),
                """{"role":"user","content":[{"type":"text","text":"ok"},"bad"]}""",
            )
        }
    }

    @Test
    fun chatCompletionRequestStopAcceptsStringArrayAndNull() {
        val fromString = ProtocolJson.json.decodeFromString(
            ChatCompletionRequest.serializer(),
            """{"model":"m","messages":[],"stop":"END","vendor_flag":true}""",
        )
        assertEquals(listOf("END"), fromString.stop)

        val fromArray = ProtocolJson.json.decodeFromString(
            ChatCompletionRequest.serializer(),
            """{"model":"m","messages":[],"stop":["END","\nUser:"]}""",
        )
        assertEquals(listOf("END", "\nUser:"), fromArray.stop)

        val fromNull = ProtocolJson.json.decodeFromString(
            ChatCompletionRequest.serializer(),
            """{"model":"m","messages":[],"stop":null}""",
        )
        assertNull(fromNull.stop)

        val fromAbsent = ProtocolJson.json.decodeFromString(
            ChatCompletionRequest.serializer(),
            """{"model":"m","messages":[]}""",
        )
        assertNull(fromAbsent.stop)

        val request = ChatCompletionRequest(
            model = "m",
            messages = listOf(ChatMessage(role = "user", content = MessageContent.Text("hi"))),
            stop = listOf("A", "B"),
        )
        val encoded = ProtocolJson.json.encodeToString(ChatCompletionRequest.serializer(), request)
        val obj = ProtocolJson.json.parseToJsonElement(encoded).jsonObject
        assertEquals(JsonArray(listOf(JsonPrimitive("A"), JsonPrimitive("B"))), obj["stop"])
        assertFalse("stream_options" in obj)
        assertEquals(
            request,
            ProtocolJson.json.decodeFromString(ChatCompletionRequest.serializer(), encoded),
        )

        val withoutStop = request.copy(stop = null)
        val withoutStopJson = ProtocolJson.json.encodeToString(
            ChatCompletionRequest.serializer(),
            withoutStop,
        )
        assertFalse("stop" in ProtocolJson.json.parseToJsonElement(withoutStopJson).jsonObject)
    }

    @Test
    fun chatCompletionRequestStopRejectsInvalidShapes() {
        assertFailsWith<SerializationException> {
            ProtocolJson.json.decodeFromString(
                ChatCompletionRequest.serializer(),
                """{"model":"m","messages":[],"stop":123}""",
            )
        }
        assertFailsWith<SerializationException> {
            ProtocolJson.json.decodeFromString(
                ChatCompletionRequest.serializer(),
                """{"model":"m","messages":[],"stop":{"value":"END"}}""",
            )
        }
        assertFailsWith<SerializationException> {
            ProtocolJson.json.decodeFromString(
                ChatCompletionRequest.serializer(),
                """{"model":"m","messages":[],"stop":[{"value":"END"}]}""",
            )
        }
    }

    @Test
    fun chatCompletionRequestEncodesStreamOptionsAndReasoningContent() {
        val request = ChatCompletionRequest(
            model = "deepseek-r1:1.5b",
            messages = listOf(
                ChatMessage(role = "user", content = MessageContent.Text("Question")),
                ChatMessage(
                    role = "assistant",
                    content = MessageContent.Text("Final answer"),
                    reasoningContent = "Step 1. Step 2.",
                ),
            ),
            temperature = 0.2,
            maxTokens = 256,
            stream = true,
            streamOptions = StreamOptions(includeUsage = true),
        )
        val encoded = ProtocolJson.json.encodeToString(ChatCompletionRequest.serializer(), request)
        val obj = ProtocolJson.json.parseToJsonElement(encoded).jsonObject

        assertEquals(true, obj["stream"]!!.jsonPrimitive.boolean)
        assertEquals(
            true,
            obj["stream_options"]!!.jsonObject["include_usage"]!!.jsonPrimitive.boolean,
        )
        assertEquals(0.2, obj["temperature"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(256, obj["max_tokens"]!!.jsonPrimitive.int)
        val messages = obj["messages"]!!.jsonArray
        assertFalse("reasoning_content" in messages[0].jsonObject)
        assertEquals(
            "Step 1. Step 2.",
            messages[1].jsonObject["reasoning_content"]!!.jsonPrimitive.content,
        )
        assertEquals("Final answer", messages[1].jsonObject["content"]!!.jsonPrimitive.content)
        assertFalse("stop" in obj)
        assertFalse("top_p" in obj)
        assertFalse("max_completion_tokens" in obj)
        assertEquals(
            request,
            ProtocolJson.json.decodeFromString(ChatCompletionRequest.serializer(), encoded),
        )

        val off = ProtocolJson.json.encodeToString(
            StreamOptions.serializer(),
            StreamOptions(includeUsage = false),
        )
        val offObj = ProtocolJson.json.parseToJsonElement(off).jsonObject
        assertEquals(false, offObj["include_usage"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun chatCompletionChunkDecodesDeltaReasoningAndUsage() {
        val json = """
            {
              "id": "chatcmpl-chunk-1",
              "object": "chat.completion.chunk",
              "created": 1700000000,
              "model": "deepseek-r1:1.5b",
              "choices": [
                {
                  "index": 0,
                  "delta": {"role": "assistant", "content": "", "reasoning_content": "thinking hard"},
                  "finish_reason": null
                }
              ],
              "usage": {"prompt_tokens": 10, "completion_tokens": 20, "total_tokens": 30},
              "system_fingerprint": "fp_test"
            }
        """.trimIndent()
        val chunk = ProtocolJson.json.decodeFromString(ChatCompletionChunk.serializer(), json)
        assertEquals("chatcmpl-chunk-1", chunk.id)
        assertEquals(1700000000L, chunk.created)
        assertEquals("deepseek-r1:1.5b", chunk.model)
        assertEquals("chat.completion.chunk", chunk.objectType)
        assertEquals("fp_test", chunk.systemFingerprint)
        assertEquals(Usage(10, 20, 30), chunk.usage)
        val choice = chunk.choices.single()
        assertEquals(0, choice.index)
        assertNull(choice.finishReason)
        assertEquals("assistant", choice.delta.role)
        assertEquals("", choice.delta.content)
        assertEquals("thinking hard", choice.delta.reasoningContent)

        val minimal = ProtocolJson.json.decodeFromString(
            ChatCompletionChunk.serializer(),
            """{"id":"c","created":1,"model":"m","choices":[]}""",
        )
        assertEquals("chat.completion.chunk", minimal.objectType)
        assertNull(minimal.usage)
        assertTrue(minimal.choices.isEmpty())
    }

    @Test
    fun chatCompletionResponseDecodesChoicesAndUsage() {
        val json = """
            {
              "id": "chatcmpl-abc",
              "object": "chat.completion",
              "created": 1700000001,
              "model": "qwen3:1.7b",
              "choices": [
                {
                  "index": 0,
                  "message": {"role": "assistant", "content": "42", "reasoning_content": "6*7"},
                  "finish_reason": "stop"
                }
              ],
              "usage": {"prompt_tokens": 5, "completion_tokens": 1, "total_tokens": 6},
              "system_fingerprint": "fp_123"
            }
        """.trimIndent()
        val response = ProtocolJson.json.decodeFromString(ChatCompletionResponse.serializer(), json)
        assertEquals("chatcmpl-abc", response.id)
        assertEquals(1700000001L, response.created)
        assertEquals("qwen3:1.7b", response.model)
        assertEquals("chat.completion", response.objectType)
        assertEquals(Usage(5, 1, 6), response.usage)
        assertEquals("fp_123", response.systemFingerprint)
        val choice = response.choices.single()
        assertEquals(0, choice.index)
        assertEquals("stop", choice.finishReason)
        assertEquals("assistant", choice.message.role)
        assertEquals(MessageContent.Text("42"), choice.message.content)
        assertEquals("6*7", choice.message.reasoningContent)

        val minimal = ChatCompletionResponse(
            id = "chatcmpl-2",
            created = 1L,
            model = "m",
            choices = listOf(
                ChatChoice(
                    index = 0,
                    message = ChatMessage(role = "assistant", content = MessageContent.Text("hi")),
                    finishReason = "stop",
                ),
            ),
        )
        val encoded = ProtocolJson.json.encodeToString(ChatCompletionResponse.serializer(), minimal)
        val obj = ProtocolJson.json.parseToJsonElement(encoded).jsonObject
        assertEquals("chat.completion", obj["object"]!!.jsonPrimitive.content)
        assertFalse("usage" in obj)
        assertFalse("system_fingerprint" in obj)
        assertEquals(
            minimal,
            ProtocolJson.json.decodeFromString(ChatCompletionResponse.serializer(), encoded),
        )
    }

    @Test
    fun openAiErrorResponseDecodesAndEncodes() {
        val json = """
            {"error":{"message":"Model not found","type":"invalid_request_error","param":"model","code":"model_not_found"}}
        """.trimIndent()
        val decoded = ProtocolJson.json.decodeFromString(OpenAiErrorResponse.serializer(), json)
        assertEquals(
            OpenAiErrorBody(
                message = "Model not found",
                type = "invalid_request_error",
                param = "model",
                code = "model_not_found",
            ),
            decoded.error,
        )

        val minimal = OpenAiErrorResponse(
            OpenAiErrorBody(message = "bad request", type = "invalid_request_error"),
        )
        val encoded = ProtocolJson.json.encodeToString(OpenAiErrorResponse.serializer(), minimal)
        val errorObj = ProtocolJson.json.parseToJsonElement(encoded).jsonObject["error"]!!.jsonObject
        assertEquals("bad request", errorObj["message"]!!.jsonPrimitive.content)
        assertEquals("invalid_request_error", errorObj["type"]!!.jsonPrimitive.content)
        assertFalse("param" in errorObj)
        assertFalse("code" in errorObj)
        assertEquals(
            minimal,
            ProtocolJson.json.decodeFromString(OpenAiErrorResponse.serializer(), encoded),
        )
    }

    @Test
    fun embeddingRequestResolvedInputsHandlesStringArrayAndInvalid() {
        assertEquals(
            listOf("hello"),
            EmbeddingRequest(model = "m", input = JsonPrimitive("hello")).resolvedInputs(),
        )
        assertEquals(
            listOf("a", "b"),
            EmbeddingRequest(
                model = "m",
                input = JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b"))),
            ).resolvedInputs(),
        )
        assertFailsWith<IllegalArgumentException> {
            EmbeddingRequest(model = "m", input = JsonPrimitive(5)).resolvedInputs()
        }
        assertFailsWith<IllegalArgumentException> {
            EmbeddingRequest(
                model = "m",
                input = JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive(1))),
            ).resolvedInputs()
        }
        assertFailsWith<IllegalArgumentException> {
            EmbeddingRequest(
                model = "m",
                input = JsonObject(emptyMap<String, JsonElement>()),
            ).resolvedInputs()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Prompt template engine
    // ---------------------------------------------------------------------------------------------

    @Test
    fun promptFormatDetectionFromModelId() {
        assertEquals(PromptFormat.CHATML, PromptTemplateEngine.detectFormat("qwen3:1.7b"))
        assertEquals(PromptFormat.CHATML, PromptTemplateEngine.detectFormat("qwen3.5:4b"))
        assertEquals(PromptFormat.CHATML, PromptTemplateEngine.detectFormat("lfm3:1.7b"))
        assertEquals(PromptFormat.DEEPSEEK, PromptTemplateEngine.detectFormat("deepseek-r1:1.5b"))
        assertEquals(PromptFormat.GEMMA4, PromptTemplateEngine.detectFormat("gemma4:e2b"))
        assertEquals(PromptFormat.GEMMA4, PromptTemplateEngine.detectFormat("gemma4:e4b"))
        assertEquals(PromptFormat.EXAONE, PromptTemplateEngine.detectFormat("exaone4:1.2b"))
        assertEquals(PromptFormat.GRANITE, PromptTemplateEngine.detectFormat("granite4.2:3b"))
        assertEquals(PromptFormat.MISTRAL, PromptTemplateEngine.detectFormat("ministral-3:3b"))
        assertEquals(PromptFormat.GEMMA, PromptTemplateEngine.detectFormat("gemma3:1b"))
        assertEquals(PromptFormat.LLAMA3, PromptTemplateEngine.detectFormat("llama3.2:3b"))
        assertEquals(PromptFormat.MISTRAL, PromptTemplateEngine.detectFormat("mistral"))
        assertEquals(
            PromptFormat.MISTRAL,
            PromptTemplateEngine.detectFormat("mistral:7b-instruct-q4_K_M"),
        )
        assertEquals(PromptFormat.CHATML, PromptTemplateEngine.detectFormat("SmolLM2-360M-Instruct"))
        assertEquals(PromptFormat.PLAIN, PromptTemplateEngine.detectFormat("phi3:mini"))
        assertEquals(PromptFormat.PLAIN, PromptTemplateEngine.detectFormat("unknown-model"))
    }

    @Test
    fun importedGemma4WithoutTemplateStopsAtItsOwnTurnMarker() {
        // An imported file named "Gemma 4 E2B IT.gguf" keeps its original, spaced tag.
        val format = PromptTemplateEngine.detectFormat(
            "Gemma 4 E2B IT",
            ModelPromptMetadata(name = "Gemma 4 E2B IT", architecture = "gemma4"),
        )
        val filter = StopSequenceFilter(PromptTemplateEngine.defaultStopSequences(format))
        val output = filter.feed("답변<tu") + filter.feed("rn|>\n<|turn>user") + filter.finish()
        assertEquals("답변", output)
        assertEquals("<turn|>", filter.matchedStop)
        assertEquals("<|channel>thought" to "<channel|>", PromptTemplateEngine.thinkingTags(format))
    }

    @Test
    fun spacedGemma4FamilyIsDistinctFromParameterSizeAndRespectsExplicitTemplates() {
        assertEquals(
            PromptFormat.GEMMA4,
            PromptTemplateEngine.detectFormat("local-model", ModelPromptMetadata(architecture = "Gemma 4")),
        )
        assertEquals(
            PromptFormat.GEMMA4,
            PromptTemplateEngine.detectFormat("local-model", ModelPromptMetadata(name = "Gemma 4 E4B IT")),
        )
        assertEquals(PromptFormat.GEMMA, PromptTemplateEngine.detectFormat("Gemma 4B IT"))
        assertEquals(
            PromptFormat.GEMMA,
            PromptTemplateEngine.detectFormat("Gemma 4 E2B IT", ModelPromptMetadata(chatTemplate = "<start_of_turn>")),
        )
    }

    @Test
    fun promptFormatDetectionFromGgufChatTemplates() {
        val chatmlTemplate =
            "{% for message in messages %}<|im_start|>{{ message['role'] }}\n{{ message['content'] }}<|im_end|>\n{% endfor %}"
        assertEquals(
            PromptFormat.CHATML,
            PromptTemplateEngine.detectFormat("local-model", ModelPromptMetadata(chatTemplate = chatmlTemplate)),
        )
        assertEquals(
            PromptFormat.LLAMA3,
            PromptTemplateEngine.detectFormat(
                "local-model",
                ModelPromptMetadata(
                    chatTemplate = "<|start_header_id|>{{ role }}<|end_header_id|>\n\n{{ content }}<|eot_id|>",
                ),
            ),
        )
        assertEquals(
            PromptFormat.LLAMA3,
            PromptTemplateEngine.detectFormat(
                "local-model",
                ModelPromptMetadata(chatTemplate = "{{ bos_token }}<|start_header_id|>user<|end_header_id|>"),
            ),
        )
        assertEquals(
            PromptFormat.DEEPSEEK,
            PromptTemplateEngine.detectFormat(
                "local-model",
                ModelPromptMetadata(chatTemplate = "<｜begin▁of▁sentence｜>{{ content }}<｜User｜>"),
            ),
        )
        assertEquals(
            PromptFormat.DEEPSEEK,
            PromptTemplateEngine.detectFormat(
                "local-model",
                ModelPromptMetadata(chatTemplate = "{{ bos_token }}<｜User｜>{{ content }}<｜Assistant｜>"),
            ),
        )
        assertEquals(
            PromptFormat.GEMMA,
            PromptTemplateEngine.detectFormat(
                "local-model",
                ModelPromptMetadata(chatTemplate = "<start_of_turn>user\n{{ content }}<end_of_turn>\n"),
            ),
        )
        assertEquals(
            PromptFormat.MISTRAL,
            PromptTemplateEngine.detectFormat(
                "local-model",
                ModelPromptMetadata(
                    chatTemplate =
                        "{{ bos_token }}{% for m in messages %}[INST] {{ m['content'] }} [/INST]{% endfor %}",
                ),
            ),
        )
        assertEquals(
            PromptFormat.PLAIN,
            PromptTemplateEngine.detectFormat(
                "local-model",
                ModelPromptMetadata(chatTemplate = "{% for m in messages %}{{ m['content'] }}{% endfor %}"),
            ),
        )
        assertEquals(
            PromptFormat.CHATML,
            PromptTemplateEngine.detectFormat(
                "mistral:7b",
                ModelPromptMetadata(chatTemplate = chatmlTemplate),
            ),
        )
        assertEquals(
            PromptFormat.MISTRAL,
            PromptTemplateEngine.detectFormat("mistral:7b", ModelPromptMetadata(chatTemplate = "")),
        )
    }

    @Test
    fun promptFormatDetectionDistillInheritsStudentFormat() {
        assertEquals(
            PromptFormat.CHATML,
            PromptTemplateEngine.detectFormat("deepseek-r1-distill-qwen-1.5b"),
        )
        assertEquals(
            PromptFormat.LLAMA3,
            PromptTemplateEngine.detectFormat("deepseek-r1-distill-llama-8b"),
        )
        assertEquals(
            PromptFormat.LLAMA3,
            PromptTemplateEngine.detectFormat("DeepSeek-R1-Distill-Llama-70B-GGUF"),
        )
        assertEquals(
            PromptFormat.MISTRAL,
            PromptTemplateEngine.detectFormat("deepseek-r1-distill-mistral-7b"),
        )
        assertEquals(
            PromptFormat.MISTRAL,
            PromptTemplateEngine.detectFormat("deepseek-r1-distill-mixtral-8x7b"),
        )
        assertEquals(
            PromptFormat.GEMMA,
            PromptTemplateEngine.detectFormat("deepseek-r1-distill-gemma-7b"),
        )
        assertEquals(
            PromptFormat.PLAIN,
            PromptTemplateEngine.detectFormat("deepseek-r1-distill-phi-3"),
        )
    }

    @Test
    fun promptFormatDetectionUsesMetadataNameAndArchitecture() {
        assertEquals(
            PromptFormat.CHATML,
            PromptTemplateEngine.detectFormat("local-model", ModelPromptMetadata(name = "Qwen3-1.7B-Instruct")),
        )
        assertEquals(
            PromptFormat.GEMMA,
            PromptTemplateEngine.detectFormat("local-model", ModelPromptMetadata(name = "gemma-3-1b-it")),
        )
        for ((architecture, expected) in mapOf(
            "qwen2" to PromptFormat.CHATML,
            "deepseek2" to PromptFormat.DEEPSEEK,
            "gemma3" to PromptFormat.GEMMA,
            "llama" to PromptFormat.LLAMA3,
            "mistral" to PromptFormat.MISTRAL,
            "unknown_arch" to PromptFormat.PLAIN,
        )) {
            assertEquals(
                expected,
                PromptTemplateEngine.detectFormat("local-model", ModelPromptMetadata(architecture = architecture)),
            )
        }
        assertEquals(
            PromptFormat.MISTRAL,
            PromptTemplateEngine.detectFormat("mistral-7b", ModelPromptMetadata(architecture = "llama")),
        )
        assertEquals(
            PromptFormat.PLAIN,
            PromptTemplateEngine.detectFormat(
                "local-model",
                ModelPromptMetadata(name = "  ", architecture = "  "),
            ),
        )
    }

    @Test
    fun defaultStopSequencesPerFormat() {
        assertEquals(
            listOf("<|im_end|>", "<|endoftext|>"),
            PromptTemplateEngine.defaultStopSequences(PromptFormat.CHATML),
        )
        assertEquals(
            listOf("<|eot_id|>", "<|end_of_text|>"),
            PromptTemplateEngine.defaultStopSequences(PromptFormat.LLAMA3),
        )
        assertEquals(
            listOf("<｜end▁of▁sentence｜>", "<|end_of_sentence|>"),
            PromptTemplateEngine.defaultStopSequences(PromptFormat.DEEPSEEK),
        )
        assertEquals(
            listOf("<end_of_turn>", "<eos>"),
            PromptTemplateEngine.defaultStopSequences(PromptFormat.GEMMA),
        )
        assertEquals(
            listOf("</s>"),
            PromptTemplateEngine.defaultStopSequences(PromptFormat.MISTRAL),
        )
        assertEquals(
            listOf("\nUser:", "\nHuman:"),
            PromptTemplateEngine.defaultStopSequences(PromptFormat.PLAIN),
        )
    }

    @Test
    fun renderChatmlWithGenerationPromptAndThinking() {
        val expected = "<|im_start|>system\nYou are helpful.<|im_end|>\n" +
            "<|im_start|>user\nHi<|im_end|>\n" +
            "<|im_start|>assistant\nHello<|im_end|>\n" +
            "<|im_start|>user\nHow are you?<|im_end|>\n" +
            "<|im_start|>assistant\n"
        assertEquals(expected, PromptTemplateEngine.render(conversation, PromptFormat.CHATML))
        assertEquals(
            expected + "<think>\n",
            PromptTemplateEngine.render(conversation, PromptFormat.CHATML, enableThinking = true),
        )
        assertEquals(
            expected.removeSuffix("<|im_start|>assistant\n"),
            PromptTemplateEngine.render(conversation, PromptFormat.CHATML, addGenerationPrompt = false),
        )
    }

    @Test
    fun renderLlama3WithBosAndGenerationPrompt() {
        val expected = "<|start_header_id|>system<|end_header_id|>\n\nYou are helpful.<|eot_id|>" +
            "<|start_header_id|>user<|end_header_id|>\n\nHi<|eot_id|>" +
            "<|start_header_id|>assistant<|end_header_id|>\n\nHello<|eot_id|>" +
            "<|start_header_id|>user<|end_header_id|>\n\nHow are you?<|eot_id|>" +
            "<|start_header_id|>assistant<|end_header_id|>\n\n"
        assertEquals(expected, PromptTemplateEngine.render(conversation, PromptFormat.LLAMA3))
        assertEquals(
            "<|begin_of_text|>" + expected,
            PromptTemplateEngine.render(conversation, PromptFormat.LLAMA3, includeBos = true),
        )
        assertEquals(
            expected.removeSuffix("<|start_header_id|>assistant<|end_header_id|>\n\n"),
            PromptTemplateEngine.render(conversation, PromptFormat.LLAMA3, addGenerationPrompt = false),
        )
    }

    @Test
    fun renderDeepseekWithBosSystemFoldingAndThinking() {
        val bos = "<｜begin▁of▁sentence｜>"
        val userTag = "<｜User｜>"
        val assistantTag = "<｜Assistant｜>"
        val eos = "<｜end▁of▁sentence｜>"
        val expected = bos + "You are helpful." + userTag + "Hi" + assistantTag + "Hello" + eos +
            userTag + "How are you?" + assistantTag

        assertEquals(
            expected,
            PromptTemplateEngine.render(conversation, PromptFormat.DEEPSEEK, includeBos = true),
        )
        assertEquals(
            expected.removePrefix(bos),
            PromptTemplateEngine.render(conversation, PromptFormat.DEEPSEEK),
        )
        assertEquals(
            expected + "<think>\n",
            PromptTemplateEngine.render(
                conversation,
                PromptFormat.DEEPSEEK,
                includeBos = true,
                enableThinking = true,
            ),
        )
        assertEquals(
            expected.removeSuffix(assistantTag),
            PromptTemplateEngine.render(
                conversation,
                PromptFormat.DEEPSEEK,
                addGenerationPrompt = false,
                includeBos = true,
            ),
        )
    }

    @Test
    fun renderDeepseekJoinsMultipleSystemMessages() {
        val bos = "<｜begin▁of▁sentence｜>"
        val userTag = "<｜User｜>"
        val assistantTag = "<｜Assistant｜>"
        val eos = "<｜end▁of▁sentence｜>"
        val messages = listOf(
            PromptMessage("system", "sys one"),
            PromptMessage("system", "sys two"),
            PromptMessage("user", "u"),
            PromptMessage("assistant", "a"),
        )
        val expected = bos + "sys one\n\nsys two" + userTag + "u" + assistantTag + "a" + eos + assistantTag
        assertEquals(
            expected,
            PromptTemplateEngine.render(messages, PromptFormat.DEEPSEEK, includeBos = true),
        )
    }

    @Test
    fun renderGemmaFoldsSystemIntoFirstUserTurn() {
        val expected = "<start_of_turn>user\nYou are helpful.\n\nHi<end_of_turn>\n" +
            "<start_of_turn>model\nHello<end_of_turn>\n" +
            "<start_of_turn>user\nHow are you?<end_of_turn>\n" +
            "<start_of_turn>model\n"
        assertEquals(expected, PromptTemplateEngine.render(conversation, PromptFormat.GEMMA))
        assertEquals(
            "<bos>" + expected,
            PromptTemplateEngine.render(conversation, PromptFormat.GEMMA, includeBos = true),
        )
        assertEquals(
            expected.removeSuffix("<start_of_turn>model\n"),
            PromptTemplateEngine.render(conversation, PromptFormat.GEMMA, addGenerationPrompt = false),
        )
    }

    @Test
    fun renderGemmaPreservesSystemOnlyAndTrailingSystemTurns() {
        val folded = listOf(
            PromptMessage("system", "s1"),
            PromptMessage("system", "s2"),
            PromptMessage("user", "u"),
            PromptMessage("assistant", "a"),
            PromptMessage("system", "s3"),
        )
        val expected = "<start_of_turn>user\ns1\n\ns2\n\nu<end_of_turn>\n" +
            "<start_of_turn>model\na<end_of_turn>\n" +
            "<start_of_turn>user\ns3<end_of_turn>\n"
        assertEquals(
            expected,
            PromptTemplateEngine.render(folded, PromptFormat.GEMMA, addGenerationPrompt = false),
        )
        assertEquals(
            "<start_of_turn>user\nsys<end_of_turn>\n<start_of_turn>model\nasst<end_of_turn>\n",
            PromptTemplateEngine.render(
                listOf(PromptMessage("system", "sys"), PromptMessage("assistant", "asst")),
                PromptFormat.GEMMA,
                addGenerationPrompt = false,
            ),
        )
        assertEquals(
            "<start_of_turn>user\nonly<end_of_turn>\n",
            PromptTemplateEngine.render(
                listOf(PromptMessage("system", "only")),
                PromptFormat.GEMMA,
                addGenerationPrompt = false,
            ),
        )
    }

    @Test
    fun renderMistralFoldsSystemAndIgnoresGenerationPrompt() {
        val expected = "[INST] You are helpful.\n\nHi [/INST] Hello</s>[INST] How are you? [/INST]"
        assertEquals(expected, PromptTemplateEngine.render(conversation, PromptFormat.MISTRAL))
        assertEquals(
            "<s>" + expected,
            PromptTemplateEngine.render(conversation, PromptFormat.MISTRAL, includeBos = true),
        )
        assertEquals(
            expected,
            PromptTemplateEngine.render(conversation, PromptFormat.MISTRAL, addGenerationPrompt = false),
        )
    }

    @Test
    fun renderMistralHandlesSystemBeforeAssistantAndTrailingSystem() {
        val leading = listOf(
            PromptMessage("system", "s1"),
            PromptMessage("system", "s2"),
            PromptMessage("assistant", "a"),
            PromptMessage("user", "u"),
        )
        assertEquals(
            "[INST] s1\n\ns2 [/INST] a</s>[INST] u [/INST]",
            PromptTemplateEngine.render(leading, PromptFormat.MISTRAL, addGenerationPrompt = false),
        )
        val trailing = listOf(
            PromptMessage("user", "hi"),
            PromptMessage("system", "late"),
        )
        assertEquals(
            "[INST] hi [/INST][INST] late [/INST]",
            PromptTemplateEngine.render(trailing, PromptFormat.MISTRAL, addGenerationPrompt = false),
        )
    }

    @Test
    fun renderPlainLabelsAndGenerationPrompt() {
        val expected = "System: You are helpful.\n" +
            "User: Hi\n" +
            "Assistant: Hello\n" +
            "User: How are you?\n" +
            "Assistant:"
        assertEquals(expected, PromptTemplateEngine.render(conversation, PromptFormat.PLAIN))
        assertEquals(
            expected.removeSuffix("Assistant:"),
            PromptTemplateEngine.render(conversation, PromptFormat.PLAIN, addGenerationPrompt = false),
        )
        assertEquals(
            expected,
            PromptTemplateEngine.render(
                conversation,
                PromptFormat.PLAIN,
                includeBos = true,
                enableThinking = true,
            ),
        )
        val aliases = listOf(
            PromptMessage("developer", "d"),
            PromptMessage("human", "h"),
            PromptMessage("MODEL", "m"),
            PromptMessage("unknown", "w"),
        )
        assertEquals(
            "System: d\nUser: h\nAssistant: m\nUser: w\n",
            PromptTemplateEngine.render(aliases, PromptFormat.PLAIN, addGenerationPrompt = false),
        )
    }

    @Test
    fun renderNormalizesRoleAliases() {
        val messages = listOf(
            PromptMessage("  SYSTEM  ", "s"),
            PromptMessage("developer", "d"),
            PromptMessage("instruction", "i"),
            PromptMessage("human", "u"),
            PromptMessage("  MODEL ", "m"),
            PromptMessage("bot", "b"),
            PromptMessage("ai", "c"),
            PromptMessage("unrecognized", "w"),
        )
        val expected = "<|im_start|>system\ns<|im_end|>\n" +
            "<|im_start|>system\nd<|im_end|>\n" +
            "<|im_start|>system\ni<|im_end|>\n" +
            "<|im_start|>user\nu<|im_end|>\n" +
            "<|im_start|>assistant\nm<|im_end|>\n" +
            "<|im_start|>assistant\nb<|im_end|>\n" +
            "<|im_start|>assistant\nc<|im_end|>\n" +
            "<|im_start|>user\nw<|im_end|>\n"
        assertEquals(
            expected,
            PromptTemplateEngine.render(messages, PromptFormat.CHATML, addGenerationPrompt = false),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Stop sequence filter
    // ---------------------------------------------------------------------------------------------

    @Test
    fun stopFilterIsInvariantToChunkBoundaries() {
        val stops = listOf("<|im_end|>", "\nUser:")
        val text = "Hello world<|im_end|>ignored tail"
        val chunkings = listOf(
            listOf(text),
            text.map { it.toString() },
            text.chunked(3),
            listOf("Hel", "lo wor", "ld<|im", "_end|>ign", "ored tail"),
        )
        for (chunks in chunkings) {
            val (output, filter) = runStopFilter(stops, chunks)
            assertEquals("Hello world", output, "chunks=$chunks")
            assertTrue(filter.isStopped, "chunks=$chunks")
            assertTrue(filter.isFinished, "chunks=$chunks")
            assertEquals("<|im_end|>", filter.matchedStop, "chunks=$chunks")
        }
    }

    @Test
    fun stopFilterPrefersLongestMatchAtEarliestPosition() {
        val longestAtSamePosition = runStopFilter(listOf("ab", "abc"), listOf("zabc"))
        assertEquals("z", longestAtSamePosition.first)
        assertEquals("abc", longestAtSamePosition.second.matchedStop)

        val earliestWins = runStopFilter(listOf("bc", "abc"), listOf("xabc"))
        assertEquals("x", earliestWins.first)
        assertEquals("abc", earliestWins.second.matchedStop)

        val earliestOverLater = runStopFilter(listOf("b", "ab"), listOf("zab"))
        assertEquals("z", earliestOverLater.first)
        assertEquals("ab", earliestOverLater.second.matchedStop)

        val earlierStopSequence = runStopFilter(
            listOf("\nUser:", "<|im_end|>"),
            listOf("abc\nUser:def<|im_end|>"),
        )
        assertEquals("abc", earlierStopSequence.first)
        assertEquals("\nUser:", earlierStopSequence.second.matchedStop)
    }

    @Test
    fun stopFilterSuppressesMultiTokenStopAndTrailingOutput() {
        val filter = StopSequenceFilter("<|im_end|>", "\nUser:")
        val output = StringBuilder()
        output.append(filter.feed("Sure!"))
        output.append(filter.feed("<|im"))
        output.append(filter.feed("_end|> and more"))
        assertEquals("Sure!", output.toString())
        assertTrue(filter.isStopped)
        assertEquals("<|im_end|>", filter.matchedStop)
        assertEquals(0, filter.pendingLength)
        assertEquals("", filter.feed("ignored"))
        assertEquals("", filter.finish())
        assertTrue(filter.isFinished)
    }

    @Test
    fun stopFilterFlushesPartialPrefixOnFinish() {
        val filter = StopSequenceFilter("<|im_end|>", "\nUser:")
        assertEquals("abc", filter.feed("abc<|im"))
        assertEquals(4, filter.pendingLength)
        assertFalse(filter.isStopped)
        assertEquals("<|im", filter.finish())
        assertTrue(filter.isFinished)
        assertFalse(filter.isStopped)
        assertNull(filter.matchedStop)
        assertEquals(0, filter.pendingLength)

        assertEquals("", filter.finish())
        assertEquals("", filter.feed("more"))
    }

    @Test
    fun stopFilterReleasesNonMatchingPrefix() {
        val filter = StopSequenceFilter("<|im_end|>", "\nUser:")
        assertEquals("abc", filter.feed("abc<"))
        assertEquals(1, filter.pendingLength)
        assertEquals("", filter.feed("|im"))
        assertEquals(4, filter.pendingLength)
        assertEquals("<|imx", filter.feed("x"))
        assertEquals(0, filter.pendingLength)
        assertFalse(filter.isStopped)
        assertEquals("", filter.finish())
        assertTrue(filter.isFinished)
    }

    @Test
    fun stopFilterHandlesKoreanAndUtf8Text() {
        val stops = listOf("끝", "<|im_end|>")
        val text = "안녕하세요끝추가"
        val (oneShot, oneShotFilter) = runStopFilter(stops, listOf(text))
        assertEquals("안녕하세요", oneShot)
        assertEquals("끝", oneShotFilter.matchedStop)

        val (charByChar, charFilter) = runStopFilter(stops, text.map { it.toString() })
        assertEquals("안녕하세요", charByChar)
        assertEquals("끝", charFilter.matchedStop)

        val emoji = runStopFilter(listOf("<|im_end|>"), listOf("😀😀", "<|im", "_end|>", "😀"))
        assertEquals("😀😀", emoji.first)
        assertEquals("<|im_end|>", emoji.second.matchedStop)
    }

    @Test
    fun stopFilterHandlesEmptyStopListAndEmptyChunks() {
        val filter = StopSequenceFilter(listOf("", ""))
        assertEquals("", filter.feed(""))
        assertEquals("hello", filter.feed("hello"))
        assertEquals(" world", filter.feed(" world"))
        assertEquals("", filter.finish())
        assertFalse(filter.isStopped)
        assertNull(filter.matchedStop)
        assertEquals(0, filter.pendingLength)

        val listCtor = StopSequenceFilter(emptyList())
        assertEquals("abc", listCtor.feed("abc"))
        assertEquals("def", listCtor.feed("def"))
        assertEquals("", listCtor.finish())
        assertFalse(listCtor.isStopped)
    }

    @Test
    fun stopFilterMatchesStopAtStreamStart() {
        val filter = StopSequenceFilter("STOP")
        assertEquals("", filter.feed("STOP"))
        assertTrue(filter.isStopped)
        assertEquals("STOP", filter.matchedStop)
        assertEquals("", filter.feed("tail"))
        assertEquals("", filter.finish())
        assertTrue(filter.isFinished)
    }

    // ---------------------------------------------------------------------------------------------
    // Thinking stream parser
    // ---------------------------------------------------------------------------------------------

    @Test
    fun thinkingParserSplitsTaggedReasoningInvariantToChunking() {
        val text = "<think>reasoning</think>\nanswer"
        val chunkings = listOf(
            listOf(text),
            text.map { it.toString() },
            listOf("<thi", "nk>rea", "soning</th", "ink>\nan", "swer"),
        )
        for (chunks in chunkings) {
            val (content, thinking) = runThinkingParser(chunks)
            assertEquals("answer", content, "chunks=$chunks")
            assertEquals("reasoning", thinking, "chunks=$chunks")
        }
    }

    @Test
    fun thinkingParserFlushesPartialOpenTagAtEof() {
        val parser = ThinkingStreamParser()
        val held = parser.feed("hello <thi")
        assertEquals("hello ", held.content)
        assertEquals("", held.thinking)
        val tail = parser.finish()
        assertEquals("<thi", tail.content)
        assertEquals("", tail.thinking)
        assertEquals(ThinkingDelta(), parser.feed("late"))
        assertEquals(ThinkingDelta(), parser.finish())
    }

    @Test
    fun thinkingParserStartsInsideThinkingStripsLeadingNewline() {
        val parser = ThinkingStreamParser(startsInsideThinking = true)
        val delta = parser.feed("reasoning</think>\nanswer")
        assertEquals("reasoning", delta.thinking)
        assertEquals("answer", delta.content)
        assertEquals(ThinkingDelta(), parser.finish())

        val doubleNewline = ThinkingStreamParser(startsInsideThinking = true)
        val doubleDelta = doubleNewline.feed("r</think>\n\nanswer")
        assertEquals("r", doubleDelta.thinking)
        assertEquals("\nanswer", doubleDelta.content)
    }

    @Test
    fun stopFilterDoesNotSwallowThinkCloseTagAndSplitStillWorks() {
        val stopFilter = StopSequenceFilter(listOf("<|im_end|>", "<|endoftext|>"))
        val parser = ThinkingStreamParser(startsInsideThinking = true)
        val content = StringBuilder()
        val thinking = StringBuilder()
        val chunks = listOf(
            "\n",
            "</think>",
            "\n\n",
            "2 + 1 = 3",
            "<|im_end|>",
        )
        for (chunk in chunks) {
            val safe = stopFilter.feed(chunk)
            if (safe.isEmpty()) continue
            val delta = parser.feed(safe)
            content.append(delta.content)
            thinking.append(delta.thinking)
        }
        val tail = parser.finish()
        content.append(tail.content)
        thinking.append(tail.thinking)

        assertTrue(stopFilter.isStopped)
        assertTrue(content.toString().contains("2 + 1 = 3"))
        assertFalse(content.contains("</think>"))
        assertFalse(thinking.contains("2 + 1 = 3"))
    }

    @Test
    fun thinkingParserStartsInsideThinkingHandlesCrlfAndUnclosedBlock() {
        val (content, thinking) = runThinkingParser(
            listOf("think</thi", "nk>\r", "\nanswer"),
            ThinkingStreamParser(startsInsideThinking = true),
        )
        assertEquals("answer", content)
        assertEquals("think", thinking)

        val (unclosedContent, unclosedThinking) = runThinkingParser(
            listOf("just ", "reasoning"),
            ThinkingStreamParser(startsInsideThinking = true),
        )
        assertEquals("", unclosedContent)
        assertEquals("just reasoning", unclosedThinking)
    }

    @Test
    fun thinkingParserFlushesPartialCloseTagAtEofInsideThinking() {
        val parser = ThinkingStreamParser(startsInsideThinking = true)
        val first = parser.feed("abc</thi")
        assertEquals("abc", first.thinking)
        assertEquals("", first.content)
        val tail = parser.finish()
        assertEquals("</thi", tail.thinking)
        assertEquals("", tail.content)
    }

    @Test
    fun thinkingParserPassesThroughPlainTextWithoutSwallowingAngleBrackets() {
        val text = "This is a < b and <thin> is not a tag.\nSecond line"
        val chunkings = listOf(listOf(text), text.map { it.toString() }, text.chunked(4))
        for (chunks in chunkings) {
            val (content, thinking) = runThinkingParser(chunks)
            assertEquals(text, content, "chunks=$chunks")
            assertEquals("", thinking, "chunks=$chunks")
        }
        val (partialContent, partialThinking) = runThinkingParser(listOf("hello <th"))
        assertEquals("hello <th", partialContent)
        assertEquals("", partialThinking)
    }

    @Test
    fun thinkingParserHandlesMultipleBlocks() {
        val (content, thinking) = runThinkingParser(
            listOf("<think>a</think>\nmid<think>b</think>\nend"),
        )
        assertEquals("midend", content)
        assertEquals("ab", thinking)
    }

    @Test
    fun thinkingParserIgnoresInputAfterFinish() {
        val parser = ThinkingStreamParser()
        val first = parser.feed("<think>x</think>\nvisible")
        assertEquals("visible", first.content)
        assertEquals("x", first.thinking)
        assertEquals(ThinkingDelta(), parser.finish())
        assertEquals(ThinkingDelta(), parser.feed("late"))
        assertEquals(ThinkingDelta(), parser.finish())
    }

    @Test
    fun thinkingParserRejectsEmptyTags() {
        assertFailsWith<IllegalArgumentException> {
            ThinkingStreamParser(openTag = "")
        }
        assertFailsWith<IllegalArgumentException> {
            ThinkingStreamParser(closeTag = "")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // SSE formatting and token estimation
    // ---------------------------------------------------------------------------------------------

    @Test
    fun sseFormatterFormatsMultilineDataAndDone() {
        assertEquals("data: {\"token\":\"hi\"}\n\n", SseFormatter.formatData("{\"token\":\"hi\"}"))
        assertEquals(
            "data: line one\ndata: line two\n\n",
            SseFormatter.formatData("line one\nline two"),
        )
        assertEquals("data: \n\n", SseFormatter.formatData(""))
        assertEquals("data: [DONE]\n\n", SseFormatter.formatDone())
        assertEquals("text/event-stream; charset=utf-8", SseFormatter.CONTENT_TYPE)
        assertEquals("application/x-ndjson; charset=utf-8", SseFormatter.NDJSON_CONTENT_TYPE)
    }

    @Test
    fun sseFormatterFormatsCommentsAndNdjsonLines() {
        assertEquals(": ping\n\n", SseFormatter.formatComment("ping"))
        assertEquals(":\n\n", SseFormatter.formatComment(""))
        assertEquals(": line1\n: line2\n\n", SseFormatter.formatComment("line1\nline2"))
        assertEquals("{\"a\":1}\n", SseFormatter.formatNdjsonLine("{\"a\":1}"))
        assertEquals("{\"a\":1}\n", SseFormatter.formatNdjsonLine("{\"a\":1}\n"))
        assertEquals(
            "{\"a\":1}\n{\"b\":2}\n",
            SseFormatter.formatNdjsonLine("{\"a\":1}\n{\"b\":2}"),
        )
    }

    @Test
    fun tokenEstimatorCountsAsciiKoreanAndEmoji() {
        assertEquals(0, TokenEstimator.estimateText(""))
        assertEquals(1, TokenEstimator.estimateText("a"))
        assertEquals(1, TokenEstimator.estimateText("abcd"))
        assertEquals(2, TokenEstimator.estimateText("abcde"))
        assertEquals(2, TokenEstimator.estimateText("hello"))
        assertEquals(3, TokenEstimator.estimateText("hello world"))
        assertEquals(5, TokenEstimator.estimateText("안녕하세요"))
        assertEquals(2, TokenEstimator.estimateText("안녕"))
        assertEquals(2, TokenEstimator.estimateText("😀"))
        assertEquals(4, TokenEstimator.estimateText("😀😀"))

        assertTrue(TokenEstimator.estimateText("안녕하세요") > TokenEstimator.estimateText("hello"))
        assertTrue(TokenEstimator.estimateText("hello") > TokenEstimator.estimateText("abcd"))
        assertTrue(TokenEstimator.estimateText("😀") > TokenEstimator.estimateText("abcd"))
    }

    @Test
    fun tokenEstimatorHandlesNewlinesCjkAndOtherUnicode() {
        assertEquals(1, TokenEstimator.estimateText("\n"))
        assertEquals(2, TokenEstimator.estimateText("\r\n"))
        assertEquals(2, TokenEstimator.estimateText("a\nb"))
        assertEquals(4, TokenEstimator.estimateText("line1\nline2"))
        assertEquals(2, TokenEstimator.estimateText("你好"))
        assertEquals(3, TokenEstimator.estimateText("你好abc"))
        assertEquals(1, TokenEstimator.estimateText("é"))
        assertEquals(2, TokenEstimator.estimateText("ééé"))
        assertEquals(4, TokenEstimator.estimateText("❤️"))
    }

    @Test
    fun tokenEstimatorEstimatesMessages() {
        assertEquals(0, TokenEstimator.estimateMessages(emptyList()))
        assertEquals(
            2,
            TokenEstimator.estimateMessages(listOf(PromptMessage("user", "Hi"))),
        )

        val messages = listOf(
            PromptMessage("user", "Hi"),
            PromptMessage("assistant", "hello"),
            PromptMessage("system", "안녕"),
            PromptMessage("user", ""),
        )
        // user(1) + Hi(1) + assistant(3) + hello(2) + system(2) + 안녕(2) + user(1) + ""(0)
        assertEquals(12, TokenEstimator.estimateMessages(messages))
    }

    @Test
    fun thinkingParamParserHandlesBoolEffortStringsAndBudgets() {
        val off = ThinkingParamParser.resolve(think = JsonPrimitive(false))
        assertFalse(off.enabled)
        assertEquals(0, off.budgetTokens)
        assertTrue(off.explicitlyDisabled)

        val low = ThinkingParamParser.resolve(think = JsonPrimitive("low"))
        assertTrue(low.enabled)
        assertEquals(256, low.budgetTokens)

        val high = ThinkingParamParser.resolve(reasoningEffort = "high")
        assertTrue(high.enabled)
        assertEquals(4096, high.budgetTokens)

        val custom = ThinkingParamParser.resolve(think = JsonPrimitive(true), thinkingBudget = 768)
        assertTrue(custom.enabled)
        assertEquals(768, custom.budgetTokens)

        val noneEffort = ThinkingParamParser.resolve(reasoningEffort = "none", defaultEnabled = true)
        assertFalse(noneEffort.enabled)
        assertTrue(noneEffort.explicitlyDisabled)
    }

    @Test
    fun gemma4AndChatmlThinkingDirectiveAndParserWork() {
        val gemma4Open = PromptTemplateEngine.render(
            messages = listOf(PromptMessage("user", "Hi")),
            format = PromptFormat.GEMMA4,
            enableThinking = true,
        )
        assertTrue(gemma4Open.endsWith("<|turn>model\n<|channel>thought\n"))

        val gemma4Suppressed = PromptTemplateEngine.render(
            messages = listOf(PromptMessage("user", "Hi")),
            format = PromptFormat.GEMMA4,
            enableThinking = false,
            suppressThinking = true,
        )
        assertTrue(gemma4Suppressed.endsWith("<|turn>model\n<|channel>thought\n<channel|>\n"))

        val (openTag, closeTag) = PromptTemplateEngine.thinkingTags(PromptFormat.GEMMA4)
        val (content, thinking) = runThinkingParser(
            chunks = listOf("step 1", "<chan", "nel|>\nFinal answer"),
            parser = ThinkingStreamParser(openTag = openTag, closeTag = closeTag, startsInsideThinking = true),
        )
        assertEquals("step 1", thinking)
        assertEquals("Final answer", content)
    }

    @Test
    fun systemOneDtosAndNormalizerHandleChoiceScoreAndNoul() {
        val wire = """
            {
              "model": "d1:3b",
              "state": "Checkout returned 500 errors since 9am.",
              "questions": {
                "label": {
                  "type": "choice",
                  "instructions": "Which team owns this ticket?",
                  "criteria": {"billing": "Payments", "bug": "Software errors"}
                },
                "severity": {
                  "type": "score",
                  "instructions": "Rate severity",
                  "criteria": ["Low", "Medium", "High"]
                },
                "urgent": {
                  "type": "noul",
                  "instructions": "Is this urgent?"
                }
              }
            }
        """.trimIndent()
        val req = ProtocolJson.json.decodeFromString(SystemOneRequest.serializer(), wire)
        assertEquals("d1:3b", req.model)
        assertEquals(2, SystemOneNormalizer.parseOptions(req.questions["label"]!!).size)
        assertEquals(3, SystemOneNormalizer.parseOptions(req.questions["severity"]!!).size)
        assertEquals(listOf("true", "false"), SystemOneNormalizer.parseOptions(req.questions["urgent"]!!).map { it.key })
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private fun runStopFilter(
        stops: List<String>,
        chunks: List<String>,
    ): Pair<String, StopSequenceFilter> {
        val filter = StopSequenceFilter(stops)
        val output = StringBuilder()
        for (chunk in chunks) {
            output.append(filter.feed(chunk))
        }
        output.append(filter.finish())
        return output.toString() to filter
    }

    private fun runThinkingParser(
        chunks: List<String>,
        parser: ThinkingStreamParser = ThinkingStreamParser(),
    ): Pair<String, String> {
        val content = StringBuilder()
        val thinking = StringBuilder()
        for (chunk in chunks) {
            val delta = parser.feed(chunk)
            content.append(delta.content)
            thinking.append(delta.thinking)
        }
        val tail = parser.finish()
        content.append(tail.content)
        thinking.append(tail.thinking)
        return content.toString() to thinking.toString()
    }
}
