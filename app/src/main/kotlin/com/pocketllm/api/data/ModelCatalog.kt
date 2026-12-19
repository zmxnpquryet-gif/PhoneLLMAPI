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
 * A single downloadable model from the curated late-2026 mobile GGUF catalog.
 *
 * Every entry points to a live, verified Hugging Face `resolve/main` GGUF artifact
 * whose architecture is natively supported by upstream `llama.cpp` master (`1.2.0-dev` /
 * `ggml 1.3.0`).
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
 * Curated 2026-12 mobile GGUF catalog: 12 verified Hugging Face GGUF models covering
 * Qwen3.5 (0.8B/2B/4B/9B), Gemma 4 (E2B/E4B), LiquidAI LFM3 1.7B, LG EXAONE 4.0 1.2B,
 * Mistral Ministral 3 3B, IBM Granite 4.2 3B, EmbeddingGemma 2, and Qwen3-Embedding 0.6B.
 *
 * Unsloth Dynamic 2.0 (`UD-Q4_K_XL`) is preferred where published for higher accuracy per byte
 * than uniform Q4_K_M while keeping mobile RAM footprint tight.
 */
object ModelCatalog {

    private const val HF_PREFIX = "https://huggingface.co"

    private fun hfUrl(repoId: String, fileName: String): String =
        "$HF_PREFIX/$repoId/resolve/main/$fileName"

    // -------------------------------------------------------------------------
    // Flagship (8GB ~ 16GB RAM smartphones)
    // -------------------------------------------------------------------------

    private val QWEN35_4B = CatalogModel(
        ollamaTag = "qwen3.5:4b",
        displayName = "Qwen3.5 4B",
        repoId = "unsloth/Qwen3.5-4B-GGUF",
        fileName = "Qwen3.5-4B-UD-Q4_K_XL.gguf",
        directDownloadUrl = hfUrl("unsloth/Qwen3.5-4B-GGUF", "Qwen3.5-4B-UD-Q4_K_XL.gguf"),
        approxBytes = 2_912_109_728L,
        paramSize = "4B",
        quantization = "UD-Q4_K_XL",
        family = "Qwen3.5",
        contextLength = 262_144,
        minRamGb = 4.5,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.FLAGSHIP,
        descriptionKo = "8~12GB 스마트폰 올라운더 1티어. Unsloth Dynamic 2.0 양자화, 262K 컨텍스트·Thinking·한국어 최상급.",
    )

    private val GEMMA4_E2B = CatalogModel(
        ollamaTag = "gemma4:e2b",
        displayName = "Gemma 4 E2B IT",
        repoId = "unsloth/gemma-4-E2B-it-GGUF",
        fileName = "gemma-4-E2B-it-UD-Q4_K_XL.gguf",
        directDownloadUrl = hfUrl("unsloth/gemma-4-E2B-it-GGUF", "gemma-4-E2B-it-UD-Q4_K_XL.gguf"),
        approxBytes = 3_184_496_736L,
        paramSize = "E2B (2.3B eff)",
        quantization = "UD-Q4_K_XL",
        family = "Gemma 4",
        contextLength = 131_072,
        minRamGb = 5.0,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.FLAGSHIP,
        descriptionKo = "구글 2026 온디바이스 전용 Gemma 4 E2B. 네이티브 system 역할, 128K 컨텍스트, Thinking·도구 호출 지원.",
    )

    private val GEMMA4_E4B = CatalogModel(
        ollamaTag = "gemma4:e4b",
        displayName = "Gemma 4 E4B IT",
        repoId = "unsloth/gemma-4-E4B-it-GGUF",
        fileName = "gemma-4-E4B-it-UD-Q4_K_XL.gguf",
        directDownloadUrl = hfUrl("unsloth/gemma-4-E4B-it-GGUF", "gemma-4-E4B-it-UD-Q4_K_XL.gguf"),
        approxBytes = 5_126_306_944L,
        paramSize = "E4B (4.5B eff)",
        quantization = "UD-Q4_K_XL",
        family = "Gemma 4",
        contextLength = 131_072,
        minRamGb = 7.5,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.FLAGSHIP,
        descriptionKo = "12GB+ 플래그십 폰용 구글 Gemma 4 E4B. 고난도 추론·코딩·다국어 품질이 모바일 최상위권.",
    )

    private val QWEN35_9B = CatalogModel(
        ollamaTag = "qwen3.5:9b",
        displayName = "Qwen3.5 9B",
        repoId = "unsloth/Qwen3.5-9B-GGUF",
        fileName = "Qwen3.5-9B-UD-Q4_K_XL.gguf",
        directDownloadUrl = hfUrl("unsloth/Qwen3.5-9B-GGUF", "Qwen3.5-9B-UD-Q4_K_XL.gguf"),
        approxBytes = 5_966_095_584L,
        paramSize = "9B",
        quantization = "UD-Q4_K_XL",
        family = "Qwen3.5",
        contextLength = 262_144,
        minRamGb = 9.0,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.FLAGSHIP,
        descriptionKo = "16GB RAM 플래그십 스마트폰 끝판왕. Q4_0 KV 캐시 + Shizuku RAM 정리와 함께 사용 권장.",
    )

