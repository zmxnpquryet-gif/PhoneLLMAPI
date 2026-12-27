package com.pocketllm.api

import android.app.Application
import android.content.ComponentCallbacks2

/**
 * Application entry point. Builds the single [AppContainer] on the main thread in [onCreate],
 * runs its light one-time [AppContainer.initialize] pass, and forwards system memory-trim
 * notifications to the model lifecycle for idle context reclamation.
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

    // UI_HIDDEN and BACKGROUND describe process visibility, not necessarily low RAM.
    // Newer Android versions mostly deliver these levels, so we also sample MemoryInfo.
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::container.isInitialized) return
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE -> container.lifecycle.onMemoryPressure(critical = false)
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> container.lifecycle.onMemoryPressure(critical = true)
        }
    }

    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        if (::container.isInitialized) container.lifecycle.onMemoryPressure(critical = true)
    }
}
