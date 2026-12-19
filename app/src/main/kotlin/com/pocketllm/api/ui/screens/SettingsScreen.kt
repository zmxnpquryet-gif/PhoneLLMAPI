package com.pocketllm.api.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.data.AppSettings
import com.pocketllm.api.engine.KvCacheType
import com.pocketllm.api.engine.OptimizationProfile
import com.pocketllm.api.shizuku.ShizukuAvailability
import com.pocketllm.api.ui.PocketLlmUiState
import com.pocketllm.api.ui.components.ExpressiveSectionHeader
import com.pocketllm.api.ui.components.ExpressiveStatusBadge
import com.pocketllm.api.ui.theme.PocketColors
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.util.Locale

@Composable
fun SettingsScreen(
    state: PocketLlmUiState,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onApplyPreset: (OptimizationProfile) -> Unit,
    onRegenerateKey: () -> Unit,
    onRequestBatteryExempt: () -> Unit,
    onRequestShizukuPerm: () -> Unit,
    onToggleShizukuBoost: (Boolean) -> Unit,
    onReclaimRam: () -> Unit,
    onCopyText: (String) -> Unit,
) {
    val s = state.settings
    var showApiKey by rememberSaveable { mutableStateOf(false) }
    var portDraft by remember(s.port) { mutableStateOf(s.port.toString()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. Extreme Optimization Presets & Hardware Info
        item {
            SettingsCard(
                title = "극한 사양 최적화 프리셋",
                subtitle = "${state.cpuTopology.socName} · Prime ${state.cpuTopology.primeCores.size} / Perf ${state.cpuTopology.performanceCores.size} / Eff ${state.cpuTopology.efficiencyCores.size}코어",
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OptimizationProfile.entries.forEach { profile ->
                        FilterChip(
                            selected = s.optimizationProfile == profile,
                            onClick = { onApplyPreset(profile) },
                            label = { Text(profile.displayName) },
                        )
                    }
                }
                Text(
                    text = "네이티브 백엔드: ${state.nativeBackendInfo}",
                    style = PocketMonoStyle,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        // 2. llama.cpp Engine & KV Cache Extreme Tuning
        item {
            SettingsCard(
                title = "llama.cpp 엔진 · KV 캐시 극한 튜닝",
                subtitle = "메인브랜치 GGML 런타임 SIMD 자동 디스패치 + KV Prefix 캐싱 적용",
            ) {
                Text("KV 캐시 양자화 (메모리·대역폭 최적화)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KvCacheType.entries.forEach { kv ->
                        FilterChip(
                            selected = s.kvCacheType == kv,
                            onClick = { onUpdateSettings { it.copy(kvCacheType = kv) } },
                            label = { Text(kv.displayLabel) },
                        )
                    }
                }

                ToggleRow(
                    title = "Flash Attention 활성화",
                    subtitle = "양자화 KV 캐시 및 긴 컨텍스트 처리 가속 (권장)",
                    checked = s.flashAttention,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(flashAttention = v) } },
                )
                ToggleRow(
                    title = "mmap 제로카피 로딩",
                    subtitle = "모델 파일을 가상 메모리에 직접 매핑해 로드 시간 및 초기 RAM 최소화",
                    checked = s.useMmap,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(useMmap = v) } },
                )
                ToggleRow(
                    title = "빅코어(Prime/Perf) 스레드 고정",
                    subtitle = "디코드 시 리틀코어 병목 방지를 위해 고성능 코어에만 스케줄링",
                    checked = s.pinBigCores,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(pinBigCores = v) } },
                )

                HorizontalDivider()

                ChipSelectionRow(
                    title = "컨텍스트 길이 (n_ctx)",
                    options = listOf(2048 to "2K", 4096 to "4K", 8192 to "8K", 16384 to "16K"),
                    selected = s.contextLength,
                    onSelect = { v -> onUpdateSettings { it.copy(contextLength = v) } },
                )
                ChipSelectionRow(
                    title = "프리필 배치 크기 (n_batch)",
                    options = listOf(256 to "256", 512 to "512", 1024 to "1024"),
                    selected = s.batchSize,
                    onSelect = { v -> onUpdateSettings { it.copy(batchSize = v, ubatchSize = (v / 2).coerceAtLeast(128)) } },
                )
                ChipSelectionRow(
                    title = "디코드 스레드 수 (0=SoC 자동 ${state.cpuTopology.recommendedDecodeThreads})",
                    options = listOf(0 to "자동", 2 to "2", 3 to "3", 4 to "4", 6 to "6"),
                    selected = s.customDecodeThreads,
                    onSelect = { v -> onUpdateSettings { it.copy(customDecodeThreads = v) } },
                )
                ChipSelectionRow(
                    title = "Ollama Keep-Alive 자동 언로드",
                    options = listOf(0 to "즉시(0)", 5 to "5분", 15 to "15분", -1 to "영구(-1)"),
                    selected = s.defaultKeepAliveMinutes,
                    onSelect = { v -> onUpdateSettings { it.copy(defaultKeepAliveMinutes = v) } },
                )
            }
        }

        // 3. Extreme WakeLock & Thermal/Battery Guard
        item {
            SettingsCard(
                title = "강력한 WakeLock · 발열/배터리 보호",
                subtitle = "화면 꺼짐·Doze 진입 시에도 연결이 끊기지 않도록 CPU/Wi-Fi 잠금 유지",
            ) {
                ToggleRow(
                    title = "강력한 CPU WakeLock (PARTIAL_WAKE_LOCK)",
                    subtitle = "15분 주기 자동 갱신 워치독으로 절전 모드 CPU 중단 방지",
                    checked = s.enableStrongWakeLock,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableStrongWakeLock = v) } },
                )
                ToggleRow(
                    title = "저지연 Wi-Fi 락 (WIFI_MODE_FULL_LOW_LATENCY)",
                    subtitle = "스트리밍 응답 지연을 줄이고 LAN 소켓 끊김 방지",
                    checked = s.enableWifiLowLatencyLock,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableWifiLowLatencyLock = v) } },
                )
                ToggleRow(
                    title = "앱 실행 중 화면 켜짐 유지",
                    subtitle = "장시간 모니터링 시 디스플레이 자동 꺼짐 방지",
                    checked = s.keepScreenAwakeInApp,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(keepScreenAwakeInApp = v) } },
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "배터리 최적화 예외 (Doze 해제)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (state.wakeLockStatus.batteryOptimizationIgnored) {
                                    "적용 완료 · 백그라운드 상시 실행 가능"
                                } else {
                                    "미적용 · 장시간 서버 가동을 위해 허용 권장"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!state.wakeLockStatus.batteryOptimizationIgnored) {
                            FilledTonalButton(onClick = onRequestBatteryExempt, shape = CircleShape) {
                                Text("설정")
                            }
                        } else {
                            ExpressiveStatusBadge(label = "허용됨", isActive = true, activeColor = PocketColors.Emerald)
                        }
                    }
                }

                HorizontalDivider()

                ToggleRow(
                    title = "발열 연동 동적 스레드 스케일링",
                    subtitle = "Android Thermal Headroom을 모니터링해 커널 쓰로틀링 전에 스레드를 선제 조절",
                    checked = s.enableAdaptiveThreads,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableAdaptiveThreads = v) } },
                )
                ToggleRow(
                    title = "과열 보호 차단 (HTTP 503)",
                    subtitle = "배터리 온도 상한 초과 시 신규 추론 요청을 일시 거절해 기기 보호",
                    checked = s.enableThermalGuard,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableThermalGuard = v) } },
                )
                StepperRow(
                    title = "과열 차단 임계 온도",
                    valueText = String.format(Locale.US, "%.0f°C", s.maxBatteryTempC),
                    onDecrement = {
                        onUpdateSettings { it.copy(maxBatteryTempC = (it.maxBatteryTempC - 1f).coerceAtLeast(38f)) }
                    },
                    onIncrement = {
                        onUpdateSettings { it.copy(maxBatteryTempC = (it.maxBatteryTempC + 1f).coerceAtMost(52f)) }
                    },
                )
                ToggleRow(
                    title = "저배터리 보호 차단 (HTTP 503)",
                    subtitle = "충전 중이 아닐 때 지정 잔량 이하에서 신규 요청 차단",
                    checked = s.enableBatteryGuard,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableBatteryGuard = v) } },
                )
                StepperRow(
                    title = "최소 배터리 잔량",
                    valueText = "${s.minBatteryPercent}%",
                    onDecrement = {
                        onUpdateSettings { it.copy(minBatteryPercent = (it.minBatteryPercent - 5).coerceAtLeast(5)) }
                    },
                    onIncrement = {
                        onUpdateSettings { it.copy(minBatteryPercent = (it.minBatteryPercent + 5).coerceAtMost(40)) }
                    },
                )
            }
        }

        // 4. Conditional Optional Shizuku Turbo Optimizer
        item {
            val shizuku = state.shizukuState
            val shizukuReady = shizuku.availability == ShizukuAvailability.READY ||
                shizuku.availability == ShizukuAvailability.BOOST_ACTIVE
            SettingsCard(
                title = "Shizuku 터보 최적화 (조건부 선택 기능)",
                subtitle = "Shizuku 미설치 시에도 앱은 100% 정상 작동하며, 사용 가능할 때만 Doze 화이트리스트·Active Standby·모델 로드 전 RAM 확보를 제공합니다.",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(
                                text = when (shizuku.availability) {
                                    ShizukuAvailability.BOOST_ACTIVE -> "Shizuku 터보 활성 중"
                                    ShizukuAvailability.READY -> "Shizuku 연결 준비됨"
                                    ShizukuAvailability.PERMISSION_REQUIRED -> "Shizuku 권한 승인 필요"
                                    ShizukuAvailability.SERVICE_NOT_RUNNING -> "Shizuku 서비스 중지됨"
                                    ShizukuAvailability.NOT_INSTALLED -> "Shizuku 미설치 (선택 사항)"
                                    ShizukuAvailability.ERROR -> "Shizuku 연결 오류"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = shizuku.lastActionSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (shizuku.availability == ShizukuAvailability.PERMISSION_REQUIRED) {
                        Button(onClick = onRequestShizukuPerm, shape = CircleShape) {
                            Text("권한 요청")
                        }
                    } else {
                        ExpressiveStatusBadge(
                            label = if (shizuku.boostApplied) "BOOST" else if (shizukuReady) "READY" else "OFF",
                            isActive = shizuku.boostApplied || shizukuReady,
                            activeColor = PocketColors.Emerald,
                        )
                    }
                }

                ToggleRow(
                    title = "Shizuku 터보 부스트 활성화",
                    subtitle = "deviceidle 화이트리스트 + Active Standby + AppOps 백그라운드 허용",
                    checked = s.enableShizukuTurbo,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(enableShizukuTurbo = enabled) }
                        if (shizukuReady) onToggleShizukuBoost(enabled)
                    },
                )
                ToggleRow(
                    title = "대형 모델 로드 전 자동 RAM 정리 (am kill-all)",
                    subtitle = "3B~4B GGUF 로드 직전 캐시된 백그라운드 앱을 정리해 페이지폴트 최소화",
                    checked = s.shizukuPreLoadRamReclaim,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(shizukuPreLoadRamReclaim = v) } },
                )
                ToggleRow(
                    title = "Fixed Performance Mode (실험적 · 발열 주의)",
                    subtitle = "Power HAL 고정 고성능 클럭 요청 (서버 중지 시 자동 복원)",
                    checked = s.shizukuFixedPerfMode,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(shizukuFixedPerfMode = v) } },
                )

                if (shizukuReady) {
                    FilledTonalButton(
                        onClick = onReclaimRam,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (shizuku.lastReclaimedMb > 0) {
                                "지금 백그라운드 RAM 확보 (최근 +${shizuku.lastReclaimedMb} MB)"
                            } else {
                                "지금 백그라운드 RAM 확보 (am kill-all)"
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // 5. Network, Ollama/OpenAI API & Security
        item {
            SettingsCard(
                title = "네트워크 · Ollama/OpenAI API · 보안",
                subtitle = "기본 포트 11434 (Ollama 표준) · LAN/로컬 바인딩 및 API 키 보호",
            ) {
                ChipSelectionRow(
                    title = "바인드 호스트",
                    options = listOf("0.0.0.0" to "0.0.0.0 (LAN 공유)", "127.0.0.1" to "127.0.0.1 (로컬 전용)"),
                    selected = s.host,
                    onSelect = { h -> onUpdateSettings { it.copy(host = h) } },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = portDraft,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }.take(5)
                            portDraft = filtered
                            filtered.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { valid ->
                                onUpdateSettings { it.copy(port = valid) }
                            }
                        },
                        label = { Text("포트 (1024-65535)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    FilterChip(
                        selected = s.port == 11434,
                        onClick = {
                            portDraft = "11434"
                            onUpdateSettings { it.copy(port = 11434) }
                        },
                        label = { Text("11434") },
                    )
                    FilterChip(
                        selected = s.port == 8080,
                        onClick = {
                            portDraft = "8080"
                            onUpdateSettings { it.copy(port = 8080) }
                        },
                        label = { Text("8080") },
                    )
                }

                ToggleRow(
                    title = "OpenAI 호환 API (/v1/*) 활성화",
                    subtitle = "Ollama 기본 엔드포인트와 함께 /v1/chat/completions 등 동시 제공",
                    checked = s.allowOpenAiCompat,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(allowOpenAiCompat = v) } },
                )
                ToggleRow(
                    title = "CORS 전체 허용 (*)",
                    subtitle = "Open WebUI 등 브라우저 기반 클라이언트에서 직접 호출 허용",
                    checked = s.allowCorsAll,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(allowCorsAll = v) } },
                )
                ToggleRow(
                    title = "mDNS LAN 자동 탐색 (_ollama._tcp)",
                    subtitle = "같은 Wi-Fi 네트워크에서 PocketLLMAPI 서버 자동 광고",
                    checked = s.enableMdns,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableMdns = v) } },
                )
                ToggleRow(
                    title = "Bearer API 키 인증 요구",
                    subtitle = "활성화 시 모든 /api/* 및 /v1/* 요청에 Authorization 헤더 필수",
                    checked = s.requireAuth,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(requireAuth = v) } },
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            text = if (showApiKey) s.apiKey else "sk-pocket-••••••••••••••••",
                            style = PocketMonoStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "키 표시 전환",
                            )
                        }
                        IconButton(onClick = { onCopyText(s.apiKey) }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "키 복사")
                        }
                        IconButton(onClick = onRegenerateKey) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "키 재생성")
                        }
                    }
                }

                ChipSelectionRow(
                    title = "분당 요청 제한 (RPM)",
                    options = listOf(0 to "무제한", 60 to "60", 120 to "120", 300 to "300"),
                    selected = s.rateLimitRpm,
                    onSelect = { v -> onUpdateSettings { it.copy(rateLimitRpm = v) } },
                )
                ChipSelectionRow(
                    title = "최대 대기열 크기",
                    options = listOf(4 to "4", 8 to "8", 16 to "16"),
                    selected = s.maxQueueSize,
                    onSelect = { v -> onUpdateSettings { it.copy(maxQueueSize = v) } },
                )
            }
        }

        // 6. Material 3 Expressive Appearance
        item {
            SettingsCard(
                title = "Material 3 Expressive 외관",
                subtitle = "2026 M3E 스프링 모션 및 Android 12+ 다이나믹 컬러",
            ) {
                ToggleRow(
                    title = "Dynamic Color (바탕화면 색상 연동)",
                    subtitle = "끄면 PocketLLMAPI 전용 Electric Cyan · Ultraviolet 팔레트를 사용합니다",
                    checked = s.useDynamicColor,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(useDynamicColor = v) } },
                )
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ExpressiveSectionHeader(title = title, subtitle = subtitle)
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> ChipSelectionRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    label = { Text(label) },
                )
            }
        }
    }
}

@Composable
private fun StepperRow(
    title: String,
    valueText: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalIconButton(onClick = onDecrement, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Remove, contentDescription = "감소", modifier = Modifier.size(18.dp))
            }
            Text(text = valueText, style = PocketMonoStyle, fontWeight = FontWeight.Bold)
            FilledTonalIconButton(onClick = onIncrement, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Add, contentDescription = "증가", modifier = Modifier.size(18.dp))
            }
        }
    }
}
