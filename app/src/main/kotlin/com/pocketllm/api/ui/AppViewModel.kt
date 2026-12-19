package com.pocketllm.api.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketllm.api.AppContainer
import com.pocketllm.api.PocketLlmApplication
import com.pocketllm.api.R
import com.pocketllm.api.data.AppSettings
import com.pocketllm.api.data.CatalogModel
import com.pocketllm.api.data.DownloadProgress
import com.pocketllm.api.data.toServerConfig
import com.pocketllm.api.engine.GenerationEvent
import com.pocketllm.api.engine.GenerationRequest
import com.pocketllm.api.engine.LoadedModelInfo
import com.pocketllm.api.engine.ModelDescriptor
import com.pocketllm.api.engine.OptimizationProfile
import com.pocketllm.api.engine.SchedulerSnapshot
import com.pocketllm.api.protocol.ProtocolJson
import com.pocketllm.api.protocol.ollama.OllamaChatRequest
import com.pocketllm.api.protocol.ollama.OllamaChatResponse
import com.pocketllm.api.protocol.ollama.OllamaMessage
import com.pocketllm.api.protocol.ollama.OllamaOptions
import com.pocketllm.api.protocol.prompt.PromptMessage
import com.pocketllm.api.server.ApiRequestLog
import com.pocketllm.api.server.ServerLiveMetrics
import com.pocketllm.api.server.ServerState
import com.pocketllm.api.service.LlmServerForegroundService
import com.pocketllm.api.shizuku.ShizukuTurboState
import com.pocketllm.api.system.AppLocaleManager
import com.pocketllm.api.system.CpuTopology
import com.pocketllm.api.system.DeviceHealthSnapshot
import com.pocketllm.api.system.GuardPolicy
import com.pocketllm.api.system.NetworkAddressEntry
import com.pocketllm.api.system.NetworkAddressResolver
import com.pocketllm.api.system.NetworkEndpointInfo
import com.pocketllm.api.system.WakeLockStatus
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * One message bubble in the in-app playground.
 *
 * [role] is a plain Ollama-style role string (`"user"`, `"assistant"`, optionally `"system"`).
 * [thinking] holds the reasoning stream separately from the user-visible [content].
 * [tokensPerSecond] and [latencyMs] are filled when a generation finishes (or updated live for
 * the local Ollama path when final metrics arrive). [isStreaming] stays true while the assistant
 * bubble is still being appended to.
 */
data class PlaygroundMessage(
    val id: String,
    val role: String,
    val content: String,
    val thinking: String = "",
    val tokensPerSecond: Double = 0.0,
    val latencyMs: Long = 0L,
    val isStreaming: Boolean = false,
)

/**
 * Single immutable snapshot rendered by every screen.
 *
 * The compiler enforces exhaustiveness over every runtime signal the app exposes: server state,
 * persisted settings, installed/loaded models, downloads, WakeLock and device health, network
 * endpoint, Shizuku state, scheduler snapshot, live API metrics/logs, CPU topology, native
 * backend availability/description, mDNS advertising, and the playground conversation.
 *
 * Fields have defaults so previews and tests can build a partial state with `copy`.
 */
data class PocketLlmUiState(
    val serverState: ServerState = ServerState.Stopped,
    val settings: AppSettings = AppSettings(),
    val installedModels: List<ModelDescriptor> = emptyList(),
    val loadedModel: LoadedModelInfo? = null,
    val isModelLoading: Boolean = false,
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val wakeLockStatus: WakeLockStatus = WakeLockStatus(),
    val deviceHealth: DeviceHealthSnapshot = DeviceHealthSnapshot(),
    val networkInfo: NetworkEndpointInfo = EMPTY_NETWORK_ENDPOINT,
    val shizukuState: ShizukuTurboState = ShizukuTurboState(),
    val schedulerSnapshot: SchedulerSnapshot = SchedulerSnapshot(),
    val serverMetrics: ServerLiveMetrics = ServerLiveMetrics(),
    val requestLogs: List<ApiRequestLog> = emptyList(),
    val cpuTopology: CpuTopology = DEFAULT_CPU_TOPOLOGY,
    val nativeBackendInfo: String = "",
    val isNativeEngineAvailable: Boolean = false,
    val mdnsActive: Boolean = false,
    val playgroundMessages: List<PlaygroundMessage> = emptyList(),
    val playgroundGenerating: Boolean = false,
    val playgroundSystemPrompt: String = "",
    val playgroundThinkEnabled: Boolean = false,
    val playgroundThinkingBudget: Int = 1024,
    val playgroundJsonMode: Boolean = false,
    val isDashboardMode: Boolean = false,
    val statusBannerMessage: String? = null,
)

