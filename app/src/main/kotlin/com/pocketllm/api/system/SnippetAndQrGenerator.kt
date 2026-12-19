package com.pocketllm.api.system

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.Locale

/**
 * A square QR code rendered as a plain boolean grid instead of an Android
 * [android.graphics.Bitmap]. Keeping the raw module grid avoids Bitmap/JNI
 * allocation and lets Compose draw crisp, resolution-independent squares on a
 * [androidx.compose.foundation.Canvas] (or any other renderer).
 *
 * The grid is module-level (not pixel-level): each entry is one QR module and the
 * four-module quiet zone is included, so the matrix has a white border built in.
 *
 * @property size number of modules per side; `0` represents "no QR code".
 * @property bits row-major boolean modules, `bits[y * size + x]`; `true` means a
 *   dark module.
 */
data class QrMatrix(
    val size: Int,
    val bits: BooleanArray,
) {
    /** Returns whether the module at column [x], row [y] is dark. Out-of-range is white. */
    fun isDark(x: Int, y: Int): Boolean {
        if (x !in 0 until size || y !in 0 until size) return false
        val index = y * size + x
        return index in bits.indices && bits[index]
    }

    /** Operator alias for [isDark], allowing `matrix[x, y]`. */
    operator fun get(x: Int, y: Int): Boolean = isDark(x, y)

    /** `true` when this is the empty placeholder matrix. */
    val isEmpty: Boolean
        get() = size <= 0 || bits.isEmpty()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrMatrix) return false
        return size == other.size && bits.contentEquals(other.bits)
    }

    override fun hashCode(): Int = 31 * size + bits.contentHashCode()
}

/**
 * Builds QR codes for copy-ready client URLs without touching Android graphics.
 */
object QrGenerator {
    private const val QUIET_ZONE_MODULES = 4
    private val EMPTY_MATRIX = QrMatrix(size = 0, bits = BooleanArray(0))
    private val writer = QRCodeWriter()

    /**
     * Encodes [content] as a QR code and returns its module matrix.
     *
     * The matrix includes a four-module quiet zone. Blank input or content that
     * cannot be encoded returns an empty matrix (`size == 0`) rather than throwing,
     * so callers can safely feed untrusted model output into a preview.
     */
    fun generate(content: String): QrMatrix {
        val payload = content.trim()
        if (payload.isEmpty()) return EMPTY_MATRIX
        return try {
            val hints = mapOf<EncodeHintType, Any>(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to QUIET_ZONE_MODULES,
            )
            // A non-positive requested size makes ZXing emit the unscaled module
            // matrix (one BitMatrix pixel per module) with the quiet zone included.
            val matrix = writer.encode(payload, BarcodeFormat.QR_CODE, 0, 0, hints)
            val width = matrix.width
            val height = matrix.height
            if (width <= 0 || height <= 0) return EMPTY_MATRIX
            val size = maxOf(width, height)
            val bits = BooleanArray(size * size)
            for (y in 0 until height) {
                val rowOffset = y * size
                for (x in 0 until width) {
                    if (matrix.get(x, y)) bits[rowOffset + x] = true
                }
            }
            QrMatrix(size, bits)
        } catch (e: Exception) {
            EMPTY_MATRIX
        }
    }

    /** Alias for [generate]. */
    fun encode(content: String): QrMatrix = generate(content)
}

/** Compatibility name for callers that refer to the QR helper as a generator object. */
object QrCodeGenerator {
    /** Alias for [QrGenerator.generate]. */
    fun generate(content: String): QrMatrix = QrGenerator.generate(content)

    /** Alias for [QrGenerator.generate]. */
    fun encode(content: String): QrMatrix = QrGenerator.generate(content)
}

/**
 * Copy-ready client snippets for talking to the embedded server from a laptop or
 * desktop on the same LAN. Every function returns plain text suitable for a
 * clipboard "Copy" action; optional API keys are omitted when null or blank.
 */
object ClientSnippetGenerator {

    /**
     * Ollama CLI one-liner. Sets `OLLAMA_HOST` for the invocation so no global
     * configuration is changed.
     */
    fun ollamaCli(baseUrl: String, modelId: String): String {
        val base = normalizeBaseUrl(baseUrl)
        val model = modelId.trim()
        return "OLLAMA_HOST=${shellQuote(base)} ollama run ${shellQuote(model)}"
    }

    /** `curl` request against the Ollama-compatible `POST /api/chat` endpoint. */
    fun curlOllamaChat(baseUrl: String, modelId: String, apiKey: String? = null): String =
        curlChat(
            base = normalizeBaseUrl(baseUrl),
            endpointPath = "/api/chat",
            modelId = modelId,
            apiKey = apiKey,
        )

    /** `curl` request against the OpenAI-compatible `POST /v1/chat/completions` endpoint. */
    fun curlOpenAiChat(baseUrl: String, modelId: String, apiKey: String? = null): String =
        curlChat(
            base = normalizeBaseUrl(baseUrl),
            endpointPath = "/v1/chat/completions",
            modelId = modelId,
            apiKey = apiKey,
        )

    /** Python 3 stdlib (`urllib`) client for the Ollama-compatible chat endpoint. */
    fun pythonOllama(baseUrl: String, modelId: String, apiKey: String? = null): String =
        pythonChat(
            base = normalizeBaseUrl(baseUrl),
            endpointPath = "/api/chat",
            modelId = modelId,
            apiKey = apiKey,
            printExpression = "result[\"message\"][\"content\"]",
        )

