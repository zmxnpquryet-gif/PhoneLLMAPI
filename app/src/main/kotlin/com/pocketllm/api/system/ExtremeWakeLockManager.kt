package com.pocketllm.api.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.pocketllm.api.R
import com.pocketllm.api.system.AppLocaleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Snapshot of the wake-lock stack owned by [ExtremeWakeLockManager].
 *
 * @property cpuWakeLockHeld whether the partial CPU wake lock is currently held.
 * @property wifiLockHeld whether the low-latency / high-performance Wi-Fi lock is held.
 * @property multicastLockHeld whether the mDNS multicast lock is held.
 * @property batteryOptimizationIgnored whether the app is exempt from battery optimization.
 * @property acquireCount total number of successful lock-stack assertions, including
 *   explicit [ExtremeWakeLockManager.acquire] calls and watchdog renewals.
 * @property lastRenewedEpochMs wall-clock time of the last successful assertion, or `0`.
 * @property wifiLockModeLabel active Wi-Fi lock mode, or the localized "Inactive" label when the
 *   lock is off.
 */
data class WakeLockStatus(
    val cpuWakeLockHeld: Boolean = false,
    val wifiLockHeld: Boolean = false,
    val multicastLockHeld: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val acquireCount: Long = 0L,
    val lastRenewedEpochMs: Long = 0L,
    val wifiLockModeLabel: String = "Inactive",
)

/**
 * Holds the strongest practically obtainable wake-lock stack for a phone that acts
 * as a continuously available local LLM API server:
 *
 *  * a non-reference-counted [PowerManager.PARTIAL_WAKE_LOCK] so the CPU keeps
 *    serving requests while the screen is off,
 *  * a [WifiManager.WifiLock] using [WifiManager.WIFI_MODE_FULL_LOW_LATENCY] on
 *    API 29+ (or the legacy [WifiManager.WIFI_MODE_FULL_HIGH_PERF] fallback) so
 *    Wi-Fi does not power-save away while the screen is off,
 *  * an optional [WifiManager.MulticastLock] so mDNS discovery answers reliably.
 *
 * A watchdog re-asserts the locks every 15 minutes while the stack is active to
 * work around OEM firmware that silently drops locks. Every call into the
 * framework is defensive: a [SecurityException] or an OEM-specific failure only
 * shows up in [status] and never crashes the server.
 *
 * All public methods are thread-safe and non-suspending. Call [close] when the
 * owning component is destroyed for good; [release] alone stops the watchdog and
 * frees the underlying locks so the manager can be re-acquired later.
 */
@Suppress("DEPRECATION")
class ExtremeWakeLockManager(context: Context) {

    private val appContext: Context = context.applicationContext

    private val powerManager: PowerManager? = runCatching {
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }.getOrNull()

    private val wifiManager: WifiManager? = runCatching {
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }.getOrNull()

    /** Localized placeholder shown while the Wi-Fi lock is not held (resolved per call). */
    private fun wifiLockInactiveLabel(): String =
        AppLocaleManager.localizedContext(appContext).getString(R.string.wifi_lock_inactive)

    private val _status = MutableStateFlow(
        WakeLockStatus(batteryOptimizationIgnored = isIgnoringBatteryOptimizations()),
    )

    /** Current state of the wake-lock stack. */
    val status: StateFlow<WakeLockStatus> = _status.asStateFlow()

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var active = false
    private var wifiLockRequested = true
    private var multicastLockRequested = true
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var watchdogJob: Job? = null

    /**
     * Acquires the wake-lock stack and starts the watchdog.
     *
     * Calling this repeatedly while already active is safe: locks are
     * non-reference-counted, so the call simply re-asserts them and refreshes
     * [WakeLockStatus.lastRenewedEpochMs]. Passing `false` for a lock that is
     * currently held releases that lock and removes it from subsequent renewals.
     */
    fun acquire(enableWifiLock: Boolean = true, enableMulticastLock: Boolean = true) {
        synchronized(lock) {
            wifiLockRequested = enableWifiLock
            multicastLockRequested = enableMulticastLock
            active = true

            val cpuHeld = ensureCpuWakeLockLocked()
            val wifiHeld = if (enableWifiLock) {
                ensureWifiLockLocked()
            } else {
                releaseWifiLockLocked()
                false
            }
            val multicastHeld = if (enableMulticastLock) {
                ensureMulticastLockLocked()
            } else {
                releaseMulticastLockLocked()
                false
            }

            val previous = _status.value
            _status.value = previous.copy(
                cpuWakeLockHeld = cpuHeld,
                wifiLockHeld = wifiHeld,
                multicastLockHeld = multicastHeld,
                batteryOptimizationIgnored = isIgnoringBatteryOptimizations(),
                acquireCount = previous.acquireCount + if (cpuHeld) 1L else 0L,
                lastRenewedEpochMs = System.currentTimeMillis(),
                wifiLockModeLabel = if (wifiHeld) wifiLockModeLabel() else wifiLockInactiveLabel(),
            )
            ensureWatchdogLocked()
        }
    }

    /**
     * Re-asserts all requested locks when the stack is active. Does nothing when
     * the manager is not active. The watchdog calls this every 15 minutes; callers
     * may also call it from lifecycle callbacks as an extra safeguard.
     */
    fun renewIfHeld() {
        synchronized(lock) {
            if (!active) return

            val cpuHeld = ensureCpuWakeLockLocked()
            val wifiHeld = if (wifiLockRequested) ensureWifiLockLocked() else false
            val multicastHeld = if (multicastLockRequested) ensureMulticastLockLocked() else false

            val previous = _status.value
            _status.value = previous.copy(
                cpuWakeLockHeld = cpuHeld,
                wifiLockHeld = wifiHeld,
                multicastLockHeld = multicastHeld,
                batteryOptimizationIgnored = isIgnoringBatteryOptimizations(),
                acquireCount = previous.acquireCount + if (cpuHeld) 1L else 0L,
                lastRenewedEpochMs = System.currentTimeMillis(),
                wifiLockModeLabel = if (wifiHeld) wifiLockModeLabel() else wifiLockInactiveLabel(),
            )
        }
    }

