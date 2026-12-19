package com.pocketllm.api.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * Shared JSON configuration for every wire protocol implemented by `:core-protocol`.
 *
 * The configuration is intentionally permissive on the decoding side so that both Ollama and
 * OpenAI-compatible clients can send payloads with extra vendor fields, and strict enough on the
 * encoding side to always emit defaults and never emit `null` values (many proxies reject them).
 */
@OptIn(ExperimentalSerializationApi::class)
object ProtocolJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        isLenient = true
    }
}
