package com.pocketllm.api.protocol.stream

/**
 * Streaming stop-sequence filter that is fully invariant to token/chunk boundaries.
 *
 * Stop sequences may span any number of calls to [feed]. The filter only ever emits a prefix that
 * is provably safe: it holds back the longest suffix that is still a proper prefix of a stop
 * sequence. When a stop sequence matches, the earliest match wins (the longest one if several
 * match at the same position); the matched text and everything after it are suppressed.
 *
 * Example:
 * ```
 * val filter = StopSequenceFilter("<|im_end|>", "\nUser:")
 * val out = StringBuilder()
 * for (token in tokens) out.append(filter.feed(token))
 * out.append(filter.finish())
 * ```
 */
class StopSequenceFilter(stopSequences: List<String>) {

    constructor(vararg stopSequences: String) : this(stopSequences.toList())

    private val stops: List<String> = stopSequences.filter { it.isNotEmpty() }
    private val buffer = StringBuilder()

    /** True once a stop sequence has been matched. */
    var isStopped: Boolean = false
        private set

    /** True once [finish] has been called. */
    var isFinished: Boolean = false
        private set

    /** The stop sequence that caused the filter to stop, or `null` if none matched. */
    var matchedStop: String? = null
        private set

    /** Number of characters currently held back because they may start a stop sequence. */
    val pendingLength: Int
        get() = buffer.length

    /**
     * Feeds the next chunk of generated text.
     *
     * @return the safe part of previously buffered text plus [chunk] that precedes any stop
     *   sequence. Returns `""` once a stop has been matched or after [finish].
     */
    fun feed(chunk: String): String {
        if (isStopped || isFinished || chunk.isEmpty()) return ""
        buffer.append(chunk)
        return process(final = false)
    }

    /**
     * Signals the end of the stream.
     *
     * @return any buffered characters that did not form a complete stop sequence. Returns `""` if
     *   a stop sequence had already matched or if [finish] was already called.
     */
    fun finish(): String {
        if (isFinished) return ""
        isFinished = true
        if (isStopped) return ""
        return process(final = true)
    }

    private fun process(final: Boolean): String {
        val out = StringBuilder()

        while (buffer.isNotEmpty()) {
            val buf = buffer.toString()
            val n = buf.length

            // Earliest position at which at least one stop sequence fully matches.
            var matchPos = -1
            var i = 0
            while (i < n) {
                if (longestFullMatchAt(buf, i).isNotEmpty()) {
                    matchPos = i
                    break
                }
                i++
            }

            // Longest suffix of the buffer that is a proper prefix of some stop sequence.
            var maxPartial = 0
            for (stop in stops) {
                val limit = minOf(stop.length - 1, n)
                for (len in limit downTo 1) {
                    if (stop.regionMatches(0, buf, n - len, len)) {
                        if (len > maxPartial) maxPartial = len
                        break
                    }
                }
            }
            val partialPos = if (maxPartial > 0) n - maxPartial else -1

            if (!final) {
                // A partial stop that starts before (or at) a full match might still grow into an
                // earlier/longer match; hold from that position and wait for more input.
                if (partialPos >= 0 && (matchPos < 0 || partialPos <= matchPos)) {
                    if (partialPos > 0) {
                        out.append(buf, 0, partialPos)
                        buffer.delete(0, partialPos)
                    }
                    break
                }
                if (matchPos >= 0) {
                    if (matchPos > 0) out.append(buf, 0, matchPos)
                    matchedStop = longestFullMatchAt(buf, matchPos)
                    isStopped = true
                    buffer.setLength(0)
                    break
                }
                // Neither a full match nor a possible partial: everything is safe to emit.
                out.append(buf)
                buffer.setLength(0)
                break
            }

            // End of stream: a partial can no longer grow, so only full matches matter.
            if (matchPos >= 0) {
                if (matchPos > 0) out.append(buf, 0, matchPos)
                matchedStop = longestFullMatchAt(buf, matchPos)
                isStopped = true
                buffer.setLength(0)
                break
            }
            out.append(buf)
            buffer.setLength(0)
        }

        return out.toString()
    }

    /** Returns the longest stop sequence that fully matches [buf] at [pos], or `""`. */
    private fun longestFullMatchAt(buf: String, pos: Int): String {
        var best = ""
        for (stop in stops) {
            if (stop.length > best.length && buf.regionMatches(pos, stop, 0, stop.length)) {
                best = stop
            }
        }
        return best
    }
}
