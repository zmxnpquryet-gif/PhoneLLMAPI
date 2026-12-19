package com.pocketllm.api.server

/**
 * Runtime configuration for the embedded PocketLLM HTTP server.
 *
 * The defaults intentionally mirror the Ollama HTTP API defaults (port 11434,
 * no authentication required, wildcard CORS) so that existing clients can talk
 * to the server without extra configuration.
 */
data class ServerConfig(
    val host: String = "0.0.0.0",
    val port: Int = 11434,
    val requireAuth: Boolean = false,
    val apiKeys: Set<String> = emptySet(),
    val corsAllowedOrigins: List<String> = listOf("*"),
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
