package com.pocketllm.api.data

import android.content.Context
import android.content.SharedPreferences
import com.pocketllm.api.engine.KvCacheType
import com.pocketllm.api.engine.OptimizationProfile
import com.pocketllm.api.server.ServerConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

enum class UiStyle {
    MATERIAL,
    MIUIX;

    companion object {
        fun fromPreference(value: String?): UiStyle? = entries.firstOrNull { it.name == value }
    }
}

/**
 * User-visible, persistent configuration of PocketLLM.
 *
 * Every field is persisted in [SettingsRepository]'s `SharedPreferences` file so the server,
 * the inference scheduler and the UI survive process death with the same tuning. Runtime-only
 * objects (WakeLock status, loaded model, live tok/s, ...) are intentionally not part of this
 * data class.
 *
 * @property host bind address. `0.0.0.0` exposes the server on all interfaces (LAN + loopback).
 * @property port TCP port of the Ollama/OpenAI compatible HTTP API.
 * @property requireAuth when true requests must present [apiKey] as Bearer / X-API-Key.
 * @property apiKey generated as `sk-pocket-<32 hex>` on first launch, editable in the UI.
 * @property allowOpenAiCompat expose `/v1/chat/completions` and friends in addition to Ollama routes.
 * @property allowCorsAll answer every origin with `Access-Control-Allow-Origin: *`.
 * @property enableMdns advertise `_ollama._tcp` / PocketLLM over mDNS on the LAN.
 * @property maxQueueSize how many inference requests may wait in the scheduler queue.
 * @property rateLimitRpm per-client requests per minute; 0 disables rate limiting.
 * @property defaultKeepAliveMinutes model keep-alive default. -1 = keep forever, 0 = unload immediately.
 * @property optimizationProfile high-level tuning preset the user last selected.
 * @property contextLength llama.cpp context window (`--ctx-size`).
 * @property batchSize logical batch size used during prompt evaluation.
 * @property ubatchSize physical micro-batch size used by the backend scheduler.
 * @property kvCacheType KV cache element type; lower precision trades quality for RAM/bandwidth.
 * @property flashAttention enable flash attention kernels when supported by the backend.
 * @property useMmap memory-map the GGUF instead of copying it into anonymous RAM.
 * @property pinBigCores prefer the prime/big CPU cluster for active compute threads.
 * @property customDecodeThreads explicit decode thread count; 0 = auto from CpuTopologyDetector.
 * @property customPrefillThreads explicit prefill thread count; 0 = auto from CpuTopologyDetector.
 * @property enableStrongWakeLock keep the CPU awake while the server is running.
 * @property enableWifiLowLatencyLock additionally hold a low-latency Wi-Fi lock during traffic.
 * @property keepScreenAwakeInApp keep the display on while the in-app dashboard is visible.
 * @property enableThermalGuard throttle instead of continuing on hot devices.
 * @property maxBatteryTempC temperature above which the thermal guard reduces thread budgets.
 * @property enableBatteryGuard reject new work when the battery is too low.
 * @property minBatteryPercent battery percentage below which new work is rejected.
 * @property enableAdaptiveThreads let the service adapt thread budgets to device health every tick.
 * @property enableShizukuTurbo enable the optional Shizuku-backed CPU/RAM optimization path.
 * @property shizukuPreLoadRamReclaim reclaim page cache / drop caches before loading a model.
 * @property shizukuFixedPerfMode hold the CPU cluster in a fixed high-performance frequency mode.
 * @property selectedModelId model the user wants active after (re)starting the server.
 * @property useDynamicColor use Material 3 dynamic color theming.
 * @property appStyle style used by the dashboard, navigation and other destinations.
 * @property settingsStyle optional override for the Settings page. Null follows [appStyle].
 * @property appLanguageTag BCP-47 tag of the selected app language; empty string follows the
 * system language.
 */
