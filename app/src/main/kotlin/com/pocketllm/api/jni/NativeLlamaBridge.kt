package com.pocketllm.api.jni

import com.pocketllm.api.engine.KvCacheType
import com.pocketllm.api.engine.LlamaBridge
import com.pocketllm.api.engine.ModelLoadConfig
import com.pocketllm.api.engine.NativeGenParams
import com.pocketllm.api.engine.NativeGenStats
import com.pocketllm.api.engine.NativeModelMetadata
import com.pocketllm.api.engine.NativeTokenCallback

/**
 * JNI implementation of [LlamaBridge] backed by `libpocketllm_jni.so` and llama.cpp / ggml.
 *
 * The native library is loaded lazily and defensively: on a plain JVM (unit tests) or a build
 * without native libraries, [isNativeLibraryLoaded] simply returns `false` and every method
 * degrades to a safe empty result instead of crashing the process with [UnsatisfiedLinkError].
 *
 * Construction is cheap and safe on the main thread (it only calls `System.loadLibrary`).
 * [initBackend], [loadModel], [generateStream] and [embed] block on native work and should be
 * invoked from background/IO threads; [cancel] is safe to call from another thread while a
 * generation is running on the handle.
 */
class NativeLlamaBridge : LlamaBridge {

    private val nativeLoaded: Boolean = try {
        System.loadLibrary("pocketllm_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    override fun isNativeLibraryLoaded(): Boolean = nativeLoaded

    override fun initBackend(nativeLibDir: String?): Boolean {
        if (!nativeLoaded) return false
        return try {
            nativeInitBackend(nativeLibDir)
        } catch (_: Throwable) {
            false
        }
    }

    override fun loadModel(path: String, config: ModelLoadConfig): Long {
        if (!nativeLoaded || path.isEmpty()) return 0L
        // Respect pinBigCores: pass 0 so the native side leaves affinity untouched.
        val bigCoreMask = if (config.pinBigCores) config.bigCoreMask else 0L
        return try {
            nativeLoadModel(
                path = path,
                nCtx = config.contextLength,
                nBatch = config.batchSize,
                nUbatch = config.ubatchSize,
                decodeThreads = config.decodeThreads,
                prefillThreads = config.prefillThreads,
                kvCacheType = config.kvCacheType.nativeCode,
                flashAttn = config.flashAttention,
                useMmap = config.useMmap,
                bigCoreMask = bigCoreMask,
                embeddingsEnabled = config.embeddingsEnabled,
                gpuLayers = config.gpuLayers,
            )
        } catch (_: Throwable) {
            0L
        }
    }

    override fun unloadModel(handle: Long) {
        if (!nativeLoaded || handle == 0L) return
        try {
            nativeUnloadModel(handle)
        } catch (_: Throwable) {
            // Native handle is gone or the library is unavailable; nothing else can be done.
        }
    }

    override fun releaseInferenceContext(handle: Long): Boolean =
        nativeLoaded && handle != 0L && nativeReleaseInferenceContext(handle)

    override fun ensureInferenceContext(handle: Long): Boolean =
        nativeLoaded && handle != 0L && nativeEnsureInferenceContext(handle)

    override fun isContextReady(handle: Long): Boolean =
        nativeLoaded && handle != 0L && nativeIsContextReady(handle)

    override fun getModelMetadata(handle: Long): NativeModelMetadata {
        if (!nativeLoaded || handle == 0L) return NativeModelMetadata()
        val fields = try {
            nativeGetModelMetadata(handle)
        } catch (_: Throwable) {
            null
        }
        if (fields == null || fields.size < 9) return NativeModelMetadata()
        val decisionTemps = if (fields.size >= 12 && fields[11].isNotBlank()) {
            fields[11].split(';').mapNotNull { entry ->
                val eq = entry.indexOf('=')
                if (eq <= 0 || eq >= entry.length - 1) return@mapNotNull null
                val k = entry.substring(0, eq).trim()
                val v = entry.substring(eq + 1).trim().toFloatOrNull() ?: return@mapNotNull null
                if (k.isEmpty() || !v.isFinite() || v <= 0f) null else k to v
            }.toMap()
        } else {
            emptyMap()
        }
        return NativeModelMetadata(
            vocabSize = fields[0].toIntOrNull() ?: 0,
            trainContextLength = fields[1].toIntOrNull() ?: 4096,
            embeddingDim = fields[2].toIntOrNull() ?: 0,
            layerCount = fields[3].toIntOrNull() ?: 0,
            parameterCount = fields[4].toLongOrNull() ?: 0L,
            modelSizeBytes = fields[5].toLongOrNull() ?: 0L,
            chatTemplate = fields[6].takeIf { it.isNotBlank() },
            architecture = fields[7].takeIf { it.isNotBlank() },
            description = fields[8].takeIf { it.isNotBlank() },
            decisionType = fields.getOrNull(9)?.takeIf { it.isNotBlank() },
            decisionMaxHeadTokens = fields.getOrNull(10)?.toIntOrNull() ?: 0,
            decisionTemperatures = decisionTemps,
            decisionBosToken = fields.getOrNull(12)?.takeIf { it.isNotBlank() },
            decisionSepToken = fields.getOrNull(13)?.takeIf { it.isNotBlank() },
            decisionMaskToken = fields.getOrNull(14)?.takeIf { it.isNotBlank() },
            gpuLayers = fields.getOrNull(15)?.toIntOrNull() ?: -1,
            attentionHeads = fields.getOrNull(16)?.toIntOrNull() ?: 0,
            kvHeads = fields.getOrNull(17)?.toIntOrNull() ?: 0,
            effectiveContextLength = fields.getOrNull(18)?.toIntOrNull() ?: 0,
            effectiveKvCacheType = KvCacheType.entries.find { it.name.equals(fields.getOrNull(19), ignoreCase = true) },
        )
    }

    override fun updateThreads(
        handle: Long,
        decodeThreads: Int,
        prefillThreads: Int,
        bigCoreMask: Long,
    ) {
        if (!nativeLoaded || handle == 0L) return
        try {
            nativeUpdateThreads(handle, decodeThreads, prefillThreads, bigCoreMask)
        } catch (_: Throwable) {
            // Ignore: tuning must never break an in-flight request.
        }
    }

    override fun clearKvCache(handle: Long) {
        if (!nativeLoaded || handle == 0L) return
        try {
            nativeClearKvCache(handle)
        } catch (_: Throwable) {
            // Ignore.
        }
    }

    override fun getKvCacheTokenCount(handle: Long): Int {
        if (!nativeLoaded || handle == 0L) return 0
        return try {
            nativeGetKvCacheTokenCount(handle)
        } catch (_: Throwable) {
            0
        }
    }

    override fun applyChatTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean,
    ): String? {
        if (!nativeLoaded || handle == 0L) return null
        if (roles.size != contents.size) return null
        return try {
            // Returns null when the model has no template or uses a Jinja template that
            // llama_chat_apply_template() cannot handle; the Kotlin PromptTemplateEngine then
            // takes over seamlessly.
            nativeApplyChatTemplate(handle, roles, contents, addAssistant)
        } catch (_: Throwable) {
            null
        }
    }

    override fun generateStream(
        handle: Long,
        promptUtf8: ByteArray,
        params: NativeGenParams,
        callback: NativeTokenCallback,
    ): NativeGenStats {
        if (!nativeLoaded || handle == 0L) return cancelledStats()
        val raw = try {
            nativeGenerateStream(
                handle = handle,
                promptUtf8 = promptUtf8,
                maxTokens = params.maxTokens,
                temperature = params.temperature,
                topP = params.topP,
                topK = params.topK,
                minP = params.minP,
                repeatPenalty = params.repeatPenalty,
                repeatLastN = params.repeatLastN,
                presencePenalty = params.presencePenalty,
                frequencyPenalty = params.frequencyPenalty,
                seed = params.seed,
                jsonMode = params.jsonMode,
                thinkingBudget = params.thinkingBudgetTokens,
                thinkStartUtf8 = params.thinkingStartTag.toByteArray(Charsets.UTF_8),
                thinkEndUtf8 = params.thinkingEndTag.toByteArray(Charsets.UTF_8),
                startsInsideThinking = params.startsInsideThinking,
                callback = callback,
            )
        } catch (_: Throwable) {
            null
        }
        if (raw == null || raw.size < 7) return cancelledStats()
        return NativeGenStats(
            promptTokens = raw[0].toInt(),
            completionTokens = raw[1].toInt(),
            kvReusedTokens = raw[2].toInt(),
            promptEvalDurationNs = raw[3],
            evalDurationNs = raw[4],
            stoppedByEog = raw[5] != 0L,
            cancelled = raw[6] != 0L,
        )
    }

    override fun cancel(handle: Long) {
        if (!nativeLoaded || handle == 0L) return
        try {
            nativeCancel(handle)
        } catch (_: Throwable) {
            // Cancellation is best-effort; never propagate failures to the caller.
        }
    }

    override fun embed(handle: Long, textUtf8: ByteArray): FloatArray {
        if (!nativeLoaded || handle == 0L || textUtf8.isEmpty()) return FloatArray(0)
        return try {
            nativeEmbed(handle, textUtf8) ?: FloatArray(0)
        } catch (_: Throwable) {
            FloatArray(0)
        }
    }

    override fun scoreNextTokenLogits(
        handle: Long,
        promptUtf8: ByteArray,
        labelCandidates: Array<String>,
    ): FloatArray {
        if (!nativeLoaded || handle == 0L || promptUtf8.isEmpty() || labelCandidates.isEmpty()) {
            return FloatArray(0)
        }
        return try {
            nativeScoreNextTokenLogits(handle, promptUtf8, labelCandidates) ?: FloatArray(0)
        } catch (_: Throwable) {
            FloatArray(0)
        }
    }

    override fun scoreMarkerEmbeddings(
        handle: Long,
        promptUtf8: ByteArray,
        columnIndex: Int,
        maxHeadTokens: Int,
    ): FloatArray {
        if (!nativeLoaded || handle == 0L || promptUtf8.isEmpty()) return FloatArray(0)
        return try {
            nativeScoreMarkerEmbeddings(handle, promptUtf8, columnIndex, maxHeadTokens) ?: FloatArray(0)
        } catch (_: Throwable) {
            FloatArray(0)
        }
    }

    override fun getBackendInfo(): String {
        if (!nativeLoaded) return "Native library not loaded"
        return try {
            nativeGetBackendInfo() ?: "Unavailable"
        } catch (_: Throwable) {
            "Unavailable"
        }
    }

    private fun cancelledStats(): NativeGenStats = NativeGenStats(
        promptTokens = 0,
        completionTokens = 0,
        kvReusedTokens = 0,
        promptEvalDurationNs = 0L,
        evalDurationNs = 0L,
        stoppedByEog = false,
        cancelled = true,
    )

    // ---------------------------------------------------------------------
    // Native methods (symbols: Java_com_pocketllm_api_jni_NativeLlamaBridge_*)
    // ---------------------------------------------------------------------

    private external fun nativeInitBackend(nativeLibDir: String?): Boolean

    private external fun nativeGetBackendInfo(): String?

    private external fun nativeLoadModel(
        path: String,
        nCtx: Int,
        nBatch: Int,
        nUbatch: Int,
        decodeThreads: Int,
        prefillThreads: Int,
        kvCacheType: Int,
        flashAttn: Boolean,
        useMmap: Boolean,
        bigCoreMask: Long,
        embeddingsEnabled: Boolean,
        gpuLayers: Int,
    ): Long

    private external fun nativeUnloadModel(handle: Long)

    private external fun nativeReleaseInferenceContext(handle: Long): Boolean

    private external fun nativeEnsureInferenceContext(handle: Long): Boolean

    private external fun nativeIsContextReady(handle: Long): Boolean

    private external fun nativeGetModelMetadata(handle: Long): Array<String>?

    private external fun nativeUpdateThreads(
        handle: Long,
        decodeThreads: Int,
        prefillThreads: Int,
        bigCoreMask: Long,
    )

    private external fun nativeClearKvCache(handle: Long)

    private external fun nativeGetKvCacheTokenCount(handle: Long): Int

    private external fun nativeApplyChatTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean,
    ): String?

    private external fun nativeGenerateStream(
        handle: Long,
        promptUtf8: ByteArray,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatPenalty: Float,
        repeatLastN: Int,
        presencePenalty: Float,
        frequencyPenalty: Float,
        seed: Int,
        jsonMode: Boolean,
        thinkingBudget: Int,
        thinkStartUtf8: ByteArray?,
        thinkEndUtf8: ByteArray?,
        startsInsideThinking: Boolean,
        callback: NativeTokenCallback,
    ): LongArray?

    private external fun nativeCancel(handle: Long)

    private external fun nativeEmbed(handle: Long, textUtf8: ByteArray): FloatArray?

    private external fun nativeScoreNextTokenLogits(
        handle: Long,
        promptUtf8: ByteArray,
        labelCandidates: Array<String>,
    ): FloatArray?

    private external fun nativeScoreMarkerEmbeddings(
        handle: Long,
        promptUtf8: ByteArray,
        columnIndex: Int,
        maxHeadTokens: Int,
    ): FloatArray?
}
