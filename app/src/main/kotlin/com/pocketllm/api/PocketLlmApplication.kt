package com.pocketllm.api

import android.app.Application
import android.util.Log

/**
 * Application entry point. Builds the single [AppContainer] on the main thread in [onCreate],
 * runs its light one-time [AppContainer.initialize] pass, and forwards system memory-trim
 * notifications to the model lifecycle so the KV cache can be released under critical pressure.
 *
 * The foreground server service accesses the container through
 * `(application as PocketLlmApplication).container`. Nothing here starts the server: the service
 * owns starting/stopping it.
 */
class PocketLlmApplication : Application() {

    /** App-wide singletons. Initialised synchronously in [onCreate] before any Activity/Service. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.initialize()
    }

    /**
     * On a critical memory trim (the process is still running but the system is under heavy
     * pressure), drop the llama.cpp KV cache so the next request rebuilds it instead of the
     * process being killed. Guarded because the system can deliver trim callbacks in unusual
     * lifecycle states; a failure here must never crash a backgrounded app.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL && ::container.isInitialized) {
            try {
                container.lifecycle.clearKvCache()
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to clear KV cache on trim memory level=$level", t)
            }
        }
    }

    companion object {
        private const val TAG = "PocketLlmApplication"
    }
}
