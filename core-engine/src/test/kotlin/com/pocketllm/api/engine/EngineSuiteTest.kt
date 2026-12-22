package com.pocketllm.api.engine

import com.pocketllm.api.protocol.ProtocolJson
import com.pocketllm.api.protocol.prompt.PromptMessage
import com.pocketllm.api.protocol.systemone.SystemOneQuestion
import com.pocketllm.api.protocol.systemone.SystemOneRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineSuiteTest {

    private class FakeLlamaBridge(
        private val tokenPieces: List<ByteArray> = listOf("안녕".toByteArray(), "하세요!".toByteArray()),
        private val delayPerPieceMs: Long = 0L,
        private val kvReused: Int = 12,
    ) : LlamaBridge {
        val cancelCalls = AtomicInteger(0)
        val unloadCalls = AtomicInteger(0)
        val clearKvCalls = AtomicInteger(0)
        var lastDecodeThreads = -1
        var lastPrefillThreads = -1
        var lastBigCoreMask = -1L
        var lastPromptRendered: String = ""
        var lastGenParams: NativeGenParams? = null
        var metadataOverride: NativeModelMetadata? = null
        var logitScoresOverride: FloatArray? = null
        var markerScoresOverride: FloatArray? = null
        var failGpuLoads: Boolean = false
        val loadAttempts = mutableListOf<Int>()
        val releases = AtomicInteger()
        val recreations = AtomicInteger()
        var failRecreation = false
        var onGenerate: () -> Unit = {}
        var onRecreate: () -> Unit = {}
        private var ready = false
        private var kvTokens = 0
        private val cancelled = AtomicBoolean(false)

        override fun isNativeLibraryLoaded(): Boolean = true
        override fun initBackend(nativeLibDir: String?): Boolean = true
        override fun loadModel(path: String, config: ModelLoadConfig): Long {
            loadAttempts.add(config.gpuLayers)
            if (failGpuLoads && config.gpuLayers != 0) return 0L
            ready = true
            return 42L
        }
        override fun unloadModel(handle: Long) {
            unloadCalls.incrementAndGet()
            ready = false
            kvTokens = 0
        }

        override fun releaseInferenceContext(handle: Long): Boolean {
            check(ready)
            releases.incrementAndGet()
            ready = false
            kvTokens = 0
            return true
        }

        override fun isContextReady(handle: Long) = ready

        override fun ensureInferenceContext(handle: Long): Boolean {
            check(!ready)
            onRecreate()
            recreations.incrementAndGet()
            ready = !failRecreation
            return ready
        }

        override fun getModelMetadata(handle: Long): NativeModelMetadata = metadataOverride ?: NativeModelMetadata(
            vocabSize = 151936,
            trainContextLength = 32768,
            embeddingDim = 1536,
            layerCount = 28,
            parameterCount = 1_700_000_000L,
            modelSizeBytes = 1_100_000_000L,
            chatTemplate = null,
            architecture = "qwen3",
            description = "Qwen3 1.7B Q4_K_M",
        )

        override fun updateThreads(handle: Long, decodeThreads: Int, prefillThreads: Int, bigCoreMask: Long) {
            lastDecodeThreads = decodeThreads
            lastPrefillThreads = prefillThreads
            lastBigCoreMask = bigCoreMask
        }

        override fun clearKvCache(handle: Long) {
            clearKvCalls.incrementAndGet()
            kvTokens = 0
        }

        override fun getKvCacheTokenCount(handle: Long): Int = kvTokens

        override fun applyChatTemplate(
            handle: Long,
            roles: Array<String>,
            contents: Array<String>,
            addAssistant: Boolean,
        ): String? = null

        override fun generateStream(
            handle: Long,
            promptUtf8: ByteArray,
            params: NativeGenParams,
            callback: NativeTokenCallback,
        ): NativeGenStats {
            check(ready)
            onGenerate()
            lastPromptRendered = promptUtf8.toString(Charsets.UTF_8)
            lastGenParams = params
            cancelled.set(false)
            var emitted = 0
            for (piece in tokenPieces) {
                if (cancelled.get()) break
                if (delayPerPieceMs > 0L) Thread.sleep(delayPerPieceMs)
                if (cancelled.get()) break
                emitted++
                if (!callback.onToken(piece)) {
                    break
                }
            }
            val cold = kvTokens == 0
            kvTokens = 20 + emitted
            return NativeGenStats(
                promptTokens = 20,
                completionTokens = emitted,
                kvReusedTokens = if (recreations.get() > 0 && cold) 0 else kvReused,
                promptEvalDurationNs = 25_000_000L,
                evalDurationNs = 50_000_000L,
                stoppedByEog = !cancelled.get(),
                cancelled = cancelled.get(),
            )
        }

        override fun cancel(handle: Long) {
            cancelled.set(true)
            cancelCalls.incrementAndGet()
        }

        override fun embed(handle: Long, textUtf8: ByteArray): FloatArray {
            check(ready)
            return floatArrayOf(0.6f, 0.8f)
        }

        override fun scoreNextTokenLogits(
            handle: Long,
            promptUtf8: ByteArray,
            labelCandidates: Array<String>,
        ): FloatArray = logitScoresOverride ?: FloatArray(labelCandidates.size + 1) { idx ->
            if (idx == 0) 42f else idx.toFloat()
        }

        override fun scoreMarkerEmbeddings(
            handle: Long,
            promptUtf8: ByteArray,
            columnIndex: Int,
            maxHeadTokens: Int,
        ): FloatArray = markerScoresOverride ?: floatArrayOf(30f, 0.2f, 2.5f)

        override fun getBackendInfo(): String = "CPU (ARMv9.2+I8MM+DOTPROD)"
    }

    private fun testGgufDescriptor(id: String = "qwen3:1.7b") = ModelDescriptor(
        id = id,
        displayName = "Qwen3 1.7B",
        filePath = "/tmp/qwen3-1.7b.gguf",
        sizeBytes = 1_100_000_000L,
        digest = "sha256:test",
        modifiedAtIso = "2026-12-18T00:00:00Z",
        family = "Qwen3",
        parameterSize = "1.7B",
        quantization = "Q4_K_M",
        contextLength = 32768,
        supportsThinking = true,
    )

    @Test
    fun `LlamaCppEngine reassembles split multi-byte UTF-8 Korean and emoji pieces cleanly`() = runTest {
        val full = "안녕하세요 🚀".toByteArray(Charsets.UTF_8)
        // Split right inside multi-byte Hangul and 4-byte emoji sequences.
        val pieces = listOf(
            full.copyOfRange(0, 2),
            full.copyOfRange(2, 5),
            full.copyOfRange(5, full.size - 2),
            full.copyOfRange(full.size - 2, full.size),
        )
        val bridge = FakeLlamaBridge(tokenPieces = pieces, kvReused = 15)
        val engine = LlamaCppEngine(bridge)
        engine.loadModel(testGgufDescriptor(), ModelLoadConfig())

        val events = engine.generate(
            GenerationRequest(
                modelId = "qwen3:1.7b",
                messages = listOf(PromptMessage("user", "인사해줘")),
            ),
        ).toList()

        val text = events.filterIsInstance<GenerationEvent.Token>().joinToString("") { it.chunk.text }
        val done = events.filterIsInstance<GenerationEvent.Done>().single()
        assertEquals("안녕하세요 🚀", text)
        assertEquals(15, done.metrics.kvCacheReusedTokens)
        assertEquals(20, done.metrics.promptEvalCount)
        assertEquals("stop", done.finishReason)
    }

    @Test
    fun `LlamaCppEngine separates thinking tags and halts native stream immediately on stop sequence`() = runTest {
        val pieces = listOf(
            "<thi", "nk>먼저 생각", "하기</th", "ink>\n정답은 42", " STOP", " 이후 텍스트",
        ).map { it.toByteArray(Charsets.UTF_8) }
        val bridge = FakeLlamaBridge(tokenPieces = pieces)
        val engine = LlamaCppEngine(bridge)
        engine.loadModel(testGgufDescriptor(), ModelLoadConfig())

        val events = engine.generate(
            GenerationRequest(
                modelId = "qwen3:1.7b",
                messages = listOf(PromptMessage("user", "질문")),
                stopSequences = listOf("STOP"),
                enableThinking = true,
            ),
        ).toList()

        val content = events.filterIsInstance<GenerationEvent.Token>().joinToString("") { it.chunk.text }
        val thinking = events.filterIsInstance<GenerationEvent.Token>().joinToString("") { it.chunk.thinking }
        assertEquals("먼저 생각하기", thinking)
        assertEquals("정답은 42 ", content)
        assertFalse(content.contains("STOP"))
        assertFalse(content.contains("이후"))
    }

    @Test
    fun `LlamaCppEngine propagates cancellation to native bridge`() = runTest {
        val pieces = List(50) { "토큰$it ".toByteArray(Charsets.UTF_8) }
        val bridge = FakeLlamaBridge(tokenPieces = pieces, delayPerPieceMs = 20L)
        val engine = LlamaCppEngine(bridge)
        engine.loadModel(testGgufDescriptor(), ModelLoadConfig())

        val received = AtomicInteger(0)
        val job = launch {
            engine.generate(
                GenerationRequest(modelId = "qwen3:1.7b", prompt = "길게 써줘", rawPrompt = true),
            ).collect {
                if (received.incrementAndGet() >= 2) {
                    throw CancellationException("client closed socket")
                }
            }
        }
        job.join()
        assertTrue(bridge.cancelCalls.get() >= 1, "expected bridge.cancel to be invoked on disconnect")
    }

    @Test
    fun `LlamaCppEngine forwards threads, kv clear, embed, and unload`() = runTest {
        val bridge = FakeLlamaBridge()
        val engine = LlamaCppEngine(bridge)
        engine.loadModel(testGgufDescriptor(), ModelLoadConfig())

        engine.updateThreads(decodeThreads = 3, prefillThreads = 5, bigCoreMask = 0xF0L)
        assertEquals(3, bridge.lastDecodeThreads)
        assertEquals(5, bridge.lastPrefillThreads)
        assertEquals(0xF0L, bridge.lastBigCoreMask)

        val emb = engine.embed(listOf("hello world"))
        assertEquals(1, emb.embeddings.size)
        assertEquals(listOf(0.6f, 0.8f), emb.embeddings[0])

        engine.clearKvCache()
        assertEquals(1, bridge.clearKvCalls.get())

        engine.unloadModel()
        assertEquals(1, bridge.unloadCalls.get())
        assertFalse(engine.isLoaded())
    }

    @Test
    fun `DiagnosticLocalEngine supports JSON mode, thinking, maxTokens, and normalized embeddings`() = runTest {
        val engine = DiagnosticLocalEngine(tokenDelayMs = 0L)
        engine.loadModel(createDiagnosticDescriptor(), ModelLoadConfig())

        // JSON mode returns valid parseable JSON object
        val jsonEvents = engine.generate(
            GenerationRequest(
                modelId = DIAGNOSTIC_MODEL_ID,
                messages = listOf(PromptMessage("user", "서울 추천")),
                jsonMode = true,
                maxTokens = 256,
            ),
        ).toList()
        val jsonText = jsonEvents.filterIsInstance<GenerationEvent.Token>().joinToString("") { it.chunk.text }
        val parsed = ProtocolJson.json.parseToJsonElement(jsonText).jsonObject
        assertNotNull(parsed)

        // Thinking mode emits thinking delta separate from content
        val thinkEvents = engine.generate(
            GenerationRequest(
                modelId = DIAGNOSTIC_MODEL_ID,
                messages = listOf(PromptMessage("user", "설명해줘")),
                enableThinking = true,
                maxTokens = 256,
            ),
        ).toList()
        val thinking = thinkEvents.filterIsInstance<GenerationEvent.Token>().joinToString("") { it.chunk.thinking }
        val content = thinkEvents.filterIsInstance<GenerationEvent.Token>().joinToString("") { it.chunk.text }
        assertTrue(thinking.isNotBlank())
        assertTrue(content.isNotBlank())
        assertFalse(content.contains("<think>"))

        // maxTokens truncates with length finish reason
        val shortEvents = engine.generate(
            GenerationRequest(modelId = DIAGNOSTIC_MODEL_ID, prompt = "test", maxTokens = 3),
        ).toList()
        val done = shortEvents.filterIsInstance<GenerationEvent.Done>().single()
        assertEquals("length", done.finishReason)
        assertTrue(done.metrics.evalCount <= 3)

        // Deterministic unit-norm embeddings
        val emb1 = engine.embed(listOf("스마트폰 LLM"))
        val emb2 = engine.embed(listOf("스마트폰 LLM"))
        assertEquals(emb1.embeddings[0], emb2.embeddings[0])
        assertEquals(DiagnosticLocalEngine.EMBEDDING_DIM, emb1.embeddings[0].size)
        val norm = sqrt(emb1.embeddings[0].sumOf { (it * it).toDouble() })
        assertTrue(abs(norm - 1.0) < 1e-4, "expected L2 unit norm, got $norm")
    }

    @Test
    fun `InferenceScheduler serializes slots, rejects overflow, and cleans up on cancel`() = runTest {
        val scheduler = InferenceScheduler(maxQueueSize = 1, queueTimeoutMs = 5_000L)
        val inFlight = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)

        // Verify strict single-slot exclusion
        val jobs = (1..2).map {
            async {
                scheduler.withInferenceSlot {
                    val cur = inFlight.incrementAndGet()
                    maxConcurrent.accumulateAndGet(cur, ::maxOf)
                    delay(30)
                    inFlight.decrementAndGet()
                }
            }
        }
        jobs.awaitAll()
        assertEquals(1, maxConcurrent.get())
        assertEquals(0, scheduler.snapshot.value.activeCount)
        assertEquals(0, scheduler.snapshot.value.queuedCount)
        assertEquals(2L, scheduler.snapshot.value.totalCompleted)

        // Verify bounded queue overflow -> QueueFullException
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val holder = launch {
            scheduler.withInferenceSlot {
                started.complete(Unit)
                gate.await()
            }
        }
        started.await()

        val queued = launch {
            scheduler.withInferenceSlot {
                delay(10)
            }
        }
        delay(20)

        assertFailsWith<QueueFullException> {
            scheduler.withInferenceSlot { }
        }
        assertTrue(scheduler.snapshot.value.totalRejected >= 1L)

        gate.complete(Unit)
        holder.join()
        queued.join()
        assertEquals(0, scheduler.snapshot.value.activeCount)
        assertEquals(0, scheduler.snapshot.value.queuedCount)
    }

    @Test
    fun `ModelLifecycleManager caches model, runs preLoadHook, and honors keep_alive=0 unload`() = runTest {
        val preLoadCount = AtomicInteger(0)
        val bridge = FakeLlamaBridge()
        val manager = ModelLifecycleManager(
            llamaBridge = bridge,
            preLoadHook = { preLoadCount.incrementAndGet() },
            diagnosticTokenDelayMs = 0L,
        )
        manager.registerModels(listOf(testGgufDescriptor()))

        // Exact + case-insensitive lookup
        assertNotNull(manager.findModel("qwen3:1.7b"))
        assertNotNull(manager.findModel("QWEN3:1.7B"))
        assertNotNull(manager.findModel(DIAGNOSTIC_MODEL_ID))

        // First load invokes preLoadHook; second load reuses loaded model (loadDurationNs == 0)
        manager.ensureLoaded("qwen3:1.7b")
        assertEquals(1, preLoadCount.get())
        manager.ensureLoaded("qwen3:1.7b")
        assertEquals(1, preLoadCount.get())
        assertEquals(0L, manager.lastLoadDurationNs.value)

        // keep_alive = 0 unloads immediately after generation finishes
        val events = manager.generate(
            request = GenerationRequest(modelId = DIAGNOSTIC_MODEL_ID, prompt = "ping"),
            keepAliveMs = 0L,
        ).toList()
        assertTrue(events.any { it is GenerationEvent.Done })
        assertNull(manager.loadedModel.value)

        manager.shutdown()
    }

    @Test
    fun `findModel rejects an uninstalled variant instead of selecting a similar model`() {
        val manager = ModelLifecycleManager(llamaBridge = null, diagnosticTokenDelayMs = 0L)
        manager.registerModels(
            listOf(
                testGgufDescriptor("qwen3.5:2b"),
                testGgufDescriptor("qwen3.5:4b"),
                testGgufDescriptor("gemma4:e2b"),
            ),
        )

        assertNotNull(manager.findModel("qwen3.5:4b"))
        assertNull(manager.findModel("qwen3.5:0.8b"))
        assertNull(manager.findModel("qwen3.5"))
        assertNull(manager.findModel("gemma4"))
        manager.shutdown()
    }

    @Test
    fun `RamBudgetAdvisor computes KV savings and recommends profile configs`() {
        val f16 = RamBudgetAdvisor.estimateBytes(1_000_000_000L, 4096, KvCacheType.F16, availableRamBytes = 8_000_000_000L)
        val q8 = RamBudgetAdvisor.estimateBytes(1_000_000_000L, 4096, KvCacheType.Q8_0, availableRamBytes = 8_000_000_000L)
        val q4 = RamBudgetAdvisor.estimateBytes(1_000_000_000L, 4096, KvCacheType.Q4_0, availableRamBytes = 8_000_000_000L)

        assertTrue(q4.kvCacheBytes < q8.kvCacheBytes)
        assertTrue(q8.kvCacheBytes < f16.kvCacheBytes)
        assertTrue(q8.fitsComfortably)

        val tight = RamBudgetAdvisor.estimateBytes(3_000_000_000L, 8192, KvCacheType.F16, availableRamBytes = 2_000_000_000L)
        assertFalse(tight.fitsComfortably)
        assertNotNull(tight.warning)

        val lowRamCfg = RamBudgetAdvisor.recommendConfig(OptimizationProfile.ULTRA_LOW_RAM, 4, 6, 0xF0L, 2048)
        assertEquals(KvCacheType.Q4_0, lowRamCfg.kvCacheType)
        assertEquals(2048, lowRamCfg.contextLength)
    }

    @Test
    fun `LlamaCppEngine suppresses thinking when disabled and forwards thinking budget when enabled`() = runTest {
        val bridge = FakeLlamaBridge(tokenPieces = listOf("Direct answer".toByteArray()))
        val engine = LlamaCppEngine(bridge)
        engine.loadModel(testGgufDescriptor(), ModelLoadConfig())

        engine.generate(
            GenerationRequest(
                modelId = "qwen3:1.7b",
                messages = listOf(PromptMessage("user", "2+2?")),
                enableThinking = false,
                suppressThinking = true,
            ),
        ).toList()
        assertTrue(bridge.lastPromptRendered.endsWith("<think>\n\n</think>\n\n"))
        assertEquals(0, bridge.lastGenParams?.thinkingBudgetTokens)
        assertFalse(bridge.lastGenParams?.startsInsideThinking ?: true)

        engine.generate(
            GenerationRequest(
                modelId = "qwen3:1.7b",
                messages = listOf(PromptMessage("user", "Solve")),
                enableThinking = true,
                thinkingBudgetTokens = 256,
            ),
        ).toList()
        assertTrue(bridge.lastPromptRendered.endsWith("<think>\n"))
        assertEquals(256, bridge.lastGenParams?.thinkingBudgetTokens)
        assertTrue(bridge.lastGenParams?.startsInsideThinking ?: false)
    }

    @Test
    fun `LlamaCppEngine evaluates System One decisions via logits and laya marker embeddings`() = runTest {
        val bridge = FakeLlamaBridge().apply {
            metadataOverride = NativeModelMetadata(
                architecture = "lfm2",
                decisionType = "lfm2-d1",
            )
            logitScoresOverride = floatArrayOf(64f, 0.5f, 4.2f, 0.1f)
        }
        val engine = LlamaCppEngine(bridge)
        engine.loadModel(
            testGgufDescriptor("d1:3b").copy(isDecisionModel = true, supportsThinking = false),
            ModelLoadConfig(),
        )
        val req = SystemOneRequest(
            model = "d1:3b",
            state = kotlinx.serialization.json.JsonPrimitive("Checkout 500 error"),
            questions = mapOf(
                "label" to SystemOneQuestion(
                    type = "choice",
                    instructions = kotlinx.serialization.json.JsonPrimitive("Classify ticket"),
                    criteria = kotlinx.serialization.json.JsonObject(
                        mapOf(
                            "billing" to kotlinx.serialization.json.JsonPrimitive("Payments"),
                            "bug" to kotlinx.serialization.json.JsonPrimitive("Errors"),
                            "account" to kotlinx.serialization.json.JsonPrimitive("Auth"),
                        ),
                    ),
                ),
            ),
        )
        assertTrue(engine.releaseInferenceContext())
        val res = engine.evaluateDecision(req)
        assertEquals(1, bridge.recreations.get())
        assertEquals("bug", res.answers["label"]?.choice)
        assertEquals(64, res.inputTokens)
        assertTrue((res.answers["label"]?.probabilities?.get("bug") ?: 0.0) > 0.9)

        // Laya / Julia-1 encoder marker path
        bridge.metadataOverride = NativeModelMetadata(
            architecture = "modern-bert",
            decisionType = "laya",
            decisionMaxHeadTokens = 256,
            decisionTemperatures = mapOf("choice.2" to 1.5f),
            decisionBosToken = "<bos>",
            decisionSepToken = "<eos>",
            decisionMaskToken = "<mask>",
        )
        bridge.markerScoresOverride = floatArrayOf(48f, -1.0f, 3.0f)
        engine.loadModel(
            testGgufDescriptor("julia-1").copy(isDecisionModel = true, supportsThinking = false),
            ModelLoadConfig(),
        )
        val layaReq = SystemOneRequest(
            model = "julia-1",
            state = kotlinx.serialization.json.JsonPrimitive("Production down"),
            questions = mapOf(
                "urgent" to SystemOneQuestion(
                    type = "noul",
                    instructions = kotlinx.serialization.json.JsonPrimitive("Is this urgent?"),
                ),
            ),
        )
        assertTrue(engine.releaseInferenceContext())
        val layaRes = engine.evaluateDecision(layaReq)
        assertEquals(2, bridge.recreations.get())
        assertTrue((layaRes.answers["urgent"]?.noul ?: 1.0) < 0.2)
    }

    @Test
    fun `LlamaCppEngine degrades GPU offload to partial layers and then CPU`() = runTest {
        val bridge = FakeLlamaBridge().apply { failGpuLoads = true }
        val engine = LlamaCppEngine(bridge)
        val info = engine.loadModel(
            testGgufDescriptor("qwen3.5:0.8b"),
            ModelLoadConfig(gpuLayers = 999),
        )

        assertEquals(0, info.config.gpuLayers)
        assertEquals(
            listOf(999, 64, 32, 16, 8, 0),
            bridge.loadAttempts,
        )
    }

    @Test
    fun `idle release preserves weights and tuning, retries failed recreation and reuses only warm KV`() = runTest {
        val bridge = FakeLlamaBridge()
        val manager = ModelLifecycleManager(bridge)
        val model = testGgufDescriptor()
        manager.registerModels(listOf(model))
        val request = GenerationRequest(model.id, prompt = "repeat", rawPrompt = true)
        suspend fun reused() = manager.generate(request, Long.MAX_VALUE).toList()
            .filterIsInstance<GenerationEvent.Done>().single().metrics.kvCacheReusedTokens

        reused()
        assertEquals(12, reused())
        val warmEstimate = manager.loadedModel.value!!.estimatedRamBytes
        assertTrue(manager.loadedModel.value!!.kvCacheTokens > 0)
        manager.releaseInferenceContext()
        manager.releaseInferenceContext()
        manager.clearKvCache()
        manager.applyThermalThreadBudget(2, 3, 0xFL)
        manager.ensureLoaded(model.id, keepAliveMs = Long.MAX_VALUE)
        assertEquals(0, manager.loadedModel.value!!.kvCacheTokens)
        assertEquals(1, bridge.releases.get())
        assertTrue(manager.loadedModel.value!!.estimatedRamBytes < warmEstimate)
        assertEquals(0, bridge.clearKvCalls.get())
        assertEquals(0, bridge.recreations.get())
        assertEquals(2, bridge.lastDecodeThreads)
        bridge.failRecreation = true
        assertFailsWith<ModelLoadException> { reused() }
        assertEquals(InferenceState.MODEL_LOADED_CONTEXT_RELEASED, manager.inferenceState)
        bridge.failRecreation = false
        assertEquals(0, reused())
        assertEquals(warmEstimate, manager.loadedModel.value!!.estimatedRamBytes)
        assertEquals(12, reused())
        manager.releaseInferenceContext()
        manager.embed(model.id, listOf("x", "y"), keepAliveMs = 0)
        assertEquals(3, bridge.recreations.get())
        assertEquals(1, bridge.loadAttempts.size)
        assertEquals(1, bridge.unloadCalls.get())
        assertEquals(InferenceState.UNLOADED, manager.inferenceState)
        manager.shutdown()
    }

    @Test
    fun `RAM estimate uses native fallback and grouped query dimensions`() {
        val metadata = NativeModelMetadata(
            layerCount = 5, embeddingDim = 64, attentionHeads = 8, kvHeads = 4,
            effectiveContextLength = 65_536, effectiveKvCacheType = KvCacheType.F16,
        )
        val estimate = RamBudgetAdvisor.estimateLoaded(testGgufDescriptor(), ModelLoadConfig(), metadata)
        assertEquals(40L * 1024 * 1024, estimate.kvCacheBytes)
    }

    @Test
    fun `pressure requires idle time and hysteresis, cooldown protects the recreated context`() = runTest {
        val engine = LlamaCppEngine(FakeLlamaBridge())
        val info = engine.loadModel(testGgufDescriptor(), ModelLoadConfig())
        val policy = IdleMemoryPolicy(info, 0)
        val ok = MemoryReading(8_000_000_000, 3_000_000_000, thresholdBytes = 400_000_000)
        val tight = ok.copy(availableBytes = 650_000_000)
        val borderline = ok.copy(availableBytes = 850_000_000)
        fun action(now: Long, reading: MemoryReading) = policy.decide(now, reading, ready = true, pinned = false)
        assertEquals(MemoryAction.KEEP, action(10_000, tight))
        assertEquals(MemoryAction.RELEASE_CONTEXT, action(30_000, borderline))
        assertEquals(MemoryAction.KEEP, action(40_000, ok))
        assertEquals(MemoryAction.KEEP, action(50_000, borderline))
        policy.onTrim(50_000, critical = false)
        assertEquals(MemoryAction.RELEASE_CONTEXT, action(51_000, ok))
        policy.onReleased(51_000)
        policy.onIdle(60_000, ready = true, info = info)
        assertEquals(MemoryAction.KEEP, action(120_000, tight))
        assertEquals(MemoryAction.RELEASE_CONTEXT, action(150_000, tight))
        policy.onReleased(150_000)
        val critical = tight.copy(lowMemory = true)
        assertEquals(MemoryAction.KEEP, policy.decide(151_000, critical, ready = false, pinned = false))
        assertEquals(MemoryAction.KEEP, policy.decide(170_000, critical, ready = false, pinned = true))
        assertEquals(MemoryAction.UNLOAD_MODEL, policy.decide(170_000, critical, ready = false, pinned = false))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `memory monitor rechecks pressure after context release and honors keep alive expiry`() = runTest {
        val bridge = FakeLlamaBridge()
        var memory = MemoryReading()
        val manager = ModelLifecycleManager(
            bridge, scope = backgroundScope, memoryProvider = { memory },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            elapsedMs = { testScheduler.currentTime },
        )
        val model = testGgufDescriptor()
        manager.registerModels(listOf(model))
        manager.generate(GenerationRequest(model.id, prompt = "hello"), keepAliveMs = 60_000).toList()
        manager.onMemoryPressure(critical = true)
        testScheduler.runCurrent()
        assertEquals(0, manager.loadedModel.value?.kvCacheTokens)
        assertEquals(1, bridge.releases.get())
        testScheduler.advanceTimeBy(45_000)
        assertEquals(0, bridge.unloadCalls.get())
        testScheduler.advanceTimeBy(16_000)
        assertNull(manager.loadedModel.value)
        manager.ensureLoaded(model.id)
        assertEquals(1, bridge.unloadCalls.get())
        memory = MemoryReading(lowMemory = true)
        testScheduler.advanceTimeBy(16_000)
        assertEquals(InferenceState.MODEL_LOADED_CONTEXT_RELEASED, manager.inferenceState)
        testScheduler.advanceTimeBy(31_000)
        assertNull(manager.loadedModel.value)
        manager.unloadCurrent()
        assertEquals(2, bridge.unloadCalls.get())
    }

    @Test
    fun `cancel signal does not release the context until blocking native work returns`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val exit = CountDownLatch(1)
        val bridge = FakeLlamaBridge().apply {
            onGenerate = {
                entered.complete(Unit)
                check(exit.await(5, TimeUnit.SECONDS))
            }
        }
        val sampled = CompletableDeferred<Unit>()
        val manager = ModelLifecycleManager(bridge, memoryProvider = {
            sampled.complete(Unit)
            MemoryReading(lowMemory = true)
        })
        val model = testGgufDescriptor()
        manager.registerModels(listOf(model))
        val engine = manager.ensureLoaded(model.id).first as LlamaCppEngine
        val generation = launch {
            manager.generate(GenerationRequest(model.id, prompt = "test")).toList()
        }
        withTimeout(5_000) { entered.await() }
        generation.cancel()
        engine.cancelCurrent()
        manager.onMemoryPressure(critical = true)
        withTimeout(5_000) { sampled.await() }
        val unload = async(start = CoroutineStart.UNDISPATCHED) { manager.unloadCurrent() }
        try {
            assertFalse(engine.releaseInferenceContext())
            assertEquals(InferenceState.GENERATING, manager.inferenceState)
            assertTrue(bridge.cancelCalls.get() > 0)
            assertEquals(0, bridge.releases.get())
            assertEquals(0, bridge.unloadCalls.get())
        } finally {
            exit.countDown()
        }
        generation.join()
        unload.await()
        assertEquals(1, bridge.unloadCalls.get())
        manager.shutdown()
    }

    @Test
    fun `concurrent callers share one context recreation`() = runBlocking {
        val bridge = FakeLlamaBridge()
        val engine = LlamaCppEngine(bridge)
        engine.loadModel(testGgufDescriptor(), ModelLoadConfig())
        engine.releaseInferenceContext()
        val entered = CompletableDeferred<Unit>()
        val exit = CountDownLatch(1)
        bridge.onRecreate = {
            entered.complete(Unit)
            check(exit.await(5, TimeUnit.SECONDS))
        }
        val first = async { engine.embed(listOf("first")) }
        withTimeout(5_000) { entered.await() }
        val second = async(start = CoroutineStart.UNDISPATCHED) { engine.embed(listOf("second")) }
        try {
            assertEquals(InferenceState.CONTEXT_RECREATING, engine.inferenceState)
            assertFalse(engine.releaseInferenceContext())
        } finally {
            exit.countDown()
        }
        awaitAll(first, second)
        assertEquals(1, bridge.recreations.get())
        engine.unloadModel()
    }
}
