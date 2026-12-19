package com.pocketllm.api.system

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Advertises the embedded LLM API on the local network via DNS-SD/mDNS.
 *
 * Two service types are registered so that both Ollama-compatible discovery and
 * PocketLLM-aware clients can find the server:
 *
 *  * `_ollama._tcp.` (Ollama clients such as Open WebUI look for this),
 *  * `_pocketllm._tcp.` (PocketLLM-specific tooling).
 *
 * Registration is asynchronous: [start] returns immediately and
 * [isAdvertising] flips to `true` once the first service is registered with the
 * system `NsdManager`. [stop] immediately clears the advertised flag and asks
 * `NsdManager` to unregister every service. All callbacks are exception-safe and
 * stale callbacks that arrive after [stop] are cleaned up instead of leaking a
 * live registration.
 *
 * No runtime permission is required to advertise through `NsdManager`; the app
 * manifest needs `INTERNET` and (for the companion multicast lock) 
 * `CHANGE_WIFI_MULTICAST_STATE`.
 */
class MdnsServiceAdvertiser(context: Context) {

    private val appContext: Context = context.applicationContext

    private val nsdManager: NsdManager? = runCatching {
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }.getOrNull()

    private val _isAdvertising = MutableStateFlow(false)

    /** `true` while at least one mDNS service is registered. */
    val isAdvertising: StateFlow<Boolean> = _isAdvertising.asStateFlow()

    private val lock = Any()
    private val handles = ArrayList<RegistrationHandle>()
    private var started = false

    /**
     * Starts advertising the server on [port]. Any previous advertisement is
     * stopped first. Safe to call repeatedly; invalid ports are ignored.
     *
     * @param serviceName base name shown to clients. The system may append a
     *   suffix when another device already uses the same name.
     */
    fun start(port: Int, serviceName: String = "PocketLLM") {
        if (port !in 1..65535) {
            Log.w(TAG, "Refusing to advertise invalid port $port")
            return
        }
        synchronized(lock) {
            stopLocked()
            val manager = nsdManager
            if (manager == null) {
                started = false
                _isAdvertising.value = false
                Log.w(TAG, "NsdManager unavailable; mDNS advertising disabled")
                return
            }

            started = true
            val resolvedName = serviceName.trim().ifEmpty { DEFAULT_SERVICE_NAME }
            for (serviceType in SERVICE_TYPES) {
                val handle = RegistrationHandle(serviceType)
                val serviceInfo = NsdServiceInfo().apply {
                    this.serviceName = resolvedName
                    this.serviceType = serviceType
                    this.port = port
                }
                handles.add(handle)
                try {
                    manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, handle)
                } catch (t: Throwable) {
                    handles.remove(handle)
                    Log.w(TAG, "registerService failed for $serviceType", t)
                }
            }
            if (handles.isEmpty()) {
                started = false
                _isAdvertising.value = false
            }
        }
    }

    /** Stops advertising and unregisters every service. Safe to call repeatedly. */
    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        started = false
        if (handles.isEmpty()) {
            _isAdvertising.value = false
            return
        }
        val toUnregister = handles.toList()
        handles.clear()
        _isAdvertising.value = false

        val manager = nsdManager ?: return
        for (handle in toUnregister) {
            try {
                manager.unregisterService(handle)
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterService failed for ${handle.serviceType}", t)
            }
        }
    }

    private fun updateAdvertisingLocked() {
        _isAdvertising.value = started && handles.any { it.registered }
    }

    /**
     * One registration per service type. Kept as an inner class so callbacks can
     * reach the manager and the current handle list.
     */
    private inner class RegistrationHandle(val serviceType: String) : NsdManager.RegistrationListener {

        var registered: Boolean = false
        var resolvedServiceName: String? = null

        override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
            var stale = false
            synchronized(lock) {
                if (handles.contains(this)) {
                    registered = true
                    resolvedServiceName = runCatching { serviceInfo.serviceName }.getOrNull()
                    updateAdvertisingLocked()
                } else {
                    stale = true
                }
            }
            if (stale) {
                // stop() raced with the callback: release the registration that is
                // now live in the system so it does not linger after the server stops.
                runCatching { nsdManager?.unregisterService(this) }
                    .onFailure { Log.w(TAG, "Failed to clean up stale mDNS registration", it) }
            }
        }

        override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            val removed = synchronized(lock) {
                val result = handles.remove(this)
                if (result) updateAdvertisingLocked()
                result
            }
            if (removed) {
                Log.w(TAG, "mDNS registration failed (error=$errorCode) for $serviceType")
            }
        }

        override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
            val removed = synchronized(lock) {
                val result = handles.remove(this)
                if (result) updateAdvertisingLocked()
                result
            }
            if (removed) {
                Log.d(TAG, "mDNS service unregistered for $serviceType")
            }
        }

        override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            synchronized(lock) {
                if (handles.remove(this)) updateAdvertisingLocked()
            }
            Log.w(TAG, "mDNS unregistration failed (error=$errorCode) for $serviceType")
        }
    }

    private companion object {
        const val TAG = "PocketLLM.Mdns"
        const val DEFAULT_SERVICE_NAME = "PocketLLM"
        val SERVICE_TYPES = listOf("_ollama._tcp.", "_pocketllm._tcp.")
    }
}
