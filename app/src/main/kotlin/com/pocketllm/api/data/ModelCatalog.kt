package com.pocketllm.api.data

/**
 * How a catalog model fits on a phone, used to group the model picker.
 *
 * @property labelKo short Korean label shown in the UI.
 */
enum class ModelTier(val labelKo: String) {
    ULTRA_LIGHT("초경량"),
    SWEET_SPOT("추천"),
    FLAGSHIP("플래그십"),
    EMBEDDING("임베딩"),
}

/**
 * A single downloadable model from the curated catalog.
 *
 * The metadata mirrors what Ollama-style clients need (`ollamaTag`, parameter size,
 * quantization, context length) and what the downloader needs (Hugging Face repo,
 * GGUF file name and a direct resolve URL).
 *
 * @property ollamaTag identifier used on the Ollama-compatible API (`name:tag`).
 * @property displayName human-friendly name shown in the UI.
 * @property repoId Hugging Face repository id (`owner/name`).
 * @property fileName GGUF file name inside the repository.
 * @property directDownloadUrl direct `resolve/main` download URL.
 * @property approxBytes approximate GGUF file size in bytes (used for memory/RAM hints).
 * @property paramSize parameter count label (for example `4B` or `E2B (2.3B)`).
 * @property quantization GGUF quantization label, always `Q4_K_M` for this catalog.
 * @property family model family name used for prompt-template defaults.
 * @property contextLength maximum context length advertised by the model.
 * @property minRamGb minimum device RAM in GB recommended for a comfortable run.
 * @property supportsThinking whether the model emits reasoning / thinking tokens.
 * @property isEmbeddingModel whether the model produces embeddings instead of text.
 * @property tier picker grouping.
 * @property descriptionKo one-line Korean description.
 */
data class CatalogModel(
    val ollamaTag: String,
    val displayName: String,
    val repoId: String,
    val fileName: String,
    val directDownloadUrl: String,
    val approxBytes: Long,
    val paramSize: String,
    val quantization: String,
    val family: String,
    val contextLength: Int,
    val minRamGb: Double,
    val supportsThinking: Boolean,
    val isEmbeddingModel: Boolean,
    val tier: ModelTier,
    val descriptionKo: String,
)

/**
 * Curated 2026 model catalog: 10 verified Hugging Face GGUF repositories sized for
 * mobile devices. Every entry is a Q4_K_M quantization so that it fits in phone RAM
 * alongside a reasonable KV cache.
 */
object ModelCatalog {

    private const val HF_PREFIX = "https://huggingface.co"

    private fun hfUrl(repoId: String, fileName: String): String =
        "$HF_PREFIX/$repoId/resolve/main/$fileName"

    /** Model 1: Qwen3.5 4B flagship with thinking and very long context. */
    private val QWEN35_4B = CatalogModel(
        ollamaTag = "qwen3.5:4b",
        displayName = "Qwen3.5 4B",
        repoId = "unsloth/Qwen3.5-4B-GGUF",
        fileName = "Qwen3.5-4B-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("unsloth/Qwen3.5-4B-GGUF", "Qwen3.5-4B-Q4_K_M.gguf"),
        approxBytes = 2740937888L,
        paramSize = "4B",
        quantization = "Q4_K_M",
        family = "Qwen3.5",
        contextLength = 262144,
        minRamGb = 4.5,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.FLAGSHIP,
        descriptionKo = "Qwen3.5 4B 추론 모델. 262K 컨텍스트와 thinking을 지원하는 최신 플래그십.",
    )

    /** Model 2: Gemma 4 E2B instruct flagship. */
    private val GEMMA4_E2B = CatalogModel(
        ollamaTag = "gemma4:e2b",
        displayName = "Gemma 4 E2B",
        repoId = "unsloth/gemma-4-E2B-it-GGUF",
        fileName = "gemma-4-E2B-it-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("unsloth/gemma-4-E2B-it-GGUF", "gemma-4-E2B-it-Q4_K_M.gguf"),
        approxBytes = 3106738272L,
        paramSize = "E2B (2.3B)",
        quantization = "Q4_K_M",
        family = "Gemma 4",
        contextLength = 131072,
        minRamGb = 5.0,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.FLAGSHIP,
        descriptionKo = "Gemma 4 E2B instruct. 131K 컨텍스트와 thinking을 갖춘 구글 플래그십.",
    )

