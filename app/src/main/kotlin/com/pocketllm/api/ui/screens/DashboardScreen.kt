package com.pocketllm.api.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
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
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import com.pocketllm.api.R
import com.pocketllm.api.data.UiStyle
import com.pocketllm.api.server.ServerState
import com.pocketllm.api.shizuku.ShizukuAvailability
import com.pocketllm.api.system.ClientSnippetGenerator
import com.pocketllm.api.system.NetworkAddressEntry
import com.pocketllm.api.system.NetworkAddressKind
import com.pocketllm.api.system.NetworkAddressResolver
import com.pocketllm.api.system.QrCodeGenerator
import com.pocketllm.api.system.QrMatrix
import com.pocketllm.api.ui.DashboardUiState
import com.pocketllm.api.ui.components.AmKillAllConfirmDialog
import com.pocketllm.api.ui.components.AmKillAllWarningBanner
import com.pocketllm.api.ui.components.CopyableSnippetCard
import com.pocketllm.api.ui.components.ExpressiveMetricTile
import com.pocketllm.api.ui.components.ExpressiveSectionHeader
import com.pocketllm.api.ui.components.ExpressiveStatusBadge
import com.pocketllm.api.ui.components.PocketPageHeader
import com.pocketllm.api.ui.components.PocketTabs
import com.pocketllm.api.ui.components.QrCodeCanvas
import com.pocketllm.api.ui.theme.LocalUiStyle
import com.pocketllm.api.ui.theme.PocketColors
import com.pocketllm.api.ui.theme.PocketMonoStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiuixLinearProgressIndicator
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DashboardScreen(
    state: DashboardUiState,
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
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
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
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    key(effectiveUrl) {
                        val matrix by produceState<QrMatrix?>(null) {
                            value = withContext(Dispatchers.Default) { QrCodeGenerator.generate(effectiveUrl) }
                        }
                        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                            matrix?.let { QrCodeCanvas(it, Modifier.fillMaxWidth()) } ?: ContainedLoadingIndicator()
                        }
                    }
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
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "title") {
            PocketPageHeader(
                title = stringResource(R.string.app_name),
                subtitle = stringResource(R.string.app_subtitle),
            ) {
                FilledTonalIconButton(
                    onClick = onEnterDashboardMode,
                    shape = if (miuix) MaterialTheme.shapes.small else CircleShape,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        contentColor = if (miuix) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(Icons.Rounded.Monitor, stringResource(R.string.cd_dashboard_mode), Modifier.size(20.dp))
                }
            }
        }

        item(key = "server") {
            val wifi = stringResource(R.string.dashboard_pill_wifi_low_latency)
            val auth = stringResource(R.string.dashboard_pill_bearer_auth)
            val layers = state.loadedModel?.config?.gpuLayers
            val capabilities = remember(
                state.settings, layers, state.networkInfo.tailscaleIp, state.mdnsActive,
                state.wakeLockStatus.cpuWakeLockHeld, state.wakeLockStatus.wifiLockHeld, wifi, auth,
            ) {
                buildList {
                    add("Ollama")
                    if (state.settings.allowOpenAiCompat) add("OpenAI")
                    add("System One")
                    if (state.settings.enableGpu) {
                        add(when {
                            layers == null -> "Vulkan"
                            layers >= 999 -> "GPU ALL"
                            layers > 0 -> "GPU ${layers}L"
                            else -> "CPU (GPU off)"
                        })
                    }
                    if (state.networkInfo.tailscaleIp != null) add("Tailscale")
                    if (state.mdnsActive) add("mDNS _ollama._tcp")
                    if (state.wakeLockStatus.cpuWakeLockHeld) add("CPU WakeLock")
                    if (state.wakeLockStatus.wifiLockHeld) add(wifi)
                    if (state.settings.requireAuth) add(auth)
                }
            }
            ServerPanel(
                server = state.serverState,
                baseUrl = baseUrl,
                effectiveUrl = effectiveUrl,
                endpoints = extraEndpoints,
                host = state.settings.host,
                capabilities = capabilities,
                onEndpoint = { selectedEndpointOverride = it },
                onToggle = onToggleServer,
                onCopy = onCopyText,
                onQr = { showQrDialog = true },
            )
        }

        item(key = "models") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small)
                                .padding(10.dp).size(22.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.dashboard_active_model_title), style = MaterialTheme.typography.titleMedium)
                            val subtitle = when {
                                loadedRealModel != null -> stringResource(
                                    R.string.dashboard_active_model_loaded,
                                    loadedRealModel.config.kvCacheType.name,
                                    if (loadedRealModel.config.flashAttention) "FA ON" else "FA OFF",
                                    loadedRealModel.kvCacheTokens,
                                )
                                selectedRealModelId != null -> stringResource(
                                    R.string.dashboard_active_model_autoload, selectedRealModelId,
                                )
                                realModels.isEmpty() -> stringResource(R.string.dashboard_active_model_none)
                                else -> stringResource(R.string.notification_model_none)
                            }
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (state.loadedModel != null) {
                            IconButton(onClick = onClearKv) {
                                Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.dashboard_btn_clear_kv))
                            }
                        }
                    }
                    AnimatedVisibility(visible = state.isModelLoading) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                stringResource(R.string.dashboard_model_loading),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (miuix) {
                                MiuixLinearProgressIndicator(modifier = Modifier.fillMaxWidth(), progress = null)
                            } else {
                                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                    if (realModels.isEmpty()) {
                        FilledTonalButton(
                            onClick = onOpenModelsTab,
                            shapes = if (miuix) {
                                ButtonDefaults.shapes(shape = MaterialTheme.shapes.small)
                            } else ButtonDefaults.shapes(),
                            colors = if (miuix) {
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    contentColor = MaterialTheme.colorScheme.primary,
                                )
                            } else ButtonDefaults.filledTonalButtonColors(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.dashboard_btn_go_models))
                        }
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(realModels, key = { it.id }) { model ->
                                val selected = model.id == selectedRealModelId
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectModel(model.id) },
                                    label = { Text(model.id) },
                                    shape = if (miuix) MaterialTheme.shapes.small else FilterChipDefaults.shape,
                                    border = if (miuix) null else FilterChipDefaults.filterChipBorder(true, selected),
                                    colors = if (miuix) {
                                        FilterChipDefaults.filterChipColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    } else FilterChipDefaults.filterChipColors(),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!state.wakeLockStatus.batteryOptimizationIgnored) {
            item(key = "battery") {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    onClick = onRequestBatteryExempt,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Rounded.BatteryChargingFull, null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.dashboard_doze_title), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.dashboard_doze_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            stringResource(R.string.action_allow),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        item(key = "telemetryTitle") {
            ExpressiveSectionHeader(
                title = stringResource(R.string.dashboard_telemetry_title),
                subtitle = stringResource(R.string.dashboard_telemetry_subtitle, state.cpuTopology.socName, state.nativeBackendInfo),
            )
        }

        item(key = "telemetry") {
            val health = state.deviceHealth
            val availGb = health.availableRamBytes / (1024.0 * 1024.0 * 1024.0)
            val totalGb = (health.totalRamBytes / (1024.0 * 1024.0 * 1024.0)).coerceAtLeast(0.1)

            Column(Modifier.clip(MaterialTheme.shapes.large), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                            MaterialTheme.colorScheme.surfaceContainerLowest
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
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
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
            val snippetTabs = remember { listOf(
                "Ollama CLI",
                "cURL (/api/chat)",
                "Python Ollama",
                "OpenAI SDK",
                "System One",
            ) }
            val decisionSnippetModel = realModels.firstOrNull { it.isDecisionModel }?.id ?: "d1:3b"
            val snippetCode = remember(selectedSnippetIdx, effectiveUrl, snippetModelId, apiKeyForSnippet, decisionSnippetModel) {
                when (selectedSnippetIdx) {
                    0 -> ClientSnippetGenerator.ollamaCli(effectiveUrl, snippetModelId)
                    1 -> ClientSnippetGenerator.curlOllamaChat(effectiveUrl, snippetModelId, apiKeyForSnippet)
                    2 -> ClientSnippetGenerator.pythonOllama(effectiveUrl, snippetModelId, apiKeyForSnippet)
                    3 -> ClientSnippetGenerator.pythonOpenAi(effectiveUrl, snippetModelId, apiKeyForSnippet)
                    else -> ClientSnippetGenerator.curlSystemOne(effectiveUrl, decisionSnippetModel, apiKeyForSnippet)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PocketTabs(snippetTabs, selectedSnippetIdx, { selectedSnippetIdx = it }, minTabWidth = 132.dp)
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

private const val ServerTransitionMillis = 260

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ServerPanel(
    server: ServerState,
    baseUrl: String,
    effectiveUrl: String,
    endpoints: List<Pair<NetworkAddressEntry, String>>,
    host: String,
    capabilities: List<String>,
    onEndpoint: (String?) -> Unit,
    onToggle: () -> Unit,
    onCopy: (String) -> Unit,
    onQr: () -> Unit,
) {
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    val colors = MaterialTheme.colorScheme
    // Starting is cancellable and toggleServer() stops an in-flight bind.
    val canStop = server is ServerState.Running || server is ServerState.Starting
    val liveLabel = (server as? ServerState.Running)?.let { stringResource(R.string.dashboard_badge_live, it.port) }
    // Skip the intermediate heading and spinner for fast binds. Leaving Starting cancels
    // the delay, so a late progress indicator cannot replace Live, Idle or an error.
    val heading = if (server is ServerState.Starting) {
        val showProgress by produceState(false) {
            delay(140)
            value = true
        }
        if (showProgress) server else ServerState.Stopped
    } else server
    val title = stringResource(
        when (heading) {
            is ServerState.Running -> R.string.dashboard_hero_running
            is ServerState.Starting -> R.string.dashboard_hero_starting
            is ServerState.Error -> R.string.dashboard_hero_error
            is ServerState.Stopped -> R.string.dashboard_hero_stopped
        },
    )
    val (background, contentColor) = when {
        miuix -> colors.surfaceContainerLowest to colors.onSurface
        heading is ServerState.Error -> colors.error to colors.onError
        heading is ServerState.Running -> colors.tertiary to colors.onTertiary
        heading is ServerState.Starting -> colors.secondary to colors.onSecondary
        else -> colors.primary to colors.onPrimary
    }
    val colorSpec = tween<Color>(ServerTransitionMillis)
    val panelColor by animateColorAsState(background, colorSpec, label = "server panel")
    val foreground by animateColorAsState(contentColor, colorSpec, label = "server foreground")
    val decoration = if (miuix) Modifier else Modifier.drawBehind {
        // Static signal rings around the status glyph. No idle animation or bitmap.
        val center = Offset(size.width - 51.dp.toPx(), 51.dp.toPx())
        for (i in 0..5) {
            drawCircle(
                color = foreground.copy(alpha = 0.17f - 0.026f * i),
                radius = (39 + i * 12).dp.toPx(),
                center = center,
                style = Stroke(1.2.dp.toPx()),
            )
        }
    }
    Surface(
        color = panelColor,
        contentColor = foreground,
        shape = if (miuix) MaterialTheme.shapes.large else MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = decoration.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (miuix) {
                MiuixServerHeading(heading, title, liveLabel, capabilities)
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f).padding(start = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ServerTitle(title)
                        Text(effectiveUrl, style = PocketMonoStyle)
                    }
                    ServerIcon(heading, foreground, panelColor)
                }
            }
            if (server is ServerState.Error) {
                Text(
                    server.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (miuix) colors.error else foreground,
                )
            }
            if (endpoints.isNotEmpty()) {
                EndpointSelector(baseUrl, effectiveUrl, host, endpoints, onEndpoint, onCopy)
            }

            if (miuix) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .background(colors.surfaceContainer, MaterialTheme.shapes.small)
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(effectiveUrl, style = PocketMonoStyle, modifier = Modifier.weight(1f))
                    ServerAddressActions(onCopy = { onCopy(effectiveUrl) }, onQr = onQr)
                }
                val buttonColor by animateColorAsState(
                    if (canStop) colors.error else colors.primary, colorSpec, label = "server button",
                )
                val textColor by animateColorAsState(
                    if (canStop) colors.onError else colors.onPrimary, colorSpec, label = "server button text",
                )
                MiuixButton(
                    onClick = onToggle,
                    modifier = Modifier.fillMaxWidth(),
                    minHeight = 52.dp,
                    cornerRadius = 16.dp,
                    colors = MiuixButtonDefaults.buttonColors(color = buttonColor, contentColor = textColor),
                ) {
                    ServerToggleLabel(canStop, textColor)
                }
            } else {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()).height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServerTransition(liveLabel, Modifier.fillMaxHeight(), Alignment.CenterStart) { label ->
                        if (label != null) {
                            ExpressiveStatusBadge(
                                label = label,
                                isActive = true,
                                activeColor = PocketColors.Emerald,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        capabilities.forEach { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier
                                    .background(foreground.copy(alpha = 0.14f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onToggle,
                        modifier = Modifier.weight(1f).heightIn(min = 54.dp),
                        shapes = ButtonDefaults.shapes(
                            shape = RoundedCornerShape(28.dp, 9.dp, 9.dp, 28.dp),
                            pressedShape = RoundedCornerShape(16.dp),
                        ),
                        colors = ButtonDefaults.buttonColors(containerColor = foreground, contentColor = panelColor),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        ServerToggleLabel(canStop, panelColor)
                    }
                    ServerAddressActions(onCopy = { onCopy(effectiveUrl) }, onQr = onQr)
                }
            }
        }
    }
}

// Animate just the changing content. The button, address actions and scroll state stay in place.
@Composable
private fun <T> ServerTransition(
    target: T,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        contentAlignment = alignment,
        transitionSpec = {
            val enter = fadeIn(tween(200, delayMillis = 60)) +
                slideInVertically(tween(ServerTransitionMillis)) { it / 6 }
            val exit = fadeOut(tween(150, easing = FastOutLinearInEasing))
            (enter togetherWith exit).using(SizeTransform { _, _ -> tween(ServerTransitionMillis) })
        },
        label = "server status",
    ) { value ->
        // Only the current status/action should be announced while the old one fades out.
        Box(if (value == target) Modifier else Modifier.clearAndSetSemantics {}) {
            content(value)
        }
    }
}

@Composable
private fun ServerTitle(title: String) {
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    ServerTransition(
        title,
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        alignment = Alignment.CenterStart,
    ) {
        Text(it, style = if (miuix) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ServerIcon(server: ServerState, background: Color, tint: Color) {
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    val container = if (miuix) {
        Modifier.size(52.dp).background(background, RoundedCornerShape(16.dp))
    } else {
        val morph = remember { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.Sunny) }
        val path = remember { Path() }
        val progress by animateFloatAsState(
            if (server is ServerState.Running) 1f else 0f, tween(ServerTransitionMillis), label = "server icon",
        )
        Modifier.size(66.dp).drawBehind {
            // Material shapes are normalized to a unit square.
            morph.toPath(progress, path)
            scale(size.width, size.height, pivot = Offset.Zero) { drawPath(path, background) }
        }
    }
    Box(container, contentAlignment = Alignment.Center) {
        ServerTransition(server) { state ->
            if (state is ServerState.Starting) {
                if (miuix) {
                    InfiniteProgressIndicator(color = tint, size = 26.dp)
                } else {
                    ContainedLoadingIndicator(Modifier.size(46.dp), containerColor = background, indicatorColor = tint)
                }
            } else {
                val glyph = when (state) {
                    is ServerState.Error -> Icons.Rounded.Warning
                    is ServerState.Running -> Icons.Rounded.GraphicEq
                    else -> Icons.Rounded.Bolt
                }
                Icon(glyph, contentDescription = null, modifier = Modifier.size(if (miuix) 28.dp else 32.dp), tint = tint)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ServerToggleLabel(canStop: Boolean, color: Color) {
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    ServerTransition(canStop) { stop ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!miuix) {
                Icon(if (stop) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null)
                Spacer(Modifier.width(4.dp))
            }
            Text(
                stringResource(if (stop) R.string.dashboard_btn_stop_server else R.string.dashboard_btn_start_server),
                style = if (miuix) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLargeEmphasized,
                color = color,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MiuixServerHeading(server: ServerState, title: String, liveLabel: String?, capabilities: List<String>) {
    val colors = MaterialTheme.colorScheme
    val iconBackground = if (server is ServerState.Error) colors.errorContainer else colors.primaryContainer
    val iconColor = if (server is ServerState.Error) colors.onErrorContainer else colors.onPrimaryContainer
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ServerIcon(server, iconBackground, iconColor)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ServerTitle(title)
            val summary = remember(capabilities, liveLabel) {
                capabilities.joinToString(" · ", prefix = if (liveLabel != null) "$liveLabel · " else "")
            }
            ServerTransition(summary, Modifier.fillMaxWidth(), Alignment.CenterStart) {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ServerAddressActions(onCopy: () -> Unit, onQr: () -> Unit) {
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    val foreground = LocalContentColor.current
    val size = if (miuix) 48.dp else 54.dp
    val buttonColors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = if (miuix) Color.Transparent else foreground.copy(alpha = 0.18f),
        contentColor = if (miuix) MaterialTheme.colorScheme.primary else foreground,
    )
    FilledTonalIconButton(
        onClick = onCopy,
        modifier = Modifier.size(size),
        shape = if (miuix) MaterialTheme.shapes.small else RoundedCornerShape(9.dp),
        colors = buttonColors,
    ) {
        Icon(Icons.Rounded.ContentCopy, stringResource(R.string.cd_copy_url), Modifier.size(21.dp))
    }
    FilledTonalIconButton(
        onClick = onQr,
        modifier = Modifier.size(size),
        shape = if (miuix) MaterialTheme.shapes.small else RoundedCornerShape(9.dp, 28.dp, 28.dp, 9.dp),
        colors = buttonColors,
    ) {
        Icon(Icons.Rounded.QrCode2, stringResource(R.string.cd_qr_code))
    }
}

@Composable
private fun EndpointSelector(
    baseUrl: String,
    effectiveUrl: String,
    host: String,
    endpoints: List<Pair<NetworkAddressEntry, String>>,
    onEndpoint: (String?) -> Unit,
    onCopy: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // A visible base address lets users return to LAN after selecting a VPN.
        EndpointRow(stringResource(R.string.dashboard_endpoint_lan), baseUrl, effectiveUrl == baseUrl, { onEndpoint(null) }, onCopy)
        endpoints.forEach { (entry, url) ->
            val label = when (entry.kind) {
                NetworkAddressKind.TAILSCALE -> stringResource(R.string.dashboard_endpoint_tailscale)
                NetworkAddressKind.VPN_PRIVATE -> stringResource(R.string.dashboard_endpoint_vpn, entry.interfaceName)
                NetworkAddressKind.LAN -> stringResource(R.string.dashboard_endpoint_lan)
            }
            EndpointRow(label, url, effectiveUrl == url, { onEndpoint(url) }, onCopy)
        }
        if (!NetworkAddressResolver.isWildcardHost(host)) {
            Text(stringResource(R.string.dashboard_endpoint_bind_all_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EndpointRow(label: String, url: String, selected: Boolean, onSelect: () -> Unit, onCopy: (String) -> Unit) {
    val foreground = LocalContentColor.current
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    val colors = MaterialTheme.colorScheme
    val background = when {
        !miuix -> foreground.copy(alpha = if (selected) 0.21f else 0.08f)
        selected -> colors.primaryContainer
        else -> colors.surfaceContainer
    }
    val content = if (miuix && selected) colors.onPrimaryContainer else foreground
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).selectable(selected, onClick = onSelect)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = content)
            Text(url, style = PocketMonoStyle, color = content)
        }
        if (selected) Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp), tint = content)
        IconButton(onClick = { onCopy(url) }) {
            Icon(Icons.Rounded.ContentCopy, stringResource(R.string.cd_copy_url), Modifier.size(18.dp), tint = content)
        }
    }
}
