package com.pocketllm.api.engine

/**
 * Result of a pre-load RAM estimate.
 *
 * [totalEstimatedBytes] deliberately counts the full model weights even when mmap is enabled:
 * Linux/Android treats mapped model pages as reclaimable file cache, but once inference starts
 * touching every expert/attention page the resident set (RSS) grows close to the mapped size.
 * The estimate is therefore an upper bound for the steady-state footprint, which is the number
 * that matters when deciding whether the phone will OOM-kill the process.
 */
data class RamEstimate(
    val modelWeightsBytes: Long,
    val kvCacheBytes: Long,
    val runtimeOverheadBytes: Long,
    val totalEstimatedBytes: Long,
    val fitsComfortably: Boolean,
    val warning: String?,
)

/**
 * Pure, allocation-free RAM planning helpers shared by the UI, the server and the lifecycle
 * manager. No Android types are referenced so the logic is unit-testable on the JVM.
 */
object RamBudgetAdvisor {

    /** llama.cpp runtime buffers, graph workspace, tokenizer, JNI and Kotlin heap headroom. */
    private const val MIN_RUNTIME_OVERHEAD_BYTES: Long = 128L * 1024L * 1024L

    /** Runtime overhead as a fraction of model weights, on top of [MIN_RUNTIME_OVERHEAD_BYTES]. */
    private const val RUNTIME_OVERHEAD_FRACTION: Double = 0.12

    /** Fraction of physical RAM we are willing to plan for; the rest is OS / other apps. */
    private const val COMFORTABLE_BUDGET_FRACTION: Double = 0.80

    private const val BYTES_PER_MB: Long = 1024L * 1024L

    /**
     * Estimates the resident memory needed to serve [contextLength] tokens with the given KV
     * cache type.
     *
     * KV cache bytes = `2 (K and V) * layerCount * kvHeads * headDim * contextLength *
     * kvCacheType.bytesPerElem`.
     *
     * @param availableRamBytes physical RAM available to the app; defaults to [Long.MAX_VALUE]
     *   for a pure size estimate with no feasibility warning.
     */
    fun estimateBytes(
        modelSizeBytes: Long,
        contextLength: Int,
        kvCacheType: KvCacheType,
        layerCount: Int = 28,
        kvHeads: Int = 8,
        headDim: Int = 128,
        availableRamBytes: Long = Long.MAX_VALUE,
    ): RamEstimate {
        val weightsBytes = modelSizeBytes.coerceAtLeast(0L)
        val ctx = contextLength.coerceAtLeast(0).toLong()
        val layers = layerCount.coerceAtLeast(1).toLong()
        val heads = kvHeads.coerceAtLeast(1).toLong()
        val dim = headDim.coerceAtLeast(1).toLong()

        // Double keeps the fractional bytesPerElem (Q8_0 = 1.06, Q4_0 = 0.56) meaningful.
        val kvCacheBytes = (2.0 * layers.toDouble() * heads.toDouble() * dim.toDouble() *
            ctx.toDouble() * kvCacheType.bytesPerElem.toDouble()).toLong()

        val proportionalOverhead = (weightsBytes.toDouble() * RUNTIME_OVERHEAD_FRACTION).toLong()
        val runtimeOverheadBytes = maxOf(MIN_RUNTIME_OVERHEAD_BYTES, proportionalOverhead)

        val totalEstimatedBytes = saturatingAdd(
            saturatingAdd(weightsBytes, kvCacheBytes),
            runtimeOverheadBytes,
        )

        val safeBudgetBytes = if (availableRamBytes <= 0L) {
            0L
        } else {
            (availableRamBytes.toDouble() * COMFORTABLE_BUDGET_FRACTION).toLong().coerceAtLeast(0L)
        }
        val fitsComfortably = totalEstimatedBytes <= safeBudgetBytes

        val warning = if (fitsComfortably) {
            null
        } else {
            buildTightRamWarning(
                totalEstimatedBytes = totalEstimatedBytes,
                weightsBytes = weightsBytes,
                kvCacheBytes = kvCacheBytes,
                runtimeOverheadBytes = runtimeOverheadBytes,
                availableRamBytes = availableRamBytes,
                safeBudgetBytes = safeBudgetBytes,
            )
        }

        return RamEstimate(
            modelWeightsBytes = weightsBytes,
            kvCacheBytes = kvCacheBytes,
            runtimeOverheadBytes = runtimeOverheadBytes,
            totalEstimatedBytes = totalEstimatedBytes,
            fitsComfortably = fitsComfortably,
            warning = warning,
        )
    }

