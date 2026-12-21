package com.pocketllm.api.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pocketllm.api.AppContainer
import com.pocketllm.api.PocketLlmApplication
import com.pocketllm.api.R
import com.pocketllm.api.data.AppSettings
import com.pocketllm.api.data.toServerConfig
import com.pocketllm.api.server.ServerState
import com.pocketllm.api.system.AppLocaleManager
import com.pocketllm.api.system.WakeLockStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the embedded PocketLLM HTTP API server alive as a `dataSync` foreground service.
 *
 * Responsibilities:
 *  - Promote to the foreground *immediately* on [ACTION_START] with an ongoing, M3-styled status
 *    notification (URL, loaded model, tok/s, WakeLock/Shizuku state, plus the localized
 *    "Stop Server" and "Free RAM" actions).
 *  - Acquire the extreme WakeLock set (CPU + optional low-latency Wi-Fi + mDNS multicast), apply
 *    the optional Shizuku boost, start `LlmApiServer` and advertise over mDNS.
 *  - Run a 5-second health monitor loop that adapts decode/prefill thread budgets, renews the
 *    WakeLock every 15 minutes and keeps the notification live.
 *  - On [ACTION_STOP] / [onDestroy], tear everything down in order and leave the foreground state.
 *  - On [onTrimMemory] under critical memory pressure, drop the KV cache without crashing.
 *
 * The service never calls `ModelLifecycleManager.shutdown()`: that call is terminal for the
 * container. Stopping the server only clears the KV cache; the loaded model releases itself via
 * keep-alive expiry, so the user can start the server again in the same process.
 */
class LlmServerForegroundService : Service() {

    private val app: PocketLlmApplication
        get() = application as PocketLlmApplication

    /** Main-thread scope for start/monitor/stop orchestration. */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Independent scope so best-effort suspending cleanup in [onDestroy] is never cancelled. */
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val isRunning = AtomicBoolean(false)
    private val isStopping = AtomicBoolean(false)

    private var startupJob: Job? = null
    private var monitorJob: Job? = null
    private var stopJob: Job? = null

    /** Last time the watchdog rebound a newly dead server, to avoid a restart storm. */
    @Volatile
    private var lastServerRestartAtMs: Long = 0L

    /** Last time the server socket was actively probed. */
    @Volatile
    private var lastServerProbeAtMs: Long = 0L

    /** True while a manual or watchdog rebind is in progress. */
    @Volatile
    private var isRebindingServer: Boolean = false

    /** True once the HTTP server has been started (and the port resolved). */
    @Volatile
    private var serverReady: Boolean = false

    /** Actual bound port (useful when the configured port was `0` for an ephemeral bind). */
    @Volatile
    private var boundPort: Int = 0

    private var contentPendingIntent: PendingIntent? = null
    private var stopPendingIntent: PendingIntent? = null
    private var reclaimPendingIntent: PendingIntent? = null

    // ---------------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------------

