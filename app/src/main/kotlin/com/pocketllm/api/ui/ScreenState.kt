package com.pocketllm.api.ui

import com.pocketllm.api.data.AppSettings
import com.pocketllm.api.data.DownloadProgress
import com.pocketllm.api.engine.LoadedModelInfo
import com.pocketllm.api.engine.ModelDescriptor
import com.pocketllm.api.engine.SchedulerSnapshot
import com.pocketllm.api.server.ApiRequestLog
import com.pocketllm.api.server.ServerLiveMetrics
import com.pocketllm.api.server.ServerState
import com.pocketllm.api.shizuku.ShizukuTurboState
import com.pocketllm.api.system.CpuTopology
import com.pocketllm.api.system.DeviceHealthSnapshot
import com.pocketllm.api.system.NetworkEndpointInfo
import com.pocketllm.api.system.WakeLockStatus

// Only the visible destination derives its inputs. Lists are shared with the ViewModel
// snapshot, and unrelated updates (e.g. a chat token while browsing models) compare equal.
data class DashboardUiState(
    val serverState: ServerState,
    val settings: AppSettings,
    val installedModels: List<ModelDescriptor>,
    val loadedModel: LoadedModelInfo?,
    val isModelLoading: Boolean,
    val wakeLockStatus: WakeLockStatus,
    val deviceHealth: DeviceHealthSnapshot,
    val networkInfo: NetworkEndpointInfo,
    val shizukuState: ShizukuTurboState,
    val serverMetrics: ServerLiveMetrics,
    val cpuTopology: CpuTopology,
    val nativeBackendInfo: String,
    val mdnsActive: Boolean,
)

internal fun PocketLlmUiState.dashboard() = DashboardUiState(
    serverState, settings, installedModels, loadedModel, isModelLoading, wakeLockStatus,
    deviceHealth, networkInfo, shizukuState, serverMetrics, cpuTopology, nativeBackendInfo, mdnsActive,
)

data class ModelsUiState(
    val settings: AppSettings,
    val installedModels: List<ModelDescriptor>,
    val loadedModel: LoadedModelInfo?,
    val isModelLoading: Boolean,
    val downloads: Map<String, DownloadProgress>,
    val deviceHealth: DeviceHealthSnapshot,
)

internal fun PocketLlmUiState.models() = ModelsUiState(
    settings, installedModels, loadedModel, isModelLoading, downloads, deviceHealth,
)

data class PlaygroundUiState(
    val httpLive: Boolean,
    val targetModelId: String,
    val messages: List<PlaygroundMessage>,
    val generating: Boolean,
    val systemPrompt: String,
    val thinkEnabled: Boolean,
    val thinkingBudget: Int,
    val jsonMode: Boolean,
)

internal fun PocketLlmUiState.playground() = PlaygroundUiState(
    serverState is ServerState.Running, loadedModel?.descriptor?.id ?: settings.selectedModelId,
    playgroundMessages, playgroundGenerating, playgroundSystemPrompt, playgroundThinkEnabled,
    playgroundThinkingBudget, playgroundJsonMode,
)

data class LogsUiState(
    val requestLogs: List<ApiRequestLog>,
    val serverMetrics: ServerLiveMetrics,
    val schedulerSnapshot: SchedulerSnapshot,
)

internal fun PocketLlmUiState.logs() = LogsUiState(requestLogs, serverMetrics, schedulerSnapshot)

data class SettingsUiState(
    val settings: AppSettings,
    val cpuTopology: CpuTopology,
    val nativeBackendInfo: String,
    val wakeLockStatus: WakeLockStatus,
    val shizukuState: ShizukuTurboState,
    val networkInfo: NetworkEndpointInfo,
)

internal fun PocketLlmUiState.preferences() = SettingsUiState(
    settings, cpuTopology, nativeBackendInfo, wakeLockStatus, shizukuState, networkInfo,
)
