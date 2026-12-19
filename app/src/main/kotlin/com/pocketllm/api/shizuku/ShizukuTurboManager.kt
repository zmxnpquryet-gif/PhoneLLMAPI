package com.pocketllm.api.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Process
import android.util.Log
import com.pocketllm.api.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import rikka.shizuku.Shizuku

/**
 * Connection state of the optional Shizuku Turbo Optimizer.
 *
 * The app is fully functional without Shizuku. Everything in this file degrades to a no-op /
 * "unavailable" state when Shizuku is not installed, not running, or not permitted.
 */
enum class ShizukuAvailability {
    /** No Shizuku binder has ever been seen and the Shizuku manager app was not detected. */
    NOT_INSTALLED,

    /** Shizuku is installed (or was running before), but its binder/service is currently absent. */
    SERVICE_NOT_RUNNING,

    /** Shizuku binder is alive but this app has not been granted Shizuku permission. */
    PERMISSION_REQUIRED,

    /** Shizuku is usable; the optional boost is not active. */
    READY,

    /** The boost has been applied through the bound UserService. */
    BOOST_ACTIVE,

    /** Unexpected Shizuku/UserService failure; retry or refresh availability. */
    ERROR,
}

/**
 * Immutable snapshot exposed to the UI / foreground service.
 */
data class ShizukuTurboState(
    val availability: ShizukuAvailability = ShizukuAvailability.NOT_INSTALLED,
    val isBound: Boolean = false,
    val boostApplied: Boolean = false,
    val fixedPerfActive: Boolean = false,
    val lastReclaimedMb: Int = 0,
    val lastActionSummary: String = "Shizuku 미연결 (선택 기능)",
    val deepTelemetry: String = "",
)

/**
 * Optional Shizuku Turbo Optimizer.
 *
 * Design notes:
 *  - The Shizuku UserService is bound lazily, only when an optimization is actually requested.
 *    Merely creating/initializing this manager never starts a privileged process.
 *  - Every Shizuku call is wrapped in try/catch(Throwable); devices without Shizuku never crash.
 *  - All public suspend functions are exception-safe: they catch internally and return
 *    false / 0 / previous state instead of throwing.
 *  - The manager must be created with a Context (the application context is retained).
 */
class ShizukuTurboManager(context: Context) {

    private val appContext: Context = context.applicationContext ?: context

    private val _state = MutableStateFlow(ShizukuTurboState())

    /** Observable Shizuku Turbo state. Thread-safe; collect from UI or the foreground service. */
    val state: StateFlow<ShizukuTurboState> = _state.asStateFlow()

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    private var service: IShizukuTurboService? = null

    @Volatile
    private var bindRequested: Boolean = false

    @Volatile
    private var hasEverSeenBinder: Boolean = false

    @Volatile
    private var connectWaiter: CompletableDeferred<Boolean>? = null

