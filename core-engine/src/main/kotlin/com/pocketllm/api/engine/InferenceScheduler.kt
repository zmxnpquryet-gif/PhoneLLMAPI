package com.pocketllm.api.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Point-in-time view of the scheduler.
 *
 * [totalCompleted] counts calls whose block returned normally, [totalCancelled] counts callers
 * cancelled while queued or while holding the slot, and [totalRejected] counts callers rejected
 * before running (queue full or queue wait timeout). A block that throws a regular exception
 * releases all counters without being counted as completed.
 */
data class SchedulerSnapshot(
    val activeCount: Int = 0,
    val queuedCount: Int = 0,
    val totalCompleted: Long = 0L,
    val totalCancelled: Long = 0L,
    val totalRejected: Long = 0L,
)

/**
 * Serializes access to the single hardware decode slot of a phone.
 *
 * The scheduler combines three defenses:
 *  - an atomic waiting counter with an early rejection check, so a flood of HTTP requests cannot
 *    create unbounded suspended coroutines;
 *  - a [Mutex] held for the whole inference (or stream) lifetime, and
 *  - a queue timeout, so a request that never gets its turn fails cleanly instead of hanging.
 */
class InferenceScheduler(
    maxQueueSize: Int = 8,
    queueTimeoutMs: Long = 60_000L,
) {
    @Volatile
    private var maxQueueSize: Int = maxQueueSize.coerceAtLeast(0)

    @Volatile
    private var queueTimeoutMs: Long = queueTimeoutMs.coerceAtLeast(0L)

    private val slotMutex = Mutex()

    private val waitingCounter = AtomicInteger(0)

    private val activeCounter = AtomicInteger(0)

    private val _snapshot = MutableStateFlow(SchedulerSnapshot())

    /** Observable counters for the UI and diagnostics. */
    val snapshot: StateFlow<SchedulerSnapshot> = _snapshot.asStateFlow()

    /** Updates the admission limits for subsequent calls. In-flight calls keep their original wait. */
    fun updateLimits(maxQueueSize: Int, queueTimeoutMs: Long) {
        this.maxQueueSize = maxQueueSize.coerceAtLeast(0)
        this.queueTimeoutMs = queueTimeoutMs.coerceAtLeast(0L)
    }

    /**
     * Runs [block] while holding the exclusive inference slot.
     *
     * If the caller is cancelled while [block] is running, [onCancelRunning] is invoked (for
     * example to abort native decoding), [SchedulerSnapshot.totalCancelled] is incremented and
     * the mutex is released in `finally`. Cancellation while still queued never invokes
     * [onCancelRunning] because nothing has started yet.
     *
     * @throws QueueFullException when the bounded waiting room is full.
     * @throws QueueTimeoutException when the slot could not be acquired in time.
     */
    suspend fun <T> withInferenceSlot(
        onCancelRunning: () -> Unit = {},
        block: suspend () -> T,
    ): T {
        val limit = maxQueueSize
        val ticket = waitingCounter.incrementAndGet()
        if (ticket > limit) {
            waitingCounter.decrementAndGet()
            refreshCounts()
            _snapshot.update { it.copy(totalRejected = it.totalRejected + 1) }
            throw QueueFullException(limit)
        }
        refreshCounts()

        var holdingSlot = false
        var queued = true
        var succeeded = false

        try {
            val timeoutMs = queueTimeoutMs
            if (timeoutMs <= 0L) {
                holdingSlot = slotMutex.tryLock()
            } else {
                withTimeoutOrNull(timeoutMs) {
                    slotMutex.lock()
                    holdingSlot = true
                }
            }

            if (!holdingSlot) {
                // The wait timed out (queued still true, so finally releases the waiting ticket).
                queued = false
                waitingCounter.decrementAndGet()
                refreshCounts()
                _snapshot.update { it.copy(totalRejected = it.totalRejected + 1) }
                throw QueueTimeoutException(timeoutMs)
            }

            // Queued -> active transition.
            queued = false
            waitingCounter.decrementAndGet()
            activeCounter.incrementAndGet()
            refreshCounts()

            val result = block()
            succeeded = true
            return result
        } catch (cancelled: CancellationException) {
            if (holdingSlot) {
                try {
                    onCancelRunning()
                } catch (_: Throwable) {
                    // Cancellation must always complete even if the abort hook misbehaves.
                }
            }
            _snapshot.update { it.copy(totalCancelled = it.totalCancelled + 1) }
            throw cancelled
        } finally {
            if (queued) {
                queued = false
                waitingCounter.decrementAndGet()
            }
            if (holdingSlot) {
                holdingSlot = false
                activeCounter.decrementAndGet()
                refreshCounts()
                slotMutex.unlock()
            } else if (!queued) {
                // Timeout / early paths already refreshed, but make the final counters authoritative.
                refreshCounts()
            }
            if (succeeded) {
                _snapshot.update { it.copy(totalCompleted = it.totalCompleted + 1) }
            }
        }
    }

    /**
     * Acquires the inference slot for the entire lifetime of the stream returned by [producer].
     *
     * No other generation can start until the returned flow completes, throws or its collector is
     * cancelled (client disconnect). On cancellation [onCancelRunning] is invoked before the slot
     * is released so the native decode loop can stop immediately.
     */
    fun <T> scheduleFlow(
        onCancelRunning: () -> Unit = {},
        producer: suspend () -> Flow<T>,
    ): Flow<T> = flow {
        withInferenceSlot(onCancelRunning) {
            emitAll(producer())
        }
    }

    /** Background maintenance never queues ahead of requests or changes request counters. */
    internal suspend fun ifIdle(block: suspend () -> Unit) {
        if (!slotMutex.tryLock()) return
        try {
            if (waitingCounter.get() == 0) block()
        } finally {
            slotMutex.unlock()
        }
    }

    private fun refreshCounts() {
        _snapshot.update { current ->
            current.copy(
                activeCount = activeCounter.get().coerceAtLeast(0),
                queuedCount = waitingCounter.get().coerceAtLeast(0),
            )
        }
    }
}