    /** Stops the watchdog and releases every held lock. Safe to call repeatedly. */
    fun release() {
        synchronized(lock) {
            active = false
            watchdogJob?.cancel()
            watchdogJob = null

            releaseMulticastLockLocked()
            releaseWifiLockLocked()
            releaseCpuWakeLockLocked()

            val previous = _status.value
            _status.value = previous.copy(
                cpuWakeLockHeld = false,
                wifiLockHeld = false,
                multicastLockHeld = false,
                batteryOptimizationIgnored = isIgnoringBatteryOptimizations(),
                wifiLockModeLabel = wifiLockInactiveLabel(),
            )
        }
    }

    /** Whether the app currently ignores battery optimization (exempt from Doze). */
    fun isIgnoringBatteryOptimizations(): Boolean {
        val manager = powerManager ?: return false
        return try {
            manager.isIgnoringBatteryOptimizations(appContext.packageName)
        } catch (t: Throwable) {
            Log.w(TAG, "isIgnoringBatteryOptimizations failed", t)
            false
        }
    }

    /**
     * Re-reads current wake-lock and Doze exemption states from Android and publishes the fresh
     * snapshot to [status]. Safe to invoke on startup, Activity `ON_RESUME`, or periodic polls.
     */
    fun refreshStatus(): WakeLockStatus = synchronized(lock) {
        val cpuHeld = cpuWakeLock?.isHeld == true
        val wifiHeld = wifiLock?.isHeld == true
        val multicastHeld = multicastLock?.isHeld == true
        val updated = _status.value.copy(
            cpuWakeLockHeld = cpuHeld,
            wifiLockHeld = wifiHeld,
            multicastLockHeld = multicastHeld,
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(),
            wifiLockModeLabel = if (wifiHeld) wifiLockModeLabel() else wifiLockInactiveLabel(),
        )
        _status.value = updated
        updated
    }

    /**
     * Builds the intent that asks the user to exempt this app from battery
     * optimization. Callers should handle `ActivityNotFoundException` on OEM
     * builds that do not expose the direct request screen.
     */
    fun createIgnoreBatteryOptimizationIntent(): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${appContext.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** Permanently shuts the manager down: releases locks and cancels its scope. */
    fun close() {
        release()
        scope.cancel()
    }

    private fun ensureWatchdogLocked() {
        if (!active) return
        if (watchdogJob?.isActive == true) return

        watchdogJob = scope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                synchronized(lock) {
                    if (!active) return@launch
                }
                renewIfHeld()
            }
        }
    }

    private fun ensureCpuWakeLockLocked(): Boolean {
        val manager = powerManager ?: return false
        return try {
            val wakeLock = cpuWakeLock ?: manager
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, CPU_LOCK_TAG)
                .also {
                    it.setReferenceCounted(false)
                    cpuWakeLock = it
                }
            // acquire() is called on every renewal so a firmware-level drop is
            // re-asserted even if a previous acquire was silently lost.
            wakeLock.acquire()
            wakeLock.isHeld
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to acquire CPU wake lock", t)
            false
        }
    }

    private fun releaseCpuWakeLockLocked() {
        val wakeLock = cpuWakeLock ?: return
        try {
            if (wakeLock.isHeld) wakeLock.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to release CPU wake lock", t)
        }
    }

    private fun ensureWifiLockLocked(): Boolean {
        val manager = wifiManager ?: return false
        return try {
            val wifi = wifiLock ?: manager
                .createWifiLock(wifiLockModeForSdk(), WIFI_LOCK_TAG)
                .also {
                    it.setReferenceCounted(false)
                    wifiLock = it
                }
            wifi.acquire()
            wifi.isHeld
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to acquire Wi-Fi wake lock", t)
            false
        }
    }

    private fun releaseWifiLockLocked() {
        val wifi = wifiLock ?: return
        try {
            if (wifi.isHeld) wifi.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to release Wi-Fi wake lock", t)
        }
    }

    private fun ensureMulticastLockLocked(): Boolean {
        val manager = wifiManager ?: return false
        return try {
            val multicast = multicastLock ?: manager
                .createMulticastLock(MULTICAST_LOCK_TAG)
                .also {
                    it.setReferenceCounted(false)
                    multicastLock = it
                }
            multicast.acquire()
            multicast.isHeld
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to acquire mDNS multicast lock", t)
            false
        }
    }

    private fun releaseMulticastLockLocked() {
        val multicast = multicastLock ?: return
        try {
            if (multicast.isHeld) multicast.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to release mDNS multicast lock", t)
        }
    }

    private fun wifiLockModeForSdk(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }

    private fun wifiLockModeLabel(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "WIFI_MODE_FULL_LOW_LATENCY"
        } else {
            "WIFI_MODE_FULL_HIGH_PERF"
        }

    private companion object {
        const val TAG = "PocketLLM.WakeLock"
        const val CPU_LOCK_TAG = "PocketLLM:ServerCpuLock"
        const val WIFI_LOCK_TAG = "PocketLLM:ServerWifiLock"
        const val MULTICAST_LOCK_TAG = "PocketLLM:MdnsMulticastLock"
        const val WATCHDOG_INTERVAL_MS = 15L * 60L * 1000L
    }
}