    // -------------------------------------------------------------------------
    // Sweet-Spot (6GB ~ 8GB RAM daily drivers)
    // -------------------------------------------------------------------------

    private val QWEN35_2B = CatalogModel(
        ollamaTag = "qwen3.5:2b",
        displayName = "Qwen3.5 2B",
        repoId = "unsloth/Qwen3.5-2B-GGUF",
        fileName = "Qwen3.5-2B-UD-Q4_K_XL.gguf",
        directDownloadUrl = hfUrl("unsloth/Qwen3.5-2B-GGUF", "Qwen3.5-2B-UD-Q4_K_XL.gguf"),
        approxBytes = 1_339_752_704L,
        paramSize = "2B",
        quantization = "UD-Q4_K_XL",
        family = "Qwen3.5",
        contextLength = 262_144,
        minRamGb = 2.5,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "1.3GB대 최강 데일리 모델. 빠른 생성 속도와 Thinking·한국어 성능을 균형 있게 확보.",
    )

    private val LFM3_17B = CatalogModel(
        ollamaTag = "lfm3:1.7b",
        displayName = "Liquid LFM3 1.7B",
        repoId = "LiquidAI/LFM3-1.7B-GGUF",
        fileName = "LFM3-1.7B-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("LiquidAI/LFM3-1.7B-GGUF", "LFM3-1.7B-Q4_K_M.gguf"),
        approxBytes = 1_099_627_808L,
        paramSize = "1.7B",
        quantization = "Q4_K_M",
        family = "LFM3",
        contextLength = 262_144,
        minRamGb = 2.0,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "Liquid AI 2026 하이브리드 아키텍처. 모바일 CPU tok/s 압도적 최상위권 + 262K 컨텍스트.",
    )

    private val MINISTRAL3_3B = CatalogModel(
        ollamaTag = "ministral-3:3b",
        displayName = "Ministral 3 3B",
        repoId = "unsloth/Ministral-3-3B-Instruct-2512-GGUF",
        fileName = "Ministral-3-3B-Instruct-2512-UD-Q4_K_XL.gguf",
        directDownloadUrl = hfUrl(
            "unsloth/Ministral-3-3B-Instruct-2512-GGUF",
            "Ministral-3-3B-Instruct-2512-UD-Q4_K_XL.gguf",
        ),
        approxBytes = 2_191_963_424L,
        paramSize = "3B",
        quantization = "UD-Q4_K_XL",
        family = "Ministral 3",
        contextLength = 262_144,
        minRamGb = 3.5,
        supportsThinking = false,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "Mistral 엣지 전용 Ministral 3 3B (Apache 2.0). 256K 컨텍스트와 JSON·도구 호출 안정성 우수.",
    )

    private val GRANITE42_3B = CatalogModel(
        ollamaTag = "granite4.2:3b",
        displayName = "Granite 4.2 3B",
        repoId = "ibm-granite/granite-4.2-3b-GGUF",
        fileName = "granite-4.2-3b-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("ibm-granite/granite-4.2-3b-GGUF", "granite-4.2-3b-Q4_K_M.gguf"),
        approxBytes = 2_244_011_552L,
        paramSize = "3B",
        quantization = "Q4_K_M",
        family = "Granite 4.2",
        contextLength = 131_072,
        minRamGb = 3.5,
        supportsThinking = false,
        isEmbeddingModel = false,
        tier = ModelTier.SWEET_SPOT,
        descriptionKo = "IBM 2026.08 하이브리드 Mamba2 3B SLM. 긴 컨텍스트에서도 KV 메모리 증가가 극도로 낮음.",
    )

    // -------------------------------------------------------------------------
    // Ultra-Light (sub-1GB fast & Korean-specialized edge models)
    // -------------------------------------------------------------------------

    private val EXAONE4_12B = CatalogModel(
        ollamaTag = "exaone4:1.2b",
        displayName = "EXAONE 4.0 1.2B",
        repoId = "LGAI-EXAONE/EXAONE-4.0-1.2B-GGUF",
        fileName = "EXAONE-4.0-1.2B-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("LGAI-EXAONE/EXAONE-4.0-1.2B-GGUF", "EXAONE-4.0-1.2B-Q4_K_M.gguf"),
        approxBytes = 812_437_792L,
        paramSize = "1.2B",
        quantization = "Q4_K_M",
        family = "EXAONE 4.0",
        contextLength = 65_536,
        minRamGb = 1.5,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.ULTRA_LIGHT,
        descriptionKo = "LG AI 연구원 공식 한국어 특화 하이브리드 추론 모델. 800MB급에서 최강 한국어 자연스러움.",
    )

