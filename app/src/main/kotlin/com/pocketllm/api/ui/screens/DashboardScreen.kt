package com.pocketllm.api.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.R
import com.pocketllm.api.server.ServerState
import com.pocketllm.api.shizuku.ShizukuAvailability
import com.pocketllm.api.system.ClientSnippetGenerator
import com.pocketllm.api.system.NetworkAddressEntry
import com.pocketllm.api.system.NetworkAddressKind
import com.pocketllm.api.system.NetworkAddressResolver
import com.pocketllm.api.system.QrCodeGenerator
import com.pocketllm.api.ui.PocketLlmUiState
import com.pocketllm.api.ui.components.AmKillAllConfirmDialog
import com.pocketllm.api.ui.components.AmKillAllWarningBanner
import com.pocketllm.api.ui.components.CopyableSnippetCard
import com.pocketllm.api.ui.components.ExpressiveMetricTile
import com.pocketllm.api.ui.components.ExpressiveSectionHeader
import com.pocketllm.api.ui.components.ExpressiveStatusBadge
import com.pocketllm.api.ui.components.QrCodeCanvas
import com.pocketllm.api.ui.theme.PocketColors
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DashboardScreen(
    state: PocketLlmUiState,
    baseUrl: String,
    overlayEndpoints: List<Pair<NetworkAddressEntry, String>> = emptyList(),
    onToggleServer: () -> Unit,
    onCopyText: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onOpenModelsTab: () -> Unit,
    onRequestBatteryExempt: () -> Unit,
    onReclaimRam: () -> Unit,
    onClearKv: () -> Unit,
    onEnterDashboardMode: () -> Unit = {},
) {
    val isRunning = state.serverState is ServerState.Running
    val isStarting = state.serverState is ServerState.Starting
    var showQrDialog by remember { mutableStateOf(false) }
    var showReclaimConfirm by remember { mutableStateOf(false) }
    var selectedSnippetIdx by rememberSaveable { mutableIntStateOf(0) }
    var selectedEndpointOverride by rememberSaveable { mutableStateOf<String?>(null) }

    val extraEndpoints = remember(baseUrl, overlayEndpoints) {
        overlayEndpoints.filter { (_, url) -> url != baseUrl }
    }
    val effectiveUrl = remember(baseUrl, extraEndpoints, selectedEndpointOverride) {
        val override = selectedEndpointOverride
        if (override != null && (override == baseUrl || extraEndpoints.any { it.second == override })) {
            override
        } else {
            baseUrl
        }
    }

    val heroContainer by animateColorAsState(
        targetValue = when (state.serverState) {
            is ServerState.Running -> MaterialTheme.colorScheme.primaryContainer
            is ServerState.Starting -> MaterialTheme.colorScheme.secondaryContainer
            is ServerState.Error -> MaterialTheme.colorScheme.errorContainer
            is ServerState.Stopped -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "heroContainer",
    )
    val heroContent by animateColorAsState(
        targetValue = when (state.serverState) {
            is ServerState.Running -> MaterialTheme.colorScheme.onPrimaryContainer
            is ServerState.Starting -> MaterialTheme.colorScheme.onSecondaryContainer
            is ServerState.Error -> MaterialTheme.colorScheme.onErrorContainer
            is ServerState.Stopped -> MaterialTheme.colorScheme.onSurface
        },
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "heroContent",
    )

    val realModels = remember(state.installedModels) {
        state.installedModels.filterNot { it.isBuiltInDiagnostic }
    }
    val loadedRealModel = state.loadedModel?.takeIf { !it.descriptor.isBuiltInDiagnostic }
    val selectedRealModelId = remember(realModels, loadedRealModel, state.settings.selectedModelId) {
        loadedRealModel?.descriptor?.id
            ?: realModels.firstOrNull { it.id.equals(state.settings.selectedModelId, ignoreCase = true) }?.id
    }
    val snippetModelId = selectedRealModelId ?: realModels.firstOrNull()?.id ?: "qwen3.5:4b"
    val apiKeyForSnippet = if (state.settings.requireAuth) state.settings.apiKey else null

    if (showQrDialog) {
        val qrMatrix = remember(effectiveUrl) { QrCodeGenerator.generate(effectiveUrl) }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            shape = MaterialTheme.shapes.large,
            title = {
                Text(
                    text = stringResource(R.string.dashboard_qr_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QrCodeCanvas(
                        matrix = qrMatrix,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = effectiveUrl,
                        style = PocketMonoStyle,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.dashboard_qr_desc, effectiveUrl),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                FilledTonalButton(onClick = { onCopyText(effectiveUrl) }) {
                    Text(stringResource(R.string.dashboard_copy_url))
                }
            },
            dismissButton = {
                TextButton(onClick = { showQrDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }

    if (showReclaimConfirm) {
        AmKillAllConfirmDialog(
            onDismiss = { showReclaimConfirm = false },
            onConfirm = onReclaimRam,
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. Header bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.app_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalIconButton(
                        onClick = onEnterDashboardMode,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Monitor,
                            contentDescription = stringResource(R.string.cd_dashboard_mode),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ExpressiveStatusBadge(
                        label = when (state.serverState) {
                            is ServerState.Running -> stringResource(R.string.dashboard_badge_live, state.serverState.port)
                            is ServerState.Starting -> stringResource(R.string.dashboard_badge_starting)
                            is ServerState.Error -> stringResource(R.string.dashboard_badge_error)
                            is ServerState.Stopped -> stringResource(R.string.dashboard_badge_stopped)
                        },
                        isActive = isRunning,
                        activeColor = PocketColors.Emerald,
                    )
                }
            }
        }

        // 2. Hero Server Control Card (M3E expressive shape & motion)
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(32.dp),
                color = heroContainer,
                contentColor = heroContent,
                tonalElevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val badgeShape = if (isRunning) {
                            MaterialShapes.Sunny.toShape()
                        } else {
                            MaterialShapes.Cookie9Sided.toShape()
                        }
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(badgeShape)
                                .background(
                                    if (isRunning) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isStarting || state.isModelLoading) {
                                ContainedLoadingIndicator(modifier = Modifier.size(38.dp))
                            } else {
                                Icon(
                                    imageVector = if (isRunning) Icons.Rounded.Bolt else Icons.Rounded.RocketLaunch,
                                    contentDescription = null,
                                    tint = if (isRunning) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when (val s = state.serverState) {
                                    is ServerState.Running -> stringResource(R.string.dashboard_hero_running)
                                    is ServerState.Starting -> stringResource(R.string.dashboard_hero_starting)
                                    is ServerState.Error -> stringResource(R.string.dashboard_hero_error)
                                    is ServerState.Stopped -> stringResource(R.string.dashboard_hero_stopped)
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when (val s = state.serverState) {
                                    is ServerState.Error -> s.message
                                    else -> baseUrl
                                },
                                style = PocketMonoStyle,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (extraEndpoints.isNotEmpty() && state.serverState !is ServerState.Error) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    val isLocalhostOnly = !NetworkAddressResolver.isWildcardHost(state.settings.host)
                                    extraEndpoints.forEach { (entry, url) ->
                                        val isSelected = effectiveUrl == url
                                        val kindLabel = when (entry.kind) {
                                            NetworkAddressKind.TAILSCALE -> stringResource(R.string.dashboard_endpoint_tailscale)
                                            NetworkAddressKind.VPN_PRIVATE -> stringResource(
                                                R.string.dashboard_endpoint_vpn,
                                                entry.interfaceName,
                                            )
                                            NetworkAddressKind.LAN -> stringResource(R.string.dashboard_endpoint_lan)
                                        }
                                        Surface(
                                            onClick = {
                                                selectedEndpointOverride = if (isSelected) baseUrl else url
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.surface.copy(alpha = 0.52f)
                                            } else {
                                                MaterialTheme.colorScheme.surface.copy(alpha = 0.24f)
                                            },
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = PocketColors.Emerald.copy(alpha = 0.2f),
                                                ) {
                                                    Text(
                                                        text = kindLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = PocketColors.Emerald,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                    )
                                                }
                                                Text(
                                                    text = if (isLocalhostOnly) {
                                                        "$url (${stringResource(R.string.dashboard_endpoint_bind_all_hint)})"
                                                    } else {
                                                        url
                                                    },
                                                    style = PocketMonoStyle,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                IconButton(
                                                    onClick = { onCopyText(url) },
                                                    modifier = Modifier.size(28.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.ContentCopy,
                                                        contentDescription = stringResource(R.string.cd_copy_url),
                                                        modifier = Modifier.size(15.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Protocol & capability badges
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MiniPill("Ollama /api/*")
                        if (state.settings.allowOpenAiCompat) MiniPill("OpenAI /v1/*")
                        MiniPill("System One /v1/systemone")
                        if (state.settings.enableGpu) {
                            val gpuLayers = state.loadedModel?.config?.gpuLayers
                            MiniPill(
                                when {
                                    gpuLayers == null -> "GPU (Vulkan)"
                                    gpuLayers > 0 -> if (gpuLayers >= 999) "GPU ALL" else "GPU ${gpuLayers}L"
                                    else -> "CPU (GPU off)"
                                },
                            )
                        }
                        if (state.networkInfo.tailscaleIp != null) MiniPill("Tailscale")
                        if (state.mdnsActive) MiniPill("mDNS _ollama._tcp")
                        if (state.wakeLockStatus.cpuWakeLockHeld) MiniPill("CPU WakeLock")
                        if (state.wakeLockStatus.wifiLockHeld) MiniPill(stringResource(R.string.dashboard_pill_wifi_low_latency))
                        if (state.settings.requireAuth) MiniPill(stringResource(R.string.dashboard_pill_bearer_auth))
                    }

                    // Primary Start/Stop + Copy + QR controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onToggleServer,
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = CircleShape,
                            colors = if (isRunning) {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                )
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                        ) {
                            Icon(
                                imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (isRunning) R.string.dashboard_btn_stop_server else R.string.dashboard_btn_start_server,
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        FilledTonalIconButton(
                            onClick = { onCopyText(effectiveUrl) },
                            modifier = Modifier.size(54.dp),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.cd_copy_url))
                        }

                        FilledTonalIconButton(
                            onClick = { showQrDialog = true },
                            modifier = Modifier.size(54.dp),
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = stringResource(R.string.cd_qr_code))
                        }
                    }
                }
            }
        }

        // 3. Battery optimization exemption warning banner if not exempt
        if (!state.wakeLockStatus.batteryOptimizationIgnored) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.dashboard_doze_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.dashboard_doze_desc),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        FilledTonalButton(
                            onClick = onRequestBatteryExempt,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(stringResource(R.string.action_allow), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        // 4. Active Model & KV-Cache Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExpressiveSectionHeader(
                        title = stringResource(R.string.dashboard_active_model_title),
                        subtitle = loadedRealModel?.let {
                            stringResource(
                                R.string.dashboard_active_model_loaded,
                                it.config.kvCacheType.name,
                                if (it.config.flashAttention) "FA ON" else "FA OFF",
                                it.kvCacheTokens,
                            )
                        } ?: if (selectedRealModelId != null) {
                            stringResource(R.string.dashboard_active_model_autoload, selectedRealModelId)
                        } else {
                            stringResource(R.string.dashboard_active_model_none)
                        },
                        trailing = {
                            if (state.loadedModel != null) {
                                TextButton(onClick = onClearKv) {
                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.dashboard_btn_clear_kv), maxLines = 1, softWrap = false)
                                }
                            }
                        },
                    )

                    AnimatedVisibility(visible = state.isModelLoading) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.dashboard_model_loading),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    if (realModels.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.dashboard_no_models_guide),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                FilledTonalButton(
                                    onClick = onOpenModelsTab,
                                    shape = CircleShape,
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.dashboard_btn_go_models), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            realModels.forEach { model ->
                                val selected = model.id == selectedRealModelId
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectModel(model.id) },
                                    label = {
                                        Text(
                                            text = model.id,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Extreme Telemetry Bento 2x2 Grid
        item {
            ExpressiveSectionHeader(
                title = stringResource(R.string.dashboard_telemetry_title),
                subtitle = stringResource(
                    R.string.dashboard_telemetry_subtitle,
                    state.cpuTopology.socName,
                    state.nativeBackendInfo,
                ),
                trailing = {
                    FilledTonalButton(
                        onClick = onEnterDashboardMode,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Monitor,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.dashboard_mode_enter),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                },
            )
        }

        item {
            val health = state.deviceHealth
            val availGb = health.availableRamBytes / (1024.0 * 1024.0 * 1024.0)
            val totalGb = (health.totalRamBytes / (1024.0 * 1024.0 * 1024.0)).coerceAtLeast(0.1)

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExpressiveMetricTile(
                        title = stringResource(R.string.dashboard_metric_speed_title),
                        value = String.format(Locale.US, "%.1f tok/s", state.serverMetrics.lastTokensPerSecond),
                        subtitle = stringResource(
                            R.string.dashboard_metric_speed_subtitle,
                            state.serverMetrics.peakTokensPerSecond,
                            state.serverMetrics.totalRequests,
                        ),
                        icon = Icons.Rounded.Speed,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    ExpressiveMetricTile(
                        title = stringResource(R.string.dashboard_metric_ram_title),
                        value = String.format(Locale.US, "%.1f GB", availGb),
                        subtitle = stringResource(
                            R.string.dashboard_metric_ram_subtitle,
                            totalGb,
                            state.serverMetrics.totalKvReusedTokens,
                        ),
                        icon = Icons.Rounded.Memory,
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
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExpressiveMetricTile(
                        title = stringResource(R.string.dashboard_metric_thermal_title),
                        value = String.format(Locale.US, "%.1f°C", health.batteryTempC),
                        subtitle = stringResource(
                            R.string.dashboard_metric_thermal_subtitle,
                            health.batteryPercent,
                            health.thermalLabel,
                            health.recommendedDecodeThreads,
                            health.recommendedPrefillThreads,
                        ),
                        icon = if (health.isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.DeviceThermostat,
                        containerColor = if (health.guardAllowed) {
                            MaterialTheme.colorScheme.surfaceContainerHigh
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
                    ExpressiveMetricTile(
                        title = stringResource(R.string.dashboard_metric_wakelock_title),
                        value = stringResource(
                            if (state.wakeLockStatus.cpuWakeLockHeld) {
                                R.string.dashboard_metric_wakelock_locked
                            } else {
                                R.string.state_standby
                            },
                        ),
                        subtitle = when (state.shizukuState.availability) {
                            ShizukuAvailability.BOOST_ACTIVE -> stringResource(R.string.dashboard_metric_shizuku_active)
                            ShizukuAvailability.READY -> stringResource(R.string.dashboard_metric_shizuku_ready)
                            else -> state.wakeLockStatus.wifiLockModeLabel
                        },
                        icon = if (state.shizukuState.boostApplied) Icons.Rounded.Shield else Icons.Rounded.Lock,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        }

        // 6. Optional Shizuku quick RAM reclaim bar (shown when Shizuku is Ready or Boost Active)
        if (state.shizukuState.availability == ShizukuAvailability.READY ||
            state.shizukuState.availability == ShizukuAvailability.BOOST_ACTIVE
        ) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Rounded.CleaningServices, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.dashboard_shizuku_reclaim_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = if (state.shizukuState.lastReclaimedMb > 0) {
                                        stringResource(
                                            R.string.dashboard_shizuku_reclaim_recent,
                                            state.shizukuState.lastReclaimedMb,
                                        )
                                    } else {
                                        stringResource(R.string.dashboard_shizuku_reclaim_desc)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            FilledTonalButton(onClick = { showReclaimConfirm = true }) {
                                Text(stringResource(R.string.dashboard_btn_reclaim_ram))
                            }
                        }
                        AmKillAllWarningBanner()
                    }
                }
            }
        }

        // 7. Quick Client Snippets (Ollama CLI / cURL / Python Ollama / OpenAI SDK)
        item {
            ExpressiveSectionHeader(
                title = stringResource(R.string.dashboard_snippets_title),
                subtitle = stringResource(R.string.dashboard_snippets_subtitle),
            )
        }

        item {
            val snippetTabs = listOf(
                "Ollama CLI",
                "cURL (/api/chat)",
                "Python Ollama",
                "OpenAI SDK",
                "System One",
            )
            val decisionSnippetModel = realModels.firstOrNull { it.isDecisionModel }?.id ?: "d1:3b"
            val snippetCode = when (selectedSnippetIdx) {
                0 -> ClientSnippetGenerator.ollamaCli(effectiveUrl, snippetModelId)
                1 -> ClientSnippetGenerator.curlOllamaChat(effectiveUrl, snippetModelId, apiKeyForSnippet)
                2 -> ClientSnippetGenerator.pythonOllama(effectiveUrl, snippetModelId, apiKeyForSnippet)
                3 -> ClientSnippetGenerator.pythonOpenAi(effectiveUrl, snippetModelId, apiKeyForSnippet)
                else -> ClientSnippetGenerator.curlSystemOne(effectiveUrl, decisionSnippetModel, apiKeyForSnippet)
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    snippetTabs.forEachIndexed { idx, title ->
                        FilterChip(
                            selected = selectedSnippetIdx == idx,
                            onClick = { selectedSnippetIdx = idx },
                            label = { Text(title) },
                        )
                    }
                }
                CopyableSnippetCard(
                    title = snippetTabs[selectedSnippetIdx],
                    code = snippetCode,
                    onCopy = onCopyText,
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun MiniPill(label: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.28f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
