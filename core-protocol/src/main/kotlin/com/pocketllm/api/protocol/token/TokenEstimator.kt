package com.pocketllm.api.protocol.token

import com.pocketllm.api.protocol.prompt.PromptMessage
import kotlin.math.ceil

/**
 * Cheap, tokenizer-independent token count estimate for budget checks and UI display.
 *
 * The estimate is deliberately approximate: it uses per-codepoint costs tuned for common BPE
 * tokenizers rather than running a real tokenizer.
 */
object TokenEstimator {

    const val CJK_COST: Double = 1.0
    const val HANGUL_COST: Double = 1.0
    const val ASCII_COST: Double = 0.25
    const val NEWLINE_COST: Double = 1.0
    const val EMOJI_COST: Double = 2.0
    const val OTHER_COST: Double = 0.5

    /**
     * Estimates the number of tokens in [text].
     *
     * Costs per Unicode code point:
     * - newline (`\n`, `\r`): 1.0
     * - emoji / pictographs: 2.0
     * - CJK ideographs, kana, Hangul: 1.0
     * - other ASCII: 0.25 (four ASCII characters ≈ one token)
     * - everything else: 0.5
     *
     * The total is rounded up, and any non-empty string costs at least one token. An empty string
     * costs zero.
     */
    fun estimateText(text: String): Int {
        if (text.isEmpty()) return 0

        var cost = 0.0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            cost += costOf(codePoint)
            index += Character.charCount(codePoint)
        }
        return maxOf(1, ceil(cost).toInt())
    }

    /**
     * Estimates the total token count of a list of chat messages.
     *
     * The estimate sums the role and content estimates of every message. No chat-template
     * overhead, BOS/EOS tokens, or generation-prompt tokens are included.
     */
    fun estimateMessages(messages: List<PromptMessage>): Int {
        var total = 0
        for (message in messages) {
            total += estimateText(message.role) + estimateText(message.content)
        }
        return total
    }

    private fun costOf(codePoint: Int): Double = when {
        codePoint == '\n'.code || codePoint == '\r'.code -> NEWLINE_COST
        isEmoji(codePoint) -> EMOJI_COST
        isCjkOrHangul(codePoint) -> CJK_COST
        codePoint <= 0x7F -> ASCII_COST
        else -> OTHER_COST
    }

    /** Emoji, pictographs, dingbats and emoji presentation selectors. */
    private fun isEmoji(codePoint: Int): Boolean = when (codePoint) {
        in 0x1F000..0x1FAFF, // emoticons, pictographs, transport, supplemental symbols
        in 0x2600..0x27BF, // miscellaneous symbols and dingbats
        in 0x2B00..0x2BFF, // miscellaneous symbols and arrows
        0xFE0F, // emoji variation selector
        0x200D, // zero-width joiner used in emoji sequences
        -> true
        else -> false
    }

    /** CJK ideographs, kana, CJK punctuation and Hangul. */
    private fun isCjkOrHangul(codePoint: Int): Boolean = when (codePoint) {
        in 0x4E00..0x9FFF, // CJK unified ideographs
        in 0x3400..0x4DBF, // CJK extension A
        in 0xF900..0xFAFF, // CJK compatibility ideographs
        in 0x20000..0x2A6DF, // CJK extension B
        in 0x2A700..0x2EBEF, // CJK extensions C-F
        in 0x30000..0x3134F, // CJK extension G
        in 0xAC00..0xD7AF, // Hangul syllables
        in 0x1100..0x11FF, // Hangul Jamo
        in 0x3130..0x318F, // Hangul compatibility Jamo
        in 0xA960..0xA97F, // Hangul Jamo extended-A
        in 0xD7B0..0xD7FF, // Hangul Jamo extended-B
        in 0x3040..0x30FF, // Hiragana and Katakana
        in 0x31F0..0x31FF, // Katakana phonetic extensions
        in 0x3000..0x303F, // CJK symbols and punctuation
        in 0xFF00..0xFFEF, // Halfwidth and fullwidth forms
        -> true
        else -> false
    }
}
