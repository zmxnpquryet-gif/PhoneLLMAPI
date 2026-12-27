package com.pocketllm.api.engine

import com.pocketllm.api.protocol.systemone.SystemOneRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

/** Canonical id of the always-installed zero-download diagnostic model. */
const val DIAGNOSTIC_MODEL_ID: String = "pocketllm-diagnostic:latest"

/**
 * Creates the canonical catalog entry for the built-in diagnostic engine.
 *
 * Kept next to [ModelLifecycleManager] (instead of referencing the diagnostic engine's companion)
 * so the catalog and the engine can never drift apart or fail to link against each other.
 */
fun createDiagnosticDescriptor(): ModelDescriptor = ModelDescriptor(
    id = DIAGNOSTIC_MODEL_ID,
    displayName = "PocketLLM Diagnostic (built-in)",
    filePath = null,
    sizeBytes = 0L,
    digest = "builtin-diagnostic",
    modifiedAtIso = "1970-01-01T00:00:00Z",
    family = "diagnostic",
    parameterSize = "0B",
    quantization = "builtin",
    contextLength = 4096,
    supportsThinking = true,
    isEmbedding = false,
    isBuiltInDiagnostic = true,
)

/**
 * Owns the installed-model catalog, the single active inference engine, and the Ollama-style
 * `keep_alive` auto-unload timer.
 *
 * Threading model:
 *  - [loadMutex] serializes every load / unload, including timers and [shutdown].
 *  - [stateLock] only guards short in-memory state mutations and the timer job; it is never held
 *    across a suspension point.
 *  - Requests and maintenance acquire the scheduler slot before [loadMutex]. The private
 *    [ensureLoadedInternal] is called with the slot held, including for explicit preloads.
 *
 * @param llamaBridge JNI bridge used for non-diagnostic models. `null` means only the built-in
 *   diagnostic model can be served.
 * @param scheduler single-slot scheduler shared with the server.
 * @param defaultConfigProvider supplies the load config when no explicit override is given.
 * @param preLoadHook awaited after the previous model is unloaded and before the new model is
 *   loaded. Intended for Shizuku-based pre-load RAM reclaim. Non-cancellation failures are
 *   ignored so an unavailable optimization never blocks inference.
 * @param scope owns keep-alive timer jobs.
 * @param diagnosticTokenDelayMs artificial delay between diagnostic tokens; `0L` in tests.
 */
