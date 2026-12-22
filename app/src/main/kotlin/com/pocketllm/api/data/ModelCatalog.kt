package com.pocketllm.api.data

/**
 * How a catalog model fits on a phone, used to group the model picker.
 *
 * @property labelKo Legacy property name kept for source compatibility. It now holds a neutral
 * English fallback label; the UI renders localized labels via `R.string.models_tier_*`.
 */
enum class ModelTier(val labelKo: String) {
    ULTRA_LIGHT("Ultra-Light"),
    SWEET_SPOT("Recommended"),
    FLAGSHIP("Flagship"),
    SYSTEM_ONE("System One"),
    EMBEDDING("Embedding"),
}

/**
 * A single downloadable model from the curated late-2026 mobile GGUF catalog.
 *
 * Every entry points to a live, verified Hugging Face `resolve/main` GGUF artifact
 * whose architecture is natively supported by upstream `llama.cpp` master (`1.2.0-dev` /
 * `ggml 1.3.0`).
 *
 * @property descriptionKo Legacy property name kept for backwards compatibility (custom URL
 * models and tests). It now holds a clean English fallback description; the UI renders localized
 * text from `R.string.catalog_desc_*`.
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
    val isDecisionModel: Boolean = false,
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
        descriptionKo = "Balanced 4B all-rounder for 8–12 GB phones. Unsloth Dynamic 2.0 quantization with 262K context, Thinking, and strong multilingual quality.",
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
        descriptionKo = "Google on-device Gemma 4 E2B. Native system role, 128K context, Thinking, and tool-calling support.",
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
        descriptionKo = "Google Gemma 4 E4B for 12 GB+ phones. Strong reasoning, coding, and multilingual performance on device.",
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
        descriptionKo = "High-capacity 9B model for 16 GB RAM devices. Recommended with Q4_0 KV cache and background RAM cleanup.",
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
        descriptionKo = "Fast 1.3 GB daily driver balancing generation speed, Thinking, and broad multilingual quality.",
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
        descriptionKo = "Liquid AI hybrid architecture delivering high mobile CPU tok/s with 262K context support.",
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
        descriptionKo = "Mistral edge-focused 3B model (Apache 2.0) with 256K context and reliable JSON / tool output.",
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
        descriptionKo = "IBM hybrid Mamba2 3B SLM keeping KV cache growth minimal even at long context lengths.",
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
        descriptionKo = "LG AI Research compact 1.2B hybrid reasoning model with standout Korean and English fluency at ~800 MB.",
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
        descriptionKo = "Compact 550 MB Qwen3.5 for low-RAM devices and low-latency API testing, with Thinking and multilingual support.",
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
        descriptionKo = "Google compact multilingual embedding model (Q8_0, ~300 MB) for fast on-device RAG vectors.",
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
        descriptionKo = "High-accuracy 100+ language embedding model (Q8_0, 32K context) for multilingual RAG pipelines.",
    )

    // -------------------------------------------------------------------------
    // System One Decision Models (single-pass /v1/systemone classification & scoring)
    // -------------------------------------------------------------------------

    private val LIQUID_D1_3B = CatalogModel(
        ollamaTag = "d1:3b",
        displayName = "LiquidAI d1-3B (System One)",
        repoId = "LiquidAI/d1-3B-GGUF",
        fileName = "d1-3B-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("LiquidAI/d1-3B-GGUF", "d1-3B-Q4_K_M.gguf"),
        approxBytes = 1_674_456_672L,
        paramSize = "3B",
        quantization = "Q4_K_M",
        family = "LFM2-D1",
        contextLength = 32_768,
        minRamGb = 2.8,
        supportsThinking = false,
        isEmbeddingModel = false,
        isDecisionModel = true,
        tier = ModelTier.SYSTEM_ONE,
        descriptionKo = "Liquid AI's 3B System One decision model (16 languages incl. Korean). Answers choice, score, and yes/no via /v1/systemone in a single forward pass.",
    )

    private val JULIA_1_144M = CatalogModel(
        ollamaTag = "julia-1",
        displayName = "Julia-1 144M (System One)",
        repoId = "ggml-org/Julia-1-GGUF",
        fileName = "Julia-1-Q8_0.gguf",
        directDownloadUrl = hfUrl("ggml-org/Julia-1-GGUF", "Julia-1-Q8_0.gguf"),
        approxBytes = 168_166_400L,
        paramSize = "144M",
        quantization = "Q8_0",
        family = "SystemOne-Laya",
        contextLength = 8_192,
        minRamGb = 0.5,
        supportsThinking = false,
        isEmbeddingModel = false,
        isDecisionModel = true,
        tier = ModelTier.SYSTEM_ONE,
        descriptionKo = "Ultra-light 160 MB multilingual System One encoder (50+ languages incl. Korean, ~3 ms) for instant routing, moderation, and yes/no decisions.",
    )

    private val VLLM_D3_LITE = CatalogModel(
        ollamaTag = "vllm-d3-lite",
        displayName = "vLLM d3-lite 1B (System One)",
        repoId = "ggml-org/vllm-d3-lite-GGUF",
        fileName = "vllm-d3-lite-Q8_0.gguf",
        directDownloadUrl = hfUrl("ggml-org/vllm-d3-lite-GGUF", "vllm-d3-lite-Q8_0.gguf"),
        approxBytes = 1_082_017_408L,
        paramSize = "1B",
        quantization = "Q8_0",
        family = "vLLM-d3",
        contextLength = 262_144,
        minRamGb = 2.0,
        supportsThinking = false,
        isEmbeddingModel = false,
        isDecisionModel = true,
        tier = ModelTier.SYSTEM_ONE,
        descriptionKo = "Compact 1B Qwen3.5-based System One model (Q8_0, ~1.0 GB) with calibrated probabilities for agent routing and guardrails.",
    )

    private val LAYA_421M = CatalogModel(
        ollamaTag = "laya",
        displayName = "Laya 421M (System One)",
        repoId = "ggml-org/Laya-GGUF",
        fileName = "Laya-Q8_0.gguf",
        directDownloadUrl = hfUrl("ggml-org/Laya-GGUF", "Laya-Q8_0.gguf"),
        approxBytes = 449_397_728L,
        paramSize = "421M",
        quantization = "Q8_0",
        family = "SystemOne-Laya",
        contextLength = 8_192,
        minRamGb = 0.9,
        supportsThinking = false,
        isEmbeddingModel = false,
        isDecisionModel = true,
        tier = ModelTier.SYSTEM_ONE,
        descriptionKo = "Fast 429 MB ModernBERT-large System One decision encoder with calibrated temperature scaling for /v1/systemone.",
    )

    private val LEV_4B = CatalogModel(
        ollamaTag = "lev:4b",
        displayName = "lev 4B (System One)",
        repoId = "ggml-org/lev-GGUF",
        fileName = "lev-Q4_K_M.gguf",
        directDownloadUrl = hfUrl("ggml-org/lev-GGUF", "lev-Q4_K_M.gguf"),
        approxBytes = 3_032_093_632L,
        paramSize = "4B",
        quantization = "Q4_K_M",
        family = "SystemOne-lev",
        contextLength = 262_144,
        minRamGb = 4.5,
        supportsThinking = false,
        isEmbeddingModel = false,
        isDecisionModel = true,
        tier = ModelTier.SYSTEM_ONE,
        descriptionKo = "High-accuracy 4B Qwen3.5 System One decision model supporting choice, rubric scoring, and calibrated 0–8 yes/no probability estimation.",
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
        LIQUID_D1_3B,
        JULIA_1_144M,
        VLLM_D3_LITE,
        LAYA_421M,
        LEV_4B,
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

        findByFileName("$normalized.gguf")?.let { return it }
        all.firstOrNull { it.displayName.equals(normalized, ignoreCase = true) }?.let { return it }
        all.firstOrNull { it.repoId.equals(normalized, ignoreCase = true) }?.let { return it }
        return null
    }
}
