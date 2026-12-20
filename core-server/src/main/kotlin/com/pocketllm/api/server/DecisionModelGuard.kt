package com.pocketllm.api.server

import com.pocketllm.api.engine.ModelLifecycleManager
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import java.util.UUID

/**
 * Rejects text-generation endpoints when the requested model is a System One decision model.
 *
 * Decision models answer typed questions in one forward pass and cannot produce chat
 * completions. The caller must use `POST /v1/systemone` or `POST /api/systemone` instead.
 */
internal suspend fun ApplicationCall.rejectDecisionModelInChat(
    lifecycle: ModelLifecycleManager,
    modelId: String,
    logStore: RequestLogStore,
    path: String,
    isOpenAi: Boolean,
    startedMs: Long,
): Boolean {
    val descriptor = runCatching { lifecycle.findModel(modelId) }.getOrNull() ?: return false
    if (!descriptor.isDecisionModel) return false

    val message = "Model '${descriptor.id}' is a System One decision model and cannot be used " +
        "with chat/generate endpoints. Use POST /v1/systemone (or POST /api/systemone) instead."
    val clientIp = request.origin.remoteAddress
    if (isOpenAi) {
        respondOpenAiError(
            status = HttpStatusCode.BadRequest,
            message = message,
            type = "invalid_request_error",
            code = "decision_model_chat_unsupported",
        )
    } else {
        respondOllamaError(HttpStatusCode.BadRequest, message)
    }
    logStore.record(
        ApiRequestLog(
            id = UUID.randomUUID().toString(),
            timestampMs = startedMs,
            method = "POST",
            path = path,
            clientIp = clientIp,
            model = descriptor.id,
            statusCode = HttpStatusCode.BadRequest.value,
            latencyMs = System.currentTimeMillis() - startedMs,
            errorMessage = message,
        ),
    )
    return true
}