    /** Model 3: Qwen3 1.7B sweet spot with thinking. */
    private val QWEN3_17B = CatalogModel(
        ollamaTag = "qwen3:1.7b",
        displayName = "Qwen3 1.7B",
        repoId = "unsloth/Qwen3-1.7B-GGUF",
        fileName = "Qwen3-1.7B-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("unsloth/Qwen3-1.7B-GGUF", "Qwen3-1.7B-Q4_K_M.gguf"),
        approxBytes = 1107409472L,
        paramSize = "1.7B",
        quantization = "Q4_K_M",
        family = "Qwen3",
        contextLength = 32768,
        minRamGb = 2.0,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "1.7B급 Qwen3. thinking 지원과 2GB RAM으로 균형 잡힌 추천 모델.",
    )

    /** Model 4: DeepSeek-R1 distill 1.5B. */
    private val DEEPSEEK_R1_15B = CatalogModel(
        ollamaTag = "deepseek-r1:1.5b",
        displayName = "DeepSeek-R1 1.5B",
        repoId = "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
        fileName = "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
        directDownloadUrl = hfUrl(
            "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
            "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
        ),
        approxBytes = 1117320800L,
        paramSize = "1.5B",
        quantization = "Q4_K_M",
        family = "DeepSeek-R1",
        contextLength = 131072,
        minRamGb = 2.0,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "DeepSeek-R1 추론을 Qwen 1.5B로 증류한 모델. 2GB RAM에서 긴 사고 과정을 제공.",
    )

    /** Model 5: Gemma 3 1B lightweight instruct. */
    private val GEMMA3_1B = CatalogModel(
        ollamaTag = "gemma3:1b",
        displayName = "Gemma 3 1B",
        repoId = "ggml-org/gemma-3-1b-it-GGUF",
        fileName = "gemma-3-1b-it-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("ggml-org/gemma-3-1b-it-GGUF", "gemma-3-1b-it-Q4_K_M.gguf"),
        approxBytes = 806058240L,
        paramSize = "1B",
        quantization = "Q4_K_M",
        family = "Gemma 3",
        contextLength = 32768,
        minRamGb = 1.5,
        supportsThinking = false,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "Gemma 3 1B instruct. 1.5GB RAM 기기에서 빠른 일상 대화에 적합.",
    )

    /** Model 6: Llama 3.2 3B instruct. */
    private val LLAMA32_3B = CatalogModel(
        ollamaTag = "llama3.2:3b",
        displayName = "Llama 3.2 3B",
        repoId = "bartowski/Llama-3.2-3B-Instruct-GGUF",
        fileName = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
        directDownloadUrl = hfUrl(
            "bartowski/Llama-3.2-3B-Instruct-GGUF",
            "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
        ),
        approxBytes = 2019377696L,
        paramSize = "3B",
        quantization = "Q4_K_M",
        family = "Llama 3.2",
        contextLength = 131072,
        minRamGb = 3.0,
        supportsThinking = false,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "Llama 3.2 3B instruct. 131K 컨텍스트와 한국어·다국어 대화에 안정적.",
    )

    /** Model 7: Gemma 3 4B instruct. */
    private val GEMMA3_4B = CatalogModel(
        ollamaTag = "gemma3:4b",
        displayName = "Gemma 3 4B",
        repoId = "bartowski/google_gemma-3-4b-it-GGUF",
        fileName = "google_gemma-3-4b-it-Q4_K_M.gguf",
        directDownloadUrl = hfUrl(
            "bartowski/google_gemma-3-4b-it-GGUF",
            "google_gemma-3-4b-it-Q4_K_M.gguf",
        ),
        approxBytes = 2489758112L,
        paramSize = "4B",
        quantization = "Q4_K_M",
        family = "Gemma 3",
        contextLength = 131072,
        minRamGb = 4.0,
        supportsThinking = false,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "Gemma 3 4B instruct. 4GB RAM에서 높은 품질의 멀티링구얼 대화를 제공.",
    )

    /** Model 8: Qwen3 0.6B ultra-light thinking model. */
    private val QWEN3_06B = CatalogModel(
        ollamaTag = "qwen3:0.6b",
        displayName = "Qwen3 0.6B",
        repoId = "unsloth/Qwen3-0.6B-GGUF",
        fileName = "Qwen3-0.6B-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("unsloth/Qwen3-0.6B-GGUF", "Qwen3-0.6B-Q4_K_M.gguf"),
        approxBytes = 396705472L,
        paramSize = "0.6B",
        quantization = "Q4_K_M",
        family = "Qwen3",
        contextLength = 32768,
        minRamGb = 1.0,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.ULTRA_LIGHT,
        descriptionKo = "0.6B Qwen3. 1GB RAM에서도 thinking을 지원하는 초경량 모델.",
    )

