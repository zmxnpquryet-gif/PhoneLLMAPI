package com.pocketllm.api.server

import com.pocketllm.api.protocol.ollama.OllamaPullProgress
import kotlinx.coroutines.flow.Flow

/**
 * Bridge between the HTTP server and the engine's model catalog. Implemented
 * by the app layer because pulling and deleting models touches storage and the
 * engine runtime.
 */
interface ModelCatalogBridge {
    /** Streams download progress for pulling [modelName] from the registry. */
    fun pullModel(modelName: String): Flow<OllamaPullProgress>

    /** Deletes [modelName] locally; returns whether a model was removed. */
    suspend fun deleteModel(modelName: String): Boolean
}

/**
 * Default bridge used when no model catalog is attached (for example in
 * standalone server tests). Pull and delete requests fail loudly.
 */
object UnsupportedModelCatalogBridge : ModelCatalogBridge {
    override fun pullModel(modelName: String): Flow<OllamaPullProgress> {
        throw UnsupportedOperationException("Model pull/delete bridge not attached")
    }

    override suspend fun deleteModel(modelName: String): Boolean {
        throw UnsupportedOperationException("Model pull/delete bridge not attached")
    }
}
