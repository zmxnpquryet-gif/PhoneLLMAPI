package com.pocketllm.api.server

/**
 * Outcome of evaluating the device guard before admitting server work
 * (for example loading a model into memory).
 */
sealed interface DeviceGuardDecision {
    /** The device can accept new work. */
    data object Allowed : DeviceGuardDecision

    /**
     * The device cannot accept new work right now.
     *
     * @param reason human-readable explanation returned to the caller.
     * @param retryAfterSeconds suggested delay before retrying.
     * @param statusCode HTTP status code to report for the rejection.
     */
    data class Rejected(
        val reason: String,
        val retryAfterSeconds: Int = 15,
        val statusCode: Int = 503,
    ) : DeviceGuardDecision
}

/**
 * Supplies a decision on whether the device can currently run new requests.
 * Implementations may inspect thermal state, memory pressure or battery level.
 */
fun interface DeviceGuardProvider {
    fun evaluate(): DeviceGuardDecision
}

/** Device guard that never blocks work; useful as a default or in tests. */
object AlwaysAllowDeviceGuard : DeviceGuardProvider {
    override fun evaluate(): DeviceGuardDecision = DeviceGuardDecision.Allowed
}