    /** Python 3 stdlib (`urllib`) client for the OpenAI-compatible chat endpoint. */
    fun pythonOpenAi(baseUrl: String, modelId: String, apiKey: String? = null): String =
        pythonChat(
            base = normalizeBaseUrl(baseUrl),
            endpointPath = "/v1/chat/completions",
            modelId = modelId,
            apiKey = apiKey,
            printExpression = "result[\"choices\"][0][\"message\"][\"content\"]",
        )

    /** Copy-ready `curl` snippet calling `POST /v1/systemone` for System One decision models. */
    fun curlSystemOne(baseUrl: String, modelId: String, apiKey: String? = null): String {
        val base = normalizeBaseUrl(baseUrl)
        val payload = """{"model":${jsonString(modelId.trim())},"state":"Checkout returned HTTP 500 since 9am.","questions":{"label":{"type":"choice","instructions":"Which team owns this ticket?","criteria":{"billing":"Payments & refunds","bug":"Software errors","account":"Login & access"}}}}"""
        val headers = headerLines(apiKey)
        return buildString {
            append("curl -sS -X POST ").append(shellQuote("$base/v1/systemone")).append(" \\\n")
            for (header in headers) {
                append("  -H ").append(shellQuote(header)).append(" \\\n")
            }
            append("  -d ").append(shellQuote(payload))
        }
    }

    private fun curlChat(
        base: String,
        endpointPath: String,
        modelId: String,
        apiKey: String?,
    ): String {
        val payload = chatPayload(modelId)
        val headers = headerLines(apiKey)
        return buildString {
            append("curl -sS -X POST ").append(shellQuote(base + endpointPath)).append(" \\\n")
            for (header in headers) {
                append("  -H ").append(shellQuote(header)).append(" \\\n")
            }
            append("  -d ").append(shellQuote(payload))
        }
    }

    private fun pythonChat(
        base: String,
        endpointPath: String,
        modelId: String,
        apiKey: String?,
        printExpression: String,
    ): String {
        val key = normalizeApiKey(apiKey)
        val headers = if (key == null) {
            """{"Content-Type": "application/json"}"""
        } else {
            """{"Content-Type": "application/json", "Authorization": ${jsonString("Bearer $key")}}"""
        }
        val path = endpointPath
        return """
            import json
            import urllib.request

            BASE_URL = ${jsonString(base)}
            MODEL = ${jsonString(modelId.trim())}
            HEADERS = $headers

            payload = {
                "model": MODEL,
                "messages": [{"role": "user", "content": "Hello from PhoneLLMAPI!"}],
                "stream": False,
            }
            request = urllib.request.Request(
                f"{BASE_URL}$path",
                data=json.dumps(payload).encode("utf-8"),
                headers=HEADERS,
                method="POST",
            )
            with urllib.request.urlopen(request, timeout=120) as response:
                result = json.loads(response.read().decode("utf-8"))
            print($printExpression)
        """.trimIndent()
    }

    private fun chatPayload(modelId: String): String =
        """{"model":${jsonString(modelId.trim())},"messages":[{"role":"user","content":"Hello from PhoneLLMAPI!"}],"stream":false}"""

    private fun headerLines(apiKey: String?): List<String> = buildList {
        add("Content-Type: application/json")
        val key = normalizeApiKey(apiKey)
        if (key != null) add("Authorization: Bearer $key")
    }

    private fun normalizeBaseUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        return trimmed.ifEmpty { "http://127.0.0.1:11434" }
    }

    private fun normalizeApiKey(apiKey: String?): String? =
        apiKey?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Quotes [value] for POSIX shells. Safe characters stay bare; anything else
     * is wrapped in single quotes with embedded single quotes escaped.
     */
    private fun shellQuote(value: String): String {
        if (value.isEmpty()) return "''"
        val safe = value.all { ch ->
            ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "_-./:@%+=,"
        }
        if (safe) return value
        return "'" + value.replace("'", "'\\''") + "'"
    }

    /** Produces a JSON (and Python) double-quoted string literal with safe escapes. */
    private fun jsonString(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> {
                    if (ch.code < 0x20 || ch.code == 0x7F) {
                        append("\\u").append(String.format(Locale.ROOT, "%04x", ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }
}

/**
 * Umbrella facade matching the file name: QR generation plus the copy-ready client
 * snippets, delegating to [QrGenerator] and [ClientSnippetGenerator].
 */
object SnippetAndQrGenerator {
    fun generateQr(content: String): QrMatrix = QrGenerator.generate(content)

    fun generateQrMatrix(content: String): QrMatrix = QrGenerator.generate(content)

    fun ollamaCli(baseUrl: String, modelId: String): String =
        ClientSnippetGenerator.ollamaCli(baseUrl, modelId)

    fun curlOllamaChat(baseUrl: String, modelId: String, apiKey: String? = null): String =
        ClientSnippetGenerator.curlOllamaChat(baseUrl, modelId, apiKey)

    fun curlOpenAiChat(baseUrl: String, modelId: String, apiKey: String? = null): String =
        ClientSnippetGenerator.curlOpenAiChat(baseUrl, modelId, apiKey)

    fun pythonOllama(baseUrl: String, modelId: String, apiKey: String? = null): String =
        ClientSnippetGenerator.pythonOllama(baseUrl, modelId, apiKey)

    fun pythonOpenAi(baseUrl: String, modelId: String, apiKey: String? = null): String =
        ClientSnippetGenerator.pythonOpenAi(baseUrl, modelId, apiKey)

    fun curlSystemOne(baseUrl: String, modelId: String, apiKey: String? = null): String =
        ClientSnippetGenerator.curlSystemOne(baseUrl, modelId, apiKey)
}
