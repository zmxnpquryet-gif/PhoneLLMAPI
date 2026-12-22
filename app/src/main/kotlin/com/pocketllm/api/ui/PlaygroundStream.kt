package com.pocketllm.api.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Buffers one assistant turn. Publish the first token immediately and batch bursts into
 * 50 ms updates. A single pending flush also handles a pause between incoming tokens.
 * The producer runs on IO, while the delayed flush and a user stop can run on Main.
 */
internal class PlaygroundStream(
    private var message: PlaygroundMessage,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val publish: (PlaygroundMessage) -> Unit,
) {
    private val content = StringBuilder()
    private val thinking = StringBuilder()
    private var nextUpdateMs = 0L
    private var pending: Job? = null

    @Synchronized
    fun append(text: String, thought: String) {
        if (!message.isStreaming || (text.isEmpty() && thought.isEmpty())) return
        content.append(text)
        thinking.append(thought)
        if (pending != null) return

        val waitMs = nextUpdateMs - nowMs()
        if (waitMs <= 0L) {
            flush()
        } else {
            pending = scope.launch {
                delay(waitMs)
                flush()
            }
        }
    }

    @Synchronized
    private fun flush() {
        pending = null
        if (!message.isStreaming) return
        nextUpdateMs = nowMs() + 50L
        message = snapshot(isStreaming = true)
        publish(message)
    }

    @Synchronized
    fun setMetrics(tokensPerSecond: Double, latencyMs: Long) {
        message = message.copy(tokensPerSecond = tokensPerSecond, latencyMs = latencyMs)
    }

    /** A stop and the producer's finally block can race. Only the first one closes the turn. */
    @Synchronized
    fun finish(): PlaygroundMessage? {
        if (!message.isStreaming) return null
        pending?.cancel()
        pending = null
        message = snapshot(isStreaming = false)
        return message
    }

    private fun snapshot(isStreaming: Boolean) = message.copy(
        content = if (content.length == message.content.length) message.content else content.toString(),
        thinking = if (thinking.length == message.thinking.length) message.thinking else thinking.toString(),
        isStreaming = isStreaming,
    )
}

/** Completing, stopping or clearing a turn must also invalidate any late updates to it. */
internal fun PocketLlmUiState.withAssistantReply(
    reply: PlaygroundMessage,
    errorBanner: String? = null,
): PocketLlmUiState {
    val last = playgroundMessages.lastOrNull() ?: return this
    if (!last.isStreaming || last.id != reply.id) return this
    val messages = playgroundMessages.toMutableList()
    messages[messages.lastIndex] = reply
    return copy(
        playgroundMessages = messages,
        playgroundGenerating = reply.isStreaming,
        statusBannerMessage = errorBanner ?: statusBannerMessage,
    )
}