data class AppSettings(
    val host: String = "0.0.0.0",
    val port: Int = 11434,
    val requireAuth: Boolean = false,
    val apiKey: String = "",
    val allowOpenAiCompat: Boolean = true,
    val allowCorsAll: Boolean = true,
    val enableMdns: Boolean = true,
    val maxQueueSize: Int = 8,
    val rateLimitRpm: Int = 120,
    val defaultKeepAliveMinutes: Int = 5, // -1 = forever, 0 = immediate unload
    val optimizationProfile: OptimizationProfile = OptimizationProfile.EXTREME_SPEED,
    val contextLength: Int = 4096,
    val batchSize: Int = 512,
    val ubatchSize: Int = 256,
    val kvCacheType: KvCacheType = KvCacheType.Q8_0,
    val flashAttention: Boolean = true,
    val useMmap: Boolean = true,
    val pinBigCores: Boolean = true,
    /** Offload model layers to the Vulkan GPU backend when the device exposes one. */
    val enableGpu: Boolean = true,
    val customDecodeThreads: Int = 0, // 0 = auto from CpuTopologyDetector
    val customPrefillThreads: Int = 0, // 0 = auto
    val enableStrongWakeLock: Boolean = true,
    val enableWifiLowLatencyLock: Boolean = true,
    val keepScreenAwakeInApp: Boolean = false,
    val enableThermalGuard: Boolean = true,
    val maxBatteryTempC: Float = 45.0f,
    val enableBatteryGuard: Boolean = true,
    val minBatteryPercent: Int = 15,
    val enableAdaptiveThreads: Boolean = true,
    val enableShizukuTurbo: Boolean = false,
    val shizukuPreLoadRamReclaim: Boolean = true,
    val shizukuFixedPerfMode: Boolean = false,
    val selectedModelId: String = "pocketllm-diagnostic:latest",
    val useDynamicColor: Boolean = true,
    val appStyle: UiStyle = UiStyle.MATERIAL,
    val settingsStyle: UiStyle? = null,
    val appLanguageTag: String = "",
    val defaultThinkingEnabled: Boolean = false,
    /** Default thinking token budget when thinking is enabled: -1 = unlimited, >0 = token cap. */
    val defaultThinkingBudget: Int = 1024,
) {
    val effectiveSettingsStyle: UiStyle get() = settingsStyle ?: appStyle
}

/**
 * Converts the persisted user preferences into the runtime HTTP server configuration.
 *
 * The generated API key is handed to the server whenever it exists; the server only enforces it
 * when [AppSettings.requireAuth] is true. A [AppSettings.allowCorsAll] of `false` results in an
 * empty origin allow-list, which means no CORS headers are emitted.
 */
fun AppSettings.toServerConfig(): ServerConfig = ServerConfig(
    host = host,
    port = port.coerceIn(0, 65_535),
    requireAuth = requireAuth,
    apiKeys = if (apiKey.isBlank()) emptySet() else setOf(apiKey),
    corsAllowedOrigins = if (allowCorsAll) listOf("*") else emptyList(),
    allowOpenAiCompat = allowOpenAiCompat,
    allowModelPull = true,
    maxQueueSize = maxQueueSize.coerceAtLeast(1),
    rateLimitRpm = rateLimitRpm.coerceAtLeast(0),
    // Negative means "keep loaded forever" (Ollama keep_alive = -1); zero means unload
    // immediately after generation completes.
    defaultKeepAliveMs = when {
        defaultKeepAliveMinutes < 0 -> -1L
        else -> defaultKeepAliveMinutes.toLong() * 60_000L
    },
    defaultThinkingEnabled = defaultThinkingEnabled,
    defaultThinkingBudgetTokens = if (defaultThinkingEnabled) defaultThinkingBudget else 0,
)

/**
 * Single source of truth for [AppSettings], backed by a `SharedPreferences` file.
 *
 * Reads and writes are guarded by [lock] so concurrent calls from the UI, the foreground service
 * and the monitor loop can never interleave a stale snapshot into storage. The in-memory
 * [settings] flow is updated synchronously before any `apply()` write completes, so callers of
 * [update] immediately observe the new value.
 *
 * On first launch (or whenever the stored API key is blank) a new `sk-pocket-<32 hex>` key is
 * generated with [SecureRandom] and persisted before the repository is handed out.
 *
 * @param context any context; the application context is retained internally.
 */