    /** Model 9: SmolLM2 360M ultra-light chat model. */
    private val SMOLLM2_360M = CatalogModel(
        ollamaTag = "smollm2:360m",
        displayName = "SmolLM2 360M",
        repoId = "bartowski/SmolLM2-360M-Instruct-GGUF",
        fileName = "SmolLM2-360M-Instruct-Q4_K_M.gguf",
        directDownloadUrl = hfUrl(
            "bartowski/SmolLM2-360M-Instruct-GGUF",
            "SmolLM2-360M-Instruct-Q4_K_M.gguf",
        ),
        approxBytes = 270590880L,
        paramSize = "360M",
        quantization = "Q4_K_M",
        family = "SmolLM2",
        contextLength = 8192,
        minRamGb = 0.5,
        supportsThinking = false,
        isEmbeddingModel = false,
        tier = ModelTier.ULTRA_LIGHT,
        descriptionKo = "360M SmolLM2 instruct. 0.5GB RAM으로도 돌아가는 가장 가벼운 채팅 모델.",
    )

    /** Model 10: Nomic Embed Text v1.5 embedding model. */
    private val NOMIC_EMBED = CatalogModel(
        ollamaTag = "nomic-embed-text:v1.5",
        displayName = "Nomic Embed Text v1.5",
        repoId = "nomic-ai/nomic-embed-text-v1.5-GGUF",
        fileName = "nomic-embed-text-v1.5.Q4_K_M.gguf",
        directDownloadUrl = hfUrl(
            "nomic-ai/nomic-embed-text-v1.5-GGUF",
            "nomic-embed-text-v1.5.Q4_K_M.gguf",
        ),
        approxBytes = 84106624L,
        paramSize = "137M",
        quantization = "Q4_K_M",
        family = "Nomic Embed",
        contextLength = 8192,
        minRamGb = 0.2,
        supportsThinking = false,
        isEmbeddingModel = true,
        tier = ModelTier.EMBEDDING,
        descriptionKo = "137M Nomic 임베딩 모델. RAG·문서 검색용 8192 컨텍스트 임베딩을 생성.",
    )

    /** Every catalog entry, in picker order. */
    val all: List<CatalogModel> = listOf(
        QWEN35_4B,
        GEMMA4_E2B,
        QWEN3_17B,
        DEEPSEEK_R1_15B,
        GEMMA3_1B,
        LLAMA32_3B,
        GEMMA3_4B,
        QWEN3_06B,
        SMOLLM2_360M,
        NOMIC_EMBED,
    )

    /** Alias of [all] for UI code that refers to the catalog as `ModelCatalog.models`. */
    val models: List<CatalogModel> get() = all

    private val byTag: Map<String, CatalogModel> = all.associateBy { it.ollamaTag.lowercase() }

    private val byFileName: Map<String, CatalogModel> = all.associateBy { it.fileName.lowercase() }

    /** Looks up a catalog entry by its GGUF file name (case-insensitive). */
    fun findByFileName(fileName: String): CatalogModel? =
        byFileName[fileName.trim().lowercase()]

    /**
     * Resolves [query] against the catalog. Accepts an Ollama tag (`qwen3:1.7b`), a tag
     * without the explicit variant (`qwen3`, `nomic-embed-text`), the `:latest` alias,
     * a display name, the GGUF file name or the Hugging Face repo id. Matching is
     * case-insensitive and ignores a trailing `.gguf`.
     */
    fun findByTagOrName(query: String): CatalogModel? {
        val normalized = query.trim().lowercase().removeSuffix(".gguf")
        if (normalized.isEmpty()) return null

        byTag[normalized]?.let { return it }
        byTag[normalized.removeSuffix(":latest")]?.let { return it }

        // Bare family name without a variant: pick the first catalog entry for that base.
        if (':' !in normalized) {
            all.firstOrNull { it.ollamaTag.substringBefore(':').lowercase() == normalized }
                ?.let { return it }
        }

        findByFileName(normalized)?.let { return it }
        all.firstOrNull { it.displayName.equals(normalized, ignoreCase = true) }?.let { return it }
        all.firstOrNull { it.repoId.equals(normalized, ignoreCase = true) }?.let { return it }
        return null
    }
}
