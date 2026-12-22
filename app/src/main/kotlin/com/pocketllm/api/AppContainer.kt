package com.pocketllm.api

import android.content.Context
import android.util.Log
import com.pocketllm.api.data.ModelRepository
import com.pocketllm.api.data.SettingsRepository
import com.pocketllm.api.data.toServerConfig
import com.pocketllm.api.engine.InferenceScheduler
import com.pocketllm.api.engine.ModelLifecycleManager
import com.pocketllm.api.engine.ModelLoadConfig
import com.pocketllm.api.jni.NativeLlamaBridge
import com.pocketllm.api.server.LlmApiServer
import com.pocketllm.api.server.RequestLogStore
import com.pocketllm.api.shizuku.ShizukuTurboManager
import com.pocketllm.api.system.CpuTopology
import com.pocketllm.api.system.CpuTopologyDetector
import com.pocketllm.api.system.DeviceHealthMonitor
import com.pocketllm.api.system.ExtremeWakeLockManager
import com.pocketllm.api.system.MdnsServiceAdvertiser
import com.pocketllm.api.system.NetworkAddressResolver

/**
 * Manual dependency-injection container for the whole app. One instance is created by
 * [PocketLlmApplication] on the main thread and shared by the UI, the foreground service and the
 * server. There is no reflection or DI framework: every singleton is a plain `val` wired in
 * declaration order.
 *
 * Wiring highlights:
 * - [lifecycle]'s default load config is derived from [settingsRepository] + [cpuTopology] every
 *   time a model is loaded, so settings changes apply to the next load without rebuilding anything.
 * - The lifecycle pre-load hook optionally asks [shizukuManager] to reclaim RAM just before a
 *   real model loads (never for the built-in diagnostic model).
 * - [modelRepository] scans `filesDir/models` immediately and feeds every scan result back into
 *   `lifecycle.registerModels`, so pulled/imported/deleted models appear on the Ollama API.
 * - [server] is constructed with the current server config, the health monitor as device guard,
 *   the request log store and the model repository as catalog bridge. Starting/stopping the
 *   server is owned by the foreground service, not by this container.
 *
 * @param context any context; the application context is retained.
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    // --- Device / platform services -------------------------------------------------------

    /** Detected CPU cluster layout used for thread and big-core recommendations. */
    val cpuTopology: CpuTopology = CpuTopologyDetector.detect()

    /** Persistent user settings; safe to construct synchronously (small SharedPreferences read). */
    val settingsRepository: SettingsRepository = SettingsRepository(appContext)

    /** JNI llama.cpp backend wrapper. Initialised lazily via [initialize] for safety. */
    val llamaBridge: NativeLlamaBridge = NativeLlamaBridge()

    /** Extreme CPU/Wi-Fi/multicast wake-lock manager used by the server service. */
    val wakeLockManager: ExtremeWakeLockManager = ExtremeWakeLockManager(appContext)

    /** Battery/thermal monitor; also acts as the HTTP server's [DeviceGuardProvider]. */
    val healthMonitor: DeviceHealthMonitor = DeviceHealthMonitor(appContext, cpuTopology)

    /** Resolves LAN/loopback base URLs for the server. */
    val networkResolver: NetworkAddressResolver = NetworkAddressResolver(appContext)

    /** Advertises the Ollama-compatible API over mDNS; owned by the server service. */
    val mdnsAdvertiser: MdnsServiceAdvertiser = MdnsServiceAdvertiser(appContext)

    /** Optional Shizuku Turbo optimizer (reclaim RAM, fixed performance mode, ...). */
    val shizukuManager: ShizukuTurboManager = ShizukuTurboManager(appContext)

    /** Serialises inference work and bounds the request queue. */
    val scheduler: InferenceScheduler = InferenceScheduler()

    /** Ring buffer of the most recent 250 HTTP requests plus live metrics. */
    val logStore: RequestLogStore = RequestLogStore(capacity = LOG_CAPACITY)

    // --- Model lifecycle ------------------------------------------------------------------

    /**
     * Loads/unloads models and owns the canonical list of installed models. Its default config
     * provider reads the latest settings and CPU topology on every load; the pre-load hook
     * performs the optional Shizuku RAM reclaim before a real (non-diagnostic) model loads.
     */
    val lifecycle: ModelLifecycleManager = ModelLifecycleManager(
        llamaBridge = llamaBridge,
        scheduler = scheduler,
        memoryProvider = healthMonitor::readMemory,
        defaultConfigProvider = { buildCurrentLoadConfig() },
        preLoadHook = { descriptor ->
            val settings = settingsRepository.settings.value
            if (settings.enableShizukuTurbo &&
                settings.shizukuPreLoadRamReclaim &&
                !descriptor.isBuiltInDiagnostic
            ) {
                shizukuManager.reclaimRamBeforeModelLoad()
            }
        },
    )

    /**
     * Model storage/catalog/downloads. Scans `filesDir/models` on construction and mirrors
     * every scan result into [lifecycle] so the server immediately sees downloaded/imported
     * models via its installed-model list.
     */
    val modelRepository: ModelRepository = ModelRepository(
        context = appContext,
        onModelsRegistered = { models -> lifecycle.registerModels(models) },
    ).also { it.scanLocalModels() }

    // --- Embedded server ------------------------------------------------------------------

    /**
     * Ollama/OpenAI-compatible HTTP server. `initialConfig` is a snapshot of the persisted
     * settings at construction; callers (the service / UI) apply later changes with
     * `server.updateConfig(settings.toServerConfig())`.
     */
    val server: LlmApiServer = LlmApiServer(
        lifecycle = lifecycle,
        initialConfig = settingsRepository.settings.value.toServerConfig(),
        guard = healthMonitor,
        logStore = logStore,
        catalogBridge = modelRepository,
    )

    private val initLock = Any()
    private var initialized = false

    /**
     * One-time, non-suspending startup work: initialise the native backend and the Shizuku
     * helper. Called from [PocketLlmApplication.onCreate] on the main thread. Any failure is
     * logged and swallowed so a missing native library or Shizuku never prevents the app (or
     * the diagnostic engine) from starting. [modelRepository] was already scanned at
     * construction; [initialize] does not start the server (the foreground service owns that).
     */
    fun initialize() {
        synchronized(initLock) {
            if (initialized) return
            initialized = true
        }

        initNativeBackendSafely()

        try {
            shizukuManager.initialize()
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku initialization failed; continuing without Turbo boost", t)
        }
    }

    /**
     * Builds the [ModelLoadConfig] for the current settings and CPU topology. Called for every
     * model load (through the lifecycle's default config provider) and available to the UI for
     * previews.
     *
     * Thread counts use the user's explicit overrides when positive, otherwise the topology's
     * recommendations. The big-core mask is only pinned when `pinBigCores` is enabled. Context
     * and batch sizes are clamped to safe minimums and `ubatchSize` never exceeds `batchSize`.
     */
    fun buildCurrentLoadConfig(): ModelLoadConfig {
        val settings = settingsRepository.settings.value
        val batch = settings.batchSize.coerceAtLeast(MIN_BATCH_SIZE)
        val ubatch = settings.ubatchSize.coerceIn(MIN_UBATCH_SIZE, batch)
        val decodeThreads = if (settings.customDecodeThreads > 0) {
            settings.customDecodeThreads
        } else {
            cpuTopology.recommendedDecodeThreads
        }.coerceAtLeast(1)
        val prefillThreads = if (settings.customPrefillThreads > 0) {
            settings.customPrefillThreads
        } else {
            cpuTopology.recommendedPrefillThreads
        }.coerceAtLeast(1)

        return ModelLoadConfig(
            contextLength = settings.contextLength.coerceAtLeast(MIN_CONTEXT_LENGTH),
            batchSize = batch,
            ubatchSize = ubatch,
            decodeThreads = decodeThreads,
            prefillThreads = prefillThreads,
            kvCacheType = settings.kvCacheType,
            flashAttention = settings.flashAttention,
            useMmap = settings.useMmap,
            pinBigCores = settings.pinBigCores,
            bigCoreMask = if (settings.pinBigCores) cpuTopology.bigCoreMask else 0L,
            embeddingsEnabled = false,
            gpuLayers = if (settings.enableGpu) 999 else 0,
        )
    }

    private fun initNativeBackendSafely() {
        try {
            val nativeLibraryDir = appContext.applicationInfo.nativeLibraryDir
            val loaded = llamaBridge.initBackend(nativeLibraryDir)
            if (!loaded) {
                Log.w(
                    TAG,
                    "Native llama backend was not initialised (nativeLibraryDir=$nativeLibraryDir); " +
                        "only the built-in diagnostic model will be available",
                )
            }
        } catch (t: Throwable) {
            // UnsatisfiedLinkError / missing native libs must not crash app startup.
            Log.w(TAG, "Native llama backend init failed; continuing without native inference", t)
        }
    }

    companion object {
        private const val TAG = "AppContainer"
        private const val LOG_CAPACITY = 250
        private const val MIN_CONTEXT_LENGTH = 256
        private const val MIN_BATCH_SIZE = 32
        private const val MIN_UBATCH_SIZE = 16
    }
}
