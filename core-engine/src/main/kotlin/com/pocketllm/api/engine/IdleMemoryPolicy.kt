package com.pocketllm.api.engine

/** ActivityManager.MemoryInfo in bytes. Zero sizes mean unknown. */
data class MemoryReading(
    val totalBytes: Long = 0,
    val availableBytes: Long = 0,
    val lowMemory: Boolean = false,
    val thresholdBytes: Long = 0,
)

internal enum class MemoryAction { KEEP, RELEASE_CONTEXT, UNLOAD_MODEL }

/** One loaded model's pressure history, guarded by ModelLifecycleManager's state lock. */
internal class IdleMemoryPolicy(info: LoadedModelInfo, nowMs: Long) {
    private var budget = RamBudgetAdvisor.estimateLoaded(info.descriptor, info.config, info.nativeMetadata)
    private var idleSince = nowMs
    private var releasedAt: Long? = null
    private var recreatedAt: Long? = null
    private var pressureUntil: Long? = null
    private var criticalUntil: Long? = null
    private var tight = false

    fun onTrim(now: Long, critical: Boolean) {
        pressureUntil = now + TRIM_TTL_MS
        if (critical) criticalUntil = pressureUntil
    }

    fun onIdle(now: Long, ready: Boolean, info: LoadedModelInfo) {
        idleSince = now
        if (ready && releasedAt != null) {
            budget = RamBudgetAdvisor.estimateLoaded(info.descriptor, info.config, info.nativeMetadata)
            recreatedAt = now
            releasedAt = null
        }
    }

    fun onReleased(now: Long) {
        releasedAt = now
        // Escalation requires fresh evidence after reclaim, never the same trim event.
        pressureUntil = null
        criticalUntil = null
    }

    fun decide(now: Long, memory: MemoryReading, ready: Boolean, pinned: Boolean): MemoryAction {
        val available = memory.availableBytes
        val floor = maxOf(memory.thresholdBytes, memory.totalBytes / 25)
        val critical = memory.lowMemory || (available > 0 && available <= memory.thresholdBytes)
        if (!ready) {
            val released = releasedAt ?: return MemoryAction.KEEP
            return if (!pinned && critical && now - released >= RECHECK_MS) {
                MemoryAction.UNLOAD_MODEL
            } else {
                MemoryAction.KEEP
            }
        }

        // Available memory already excludes resident pages. Use the estimated KV + workspace
        // as headroom above Android's low-memory floor, bounded for very large contexts.
        if (available > 0 && memory.totalBytes > 0) {
            val reserve = minOf(
                memory.totalBytes / 12.0,
                budget.kvCacheBytes.toDouble() + budget.runtimeOverheadBytes,
            )
            val margin = if (tight) reserve * 1.5 else reserve
            tight = available < floor + margin
        } else {
            tight = false
        }
        val urgent = critical || criticalUntil?.let { now < it } == true
        if (!urgent && !tight && pressureUntil?.let { now < it } != true) return MemoryAction.KEEP
        if (!urgent && now - idleSince < IDLE_MS) return MemoryAction.KEEP
        val cooldown = if (urgent) RECHECK_MS else COOLDOWN_MS
        if (recreatedAt?.let { now - it < cooldown } == true) return MemoryAction.KEEP
        return MemoryAction.RELEASE_CONTEXT
    }

    companion object {
        const val RECHECK_MS = 15_000L
        private const val IDLE_MS = 30_000L
        private const val COOLDOWN_MS = 90_000L
        private const val TRIM_TTL_MS = 60_000L
    }
}