    /**
     * Picks the load configuration for a UI optimization preset.
     *
     * [bigCoreMask] is forwarded verbatim so the engine can pin worker threads to the prime /
     * big cores reported by the platform topology.
     */
    fun recommendConfig(
        profile: OptimizationProfile,
        decodeCores: Int,
        prefillCores: Int,
        bigCoreMask: Long,
        availableRamMb: Long,
    ): ModelLoadConfig {
        val contextLength: Int
        val batchSize: Int
        val ubatchSize: Int
        val kvCacheType: KvCacheType

        when (profile) {
            OptimizationProfile.EXTREME_SPEED -> {
                contextLength = 4096
                batchSize = 512
                ubatchSize = 256
                kvCacheType = KvCacheType.Q8_0
            }

            OptimizationProfile.BALANCED -> {
                contextLength = 4096
                batchSize = 512
                ubatchSize = 256
                kvCacheType = KvCacheType.Q8_0
            }

            OptimizationProfile.ULTRA_LOW_RAM -> {
                contextLength = 2048
                batchSize = 256
                ubatchSize = 128
                kvCacheType = KvCacheType.Q4_0
            }

            OptimizationProfile.QUALITY -> {
                // F16 KV cache at 8192 tokens needs roughly 450 MB for an 8-head/28-layer
                // model; on a tight device fall back to 4096 so the cache still fits.
                contextLength = if (availableRamMb < 3500L) 4096 else 8192
                batchSize = 512
                ubatchSize = 256
                kvCacheType = KvCacheType.F16
            }
        }

        return ModelLoadConfig(
            contextLength = contextLength,
            batchSize = batchSize,
            ubatchSize = ubatchSize,
            decodeThreads = decodeCores,
            prefillThreads = prefillCores,
            kvCacheType = kvCacheType,
            flashAttention = true,
            useMmap = true,
            pinBigCores = true,
            bigCoreMask = bigCoreMask,
            embeddingsEnabled = false,
        )
    }

    private fun buildTightRamWarning(
        totalEstimatedBytes: Long,
        weightsBytes: Long,
        kvCacheBytes: Long,
        runtimeOverheadBytes: Long,
        availableRamBytes: Long,
        safeBudgetBytes: Long,
    ): String {
        val totalMb = totalEstimatedBytes / BYTES_PER_MB
        val weightsMb = weightsBytes / BYTES_PER_MB
        val kvMb = kvCacheBytes / BYTES_PER_MB
        val overheadMb = runtimeOverheadBytes / BYTES_PER_MB
        val availableMb = if (availableRamBytes == Long.MAX_VALUE) {
            Long.MAX_VALUE
        } else {
            availableRamBytes.coerceAtLeast(0L) / BYTES_PER_MB
        }
        val budgetMb = safeBudgetBytes / BYTES_PER_MB

        return "RAM 예산이 부족합니다. 예상 소요 메모리는 약 ${totalMb}MB" +
            "(모델 가중치 ${weightsMb}MB + KV 캐시 ${kvMb}MB + 런타임 오버헤드 ${overheadMb}MB)인데, " +
            "사용 가능한 RAM은 약 ${availableMb}MB이고 안전 한도(80%)는 약 ${budgetMb}MB입니다. " +
            "mmap을 사용하더라도 추론 부하가 걸리면 페이지 폴트로 실제 RSS가 모델 크기까지 증가해 " +
            "OOM/스왑 스래싱이 발생할 수 있습니다. " +
            "컨텍스트 길이를 줄이거나 KV 캐시를 Q4_0으로 낮추거나, 더 작은 양자화 모델을 사용하세요."
    }

    private fun saturatingAdd(a: Long, b: Long): Long {
        if (b > 0L && a > Long.MAX_VALUE - b) return Long.MAX_VALUE
        return a + b
    }
}