class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()
    private val secureRandom: SecureRandom by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { SecureRandom() }

    private val _settings = MutableStateFlow(loadInitialSettings())

    /** Current persisted settings. Always has a value; hot, never completes. */
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    /**
     * Applies [transform] to the current settings, persists the complete result and emits it.
     *
     * [transform] runs while the repository lock is held, so it must be quick and must not call
     * back into this repository.
     */
    fun update(transform: (AppSettings) -> AppSettings) {
        synchronized(lock) {
            val updated = transform(_settings.value)
            persist(updated)
            _settings.value = updated
        }
    }

    /**
     * Replaces the API key with a freshly generated `sk-pocket-<32 hex>` value, persists it and
     * returns the new key. Existing clients must be reconfigured with the returned value.
     */
    fun regenerateApiKey(): String {
        synchronized(lock) {
            val newKey = generateApiKey()
            val updated = _settings.value.copy(apiKey = newKey)
            persist(updated)
            _settings.value = updated
            return newKey
        }
    }

    /**
     * Applies one of the high-level [OptimizationProfile] presets.
     *
     * The preset controls context size, batching, KV cache precision, mmap/flash-attention and
     * big-core preference. Thread counts are taken from [decodeCores]/[prefillCores] (normally
     * supplied by `CpuTopology.recommendedDecodeThreads` / `recommendedPrefillThreads`); pass `0`
     * to keep automatic thread selection. Unrelated fields (host, port, auth, model selection,
     * WakeLock/Shizuku switches, theme) are preserved.
     *
     * | Profile       | Context | Batch / ubatch | KV cache | Big cores | mmap | Flash |
     * |---------------|---------|----------------|----------|-----------|------|-------|
     * | EXTREME_SPEED | 2048    | 512 / 256      | Q4_0     | yes       | yes  | yes   |
     * | BALANCED      | 4096    | 512 / 256      | Q8_0     | yes       | yes  | yes   |
     * | ULTRA_LOW_RAM | 2048    | 256 / 128      | Q4_0     | no        | yes  | yes   |
     * | QUALITY       | 8192    | 512 / 256      | F16      | yes       | yes  | yes   |
     */
    fun applyOptimizationPreset(
        profile: OptimizationProfile,
        decodeCores: Int,
        prefillCores: Int,
    ) {
        val decode = decodeCores.coerceAtLeast(0)
        val prefill = prefillCores.coerceAtLeast(0)
        update { current ->
            commonPreset(current, profile, decode, prefill).let { preset ->
                when (profile) {
                    OptimizationProfile.EXTREME_SPEED -> preset.copy(
                        contextLength = 2048,
                        batchSize = 512,
                        ubatchSize = 256,
                        kvCacheType = KvCacheType.Q4_0,
                        flashAttention = true,
                        useMmap = true,
                        pinBigCores = true,
                    )

                    OptimizationProfile.BALANCED -> preset.copy(
                        contextLength = 4096,
                        batchSize = 512,
                        ubatchSize = 256,
                        kvCacheType = KvCacheType.Q8_0,
                        flashAttention = true,
                        useMmap = true,
                        pinBigCores = true,
                    )

                    OptimizationProfile.ULTRA_LOW_RAM -> preset.copy(
                        contextLength = 2048,
                        batchSize = 256,
                        ubatchSize = 128,
                        kvCacheType = KvCacheType.Q4_0,
                        flashAttention = true,
                        useMmap = true,
                        pinBigCores = false,
                    )

                    OptimizationProfile.QUALITY -> preset.copy(
                        contextLength = 8192,
                        batchSize = 512,
                        ubatchSize = 256,
                        kvCacheType = KvCacheType.F16,
                        flashAttention = true,
                        useMmap = true,
                        pinBigCores = true,
                    )
                }
            }
        }
    }

    private fun commonPreset(
        current: AppSettings,
        profile: OptimizationProfile,
        decodeCores: Int,
        prefillCores: Int,
    ): AppSettings = current.copy(
        optimizationProfile = profile,
        customDecodeThreads = decodeCores,
        customPrefillThreads = prefillCores,
        enableAdaptiveThreads = true,
    )

    private fun loadInitialSettings(): AppSettings {
        val loaded = readSettings(prefs)
        if (loaded.apiKey.isNotBlank()) return loaded

        // First launch (or a cleared key): mint the initial API key with a CSPRNG and store it
        // before any caller can observe the settings.
        val initial = loaded.copy(apiKey = generateApiKey())
        persist(initial)
        return initial
    }

    private fun readSettings(p: SharedPreferences): AppSettings = AppSettings(
        host = p.getString(KEY_HOST, AppSettings().host) ?: AppSettings().host,
        port = p.getInt(KEY_PORT, AppSettings().port),
        requireAuth = p.getBoolean(KEY_REQUIRE_AUTH, AppSettings().requireAuth),
        apiKey = p.getString(KEY_API_KEY, AppSettings().apiKey) ?: "",
        allowOpenAiCompat = p.getBoolean(KEY_ALLOW_OPENAI_COMPAT, AppSettings().allowOpenAiCompat),
        allowCorsAll = p.getBoolean(KEY_ALLOW_CORS_ALL, AppSettings().allowCorsAll),
        enableMdns = p.getBoolean(KEY_ENABLE_MDNS, AppSettings().enableMdns),
        maxQueueSize = p.getInt(KEY_MAX_QUEUE_SIZE, AppSettings().maxQueueSize),
        rateLimitRpm = p.getInt(KEY_RATE_LIMIT_RPM, AppSettings().rateLimitRpm),
        defaultKeepAliveMinutes = p.getInt(KEY_DEFAULT_KEEP_ALIVE_MINUTES, AppSettings().defaultKeepAliveMinutes),
        optimizationProfile = parseEnum(
            p.getString(KEY_OPTIMIZATION_PROFILE, null),
            AppSettings().optimizationProfile,
        ),
        contextLength = p.getInt(KEY_CONTEXT_LENGTH, AppSettings().contextLength),
        batchSize = p.getInt(KEY_BATCH_SIZE, AppSettings().batchSize),
        ubatchSize = p.getInt(KEY_UBATCH_SIZE, AppSettings().ubatchSize),
        kvCacheType = parseEnum(
            p.getString(KEY_KV_CACHE_TYPE, null),
            AppSettings().kvCacheType,
        ),
        flashAttention = p.getBoolean(KEY_FLASH_ATTENTION, AppSettings().flashAttention),
        useMmap = p.getBoolean(KEY_USE_MMAP, AppSettings().useMmap),
        pinBigCores = p.getBoolean(KEY_PIN_BIG_CORES, AppSettings().pinBigCores),
        enableGpu = p.getBoolean(KEY_ENABLE_GPU, AppSettings().enableGpu),
        customDecodeThreads = p.getInt(KEY_CUSTOM_DECODE_THREADS, AppSettings().customDecodeThreads),
        customPrefillThreads = p.getInt(KEY_CUSTOM_PREFILL_THREADS, AppSettings().customPrefillThreads),
        enableStrongWakeLock = p.getBoolean(KEY_ENABLE_STRONG_WAKE_LOCK, AppSettings().enableStrongWakeLock),
        enableWifiLowLatencyLock = p.getBoolean(KEY_ENABLE_WIFI_LOW_LATENCY_LOCK, AppSettings().enableWifiLowLatencyLock),
        keepScreenAwakeInApp = p.getBoolean(KEY_KEEP_SCREEN_AWAKE_IN_APP, AppSettings().keepScreenAwakeInApp),
        enableThermalGuard = p.getBoolean(KEY_ENABLE_THERMAL_GUARD, AppSettings().enableThermalGuard),
        maxBatteryTempC = p.getFloat(KEY_MAX_BATTERY_TEMP_C, AppSettings().maxBatteryTempC),
        enableBatteryGuard = p.getBoolean(KEY_ENABLE_BATTERY_GUARD, AppSettings().enableBatteryGuard),
        minBatteryPercent = p.getInt(KEY_MIN_BATTERY_PERCENT, AppSettings().minBatteryPercent),
        enableAdaptiveThreads = p.getBoolean(KEY_ENABLE_ADAPTIVE_THREADS, AppSettings().enableAdaptiveThreads),
        enableShizukuTurbo = p.getBoolean(KEY_ENABLE_SHIZUKU_TURBO, AppSettings().enableShizukuTurbo),
        shizukuPreLoadRamReclaim = p.getBoolean(KEY_SHIZUKU_PRE_LOAD_RAM_RECLAIM, AppSettings().shizukuPreLoadRamReclaim),
        shizukuFixedPerfMode = p.getBoolean(KEY_SHIZUKU_FIXED_PERF_MODE, AppSettings().shizukuFixedPerfMode),
        selectedModelId = p.getString(KEY_SELECTED_MODEL_ID, AppSettings().selectedModelId)
            ?: AppSettings().selectedModelId,
        useDynamicColor = p.getBoolean(KEY_USE_DYNAMIC_COLOR, AppSettings().useDynamicColor),
        appStyle = UiStyle.fromPreference(p.getString(KEY_APP_STYLE, null)) ?: UiStyle.MATERIAL,
        settingsStyle = UiStyle.fromPreference(p.getString(KEY_SETTINGS_STYLE, null)),
        appLanguageTag = p.getString(KEY_APP_LANGUAGE, AppSettings().appLanguageTag) ?: "",
        defaultThinkingEnabled = p.getBoolean(
            KEY_DEFAULT_THINKING_ENABLED,
            AppSettings().defaultThinkingEnabled,
        ),
        defaultThinkingBudget = p.getInt(
            KEY_DEFAULT_THINKING_BUDGET,
            AppSettings().defaultThinkingBudget,
        ),
    )

    /** Writes every field. Using one editor keeps the on-disk snapshot internally consistent. */
    private fun persist(s: AppSettings) {
        prefs.edit()
            .putString(KEY_HOST, s.host)
            .putInt(KEY_PORT, s.port)
            .putBoolean(KEY_REQUIRE_AUTH, s.requireAuth)
            .putString(KEY_API_KEY, s.apiKey)
            .putBoolean(KEY_ALLOW_OPENAI_COMPAT, s.allowOpenAiCompat)
            .putBoolean(KEY_ALLOW_CORS_ALL, s.allowCorsAll)
            .putBoolean(KEY_ENABLE_MDNS, s.enableMdns)
            .putInt(KEY_MAX_QUEUE_SIZE, s.maxQueueSize)
            .putInt(KEY_RATE_LIMIT_RPM, s.rateLimitRpm)
            .putInt(KEY_DEFAULT_KEEP_ALIVE_MINUTES, s.defaultKeepAliveMinutes)
            .putString(KEY_OPTIMIZATION_PROFILE, s.optimizationProfile.name)
            .putInt(KEY_CONTEXT_LENGTH, s.contextLength)
            .putInt(KEY_BATCH_SIZE, s.batchSize)
            .putInt(KEY_UBATCH_SIZE, s.ubatchSize)
            .putString(KEY_KV_CACHE_TYPE, s.kvCacheType.name)
            .putBoolean(KEY_FLASH_ATTENTION, s.flashAttention)
            .putBoolean(KEY_USE_MMAP, s.useMmap)
            .putBoolean(KEY_PIN_BIG_CORES, s.pinBigCores)
            .putBoolean(KEY_ENABLE_GPU, s.enableGpu)
            .putInt(KEY_CUSTOM_DECODE_THREADS, s.customDecodeThreads)
            .putInt(KEY_CUSTOM_PREFILL_THREADS, s.customPrefillThreads)
            .putBoolean(KEY_ENABLE_STRONG_WAKE_LOCK, s.enableStrongWakeLock)
            .putBoolean(KEY_ENABLE_WIFI_LOW_LATENCY_LOCK, s.enableWifiLowLatencyLock)
            .putBoolean(KEY_KEEP_SCREEN_AWAKE_IN_APP, s.keepScreenAwakeInApp)
            .putBoolean(KEY_ENABLE_THERMAL_GUARD, s.enableThermalGuard)
            .putFloat(KEY_MAX_BATTERY_TEMP_C, s.maxBatteryTempC)
            .putBoolean(KEY_ENABLE_BATTERY_GUARD, s.enableBatteryGuard)
            .putInt(KEY_MIN_BATTERY_PERCENT, s.minBatteryPercent)
            .putBoolean(KEY_ENABLE_ADAPTIVE_THREADS, s.enableAdaptiveThreads)
            .putBoolean(KEY_ENABLE_SHIZUKU_TURBO, s.enableShizukuTurbo)
            .putBoolean(KEY_SHIZUKU_PRE_LOAD_RAM_RECLAIM, s.shizukuPreLoadRamReclaim)
            .putBoolean(KEY_SHIZUKU_FIXED_PERF_MODE, s.shizukuFixedPerfMode)
            .putString(KEY_SELECTED_MODEL_ID, s.selectedModelId)
            .putBoolean(KEY_USE_DYNAMIC_COLOR, s.useDynamicColor)
            .putString(KEY_APP_STYLE, s.appStyle.name)
            .putString(KEY_SETTINGS_STYLE, s.settingsStyle?.name)
            .putString(KEY_APP_LANGUAGE, s.appLanguageTag)
            .putBoolean(KEY_DEFAULT_THINKING_ENABLED, s.defaultThinkingEnabled)
            .putInt(KEY_DEFAULT_THINKING_BUDGET, s.defaultThinkingBudget)
            .apply()
    }

    /**
     * Generates `sk-pocket-` followed by 16 cryptographically random bytes rendered as 32
     * lowercase hexadecimal characters (128 bits of entropy).
     */
    private fun generateApiKey(): String {
        val bytes = ByteArray(API_KEY_BYTES)
        secureRandom.nextBytes(bytes)
        val out = StringBuilder(API_KEY_PREFIX.length + bytes.size * 2)
        out.append(API_KEY_PREFIX)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            out.append(HEX_DIGITS[value ushr 4])
            out.append(HEX_DIGITS[value and 0x0F])
        }
        return out.toString()
    }

    private inline fun <reified T : Enum<T>> parseEnum(name: String?, fallback: T): T {
        if (name.isNullOrBlank()) return fallback
        return runCatching { enumValueOf<T>(name) }.getOrDefault(fallback)
    }

    private companion object {
        const val PREFS_NAME = "pocketllm_settings"

        const val API_KEY_PREFIX = "sk-pocket-"
        const val API_KEY_BYTES = 16 // 16 bytes -> 32 hex characters
        val HEX_DIGITS = "0123456789abcdef".toCharArray()

        const val KEY_HOST = "host"
        const val KEY_PORT = "port"
        const val KEY_REQUIRE_AUTH = "require_auth"
        const val KEY_API_KEY = "api_key"
        const val KEY_ALLOW_OPENAI_COMPAT = "allow_openai_compat"
        const val KEY_ALLOW_CORS_ALL = "allow_cors_all"
        const val KEY_ENABLE_MDNS = "enable_mdns"
        const val KEY_MAX_QUEUE_SIZE = "max_queue_size"
        const val KEY_RATE_LIMIT_RPM = "rate_limit_rpm"
        const val KEY_DEFAULT_KEEP_ALIVE_MINUTES = "default_keep_alive_minutes"
        const val KEY_OPTIMIZATION_PROFILE = "optimization_profile"
        const val KEY_CONTEXT_LENGTH = "context_length"
        const val KEY_BATCH_SIZE = "batch_size"
        const val KEY_UBATCH_SIZE = "ubatch_size"
        const val KEY_KV_CACHE_TYPE = "kv_cache_type"
        const val KEY_FLASH_ATTENTION = "flash_attention"
        const val KEY_USE_MMAP = "use_mmap"
        const val KEY_PIN_BIG_CORES = "pin_big_cores"
        const val KEY_ENABLE_GPU = "enable_gpu"
        const val KEY_CUSTOM_DECODE_THREADS = "custom_decode_threads"
        const val KEY_CUSTOM_PREFILL_THREADS = "custom_prefill_threads"
        const val KEY_ENABLE_STRONG_WAKE_LOCK = "enable_strong_wake_lock"
        const val KEY_ENABLE_WIFI_LOW_LATENCY_LOCK = "enable_wifi_low_latency_lock"
        const val KEY_KEEP_SCREEN_AWAKE_IN_APP = "keep_screen_awake_in_app"
        const val KEY_ENABLE_THERMAL_GUARD = "enable_thermal_guard"
        const val KEY_MAX_BATTERY_TEMP_C = "max_battery_temp_c"
        const val KEY_ENABLE_BATTERY_GUARD = "enable_battery_guard"
        const val KEY_MIN_BATTERY_PERCENT = "min_battery_percent"
        const val KEY_ENABLE_ADAPTIVE_THREADS = "enable_adaptive_threads"
        const val KEY_ENABLE_SHIZUKU_TURBO = "enable_shizuku_turbo"
        const val KEY_SHIZUKU_PRE_LOAD_RAM_RECLAIM = "shizuku_pre_load_ram_reclaim"
        const val KEY_SHIZUKU_FIXED_PERF_MODE = "shizuku_fixed_perf_mode"
        const val KEY_SELECTED_MODEL_ID = "selected_model_id"
        const val KEY_USE_DYNAMIC_COLOR = "use_dynamic_color"
        const val KEY_APP_STYLE = "app_style"
        const val KEY_SETTINGS_STYLE = "settings_style"
        const val KEY_APP_LANGUAGE = "app_language_tag"
        const val KEY_DEFAULT_THINKING_ENABLED = "default_thinking_enabled"
        const val KEY_DEFAULT_THINKING_BUDGET = "default_thinking_budget"
    }
}
