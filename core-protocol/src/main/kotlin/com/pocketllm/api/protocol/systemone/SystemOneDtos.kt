package com.pocketllm.api.protocol.systemone

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Wire DTOs for the System One Decision API (`POST /v1/systemone`, also aliased at `/api/systemone`),
 * compatible with TypeSafe AI Jev, Ollama v0.35+ System One, and llama.cpp decision server.
 */

@Serializable
data class SystemOneQuestion(
    val type: String,
    val instructions: JsonElement? = null,
    val criteria: JsonElement? = null,
    val multiple: Boolean = false,
)

@Serializable
data class SystemOneRequest(
    val model: String,
    val state: JsonElement? = null,
    val questions: Map<String, SystemOneQuestion>,
    val images: List<String>? = null,
    @SerialName("keep_alive") val keepAlive: JsonElement? = null,
)

@Serializable
data class SystemOneAnswer(
    val type: String,
    val choice: String? = null,
    val choices: List<String>? = null,
    val score: Double? = null,
    val noul: Double? = null,
    val legend: Map<String, JsonElement>? = null,
    val probabilities: Map<String, Double>? = null,
    val confidence: Double? = null,
)

@Serializable
data class SystemOneUsage(
    @SerialName("input_tokens") val inputTokens: Int,
    @SerialName("output_tokens") val outputTokens: Int = 1,
)

@Serializable
data class SystemOneResponse(
    val model: String,
    val answers: Map<String, SystemOneAnswer>,
    val usage: SystemOneUsage,
)

/** One normalized option extracted from a [SystemOneQuestion]'s `criteria`. */
data class NormalizedDecisionOption(
    val key: String,
    val description: String?,
    val rawDescription: JsonElement?,
)

/** Helpers to validate and normalize System One `choice`, `score`, and `noul` questions. */
object SystemOneNormalizer {

    fun parseOptions(question: SystemOneQuestion): List<NormalizedDecisionOption> {
        val kind = question.type.trim().lowercase()
        val criteria = question.criteria
        return when (kind) {
            "choice" -> parseChoiceOptions(criteria)
            "score" -> parseScoreOptions(criteria)
            "noul" -> parseNoulOptions(criteria)
            else -> throw IllegalArgumentException(
                "Unsupported System One question type '${question.type}' (supported: choice, score, noul)",
            )
        }
    }

    fun elementToDisplayText(element: JsonElement?): String? = when (element) {
        null, is JsonNull -> null
        is JsonPrimitive -> element.content
        else -> element.toString()
    }

    private fun parseChoiceOptions(criteria: JsonElement?): List<NormalizedDecisionOption> {
        val options = when (criteria) {
            is JsonObject -> criteria.entries.map { (k, v) ->
                NormalizedDecisionOption(
                    key = k,
                    description = elementToDisplayText(v),
                    rawDescription = v.takeUnless { it is JsonNull },
                )
            }
            is JsonArray -> criteria.mapIndexed { idx, el ->
                val text = elementToDisplayText(el)?.takeIf { it.isNotBlank() } ?: idx.toString()
                NormalizedDecisionOption(
                    key = text,
                    description = null,
                    rawDescription = null,
                )
            }
            else -> throw IllegalArgumentException("Choice question requires 'criteria' as an object or non-empty array")
        }
        if (options.size < 2) {
            throw IllegalArgumentException("Choice question requires at least 2 options")
        }
        return options
    }

    private fun parseScoreOptions(criteria: JsonElement?): List<NormalizedDecisionOption> {
        val options = when (criteria) {
            is JsonArray -> criteria.mapIndexed { idx, el ->
                NormalizedDecisionOption(
                    key = idx.toString(),
                    description = elementToDisplayText(el) ?: idx.toString(),
                    rawDescription = el,
                )
            }
            is JsonObject -> criteria.entries.mapIndexed { idx, (k, v) ->
                NormalizedDecisionOption(
                    key = k.ifBlank { idx.toString() },
                    description = elementToDisplayText(v) ?: k,
                    rawDescription = v,
                )
            }
            else -> throw IllegalArgumentException("Score question requires 'criteria' with 2-10 ordered levels")
        }
        if (options.size !in 2..10) {
            throw IllegalArgumentException("Score question requires between 2 and 10 levels (got ${options.size})")
        }
        return options
    }

    private fun parseNoulOptions(criteria: JsonElement?): List<NormalizedDecisionOption> {
        val obj = criteria as? JsonObject
        val trueEl = obj?.get("true") ?: obj?.get("yes")
        val falseEl = obj?.get("false") ?: obj?.get("no")
        return listOf(
            NormalizedDecisionOption(
                key = "true",
                description = elementToDisplayText(trueEl),
                rawDescription = trueEl?.takeUnless { it is JsonNull },
            ),
            NormalizedDecisionOption(
                key = "false",
                description = elementToDisplayText(falseEl),
                rawDescription = falseEl?.takeUnless { it is JsonNull },
            ),
        )
    }
}