    private val QWEN35_08B = CatalogModel(
        ollamaTag = "qwen3.5:0.8b",
        displayName = "Qwen3.5 0.8B",
        repoId = "unsloth/Qwen3.5-0.8B-GGUF",
        fileName = "Qwen3.5-0.8B-UD-Q4_K_XL.gguf",
        directDownloadUrl = hfUrl("unsloth/Qwen3.5-0.8B-GGUF", "Qwen3.5-0.8B-UD-Q4_K_XL.gguf"),
        approxBytes = 558_772_480L,
        paramSize = "0.8B",
        quantization = "UD-Q4_K_XL",
        family = "Qwen3.5",
        contextLength = 262_144,
        minRamGb = 1.2,
        supportsThinking = true,
        isEmbeddingModel = false,
        tier = ModelTier.ULTRA_LIGHT,
        descriptionKo = "550MB 초경량 Qwen3.5. 저사양 기기·초저지연 API 테스트용으로도 Thinking과 다국어 지원.",
    )

    // -------------------------------------------------------------------------
    // Embeddings (2026 SOTA multilingual RAG via /api/embed & /v1/embeddings)
    // -------------------------------------------------------------------------

    private val EMBEDDING_GEMMA2 = CatalogModel(
        ollamaTag = "embeddinggemma2",
        displayName = "EmbeddingGemma 2",
        repoId = "ggml-org/embeddinggemma-2-GGUF",
        fileName = "embeddinggemma-2-Q8_0.gguf",
        directDownloadUrl = hfUrl("ggml-org/embeddinggemma-2-GGUF", "embeddinggemma-2-Q8_0.gguf"),
        approxBytes = 309_855_456L,
        paramSize = "300M",
        quantization = "Q8_0",
        family = "EmbeddingGemma 2",
        contextLength = 8_192,
        minRamGb = 0.6,
        supportsThinking = false,
        isEmbeddingModel = true,
        tier = ModelTier.EMBEDDING,
        descriptionKo = "구글 2026 차세대 초경량 다국어 임베딩 (Q8_0). 300MB로 빠른 온디바이스 RAG 벡터 생성.",
    )

    private val QWEN3_EMBEDDING_06B = CatalogModel(
        ollamaTag = "qwen3-embedding:0.6b",
        displayName = "Qwen3 Embedding 0.6B",
        repoId = "Qwen/Qwen3-Embedding-0.6B-GGUF",
        fileName = "Qwen3-Embedding-0.6B-Q8_0.gguf",
        directDownloadUrl = hfUrl("Qwen/Qwen3-Embedding-0.6B-GGUF", "Qwen3-Embedding-0.6B-Q8_0.gguf"),
        approxBytes = 639_150_592L,
        paramSize = "0.6B",
        quantization = "Q8_0",
        family = "Qwen3-Embedding",
        contextLength = 32_768,
        minRamGb = 1.2,
        supportsThinking = false,
        isEmbeddingModel = true,
        tier = ModelTier.EMBEDDING,
        descriptionKo = "한국어 포함 100+ 언어 MTEB 최상위권 임베딩 (Q8_0, 32K 컨텍스트). 고품질 RAG용.",
    )

    /** Every catalog entry, ordered by real-world 2026 mobile appeal. */
    val all: List<CatalogModel> = listOf(
        QWEN35_4B,
        GEMMA4_E2B,
        GEMMA4_E4B,
        QWEN35_9B,
        QWEN35_2B,
        LFM3_17B,
        MINISTRAL3_3B,
        GRANITE42_3B,
        EXAONE4_12B,
        QWEN35_08B,
        EMBEDDING_GEMMA2,
        QWEN3_EMBEDDING_06B,
    )

    /** Alias of [all] for UI code that refers to the catalog as `ModelCatalog.models`. */
    val models: List<CatalogModel> get() = all

    private val byTag: Map<String, CatalogModel> = all.associateBy { it.ollamaTag.lowercase() }

    private val byFileName: Map<String, CatalogModel> = all.associateBy { it.fileName.lowercase() }

    /** Looks up a catalog entry by its GGUF file name (case-insensitive). */
    fun findByFileName(fileName: String): CatalogModel? =
        byFileName[fileName.trim().lowercase()]

    /**
     * Resolves [query] against the catalog. Accepts an Ollama tag (`qwen3.5:4b`), a tag
     * without the explicit variant (`qwen3.5`, `gemma4`, `exaone4`), the `:latest` alias,
     * a display name, the GGUF file name or the Hugging Face repo id. Matching is
     * case-insensitive and ignores a trailing `.gguf`.
     */
    fun findByTagOrName(query: String): CatalogModel? {
        val normalized = query.trim().lowercase().removeSuffix(".gguf")
        if (normalized.isEmpty()) return null

        byTag[normalized]?.let { return it }
        byTag[normalized.removeSuffix(":latest")]?.let { return it }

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
