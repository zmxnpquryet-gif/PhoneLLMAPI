package com.pocketllm.api.ui

import com.pocketllm.api.data.DownloadProgress
import com.pocketllm.api.server.ApiRequestLog
import com.pocketllm.api.server.ServerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScreenStateTest {
    private val initial = PocketLlmUiState()

    @Test
    fun streamingTokenOnlyChangesPlayground() {
        val reply = PlaygroundMessage("turn", "assistant", "a", isStreaming = true)
        val before = initial.copy(playgroundMessages = listOf(reply), playgroundGenerating = true)
        val after = before.copy(playgroundMessages = listOf(reply.copy(content = "ab")))

        assertNotEquals(before.playground(), after.playground())
        assertSame(after.playgroundMessages, after.playground().messages)
        assertEquals(before.dashboard(), after.dashboard())
        assertEquals(before.models(), after.models())
        assertEquals(before.logs(), after.logs())
        assertEquals(before.preferences(), after.preferences())
    }

    @Test
    fun downloadProgressOnlyChangesModelsButLoadingAlsoUpdatesDashboard() {
        val progress = DownloadProgress("demo", "demo.gguf", 50L, 100L)
        val downloading = initial.copy(downloads = mapOf(progress.modelTag to progress))
        assertSame(downloading.downloads, downloading.models().downloads)
        assertEquals(initial.dashboard(), downloading.dashboard())
        assertEquals(initial.playground(), downloading.playground())
        assertEquals(initial.logs(), downloading.logs())
        assertEquals(initial.preferences(), downloading.preferences())

        val loading = initial.copy(isModelLoading = true)
        assertTrue(loading.models().isModelLoading)
        assertTrue(loading.dashboard().isModelLoading)
    }

    @Test
    fun requestLogOnlyChangesLogsWhileMetricsAlsoUpdateDashboard() {
        val request = ApiRequestLog("1", 10L, "GET", "/", "127.0.0.1", statusCode = 200, latencyMs = 2L)
        val logged = initial.copy(requestLogs = listOf(request))
        assertSame(logged.requestLogs, logged.logs().requestLogs)
        assertEquals(initial.dashboard(), logged.dashboard())
        assertEquals(initial.models(), logged.models())
        assertEquals(initial.playground(), logged.playground())
        assertEquals(initial.preferences(), logged.preferences())

        val metrics = initial.copy(serverMetrics = initial.serverMetrics.copy(totalRequests = 1L))
        assertEquals(1L, metrics.dashboard().serverMetrics.totalRequests)
        assertEquals(1L, metrics.logs().serverMetrics.totalRequests)
    }

    @Test
    fun playgroundTracksHttpAvailabilityAndSelectedModelButIgnoresThemeChanges() {
        val starting = initial.copy(serverState = ServerState.Starting)
        val running = starting.copy(serverState = ServerState.Running("localhost", 11434, 1L))
        assertFalse(starting.playground().httpLive)
        assertTrue(running.playground().httpLive)
        assertEquals(running.serverState, running.dashboard().serverState)

        val themed = running.copy(settings = running.settings.copy(useDynamicColor = !running.settings.useDynamicColor))
        assertNotEquals(running.preferences(), themed.preferences())
        assertEquals(running.playground(), themed.playground())
        val selected = themed.copy(settings = themed.settings.copy(selectedModelId = "demo"))
        assertEquals("demo", selected.playground().targetModelId)
    }
}
