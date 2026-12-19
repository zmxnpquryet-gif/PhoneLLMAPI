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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.server.ServerState
import com.pocketllm.api.shizuku.ShizukuAvailability
import com.pocketllm.api.system.ClientSnippetGenerator
import com.pocketllm.api.system.QrCodeGenerator
import com.pocketllm.api.ui.PocketLlmUiState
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
    onToggleServer: () -> Unit,
    onCopyText: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onOpenModelsTab: () -> Unit,
    onRequestBatteryExempt: () -> Unit,
    onReclaimRam: () -> Unit,
    onClearKv: () -> Unit,
) {
    val isRunning = state.serverState is ServerState.Running
    val isStarting = state.serverState is ServerState.Starting
    var showQrDialog by remember { mutableStateOf(false) }
    var selectedSnippetIdx by rememberSaveable { mutableIntStateOf(0) }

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
            ?: realModels.firstOrNull()?.id
    }
    val snippetModelId = selectedRealModelId ?: "qwen3.5:4b"
    val apiKeyForSnippet = if (state.settings.requireAuth) state.settings.apiKey else null

    if (showQrDialog) {
        val qrMatrix = remember(baseUrl) { QrCodeGenerator.generate(baseUrl) }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            shape = MaterialTheme.shapes.large,
            title = {
                Text(
                    text = "LAN 빠른 연결 QR",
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
                        text = baseUrl,
                        style = PocketMonoStyle,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "같은 Wi-Fi의 PC/클라이언트에서 Ollama 호스트 또는 OpenAI Base URL(${baseUrl}/v1)로 연결하세요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                FilledTonalButton(onClick = { onCopyText(baseUrl) }) {
                    Text("URL 복사")
                }
            },
            dismissButton = {
                TextButton(onClick = { showQrDialog = false }) {
                    Text("닫기")
                }
            },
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
                        text = "PocketLLMAPI",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "llama.cpp · Ollama API 스마트폰 서버",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                ExpressiveStatusBadge(
                    label = when (state.serverState) {
                        is ServerState.Running -> "LIVE · :${state.serverState.port}"
                        is ServerState.Starting -> "시작 중"
                        is ServerState.Error -> "오류"
                        is ServerState.Stopped -> "대기 중"
                    },
                    isActive = isRunning,
                    activeColor = PocketColors.Emerald,
                )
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
                                    is ServerState.Running -> "로컬 LLM API 가동 중"
                                    is ServerState.Starting -> "서버 바인딩 중..."
                                    is ServerState.Error -> "서버 시작 오류"
                                    is ServerState.Stopped -> "스마트폰 API 서버 대기"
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
                        if (state.mdnsActive) MiniPill("mDNS _ollama._tcp")
                        if (state.wakeLockStatus.cpuWakeLockHeld) MiniPill("CPU WakeLock")
                        if (state.wakeLockStatus.wifiLockHeld) MiniPill("Wi-Fi 저지연")
                        if (state.settings.requireAuth) MiniPill("Bearer 인증")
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
                                text = if (isRunning) "서버 중지" else "API 서버 시작",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        FilledTonalIconButton(
                            onClick = { onCopyText(baseUrl) },
                            modifier = Modifier.size(54.dp),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "URL 복사")
                        }

                        FilledTonalIconButton(
                            onClick = { showQrDialog = true },
                            modifier = Modifier.size(54.dp),
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = "QR 코드")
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
                                text = "Doze 배터리 최적화 예외 권장",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "화면이 꺼진 상태에서도 강력한 WakeLock과 API 응답을 유지하려면 배터리 최적화에서 제외하세요.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        FilledTonalButton(
                            onClick = onRequestBatteryExempt,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text("허용", maxLines = 1, softWrap = false)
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
                        title = "활성 추론 모델",
                        subtitle = loadedRealModel?.let {
                            "로드됨 · KV ${it.config.kvCacheType.name} · ${if (it.config.flashAttention) "FA ON" else "FA OFF"} · 캐시 ${it.kvCacheTokens} tok"
                        } ?: if (selectedRealModelId != null) {
                            "요청 시 자동 로드 (선택: $selectedRealModelId)"
                        } else {
                            "설치된 GGUF 모델 없음 · [모델] 탭에서 다운로드하세요"
                        },
                        trailing = {
                            if (state.loadedModel != null) {
                                TextButton(onClick = onClearKv) {
                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("KV 비우기", maxLines = 1, softWrap = false)
                                }
                            }
                        },
                    )

                    AnimatedVisibility(visible = state.isModelLoading) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "모델 가중치 mmap 및 KV 캐시 초기화 중...",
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
                                    text = "아직 다운로드된 GGUF LLM 모델이 없습니다. [모델] 탭에서 Qwen3.5·Gemma 4 등을 내려받거나 기기 내 .gguf 파일을 가져오세요.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                FilledTonalButton(
                                    onClick = onOpenModelsTab,
                                    shape = CircleShape,
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("모델 다운로드하러 가기", fontWeight = FontWeight.Bold)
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
                title = "실시간 극한 최적화 지표",
                subtitle = "SoC: ${state.cpuTopology.socName} · ${state.nativeBackendInfo}",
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
                        title = "생성 속도",
                        value = String.format(Locale.US, "%.1f tok/s", state.serverMetrics.lastTokensPerSecond),
                        subtitle = String.format(
                            Locale.US,
                            "최고 %.1f · 요청 %d건",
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
                        title = "가용 RAM · KV 재사용",
                        value = String.format(Locale.US, "%.1f / %.1f GB", availGb, totalGb),
                        subtitle = "KV 절감 ${state.serverMetrics.totalKvReusedTokens} tok",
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
                        title = "발열 · 적응형 스레드",
                        value = String.format(Locale.US, "%.1f°C · %d%%", health.batteryTempC, health.batteryPercent),
                        subtitle = "${health.thermalLabel} · D:${health.recommendedDecodeThreads} / P:${health.recommendedPrefillThreads}",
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
                        title = "WakeLock · Shizuku",
                        value = if (state.wakeLockStatus.cpuWakeLockHeld) "강력 잠금" else "대기",
                        subtitle = when (state.shizukuState.availability) {
                            ShizukuAvailability.BOOST_ACTIVE -> "Shizuku 터보 활성"
                            ShizukuAvailability.READY -> "Shizuku 준비됨"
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
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Shizuku 백그라운드 RAM 정리",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (state.shizukuState.lastReclaimedMb > 0) {
                                    "최근 ${state.shizukuState.lastReclaimedMb} MB 확보됨 · 대형 GGUF 로드 전 권장"
                                } else {
                                    "대형 모델 로드 전 캐시된 백그라운드 프로세스 정리 (am kill-all)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = onReclaimRam) {
                            Text("RAM 확보")
                        }
                    }
                }
            }
        }

        // 7. Quick Client Snippets (Ollama CLI / cURL / Python Ollama / OpenAI SDK)
        item {
            ExpressiveSectionHeader(
                title = "클라이언트 빠른 연결 스니펫",
                subtitle = "PC·노트북·에이전트에서 이 스마트폰을 Ollama/OpenAI API로 바로 호출하세요",
            )
        }

        item {
            val snippetTabs = listOf("Ollama CLI", "cURL (/api/chat)", "Python Ollama", "OpenAI SDK")
            val snippetCode = when (selectedSnippetIdx) {
                0 -> ClientSnippetGenerator.ollamaCli(baseUrl, snippetModelId)
                1 -> ClientSnippetGenerator.curlOllamaChat(baseUrl, snippetModelId, apiKeyForSnippet)
                2 -> ClientSnippetGenerator.pythonOllama(baseUrl, snippetModelId, apiKeyForSnippet)
                else -> ClientSnippetGenerator.pythonOpenAi(baseUrl, snippetModelId, apiKeyForSnippet)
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
