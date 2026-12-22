package com.pocketllm.api.protocol.prompt

/** A single chat message in a conversation. */
data class PromptMessage(val role: String, val content: String)

/** Supported prompt/chat template families. */
enum class PromptFormat {
    CHATML,
    LLAMA3,
    DEEPSEEK,
    GEMMA,
    GEMMA4,
    EXAONE,
    GRANITE,
    MISTRAL,
    PLAIN,
}

/**
 * Optional metadata about a model that can help [PromptTemplateEngine] pick a format.
 *
 * For GGUF models this is typically filled from the general.name / general.architecture /
 * tokenizer.chat_template metadata keys.
 */
data class ModelPromptMetadata(
    val name: String? = null,
    val architecture: String? = null,
    val chatTemplate: String? = null,
)

/**
 * Renders chat messages into the prompt string expected by a given model family.
 *
 * Note on BOS handling: [render] defaults to `includeBos = false` because llama.cpp's
 * `llama_tokenize(..., add_special = true)` already prepends the model's BOS token when the
 * vocabulary asks for one. Passing `includeBos = true` is only needed when tokenizing with
 * `add_special = false` or with engines that do not add special tokens automatically.
 */
object PromptTemplateEngine {

    // ---------------------------------------------------------------------------------------------
    // Format detection
    // ---------------------------------------------------------------------------------------------

    /**
     * Detects the prompt format for a model.
     *
     * Detection order:
     * 1. explicit chat template markers (most reliable),
     * 2. model id / metadata name keywords,
     * 3. model architecture,
     * 4. fallback to [PromptFormat.PLAIN].
     */
    fun detectFormat(modelId: String, metadata: ModelPromptMetadata? = null): PromptFormat {
        val template = metadata?.chatTemplate
        if (!template.isNullOrEmpty()) {
            formatFromTemplate(template)?.let { return it }
        }

        val nameHaystack = buildString {
            append(modelId)
            metadata?.name?.takeIf { it.isNotBlank() }?.let {
                append(' ')
                append(it)
            }
        }.lowercase()

        formatFromModelName(nameHaystack)?.let { return it }
        formatFromArchitecture(metadata?.architecture)?.let { return it }
        return PromptFormat.PLAIN
    }

    private fun formatFromTemplate(template: String): PromptFormat? = when {
        template.contains("<|im_start|>") -> PromptFormat.CHATML
        template.contains("<|start_header_id|>") || template.contains("<|eot_id|>") -> PromptFormat.LLAMA3
        template.contains("<｜begin▁of▁sentence｜>") ||
            template.contains("<｜User｜>") ||
            template.contains("<｜Assistant｜>") ||
            template.contains("<｜end▁of▁sentence｜>") -> PromptFormat.DEEPSEEK
        template.contains("<|turn>") || template.contains("<turn|>") -> PromptFormat.GEMMA4
        template.contains("<start_of_turn>") || template.contains("<end_of_turn>") -> PromptFormat.GEMMA
        template.contains("[|user|]") || template.contains("[|endofturn|]") -> PromptFormat.EXAONE
        template.contains("<|start_of_role|>") -> PromptFormat.GRANITE
        template.contains("[INST]") -> PromptFormat.MISTRAL
        else -> null
    }

    // Imported GGUF names can contain spaces. "Gemma 4B" is a size, not a family version.
    private val gemma4Name = Regex("""gemma(?:[-_]?4|\s+4\b)""")

    private fun formatFromModelName(lower: String): PromptFormat? {
        // DeepSeek-R1 distills inherit the chat format of their base (student) model.
        if (lower.contains("distill") && lower.contains("deepseek")) {
            return when {
                lower.contains("qwen") || lower.contains("smol") -> PromptFormat.CHATML
                lower.contains("llama") -> PromptFormat.LLAMA3
                lower.contains("mistral") || lower.contains("mixtral") || lower.contains("ministral") ->
                    PromptFormat.MISTRAL
                lower.contains("gemma") -> PromptFormat.GEMMA
                else -> null
            }
        }

        return when {
            lower.contains("qwen") || lower.contains("smol") || lower.contains("lfm3") || lower.contains("lfm2") ->
                PromptFormat.CHATML
            lower.contains("deepseek") -> PromptFormat.DEEPSEEK
            gemma4Name.containsMatchIn(lower) -> PromptFormat.GEMMA4
            lower.contains("gemma") -> PromptFormat.GEMMA
            lower.contains("exaone") -> PromptFormat.EXAONE
            lower.contains("granite") -> PromptFormat.GRANITE
            lower.contains("llama-3") || lower.contains("llama3") || lower.contains("llama_3") ->
                PromptFormat.LLAMA3
            lower.contains("mistral") || lower.contains("ministral") || lower.contains("mixtral") ->
                PromptFormat.MISTRAL
            else -> null
        }
    }

