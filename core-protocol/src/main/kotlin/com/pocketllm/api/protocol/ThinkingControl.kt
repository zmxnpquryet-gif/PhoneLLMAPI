package com.pocketllm.api.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Standardised thinking/reasoning effort tiers shared across Ollama (`think`), OpenAI
 * (`reasoning_effort`), engine execution, and the Android UI.
 *
 * [defaultBudgetTokens]:
 * - `0`: thinking disabled (model is nudged to skip the thinking block),
 * - `> 0`: token cap enforced inside the thinking block before forcing the close tag,
 * - `-1`: enabled with no thinking token cap (bound only by `maxTokens`).
 */
enum class ThinkingEffort(
    val wireName: String,
    val defaultBudgetTokens: Int,
) {
    OFF("off", 0),
    LOW("low", 256),
    MEDIUM("medium", 1024),
    HIGH("high", 4096),
    MAX("max", -1),
    ;

    val isEnabled: Boolean get() = this != OFF

    companion object {
        fun fromWireOrNull(raw: String?): ThinkingEffort? = when (raw?.trim()?.lowercase()) {
            null, "" -> null
            "off", "none", "false", "disabled", "0" -> OFF
            "minimal", "low" -> LOW
            "medium", "med", "balanced" -> MEDIUM
            "high" -> HIGH
            "max", "unlimited", "full", "auto", "true" -> MAX
            else -> null
        }

        fun fromBudget(enabled: Boolean, budgetTokens: Int): ThinkingEffort = when {
            !enabled || budgetTokens == 0 -> OFF
            budgetTokens < 0 -> MAX
            budgetTokens <= 384 -> LOW
            budgetTokens <= 2048 -> MEDIUM
            else -> HIGH
        }
    }
}

/** Resolved per-request thinking directive handed from the HTTP/UI layer to the inference engine. */
data class ResolvedThinkingConfig(
    val enabled: Boolean,
    /** `0` when disabled, `-1` for unlimited, or a positive cap in thinking tokens. */
    val budgetTokens: Int,
    /** True when the caller explicitly requested thinking off (so thinking-capable models suppress `<think>`). */
    val explicitlyDisabled: Boolean = false,
)

/**
 * Parses polymorphic thinking controls from Ollama (`think` + `options.thinking_budget`) and
 * OpenAI (`reasoning_effort` + `enable_thinking` + `think` + `thinking_budget`).
 */
object ThinkingParamParser {

    /**
     * Resolves an effective [ResolvedThinkingConfig].
     *
     * Priority:
     * 1. Explicit `think` JSON element (`true`, `false`, `"low"`, `"medium"`, `"high"`, `"none"`, or integer token budget)
     * 2. Explicit `reasoningEffort` string (`"none"`, `"low"`, `"medium"`, `"high"`, `"max"`)
     * 3. Explicit `enableThinking` boolean
     * 4. Explicit positive/zero `thinkingBudget`
     * 5. Server/app defaults (`defaultEnabled`, `defaultBudgetTokens`)
     */
    fun resolve(
        think: JsonElement? = null,
        reasoningEffort: String? = null,
        enableThinking: Boolean? = null,
        thinkingBudget: Int? = null,
        defaultEnabled: Boolean = false,
        defaultBudgetTokens: Int = -1,
    ): ResolvedThinkingConfig {
        val normalizedExplicitBudget = thinkingBudget?.let { clampBudget(it) }

        if (think != null && think !is JsonNull) {
            parseThinkElement(think, normalizedExplicitBudget, defaultBudgetTokens)?.let { return it }
        }

        val parsedEffort = ThinkingEffort.fromWireOrNull(reasoningEffort)
        if (parsedEffort != null) {
            return if (!parsedEffort.isEnabled) {
                ResolvedThinkingConfig(enabled = false, budgetTokens = 0, explicitlyDisabled = true)
            } else {
                val budget = normalizedExplicitBudget?.takeIf { it != 0 } ?: parsedEffort.defaultBudgetTokens
                ResolvedThinkingConfig(enabled = true, budgetTokens = budget, explicitlyDisabled = false)
            }
        }

        if (enableThinking != null) {
            return if (!enableThinking) {
                ResolvedThinkingConfig(enabled = false, budgetTokens = 0, explicitlyDisabled = true)
            } else {
                val budget = normalizedExplicitBudget?.takeIf { it != 0 }
                    ?: defaultBudgetTokens.takeIf { it != 0 }
                    ?: -1
                ResolvedThinkingConfig(enabled = true, budgetTokens = budget, explicitlyDisabled = false)
            }
        }

        if (normalizedExplicitBudget != null) {
            return if (normalizedExplicitBudget == 0) {
                ResolvedThinkingConfig(enabled = false, budgetTokens = 0, explicitlyDisabled = true)
            } else {
                ResolvedThinkingConfig(enabled = true, budgetTokens = normalizedExplicitBudget, explicitlyDisabled = false)
            }
        }

        return if (defaultEnabled) {
            ResolvedThinkingConfig(
                enabled = true,
                budgetTokens = defaultBudgetTokens.takeIf { it != 0 } ?: -1,
                explicitlyDisabled = false,
            )
        } else {
            ResolvedThinkingConfig(
                enabled = false,
                budgetTokens = 0,
                explicitlyDisabled = true,
            )
        }
    }

    private fun parseThinkElement(
        element: JsonElement,
        explicitBudget: Int?,
        defaultBudgetTokens: Int,
    ): ResolvedThinkingConfig? {
        val prim = element as? JsonPrimitive ?: return null
        prim.booleanOrNull?.let { flag ->
            return if (!flag) {
                ResolvedThinkingConfig(enabled = false, budgetTokens = 0, explicitlyDisabled = true)
            } else {
                val budget = explicitBudget?.takeIf { it != 0 }
                    ?: defaultBudgetTokens.takeIf { it != 0 }
                    ?: -1
                ResolvedThinkingConfig(enabled = true, budgetTokens = budget, explicitlyDisabled = false)
            }
        }
        if (!prim.isString) {
            prim.intOrNull?.let { numericBudget ->
                val clamped = clampBudget(numericBudget)
                return if (clamped == 0) {
                    ResolvedThinkingConfig(enabled = false, budgetTokens = 0, explicitlyDisabled = true)
                } else {
                    ResolvedThinkingConfig(enabled = true, budgetTokens = clamped, explicitlyDisabled = false)
                }
            }
        }
        val effort = ThinkingEffort.fromWireOrNull(prim.content) ?: return null
        return if (!effort.isEnabled) {
            ResolvedThinkingConfig(enabled = false, budgetTokens = 0, explicitlyDisabled = true)
        } else {
            val budget = explicitBudget?.takeIf { it != 0 } ?: effort.defaultBudgetTokens
            ResolvedThinkingConfig(enabled = true, budgetTokens = budget, explicitlyDisabled = false)
        }
    }

    private fun clampBudget(value: Int): Int = when {
        value < 0 -> -1
        value == 0 -> 0
        else -> value.coerceIn(16, 32_768)
    }
}
