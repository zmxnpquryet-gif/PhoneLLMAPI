package com.pocketllm.api.server

import com.pocketllm.api.engine.DIAGNOSTIC_MODEL_ID
import com.pocketllm.api.engine.InferenceScheduler
import com.pocketllm.api.engine.QueueFullException
import com.pocketllm.api.engine.QueueTimeoutException
import com.pocketllm.api.engine.ModelDescriptor
import com.pocketllm.api.engine.ModelLifecycleManager
import com.pocketllm.api.protocol.ProtocolJson
import com.pocketllm.api.protocol.ollama.OllamaChatResponse
import com.pocketllm.api.protocol.ollama.OllamaEmbedResponse
import com.pocketllm.api.protocol.ollama.OllamaGenerateResponse
import com.pocketllm.api.protocol.ollama.OllamaLegacyEmbeddingResponse
import com.pocketllm.api.protocol.ollama.OllamaPsResponse
import com.pocketllm.api.protocol.ollama.OllamaPullProgress
import com.pocketllm.api.protocol.ollama.OllamaShowResponse
import com.pocketllm.api.protocol.ollama.OllamaTagsResponse
import com.pocketllm.api.protocol.ollama.OllamaVersionResponse
import com.pocketllm.api.protocol.openai.ChatCompletionResponse
import com.pocketllm.api.protocol.openai.CompletionRequest
import com.pocketllm.api.protocol.openai.CompletionResponse
import com.pocketllm.api.protocol.openai.EmbeddingResponse
import com.pocketllm.api.protocol.openai.ModelListResponse
import com.pocketllm.api.protocol.openai.StreamOptions
import com.pocketllm.api.protocol.systemone.SystemOneResponse
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.options
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteReadChannel
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class ServerIntegrationTest {

    private fun createLifecycle() = ModelLifecycleManager(
        llamaBridge = null,
        diagnosticTokenDelayMs = 0L,
    )

    private suspend fun HttpClient.completions(request: CompletionRequest): List<CompletionResponse> {
        val response = post("/v1/completions") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(ProtocolJson.json.encodeToString(CompletionRequest.serializer(), request))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        val payloads = if (request.stream) {
            val frames = body.lines().filter { it.isNotBlank() }
            assertEquals("data: [DONE]", frames.last())
            frames.dropLast(1).map { it.removePrefix("data: ") }
        } else listOf(body)
        return payloads.map { ProtocolJson.json.decodeFromString(CompletionResponse.serializer(), it) }
    }

    @Test
    fun `text completion streams honor echo exactly once and preserve the plain response`() = testApplication {
        val lifecycle = createLifecycle()
        application { configurePocketLlmApi(lifecycle, { ServerConfig(requireAuth = false) }) }
        try {
            val prompt = "첫 줄\nsecond line"
            val request = CompletionRequest(DIAGNOSTIC_MODEL_ID, listOf(prompt), maxTokens = 3)
            val plain = client.completions(request).single().choices.single().text
            for (echo in listOf(false, true)) {
                val frames = client.completions(request.copy(stream = true, echo = echo))
                assertTrue(frames.all { it.usage == null })
                assertEquals((if (echo) prompt else "") + plain, frames.joinToString("") { it.choices.single().text })
            }
            // Stop at the diagnostic engine's opening bracket, before any generated text.
            val stopped = client.completions(request.copy(stream = true, echo = true, stop = listOf("[")))
            assertEquals(prompt, stopped.joinToString("") { it.choices.single().text })
            assertEquals("stop", stopped.last().choices.single().finishReason)
        } finally {
            lifecycle.shutdown()
        }
    }

    @Test
    fun `text completion streams send requested usage after the finish event`() = testApplication {
        val lifecycle = createLifecycle()
        application { configurePocketLlmApi(lifecycle, { ServerConfig(requireAuth = false) }) }
        try {
            val request = CompletionRequest(DIAGNOSTIC_MODEL_ID, listOf("Usage"), maxTokens = 3)
            val plain = client.completions(request).single()
            val frames = client.completions(request.copy(stream = true, streamOptions = StreamOptions(includeUsage = true)))
            assertTrue(frames.last().choices.isEmpty())
            assertEquals(plain.usage, frames.last().usage)
            assertTrue(frames.dropLast(1).all { it.usage == null })
            assertEquals(plain.choices.single().finishReason, frames[frames.lastIndex - 1].choices.single().finishReason)
            assertTrue(frames.all { it.id == frames.first().id })
        } finally {
            lifecycle.shutdown()
        }
    }

    @Test
    fun `server forwards initial and live queue settings to its inference slot`() = runTest {
        val scheduler = InferenceScheduler()
        val lifecycle = ModelLifecycleManager(null, scheduler)
        val config = ServerConfig(maxQueueSize = 0)
        val server = LlmApiServer(lifecycle, config)
        try {
            scheduler.withInferenceSlot {
                assertFailsWith<QueueFullException> { lifecycle.unloadCurrent() }
                server.updateConfig(config.copy(maxQueueSize = 1, queueTimeoutMs = 25))
                val timeout = assertFailsWith<QueueTimeoutException> { lifecycle.unloadCurrent() }
                assertEquals(25L, timeout.timeoutMs)
            }
        } finally {
            lifecycle.shutdown()
        }
    }

    @Test
    fun `Ollama root, version, health, tags, show, ps, preload, and unload endpoints work`() = testApplication {
        val lifecycle = createLifecycle()
        val logStore = RequestLogStore()
        application {
            configurePocketLlmApi(
                lifecycle = lifecycle,
                configProvider = { ServerConfig(requireAuth = false) },
                logStore = logStore,
            )
        }

        // GET / and HEAD /
        val root = client.get("/")
        assertEquals(HttpStatusCode.OK, root.status)
        assertEquals("Ollama is running", root.bodyAsText())
        assertEquals(HttpStatusCode.OK, client.head("/").status)

        // GET /api/version
        val ver = ProtocolJson.json.decodeFromString(
            OllamaVersionResponse.serializer(),
            client.get("/api/version").bodyAsText(),
        )
        assertTrue(ver.version.contains("pocketllm"))

        // GET /api/tags
        val tags = ProtocolJson.json.decodeFromString(
            OllamaTagsResponse.serializer(),
            client.get("/api/tags").bodyAsText(),
        )
        assertTrue(tags.models.any { it.name == DIAGNOSTIC_MODEL_ID })

        // POST /api/show (even without Content-Type: application/json like raw curl -d!)
        val showResp = client.post("/api/show") {
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID"}""")
        }
        assertEquals(HttpStatusCode.OK, showResp.status)
        val show = ProtocolJson.json.decodeFromString(OllamaShowResponse.serializer(), showResp.bodyAsText())
        assertEquals("diagnostic", show.details.format)

        // POST /api/generate with empty prompt preloads model -> visible in /api/ps
        val preload = client.post("/api/generate") {
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","prompt":""}""")
        }
        assertEquals(HttpStatusCode.OK, preload.status)
        val psLoaded = ProtocolJson.json.decodeFromString(
            OllamaPsResponse.serializer(),
            client.get("/api/ps").bodyAsText(),
        )
        assertEquals(1, psLoaded.models.size)
        assertEquals(DIAGNOSTIC_MODEL_ID, psLoaded.models[0].name)

        // Empty prompt + keep_alive: 0 unloads model -> /api/ps becomes empty
        val unload = client.post("/api/generate") {
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","prompt":"","keep_alive":0}""")
        }
        assertEquals(HttpStatusCode.OK, unload.status)
        val psEmpty = ProtocolJson.json.decodeFromString(
            OllamaPsResponse.serializer(),
            client.get("/api/ps").bodyAsText(),
        )
        assertTrue(psEmpty.models.isEmpty())

        lifecycle.shutdown()
    }

    @Test
    fun `Ollama chat and generate support NDJSON streaming, non-streaming, thinking, and JSON format`() = testApplication {
        val lifecycle = createLifecycle()
        val logStore = RequestLogStore()
        application {
            configurePocketLlmApi(
                lifecycle = lifecycle,
                configProvider = { ServerConfig(requireAuth = false) },
                logStore = logStore,
            )
        }

        // Streaming /api/chat (default stream=true) with think=true
        val streamResp = client.post("/api/chat") {
            setBody(
                """{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"안녕하세요"}],"think":true}""",
            )
        }
        assertEquals(HttpStatusCode.OK, streamResp.status)
        val lines = streamResp.bodyAsText().lines().filter { it.isNotBlank() }
        assertTrue(lines.size >= 2, "expected multiple NDJSON chunks, got ${lines.size}")
        val chunks = lines.map { ProtocolJson.json.decodeFromString(OllamaChatResponse.serializer(), it) }
        assertTrue(chunks.last().done)
        assertNotNull(chunks.last().evalCount)
        assertTrue(chunks.any { !it.message.thinking.isNullOrEmpty() })
        assertTrue(chunks.joinToString("") { it.message.content }.isNotBlank())

        // Non-streaming /api/generate with format="json"
        val genResp = client.post("/api/generate") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","prompt":"json 주세요","stream":false,"format":"json"}""")
        }
        assertEquals(HttpStatusCode.OK, genResp.status)
        val gen = ProtocolJson.json.decodeFromString(OllamaGenerateResponse.serializer(), genResp.bodyAsText())
        assertTrue(gen.done)
        val parsedJson = ProtocolJson.json.parseToJsonElement(gen.response).jsonObject
        assertNotNull(parsedJson)

        // /api/embed (batch array) and legacy /api/embeddings
        val embedResp = client.post("/api/embed") {
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","input":["hello","world"]}""")
        }
        assertEquals(HttpStatusCode.OK, embedResp.status)
        val emb = ProtocolJson.json.decodeFromString(OllamaEmbedResponse.serializer(), embedResp.bodyAsText())
        assertEquals(2, emb.embeddings.size)

        val legacyEmb = ProtocolJson.json.decodeFromString(
            OllamaLegacyEmbeddingResponse.serializer(),
            client.post("/api/embeddings") {
                setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","prompt":"hello"}""")
            }.bodyAsText(),
        )
        assertTrue(legacyEmb.embedding.isNotEmpty())
        assertTrue(logStore.metrics.value.totalRequests >= 4L)

        lifecycle.shutdown()
    }

    @Test
    fun `OpenAI compatibility endpoints support models, chat JSON, SSE with usage, and embeddings`() = testApplication {
        val lifecycle = createLifecycle()
        application {
            configurePocketLlmApi(
                lifecycle = lifecycle,
                configProvider = { ServerConfig(requireAuth = false, allowOpenAiCompat = true) },
            )
        }

        // GET /v1/models
        val models = ProtocolJson.json.decodeFromString(
            ModelListResponse.serializer(),
            client.get("/v1/models").bodyAsText(),
        )
        assertTrue(models.data.any { it.id == DIAGNOSTIC_MODEL_ID })

        // Non-streaming POST /v1/chat/completions
        val chatResp = client.post("/v1/chat/completions") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(
                """{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"Hello OpenAI"}],"stream":false}""",
            )
        }
        assertEquals(HttpStatusCode.OK, chatResp.status)
        val chat = ProtocolJson.json.decodeFromString(ChatCompletionResponse.serializer(), chatResp.bodyAsText())
        assertEquals(1, chat.choices.size)
        assertNotNull(chat.usage)
        assertTrue(chat.usage!!.totalTokens > 0)

        // Streaming SSE POST /v1/chat/completions with include_usage=true
        val sseResp = client.post("/v1/chat/completions") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(
                """{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"Stream me"}],"stream":true,"stream_options":{"include_usage":true}}""",
            )
        }
        assertEquals(HttpStatusCode.OK, sseResp.status)
        val sseBody = sseResp.bodyAsText()
        assertTrue(sseBody.contains("data: [DONE]"))
        assertTrue(sseBody.contains("\"chat.completion.chunk\""))
        assertTrue(sseBody.contains("\"usage\""))

        // POST /v1/embeddings
        val embResp = client.post("/v1/embeddings") {
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","input":["one","two"]}""")
        }
        assertEquals(HttpStatusCode.OK, embResp.status)
        val emb = ProtocolJson.json.decodeFromString(EmbeddingResponse.serializer(), embResp.bodyAsText())
        assertEquals(2, emb.data.size)

        lifecycle.shutdown()
    }

    @Test
    fun `Bearer auth, rate limiter, thermal 503 guard, and pull and delete bridge behave properly`() = testApplication {
        val lifecycle = createLifecycle()
        var guardReject = false
        var deletedModel: String? = null
        val fakeBridge = object : ModelCatalogBridge {
            override fun pullModel(modelName: String): Flow<OllamaPullProgress> = flow {
                emit(OllamaPullProgress(status = "downloading", total = 100L, completed = 50L))
                emit(OllamaPullProgress(status = "success"))
            }

            override suspend fun deleteModel(modelName: String): Boolean {
                deletedModel = modelName
                return true
            }
        }
        application {
            configurePocketLlmApi(
                lifecycle = lifecycle,
                configProvider = {
                    ServerConfig(
                        requireAuth = true,
                        apiKeys = setOf("sk-pocket-secret-123"),
                        rateLimitRpm = 60,
                    )
                },
                guard = DeviceGuardProvider {
                    if (guardReject) {
                        DeviceGuardDecision.Rejected("기기 과열 보호 작동 중", retryAfterSeconds = 20, statusCode = 503)
                    } else {
                        DeviceGuardDecision.Allowed
                    }
                },
                catalogBridge = fakeBridge,
            )
        }

        // Health stays open, /api/tags requires auth
        assertEquals(HttpStatusCode.OK, client.get("/health").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/tags").status)
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.get("/v1/models") { header(HttpHeaders.Authorization, "Bearer wrong-key") }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.get("/api/tags") { header(HttpHeaders.Authorization, "Bearer sk-pocket-secret-123") }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.get("/v1/models") { header("X-API-Key", "sk-pocket-secret-123") }.status,
        )

        // Device thermal guard returns 503 + Retry-After
        guardReject = true
        val guarded = client.post("/api/chat") {
            header(HttpHeaders.Authorization, "Bearer sk-pocket-secret-123")
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"hi"}],"stream":false}""")
        }
        assertEquals(HttpStatusCode.ServiceUnavailable, guarded.status)
        assertEquals("20", guarded.headers[HttpHeaders.RetryAfter])
        guardReject = false

        // Pull NDJSON and Delete
        val pullResp = client.post("/api/pull") {
            header(HttpHeaders.Authorization, "Bearer sk-pocket-secret-123")
            setBody("""{"model":"qwen3:0.6b","stream":true}""")
        }
        assertEquals(HttpStatusCode.OK, pullResp.status)
        assertTrue(pullResp.bodyAsText().contains("\"success\""))

        val delResp = client.delete("/api/delete") {
            header(HttpHeaders.Authorization, "Bearer sk-pocket-secret-123")
            setBody("""{"model":"qwen3:0.6b"}""")
        }
        assertEquals(HttpStatusCode.OK, delResp.status)
        assertEquals("qwen3:0.6b", deletedModel)

        lifecycle.shutdown()
    }

    @Test
    fun `Real embedded Ktor CIO server binds ephemeral port and serves live Ollama and OpenAI requests`() = runBlocking {
        val lifecycle = createLifecycle()
        val server = LlmApiServer(
            lifecycle = lifecycle,
            initialConfig = ServerConfig(host = "127.0.0.1", port = 0, requireAuth = false),
        )
        val http = HttpClient(CIO)
        try {
            server.start()
            val port = server.resolvedPort()
            assertTrue(port > 0, "expected real bound ephemeral port, got $port")
            assertTrue(server.state.value is ServerState.Running)

            val health = http.get("http://127.0.0.1:$port/health")
            assertEquals(HttpStatusCode.OK, health.status)
            val healthJson = ProtocolJson.json.parseToJsonElement(health.bodyAsText()).jsonObject
            assertEquals("ok", healthJson["status"]?.jsonPrimitive?.content)

            val ollamaChat = http.post("http://127.0.0.1:$port/api/chat") {
                setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"실제 소켓 테스트"}],"stream":false}""")
            }
            assertEquals(HttpStatusCode.OK, ollamaChat.status)
            val parsedOllama = ProtocolJson.json.decodeFromString(OllamaChatResponse.serializer(), ollamaChat.bodyAsText())
            assertTrue(parsedOllama.done)
            assertFalse(parsedOllama.message.content.isBlank())

            val openAiSse = http.post("http://127.0.0.1:$port/v1/chat/completions") {
                header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"Live SSE"}],"stream":true}""")
            }
            assertEquals(HttpStatusCode.OK, openAiSse.status)
            assertTrue(openAiSse.bodyAsText().contains("data: [DONE]"))
        } finally {
            http.close()
            server.stop()
            lifecycle.shutdown()
        }
        assertEquals(ServerState.Stopped, server.state.value)
    }

    @Test
    fun `System One v1 and api endpoints and Thinking effort params work end to end`() = testApplication {
        val lifecycle = createLifecycle()
        val logStore = RequestLogStore()
        application {
            configurePocketLlmApi(
                lifecycle = lifecycle,
                configProvider = { ServerConfig(requireAuth = false) },
                logStore = logStore,
            )
        }

        // Ollama /api/chat with string thinking effort ("low")
        val ollamaLow = client.post("/api/chat") {
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"Plan"}],"stream":false,"think":"low"}""")
        }
        assertEquals(HttpStatusCode.OK, ollamaLow.status)
        val parsedOllama = ProtocolJson.json.decodeFromString(OllamaChatResponse.serializer(), ollamaLow.bodyAsText())
        assertFalse(parsedOllama.message.thinking.isNullOrBlank())

        // OpenAI /v1/chat/completions with reasoning_effort: "medium" and "none"
        val openAiMed = client.post("/v1/chat/completions") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"Reason"}],"reasoning_effort":"medium"}""")
        }
        assertEquals(HttpStatusCode.OK, openAiMed.status)
        val parsedMed = ProtocolJson.json.decodeFromString(ChatCompletionResponse.serializer(), openAiMed.bodyAsText())
        assertFalse(parsedMed.choices[0].message.reasoningContent.isNullOrBlank())

        val openAiNone = client.post("/v1/chat/completions") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","messages":[{"role":"user","content":"Fast"}],"reasoning_effort":"none"}""")
        }
        assertEquals(HttpStatusCode.OK, openAiNone.status)
        val parsedNone = ProtocolJson.json.decodeFromString(ChatCompletionResponse.serializer(), openAiNone.bodyAsText())
        assertTrue(parsedNone.choices[0].message.reasoningContent.isNullOrEmpty())

        // POST /v1/systemone (choice + score + noul)
        val sysOneBody = """
            {
              "model": "$DIAGNOSTIC_MODEL_ID",
              "state": "Checkout returned 500 software errors since 9am.",
              "questions": {
                "label": {
                  "type": "choice",
                  "instructions": "Pick team",
                  "criteria": {"billing": "Payments", "bug": "Software errors", "account": "Login"}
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
        val sysOneResp = client.post("/v1/systemone") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(sysOneBody)
        }
        assertEquals(HttpStatusCode.OK, sysOneResp.status)
        val parsedSysOne = ProtocolJson.json.decodeFromString(SystemOneResponse.serializer(), sysOneResp.bodyAsText())
        assertEquals("bug", parsedSysOne.answers["label"]?.choice)
        assertNotNull(parsedSysOne.answers["severity"]?.score)
        assertNotNull(parsedSysOne.answers["urgent"]?.noul)
        assertTrue(parsedSysOne.usage.inputTokens > 0)

        // Alias POST /api/systemone also works
        val sysOneAlias = client.post("/api/systemone") {
            setBody(sysOneBody)
        }
        assertEquals(HttpStatusCode.OK, sysOneAlias.status)
        assertTrue(
            logStore.metrics.value.lastTokensPerSecond > 0.0,
            "System One requests should report a nonzero tok/s throughput",
        )

        lifecycle.shutdown()
    }

    @Test
    fun `System One decision models are rejected by chat and text generation endpoints`() = testApplication {
        val lifecycle = createLifecycle()
        val logStore = RequestLogStore()
        val decisionModel = ModelDescriptor(
            id = "d1:3b",
            displayName = "LiquidAI d1-3B",
            filePath = "/tmp/decision.gguf",
            sizeBytes = 0L,
            digest = "sha256:decision",
            modifiedAtIso = "2026-12-19T00:00:00Z",
            isDecisionModel = true,
        )
        lifecycle.registerModels(listOf(decisionModel))
        application {
            configurePocketLlmApi(
                lifecycle = lifecycle,
                configProvider = { ServerConfig(requireAuth = false) },
                logStore = logStore,
            )
        }

        val ollamaChat = client.post("/api/chat") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"model":"d1:3b","messages":[{"role":"user","content":"Hi"}],"stream":false}""")
        }
        assertEquals(HttpStatusCode.BadRequest, ollamaChat.status)
        assertTrue(ollamaChat.bodyAsText().contains("systemone"))

        val ollamaGenerate = client.post("/api/generate") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"model":"d1:3b","prompt":"Hi","stream":false}""")
        }
        assertEquals(HttpStatusCode.BadRequest, ollamaGenerate.status)

        val openAi = client.post("/v1/chat/completions") {
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"model":"d1:3b","messages":[{"role":"user","content":"Hi"}]}""")
        }
        assertEquals(HttpStatusCode.BadRequest, openAi.status)
        val openAiBody = openAi.bodyAsText()
        assertTrue(openAiBody.contains("decision_model_chat_unsupported"))
        assertTrue(openAiBody.contains("systemone"))

        lifecycle.shutdown()
    }

    @Test
    fun `HTTP refuses wildcard binding before any socket is opened`() {
        val lifecycle = createLifecycle()
        val server = LlmApiServer(lifecycle)
        assertEquals("127.0.0.1", server.currentConfig.host)
        assertTrue(server.currentConfig.requireAuth)
        assertTrue(server.currentConfig.corsAllowedOrigins.isEmpty())
        try {
            for (host in listOf("0.0.0.0", "::", "", "*")) {
                assertFailsWith<IllegalArgumentException> { server.start(ServerConfig(host = host, port = 0)) }
            }
        } finally {
            server.stop()
            lifecycle.shutdown()
        }
    }

    @Test
    fun `public health is constant and valid key unlocks readiness`() = testApplication {
        val lifecycle = createLifecycle()
        application {
            configurePocketLlmApi(lifecycle, { ServerConfig(apiKeys = setOf("test-key")) })
        }
        for (path in listOf("/health", "/v1/health")) {
            assertEquals("""{"status":"ok"}""", client.get(path).bodyAsText())
            assertEquals("""{"status":"ok"}""", client.get(path) { header("X-API-Key", "wrong") }.bodyAsText())
            assertTrue(client.get(path) { header("X-API-Key", "test-key") }.bodyAsText().contains("installed_models"))
        }
        lifecycle.shutdown()
    }

    @Test
    fun `CORS is absent by default and wildcard is opt in`() {
        for (enabled in listOf(false, true)) testApplication {
            val lifecycle = createLifecycle()
            val origins = if (enabled) listOf("*") else emptyList()
            application {
                configurePocketLlmApi(lifecycle, { ServerConfig(corsAllowedOrigins = origins) })
            }
            val origin = "https://client.example"
            val preflight = client.options("/api/chat") {
                header(HttpHeaders.Origin, origin)
                header(HttpHeaders.AccessControlRequestMethod, "POST")
                header(HttpHeaders.AccessControlRequestHeaders, "authorization,content-type")
            }
            val response = client.get("/health") { header(HttpHeaders.Origin, origin) }
            for (result in listOf(preflight, response)) {
                assertEquals(if (enabled) "*" else null, result.headers[HttpHeaders.AccessControlAllowOrigin])
            }
            lifecycle.shutdown()
        }
    }

    @Test
    fun `rate limits use peer address or verified key and bucket storage is bounded`() {
        val limiter = ClientRateLimiter { 1 }
        repeat(1024) { assertTrue(limiter.check("client-$it", 0).allowed) }
        assertFalse(limiter.check("overflow", 0).allowed)
        assertTrue(limiter.check("new", 700_000).allowed)
        for (auth in listOf(false, true)) testApplication {
            val lifecycle = createLifecycle()
            val keys = setOf("shared-prefix-first", "shared-prefix-second")
            application {
                configurePocketLlmApi(lifecycle, { ServerConfig(requireAuth = auth, apiKeys = keys, rateLimitRpm = 1) })
            }
            val first = client.get("/api/tags") { header("X-API-Key", keys.first()) }
            assertEquals(HttpStatusCode.OK, first.status)
            val second = client.get("/api/tags") { header(HttpHeaders.Authorization, "Bearer ${keys.last()}") }
            assertEquals(if (auth) HttpStatusCode.OK else HttpStatusCode.TooManyRequests, second.status)
            lifecycle.shutdown()
        }
    }

    @Test
    fun `body budgets apply before JSON parsing with and without Content-Length`() = testApplication {
        val lifecycle = createLifecycle()
        application { configurePocketLlmApi(lifecycle, { ServerConfig(requireAuth = false) }) }
        for ((path, limit) in listOf("/api/show" to 8192, "/v1/embeddings" to 65536, "/api/chat" to 262144)) {
            val bytes = ByteArray(limit + 1) { ' '.code.toByte() }
            assertEquals(HttpStatusCode.PayloadTooLarge, client.post(path) { setBody(bytes) }.status)
            val unknownSize = object : OutgoingContent.ReadChannelContent() {
                override fun readFrom() = ByteReadChannel(bytes)
            }
            assertEquals(HttpStatusCode.PayloadTooLarge, client.post(path) { setBody(unknownSize) }.status)
        }
        lifecycle.shutdown()
    }

    @Test
    fun `embedding inputs and remote load settings are checked before model changes`() = testApplication {
        val lifecycle = createLifecycle()
        application { configurePocketLlmApi(lifecycle, { ServerConfig(requireAuth = false) }) }
        for (path in listOf("/api/embed", "/v1/embeddings")) {
            for (input in listOf(List(33) { "" }, listOf("가".repeat(3000)), List(5) { "a".repeat(7000) })) {
                val items = input.joinToString(",") { "\"$it\"" }
                val response = client.post(path) {
                    setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","input":[$items]}""")
                }
                assertEquals(HttpStatusCode.BadRequest, response.status)
                assertEquals(null, lifecycle.loadedModel.value)
            }
        }
        lifecycle.ensureLoaded(DIAGNOSTIC_MODEL_ID, keepAliveMs = Long.MAX_VALUE)
        val previous = lifecycle.loadedModel.value
        for (path in listOf("/api/chat", "/api/generate")) {
            for (parameter in listOf("num_ctx", "num_batch")) {
                val response = client.post(path) {
                    setBody("""{"model":"$DIAGNOSTIC_MODEL_ID","messages":[],"prompt":"","options":{"$parameter":131072},"keep_alive":0}""")
                }
                assertEquals(HttpStatusCode.BadRequest, response.status)
                assertEquals(previous, lifecycle.loadedModel.value)
            }
        }
        lifecycle.shutdown()
    }
}
