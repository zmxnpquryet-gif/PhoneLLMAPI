package com.pocketllm.api.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.ModelTraining
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.pocketllm.api.R
import com.pocketllm.api.server.ApiRequestLog
import com.pocketllm.api.server.ServerState
import com.pocketllm.api.ui.PocketLlmUiState
import com.pocketllm.api.ui.theme.PocketColors
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Forced-landscape monitoring dashboard mode.
 *
 * Shows strictly three live operational panes — Active Model, System Metrics, and Live Request
 * Logs — plus a compact header strip with an explicit Exit button.
 *
 * Phone landscape keeps the two-column model/metrics + logs layout. Larger tablets switch to a
 * model/metrics top row with a full-width log pane so the metrics do not stretch into huge,
 * empty tiles.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LandscapeDashboardModeScreen(
    state: PocketLlmUiState,
    baseUrl: String,
    onExitDashboardMode: () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val isRunning = state.serverState is ServerState.Running
    val logListState = rememberLazyListState()
    val latestLogId = state.requestLogs.firstOrNull()?.id
    val compact = configuration.screenHeightDp < 480
    val veryCompact = configuration.screenHeightDp < 400
    val wide = configuration.screenWidthDp >= 760 && configuration.screenHeightDp >= 520

    LaunchedEffect(latestLogId) {
        if (latestLogId != null) {
            logListState.animateScrollToItem(0)
        }
    }

    val loaded = state.loadedModel
    val selectedDescriptor = loaded?.descriptor ?: state.installedModels.firstOrNull {
        it.id.equals(state.settings.selectedModelId, ignoreCase = true)
    }
    val tailscaleUrl = state.networkInfo.tailscaleIp
        ?.takeIf { it.isNotBlank() }
        ?.let { "http://$it:${state.settings.port}" }
        ?.takeIf { it != baseUrl }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
        ) {
            DashboardModeHeader(
                state = state,
                baseUrl = baseUrl,
                tailscaleUrl = tailscaleUrl,
                isRunning = isRunning,
                compact = compact,
                onExitDashboardMode = onExitDashboardMode,
            )

            if (wide) {
                // Tablet / large foldable: model and metrics share a bounded top row, and the
                // log stream gets the full remaining width and height.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(250.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ModelPanel(
                        state = state,
                        selectedDescriptor = selectedDescriptor,
                        loaded = loaded,
                        compact = false,
                        veryCompact = false,
                        baseUrl = baseUrl,
                        tailscaleUrl = tailscaleUrl,
                        showConnectionDetails = true,
                        modifier = Modifier
                            .weight(0.38f)
                            .fillMaxHeight(),
                    )
                    MetricsPanel(
                        state = state,
                        compact = false,
                        modifier = Modifier
                            .weight(0.62f)
                            .fillMaxHeight(),
                    )
                }
                LogsPanel(
                    state = state,
                    baseUrl = baseUrl,
                    logListState = logListState,
                    compact = false,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.46f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
                    ) {
                        ModelPanel(
                            state = state,
                            selectedDescriptor = selectedDescriptor,
                            loaded = loaded,
                            compact = compact,
                            veryCompact = veryCompact,
                            baseUrl = baseUrl,
                            tailscaleUrl = tailscaleUrl,
                            showConnectionDetails = false,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MetricsPanel(
                            state = state,
                            compact = compact,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                    LogsPanel(
                        state = state,
                        baseUrl = baseUrl,
                        logListState = logListState,
                        compact = compact,
                        modifier = Modifier
                            .weight(0.54f)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun DashboardModeHeader(
    state: PocketLlmUiState,
    baseUrl: String,
    tailscaleUrl: String?,
    isRunning: Boolean,
    compact: Boolean,
    onExitDashboardMode: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
            modifier = Modifier.weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(
                        when (state.serverState) {
                            is ServerState.Running -> PocketColors.Emerald
                            is ServerState.Error -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.outline
                        },
                    ),
            )
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Black,
                maxLines = 1,
            )
            Surface(
                shape = CircleShape,
                color = if (isRunning) {
                    PocketColors.Emerald.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
            ) {
                Text(
                    text = when (val s = state.serverState) {
                        is ServerState.Running -> stringResource(R.string.dashboard_badge_live, s.port)
                        is ServerState.Starting -> stringResource(R.string.dashboard_badge_starting)
                        is ServerState.Error -> stringResource(R.string.dashboard_badge_error)
                        is ServerState.Stopped -> stringResource(R.string.dashboard_badge_stopped)
                    },
                    style = PocketMonoStyle,
                    fontWeight = FontWeight.Bold,
                    color = if (isRunning) PocketColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            Text(
                text = if (tailscaleUrl != null) "$baseUrl  ·  TS $tailscaleUrl" else baseUrl,
                style = PocketMonoStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.width(10.dp))

        FilledTonalButton(
            onClick = onExitDashboardMode,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CloseFullscreen,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.dashboard_mode_exit),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ModelPanel(
    state: PocketLlmUiState,
    selectedDescriptor: com.pocketllm.api.engine.ModelDescriptor?,
    loaded: com.pocketllm.api.engine.LoadedModelInfo?,
    compact: Boolean,
    veryCompact: Boolean,
    baseUrl: String,
    tailscaleUrl: String?,
    showConnectionDetails: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .then(if (showConnectionDetails) Modifier.fillMaxHeight() else Modifier)
                .fillMaxWidth()
                .padding(if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ModelTraining,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(if (compact) 16.dp else 18.dp),
                    )
                    Text(
                        text = stringResource(R.string.dashboard_mode_section_model),
                        style = if (compact) {
                            MaterialTheme.typography.labelMedium
                        } else {
                            MaterialTheme.typography.labelLarge
                        },
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = if (loaded != null) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                ) {
                    Text(
                        text = stringResource(
                            when {
                                state.isModelLoading -> R.string.dashboard_badge_starting
                                loaded != null -> R.string.state_loaded
                                else -> R.string.state_standby
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (loaded != null) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }

            val modelTitle = selectedDescriptor?.displayName ?: state.settings.selectedModelId
            val modelId = selectedDescriptor?.id ?: state.settings.selectedModelId

            Text(
                text = modelTitle,
                style = if (compact) {
                    MaterialTheme.typography.titleSmall
                } else {
                    MaterialTheme.typography.titleMedium
                },
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!veryCompact) {
                Text(
                    text = modelId,
                    style = PocketMonoStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            AnimatedVisibility(visible = state.isModelLoading) {
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val ctx = loaded?.config?.contextLength ?: state.settings.contextLength
                val kv = loaded?.config?.kvCacheType?.name ?: state.settings.kvCacheType.name
                CompactSpecPill("CTX $ctx")
                CompactSpecPill("KV $kv")
                if (state.settings.enableGpu) {
                    val gpuLayers = loaded?.config?.gpuLayers ?: -1
                    CompactSpecPill(
                        when {
                            gpuLayers > 0 -> if (gpuLayers >= 999) "GPU ALL" else "GPU ${gpuLayers}L"
                            gpuLayers == 0 -> "CPU"
                            else -> "GPU"
                        },
                    )
                }
                if (selectedDescriptor?.isDecisionModel == true) {
                    CompactSpecPill("System One")
                } else {
                    val thinkLabel = if (state.settings.defaultThinkingEnabled) {
                        if (state.settings.defaultThinkingBudget < 0) "Think MAX"
                        else "Think ${state.settings.defaultThinkingBudget}"
                    } else {
                        "Think OFF"
                    }
                    CompactSpecPill(thinkLabel)
                }
            }

            if (showConnectionDetails) {
                Spacer(Modifier.weight(1f))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = baseUrl,
                        style = PocketMonoStyle.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tailscaleUrl != null) {
                        Text(
                            text = "TS $tailscaleUrl",
                            style = PocketMonoStyle.copy(fontSize = 11.sp),
                            color = PocketColors.Emerald,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = state.nativeBackendInfo,
                        style = PocketMonoStyle.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricsPanel(
    state: PocketLlmUiState,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val health = state.deviceHealth
    val availGb = health.availableRamBytes / (1024.0 * 1024.0 * 1024.0)
    val totalGb = (health.totalRamBytes / (1024.0 * 1024.0 * 1024.0)).coerceAtLeast(0.1)
    val usedRamFraction = (1.0 - (availGb / totalGb)).coerceIn(0.0, 1.0).toFloat()

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.dashboard_mode_section_metrics),
                    style = if (compact) {
                        MaterialTheme.typography.labelMedium
                    } else {
                        MaterialTheme.typography.labelLarge
                    },
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    text = state.cpuTopology.socName,
                    style = PocketMonoStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
            ) {
                CompactMetricBox(
                    icon = Icons.Rounded.Speed,
                    label = stringResource(R.string.dashboard_metric_speed_title),
                    value = String.format(Locale.US, "%.1f tok/s", state.serverMetrics.lastTokensPerSecond),
                    detail = String.format(
                        Locale.US,
                        "Peak %.1f · %d req",
                        state.serverMetrics.peakTokensPerSecond,
                        state.serverMetrics.totalRequests,
                    ),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                CompactMetricBox(
                    icon = Icons.Rounded.Memory,
                    label = stringResource(R.string.dashboard_metric_ram_title),
                    value = String.format(Locale.US, "%.1f/%.1f GB", availGb, totalGb),
                    detail = "KV ${state.serverMetrics.totalKvReusedTokens} tok",
                    progress = usedRamFraction,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
            ) {
                CompactMetricBox(
                    icon = if (health.isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.DeviceThermostat,
                    label = stringResource(R.string.dashboard_metric_thermal_title),
                    value = String.format(Locale.US, "%.1f°C · %d%%", health.batteryTempC, health.batteryPercent),
                    detail = health.thermalLabel,
                    containerColor = if (health.guardAllowed) {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    contentColor = if (health.guardAllowed) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                CompactMetricBox(
                    icon = Icons.Rounded.Tune,
                    label = stringResource(R.string.dashboard_mode_metric_threads_queue),
                    value = "D:${health.recommendedDecodeThreads} / P:${health.recommendedPrefillThreads}",
                    detail = stringResource(
                        R.string.logs_subtitle,
                        state.schedulerSnapshot.activeCount,
                        state.schedulerSnapshot.queuedCount,
                        state.schedulerSnapshot.totalRejected,
                    ),
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LogsPanel(
    state: PocketLlmUiState,
    baseUrl: String,
    logListState: androidx.compose.foundation.lazy.LazyListState,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(if (compact) 16.dp else 18.dp),
                    )
                    Text(
                        text = stringResource(R.string.dashboard_mode_section_logs),
                        style = if (compact) {
                            MaterialTheme.typography.labelMedium
                        } else {
                            MaterialTheme.typography.labelLarge
                        },
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "${state.serverMetrics.totalRequests} req · ${state.serverMetrics.totalCompletionTokens} tok",
                    style = PocketMonoStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            if (state.requestLogs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(MaterialShapes.SoftBurst.toShape())
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.logs_empty_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.logs_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Text(
                            text = baseUrl,
                            style = PocketMonoStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = logListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(state.requestLogs, key = { it.id }) { entry ->
                        LandscapeLogRow(entry)
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSpecPill(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = text,
            style = PocketMonoStyle.copy(fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun CompactMetricBox(
    icon: ImageVector,
    label: String,
    value: String,
    detail: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val tight = maxHeight < 76.dp
            val showDetail = maxHeight >= 58.dp
            val progressValue = progress ?: 0f
            val showProgress = progress != null && maxHeight >= 46.dp
            val horizontalPadding = 8.dp
            val verticalPadding = if (tight) 5.dp else 7.dp

            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = horizontalPadding, vertical = verticalPadding)
                        .padding(bottom = if (showProgress) 3.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(if (tight) 1.dp else 2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(if (tight) 12.dp else 14.dp),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = if (tight) 10.sp else 11.sp,
                                lineHeight = if (tight) 11.sp else 12.sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = value,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Black,
                                lineHeight = 1.05.em,
                            ),
                            maxLines = 1,
                            softWrap = false,
                            autoSize = TextAutoSize.StepBased(
                                minFontSize = 9.sp,
                                maxFontSize = 18.sp,
                                stepSize = 0.5.sp,
                            ),
                        )
                    }

                    if (showDetail) {
                        Text(
                            text = detail,
                            style = PocketMonoStyle.copy(fontSize = 9.sp, lineHeight = 11.sp),
                            color = contentColor.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (showProgress) {
                    LinearProgressIndicator(
                        progress = { progressValue },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = horizontalPadding)
                            .height(3.dp)
                            .clip(CircleShape),
                        trackColor = contentColor.copy(alpha = 0.20f),
                        color = contentColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun LandscapeLogRow(entry: ApiRequestLog) {
    val statusColor = when {
        entry.statusCode in 200..299 -> PocketColors.Emerald
        entry.statusCode in 400..499 -> Color(0xFFF59E0B)
        else -> MaterialTheme.colorScheme.error
    }
    val timeText = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(entry.timestampMs))

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = statusColor.copy(alpha = 0.18f),
                    ) {
                        Text(
                            text = "${entry.statusCode}",
                            style = PocketMonoStyle.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        text = "${entry.method} ${entry.path}",
                        style = PocketMonoStyle.copy(fontSize = 12.sp),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = timeText,
                    style = PocketMonoStyle.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val metaParts = buildList {
                if (!entry.model.isNullOrBlank()) add(entry.model!!)
                add("${entry.latencyMs}ms")
                if (entry.promptTokens > 0 || entry.completionTokens > 0) {
                    add("${entry.promptTokens}→${entry.completionTokens}t")
                }
                if (entry.tokensPerSecond > 0.0) {
                    add(String.format(Locale.US, "%.1f tok/s", entry.tokensPerSecond))
                }
                add(entry.clientIp)
            }
            Text(
                text = metaParts.joinToString(" · "),
                style = PocketMonoStyle.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (!entry.errorMessage.isNullOrBlank()) {
                Text(
                    text = entry.errorMessage!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