    /**
     * Applies the persisted in-app language on API 26–32 so every resource lookup performed by
     * this service (notification channel, status lines, actions) uses the user's chosen locale.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    /**
     * Resolves a localized string in the currently selected app language.
     *
     * The service outlives Activity recreation, so `localizedContext` is re-resolved on every call
     * instead of being cached: the user can switch language while the server keeps running.
     */
    private fun lstr(@StringRes id: Int, vararg args: Any): String =
        AppLocaleManager.localizedContext(this).getString(id, *args)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        contentPendingIntent = buildLaunchPendingIntent()
        stopPendingIntent = buildActionPendingIntent(ACTION_STOP, REQUEST_STOP)
        reclaimPendingIntent = buildActionPendingIntent(ACTION_RECLAIM_RAM, REQUEST_RECLAIM)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> handleStart()
            ACTION_RESTART -> handleRestart()
            ACTION_STOP -> handleStop()
            ACTION_RECLAIM_RAM -> handleReclaimRam()
            else -> Log.w(TAG, "Ignoring unknown action: ${intent?.action}")
        }
        // START_STICKY: if the process is killed while running, the system re-delivers a null
        // intent, which we treat as ACTION_START.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Best-effort last-resort cleanup when the service is destroyed without going through
     * [ACTION_STOP] (system kill, app force-stop, ...). Every step here is idempotent, so it is
     * safe to run again after a graceful stop.
     */
    override fun onDestroy() {
        isRunning.set(false)
        serverReady = false
        monitorJob?.cancel()
        monitorJob = null
        startupJob?.cancel()
        startupJob = null
        stopJob?.cancel()
        stopJob = null

        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            .onFailure { Log.w(TAG, "stopForeground failed in onDestroy", it) }

        val c = runCatching { app.container }.getOrNull()
        if (c != null) {
            runCatching { c.mdnsAdvertiser.stop() }
                .onFailure { Log.w(TAG, "mDNS stop failed in onDestroy", it) }
            runCatching { c.server.stop() }
                .onFailure { Log.w(TAG, "Server stop failed in onDestroy", it) }
            runCatching { c.wakeLockManager.release() }
                .onFailure { Log.w(TAG, "WakeLock release failed in onDestroy", it) }
            // releaseBoost() is suspending: run it on an independent scope so destruction never
            // blocks the main thread and the call is not lost to scope cancellation.
            cleanupScope.launch {
                runCatching {
                    withTimeoutOrNull(SHIZUKU_RELEASE_TIMEOUT_MS) { c.shizukuManager.releaseBoost() }
                }.onFailure { Log.w(TAG, "Shizuku release failed in onDestroy", it) }
            }
        }

        boundPort = 0
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Android 15+ calls this when a `dataSync` foreground service reaches its time limit. The
     * server is stopped gracefully instead of letting the system crash the app.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timed out (startId=$startId, fgsType=$fgsType); stopping")
        handleStop()
    }

    /**
     * Free the KV cache immediately when the process is under critical memory pressure. The
     * loaded model itself is left to the lifecycle manager (unloading it here would race with
     * in-flight requests); this call only releases the KV buffers and never throws.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            val c = runCatching { app.container }.getOrNull() ?: return
            runCatching { c.lifecycle.clearKvCache() }
                .onFailure { Log.w(TAG, "clearKvCache failed at trim level $level", it) }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // ACTION_START
    // ---------------------------------------------------------------------------------------------

    private fun handleStart() {
        if (isRunning.get()) {
            // Already running (or still starting): make sure the notification reflects the latest
            // live state without restarting anything.
            serviceScope.launch {
                val c = app.container
                ensureServerAlive(c, c.settingsRepository.settings.value)
                refreshNotification()
            }
            return
        }
        if (!isRunning.compareAndSet(false, true)) return

        isStopping.set(false)
        serverReady = false
        boundPort = 0

        // Cancel any start/monitor/stop work still around from a previous cycle.
        startupJob?.cancel()
        startupJob = null
        monitorJob?.cancel()
        monitorJob = null
        stopJob?.cancel()
        stopJob = null

        val initialSettings = runCatching { app.container.settingsRepository.settings.value }
            .getOrDefault(AppSettings())

        // Promote to the foreground BEFORE doing any heavy work (Ktor start, Shizuku binder,
        // WakeLock acquisition). This is what gives us the 10-minute+ execution budget.
        if (!promoteToForeground(initialSettings)) {
            Log.e(TAG, "Unable to enter the foreground state; aborting server start")
            isRunning.set(false)
            stopSelf()
            return
        }

        startupJob = serviceScope.launch {
            try {
                startServerInternal()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start PocketLLM API server", t)
                handleStartupFailure(t)
            }
        }
    }

    /** Rebinds the HTTP server in-place when bind host or port changes while running. */
    private fun handleRestart() {
        if (!isRunning.get()) return
        startupJob?.cancel()
        startupJob = serviceScope.launch {
            isRebindingServer = true
            try {
                val c = app.container
                val settings = c.settingsRepository.settings.value
                withContext(Dispatchers.Default) {
                    runCatching { c.mdnsAdvertiser.stop() }
                    runCatching { c.server.stop() }
                    c.server.start(settings.toServerConfig())
                }
                val resolvedPort = runCatching {
                    withContext(Dispatchers.Default) {
                        withTimeoutOrNull(PORT_RESOLVE_TIMEOUT_MS) { c.server.resolvedPort() }
                    }
                }.getOrNull()
                boundPort = resolvedPort?.takeIf { it > 0 } ?: settings.port
                serverReady = c.server.state.value is ServerState.Running
                if (settings.enableMdns && settings.host == WILDCARD_HOST) {
                    runCatching {
                        withContext(Dispatchers.Default) { c.mdnsAdvertiser.start(boundPort, MDNS_SERVICE_NAME) }
                    }.onFailure { Log.w(TAG, "mDNS re-registration failed", it) }
                }
                refreshNotification()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to rebind PocketLLM API server", t)
                handleStartupFailure(t)
            } finally {
                isRebindingServer = false
            }
        }
    }

    private suspend fun startServerInternal() {
        val c = app.container
        val settings = c.settingsRepository.settings.value

        // 1. Extreme WakeLock: CPU + optional Wi-Fi low-latency + mDNS multicast lock.
        if (settings.enableStrongWakeLock) {
            runCatching {
                withContext(Dispatchers.Default) {
                    c.wakeLockManager.acquire(
                        enableWifiLock = settings.enableWifiLowLatencyLock,
                        enableMulticastLock = settings.enableMdns,
                    )
                }
            }.onFailure { Log.w(TAG, "WakeLock acquire failed", it) }
        }

        // 2. Optional Shizuku Turbo: fixed-perf mode and own-process CPU affinity. (The RAM
        //    reclaim before each real model load is handled by ModelLifecycleManager's
        //    pre-load hook, so it is not duplicated here.)
        if (settings.enableShizukuTurbo) {
            runCatching {
                withContext(Dispatchers.Default) {
                    val boosted = c.shizukuManager.applyBoost(settings.shizukuFixedPerfMode)
                    if (boosted) {
                        c.shizukuManager.optimizeOwnProcess(c.cpuTopology.bigCoreMask)
                    } else {
                        Log.w(TAG, "Shizuku boost unavailable; continuing without turbo")
                    }
                }
            }.onFailure { Log.w(TAG, "Shizuku turbo setup failed", it) }
        }

        // 3. Start the embedded HTTP server (Ktor CIO; returns immediately).
        withContext(Dispatchers.Default) {
            c.server.start(settings.toServerConfig())
        }

        // 4. Resolve the actual bound port (handles port = 0 ephemeral binds) and remember it for
        //    mDNS and the notification URL.
        val resolvedPort = runCatching {
            withContext(Dispatchers.Default) {
                withTimeoutOrNull(PORT_RESOLVE_TIMEOUT_MS) { c.server.resolvedPort() }
            }
        }.getOrNull()
        boundPort = resolvedPort?.takeIf { it > 0 } ?: settings.port
        serverReady = c.server.state.value is ServerState.Running

        // 5. Advertise on the LAN only when listening on the wildcard address.
        if (settings.enableMdns && settings.host == WILDCARD_HOST) {
            runCatching {
                withContext(Dispatchers.Default) { c.mdnsAdvertiser.start(boundPort, MDNS_SERVICE_NAME) }
            }.onFailure { Log.w(TAG, "mDNS registration failed", it) }
        }

        refreshNotification()
        startMonitorLoop()
    }

    /**
     * Orderly teardown after a start failure: show the error briefly, release anything that was
     * partially acquired and leave the foreground state so no zombie notification remains.
     */
    private suspend fun handleStartupFailure(t: Throwable) {
        val c = runCatching { app.container }.getOrNull()
        val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
        runCatching {
            notifySafely(
                buildNotification(statusOverride = lstr(R.string.notification_start_failed, message)),
            )
        }

        if (c != null) {
            runCatching { withContext(Dispatchers.Default) { c.mdnsAdvertiser.stop() } }
            runCatching { withContext(Dispatchers.Default) { c.server.stop() } }
            runCatching { withTimeoutOrNull(SHIZUKU_RELEASE_TIMEOUT_MS) { c.shizukuManager.releaseBoost() } }
            runCatching { withContext(Dispatchers.Default) { c.wakeLockManager.release() } }
        }

        serverReady = false
        boundPort = 0
        isRunning.set(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun promoteToForeground(settings: AppSettings): Boolean {
        val notification = buildNotification(settings = settings, statusOverride = null)
        return try {
            // Android 14+ (API 34+): use specialUse to avoid the 6-hour-per-24h dataSync FGS timeout
            // for an always-on local LLM API server; API 29-33 fall back to dataSync.
            val fgsType = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                else -> 0
            }
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                fgsType,
            )
            true
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed", t)
            false
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Live monitor loop
    // ---------------------------------------------------------------------------------------------

    private fun startMonitorLoop() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            var lastWakeLockRenewAt = SystemClock.elapsedRealtime()
            while (isActive) {
                delay(MONITOR_INTERVAL_MS)
                if (!isRunning.get()) break
                try {
                    val c = app.container
                    val settings = c.settingsRepository.settings.value

                    // Refresh device health off the main thread (binder reads, rate-limited
                    // internally by DeviceHealthMonitor).
                    val health = withContext(Dispatchers.Default) { c.healthMonitor.refresh() }

                    if (settings.enableAdaptiveThreads) {
                        val bigCoreMask = if (settings.pinBigCores) c.cpuTopology.bigCoreMask else 0L
                        c.lifecycle.applyThermalThreadBudget(
                            health.recommendedDecodeThreads,
                            health.recommendedPrefillThreads,
                            bigCoreMask,
                        )
                    }

                    // Refresh the WakeLock timeout (locks are acquired with a finite timeout)
                    // once every 15 minutes. ExtremeWakeLockManager also has its own watchdog;
                    // calling renewIfHeld() is idempotent and only acts while the lock is held.
                    val now = SystemClock.elapsedRealtime()
                    if (settings.enableStrongWakeLock && now - lastWakeLockRenewAt >= WAKE_LOCK_RENEW_INTERVAL_MS) {
                        runCatching { c.wakeLockManager.renewIfHeld() }
                            .onFailure { Log.w(TAG, "WakeLock renew failed", it) }
                        lastWakeLockRenewAt = now
                    }

                    // Keep URL / model / tok/s / WakeLock / Shizuku status live.
                    refreshNotification()

                    // Detect a port that silently died, or a Ktor engine that stopped while the
                    // foreground service is still alive, and rebind it automatically.
                    ensureServerAlive(c, settings)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Log.w(TAG, "Monitor tick failed", t)
                }
            }
        }
    }

    /**
     * Keeps the HTTP listener alive independently of the model lifecycle.
     *
     * Some OEM power managers and network transitions can close the CIO listener while the
     * process (and the loaded model) stay alive. Every monitor tick checks the Ktor state and,
     * at a lower frequency, probes the actual TCP port. If either is unhealthy the server is
     * rebound without touching the loaded model or the scheduler.
     */
    private suspend fun ensureServerAlive(c: AppContainer, settings: AppSettings) {
        if (!isRunning.get() || isStopping.get()) return
        if (isRebindingServer) return
        val now = SystemClock.elapsedRealtime()
        val state = c.server.state.value
        var probeFailed = false

        if (state is ServerState.Running && now - lastServerProbeAtMs >= SERVER_PROBE_INTERVAL_MS) {
            lastServerProbeAtMs = now
            probeFailed = !probeServerPort(settings)
        }

        val needsRestart = state !is ServerState.Running || probeFailed
        if (!needsRestart) return
        if (now - lastServerRestartAtMs < SERVER_RESTART_COOLDOWN_MS) return
        lastServerRestartAtMs = now

        isRebindingServer = true
        Log.w(
            TAG,
            "HTTP server unavailable (state=$state, portProbeFailed=$probeFailed); rebinding",
        )
        try {
            withContext(Dispatchers.Default) {
                runCatching { c.server.stop(100L, 1000L) }
                c.server.start(settings.toServerConfig())
            }
            val resolvedPort = withContext(Dispatchers.Default) {
                withTimeoutOrNull(PORT_RESOLVE_TIMEOUT_MS) { c.server.resolvedPort() }
            }
            boundPort = resolvedPort?.takeIf { it > 0 } ?: settings.port
            serverReady = c.server.state.value is ServerState.Running
            if (settings.enableMdns && settings.host == WILDCARD_HOST) {
                runCatching {
                    withContext(Dispatchers.Default) {
                        c.mdnsAdvertiser.start(boundPort, MDNS_SERVICE_NAME)
                    }
                }.onFailure { Log.w(TAG, "mDNS re-registration failed after watchdog restart", it) }
            }
            refreshNotification()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Watchdog failed to rebind the HTTP server", t)
        } finally {
            isRebindingServer = false
        }
    }

    private suspend fun probeServerPort(settings: AppSettings): Boolean = withContext(Dispatchers.IO) {
        val port = boundPort.takeIf { it > 0 } ?: settings.port
        if (port <= 0) return@withContext false

        val host = settings.host.trim().takeIf {
            it.isNotEmpty() && it != WILDCARD_HOST && it != "::" && it != "[::]" && it != "*"
        }
        val addresses = LinkedHashSet<InetAddress>()
        if (host != null) {
            runCatching { InetAddress.getAllByName(host) }.getOrDefault(emptyArray()).forEach { addresses.add(it) }
        } else {
            addresses.add(InetAddress.getByName("127.0.0.1"))
            runCatching { InetAddress.getByName("::1") }.getOrNull()?.let { addresses.add(it) }
        }

        for (address in addresses) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(address, port), SERVER_PROBE_TIMEOUT_MS)
                return@withContext true
            } catch (_: Exception) {
                // Try the next loopback address.
            } finally {
                runCatching { socket.close() }
            }
        }
        false
    }

    // ---------------------------------------------------------------------------------------------
    // ACTION_RECLAIM_RAM
    // ---------------------------------------------------------------------------------------------

    private fun handleReclaimRam() {
        serviceScope.launch {
            try {
                val c = app.container
                val settings = c.settingsRepository.settings.value

                // Always safe: drop KV cache memory without unloading the model or cancelling
                // in-flight generation.
                runCatching { withContext(Dispatchers.Default) { c.lifecycle.clearKvCache() } }
                    .onFailure { Log.w(TAG, "clearKvCache failed during reclaim", it) }

                // Optional Shizuku page-cache reclaim. Only attempted when turbo is enabled; a
                // failure simply means no extra RAM could be freed.
                var reclaimedMb = 0
                if (settings.enableShizukuTurbo) {
                    reclaimedMb = runCatching {
                        withTimeoutOrNull(RECLAIM_TIMEOUT_MS) {
                            withContext(Dispatchers.Default) { c.shizukuManager.reclaimRamBeforeModelLoad() }
                        }
                    }.getOrNull() ?: 0
                }

                if (isRunning.get()) {
                    val freedPart = if (reclaimedMb > 0) {
                        lstr(R.string.notification_reclaim_freed_mb, reclaimedMb)
                    } else {
                        ""
                    }
                    val detail = lstr(R.string.notification_reclaim_done, freedPart)
                    val notification = withContext(Dispatchers.Default) {
                        buildNotification(
                            settings = c.settingsRepository.settings.value,
                            statusOverride = detail,
                        )
                    }
                    notifySafely(notification)
                    // Return to the live status view after a short while.
                    launch {
                        delay(RECLAIM_STATUS_VISIBLE_MS)
                        if (isRunning.get()) refreshNotification()
                    }
                } else {
                    // Service was started only for this action: nothing to keep alive.
                    stopSelf()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "RAM reclaim failed", t)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // ACTION_STOP
    // ---------------------------------------------------------------------------------------------

    private fun handleStop() {
        if (!isStopping.compareAndSet(false, true)) return

        isRunning.set(false)
        serverReady = false
        monitorJob?.cancel()
        monitorJob = null
        startupJob?.cancel()
        startupJob = null
        stopJob?.cancel()

        // Keep the foreground notification until teardown finishes, then remove it and stop.
        stopJob = serviceScope.launch {
            cleanupRuntime()
            // A new ACTION_START may have superseded this stop while cleanup was running.
            if (isRunning.get()) return@launch
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Graceful teardown shared by ACTION_STOP and start-failure handling. Idempotent. */
    private suspend fun cleanupRuntime() {
        val c = runCatching { app.container }.getOrNull() ?: return

        // 1. Stop advertising on the LAN.
        runCatching { withContext(Dispatchers.Default) { c.mdnsAdvertiser.stop() } }
            .onFailure { Log.w(TAG, "mDNS stop failed", it) }

        // 2. Stop the HTTP server (closes sockets; in-flight requests get the grace period).
        runCatching { withContext(Dispatchers.Default) { c.server.stop() } }
            .onFailure { Log.w(TAG, "Server stop failed", it) }

        // 3. Release the optional Shizuku Turbo boost.
        runCatching { withTimeoutOrNull(SHIZUKU_RELEASE_TIMEOUT_MS) { c.shizukuManager.releaseBoost() } }
            .onFailure { Log.w(TAG, "Shizuku release failed", it) }

        // 4. Free KV cache memory. The model stays governed by keep-alive expiry; shutdown() is
        //    deliberately not called because it is terminal for the container.
        runCatching { withContext(Dispatchers.Default) { c.lifecycle.clearKvCache() } }
            .onFailure { Log.w(TAG, "KV cache clear failed", it) }

        // 5. Release CPU / Wi-Fi low-latency / multicast locks.
        runCatching { withContext(Dispatchers.Default) { c.wakeLockManager.release() } }
            .onFailure { Log.w(TAG, "WakeLock release failed", it) }

        boundPort = 0
        serverReady = false
    }

    // ---------------------------------------------------------------------------------------------
    // Notification
    // ---------------------------------------------------------------------------------------------

    private suspend fun refreshNotification() {
        val settings = runCatching { app.container.settingsRepository.settings.value }
            .getOrDefault(AppSettings())
        val notification = withContext(Dispatchers.Default) {
            buildNotification(settings = settings, statusOverride = null)
        }
        notifySafely(notification)
    }

    private fun notifySafely(notification: Notification) {
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification) }
            .onFailure { Log.w(TAG, "Notification update failed", it) }
    }

    /**
     * Builds the ongoing M3-styled notification. It intentionally keeps the notification ID stable
     * so updates coalesce and only the first post makes a sound (the channel is low-importance and
     * silent anyway).
     */
    private fun buildNotification(
        settings: AppSettings = AppSettings(),
        statusOverride: String? = null,
    ): Notification {
        val c = runCatching { app.container }.getOrNull()

        val serverState = c?.server?.state?.value
        val port = (serverState as? ServerState.Running)?.port
            ?.takeIf { it > 0 }
            ?: boundPort.takeIf { it > 0 }
            ?: settings.port

        val endpointInfo = c?.let { runCatching { it.networkResolver.resolve() }.getOrNull() }
        val url = if (c != null && endpointInfo != null) {
            runCatching {
                c.networkResolver.resolveBaseUrl(
                    host = settings.host,
                    port = port,
                    info = endpointInfo,
                )
            }.getOrElse { fallbackUrl(settings.host, port) }
        } else {
            fallbackUrl(settings.host, port)
        }
        val tailscaleUrl = endpointInfo?.tailscaleIp
            ?.takeIf { it.isNotBlank() && settings.host == WILDCARD_HOST }
            ?.let { "http://$it:$port" }
            ?.takeIf { it != url }

        val status = statusOverride ?: statusLabel(serverState, serverReady)
        val loadedModelId = c?.lifecycle?.loadedModel?.value?.descriptor?.id
        val modelText = loadedModelId?.takeIf { it.isNotBlank() }
            ?: lstr(R.string.notification_model_none)
        val tokensPerSecond = c?.server?.logStore?.metrics?.value?.lastTokensPerSecond ?: 0.0
        val wakeLock = if (c != null) {
            describeWakeLock(c.wakeLockManager.status.value)
        } else {
            lstr(R.string.notification_wakelock_off)
        }

        val bigText = buildString {
            appendLine(lstr(R.string.notification_line_status, status))
            appendLine(lstr(R.string.notification_line_address, url))
            if (tailscaleUrl != null) {
                appendLine(lstr(R.string.notification_line_tailscale, tailscaleUrl))
            }
            appendLine(lstr(R.string.notification_line_model, modelText))
            appendLine(lstr(R.string.notification_line_speed, formatTokensPerSecond(tokensPerSecond)))
            appendLine(lstr(R.string.notification_line_wakelock, wakeLock))
            if (settings.enableShizukuTurbo) {
                val boosted = c?.shizukuManager?.state?.value?.boostApplied == true
                val shizukuText = lstr(
                    if (boosted) {
                        R.string.notification_shizuku_active
                    } else {
                        R.string.notification_shizuku_standby
                    },
                )
                appendLine(lstr(R.string.notification_line_shizuku, shizukuText))
            }
            if (settings.enableStrongWakeLock) {
                val powerText = lstr(
                    if (settings.enableWifiLowLatencyLock) {
                        R.string.notification_power_wifi_low_latency
                    } else {
                        R.string.notification_power_cpu_only
                    },
                )
                appendLine(lstr(R.string.notification_line_power_mode, powerText))
            }
        }.trimEnd()

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pocketllm)
            .setColor(NOTIFICATION_COLOR)
            .setColorized(true)
            .setContentTitle(lstr(R.string.notification_channel_name))
            .setContentText("$status · $url")
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setAutoCancel(false)
            .setLocalOnly(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentPendingIntent)
            .addAction(0, lstr(R.string.notification_action_stop), stopPendingIntent)
            .addAction(0, lstr(R.string.notification_action_reclaim), reclaimPendingIntent)

        return builder.build()
    }

    private fun statusLabel(serverState: ServerState?, serverReady: Boolean): String =
        when (serverState) {
            is ServerState.Running -> lstr(R.string.notification_status_running)
            is ServerState.Error -> lstr(R.string.notification_status_error, serverState.message)
            is ServerState.Starting -> lstr(R.string.notification_status_starting)
            else -> if (serverReady) {
                lstr(R.string.notification_status_running)
            } else {
                lstr(R.string.notification_status_starting)
            }
        }

    private fun describeWakeLock(status: WakeLockStatus): String {
        if (!status.cpuWakeLockHeld) return lstr(R.string.notification_wakelock_off)
        val wifiSuffix = if (status.wifiLockHeld) {
            lstr(R.string.notification_wakelock_plus_wifi)
        } else {
            ""
        }
        val mdnsSuffix = if (status.multicastLockHeld) {
            lstr(R.string.notification_wakelock_plus_mdns)
        } else {
            ""
        }
        return lstr(R.string.notification_wakelock_active_cpu, wifiSuffix, mdnsSuffix)
    }

    private fun formatTokensPerSecond(tps: Double): String =
        if (tps.isFinite() && tps > 0.0) {
            String.format(Locale.US, "%.1f tok/s", tps)
        } else {
            lstr(R.string.notification_speed_idle)
        }

    private fun fallbackUrl(host: String, port: Int): String {
        val displayHost = when (host) {
            "", WILDCARD_HOST, "::", "[::]" -> "127.0.0.1"
            else -> host
        }
        return "http://$displayHost:$port"
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            lstr(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = lstr(R.string.notification_channel_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, LlmServerForegroundService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildLaunchPendingIntent(): PendingIntent? {
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return null
        return PendingIntent.getActivity(
            this,
            REQUEST_CONTENT,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Companion helpers
    // ---------------------------------------------------------------------------------------------

    companion object {
        private const val TAG = "LlmServerFgService"

        /** Start the server (and begin the foreground service). */
        const val ACTION_START = "com.pocketllm.api.action.START"

        /** Rebind the HTTP server in-place after a bind host or port change. */
        const val ACTION_RESTART = "com.pocketllm.api.action.RESTART"

        /** Stop the server, release locks and remove the foreground notification. */
        const val ACTION_STOP = "com.pocketllm.api.action.STOP"

        /** Free KV cache / page cache memory without stopping the server. */
        const val ACTION_RECLAIM_RAM = "com.pocketllm.api.action.RECLAIM_RAM"

        /** Shared with the UI if it needs to reference the channel directly. */
        const val CHANNEL_ID = "pocketllm_server"
        const val NOTIFICATION_ID = 1001

        private const val REQUEST_CONTENT = 1
        private const val REQUEST_STOP = 2
        private const val REQUEST_RECLAIM = 3

        private const val WILDCARD_HOST = "0.0.0.0"
        private const val MDNS_SERVICE_NAME = "PhoneLLMAPI"

        /** Material 3 baseline primary; colorized so the ongoing card reads as an M3 surface. */
        private val NOTIFICATION_COLOR: Int = Color.rgb(0x67, 0x50, 0xA4)

        private const val MONITOR_INTERVAL_MS = 5_000L

        /** Locks are acquired with a finite timeout; renew well before it expires. */
        private const val WAKE_LOCK_RENEW_INTERVAL_MS = 15L * 60_000L

        private const val PORT_RESOLVE_TIMEOUT_MS = 5_000L
        private const val SERVER_PROBE_INTERVAL_MS = 15_000L
        private const val SERVER_PROBE_TIMEOUT_MS = 1_500
        private const val SERVER_RESTART_COOLDOWN_MS = 15_000L
        private const val RECLAIM_TIMEOUT_MS = 5_000L
        private const val SHIZUKU_RELEASE_TIMEOUT_MS = 2_000L
        private const val RECLAIM_STATUS_VISIBLE_MS = 3_500L

        /**
         * Starts the foreground server from a UI/Activity/Worker context. On API 26+ this uses
         * `startForegroundService`, so the service must call `startForeground` promptly — which
         * [LlmServerForegroundService] does before any heavy work.
         */
        @JvmStatic
        fun startServer(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, LlmServerForegroundService::class.java)
                .setAction(ACTION_START)
            ContextCompat.startForegroundService(appContext, intent)
        }

        /** Rebinds the already-running foreground server after bind host or port changes. */
        @JvmStatic
        fun restartServer(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, LlmServerForegroundService::class.java)
                .setAction(ACTION_RESTART)
            runCatching { appContext.startService(intent) }
        }
        /**
         * Stops the server. Sends [ACTION_STOP] through `startService` so the full ordered
         * teardown runs; if the OS rejects starting a background service from the background,
         * falls back to `stopService` (whose [onDestroy] performs idempotent cleanup). Installed
         * notification actions use the same [ACTION_STOP] intent via a PendingIntent.
         */
        @JvmStatic
        fun stopServer(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, LlmServerForegroundService::class.java)
                .setAction(ACTION_STOP)
            runCatching { appContext.startService(intent) }
                .onFailure {
                    runCatching {
                        appContext.stopService(Intent(appContext, LlmServerForegroundService::class.java))
                    }
                }
        }

        /**
         * Sends [ACTION_RECLAIM_RAM] to a running server. Useful for the UI's "Free RAM" button;
         * the notification action does the same via [PendingIntent].
         */
        @JvmStatic
        fun reclaimRam(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, LlmServerForegroundService::class.java)
                .setAction(ACTION_RECLAIM_RAM)
            runCatching { appContext.startService(intent) }
        }
    }
}
