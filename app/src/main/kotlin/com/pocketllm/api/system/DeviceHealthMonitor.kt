package com.pocketllm.api.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import com.pocketllm.api.R
import com.pocketllm.api.server.DeviceGuardDecision
import com.pocketllm.api.server.DeviceGuardProvider
import com.pocketllm.api.system.AppLocaleManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Point-in-time health reading of the device plus the thread budget the server
 * should use for the next request.
 *
 * @property batteryPercent battery state of charge in percent, `100` when unknown.
 * @property isCharging whether the battery is charging or full.
 * @property batteryTempC battery temperature in degrees Celsius, `30f` when unknown.
 * @property thermalStatus raw [PowerManager.currentThermalStatus] value (`0` below API 29).
 * @property thermalLabel localized label derived from the effective thermal level.
 * @property thermalHeadroom [PowerManager.getThermalHeadroom] forecast (0..1+), or `NaN`
 *   when the platform cannot provide it. Values near `1.0` mean throttling is imminent.
 * @property totalRamBytes total device RAM in bytes (`0` when unknown).
 * @property availableRamBytes currently available RAM in bytes (`0` when unknown).
 * @property lowMemory whether the platform reports memory pressure (or RAM is critically low).
 * @property recommendedDecodeThreads thread budget for autoregressive token decode.
 * @property recommendedPrefillThreads thread budget for prompt prefill batching.
 * @property guardAllowed whether [DeviceHealthMonitor.evaluate] would allow new work.
 * @property guardReason human-readable rejection reason when [guardAllowed] is false.
 */
data class DeviceHealthSnapshot(
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val batteryTempC: Float = 30f,
    val thermalStatus: Int = 0,
    val thermalLabel: String = "Normal",
    val thermalHeadroom: Float = Float.NaN,
    val totalRamBytes: Long = 0L,
    val availableRamBytes: Long = 0L,
    val lowMemory: Boolean = false,
    val recommendedDecodeThreads: Int = 4,
    val recommendedPrefillThreads: Int = 6,
    val guardAllowed: Boolean = true,
    val guardReason: String? = null,
)

/**
 * Policy used by [DeviceHealthMonitor] when admitting work and scaling thread counts.
 *
 * @property enableBatteryGuard reject work when the battery is below [minBatteryPercent]
 *   and not charging (unless [allowWhileCharging] is false, in which case charging does
 *   not override the battery rule).
 * @property minBatteryPercent minimum acceptable battery percentage.
 * @property allowWhileCharging let charging bypass the low-battery guard.
 * @property enableThermalGuard reject work on critical thermal status or when
 *   [DeviceHealthSnapshot.batteryTempC] reaches [maxBatteryTempC].
 * @property maxBatteryTempC maximum acceptable battery temperature in Celsius.
 * @property enableAdaptiveThreads scale the thread budget down as the device heats up.
 */
data class GuardPolicy(
    val enableBatteryGuard: Boolean = true,
    val minBatteryPercent: Int = 15,
    val allowWhileCharging: Boolean = true,
    val enableThermalGuard: Boolean = true,
    val maxBatteryTempC: Float = 45.0f,
    val enableAdaptiveThreads: Boolean = true,
)

/**
 * Monitors battery, thermal, memory and CPU topology and implements the server's
 * [DeviceGuardProvider].
 *
 * Thermal-adaptive thread budget derived from [CpuTopology]:
 *
 *  * normal / light (`headroom < 0.75` and thermal status below MODERATE): full budget,
 *  * moderate (`THERMAL_STATUS_MODERATE` or `headroom >= 0.80`): decode threads minus 1
 *    (minimum 2), prefill threads minus 2 (minimum 2),
 *  * severe (`THERMAL_STATUS_SEVERE` or `headroom >= 0.92`): 2 decode / 2 prefill,
 *  * critical or emergency (`>= THERMAL_STATUS_CRITICAL` or
 *    `batteryTempC >= maxBatteryTempC`): 2 / 2 and work is rejected with HTTP 503 and
 *    `retryAfterSeconds = 20`.
 *
 * `getThermalHeadroom` is rate-limited ([HEADROOM_MIN_INTERVAL_MS]) because it is a
 * relatively expensive call; all other reads use cheap sticky broadcasts / binder
 * calls. Public methods are thread-safe and non-suspending.
 */
