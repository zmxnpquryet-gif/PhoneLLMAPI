package com.pocketllm.api.server

/**
 * Runtime configuration for the embedded PocketLLM HTTP server.
 *
 * The embedded connector serves HTTP on loopback only. Remote clients must use
 * an authenticated encrypted tunnel terminating on the device.
 */
data class ServerConfig(
    val host: String = "127.0.0.1",
    val port: Int = 11434,
    val requireAuth: Boolean = true,
    val apiKeys: Set<String> = emptySet(),
    val corsAllowedOrigins: List<String> = emptyList(),
    val allowOpenAiCompat: Boolean = true,
    val allowModelPull: Boolean = true,
    val maxQueueSize: Int = 8,
    val queueTimeoutMs: Long = 120_000L,
    val rateLimitRpm: Int = 120,
    val defaultKeepAliveMs: Long = 5L * 60_000L,
    val defaultThinkingEnabled: Boolean = false,
    val defaultThinkingBudgetTokens: Int = 1024,
    val serverVersion: String = "0.35.0-pocketllm",
)
