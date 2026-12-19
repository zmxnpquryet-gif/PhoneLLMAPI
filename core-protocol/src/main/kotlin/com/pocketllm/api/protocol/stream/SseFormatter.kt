package com.pocketllm.api.protocol.stream

/**
 * Helpers for writing Server-Sent Events (SSE) and newline-delimited JSON (NDJSON) responses.
 *
 * All functions return complete frames ready to be written to the HTTP response body.
 */
object SseFormatter {

    /** Media type for `text/event-stream` responses. */
    const val CONTENT_TYPE: String = "text/event-stream; charset=utf-8"

    /** Media type for NDJSON (one JSON object per line) responses. */
    const val NDJSON_CONTENT_TYPE: String = "application/x-ndjson; charset=utf-8"

    /**
     * Formats a single SSE event with [payload] as its data.
     *
     * Multi-line payloads are split into one `data:` line per input line, as required by the SSE
     * specification, and the frame is terminated by a blank line.
     *
     * @return e.g. `"data: {\"token\":\"hi\"}\n\n"`.
     */
    fun formatData(payload: String): String {
        val lines = payload.split('\n')
        val data = lines.joinToString("\n") { "data: $it" }
        return "$data\n\n"
    }

    /** Returns the SSE stream terminator `"data: [DONE]\n\n"`. */
    fun formatDone(): String = "data: [DONE]\n\n"

    /**
     * Formats a comment frame, useful for keep-alive pings. Comment lines start with `:` and are
     * ignored by SSE clients.
     */
    fun formatComment(text: String): String {
        if (text.isEmpty()) return ":\n\n"
        val comment = text.split('\n').joinToString("\n") { ": $it" }
        return "$comment\n\n"
    }

    /**
     * Formats one NDJSON line: [payload] followed by a single newline. A trailing newline already
     * present in [payload] is not duplicated.
     */
    fun formatNdjsonLine(payload: String): String =
        if (payload.endsWith("\n")) payload else "$payload\n"
}