    private val bindMutex = Mutex()
    private val actionMutex = Mutex()

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(appContext, ShizukuTurboUserService::class.java))
            .daemon(false)
            .processNameSuffix("turbo")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        hasEverSeenBinder = true
        // A newly received binder means any earlier UserService connection is gone.
        invalidateConnectionState()
        refreshAvailability()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        invalidateConnectionState()
        refreshAvailability()
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == PERMISSION_REQUEST_CODE) {
                refreshAvailability()
                if (grantResult != PackageManager.PERMISSION_GRANTED) {
                    _state.update { it.copy(lastActionSummary = "Shizuku 권한이 거부되었습니다") }
                }
            }
        }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null) {
                completeWaiter(false)
                return
            }
            try {
                service = IShizukuTurboService.Stub.asInterface(binder)
                bindRequested = true
                completeWaiter(true)
                refreshAvailability()
            } catch (t: Throwable) {
                logWarning("onServiceConnected failed", t)
                completeWaiter(false)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            invalidateConnectionState()
            refreshAvailability()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------------

    /**
     * Registers Shizuku listeners and refreshes the availability snapshot.
     * Idempotent and safe to call from any thread; call once during app/DI initialization.
     */
    @Synchronized
    fun initialize() {
        if (initialized) {
            refreshAvailability()
            return
        }
        initialized = true
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        } catch (t: Throwable) {
            logWarning("addBinderReceivedListenerSticky failed", t)
        }
        try {
            Shizuku.addBinderDeadListener(binderDeadListener)
        } catch (t: Throwable) {
            logWarning("addBinderDeadListener failed", t)
        }
        try {
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        } catch (t: Throwable) {
            logWarning("addRequestPermissionResultListener failed", t)
        }
        refreshAvailability()
    }

    /**
     * Removes listeners and removes the UserService (which triggers its destroy() and restores
     * normal power scaling). Safe to call multiple times.
     */
    @Synchronized
    fun dispose() {
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
        } catch (_: Throwable) {
        }
        try {
            Shizuku.removeBinderDeadListener(binderDeadListener)
        } catch (_: Throwable) {
        }
        try {
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        } catch (_: Throwable) {
        }
        if (bindRequested || service != null) {
            try {
                // remove = true asks Shizuku to call destroy() on the UserService.
                Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
            } catch (t: Throwable) {
                logWarning("unbindUserService failed", t)
            }
        }
        invalidateConnectionState()
        initialized = false
        _state.update {
            it.copy(
                isBound = false,
                boostApplied = false,
                fixedPerfActive = false,
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Availability / permission
    // ---------------------------------------------------------------------------------------------

    /**
     * Re-evaluates Shizuku availability. Never throws and never blocks on a UserService bind.
     */
    fun refreshAvailability() {
        try {
            if (!Shizuku.pingBinder()) {
                val availability = if (hasEverSeenBinder || isShizukuManagerInstalled()) {
                    ShizukuAvailability.SERVICE_NOT_RUNNING
                } else {
                    ShizukuAvailability.NOT_INSTALLED
                }
                _state.update { current ->
                    val connectionLost =
                        current.isBound || current.boostApplied || current.fixedPerfActive
                    val unavailableMessage = when (availability) {
                        ShizukuAvailability.SERVICE_NOT_RUNNING -> "Shizuku 서비스가 실행 중이 아닙니다"
                        else -> "Shizuku 미연결 (선택 기능)"
                    }
                    current.copy(
                        availability = availability,
                        isBound = false,
                        boostApplied = false,
                        fixedPerfActive = false,
                        lastActionSummary = when {
                            connectionLost -> unavailableMessage
                            current.availability != availability -> unavailableMessage
                            else -> current.lastActionSummary
                        },
                    )
                }
                return
            }

            hasEverSeenBinder = true
            val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            val bound = service != null
            val boostActive = bound && _state.value.boostApplied
            val availability = when {
                !granted -> ShizukuAvailability.PERMISSION_REQUIRED
                boostActive -> ShizukuAvailability.BOOST_ACTIVE
                else -> ShizukuAvailability.READY
            }
            _state.update { current ->
                current.copy(
                    availability = availability,
                    isBound = bound,
                    boostApplied = boostActive,
                    fixedPerfActive = if (bound) current.fixedPerfActive else false,
                    lastActionSummary = when {
                        current.availability == availability -> current.lastActionSummary
                        availability == ShizukuAvailability.PERMISSION_REQUIRED ->
                            "Shizuku 권한이 필요합니다"
                        availability == ShizukuAvailability.BOOST_ACTIVE ->
                            "Shizuku 터보 부스트 활성화됨"
                        availability == ShizukuAvailability.READY -> "Shizuku 연결됨"
                        else -> current.lastActionSummary
                    },
                )
            }
        } catch (t: Throwable) {
            logWarning("refreshAvailability failed", t)
            _state.update {
                it.copy(
                    availability = ShizukuAvailability.ERROR,
                    isBound = service != null,
                    lastActionSummary = "Shizuku 상태 확인 실패: ${safeMessage(t)}",
                )
            }
        }
    }

    /**
     * Requests Shizuku permission if the binder is alive and the permission is not granted yet.
     * The result arrives asynchronously through [state] (PERMISSION_REQUIRED -> READY/denied).
     */
    fun requestPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                refreshAvailability()
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshAvailability()
                return
            }
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        } catch (t: Throwable) {
            logWarning("requestPermission failed", t)
            _state.update {
                it.copy(
                    availability = ShizukuAvailability.ERROR,
                    lastActionSummary = "Shizuku 권한 요청 실패: ${safeMessage(t)}",
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Optimization actions
    // ---------------------------------------------------------------------------------------------

    /**
     * Applies the server boost for this app's package (Doze whitelist, active standby bucket,
     * background/wakelock app-ops and, optionally, fixed-performance mode).
     *
     * Self-contained: lazily binds the Shizuku UserService. Returns true when all required boost
     * steps succeeded. Never throws.
     */
    suspend fun applyBoost(enableFixedPerf: Boolean): Boolean = actionMutex.withLock {
        withContext(Dispatchers.IO) {
            val packageName = appContext.packageName
            var fixedActive = _state.value.fixedPerfActive

            // If fixed-performance mode was previously enabled and the caller now wants it off,
            // restore normal scaling before re-applying the remaining boost steps.
            if (!enableFixedPerf && fixedActive) {
                val releaseJson = parseJson(
                    callService<String?>(null) { it.releaseServerBoost(packageName) },
                )
                val releaseOutcome = releaseJson?.optString("fixedPerf", "failed") ?: "failed"
                if (releaseOutcome == "disabled" || releaseOutcome == "unsupported") {
                    fixedActive = false
                }
            }

            val raw = callService<String?>(null) {
                it.applyServerBoost(packageName, enableFixedPerf)
            }
            if (raw == null) {
                markUnavailable()
                return@withContext false
            }

            val json = parseJson(raw)
            if (json == null) {
                _state.update {
                    it.copy(
                        availability = ShizukuAvailability.ERROR,
                        boostApplied = false,
                        lastActionSummary = "Shizuku 부스트 응답을 해석할 수 없습니다",
                    )
                }
                return@withContext false
            }

            val ok = json.optBoolean("ok", false)
            val fixedPerfOutcome = json.optString(
                "fixedPerf",
                if (enableFixedPerf) "failed" else "disabled",
            )
            if (fixedPerfOutcome == "applied") {
                fixedActive = true
            }
            val error = json.optString("error", "")
            val failedSteps = failedStepNames(json)

            _state.update { current ->
                val boostNow = ok || current.boostApplied
                val summary = when {
                    ok && fixedActive && enableFixedPerf ->
                        "Shizuku 터보 부스트 활성화 (고정 성능 모드 포함)"
                    ok && fixedActive && !enableFixedPerf ->
                        "Shizuku 부스트 활성화 (고정 성능 모드 해제 실패)"
                    ok -> "Shizuku 터보 부스트 활성화"
                    error.isNotBlank() -> "Shizuku 부스트 실패: $error"
                    failedSteps.isNotEmpty() -> "Shizuku 부스트 일부 단계 실패: $failedSteps"
                    else -> "Shizuku 부스트 일부 단계 실패"
                }
                current.copy(
                    availability = if (boostNow) {
                        ShizukuAvailability.BOOST_ACTIVE
                    } else {
                        ShizukuAvailability.READY
                    },
                    isBound = true,
                    boostApplied = boostNow,
                    fixedPerfActive = fixedActive,
                    lastActionSummary = summary,
                )
            }
            ok
        }
    }

    /**
     * Releases the boost and always asks the UserService to disable fixed-performance mode.
     * Never throws.
     */
    suspend fun releaseBoost() {
        actionMutex.withLock {
            withContext(Dispatchers.IO) {
                val packageName = appContext.packageName
                val raw = callService<String?>(null) { it.releaseServerBoost(packageName) }
                if (raw == null) {
                    markUnavailable()
                    return@withContext
                }

                val json = parseJson(raw)
                if (json == null) {
                    _state.update {
                        it.copy(
                            availability = ShizukuAvailability.ERROR,
                            lastActionSummary = "Shizuku 부스트 해제 응답을 해석할 수 없습니다",
                        )
                    }
                    return@withContext
                }

                val error = json.optString("error", "")
                val outcome = json.optString("fixedPerf", "failed")
                val restored = outcome == "disabled" || outcome == "unsupported"

                _state.update { current ->
                    val fixedStillActive = if (restored) false else current.fixedPerfActive
                    val releaseOk = restored || !current.fixedPerfActive
                    current.copy(
                        availability = ShizukuAvailability.READY,
                        isBound = true,
                        boostApplied = false,
                        fixedPerfActive = fixedStillActive,
                        lastActionSummary = when {
                            error.isNotBlank() -> "Shizuku 부스트 해제 실패: $error"
                            releaseOk && !fixedStillActive ->
                                "Shizuku 부스트 해제 완료 (전원 모드 복원)"
                            else -> "Shizuku 부스트 해제됨, 고정 성능 모드 복원 실패"
                        },
                    )
                }
            }
        }
    }

    /**
     * Stops cached background apps via `am kill-all` (as shell UID) and measures the available
     * RAM difference from /proc/meminfo. Returns reclaimed MB (>= 0), or 0 when unavailable.
     */
    suspend fun reclaimRamBeforeModelLoad(): Int = actionMutex.withLock {
        withContext(Dispatchers.IO) {
            val raw = callService<String?>(null) { it.reclaimBackgroundRam() }
            if (raw == null) {
                markUnavailable()
                return@withContext 0
            }

            val fields = parseFields(raw)
            val beforeKb = fields["before_kb"]?.toLongOrNull() ?: 0L
            val afterKb = fields["after_kb"]?.toLongOrNull() ?: 0L
            val reclaimedKb = fields["reclaimed_kb"]?.toLongOrNull()
                ?: (afterKb - beforeKb).coerceAtLeast(0L)
            val mb = (reclaimedKb.coerceAtLeast(0L) / 1024L)
                .coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt()

            _state.update { current ->
                current.copy(
                    isBound = true,
                    lastReclaimedMb = mb,
                    lastActionSummary = if (reclaimedKb > 0L) {
                        "백그라운드 RAM ${mb}MB 회수 (가용 ${afterKb / 1024L}MB)"
                    } else {
                        "회수 가능한 백그라운드 RAM 없음 (가용 ${afterKb / 1024L}MB)"
                    },
                )
            }
            mb
        }
    }

    /**
     * Best-effort scheduling optimization of this app process: higher priority (renice) and CPU
     * affinity derived from [bigCoreMask]. Unsupported or unprivileged operations are ignored by
     * the UserService and only reported through [ShizukuTurboState.lastActionSummary].
     */
    suspend fun optimizeOwnProcess(bigCoreMask: Long) {
        if (bigCoreMask <= 0L) {
            _state.update {
                it.copy(lastActionSummary = "Shizuku 프로세스 최적화 건너뜀: 유효하지 않은 CPU 마스크")
            }
            return
        }
        actionMutex.withLock {
            withContext(Dispatchers.IO) {
                val pid = Process.myPid()
                val maskHex = java.lang.Long.toHexString(bigCoreMask)
                val raw = callService<String?>(null) {
                    it.optimizeProcessScheduling(pid, maskHex, TURBO_NICE_VALUE)
                }
                if (raw == null) {
                    markUnavailable()
                    return@withContext
                }

                val json = parseJson(raw)
                if (json == null) {
                    _state.update {
                        it.copy(lastActionSummary = "Shizuku 프로세스 최적화 응답을 해석할 수 없습니다")
                    }
                    return@withContext
                }

                val reniceOk = json.optJSONObject("renice")?.optBoolean("ok", false) == true
                val affinityStatus = json.optJSONObject("affinity")
                    ?.optString("status", "failed")
                    ?: "failed"
                val affinityText = when (affinityStatus) {
                    "applied" -> "적용"
                    "unsupported" -> "미지원"
                    else -> "실패"
                }
                _state.update {
                    it.copy(
                        isBound = true,
                        lastActionSummary =
                            "프로세스 스케줄링 최적화: nice ${if (reniceOk) "적용" else "미적용"}, CPU 선호도 $affinityText",
                    )
                }
            }
        }
    }

    /**
     * Reads /proc/meminfo plus the first 20 lines of `dumpsys thermalservice` through the
     * UserService and returns the compact structured (JSON) summary. Also updates
     * [ShizukuTurboState.deepTelemetry]. Returns the previously cached value on failure.
     */
    suspend fun refreshDeepTelemetry(): String = actionMutex.withLock {
        withContext(Dispatchers.IO) {
            val raw = callService<String?>(null) { it.readDeepTelemetry() }
            if (raw == null) {
                markUnavailable()
                return@withContext _state.value.deepTelemetry
            }
            val json = parseJson(raw)
            if (json == null) {
                _state.update {
                    it.copy(lastActionSummary = "Shizuku 텔레메트리 응답을 해석할 수 없습니다")
                }
                return@withContext _state.value.deepTelemetry
            }
            _state.update { it.copy(isBound = true, deepTelemetry = raw) }
            raw
        }
    }

    // ---------------------------------------------------------------------------------------------
    // UserService binding
    // ---------------------------------------------------------------------------------------------

    private fun ensureInitialized() {
        if (!initialized) {
            initialize()
        }
    }

    private suspend fun ensureServiceBound(timeoutMs: Long = BIND_TIMEOUT_MS): IShizukuTurboService? {
        ensureInitialized()
        service?.let { existing ->
            if (isBinderAlive(existing)) return existing
        }
        return try {
            if (!Shizuku.pingBinder()) {
                invalidateConnectionState()
                refreshAvailability()
                return null
            }
            hasEverSeenBinder = true
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                refreshAvailability()
                return null
            }
            bindServiceAndWait(timeoutMs)
        } catch (t: Throwable) {
            logWarning("ensureServiceBound failed", t)
            null
        }
    }

    private suspend fun bindServiceAndWait(timeoutMs: Long): IShizukuTurboService? =
        bindMutex.withLock {
            service?.let { existing ->
                if (isBinderAlive(existing)) return@withLock existing
            }
            if (!Shizuku.pingBinder()) {
                invalidateConnectionState()
                return@withLock null
            }

            val waiter = CompletableDeferred<Boolean>()
            connectWaiter?.let { pending ->
                if (!pending.isCompleted) pending.complete(false)
            }
            connectWaiter = waiter
            try {
                Shizuku.bindUserService(userServiceArgs, serviceConnection)
                bindRequested = true
            } catch (t: Throwable) {
                logWarning("bindUserService failed", t)
                if (connectWaiter === waiter) connectWaiter = null
                if (!waiter.isCompleted) waiter.complete(false)
                return@withLock null
            }

            val connected = withTimeoutOrNull(timeoutMs) { waiter.await() } == true
            if (connectWaiter === waiter) connectWaiter = null
            if (!connected) {
                if (!waiter.isCompleted) waiter.complete(false)
                return@withLock null
            }
            service?.takeIf { isBinderAlive(it) }
        }

    /**
     * Invokes a UserService method, retrying once on the same proxy for transient binder errors
     * and dropping the connection if both attempts fail. Callers must run this on Dispatchers.IO.
     */
    private suspend fun <T> callService(
        fallback: T,
        call: (IShizukuTurboService) -> T,
    ): T {
        val boundService = ensureServiceBound() ?: return fallback
        return try {
            call(boundService)
        } catch (first: Throwable) {
            logWarning("UserService call failed, retrying once", first)
            try {
                call(boundService)
            } catch (second: Throwable) {
                logWarning("UserService call failed again", second)
                invalidateConnectionState()
                fallback
            }
        }
    }

    private fun isBinderAlive(service: IShizukuTurboService): Boolean = try {
        service.asBinder().pingBinder()
    } catch (_: Throwable) {
        false
    }

    private fun invalidateConnectionState() {
        service = null
        bindRequested = false
        val waiter = connectWaiter
        connectWaiter = null
        if (waiter != null && !waiter.isCompleted) {
            waiter.complete(false)
        }
    }

    private fun completeWaiter(connected: Boolean) {
        val waiter = connectWaiter
        connectWaiter = null
        if (waiter != null && !waiter.isCompleted) {
            waiter.complete(connected)
        }
    }

    /** Called when a bind that should have succeeded did not, or the service disappeared. */
    private fun markUnavailable() {
        refreshAvailability()
        _state.update { current ->
            when (current.availability) {
                ShizukuAvailability.READY, ShizukuAvailability.BOOST_ACTIVE -> current.copy(
                    availability = ShizukuAvailability.ERROR,
                    isBound = false,
                    boostApplied = false,
                    fixedPerfActive = false,
                    lastActionSummary = "Shizuku 사용자 서비스에 연결할 수 없습니다",
                )
                ShizukuAvailability.PERMISSION_REQUIRED ->
                    current.copy(lastActionSummary = "Shizuku 권한이 필요합니다")
                ShizukuAvailability.SERVICE_NOT_RUNNING ->
                    current.copy(lastActionSummary = "Shizuku 서비스가 실행 중이 아닙니다")
                ShizukuAvailability.NOT_INSTALLED ->
                    current.copy(lastActionSummary = "Shizuku 미연결 (선택 기능)")
                ShizukuAvailability.ERROR -> current
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private fun isShizukuManagerInstalled(): Boolean {
        for (packageName in SHIZUKU_MANAGER_PACKAGES) {
            try {
                appContext.packageManager.getPackageInfo(packageName, 0)
                return true
            } catch (_: Throwable) {
                // NameNotFoundException, or hidden by package-visibility rules on Android 11+.
            }
        }
        return false
    }

    private fun parseJson(raw: String?): JSONObject? = try {
        if (raw.isNullOrBlank()) null else JSONObject(raw)
    } catch (_: Throwable) {
        null
    }

    private fun parseFields(raw: String): Map<String, String> {
        val fields = HashMap<String, String>()
        for (part in raw.split(';')) {
            val separator = part.indexOf('=')
            if (separator > 0) {
                fields[part.substring(0, separator).trim()] = part.substring(separator + 1).trim()
            }
        }
        return fields
    }

    private fun failedStepNames(json: JSONObject): String {
        val steps = json.optJSONArray("steps") ?: return ""
        val failed = ArrayList<String>()
        for (index in 0 until steps.length()) {
            val step = steps.optJSONObject(index) ?: continue
            val stepOk = step.optBoolean("stepOk", step.optBoolean("ok", false))
            if (!stepOk) {
                val name = step.optString("step", "")
                if (name.isNotBlank()) failed.add(name)
            }
        }
        return failed.joinToString(",")
    }

    private fun logWarning(message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) {
            try {
                if (throwable != null) {
                    Log.w(TAG, message, throwable)
                } else {
                    Log.w(TAG, message)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun safeMessage(throwable: Throwable): String {
        val message = throwable.message
        return if (message.isNullOrBlank()) {
            throwable.javaClass.simpleName
        } else {
            message.take(120)
        }
    }

    private companion object {
        private const val TAG = "ShizukuTurboManager"
        private const val PERMISSION_REQUEST_CODE = 4817
        private const val BIND_TIMEOUT_MS = 6_000L

        /** Negative nice is only possible when Shizuku runs as root; otherwise reported as unapplied. */
        private const val TURBO_NICE_VALUE = -5

        private val SHIZUKU_MANAGER_PACKAGES = listOf(
            "moe.shizuku.privileged.api",
            "moe.shizuku.manager",
        )
    }
}
