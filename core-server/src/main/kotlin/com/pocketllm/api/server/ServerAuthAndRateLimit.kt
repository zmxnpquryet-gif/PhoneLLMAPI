package com.pocketllm.api.server

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * API key authentication helpers for the embedded HTTP server.
 */
object ApiKeyAuthenticator {
    private const val BEARER_PREFIX = "Bearer "

    /**
     * Extracts a candidate API token from the request headers.
     *
     * Preference order:
     *  1. `Authorization: Bearer <token>` (scheme matched case-insensitively)
     *  2. `X-API-Key: <token>`
     *
     * Returns `null` when neither header carries a non-blank token.
     */
    fun extractToken(authHeader: String?, xApiKeyHeader: String?): String? {
        extractBearerToken(authHeader)?.let { return it }
        return xApiKeyHeader?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Decides whether a request is authorized under [config].
     *
     * When authentication is disabled every request is allowed. When it is
     * enabled an empty key set denies everything. The candidate token is
     * compared against *every* configured key using a constant-time byte
     * comparison; no key is skipped after an earlier match so the work done
     * does not depend on which key (or how many keys) matched.
     */
    fun isAuthorized(authHeader: String?, xApiKeyHeader: String?, config: ServerConfig): Boolean {
        if (!config.requireAuth) return true
        if (config.apiKeys.isEmpty()) return false
        val candidate = extractToken(authHeader, xApiKeyHeader) ?: return false
        val candidateBytes = candidate.toByteArray(StandardCharsets.UTF_8)
        var matched = false
        for (key in config.apiKeys) {
            val keyBytes = key.toByteArray(StandardCharsets.UTF_8)
            // Boolean.or is a non-short-circuiting infix call: MessageDigest.isEqual
            // is evaluated for every configured key before the result is combined.
            matched = matched or MessageDigest.isEqual(candidateBytes, keyBytes)
        }
        return matched
    }

    private fun extractBearerToken(authHeader: String?): String? {
        val raw = authHeader?.trim() ?: return null
        if (raw.length <= BEARER_PREFIX.length) return null
        if (!raw.regionMatches(0, BEARER_PREFIX, 0, BEARER_PREFIX.length, ignoreCase = true)) return null
        return raw.substring(BEARER_PREFIX.length).trim().takeIf { it.isNotEmpty() }
    }
}

/** Result of a single rate-limit check. */
data class RateLimitResult(
    val allowed: Boolean,
    val remaining: Int,
    val retryAfterSeconds: Int,
)

/**
 * Thread-safe per-client token-bucket rate limiter.
 *
 * Each client gets a bucket holding at most [rpmProvider] tokens, refilled
 * linearly over 60 seconds. A check consumes one token when available. When
 * the configured RPM is non-positive, rate limiting is disabled and every
 * check is allowed.
 *
 * Stale buckets (untouched for more than [STALE_BUCKET_MS]) are pruned
 * periodically so the number of tracked clients stays bounded.
 */
class ClientRateLimiter(private val rpmProvider: () -> Int) {

    private class Bucket(
        var tokens: Double,
        var lastRefillMs: Long,
        @Volatile var lastAccessMs: Long,
    )

    private val buckets = ConcurrentHashMap<String, Bucket>()
    private val lastPruneAtMs = AtomicLong(0L)

    /**
     * Consumes a token for [clientId] if one is available.
     *
     * @param clientId identifier of the client (for example its remote IP).
     * @param nowMs current timestamp in milliseconds; injectable for tests.
     */
    fun check(clientId: String, nowMs: Long = System.currentTimeMillis()): RateLimitResult {
        val rpm = rpmProvider()
        if (rpm <= 0) {
            return RateLimitResult(allowed = true, remaining = Int.MAX_VALUE, retryAfterSeconds = 0)
        }

        val capacity = rpm.toDouble()
        val bucket = buckets.computeIfAbsent(clientId) { Bucket(capacity, nowMs, nowMs) }
        maybePrune(nowMs)

        val result = synchronized(bucket) {
            val elapsed = max(0L, nowMs - bucket.lastRefillMs).toDouble()
            if (elapsed > 0.0) {
                val refilled = bucket.tokens + elapsed * (rpm.toDouble() / WINDOW_MS)
                bucket.tokens = min(capacity, refilled)
                bucket.lastRefillMs = nowMs
            } else {
                // Capacity may have changed since the bucket was created.
                bucket.tokens = min(capacity, bucket.tokens)
            }
            bucket.lastAccessMs = nowMs

            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0
                RateLimitResult(
                    allowed = true,
                    remaining = floor(bucket.tokens.coerceAtLeast(0.0)).toInt(),
                    retryAfterSeconds = 0,
                )
            } else {
                val missing = 1.0 - bucket.tokens
                val retryAfterMs = missing * WINDOW_MS / rpm.toDouble()
                RateLimitResult(
                    allowed = false,
                    remaining = 0,
                    retryAfterSeconds = max(1, ceil(retryAfterMs / 1000.0).toInt()),
                )
            }
        }
        return result
    }

    private fun maybePrune(nowMs: Long) {
        val previous = lastPruneAtMs.get()
        val due = nowMs - previous >= PRUNE_INTERVAL_MS || nowMs < previous
        if (!due || !lastPruneAtMs.compareAndSet(previous, nowMs)) return
        for ((key, bucket) in buckets) {
            if (nowMs - bucket.lastAccessMs > STALE_BUCKET_MS) {
                buckets.remove(key, bucket)
            }
        }
    }

    private companion object {
        /** Length of the refill window: tokens are measured per minute. */
        const val WINDOW_MS = 60_000.0
        /** Buckets untouched for longer than this are eligible for pruning. */
        const val STALE_BUCKET_MS = 10 * 60_000L
        /** Minimum time between pruning sweeps. */
        const val PRUNE_INTERVAL_MS = 60_000L
    }
}
