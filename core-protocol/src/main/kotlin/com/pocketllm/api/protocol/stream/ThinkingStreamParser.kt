package com.pocketllm.api.protocol.stream

/** A piece of streamed model output split into visible content and reasoning ("thinking"). */
data class ThinkingDelta(
    val content: String = "",
    val thinking: String = "",
)

/**
 * Streaming parser that separates `<think>...</think>` reasoning blocks from the visible answer.
 *
 * The parser is invariant to arbitrary chunk/token boundaries: partial open/close tags at the end
 * of a chunk are held back until they can be resolved. A single newline immediately following
 * `</think>` is stripped from the visible content, which is the usual layout
 * (`</think>\n\nAnswer`).
 *
 * @param openTag tag that starts a thinking block.
 * @param closeTag tag that ends a thinking block.
 * @param startsInsideThinking when true, the stream begins inside a reasoning block (i.e. the
 *   prompt already ended with [openTag] and the model will emit the reasoning text first).
 */
class ThinkingStreamParser(
    private val openTag: String = "<think>",
    private val closeTag: String = "</think>",
    startsInsideThinking: Boolean = false,
) {

    init {
        require(openTag.isNotEmpty()) { "openTag must not be empty" }
        require(closeTag.isNotEmpty()) { "closeTag must not be empty" }
    }

    private val buffer = StringBuilder()
    private var insideThinking: Boolean = startsInsideThinking
    private var atStreamStartInsideThinking: Boolean = startsInsideThinking
    private var skipLeadingNewline: Boolean = false
    private var finished: Boolean = false

    /** Feeds the next chunk of generated text and returns the content/thinking split from it. */
    fun feed(chunk: String): ThinkingDelta {
        if (finished || chunk.isEmpty()) return ThinkingDelta()
        buffer.append(chunk)
        return process(final = false)
    }

    /**
     * Signals the end of the stream. Any held-back characters that turned out not to be tags are
     * flushed to the appropriate channel. Calling [finish] more than once (or calling [feed]
     * after it) is safe and returns an empty delta.
     */
    fun finish(): ThinkingDelta {
        if (finished) return ThinkingDelta()
        val delta = process(final = true)
        buffer.setLength(0)
        finished = true
        return delta
    }

    private fun process(final: Boolean): ThinkingDelta {
        val content = StringBuilder()
        val thinking = StringBuilder()

        while (true) {
            if (!insideThinking) {
                if (skipLeadingNewline) {
                    if (buffer.isEmpty()) {
                        if (!final) break
                        skipLeadingNewline = false
                        continue
                    }
                    when (buffer[0]) {
                        '\n' -> {
                            buffer.delete(0, 1)
                            skipLeadingNewline = false
                        }
                        '\r' -> {
                            if (buffer.length >= 2) {
                                val remove = if (buffer[1] == '\n') 2 else 1
                                buffer.delete(0, remove)
                                skipLeadingNewline = false
                            } else if (final) {
                                buffer.delete(0, 1)
                                skipLeadingNewline = false
                            } else {
                                // Wait: the next chunk may start with '\n' and finish a CRLF.
                                break
                            }
                        }
                        else -> skipLeadingNewline = false
                    }
                    continue
                }

                val openIndex = buffer.indexOf(openTag)
                if (openIndex >= 0) {
                    if (openIndex > 0) content.append(buffer.substring(0, openIndex))
                    buffer.delete(0, openIndex + openTag.length)
                    insideThinking = true
                    continue
                }

                // No complete open tag: emit everything except a suffix that may be a partial tag.
                val hold = longestPartialSuffix(buffer.toString(), openTag)
                val emitCount = buffer.length - hold
                if (emitCount > 0) {
                    content.append(buffer.substring(0, emitCount))
                    buffer.delete(0, emitCount)
                }
                if (final) {
                    content.append(buffer)
                    buffer.setLength(0)
                }
                break
            } else {
                if (atStreamStartInsideThinking) {
                    val bufStr = buffer.toString()
                    if (bufStr.startsWith(openTag)) {
                        buffer.delete(0, openTag.length)
                        atStreamStartInsideThinking = false
                        continue
                    }
                    if (!final && openTag.startsWith(bufStr)) {
                        // Wait until enough characters arrive to tell whether a duplicate openTag was emitted.
                        break
                    }
                    atStreamStartInsideThinking = false
                }
                val closeIndex = buffer.indexOf(closeTag)
                if (closeIndex >= 0) {
                    if (closeIndex > 0) thinking.append(buffer.substring(0, closeIndex))
                    buffer.delete(0, closeIndex + closeTag.length)
                    insideThinking = false
                    skipLeadingNewline = true
                    continue
                }

                // No complete close tag: emit everything except a suffix that may be a partial tag.
                val hold = longestPartialSuffix(buffer.toString(), closeTag)
                val emitCount = buffer.length - hold
                if (emitCount > 0) {
                    thinking.append(buffer.substring(0, emitCount))
                    buffer.delete(0, emitCount)
                }
                if (final) {
                    thinking.append(buffer)
                    buffer.setLength(0)
                }
                break
            }
        }

        return ThinkingDelta(content = content.toString(), thinking = thinking.toString())
    }

    /** Longest suffix of [text] that is a proper prefix of [tag]. */
    private fun longestPartialSuffix(text: String, tag: String): Int {
        val max = minOf(tag.length - 1, text.length)
        for (len in max downTo 1) {
            if (tag.regionMatches(0, text, text.length - len, len)) return len
        }
        return 0
    }
}