/**
 * Application-scoped presentation state holder.
 *
 * The ViewModel never owns domain logic. It:
 *  - mirrors every `StateFlow` from the [AppContainer] into one [PocketLlmUiState] using one
 *    collector per flow (no >5-ary `combine`, minimal allocations per emission),
 *  - polls device health, network endpoint and Shizuku availability every four seconds,
 *  - forwards user intents to the settings repository, model lifecycle/repository, the embedded
 *    server and the foreground service,
 *  - implements the playground, streaming live from the real local Ollama HTTP API when the
 *    server is running and from the in-process lifecycle when it is not.
 */
class AppViewModel(private val app: Application) : AndroidViewModel(app) {

    private val container: AppContainer = (app as PocketLlmApplication).container

    /** Resolves [resId] in the currently selected app language rather than the system locale. */
    private fun str(@StringRes resId: Int, vararg args: Any): String =
        AppLocaleManager.localizedContext(app).getString(resId, *args)

    private val _uiState = MutableStateFlow(buildInitialState())

    /** Read-only UI state consumed by `MainActivity` and every screen. */
    val uiState: StateFlow<PocketLlmUiState> = _uiState.asStateFlow()

    /**
     * Dedicated client for the loopback Ollama chat stream. A zero read timeout is required
     * because a generation can legitimately stay silent between tokens for a long time.
     */
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** The coroutine currently producing a playground answer, if any. */
    private var playgroundJob: Job? = null

    /** The in-flight loopback HTTP call, cancelled when the user presses stop. */
    @Volatile
    private var activeHttpCall: Call? = null

    /**
     * Monotonic token identifying the current playground generation. Stop/clear bump it so a
     * finishing (or cancelled) older job can never reset the generating flag of a newer one.
     */
    private val generationCounter = AtomicLong(0L)

    init {
        collectStateFlows()
        startTicker()
    }

    // ---------------------------------------------------------------------------------------
    // State collection
    // ---------------------------------------------------------------------------------------

    /** Builds the first snapshot straight from the container's current flow values. */
    private fun buildInitialState(): PocketLlmUiState {
        val nativeLoaded = runCatching { container.llamaBridge.isNativeLibraryLoaded() }.getOrDefault(false)
        val backendInfo = runCatching { container.llamaBridge.getBackendInfo() }.getOrDefault("")
        val wakeStatus = runCatching { container.wakeLockManager.refreshStatus() }
            .getOrElse { container.wakeLockManager.status.value }
        val initialSettings = container.settingsRepository.settings.value
        return PocketLlmUiState(
            serverState = container.server.state.value,
            settings = initialSettings,
            installedModels = container.lifecycle.installedModels.value,
            loadedModel = container.lifecycle.loadedModel.value,
            isModelLoading = container.lifecycle.isLoading.value,
            downloads = container.modelRepository.downloads.value,
            wakeLockStatus = wakeStatus,
            deviceHealth = container.healthMonitor.snapshot.value,
            shizukuState = container.shizukuManager.state.value,
            schedulerSnapshot = container.scheduler.snapshot.value,
            serverMetrics = container.logStore.metrics.value,
            requestLogs = container.logStore.logs.value,
            cpuTopology = container.cpuTopology,
            nativeBackendInfo = backendInfo,
            isNativeEngineAvailable = nativeLoaded,
            mdnsActive = container.mdnsAdvertiser.isAdvertising.value,
            playgroundThinkEnabled = initialSettings.defaultThinkingEnabled,
            playgroundThinkingBudget = initialSettings.defaultThinkingBudget,
        )
    }

    /**
     * Starts one lightweight collector per container flow. Each emission updates the single
     * state snapshot in place; no intermediate state objects are retained between ticks.
     */
    private fun collectStateFlows() {
        collectFlow(container.server.state) { state, value -> state.copy(serverState = value) }
        collectFlow(container.settingsRepository.settings) { state, value -> state.copy(settings = value) }
        collectFlow(container.lifecycle.installedModels) { state, value -> state.copy(installedModels = value) }
        collectFlow(container.lifecycle.loadedModel) { state, value -> state.copy(loadedModel = value) }
        collectFlow(container.lifecycle.isLoading) { state, value -> state.copy(isModelLoading = value) }
        collectFlow(container.modelRepository.downloads) { state, value -> state.copy(downloads = value) }
        collectFlow(container.wakeLockManager.status) { state, value -> state.copy(wakeLockStatus = value) }
        collectFlow(container.healthMonitor.snapshot) { state, value -> state.copy(deviceHealth = value) }
        collectFlow(container.shizukuManager.state) { state, value -> state.copy(shizukuState = value) }
        collectFlow(container.scheduler.snapshot) { state, value -> state.copy(schedulerSnapshot = value) }
        collectFlow(container.logStore.metrics) { state, value -> state.copy(serverMetrics = value) }
        collectFlow(container.logStore.logs) { state, value -> state.copy(requestLogs = value) }
        collectFlow(container.mdnsAdvertiser.isAdvertising) { state, value -> state.copy(mdnsActive = value) }
    }

