package com.pocketllm.api.engine

/**
 * Base type for every engine-level failure that callers are expected to map onto an API error.
 *
 * All subclasses are unchecked on purpose: the server layer translates them into HTTP / Ollama
 * error responses, while the inference hot path stays free of checked-exception plumbing.
 */
sealed class EngineException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** The requested model is not present in the installed-model catalog. */
class ModelNotFoundException(val modelId: String) : EngineException("model '$modelId' not found")

/** A model was found but could not be loaded (bad GGUF, OOM, missing native library, ...). */
class ModelLoadException(
    val modelId: String,
    message: String,
    cause: Throwable? = null,
) : EngineException(message, cause)

/** The bounded inference queue has no free waiting position. */
class QueueFullException(val maxQueueSize: Int) :
    EngineException("inference queue full (max=$maxQueueSize)")

/** A request waited longer than the configured queue timeout for the hardware decode slot. */
class QueueTimeoutException(val timeoutMs: Long) :
    EngineException("inference request timed out waiting in queue after ${timeoutMs}ms")

/** The engine rejected an operation because another lifecycle operation is in flight. */
class InferenceBusyException(message: String) : EngineException(message)

/** llama.cpp JNI support is not available, so non-diagnostic models cannot be served. */
class NativeEngineUnavailableException(message: String) : EngineException(message)
