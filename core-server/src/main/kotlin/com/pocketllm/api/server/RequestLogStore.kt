package com.pocketllm.api.server

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/** One completed (or failed) request handled by the embedded server. */
data class ApiRequestLog(
    val id: String,
    val timestampMs: Long,
    val method: String,
    val path: String,
    val clientIp: String,
    val model: String? = null,
    val statusCode: Int,
    val latencyMs: Long,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val tokensPerSecond: Double = 0.0,
    val kvReusedTokens: Int = 0,
    val isStreaming: Boolean = false,
    val errorMessage: String? = null,
)

/** Aggregated live counters derived from every recorded request. */
data class ServerLiveMetrics(
    val totalRequests: Long = 0L,
    val failedRequests: Long = 0L,
    val totalPromptTokens: Long = 0L,
    val totalCompletionTokens: Long = 0L,
    val lastTokensPerSecond: Double = 0.0,
    val peakTokensPerSecond: Double = 0.0,
    val totalKvReusedTokens: Long = 0L,
)

/**
 * Thread-safe, in-memory ring buffer of recent API requests plus live
 * aggregate metrics.
 *
 * [logs] holds at most [capacity] entries, newest first. [metrics] accumulates
 * totals since construction or the last [clear]. Both are exposed as
 * [StateFlow]s so UI layers can collect them directly.
 */
class RequestLogStore(private val capacity: Int = 200) {

    private val effectiveCapacity: Int = capacity.coerceAtLeast(1)
    private val lock = Any()
    private val buffer = ArrayDeque<ApiRequestLog>(effectiveCapacity)

    private val _logs = MutableStateFlow<List<ApiRequestLog>>(emptyList())
    val logs: StateFlow<List<ApiRequestLog>> = _logs.asStateFlow()

    private val _metrics = MutableStateFlow(ServerLiveMetrics())
    val metrics: StateFlow<ServerLiveMetrics> = _metrics.asStateFlow()

    /** Adds [entry] as the newest log line and updates the aggregate metrics. */
    fun record(entry: ApiRequestLog) {
        synchronized(lock) {
            buffer.addFirst(entry)
            while (buffer.size > effectiveCapacity) {
                buffer.removeLast()
            }
            _logs.value = buffer.toList()

            val previous = _metrics.value
            val failed = entry.statusCode >= 400 || entry.errorMessage != null
            _metrics.value = previous.copy(
                totalRequests = previous.totalRequests + 1L,
                failedRequests = previous.failedRequests + if (failed) 1L else 0L,
                totalPromptTokens = previous.totalPromptTokens + entry.promptTokens.coerceAtLeast(0),
                totalCompletionTokens = previous.totalCompletionTokens + entry.completionTokens.coerceAtLeast(0),
                lastTokensPerSecond = entry.tokensPerSecond,
                peakTokensPerSecond = maxOf(previous.peakTokensPerSecond, entry.tokensPerSecond),
                totalKvReusedTokens = previous.totalKvReusedTokens + entry.kvReusedTokens.coerceAtLeast(0),
            )
        }
    }

    /** Drops all buffered logs and resets the live metrics. */
    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _logs.value = emptyList()
            _metrics.value = ServerLiveMetrics()
        }
    }
}