    private fun formatFromArchitecture(architecture: String?): PromptFormat? {
        val arch = architecture?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        return when {
            arch.contains("qwen") || arch.contains("smol") || arch.contains("lfm") -> PromptFormat.CHATML
            arch.contains("deepseek") -> PromptFormat.DEEPSEEK
            gemma4Name.containsMatchIn(arch) -> PromptFormat.GEMMA4
            arch.contains("gemma") -> PromptFormat.GEMMA
            arch.contains("exaone") -> PromptFormat.EXAONE
            arch.contains("granite") -> PromptFormat.GRANITE
            arch.contains("llama") -> PromptFormat.LLAMA3
            arch.contains("mistral") || arch.contains("mixtral") -> PromptFormat.MISTRAL
            else -> null
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Default stop sequences
    // ---------------------------------------------------------------------------------------------

    /** Stop sequences that end a generation for the given format. */
    fun defaultStopSequences(format: PromptFormat): List<String> = when (format) {
        PromptFormat.CHATML -> listOf("<|im_end|>", "<|endoftext|>")
        PromptFormat.LLAMA3 -> listOf("<|eot_id|>", "<|end_of_text|>")
        PromptFormat.DEEPSEEK -> listOf("<｜end▁of▁sentence｜>", "<|end_of_sentence|>")
        PromptFormat.GEMMA -> listOf("<end_of_turn>", "<eos>")
        PromptFormat.GEMMA4 -> listOf("<turn|>", "<eos>")
        PromptFormat.EXAONE -> listOf("[|endofturn|]")
        PromptFormat.GRANITE -> listOf("<|end_of_text|>")
        PromptFormat.MISTRAL -> listOf("</s>")
        PromptFormat.PLAIN -> listOf("\nUser:", "\nHuman:")
    }

    /**
     * Returns the `(openTag, closeTag)` pair used for thinking blocks in [format].
     * Gemma 4 uses `<|channel>thought` ... `<channel|>`; Qwen3/3.5, DeepSeek, EXAONE 4, and
     * standard reasoning models use `<think>` ... `</think>`.
     */
    fun thinkingTags(format: PromptFormat): Pair<String, String> = when (format) {
        PromptFormat.GEMMA4 -> "<|channel>thought" to "<channel|>"
        else -> "<think>" to "</think>"
    }

    /** Whether [format] natively supports `<think>` or `<|channel>thought` prompt steering. */
    fun supportsThinkingPrefill(format: PromptFormat): Boolean = when (format) {
        PromptFormat.CHATML, PromptFormat.DEEPSEEK, PromptFormat.GEMMA4, PromptFormat.EXAONE -> true
        else -> false
    }

    /**
     * Adjusts an already-rendered generation prompt (including one returned by llama.cpp's
     * native `llama_chat_apply_template`) so it honors [enableThinking] / [suppressThinking].
     *
     * Returns the adjusted prompt and whether generation now starts inside an open thinking block.
     */
    fun applyThinkingDirective(
        renderedPrompt: String,
        format: PromptFormat,
        enableThinking: Boolean,
        suppressThinking: Boolean,
    ): Pair<String, Boolean> {
        if (!supportsThinkingPrefill(format)) {
            return renderedPrompt to false
        }
        val (openTag, closeTag) = thinkingTags(format)
        val trimmedEnd = renderedPrompt.trimEnd()
        val alreadyOpen = trimmedEnd.endsWith(openTag)
        val alreadySuppressed = trimmedEnd.endsWith(closeTag)

        return when {
            enableThinking -> {
                when {
                    alreadyOpen -> renderedPrompt to true
                    alreadySuppressed -> {
                        val openIdx = renderedPrompt.lastIndexOf(openTag)
                        if (openIdx >= 0) {
                            (renderedPrompt.substring(0, openIdx) + "$openTag\n") to true
                        } else {
                            (renderedPrompt + "$openTag\n") to true
                        }
                    }
                    else -> (renderedPrompt + "$openTag\n") to true
                }
            }
            suppressThinking -> {
                when {
                    alreadySuppressed -> renderedPrompt to false
                    alreadyOpen -> {
                        val suffix = if (format == PromptFormat.GEMMA4) "\n$closeTag\n" else "\n\n$closeTag\n\n"
                        (renderedPrompt + suffix) to false
                    }
                    else -> {
                        val prefill = if (format == PromptFormat.GEMMA4) {
                            "$openTag\n$closeTag\n"
                        } else {
                            "$openTag\n\n$closeTag\n\n"
                        }
                        (renderedPrompt + prefill) to false
                    }
                }
            }
            else -> renderedPrompt to alreadyOpen
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Rendering
    // ---------------------------------------------------------------------------------------------

    /**
     * Renders [messages] using the template for [format].
     *
     * @param addGenerationPrompt append the assistant generation prefix so the model continues the
     *   conversation (for formats that have one).
     * @param includeBos prepend the model family's BOS token. Keep `false` when the tokenizer is
     *   called with `add_special = true`.
     * @param enableThinking when true, open the assistant turn with an explicit thinking block
     *   for formats that support reasoning (CHATML / Qwen3.5, DEEPSEEK / R1, GEMMA4, EXAONE).
     * @param suppressThinking when true (and [enableThinking] is false), prefill an empty closed
     *   thinking block so thinking-by-default models (Qwen3.5, Gemma 4, EXAONE 4, DeepSeek-R1)
     *   answer directly without emitting reasoning tokens.
     */
    fun render(
        messages: List<PromptMessage>,
        format: PromptFormat,
        addGenerationPrompt: Boolean = true,
        includeBos: Boolean = false,
        enableThinking: Boolean = false,
        suppressThinking: Boolean = false,
    ): String = when (format) {
        PromptFormat.CHATML -> renderChatml(messages, addGenerationPrompt, enableThinking, suppressThinking)
        PromptFormat.LLAMA3 -> renderLlama3(messages, addGenerationPrompt, includeBos)
        PromptFormat.DEEPSEEK -> renderDeepseek(messages, addGenerationPrompt, includeBos, enableThinking, suppressThinking)
        PromptFormat.GEMMA -> renderGemma(messages, addGenerationPrompt, includeBos)
        PromptFormat.GEMMA4 -> renderGemma4(messages, addGenerationPrompt, includeBos, enableThinking, suppressThinking)
        PromptFormat.EXAONE -> renderExaone(messages, addGenerationPrompt, enableThinking, suppressThinking)
        PromptFormat.GRANITE -> renderGranite(messages, addGenerationPrompt)
        PromptFormat.MISTRAL -> renderMistral(messages, addGenerationPrompt, includeBos)
        PromptFormat.PLAIN -> renderPlain(messages, addGenerationPrompt)
    }

    private fun normalizeRole(role: String): String = when (role.trim().lowercase()) {
        "system", "developer", "instruction" -> "system"
        "user", "human" -> "user"
        "assistant", "model", "bot", "ai" -> "assistant"
        else -> "user"
    }

    /** Qwen2.5 / Qwen3 / SmolLM ChatML. */
    private fun renderChatml(
        messages: List<PromptMessage>,
        addGenerationPrompt: Boolean,
        enableThinking: Boolean,
        suppressThinking: Boolean = false,
    ): String {
        val sb = StringBuilder()
        for (message in messages) {
            sb.append("<|im_start|>").append(normalizeRole(message.role)).append('\n')
            sb.append(message.content)
            sb.append("<|im_end|>\n")
        }
        if (addGenerationPrompt) {
            sb.append("<|im_start|>assistant\n")
            if (enableThinking) {
                sb.append("<think>\n")
            } else if (suppressThinking) {
                sb.append("<think>\n\n</think>\n\n")
            }
        }
        return sb.toString()
    }

    /** Llama 3.x instruct format. */
    private fun renderLlama3(
        messages: List<PromptMessage>,
        addGenerationPrompt: Boolean,
        includeBos: Boolean,
    ): String {
        val sb = StringBuilder()
        if (includeBos) sb.append("<|begin_of_text|>")
        for (message in messages) {
            sb.append("<|start_header_id|>").append(normalizeRole(message.role)).append("<|end_header_id|>\n\n")
            sb.append(message.content)
            sb.append("<|eot_id|>")
        }
        if (addGenerationPrompt) {
            sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n")
        }
        return sb.toString()
    }

    /** DeepSeek V3 / R1 chat format. System content is emitted once, right after BOS. */
    private fun renderDeepseek(
        messages: List<PromptMessage>,
        addGenerationPrompt: Boolean,
        includeBos: Boolean,
        enableThinking: Boolean,
        suppressThinking: Boolean = false,
    ): String {
        val sb = StringBuilder()
        if (includeBos) sb.append("<｜begin▁of▁sentence｜>")

        val systemContent = messages
            .filter { normalizeRole(it.role) == "system" }
            .joinToString("\n\n") { it.content }
        if (systemContent.isNotEmpty()) sb.append(systemContent)

        for (message in messages) {
            when (normalizeRole(message.role)) {
                "system" -> Unit
                "user" -> sb.append("<｜User｜>").append(message.content)
                else -> sb.append("<｜Assistant｜>").append(message.content).append("<｜end▁of▁sentence｜>")
            }
        }

        if (addGenerationPrompt) {
            sb.append("<｜Assistant｜>")
            if (enableThinking) {
                sb.append("<think>\n")
            } else if (suppressThinking) {
                sb.append("<think>\n\n</think>\n\n")
            }
        }
        return sb.toString()
    }

    /**
     * Gemma 2 / Gemma 3 format. Gemma has no system role, so system messages are merged into the
     * first user turn and the assistant role is called `model`.
     */
    private fun renderGemma(
        messages: List<PromptMessage>,
        addGenerationPrompt: Boolean,
        includeBos: Boolean,
    ): String {
        val turns = ArrayList<Pair<String, String>>()
        val pendingSystem = StringBuilder()

        for (message in messages) {
            when (normalizeRole(message.role)) {
                "system" -> {
                    if (pendingSystem.isNotEmpty()) pendingSystem.append("\n\n")
                    pendingSystem.append(message.content)
                }
                "user" -> {
                    val content = if (pendingSystem.isNotEmpty()) {
                        val system = pendingSystem.toString()
                        pendingSystem.setLength(0)
                        "$system\n\n${message.content}"
                    } else {
                        message.content
                    }
                    turns.add("user" to content)
                }
                else -> {
                    if (pendingSystem.isNotEmpty()) {
                        turns.add("user" to pendingSystem.toString())
                        pendingSystem.setLength(0)
                    }
                    turns.add("model" to message.content)
                }
            }
        }
        if (pendingSystem.isNotEmpty()) {
            turns.add("user" to pendingSystem.toString())
        }

        val sb = StringBuilder()
        if (includeBos) sb.append("<bos>")
        for ((role, content) in turns) {
            sb.append("<start_of_turn>").append(role).append('\n')
            sb.append(content)
            sb.append("<end_of_turn>\n")
        }
        if (addGenerationPrompt) {
            sb.append("<start_of_turn>model\n")
        }
        return sb.toString()
    }

    /**
     * Gemma 4 format (`<|turn>role\n...<turn|>\n`). Unlike Gemma 2/3, Gemma 4 supports a native
     * `system` role and optional `<|channel>thought\n...<channel|>` thinking block.
     */
    private fun renderGemma4(
        messages: List<PromptMessage>,
        addGenerationPrompt: Boolean,
        includeBos: Boolean,
        enableThinking: Boolean,
        suppressThinking: Boolean = false,
    ): String {
        val sb = StringBuilder()
        if (includeBos) sb.append("<bos>")
        for (message in messages) {
            val role = when (normalizeRole(message.role)) {
                "system" -> "system"
                "assistant" -> "model"
                else -> "user"
            }
            sb.append("<|turn>").append(role).append('\n')
            sb.append(message.content)
            sb.append("<turn|>\n")
        }
        if (addGenerationPrompt) {
            sb.append("<|turn>model\n")
            if (enableThinking) {
                sb.append("<|channel>thought\n")
            } else if (suppressThinking) {
                sb.append("<|channel>thought\n<channel|>\n")
            }
        }
        return sb.toString()
    }

    /** LG AI Research EXAONE 4.0 format (`[|role|]\n...[|endofturn|]\n`). */
    private fun renderExaone(
        messages: List<PromptMessage>,
        addGenerationPrompt: Boolean,
        enableThinking: Boolean,
        suppressThinking: Boolean = false,
    ): String {
        val sb = StringBuilder()
        for (message in messages) {
            sb.append("[|").append(normalizeRole(message.role)).append("|]\n")
            sb.append(message.content)
            sb.append("[|endofturn|]\n")
        }
        if (addGenerationPrompt) {
            sb.append("[|assistant|]\n")
            if (enableThinking) {
                sb.append("<think>\n")
            } else if (suppressThinking) {
                sb.append("<think>\n\n</think>\n\n")
            }
        }
        return sb.toString()
    }

    /** IBM Granite 4.x chat format (`<|start_of_role|>role<|end_of_role|>...<|end_of_text|>\n`). */
    private fun renderGranite(
        messages: List<PromptMessage>,
        addGenerationPrompt: Boolean,
    ): String {
        val sb = StringBuilder()
        for (message in messages) {
            sb.append("<|start_of_role|>").append(normalizeRole(message.role)).append("<|end_of_role|>")
            sb.append(message.content)
            sb.append("<|end_of_text|>\n")
        }
        if (addGenerationPrompt) {
            sb.append("<|start_of_role|>assistant<|end_of_role|>")
        }
        return sb.toString()
    }

    /**
     * Mistral / Mixtral / Ministral format. Mistral has no system role, so system messages are
     * merged into the first user `[INST]` block. A user turn already ends with `[/INST]`, which
     * is the generation cue, so [addGenerationPrompt] adds nothing for this format.
     */
    private fun renderMistral(
        messages: List<PromptMessage>,
        @Suppress("UNUSED_PARAMETER") addGenerationPrompt: Boolean,
        includeBos: Boolean,
    ): String {
        val sb = StringBuilder()
        if (includeBos) sb.append("<s>")
        var pendingSystem: String? = null

        for (message in messages) {
            when (normalizeRole(message.role)) {
                "system" -> {
                    pendingSystem = if (pendingSystem == null) {
                        message.content
                    } else {
                        pendingSystem + "\n\n" + message.content
                    }
                }
                "user" -> {
                    val content = if (pendingSystem != null) {
                        val system = pendingSystem
                        pendingSystem = null
                        "$system\n\n${message.content}"
                    } else {
                        message.content
                    }
                    sb.append("[INST] ").append(content).append(" [/INST]")
                }
                else -> {
                    if (pendingSystem != null) {
                        sb.append("[INST] ").append(pendingSystem).append(" [/INST]")
                        pendingSystem = null
                    }
                    sb.append(' ').append(message.content).append("</s>")
                }
            }
        }
        if (pendingSystem != null) {
            sb.append("[INST] ").append(pendingSystem).append(" [/INST]")
        }
        return sb.toString()
    }

    /** Generic fallback with `Role: content` lines. */
    private fun renderPlain(
        messages: List<PromptMessage>,
        addGenerationPrompt: Boolean,
    ): String {
        val sb = StringBuilder()
        for (message in messages) {
            val label = when (normalizeRole(message.role)) {
                "system" -> "System"
                "user" -> "User"
                else -> "Assistant"
            }
            sb.append(label).append(": ").append(message.content).append('\n')
        }
        if (addGenerationPrompt) {
            sb.append("Assistant:")
        }
        return sb.toString()
    }
}