    private fun <T> collectFlow(
        flow: Flow<T>,
        apply: (PocketLlmUiState, T) -> PocketLlmUiState,
    ) {
        viewModelScope.launch {
            flow.collect { value ->
                _uiState.update { current -> apply(current, value) }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Periodic device poll
    // ---------------------------------------------------------------------------------------

    private fun startTicker() {
        viewModelScope.launch {
            while (isActive) {
                refreshSystemStatus()
                delay(TICK_INTERVAL_MS)
            }
        }
    }

    /**
     * Refreshes battery/thermal/RAM health, the current LAN endpoint and Shizuku availability.
     * Also re-reads the native backend state. Safe to call from the UI at any time.
     */
    fun refreshSystemStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { container.healthMonitor.refresh() }
            runCatching { container.wakeLockManager.refreshStatus() }
            runCatching {
                val endpoint = container.networkResolver.resolve()
                _uiState.update { it.copy(networkInfo = endpoint) }
            }
            runCatching { container.shizukuManager.refreshAvailability() }
            val nativeLoaded = runCatching { container.llamaBridge.isNativeLibraryLoaded() }.getOrDefault(false)
            val backendInfo = runCatching { container.llamaBridge.getBackendInfo() }.getOrDefault("")
            _uiState.update {
                it.copy(
                    isNativeEngineAvailable = nativeLoaded,
                    nativeBackendInfo = backendInfo,
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Server lifecycle
    // ---------------------------------------------------------------------------------------

    /** Starts the foreground API server when stopped, otherwise asks it to stop. */
    fun toggleServer() {
        when (_uiState.value.serverState) {
            is ServerState.Running, is ServerState.Starting -> LlmServerForegroundService.stopServer(app)
            else -> LlmServerForegroundService.startServer(app)
        }
    }

    /**
     * Returns the URL other devices should use for the API, derived from the bind host, the
     * configured port and the current LAN endpoint. Hides wildcard hosts behind the device IP.
     */
    fun activeBaseUrl(): String {
        val state = _uiState.value
        return NetworkAddressResolver.resolveBaseUrl(
            host = state.settings.host,
            port = state.settings.port,
            info = state.networkInfo,
        )
    }

    /** Copy-ready URLs for detected Tailscale (`100.64.0.0/10`) and private VPN overlays. */
    fun overlayEndpoints(): List<Pair<NetworkAddressEntry, String>> {
        val state = _uiState.value
        return NetworkAddressResolver.resolveOverlayUrls(
            port = state.settings.port,
            info = state.networkInfo,
        )
    }

    /** Enters or leaves forced-landscape Dashboard Mode (Model + System Metrics + Logs). */
    fun setDashboardMode(enabled: Boolean) {
        _uiState.update { it.copy(isDashboardMode = enabled) }
    }

    // ---------------------------------------------------------------------------------------
    // Model lifecycle
    // ---------------------------------------------------------------------------------------

    /**
     * Persists [modelId] as the selected model and loads it through the model lifecycle. The
     * outcome (success or failure with the underlying reason) is surfaced in the status banner.
     */
    fun selectAndLoadModel(modelId: String) {
        val id = modelId.trim()
        if (id.isEmpty()) return
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(selectedModelId = id) }
            setBanner(str(R.string.dashboard_model_loading))
            val result: Result<LoadedModelInfo> = try {
                val (_, info) = withContext(Dispatchers.IO) {
                    container.lifecycle.ensureLoaded(id, container.buildCurrentLoadConfig())
                }
                Result.success(info)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Result.failure(t)
            }
            result.fold(
                onSuccess = { info ->
                    setBanner(str(R.string.banner_model_loaded, info.descriptor.displayName))
                },
                onFailure = { error ->
                    setBanner(str(R.string.banner_model_load_failed, describeError(error)))
                },
            )
        }
    }

    /** Unloads the currently loaded model, releasing its RAM and KV cache. */
    fun unloadActiveModel() {
        viewModelScope.launch {
            val result: Result<Unit> = try {
                withContext(Dispatchers.IO) { container.lifecycle.unloadCurrent() }
                Result.success(Unit)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Result.failure(t)
            }
            result.fold(
                onSuccess = { setBanner(str(R.string.banner_model_unloaded)) },
                onFailure = { error ->
                    setBanner(str(R.string.banner_model_unload_failed, describeError(error)))
                },
            )
        }
    }

    /** Drops the llama.cpp KV cache so the next request rebuilds it from scratch. */
    fun clearKvCache() {
        viewModelScope.launch {
            val error: Throwable? = try {
                withContext(Dispatchers.IO) { container.lifecycle.clearKvCache() }
                null
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                t
            }
            setBanner(
                if (error == null) {
                    str(R.string.banner_kv_cleared)
                } else {
                    str(R.string.banner_kv_clear_failed, describeError(error))
                },
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // Model downloads / import / delete
    // ---------------------------------------------------------------------------------------

    /**
     * Starts a catalog download and drains its progress flow so repository-side errors reach the
     * banner. Per-tag progress itself is rendered from `state.downloads`.
     */
    fun downloadCatalogModel(item: CatalogModel) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                container.modelRepository.downloadCatalogModel(item).collect { progress ->
                    if (progress.status == "success") {
                        autoSelectRealModelIfDiagnostic(item.ollamaTag)
                        setBanner(str(R.string.banner_download_complete, item.displayName))
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                setBanner(str(R.string.banner_download_failed, describeError(t)))
            }
        }
    }

    /** Pauses an in-flight download, keeping its `.part` file for a later resume. */
    fun pauseDownload(ollamaTag: String) {
        container.modelRepository.pauseDownload(ollamaTag)
        setBanner(str(R.string.banner_download_paused, ollamaTag))
    }

    /** Stops an active or paused download, deletes its `.part` file, and resets to initial state. */
    fun cancelDownload(ollamaTag: String) {
        viewModelScope.launch {
            container.modelRepository.cancelAndDeleteDownload(ollamaTag)
            setBanner(str(R.string.banner_download_cancelled, ollamaTag))
        }
    }

    private fun autoSelectRealModelIfDiagnostic(newModelId: String) {
        val currentSelected = container.settingsRepository.settings.value.selectedModelId
        val hasRealSelected = container.lifecycle.installedModels.value.any {
            !it.isBuiltInDiagnostic && it.id.equals(currentSelected, ignoreCase = true)
        }
        if (currentSelected == DIAGNOSTIC_MODEL_ID || !hasRealSelected) {
            container.settingsRepository.update { it.copy(selectedModelId = newModelId) }
        }
    }

    /** Imports a user-picked `.gguf` document via SAF. The repository validates the GGUF header. */
    fun importLocalGguf(uri: Uri, displayName: String?) {
        viewModelScope.launch {
            setBanner(str(R.string.banner_importing_gguf))
            val result: Result<ModelDescriptor> = try {
                container.modelRepository.importFromUri(uri, displayName)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Result.failure(t)
            }
            result.fold(
                onSuccess = { descriptor ->
                    autoSelectRealModelIfDiagnostic(descriptor.id)
                    setBanner(str(R.string.banner_import_complete, descriptor.displayName))
                },
                onFailure = { error ->
                    setBanner(str(R.string.banner_import_failed, describeError(error)))
                },
            )
        }
    }

    /**
     * Deletes a local model. If that model is currently loaded it is unloaded first so its
     * native mappings are released before the file is removed.
     */
    fun deleteLocalModel(modelId: String) {
        viewModelScope.launch {
            val result: Result<Boolean> = try {
                val loaded = container.lifecycle.loadedModel.value?.descriptor
                if (loaded != null && (loaded.id == modelId || loaded.displayName == modelId)) {
                    withContext(Dispatchers.IO) { container.lifecycle.unloadCurrent() }
                }
                val deleted = withContext(Dispatchers.IO) {
                    container.modelRepository.deleteModel(modelId)
                }
                Result.success(deleted)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Result.failure(t)
            }
            result.fold(
                onSuccess = { deleted ->
                    if (deleted) {
                        if (_uiState.value.settings.selectedModelId == modelId) {
                            val nextRealModel = container.lifecycle.installedModels.value
                                .firstOrNull { !it.isBuiltInDiagnostic }?.id
                                ?: DIAGNOSTIC_MODEL_ID
                            container.settingsRepository.update {
                                it.copy(selectedModelId = nextRealModel)
                            }
                        }
                        setBanner(str(R.string.banner_model_deleted, modelId))
                    } else {
                        setBanner(str(R.string.banner_model_not_found, modelId))
                    }
                },
                onFailure = { error ->
                    setBanner(str(R.string.banner_model_delete_failed, describeError(error)))
                },
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // Settings
    // ---------------------------------------------------------------------------------------

    /**
     * Applies [transform] to the persisted settings and immediately pushes the consequences to
     * the running subsystems: the device guard policy and the live server configuration.
     */
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val previous = container.settingsRepository.settings.value
        container.settingsRepository.update(transform)
        val updated = container.settingsRepository.settings.value
        applyRuntimeConfig(updated)
        val bindChanged = previous.host != updated.host || previous.port != updated.port
        if (bindChanged && _uiState.value.serverState is ServerState.Running) {
            LlmServerForegroundService.restartServer(app)
        }
    }

    /**
     * Persists the selected app language [tag] (`""` follows the system language) and refreshes
     * the system-derived status so localized labels are re-evaluated in the new language.
     */
    fun setAppLanguage(tag: String) {
        container.settingsRepository.update { it.copy(appLanguageTag = tag) }
        refreshSystemStatus()
    }

    /**
     * Applies one of the high-level tuning presets, using the detected CPU topology's thread
     * recommendations for the preset's thread counts.
     */
    fun applyOptimizationPreset(profile: OptimizationProfile) {
        container.settingsRepository.applyOptimizationPreset(
            profile,
            container.cpuTopology.recommendedDecodeThreads,
            container.cpuTopology.recommendedPrefillThreads,
        )
        val updated = container.settingsRepository.settings.value
        applyRuntimeConfig(updated)
        val presetLabel = when (profile) {
            OptimizationProfile.EXTREME_SPEED -> str(R.string.preset_speed)
            OptimizationProfile.BALANCED -> str(R.string.preset_balanced)
            OptimizationProfile.ULTRA_LOW_RAM -> str(R.string.preset_low_ram)
            OptimizationProfile.QUALITY -> str(R.string.preset_quality)
        }
        setBanner(str(R.string.banner_preset_applied, presetLabel))
    }

    /** Mints a new local API key and makes it effective on the live server immediately. */
    fun regenerateApiKey() {
        container.settingsRepository.regenerateApiKey()
        applyRuntimeConfig(container.settingsRepository.settings.value)
        setBanner(str(R.string.banner_api_key_regenerated))
    }

    /** Pushes the parts of [updated] that runtime components cache without restarting the app. */
    private fun applyRuntimeConfig(updated: AppSettings) {
        val policy = GuardPolicy(
            enableBatteryGuard = updated.enableBatteryGuard,
            minBatteryPercent = updated.minBatteryPercent,
            allowWhileCharging = true,
            enableThermalGuard = updated.enableThermalGuard,
            maxBatteryTempC = updated.maxBatteryTempC,
            enableAdaptiveThreads = updated.enableAdaptiveThreads,
        )
        runCatching { container.healthMonitor.updatePolicy(policy) }
        runCatching { container.server.updateConfig(updated.toServerConfig()) }
    }

    /**
     * Opens the system dialog that asks to exempt PocketLLM from battery optimizations. The
     * WakeLock/foreground-service path is what keeps the phone serving requests in Doze.
     */
    fun requestBatteryOptimizationExemption() {
        val freshStatus = runCatching { container.wakeLockManager.refreshStatus() }.getOrNull()
        if (freshStatus != null) {
            _uiState.update { it.copy(wakeLockStatus = freshStatus) }
        }
        if (freshStatus?.batteryOptimizationIgnored == true) {
            setBanner(str(R.string.banner_battery_already_exempt))
            return
        }
        val opened = runCatching {
            val intent = container.wakeLockManager.createIgnoreBatteryOptimizationIntent()
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!opened) {
            setBanner(str(R.string.banner_battery_settings_unavailable))
        }
    }

    // ---------------------------------------------------------------------------------------
    // Shizuku Turbo (optional)
    // ---------------------------------------------------------------------------------------

    /** Asks Shizuku for the permission needed by the turbo operations. */
    fun requestShizukuPermission() {
        container.shizukuManager.requestPermission()
    }

    /** Reclaims page cache via Shizuku and reports how many megabytes were freed. */
    fun triggerShizukuRamReclaim() {
        viewModelScope.launch {
            val reclaimedMb = try {
                withContext(Dispatchers.IO) { container.shizukuManager.reclaimRamBeforeModelLoad() }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                0
            }
            setBanner(
                if (reclaimedMb > 0) {
                    str(R.string.banner_shizuku_reclaimed, reclaimedMb)
                } else {
                    str(R.string.banner_shizuku_reclaim_unavailable)
                },
            )
        }
    }

    /**
     * Enables or releases the Shizuku CPU boost. [enabled] is the desired state (true = enable),
     * so the settings switch can pass its new checked value directly. Fixed high-performance
     * mode is controlled by the persisted `shizukuFixedPerfMode` option.
     */
    fun toggleShizukuBoost(enabled: Boolean) {
        viewModelScope.launch {
            val ok = try {
                if (enabled) {
                    withContext(Dispatchers.IO) {
                        container.shizukuManager.applyBoost(
                            enableFixedPerf = _uiState.value.settings.shizukuFixedPerfMode,
                        )
                    }
                } else {
                    withContext(Dispatchers.IO) { container.shizukuManager.releaseBoost() }
                    true
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                false
            }
            setBanner(
                when {
                    enabled && ok -> str(R.string.banner_shizuku_enabled)
                    enabled -> str(R.string.banner_shizuku_enable_failed)
                    else -> str(R.string.banner_shizuku_disabled)
                },
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // Logs / banners
    // ---------------------------------------------------------------------------------------

    /** Clears the in-memory request log ring buffer and resets live metrics. */
    fun clearLogs() {
        container.logStore.clear()
    }

    /** Dismisses the current status banner (called after its snackbar has been acknowledged). */
    fun dismissBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    private fun setBanner(message: String?) {
        _uiState.update { it.copy(statusBannerMessage = message) }
    }

    // ---------------------------------------------------------------------------------------
    // Playground
    // ---------------------------------------------------------------------------------------

    /**
     * Appends the user's [prompt] and an empty streaming assistant bubble, then streams the
     * completion into that bubble.
     *
     * When the embedded server is running the request goes through the real local Ollama HTTP
     * API (`POST http://127.0.0.1:<port>/api/chat`) and the NDJSON stream is parsed line by line,
     * so both `message.thinking` and `message.content` appear live. When the server is stopped
     * the in-process model lifecycle is used instead, so the playground still works offline.
     */
    fun sendPlaygroundMessage(prompt: String) {
        val text = prompt.trim()
        if (text.isEmpty() || _uiState.value.playgroundGenerating) return

        val generation = generationCounter.incrementAndGet()
        val userMessageId = UUID.randomUUID().toString()
        val assistantId = UUID.randomUUID().toString()
        _uiState.update { state ->
            state.copy(
                playgroundMessages = state.playgroundMessages + PlaygroundMessage(
                    id = userMessageId,
                    role = "user",
                    content = text,
                ) + PlaygroundMessage(
                    id = assistantId,
                    role = "assistant",
                    content = "",
                    isStreaming = true,
                ),
                playgroundGenerating = true,
            )
        }

        // A previous job should already be finished, but make sure it cannot write into this
        // generation's state if it was still unwinding.
        activeHttpCall?.cancel()
        playgroundJob?.cancel()

        playgroundJob = viewModelScope.launch(Dispatchers.IO) {
            var failure: String? = null
            try {
                val running = _uiState.value.serverState as? ServerState.Running
                if (running != null) {
                    streamThroughLocalOllama(running.port, assistantId)
                } else {
                    streamThroughLifecycle(assistantId)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!currentCoroutineContext().isActive) {
                    throw CancellationException("Playground generation cancelled")
                }
                failure = describeError(t)
                val detail = failure
                updateAssistantMessage(assistantId) { message ->
                    if (message.content.isEmpty()) {
                        message.copy(content = str(R.string.playground_error_prefix, detail))
                    } else {
                        message.copy(
                            content = message.content + str(R.string.playground_error_suffix, detail),
                        )
                    }
                }
            } finally {
                // The stream helpers clear `activeHttpCall` themselves; the generation token
                // guard keeps an older cancelled job from touching a newer generation's flags.
                updateAssistantMessage(assistantId) { it.copy(isStreaming = false) }
                if (generationCounter.get() == generation) {
                    _uiState.update { it.copy(playgroundGenerating = false) }
                    failure?.let { detail ->
                        _uiState.update {
                            it.copy(
                                statusBannerMessage = str(R.string.banner_playground_error, detail),
                            )
                        }
                    }
                }
            }
        }
    }

    /** Stops the active generation, cancelling both the HTTP call and the in-process stream. */
    fun stopPlaygroundGeneration() {
        generationCounter.incrementAndGet()
        val call = activeHttpCall
        activeHttpCall = null
        call?.cancel()
        playgroundJob?.cancel()
        playgroundJob = null
        _uiState.update { state ->
            state.copy(
                playgroundGenerating = false,
                playgroundMessages = state.playgroundMessages.map { message ->
                    if (message.isStreaming) {
                        message.copy(
                            isStreaming = false,
                            content = message.content.ifEmpty { str(R.string.playground_stopped) },
                        )
                    } else {
                        message
                    }
                },
            )
        }
    }

    /** Cancels any active generation and empties the conversation. */
    fun clearPlayground() {
        generationCounter.incrementAndGet()
        val call = activeHttpCall
        activeHttpCall = null
        call?.cancel()
        playgroundJob?.cancel()
        playgroundJob = null
        _uiState.update { it.copy(playgroundMessages = emptyList(), playgroundGenerating = false) }
    }

    /**
     * Updates one or more playground options. A `null` argument leaves the corresponding option
     * unchanged. The options apply to the next generation.
     */
    fun updatePlaygroundOptions(
        systemPrompt: String? = null,
        thinkEnabled: Boolean? = null,
        jsonMode: Boolean? = null,
        thinkingBudget: Int? = null,
    ) {
        _uiState.update { state ->
            state.copy(
                playgroundSystemPrompt = systemPrompt ?: state.playgroundSystemPrompt,
                playgroundThinkEnabled = thinkEnabled ?: state.playgroundThinkEnabled,
                playgroundThinkingBudget = thinkingBudget ?: state.playgroundThinkingBudget,
                playgroundJsonMode = jsonMode ?: state.playgroundJsonMode,
            )
        }
    }

    /**
     * Direct in-process generation path used when the HTTP server is stopped. Streams tokens
     * from the model lifecycle and reports its generation metrics on completion.
     */
    private suspend fun streamThroughLifecycle(assistantId: String) {
        val state = _uiState.value
        val request = GenerationRequest(
            modelId = state.loadedModel?.descriptor?.id ?: state.settings.selectedModelId,
            messages = promptHistory(),
            systemPrompt = state.playgroundSystemPrompt.takeIf { it.isNotBlank() },
            maxTokens = PLAYGROUND_MAX_TOKENS,
            jsonMode = state.playgroundJsonMode,
            enableThinking = state.playgroundThinkEnabled,
            thinkingBudgetTokens = if (state.playgroundThinkEnabled) state.playgroundThinkingBudget else 0,
            suppressThinking = !state.playgroundThinkEnabled,
        )
        val startedAtMs = SystemClock.elapsedRealtime()
        container.lifecycle.generate(request).collect { event ->
            when (event) {
                is GenerationEvent.Token -> {
                    val chunk = event.chunk
                    if (chunk.text.isNotEmpty() || chunk.thinking.isNotEmpty()) {
                        updateAssistantMessage(assistantId) { message ->
                            message.copy(
                                content = message.content + chunk.text,
                                thinking = message.thinking + chunk.thinking,
                            )
                        }
                    }
                }

                is GenerationEvent.Done -> {
                    val elapsedMs = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(1L)
                    val metrics = event.metrics
                    val latencyMs = if (metrics.totalDurationNs > 0L) {
                        metrics.totalDurationNs / 1_000_000L
                    } else {
                        elapsedMs
                    }
                    val tokensPerSecond = metrics.tokensPerSecond.coerceAtLeast(0.0)
                    updateAssistantMessage(assistantId) {
                        it.copy(tokensPerSecond = tokensPerSecond, latencyMs = latencyMs)
                    }
                }
            }
        }
    }

    /**
     * Local Ollama HTTP streaming path. Posts an [OllamaChatRequest] to the loopback server and
     * consumes the newline-delimited JSON response with `message.thinking` / `message.content`
     * deltas; the final `done` frame supplies the evaluation metrics for tokens/sec and latency.
     */
    private suspend fun streamThroughLocalOllama(port: Int, assistantId: String) {
        val state = _uiState.value
        val modelId = state.loadedModel?.descriptor?.id ?: state.settings.selectedModelId

        val history = _uiState.value.playgroundMessages
            .filter { !it.isStreaming && it.content.isNotBlank() }
            .map { OllamaMessage(role = it.role, content = it.content) }
        val messages = buildList {
            if (state.playgroundSystemPrompt.isNotBlank()) {
                add(OllamaMessage(role = "system", content = state.playgroundSystemPrompt))
            }
            addAll(history)
        }

        val payload = OllamaChatRequest(
            model = modelId,
            messages = messages,
            format = if (state.playgroundJsonMode) JsonPrimitive("json") else null,
            options = OllamaOptions(
                temperature = PLAYGROUND_TEMPERATURE,
                numPredict = PLAYGROUND_MAX_TOKENS,
                thinkingBudget = if (state.playgroundThinkEnabled) state.playgroundThinkingBudget else 0,
            ),
            stream = true,
            think = JsonPrimitive(state.playgroundThinkEnabled),
        )
        val requestBody = ProtocolJson.json
            .encodeToString(OllamaChatRequest.serializer(), payload)
            .toRequestBody(JSON_MEDIA_TYPE)
        val builder = Request.Builder()
            .url("http://127.0.0.1:$port/api/chat")
            .post(requestBody)
        if (state.settings.requireAuth && state.settings.apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer ${state.settings.apiKey}")
        }

        val call = httpClient.newCall(builder.build())
        activeHttpCall = call
        val startedAtMs = SystemClock.elapsedRealtime()
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = runCatching { response.body.string() }
                        .getOrNull()
                        ?.trim()
                        .orEmpty()
                    throw IOException(
                        str(R.string.playground_http_error, response.code) +
                            if (errorBody.isNotEmpty()) ": ${errorBody.take(400)}" else "",
                    )
                }
                val source = response.body.source()

                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.isBlank()) continue

                    val chunk = runCatching {
                        ProtocolJson.json.decodeFromString(OllamaChatResponse.serializer(), line)
                    }.getOrNull() ?: continue

                    val thinkingDelta = chunk.message.thinking.orEmpty()
                    val contentDelta = chunk.message.content
                    if (thinkingDelta.isNotEmpty() || contentDelta.isNotEmpty()) {
                        updateAssistantMessage(assistantId) { message ->
                            message.copy(
                                content = message.content + contentDelta,
                                thinking = message.thinking + thinkingDelta,
                            )
                        }
                    }

                    if (chunk.done) {
                        val elapsedMs = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(1L)
                        val evalCount = chunk.evalCount
                        val evalDurationNs = chunk.evalDuration
                        val tokensPerSecond = if (
                            evalCount != null && evalDurationNs != null && evalDurationNs > 0L
                        ) {
                            evalCount * 1_000_000_000.0 / evalDurationNs
                        } else {
                            0.0
                        }
                        val totalDurationNs = chunk.totalDuration
                        val latencyMs = if (totalDurationNs != null && totalDurationNs > 0L) {
                            totalDurationNs / 1_000_000L
                        } else {
                            elapsedMs
                        }
                        updateAssistantMessage(assistantId) {
                            it.copy(tokensPerSecond = tokensPerSecond, latencyMs = latencyMs)
                        }
                    }
                }
            }
        } finally {
            if (activeHttpCall === call) activeHttpCall = null
            call.cancel()
        }
    }

    /** Completed conversation turns (non-streaming, non-empty), in chronological order. */
    private fun promptHistory(): List<PromptMessage> =
        _uiState.value.playgroundMessages
            .filter { !it.isStreaming && it.content.isNotBlank() }
            .map { PromptMessage(role = it.role, content = it.content) }

    /** Applies [transform] to the one playground bubble with [messageId], if it still exists. */
    private fun updateAssistantMessage(
        messageId: String,
        transform: (PlaygroundMessage) -> PlaygroundMessage,
    ) {
        _uiState.update { state ->
            val index = state.playgroundMessages.indexOfFirst { it.id == messageId }
            if (index < 0) {
                state
            } else {
                val updated = state.playgroundMessages.toMutableList()
                updated[index] = transform(updated[index])
                state.copy(playgroundMessages = updated)
            }
        }
    }

    private fun describeError(error: Throwable): String {
        val message = error.message?.trim().orEmpty()
        return when {
            message.isNotEmpty() -> message.take(300)
            else -> error.javaClass.simpleName.ifBlank { str(R.string.error_unknown) }
        }
    }

    override fun onCleared() {
        activeHttpCall?.cancel()
        playgroundJob?.cancel()
        httpClient.dispatcher.cancelAll()
        super.onCleared()
    }

    private companion object {
        const val TICK_INTERVAL_MS = 4_000L
        const val DIAGNOSTIC_MODEL_ID = "pocketllm-diagnostic:latest"
        const val PLAYGROUND_MAX_TOKENS = 1024
        const val PLAYGROUND_TEMPERATURE = 0.7

        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/** Placeholder endpoint shown before the first LAN lookup completes (or in previews). */
private val EMPTY_NETWORK_ENDPOINT = NetworkEndpointInfo(
    primaryLanIp = null,
    allLanIps = emptyList(),
    interfaceName = null,
    isWifiConnected = false,
)

/** Neutral topology used only by previews/tests when they do not supply a real one. */
private val DEFAULT_CPU_TOPOLOGY = CpuTopology(
    totalCores = 8,
    primeCores = listOf(7),
    performanceCores = listOf(4, 5, 6),
    efficiencyCores = listOf(0, 1, 2, 3),
    recommendedDecodeThreads = 4,
    recommendedPrefillThreads = 6,
    bigCoreMask = 0xF0L,
    socName = "Unknown",
)