class DeviceHealthMonitor(
    context: Context,
    val topology: CpuTopology = CpuTopologyDetector.detect(),
    initialPolicy: GuardPolicy = GuardPolicy(),
) : DeviceGuardProvider {

    private val appContext: Context = context.applicationContext

    private val powerManager: PowerManager? = runCatching {
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }.getOrNull()

    private val batteryManager: BatteryManager? = runCatching {
        appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    }.getOrNull()

    private val activityManager: ActivityManager? = runCatching {
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    }.getOrNull()

    @Volatile
    private var policy: GuardPolicy = initialPolicy

    /** Current guard policy. */
    val currentPolicy: GuardPolicy
        get() = policy

    private val _snapshot = MutableStateFlow(
        DeviceHealthSnapshot(
            recommendedDecodeThreads = topology.recommendedDecodeThreads,
            recommendedPrefillThreads = topology.recommendedPrefillThreads,
        ),
    )

    /** Latest health reading; updated on every [refresh] / [evaluate] / policy change. */
    val snapshot: StateFlow<DeviceHealthSnapshot> = _snapshot.asStateFlow()

    private var headroomCallRecorded = false
    private var lastHeadroomCallElapsedMs = 0L
    private var cachedHeadroom: Float = Float.NaN

    init {
        refresh()
    }

    /**
     * Performs a fresh sensor read, recomputes thread budgets and the guard decision,
     * publishes the new snapshot and returns it.
     */
    @Synchronized
    fun refresh(): DeviceHealthSnapshot {
        val battery = readBattery()
        val thermalStatus = readThermalStatus()
        val headroom = readThermalHeadroom()
        val memory = readMemory()

        val effectiveThermal = maxOf(thermalStatus, thermalLevelFromHeadroom(headroom))
        val (decodeThreads, prefillThreads) = computeThreadBudget(
            effectiveThermal = effectiveThermal,
            headroom = headroom,
            batteryTempC = battery.temperatureC,
            policy = policy,
        )

        val preliminary = DeviceHealthSnapshot(
            batteryPercent = battery.percent,
            isCharging = battery.charging,
            batteryTempC = battery.temperatureC,
            thermalStatus = thermalStatus,
            thermalLabel = thermalLabel(effectiveThermal),
            thermalHeadroom = headroom,
            totalRamBytes = memory.totalBytes,
            availableRamBytes = memory.availableBytes,
            lowMemory = memory.lowMemory,
            recommendedDecodeThreads = decodeThreads,
            recommendedPrefillThreads = prefillThreads,
            guardAllowed = true,
            guardReason = null,
        )
        val decision = computeDecision(preliminary, policy)
        val result = preliminary.copy(
            guardAllowed = decision is DeviceGuardDecision.Allowed,
            guardReason = (decision as? DeviceGuardDecision.Rejected)?.reason,
        )
        _snapshot.value = result
        return result
    }

    /** Replaces the guard policy and immediately refreshes the snapshot. */
    @Synchronized
    fun updatePolicy(policy: GuardPolicy) {
        this.policy = policy
        refresh()
    }

    /**
     * Refreshes the sensors and decides whether the device may accept new work.
     * Never throws; unreadable sensors fall back to permissive values.
     */
    @Synchronized
    override fun evaluate(): DeviceGuardDecision {
        val current = refresh()
        return computeDecision(current, policy)
    }

    private fun computeDecision(snapshot: DeviceHealthSnapshot, policy: GuardPolicy): DeviceGuardDecision {
        if (policy.enableThermalGuard) {
            val criticalThermal = snapshot.thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL
            val overTemperature = snapshot.batteryTempC >= policy.maxBatteryTempC
            if (criticalThermal || overTemperature) {
                return DeviceGuardDecision.Rejected(
                    reason = lstr(R.string.guard_overheat, snapshot.batteryTempC),
                    retryAfterSeconds = 20,
                    statusCode = 503,
                )
            }
        }
        if (policy.enableBatteryGuard) {
            val chargingOverrides = policy.allowWhileCharging && snapshot.isCharging
            if (!chargingOverrides && snapshot.batteryPercent < policy.minBatteryPercent) {
                return DeviceGuardDecision.Rejected(
                    reason = lstr(R.string.guard_low_battery, snapshot.batteryPercent),
                    retryAfterSeconds = 60,
                    statusCode = 503,
                )
            }
        }
        return DeviceGuardDecision.Allowed
    }

    private fun computeThreadBudget(
        effectiveThermal: Int,
        headroom: Float,
        batteryTempC: Float,
        policy: GuardPolicy,
    ): Pair<Int, Int> {
        val baseDecode = topology.recommendedDecodeThreads
        val basePrefill = topology.recommendedPrefillThreads
        if (!policy.enableAdaptiveThreads) return baseDecode to basePrefill

        val critical = effectiveThermal >= PowerManager.THERMAL_STATUS_CRITICAL ||
            batteryTempC >= policy.maxBatteryTempC
        if (critical) return 2 to 2

        val severe = effectiveThermal >= PowerManager.THERMAL_STATUS_SEVERE ||
            (!headroom.isNaN() && headroom >= SEVERE_HEADROOM)
        if (severe) return 2 to 2

        val moderate = effectiveThermal >= PowerManager.THERMAL_STATUS_MODERATE ||
            (!headroom.isNaN() && headroom >= MODERATE_HEADROOM)
        if (moderate) {
            return (baseDecode - 1).coerceAtLeast(2) to (basePrefill - 2).coerceAtLeast(2)
        }
        return baseDecode to basePrefill
    }

    private fun thermalLevelFromHeadroom(headroom: Float): Int {
        if (headroom.isNaN()) return PowerManager.THERMAL_STATUS_NONE
        return when {
            headroom >= SEVERE_HEADROOM -> PowerManager.THERMAL_STATUS_SEVERE
            headroom >= MODERATE_HEADROOM -> PowerManager.THERMAL_STATUS_MODERATE
            headroom >= LIGHT_HEADROOM -> PowerManager.THERMAL_STATUS_LIGHT
            else -> PowerManager.THERMAL_STATUS_NONE
        }
    }

    private fun thermalLabel(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> lstr(R.string.thermal_none)
        PowerManager.THERMAL_STATUS_LIGHT -> lstr(R.string.thermal_light)
        PowerManager.THERMAL_STATUS_MODERATE -> lstr(R.string.thermal_moderate)
        PowerManager.THERMAL_STATUS_SEVERE -> lstr(R.string.thermal_severe)
        PowerManager.THERMAL_STATUS_CRITICAL -> lstr(R.string.thermal_critical)
        PowerManager.THERMAL_STATUS_EMERGENCY -> lstr(R.string.thermal_emergency)
        PowerManager.THERMAL_STATUS_SHUTDOWN -> lstr(R.string.thermal_shutdown)
        else -> lstr(R.string.thermal_none)
    }

    /** Resolves a localized string in the currently selected app language. */
    private fun lstr(@StringRes id: Int, vararg args: Any): String =
        AppLocaleManager.localizedContext(appContext).getString(id, *args)

    private fun readThermalStatus(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return PowerManager.THERMAL_STATUS_NONE
        }
        return try {
            powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        } catch (t: Throwable) {
            Log.w(TAG, "Reading currentThermalStatus failed", t)
            PowerManager.THERMAL_STATUS_NONE
        }
    }

    private fun readThermalHeadroom(): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Float.NaN

        val nowElapsed = SystemClock.elapsedRealtime()
        if (headroomCallRecorded && nowElapsed - lastHeadroomCallElapsedMs < HEADROOM_MIN_INTERVAL_MS) {
            return cachedHeadroom
        }
        val value = try {
            powerManager?.getThermalHeadroom(HEADROOM_FORECAST_SECONDS) ?: Float.NaN
        } catch (t: Throwable) {
            Log.w(TAG, "getThermalHeadroom failed", t)
            Float.NaN
        }
        cachedHeadroom = value
        lastHeadroomCallElapsedMs = nowElapsed
        headroomCallRecorded = true
        return value
    }

    @Suppress("UnspecifiedRegisterReceiverFlag")
    private fun readBattery(): BatteryReading {
        // BatteryManager broadcasts are sticky; a null receiver reads the cached
        // intent without registering a long-lived BroadcastReceiver.
        val intent: Intent? = try {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (t: Throwable) {
            Log.w(TAG, "Reading sticky battery intent failed", t)
            null
        }

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percentFromIntent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val percent = if (percentFromIntent >= 0) {
            percentFromIntent.coerceIn(0, 100)
        } else {
            val fromProperty = try {
                batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            } catch (t: Throwable) {
                -1
            }
            if (fromProperty in 0..100) fromProperty else 100
        }

        val rawTemperature = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val temperatureC = if (rawTemperature == Int.MIN_VALUE) 30f else rawTemperature / 10f

        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val chargingFromStatus = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val charging = chargingFromStatus || try {
            batteryManager?.isCharging == true
        } catch (t: Throwable) {
            false
        }

        return BatteryReading(
            percent = percent,
            charging = charging,
            temperatureC = temperatureC,
        )
    }

    private fun readMemory(): MemoryReading {
        val manager = activityManager ?: return MemoryReading(0L, 0L, false)
        return try {
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            val total = info.totalMem.coerceAtLeast(0L)
            val available = info.availMem.coerceAtLeast(0L)
            val low = info.lowMemory || available < LOW_MEMORY_ABSOLUTE_BYTES
            MemoryReading(total, available, low)
        } catch (t: Throwable) {
            Log.w(TAG, "Reading memory info failed", t)
            MemoryReading(0L, 0L, false)
        }
    }

    private data class BatteryReading(
        val percent: Int,
        val charging: Boolean,
        val temperatureC: Float,
    )

    private data class MemoryReading(
        val totalBytes: Long,
        val availableBytes: Long,
        val lowMemory: Boolean,
    )

    private companion object {
        const val TAG = "PocketLLM.DeviceHealth"

        const val HEADROOM_FORECAST_SECONDS = 10
        const val HEADROOM_MIN_INTERVAL_MS = 5_000L

        const val LIGHT_HEADROOM = 0.75f
        const val MODERATE_HEADROOM = 0.80f
        const val SEVERE_HEADROOM = 0.92f

        const val LOW_MEMORY_ABSOLUTE_BYTES = 256L * 1024L * 1024L
    }
}
