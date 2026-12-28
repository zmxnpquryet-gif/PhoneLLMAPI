package com.pocketllm.api.engine

import com.pocketllm.api.protocol.systemone.SystemOneRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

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
 *  - Generation runs inside [scheduler]'s exclusive slot. [ensureLoaded] itself does **not** take
 *    a scheduler slot because it is called from inside a running generation's slot; callers that
 *    need to switch models while a request may be streaming should serialize through the
 *    scheduler (as [generate] and [unloadCurrent] do).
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
) {
    /** Apply server queue changes to the same slot used for local inference. */
    fun updateQueueLimits(maxQueueSize: Int, queueTimeoutMs: Long) {
        scheduler.updateLimits(maxQueueSize, queueTimeoutMs)
    }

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

    /** The selected offload budget while [activeInfo] is present, before native fallback. */
    private var requestedGpuLayers = 0

    /** Monotonic token identifying the current load; invalidates stale keep-alive timers. */
    private var loadSequence: Long = 0L

    /** Guarded by [stateLock]. */
    private var keepAliveJob: Job? = null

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

    /** Return only locally selected allocation settings for this model. */
    fun localLoadConfig(modelId: String): ModelLoadConfig {
        val model = findModel(modelId) ?: throw ModelNotFoundException(modelId)
        return synchronized(stateLock) {
            activeInfo?.takeIf { it.descriptor.id == model.id }?.let(::requestedConfigLocked)
        } ?: defaultConfigProvider()
    }

    private fun requestedConfigLocked(info: LoadedModelInfo): ModelLoadConfig =
        info.config.copy(gpuLayers = requestedGpuLayers)

    /**
     * Ensures [modelId] is loaded and returns the engine plus its current info.
     *
     * A request for the already-loaded model with a compatible config refreshes the keep-alive
     * timer and returns immediately (without touching the engine) with [lastLoadDurationNs] = 0.
     * Thread- and affinity-only changes are applied live through [InferenceEngine.updateThreads].
     */
    suspend fun ensureLoaded(
        modelId: String,
        configOverride: ModelLoadConfig? = null,
        keepAliveMs: Long = DEFAULT_KEEP_ALIVE_MS,
    ): Pair<InferenceEngine, LoadedModelInfo> {
        val outcome = ensureLoadedInternal(
            modelId = modelId,
            configOverride = configOverride,
            keepAliveMs = keepAliveMs,
            allowImmediateUnloadTimer = true,
        )
        return outcome.engine to outcome.info
    }

    private suspend fun ensureLoadedInternal(
        modelId: String,
        configOverride: ModelLoadConfig?,
        keepAliveMs: Long,
        allowImmediateUnloadTimer: Boolean,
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
                (requestedConfig == null || sameKeyConfig(requestedConfigLocked(info), requestedConfig))
            ) {
                // On a cache hit the native offload count cannot change, even if a
                // previous GPU request fell back to fewer layers or CPU execution.
                val baseInfo = if (requestedConfig == null) info else {
                    info.copy(config = requestedConfig.copy(gpuLayers = info.config.gpuLayers))
                }
                val updatedInfo = applyKeepAliveLocked(
                    info = baseInfo,
                    keepAliveMs = normalizedKeepAlive,
                    now = System.currentTimeMillis(),
                    allowImmediateUnloadTimer = allowImmediateUnloadTimer,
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
            val engineToUnload: InferenceEngine? = synchronized(stateLock) {
                keepAliveJob?.cancel()
                keepAliveJob = null
                val previous = activeEngine
                activeEngine = null
                activeInfo = null
                loadSequence += 1L // invalidate any timer that is already queued
                _loadedModel.value = null
                previous
            }
            if (engineToUnload != null) releaseEngineBestEffort(engineToUnload)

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
                    requestedGpuLayers = effectiveConfig.gpuLayers
                    activeInfo = finalInfo
                    _loadedModel.value = finalInfo
                    _lastLoadDurationNs.value = loadDurationNs
                    scheduleKeepAliveTimerLocked(
                        sequence = loadSequence,
                        keepAliveMs = normalizedKeepAlive,
                        allowImmediateUnloadTimer = allowImmediateUnloadTimer,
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
                allowImmediateUnloadTimer = true,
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

    /** Clears the live KV cache (system-prompt prefix) without unloading the model. */
    fun clearKvCache() {
        val engine = synchronized(stateLock) { activeEngine } ?: return
        try {
            engine.clearKvCache()
        } catch (_: Throwable) {
            // Best effort while the engine may be shutting down.
        }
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
                    allowImmediateUnloadTimer = false,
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
        require(inputs.size in 1..32) { "Provide between 1 and 32 embedding inputs" }
        var totalBytes = 0
        for (input in inputs) {
            val bytes = input.toByteArray(Charsets.UTF_8).size
            require(bytes <= 8192) { "Embedding input exceeds 8192 bytes" }
            totalBytes += bytes
            require(totalBytes <= 32768) { "Combined embedding inputs exceed 32768 bytes" }
        }
        val normalizedKeepAlive = normalizeKeepAlive(keepAliveMs)
        return scheduler.withInferenceSlot(
            onCancelRunning = { cancelActiveInference() },
        ) {
            val outcome = ensureLoadedInternal(
                modelId = modelId,
                configOverride = null,
                keepAliveMs = normalizedKeepAlive,
                allowImmediateUnloadTimer = false,
            )
            currentInferenceEngine.set(outcome.engine)
            try {
                val dimensions = outcome.info.nativeMetadata?.embeddingDim ?: 0
                require(dimensions > 0 && dimensions <= MAX_EMBEDDING_VALUES / inputs.size) {
                    "Unknown or excessive embedding dimensions. Request a smaller batch."
                }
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
                allowImmediateUnloadTimer = false,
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
        if (shutDown) return
        shutDown = true

        val engineToRelease: InferenceEngine? = synchronized(stateLock) {
            keepAliveJob?.cancel()
            keepAliveJob = null
            val engine = activeEngine
            activeEngine = null
            activeInfo = null
            loadSequence += 1L
            _loadedModel.value = null
            _isLoading.value = false
            currentInferenceEngine.set(null)
            engine
        }
        scope.cancel()

        val engine = engineToRelease ?: return
        try {
            runBlocking {
                withTimeoutOrNull(SHUTDOWN_UNLOAD_TIMEOUT_MS) {
                    try {
                        loadMutex.withLock {
                            try {
                                engine.unloadModel()
                            } catch (_: Throwable) {
                                // Best effort on the way out.
                            }
                        }
                    } catch (_: Throwable) {
                        // Best effort on the way out.
                    }
                }
            }
        } catch (_: Throwable) {
            // Best effort on the way out.
        }
        try {
            llamaEngine = null
            diagnosticEngine = null
        } catch (_: Throwable) {
            // Best effort on the way out.
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Scheduling / helpers
    // ---------------------------------------------------------------------------------------------

    private suspend fun finishKeepAliveAfterRequest(
        sequence: Long,
        keepAliveMs: Long,
    ) {
        if (keepAliveMs <= 0L) {
            // The request still owns the slot. Release its model before another
            // request can reuse it, even when the collector has been cancelled.
            withContext(NonCancellable) { unloadIfSequence(sequence) }
        } else {
            // Idle timeout starts when the request finishes (Ollama keep_alive semantics).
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
            scheduler.withInferenceSlot {
                loadMutex.withLock {
                    val shouldUnload = synchronized(stateLock) {
                        activeInfo != null && loadSequence == sequence
                    }
                    if (shouldUnload) {
                        unloadLocked(expiringTimer = coroutineContext[Job])
                    }
                }
            }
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

    /** Must be called with [loadMutex] held (or from [shutdown], which is terminal). */
    private suspend fun unloadLocked(expiringTimer: Job? = null) {
        val engine: InferenceEngine? = synchronized(stateLock) {
            // A refresh can replace the timer while it waits for the inference slot.
            if (expiringTimer != null && keepAliveJob !== expiringTimer) return
            if (expiringTimer == null) keepAliveJob?.cancel()
            keepAliveJob = null
            val previous = activeEngine
            activeEngine = null
            activeInfo = null
            loadSequence += 1L
            _loadedModel.value = null
            previous
        }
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
        allowImmediateUnloadTimer: Boolean,
    ): LoadedModelInfo {
        val updated = info.copy(expiresAtEpochMs = computeExpiresAtMs(now, keepAliveMs))
        scheduleKeepAliveTimerLocked(loadSequence, keepAliveMs, allowImmediateUnloadTimer)
        return updated
    }

    /** Must be called while holding [stateLock]. */
    private fun scheduleKeepAliveTimerLocked(
        sequence: Long,
        keepAliveMs: Long,
        allowImmediateUnloadTimer: Boolean,
    ) {
        keepAliveJob?.cancel()
        keepAliveJob = null
        if (keepAliveMs == Long.MAX_VALUE) return
        // A request path with keep_alive=0 unloads explicitly after the request; scheduling an
        // additional zero-delay timer there would only add noise to the scheduler counters.
        if (keepAliveMs <= 0L && !allowImmediateUnloadTimer) return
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
            LlamaCppEngine(bridge).also { llamaEngine = it }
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
        a.gpuLayers == b.gpuLayers &&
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