class ModelLifecycleManager(
    private val llamaBridge: LlamaBridge?,
    private val scheduler: InferenceScheduler = InferenceScheduler(),
    private val defaultConfigProvider: () -> ModelLoadConfig = { ModelLoadConfig() },
    private val preLoadHook: (suspend (ModelDescriptor) -> Unit)? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val diagnosticTokenDelayMs: Long = 10L,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val memoryProvider: (() -> MemoryReading)? = null,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val loadMutex = Mutex()

    private val stateLock = Any()

    private val _installedModels = MutableStateFlow(listOf(createDiagnosticDescriptor()))

    /** All selectable models. The built-in diagnostic entry is always present. */
    val installedModels: StateFlow<List<ModelDescriptor>> = _installedModels.asStateFlow()

    private val _loadedModel = MutableStateFlow<LoadedModelInfo?>(null)

    /** Currently loaded model, or `null` when the engine is idle / loading. */
    val loadedModel: StateFlow<LoadedModelInfo?> = _loadedModel.asStateFlow()

    private val _isLoading = MutableStateFlow(false)

    /** `true` while a model is being loaded (the previous model has already been detached). */
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _lastLoadDurationNs = MutableStateFlow(0L)

    /** Duration of the latest actual load. A cache hit/keep-alive refresh reports `0`. */
    val lastLoadDurationNs: StateFlow<Long> = _lastLoadDurationNs.asStateFlow()

    /** The engine currently holding a loaded model. Volatile for the cancel callback. */
    @Volatile
    private var activeEngine: InferenceEngine? = null

    /** Detailed info for [activeEngine]; guarded by [stateLock]. */
    private var activeInfo: LoadedModelInfo? = null

    /** Monotonic token identifying the current load; invalidates stale keep-alive timers. */
    private var loadSequence: Long = 0L

    /** Guarded by [stateLock]. */
    private var keepAliveJob: Job? = null
    private var memoryJob: Job? = null
    private val memoryWakeup = Channel<Unit>(Channel.CONFLATED)
    private var memoryPolicy: IdleMemoryPolicy? = null

    /** Native inference state. The diagnostic engine has no llama context. */
    val inferenceState: InferenceState
        get() = (activeEngine as? LlamaCppEngine)?.inferenceState ?: InferenceState.UNLOADED

    /** Cached engine instances, guarded by [loadMutex]. */
    private var llamaEngine: LlamaCppEngine? = null
    private var diagnosticEngine: DiagnosticLocalEngine? = null

    /** Engine that is currently executing a request; used to route cancellation. */
    private val currentInferenceEngine = AtomicReference<InferenceEngine?>(null)

    @Volatile
    private var shutDown = false

    /** Replaces the catalog. Duplicate ids keep their first occurrence; the diagnostic is retained. */
    fun registerModels(models: List<ModelDescriptor>, includeBuiltInDiagnostic: Boolean = true) {
        val deduped = LinkedHashMap<String, ModelDescriptor>(models.size + 1)
        for (model in models) {
            if (includeBuiltInDiagnostic && model.id == DIAGNOSTIC_MODEL_ID) {
                // The canonical built-in descriptor is appended below.
                continue
            }
            if (!deduped.containsKey(model.id)) {
                deduped[model.id] = model
            }
        }
        if (includeBuiltInDiagnostic) {
            deduped[DIAGNOSTIC_MODEL_ID] = createDiagnosticDescriptor()
        }
        _installedModels.value = deduped.values.toList()
    }

    /**
     * Resolves a user/API model name against the catalog.
     *
     * Order: exact id, id ignoring a trailing `:latest`, case-insensitive exact / base match, then
     * a lenient fallback (base prefix, base contains, display-name contains, base name ignoring
     * the tag). Returns `null` for a blank query or no match.
     */
    fun findModel(query: String): ModelDescriptor? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        val models = _installedModels.value

        models.firstOrNull { it.id == trimmed }?.let { return it }

        val queryBase = trimmed.removeSuffix(":latest")
        models.firstOrNull { it.id.removeSuffix(":latest") == queryBase }?.let { return it }

        val lowerQuery = trimmed.lowercase()
        val lowerBase = queryBase.lowercase()
        models.firstOrNull { it.id.lowercase() == lowerQuery }?.let { return it }
        models.firstOrNull { it.id.lowercase().removeSuffix(":latest") == lowerBase }?.let { return it }

        // Exact display-name matches are safe. Do NOT fall back to a prefix/contains/family
        // match here: requesting an uninstalled tag must fail instead of silently loading a
        // different model with the same family name.
        models.firstOrNull { it.displayName.equals(trimmed, ignoreCase = true) }?.let { return it }
        return null
    }

    /**
     * Ensures [modelId] is loaded and returns the engine plus its current info.
     *
     * An explicit preload takes the same slot as inference. Reusing a compatible model
     * refreshes keep-alive without rebuilding a released context ([lastLoadDurationNs] = 0).
     * Thread- and affinity-only changes are applied live through [InferenceEngine.updateThreads].
     */
    suspend fun ensureLoaded(
        modelId: String,
        configOverride: ModelLoadConfig? = null,
        keepAliveMs: Long = DEFAULT_KEEP_ALIVE_MS,
    ): Pair<InferenceEngine, LoadedModelInfo> = scheduler.withInferenceSlot {
        val outcome = ensureLoadedInternal(
            modelId = modelId,
            configOverride = configOverride,
            keepAliveMs = keepAliveMs,
            startIdleTimer = true,
        )
        outcome.engine to outcome.info
    }

    private suspend fun ensureLoadedInternal(
        modelId: String,
        configOverride: ModelLoadConfig?,
        keepAliveMs: Long,
        startIdleTimer: Boolean,
    ): LoadOutcome = loadMutex.withLock {
        if (shutDown) {
            throw InferenceBusyException("ModelLifecycleManager has been shut down")
        }
        val descriptor = findModel(modelId) ?: throw ModelNotFoundException(modelId)
        val requestedConfig = configOverride?.let { normalizeConfig(descriptor, it) }
        val normalizedKeepAlive = normalizeKeepAlive(keepAliveMs)

        // ---- Reuse the model that is already loaded --------------------------------
        val reuse: LoadOutcome? = synchronized(stateLock) {
            val engine = activeEngine
            val info = activeInfo
            if (engine != null && info != null && info.descriptor.id == descriptor.id &&
                (requestedConfig == null || sameKeyConfig(info.config, requestedConfig))
            ) {
                val baseInfo = if (requestedConfig != null) info.copy(config = requestedConfig) else info
                val updatedInfo = applyKeepAliveLocked(
                    info = baseInfo,
                    keepAliveMs = normalizedKeepAlive,
                    now = System.currentTimeMillis(),
                    startIdleTimer = startIdleTimer,
                )
                activeInfo = updatedInfo
                _loadedModel.value = updatedInfo
                _lastLoadDurationNs.value = 0L
                LoadOutcome(engine, updatedInfo, loadSequence)
            } else {
                null
            }
        }
        if (reuse != null) {
            if (requestedConfig != null) {
                try {
                    reuse.engine.updateThreads(
                        decodeThreads = requestedConfig.decodeThreads,
                        prefillThreads = requestedConfig.prefillThreads,
                        bigCoreMask = requestedConfig.bigCoreMask,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // The config is still recorded; a failure here must not abort the request.
                }
            }
            return@withLock reuse
        }

        // ---- Full load --------------------------------------------------------------
        _isLoading.value = true
        try {
            unloadLocked()

            preLoadHook?.let { hook ->
                try {
                    hook(descriptor)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // Pre-load RAM reclaim is an optimization; continue with the load.
                }
            }

            val effectiveConfig = requestedConfig ?: normalizeConfig(descriptor, defaultConfigProvider())
            val engine = resolveEngine(descriptor)
            val loadStartNs = System.nanoTime()
            val rawInfo = try {
                engine.loadModel(descriptor, effectiveConfig)
            } catch (cancelled: CancellationException) {
                releaseEngineBestEffort(engine)
                throw cancelled
            } catch (failure: Throwable) {
                releaseEngineBestEffort(engine)
                throw toLoadFailure(descriptor, failure)
            }
            val loadDurationNs = (System.nanoTime() - loadStartNs).coerceAtLeast(0L)

            val outcome: LoadOutcome? = synchronized(stateLock) {
                if (shutDown) {
                    null
                } else {
                    val loadedAt = if (rawInfo.loadedAtEpochMs > 0L) {
                        rawInfo.loadedAtEpochMs
                    } else {
                        System.currentTimeMillis()
                    }
                    val finalInfo = rawInfo.copy(
                        loadedAtEpochMs = loadedAt,
                        expiresAtEpochMs = computeExpiresAtMs(
                            now = System.currentTimeMillis(),
                            keepAliveMs = normalizedKeepAlive,
                        ),
                    )
                    loadSequence += 1L
                    activeEngine = engine
                    activeInfo = finalInfo
                    if (engine is LlamaCppEngine) {
                        memoryPolicy = IdleMemoryPolicy(finalInfo, elapsedMs())
                        if (memoryProvider != null) startMemoryMonitorLocked(loadSequence)
                    }
                    _loadedModel.value = finalInfo
                    _lastLoadDurationNs.value = loadDurationNs
                    scheduleKeepAliveTimerLocked(
                        sequence = loadSequence,
                        keepAliveMs = normalizedKeepAlive,
                        startIdleTimer = startIdleTimer,
                    )
                    LoadOutcome(engine, finalInfo, loadSequence)
                }
            }
            if (outcome == null) {
                releaseEngineBestEffort(engine)
                throw InferenceBusyException("ModelLifecycleManager has been shut down")
            }
            return@withLock outcome
        } finally {
            _isLoading.value = false
        }
    }

    /**
     * Waits for the inference slot and unloads the active model, clearing [loadedModel].
     *
     * Safe to call while a generation is streaming: it queues like any other inference request.
     */
    suspend fun unloadCurrent() {
        scheduler.withInferenceSlot {
            loadMutex.withLock {
                unloadLocked()
            }
        }
    }

    /**
     * Resets the keep-alive timer for the loaded model.
     *
     * `keepAliveMs <= 0` schedules an immediate unload (it still waits for the inference slot),
     * while [Long.MAX_VALUE] cancels the timer and sets `expiresAtEpochMs = null`.
     * No-op when nothing is loaded.
     */
    fun touchKeepAlive(keepAliveMs: Long) {
        val normalized = normalizeKeepAlive(keepAliveMs)
        synchronized(stateLock) {
            val info = activeInfo ?: return
            val updated = info.copy(
                expiresAtEpochMs = computeExpiresAtMs(System.currentTimeMillis(), normalized),
            )
            activeInfo = updated
            _loadedModel.value = updated
            scheduleKeepAliveTimerLocked(
                sequence = loadSequence,
                keepAliveMs = normalized,
                startIdleTimer = true,
            )
        }
    }

    /**
     * Switches decode/prefill thread counts and the big-core affinity mask on the loaded engine
     * immediately (for example when the thermal monitor downgrades the optimization profile).
     */
    fun applyThermalThreadBudget(decodeThreads: Int, prefillThreads: Int, bigCoreMask: Long) {
        synchronized(stateLock) {
            val engine = activeEngine ?: return
            try {
                engine.updateThreads(decodeThreads, prefillThreads, bigCoreMask)
            } catch (_: Throwable) {
                // Best effort; the recorded config below still reflects intent.
            }
            val info = activeInfo ?: return
            val updated = info.copy(
                config = info.config.copy(
                    decodeThreads = decodeThreads,
                    prefillThreads = prefillThreads,
                    bigCoreMask = bigCoreMask,
                ),
            )
            activeInfo = updated
            _loadedModel.value = updated
        }
    }

    /** Explicit cache invalidation does not recreate a released context. */
    suspend fun clearKvCache() {
        scheduler.withInferenceSlot {
            loadMutex.withLock {
                activeEngine?.clearKvCache()
                synchronized(stateLock) { publishEngineStatsLocked() }
            }
        }
    }

    /** User-requested RAM reclaim waits for native work and preserves keep_alive. */
    suspend fun releaseInferenceContext() {
        val sequence = synchronized(stateLock) { loadSequence }
        scheduler.withInferenceSlot {
            loadMutex.withLock {
                if (synchronized(stateLock) { sequence == loadSequence }) releaseContextLocked()
            }
        }
    }

    /** Called from Android's main thread. No JNI or memory sampling on the callback thread. */
    fun onMemoryPressure(critical: Boolean) {
        synchronized(stateLock) {
            val policy = memoryPolicy ?: return
            policy.onTrim(elapsedMs(), critical)
            if (memoryJob == null) startMemoryMonitorLocked(loadSequence)
            // Coalesce callback bursts. Only the monitor performs sampling and reclamation.
            if (critical) memoryWakeup.trySend(Unit)
        }
    }

    private fun startMemoryMonitorLocked(sequence: Long) {
        memoryJob = scope.launch {
            while (isActive) {
                withTimeoutOrNull(IdleMemoryPolicy.RECHECK_MS) { memoryWakeup.receive() }
                checkMemory(sequence)
            }
        }
    }

    private suspend fun checkMemory(sequence: Long) {
        val sampledAt = elapsedMs()
        val memory = runCatching { memoryProvider?.invoke() }.getOrNull() ?: MemoryReading()
        scheduler.ifIdle {
            loadMutex.withLock {
                val action = synchronized(stateLock) {
                    if (shutDown || sequence != loadSequence) return@withLock
                    val policy = memoryPolicy ?: return@withLock
                    val ready = when (inferenceState) {
                        InferenceState.MODEL_LOADED_CONTEXT_READY -> true
                        InferenceState.MODEL_LOADED_CONTEXT_RELEASED -> false
                        else -> return@withLock
                    }
                    policy.decide(
                        sampledAt, memory,
                        ready = ready,
                        pinned = activeInfo?.expiresAtEpochMs == null,
                    )
                }
                when (action) {
                    MemoryAction.KEEP -> Unit
                    MemoryAction.RELEASE_CONTEXT -> releaseContextLocked()
                    MemoryAction.UNLOAD_MODEL -> unloadLocked()
                }
            }
        }
    }

    private suspend fun releaseContextLocked() {
        val engine = activeEngine as? LlamaCppEngine ?: return
        if (engine.inferenceState == InferenceState.MODEL_LOADED_CONTEXT_READY &&
            engine.releaseInferenceContext()
        ) {
            synchronized(stateLock) {
                memoryPolicy?.onReleased(elapsedMs())
                publishEngineStatsLocked()
            }
        }
    }

    private fun publishEngineStatsLocked() {
        val info = activeInfo ?: return
        val stats = activeEngine?.currentLoadedInfo() ?: return
        val updated = info.copy(
            kvCacheTokens = stats.kvCacheTokens,
            estimatedRamBytes = stats.estimatedRamBytes,
            nativeMetadata = stats.nativeMetadata,
        )
        activeInfo = updated
        _loadedModel.value = updated
    }

    /**
     * Streams a generation, loading the model first when needed.
     *
     * The scheduler slot is held for the whole stream. Client-disconnect cancellation cancels the
     * native decode loop and is counted by the scheduler. With `keepAliveMs == 0` the model is
     * unloaded right after the request completes; with [Long.MAX_VALUE] it is kept until an
     * explicit unload.
     */
    fun generate(
        request: GenerationRequest,
        keepAliveMs: Long = DEFAULT_KEEP_ALIVE_MS,
        configOverride: ModelLoadConfig? = null,
    ): Flow<GenerationEvent> {
        val normalizedKeepAlive = normalizeKeepAlive(keepAliveMs)
        return scheduler.scheduleFlow(
            onCancelRunning = { cancelActiveInference() },
        ) {
            flow {
                val outcome = ensureLoadedInternal(
                    modelId = request.modelId,
                    configOverride = configOverride,
                    keepAliveMs = normalizedKeepAlive,
                    startIdleTimer = false,
                )
                currentInferenceEngine.set(outcome.engine)
                try {
                    outcome.engine.generate(request).collect { event -> emit(event) }
                } finally {
                    currentInferenceEngine.compareAndSet(outcome.engine, null)
                    finishKeepAliveAfterRequest(outcome.sequence, normalizedKeepAlive)
                }
            }
        }
    }

    /**
     * Computes embeddings for [inputs], loading [modelId] first when needed.
     *
     * Embedding descriptors automatically get `embeddingsEnabled = true` in their load config.
     */
    suspend fun embed(
        modelId: String,
        inputs: List<String>,
        keepAliveMs: Long = DEFAULT_KEEP_ALIVE_MS,
    ): EmbeddingOutput {
        val normalizedKeepAlive = normalizeKeepAlive(keepAliveMs)
        return scheduler.withInferenceSlot(
            onCancelRunning = { cancelActiveInference() },
        ) {
            val outcome = ensureLoadedInternal(
                modelId = modelId,
                configOverride = null,
                keepAliveMs = normalizedKeepAlive,
                startIdleTimer = false,
            )
            currentInferenceEngine.set(outcome.engine)
            try {
                outcome.engine.embed(inputs)
            } finally {
                currentInferenceEngine.compareAndSet(outcome.engine, null)
                finishKeepAliveAfterRequest(outcome.sequence, normalizedKeepAlive)
            }
        }
    }

    /**
     * Evaluates a System One typed decision request (`choice`, `score`, `noul`), loading
     * [request.model] first when needed.
     */
    suspend fun evaluateDecision(
        request: SystemOneRequest,
        keepAliveMs: Long = DEFAULT_KEEP_ALIVE_MS,
    ): SystemOneDecisionResult {
        val normalizedKeepAlive = normalizeKeepAlive(keepAliveMs)
        return scheduler.withInferenceSlot(
            onCancelRunning = { cancelActiveInference() },
        ) {
            val outcome = ensureLoadedInternal(
                modelId = request.model,
                configOverride = null,
                keepAliveMs = normalizedKeepAlive,
                startIdleTimer = false,
            )
            currentInferenceEngine.set(outcome.engine)
            try {
                outcome.engine.evaluateDecision(request)
            } finally {
                currentInferenceEngine.compareAndSet(outcome.engine, null)
                finishKeepAliveAfterRequest(outcome.sequence, normalizedKeepAlive)
            }
        }
    }

    /**
     * Terminal teardown: cancels the keep-alive timers and internal scope, unloads the active
     * engine and clears [loadedModel]. After this, load/generate/embed calls throw
     * [InferenceBusyException]; create a new manager to serve again.
     */
    fun shutdown() {
        val engine = synchronized(stateLock) {
            if (shutDown) return
            shutDown = true
            _isLoading.value = false
            currentInferenceEngine.set(null)
            detachLocked()
        }
        scope.cancel()
        if (engine == null) return
        engine.cancelCurrent()
        // Bound the caller's wait, not teardown itself. A slow native call still owns the
        // operation mutex, and must finish before its handle can be destroyed.
        val cleanup = CoroutineScope(Dispatchers.IO).launch {
            loadMutex.withLock { releaseEngineBestEffort(engine) }
        }
        runBlocking {
            withTimeoutOrNull(SHUTDOWN_UNLOAD_TIMEOUT_MS) { cleanup.join() }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Scheduling / helpers
    // ---------------------------------------------------------------------------------------------

    private suspend fun finishKeepAliveAfterRequest(sequence: Long, keepAliveMs: Long) {
        // Still holding the slot, including on cancellation. A deferred zero-timeout unload
        // could otherwise run after the next request has refreshed the same load.
        if (keepAliveMs <= 0L) {
            withContext(NonCancellable) { unloadIfSequence(sequence) }
            return
        }
        synchronized(stateLock) {
            if (sequence != loadSequence) return
            publishEngineStatsLocked()
            val info = activeInfo ?: return
            memoryPolicy?.onIdle(elapsedMs(), inferenceState == InferenceState.MODEL_LOADED_CONTEXT_READY, info)
            touchKeepAlive(keepAliveMs)
        }
    }

    private suspend fun unloadIfSequence(sequence: Long) {
        loadMutex.withLock {
            val shouldUnload = synchronized(stateLock) {
                activeInfo != null && loadSequence == sequence
            }
            if (shouldUnload) {
                unloadLocked()
            }
        }
    }

    private suspend fun unloadFromKeepAliveTimer(sequence: Long) {
        val stillCurrent = synchronized(stateLock) {
            activeInfo != null && loadSequence == sequence
        }
        if (!stillCurrent) return
        try {
            scheduler.withInferenceSlot { unloadIfSequence(sequence) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: QueueFullException) {
            // Queue saturated; the next touch/reload reschedules the timer.
        } catch (_: QueueTimeoutException) {
            // A long request kept the slot busy; the request path handles zero keep-alive.
        } catch (_: Throwable) {
            // Keep-alive unload is best effort and must never crash the manager scope.
        }
    }

    /** Called under stateLock when replacing, expiring or shutting down the model. */
    private fun detachLocked(): InferenceEngine? {
        keepAliveJob?.cancel()
        keepAliveJob = null
        memoryJob?.cancel()
        memoryJob = null
        memoryPolicy = null
        val previous = activeEngine
        activeEngine = null
        activeInfo = null
        loadSequence++
        _loadedModel.value = null
        return previous
    }

    /** Must be called with [loadMutex] held. */
    private suspend fun unloadLocked() {
        val engine = synchronized(stateLock) { detachLocked() }
        // The timer/monitor may have just cancelled its own job. Finish native teardown.
        if (engine != null) releaseEngineBestEffort(engine)
    }

    /**
     * Must be called while holding [stateLock]. Updates the expiry and replaces the timer.
     * A zero keep-alive schedules an immediate timer (which still waits for the inference slot).
     */
    private fun applyKeepAliveLocked(
        info: LoadedModelInfo,
        keepAliveMs: Long,
        now: Long,
        startIdleTimer: Boolean,
    ): LoadedModelInfo {
        val updated = info.copy(expiresAtEpochMs = computeExpiresAtMs(now, keepAliveMs))
        scheduleKeepAliveTimerLocked(loadSequence, keepAliveMs, startIdleTimer)
        return updated
    }

    /** Must be called while holding [stateLock]. */
    private fun scheduleKeepAliveTimerLocked(
        sequence: Long,
        keepAliveMs: Long,
        startIdleTimer: Boolean,
    ) {
        keepAliveJob?.cancel()
        keepAliveJob = null
        // Inference owns the slot. Its finally block starts the idle timer or unloads directly.
        if (keepAliveMs == Long.MAX_VALUE || !startIdleTimer) return
        val delayMs = keepAliveMs.coerceAtLeast(0L)
        keepAliveJob = scope.launch {
            delay(delayMs)
            unloadFromKeepAliveTimer(sequence)
        }
    }

    private fun cancelActiveInference() {
        val running = currentInferenceEngine.get()
        if (running != null) {
            try {
                running.cancelCurrent()
            } catch (_: Throwable) {
                // Cancellation must still propagate.
            }
            return
        }
        try {
            activeEngine?.cancelCurrent()
        } catch (_: Throwable) {
            // Cancellation must still propagate.
        }
    }

    private fun resolveEngine(descriptor: ModelDescriptor): InferenceEngine {
        if (descriptor.isBuiltInDiagnostic || descriptor.id == DIAGNOSTIC_MODEL_ID) {
            return diagnosticEngine
                ?: DiagnosticLocalEngine(tokenDelayMs = diagnosticTokenDelayMs).also {
                    diagnosticEngine = it
                }
        }
        val bridge = llamaBridge
            ?: throw NativeEngineUnavailableException(
                "llama.cpp bridge unavailable; cannot load model '${descriptor.id}'",
            )
        return llamaEngine ?: try {
            LlamaCppEngine(bridge, ioDispatcher).also { llamaEngine = it }
        } catch (error: LinkageError) {
            throw NativeEngineUnavailableException(
                "native llama.cpp library unavailable: ${error.message ?: error::class.java.simpleName}",
            )
        }
    }

    private suspend fun releaseEngineBestEffort(engine: InferenceEngine) {
        withContext(NonCancellable) {
            try {
                engine.unloadModel()
            } catch (_: Throwable) {
                // Best effort cleanup of a failed/cancelled load.
            }
        }
    }

    private fun toLoadFailure(descriptor: ModelDescriptor, failure: Throwable): Throwable {
        if (failure is NativeEngineUnavailableException) return failure
        if (failure is ModelLoadException) return failure
        val linkageFailure = generateSequence<Throwable>(failure) { it.cause }
            .firstOrNull { it is LinkageError }
        if (linkageFailure != null) {
            return NativeEngineUnavailableException(
                "native llama.cpp unavailable while loading '${descriptor.id}': " +
                    (linkageFailure.message ?: linkageFailure::class.java.simpleName),
            )
        }
        return ModelLoadException(
            modelId = descriptor.id,
            message = "failed to load model '${descriptor.id}': " +
                (failure.message ?: failure::class.java.simpleName),
            cause = failure,
        )
    }

    /** Embedding models need the embedding output enabled regardless of where the config came from. */
    private fun normalizeConfig(descriptor: ModelDescriptor, config: ModelLoadConfig): ModelLoadConfig =
        if (descriptor.isEmbedding && !config.embeddingsEnabled) {
            config.copy(embeddingsEnabled = true)
        } else {
            config
        }

    /**
     * Fields that require a native context reload when changed. Thread counts and the core mask
     * are deliberately excluded: they can be applied live via [InferenceEngine.updateThreads].
     */
    private fun sameKeyConfig(a: ModelLoadConfig, b: ModelLoadConfig): Boolean =
        a.contextLength == b.contextLength &&
            a.batchSize == b.batchSize &&
            a.ubatchSize == b.ubatchSize &&
            a.kvCacheType == b.kvCacheType &&
            a.flashAttention == b.flashAttention &&
            a.useMmap == b.useMmap &&
            a.pinBigCores == b.pinBigCores &&
            a.embeddingsEnabled == b.embeddingsEnabled

    private fun normalizeKeepAlive(keepAliveMs: Long): Long = when {
        keepAliveMs == Long.MAX_VALUE -> Long.MAX_VALUE
        keepAliveMs <= 0L -> 0L
        else -> keepAliveMs
    }

    private fun computeExpiresAtMs(now: Long, keepAliveMs: Long): Long? = when {
        keepAliveMs == Long.MAX_VALUE -> null
        keepAliveMs <= 0L -> now
        keepAliveMs > Long.MAX_VALUE - now -> Long.MAX_VALUE
        else -> now + keepAliveMs
    }

    private data class LoadOutcome(
        val engine: InferenceEngine,
        val info: LoadedModelInfo,
        val sequence: Long,
    )

    private companion object {
        const val DEFAULT_KEEP_ALIVE_MS: Long = 5L * 60_000L
        const val SHUTDOWN_UNLOAD_TIMEOUT_MS: Long = 2_000L
    }
}
