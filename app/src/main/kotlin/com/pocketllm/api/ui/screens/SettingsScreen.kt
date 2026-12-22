package com.pocketllm.api.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Balance
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.R
import com.pocketllm.api.data.AppSettings
import com.pocketllm.api.data.UiStyle
import com.pocketllm.api.engine.KvCacheType
import com.pocketllm.api.engine.OptimizationProfile
import com.pocketllm.api.shizuku.ShizukuAvailability
import com.pocketllm.api.system.AppLocaleManager
import com.pocketllm.api.system.NetworkAddressKind
import com.pocketllm.api.ui.SettingsUiState
import com.pocketllm.api.ui.components.AmKillAllConfirmDialog
import com.pocketllm.api.ui.components.AmKillAllWarningBanner
import com.pocketllm.api.ui.components.ExpressiveStatusBadge
import com.pocketllm.api.ui.components.PocketPageHeader
import com.pocketllm.api.ui.theme.LocalUiStyle
import com.pocketllm.api.ui.theme.PocketColors
import com.pocketllm.api.ui.theme.PocketMonoStyle
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    selectedLanguageTag: String,
    onSelectLanguage: (String) -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUpdateAppearance: ((AppSettings) -> AppSettings) -> Unit,
    onApplyPreset: (OptimizationProfile) -> Unit,
    onRegenerateKey: () -> Unit,
    onRequestBatteryExempt: () -> Unit,
    onRequestShizukuPerm: () -> Unit,
    onToggleShizukuBoost: (Boolean) -> Unit,
    onReclaimRam: () -> Unit,
    onCopyText: (String) -> Unit,
) {
    val s = state.settings
    val cpu = state.cpuTopology
    val backend = state.nativeBackendInfo
    val batteryExempt = state.wakeLockStatus.batteryOptimizationIgnored
    val shizuku = state.shizukuState
    val network = state.networkInfo
    var showReclaimConfirm by remember { mutableStateOf(false) }

    if (showReclaimConfirm) {
        AmKillAllConfirmDialog(
            onDismiss = { showReclaimConfirm = false },
            onConfirm = onReclaimRam,
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(if (LocalUiStyle.current == UiStyle.MIUIX) 0.dp else 4.dp),
    ) {
        item(key = "header") {
            PocketPageHeader(
                title = stringResource(R.string.tab_settings),
                trailing = { LanguageMenu(selectedLanguageTag, onSelectLanguage) },
            )
        }

        item(key = "appearance") {
            SettingsCard(
                icon = Icons.Rounded.Palette,
                title = stringResource(R.string.settings_appearance_title),
                subtitle = stringResource(R.string.settings_appearance_subtitle),
            ) {
                val styles = listOf(
                    UiStyle.MATERIAL to stringResource(R.string.style_material),
                    UiStyle.MIUIX to stringResource(R.string.style_miuix),
                )
                StyleSelector(
                    title = stringResource(R.string.settings_app_style),
                    options = styles,
                    selected = s.appStyle,
                    onSelect = { style -> onUpdateAppearance { it.copy(appStyle = style) } },
                )
                StyleSelector(
                    title = stringResource(R.string.settings_screen_style),
                    options = listOf(null to stringResource(R.string.settings_style_follow_app)) + styles,
                    selected = s.settingsStyle,
                    onSelect = { style -> onUpdateAppearance { it.copy(settingsStyle = style) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_dynamic_color_title),
                    subtitle = stringResource(R.string.settings_dynamic_color_subtitle),
                    checked = s.useDynamicColor,
                    onCheckedChange = { v -> onUpdateAppearance { it.copy(useDynamicColor = v) } },
                )
            }
        }

        item(key = "presets") {
            SettingsCard(
                icon = Icons.Rounded.Tune,
                title = stringResource(R.string.settings_presets_title),
                subtitle = stringResource(
                    R.string.settings_presets_subtitle,
                    cpu.socName,
                    cpu.primeCores.size,
                    cpu.performanceCores.size,
                    cpu.efficiencyCores.size,
                ),
            ) {
                PresetSelector(s.optimizationProfile, onApplyPreset)
                Text(
                    text = stringResource(R.string.settings_native_backend, backend),
                    style = PocketMonoStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item(key = "engine") {
            SettingsCard(
                icon = Icons.Rounded.Memory,
                title = stringResource(R.string.settings_engine_title),
                subtitle = stringResource(R.string.settings_engine_subtitle),
                connected = true,
            ) {
                ChoiceRow(
                    title = stringResource(R.string.settings_kv_quant_label),
                    options = listOf(
                        KvCacheType.F16 to stringResource(R.string.kv_f16_label),
                        KvCacheType.Q8_0 to stringResource(R.string.kv_q8_label),
                        KvCacheType.Q4_0 to stringResource(R.string.kv_q4_label),
                    ),
                    selected = s.kvCacheType,
                    onSelect = { kv -> onUpdateSettings { it.copy(kvCacheType = kv) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_flash_attn_title),
                    subtitle = stringResource(R.string.settings_flash_attn_subtitle),
                    checked = s.flashAttention,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(flashAttention = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_mmap_title),
                    subtitle = stringResource(R.string.settings_mmap_subtitle),
                    checked = s.useMmap,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(useMmap = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_big_cores_title),
                    subtitle = stringResource(R.string.settings_big_cores_subtitle),
                    checked = s.pinBigCores,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(pinBigCores = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_gpu_title),
                    subtitle = stringResource(R.string.settings_gpu_subtitle),
                    checked = s.enableGpu,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableGpu = v) } },
                )
            }
        }

        item(key = "context") {
            SettingsGroup(connected = true) {
                NumberEditor(
                    label = stringResource(R.string.settings_ctx_input_hint),
                    value = s.contextLength,
                    range = 256..131_072,
                    title = stringResource(R.string.settings_ctx_length),
                    shortcuts = ContextSizes,
                    slider = 512..32_768 step 256,
                    sliderLabel = stringResource(R.string.settings_ctx_custom_label),
                    onCommit = { v -> onUpdateSettings { it.copy(contextLength = v) } },
                )
            }
        }

        item(key = "thinking") {
            SettingsGroup(connected = true) {
                ToggleRow(
                    title = stringResource(R.string.settings_thinking_default_title),
                    subtitle = stringResource(R.string.settings_thinking_default_subtitle),
                    checked = s.defaultThinkingEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(defaultThinkingEnabled = v) } },
                )
                ChoiceRow(
                    title = stringResource(R.string.settings_thinking_budget_title),
                    options = listOf(
                        0 to stringResource(R.string.thinking_effort_off),
                        256 to stringResource(R.string.thinking_effort_low),
                        1024 to stringResource(R.string.thinking_effort_medium),
                        4096 to stringResource(R.string.thinking_effort_high),
                        -1 to stringResource(R.string.thinking_effort_max),
                    ),
                    selected = if (!s.defaultThinkingEnabled) 0 else s.defaultThinkingBudget,
                    onSelect = { budget ->
                        onUpdateSettings {
                            it.copy(
                                defaultThinkingEnabled = budget != 0,
                                defaultThinkingBudget = if (budget == 0) it.defaultThinkingBudget else budget,
                            )
                        }
                    },
                )
                if (s.defaultThinkingEnabled && s.defaultThinkingBudget > 0) {
                    NumberEditor(
                        label = stringResource(R.string.settings_thinking_budget_input),
                        value = s.defaultThinkingBudget,
                        range = 16..32_768,
                        slider = 64..8192 step 64,
                        onCommit = { v -> onUpdateSettings { it.copy(defaultThinkingBudget = v) } },
                    )
                }
            }
        }

        item(key = "inference") {
            SettingsGroup {
                SegmentedChoices(
                    title = stringResource(R.string.settings_batch_size),
                    options = BatchSizes,
                    selected = s.batchSize,
                    onSelect = { v ->
                        onUpdateSettings { it.copy(batchSize = v, ubatchSize = (v / 2).coerceAtLeast(128)) }
                    },
                )
                ChoiceRow(
                    title = stringResource(R.string.settings_decode_threads, cpu.recommendedDecodeThreads),
                    options = listOf(
                        0 to stringResource(R.string.settings_option_auto),
                        2 to "2",
                        3 to "3",
                        4 to "4",
                        6 to "6",
                    ),
                    selected = s.customDecodeThreads,
                    onSelect = { v -> onUpdateSettings { it.copy(customDecodeThreads = v) } },
                )
                ChoiceRow(
                    title = stringResource(R.string.settings_keep_alive),
                    options = listOf(
                        0 to stringResource(R.string.settings_keep_alive_immediate),
                        5 to stringResource(R.string.settings_keep_alive_5m),
                        15 to stringResource(R.string.settings_keep_alive_15m),
                        -1 to stringResource(R.string.settings_keep_alive_forever),
                    ),
                    selected = s.defaultKeepAliveMinutes,
                    onSelect = { v -> onUpdateSettings { it.copy(defaultKeepAliveMinutes = v) } },
                )
            }
        }

        item(key = "power") {
            SettingsCard(
                icon = Icons.Rounded.BatteryChargingFull,
                connected = true,
                title = stringResource(R.string.settings_power_title),
                subtitle = stringResource(R.string.settings_power_subtitle),
            ) {
                ToggleRow(
                    title = stringResource(R.string.settings_wakelock_cpu_title),
                    subtitle = stringResource(R.string.settings_wakelock_cpu_subtitle),
                    checked = s.enableStrongWakeLock,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableStrongWakeLock = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_wakelock_wifi_title),
                    subtitle = stringResource(R.string.settings_wakelock_wifi_subtitle),
                    checked = s.enableWifiLowLatencyLock,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableWifiLowLatencyLock = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_keep_screen_title),
                    subtitle = stringResource(R.string.settings_keep_screen_subtitle),
                    checked = s.keepScreenAwakeInApp,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(keepScreenAwakeInApp = v) } },
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_doze_row_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (batteryExempt) {
                                    stringResource(R.string.settings_doze_row_applied)
                                } else {
                                    stringResource(R.string.settings_doze_row_not_applied)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!batteryExempt) {
                            FilledTonalButton(onClick = onRequestBatteryExempt, shape = CircleShape) {
                                Text(stringResource(R.string.action_configure))
                            }
                        } else {
                            ExpressiveStatusBadge(
                                label = stringResource(R.string.state_allowed),
                                isActive = true,
                                activeColor = PocketColors.Emerald,
                            )
                        }
                    }
                }
            }
        }

        item(key = "guards") {
            SettingsGroup {
                ToggleRow(
                    title = stringResource(R.string.settings_adaptive_threads_title),
                    subtitle = stringResource(R.string.settings_adaptive_threads_subtitle),
                    checked = s.enableAdaptiveThreads,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableAdaptiveThreads = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_thermal_guard_title),
                    subtitle = stringResource(R.string.settings_thermal_guard_subtitle),
                    checked = s.enableThermalGuard,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableThermalGuard = v) } },
                )
                StepperRow(
                    title = stringResource(R.string.settings_thermal_limit),
                    valueText = "${s.maxBatteryTempC.roundToInt()}°C",
                    canDecrement = s.maxBatteryTempC > 38f,
                    canIncrement = s.maxBatteryTempC < 52f,
                    onDecrement = {
                        onUpdateSettings { it.copy(maxBatteryTempC = (it.maxBatteryTempC - 1f).coerceAtLeast(38f)) }
                    },
                    onIncrement = {
                        onUpdateSettings { it.copy(maxBatteryTempC = (it.maxBatteryTempC + 1f).coerceAtMost(52f)) }
                    },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_battery_guard_title),
                    subtitle = stringResource(R.string.settings_battery_guard_subtitle),
                    checked = s.enableBatteryGuard,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableBatteryGuard = v) } },
                )
                StepperRow(
                    title = stringResource(R.string.settings_min_battery),
                    valueText = "${s.minBatteryPercent}%",
                    canDecrement = s.minBatteryPercent > 5,
                    canIncrement = s.minBatteryPercent < 40,
                    onDecrement = {
                        onUpdateSettings { it.copy(minBatteryPercent = (it.minBatteryPercent - 5).coerceAtLeast(5)) }
                    },
                    onIncrement = {
                        onUpdateSettings { it.copy(minBatteryPercent = (it.minBatteryPercent + 5).coerceAtMost(40)) }
                    },
                )
            }
        }

        item(key = "shizuku") {
            val shizukuReady = shizuku.availability == ShizukuAvailability.READY ||
                shizuku.availability == ShizukuAvailability.BOOST_ACTIVE
            SettingsCard(
                icon = Icons.Rounded.Shield,
                title = stringResource(R.string.settings_shizuku_title),
                subtitle = stringResource(R.string.settings_shizuku_subtitle),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = when (shizuku.availability) {
                                ShizukuAvailability.BOOST_ACTIVE -> stringResource(R.string.settings_shizuku_status_active)
                                ShizukuAvailability.READY -> stringResource(R.string.settings_shizuku_status_ready)
                                ShizukuAvailability.PERMISSION_REQUIRED -> stringResource(R.string.settings_shizuku_status_perm)
                                ShizukuAvailability.SERVICE_NOT_RUNNING -> stringResource(R.string.settings_shizuku_status_stopped)
                                ShizukuAvailability.NOT_INSTALLED -> stringResource(R.string.settings_shizuku_status_not_installed)
                                ShizukuAvailability.ERROR -> stringResource(R.string.settings_shizuku_status_error)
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

                    if (shizuku.availability == ShizukuAvailability.PERMISSION_REQUIRED) {
                        Button(onClick = onRequestShizukuPerm, shape = CircleShape) {
                            Text(stringResource(R.string.settings_shizuku_btn_request))
                        }
                    } else {
                        ExpressiveStatusBadge(
                            label = stringResource(
                                when {
                                    shizuku.boostApplied -> R.string.settings_shizuku_badge_active
                                    shizukuReady -> R.string.settings_shizuku_badge_ready
                                    else -> R.string.settings_shizuku_badge_off
                                },
                            ),
                            isActive = shizuku.boostApplied || shizukuReady,
                            activeColor = PocketColors.Emerald,
                        )
                    }
                }

                ToggleRow(
                    title = stringResource(R.string.settings_shizuku_enable_title),
                    subtitle = stringResource(R.string.settings_shizuku_enable_subtitle),
                    checked = s.enableShizukuTurbo,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(enableShizukuTurbo = enabled) }
                        if (shizukuReady) onToggleShizukuBoost(enabled)
                    },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_shizuku_reclaim_title),
                    subtitle = stringResource(R.string.settings_shizuku_reclaim_subtitle),
                    checked = s.shizukuPreLoadRamReclaim,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(shizukuPreLoadRamReclaim = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_shizuku_fixed_perf_title),
                    subtitle = stringResource(R.string.settings_shizuku_fixed_perf_subtitle),
                    checked = s.shizukuFixedPerfMode,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(shizukuFixedPerfMode = v) } },
                )

                if (shizukuReady) {
                    FilledTonalButton(
                        onClick = { showReclaimConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (shizuku.lastReclaimedMb > 0) {
                                stringResource(
                                    R.string.settings_shizuku_btn_reclaim_recent,
                                    shizuku.lastReclaimedMb,
                                )
                            } else {
                                stringResource(R.string.settings_shizuku_btn_reclaim)
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                AmKillAllWarningBanner()
            }
        }

        item(key = "network") {
            SettingsCard(
                icon = Icons.Rounded.Hub,
                connected = true,
                title = stringResource(R.string.settings_network_title),
                subtitle = stringResource(R.string.settings_network_subtitle),
            ) {
                ChoiceRow(
                    title = stringResource(R.string.settings_bind_host),
                    options = listOf(
                        "0.0.0.0" to stringResource(R.string.settings_host_lan),
                        "127.0.0.1" to stringResource(R.string.settings_host_local),
                    ),
                    selected = s.host,
                    onSelect = { h -> onUpdateSettings { it.copy(host = h) } },
                )

                if (network.primaryLanIp != null || network.privateOverlayIps.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            network.primaryLanIp?.let { lanIp ->
                                Text(
                                    text = "${stringResource(R.string.dashboard_endpoint_lan)}: http://$lanIp:${s.port}",
                                    style = PocketMonoStyle,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            network.privateOverlayIps.forEach { entry ->
                                val label = when (entry.kind) {
                                    NetworkAddressKind.TAILSCALE -> stringResource(R.string.dashboard_endpoint_tailscale)
                                    NetworkAddressKind.VPN_PRIVATE -> stringResource(
                                        R.string.dashboard_endpoint_vpn,
                                        entry.interfaceName,
                                    )
                                    NetworkAddressKind.LAN -> stringResource(R.string.dashboard_endpoint_lan)
                                }
                                Text(
                                    text = "$label: http://${entry.ip}:${s.port}",
                                    style = PocketMonoStyle,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                NumberEditor(
                    label = stringResource(R.string.settings_port_label),
                    value = s.port,
                    range = 1024..65_535,
                    shortcuts = Ports,
                    onCommit = { v -> onUpdateSettings { it.copy(port = v) } },
                )
            }
        }

        item(key = "api") {
            SettingsGroup(connected = true) {
                ToggleRow(
                    title = stringResource(R.string.settings_openai_compat_title),
                    subtitle = stringResource(R.string.settings_openai_compat_subtitle),
                    checked = s.allowOpenAiCompat,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(allowOpenAiCompat = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_cors_title),
                    subtitle = stringResource(R.string.settings_cors_subtitle),
                    checked = s.allowCorsAll,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(allowCorsAll = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_mdns_title),
                    subtitle = stringResource(R.string.settings_mdns_subtitle),
                    checked = s.enableMdns,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableMdns = v) } },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_auth_title),
                    subtitle = stringResource(R.string.settings_auth_subtitle),
                    checked = s.requireAuth,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(requireAuth = v) } },
                )
                ApiKeyRow(s.apiKey, onCopyText, onRegenerateKey)
            }
        }

        item(key = "limits") {
            SettingsGroup {
                ChoiceRow(
                    title = stringResource(R.string.settings_rpm_title),
                    options = listOf(
                        0 to stringResource(R.string.settings_rpm_unlimited),
                        60 to "60",
                        120 to "120",
                        300 to "300",
                    ),
                    selected = s.rateLimitRpm,
                    onSelect = { v -> onUpdateSettings { it.copy(rateLimitRpm = v) } },
                )
                SegmentedChoices(
                    title = stringResource(R.string.settings_queue_title),
                    options = QueueSizes,
                    selected = s.maxQueueSize,
                    onSelect = { v -> onUpdateSettings { it.copy(maxQueueSize = v) } },
                )
            }
        }
    }
}

@Composable
private fun <T> StyleSelector(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val width = LocalWindowInfo.current.containerDpSize.width
    val fontScale = LocalDensity.current.fontScale
    if (width < 72.dp + 86.dp * options.size * fontScale) {
        ChoiceRow(title, options, selected, onSelect)
    } else {
        SegmentedChoices(title, options, selected) { if (it != selected) onSelect(it) }
    }
}

@Composable
private fun SettingsCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    connected: Boolean = false,
    content: @Composable () -> Unit,
) {
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    if (miuix) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 18.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
        }
    }
    SettingsGroup(start = true, connected = connected) {
        if (miuix) {
            SettingDescription(subtitle)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp))
                        .padding(9.dp)
                        .size(22.dp),
                )
                Column {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    SettingDescription(subtitle)
                }
            }
        }
        content()
    }
}

// A section spans several lazy items. Miuix joins them with dividers, Material uses narrow gaps.
@Composable
private fun SettingsGroup(
    start: Boolean = false,
    connected: Boolean = false,
    content: @Composable () -> Unit,
) {
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    val outer = if (miuix) 20.dp else 26.dp
    val inner = if (miuix) 0.dp else 6.dp
    val top = if (start) outer else inner
    val bottom = if (connected) inner else outer
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = if (start && !miuix) 12.dp else 0.dp),
        shape = RoundedCornerShape(top, top, bottom, bottom),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(
            modifier = Modifier.padding(
                start = 16.dp,
                end = 16.dp,
                top = if (miuix && !start) 0.dp else 16.dp,
                bottom = 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (miuix && !start) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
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
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            SettingDescription(subtitle)
        }
        if (LocalUiStyle.current == UiStyle.MIUIX) {
            // Preserve thumb dragging while TalkBack operates the whole row.
            MiuixSwitch(checked, onCheckedChange, modifier = Modifier.clearAndSetSemantics {})
        } else {
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

@Composable
private fun SettingDescription(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(lineBreak = LineBreak.Heading),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun LanguageMenu(selectedTag: String, onSelect: (String) -> Unit) {
    val system = stringResource(R.string.lang_system)
    val languages = remember(system) {
        AppLocaleManager.supportedLanguages.map { it.tag to it.nativeLabel.ifEmpty { system } }
    }
    val selected = languages.firstOrNull { it.first.equals(selectedTag, ignoreCase = true) } ?: languages.first()
    SelectionMenu(languages, selected.first, onSelect, stringResource(R.string.settings_language_subtitle)) { open ->
        FilledTonalButton(onClick = open, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            Icon(Icons.Rounded.Language, stringResource(R.string.settings_language_title), Modifier.size(20.dp))
            if (LocalDensity.current.fontScale < 1.4f) {
                Spacer(Modifier.width(6.dp))
                Text(selected.second, style = MaterialTheme.typography.labelMedium)
            }
            if (LocalUiStyle.current == UiStyle.MIUIX) {
                Spacer(Modifier.width(6.dp))
                DropdownArrowEndAction(actionColor = MaterialTheme.colorScheme.onSecondaryContainer)
            } else {
                Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun <T> ChoiceRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    SelectionMenu(options, selected, onSelect) { open ->
        val miuix = LocalUiStyle.current == UiStyle.MIUIX
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (miuix) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow)
                .clickable(role = Role.DropdownList, onClick = open)
                .heightIn(min = 48.dp)
                .padding(horizontal = if (miuix) 0.dp else 14.dp, vertical = if (miuix) 4.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    text = options.firstOrNull { it.first == selected }?.second ?: selected.toString(),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (miuix) {
                DropdownArrowEndAction(actionColor = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Icon(Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun <T> SelectionMenu(
    options: List<Pair<T, String>>,
    current: T,
    onSelect: (T) -> Unit,
    description: String? = null,
    anchor: @Composable (open: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        anchor { expanded = true }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(22.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            modifier = Modifier.widthIn(min = 180.dp, max = 300.dp),
        ) {
            if (description != null) {
                Text(
                    description,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            options.forEach { (value, label) ->
                val chosen = value == current
                DropdownMenuItem(
                    text = { Text(label, style = MaterialTheme.typography.titleSmall) },
                    trailingIcon = {
                        if (chosen) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier.semantics { selected = chosen },
                    onClick = {
                        expanded = false
                        if (!chosen) onSelect(value)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PresetSelector(selected: OptimizationProfile, onSelect: (OptimizationProfile) -> Unit) {
    val width = LocalWindowInfo.current.containerDpSize.width
    val fontScale = LocalDensity.current.fontScale
    val miuix = LocalUiStyle.current == UiStyle.MIUIX
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        maxItemsInEachRow = when {
            width >= 640.dp && fontScale <= 1.1f -> 4
            width < 480.dp && fontScale >= 1.5f -> 1
            else -> 2
        },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OptimizationProfile.entries.forEach { profile ->
            val (icon, label) = when (profile) {
                OptimizationProfile.EXTREME_SPEED -> Icons.Rounded.Speed to R.string.preset_speed
                OptimizationProfile.BALANCED -> Icons.Rounded.Balance to R.string.preset_balanced
                OptimizationProfile.ULTRA_LOW_RAM -> Icons.Rounded.Memory to R.string.preset_low_ram
                OptimizationProfile.QUALITY -> Icons.Rounded.AutoAwesome to R.string.preset_quality
            }
            val chosen = profile == selected
            val radius by animateDpAsState(
                targetValue = if (chosen && !miuix) 26.dp else 14.dp,
                animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                label = "presetCorner",
            )
            val colors = MaterialTheme.colorScheme
            val foreground = when {
                !chosen -> colors.onSurface
                miuix -> colors.onPrimaryContainer
                else -> colors.onPrimary
            }
            val background = when {
                !chosen -> colors.surfaceContainer
                miuix -> colors.primaryContainer
                else -> colors.primary
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(radius))
                    .background(background)
                    .selectable(chosen, role = Role.RadioButton, onClick = { onSelect(profile) })
                    .heightIn(min = 52.dp)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, Modifier.size(20.dp), tint = if (chosen) foreground else colors.primary)
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = foreground)
            }
        }
    }
}

private val ContextSizes = listOf(
    1024 to "1K", 2048 to "2K", 4096 to "4K", 8192 to "8K", 16_384 to "16K", 32_768 to "32K",
)
private val BatchSizes = listOf(256 to "256", 512 to "512", 1024 to "1024")
private val QueueSizes = listOf(4 to "4", 8 to "8", 16 to "16")
private val Ports = listOf(11434 to "11434", 8080 to "8080")

@Composable
private fun <T> SegmentedChoices(
    title: String?,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleSmall)
        val colors = MaterialTheme.colorScheme
        val miuix = LocalUiStyle.current == UiStyle.MIUIX
        val activeBackground = if (miuix) colors.surfaceContainerLowest else colors.primary
        val activeLabel = if (miuix) colors.primary else colors.onPrimary
        val compact = LocalWindowInfo.current.containerDpSize.width < 370.dp || LocalDensity.current.fontScale > 1.25f
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .background(colors.surfaceContainer, if (miuix) RoundedCornerShape(16.dp) else RoundedCornerShape(28.dp))
                .padding(4.dp),
            maxItemsInEachRow = if (compact) 3 else options.size,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { (value, label) ->
                val chosen = selected == value
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(min = 48.dp)
                        .clip(if (miuix) RoundedCornerShape(12.dp) else CircleShape)
                        .background(if (chosen) activeBackground else colors.surfaceContainer)
                        .selectable(chosen, role = Role.RadioButton, onClick = { onSelect(value) })
                        .heightIn(min = 48.dp)
                        .padding(4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        color = if (chosen) activeLabel else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// Keep editing local. Each settings write reconfigures the runtime and a port change restarts
// the server, so only publish shortcuts, completed slider gestures and confirmed numeric input.
@Composable
private fun NumberEditor(
    label: String,
    value: Int,
    range: IntRange,
    title: String? = null,
    shortcuts: List<Pair<Int, String>> = emptyList(),
    slider: IntProgression? = null,
    sliderLabel: String = label,
    onCommit: (Int) -> Unit,
) {
    // A preset can replace this value while the lazy item is off screen.
    var draft by key(value) { rememberSaveable { mutableStateOf(value.toString()) } }
    val focus = LocalFocusManager.current
    val parsed = draft.toIntOrNull()
    val valid = parsed != null && parsed in range
    val commit: (Int) -> Unit = { next ->
        draft = next.toString()
        focus.clearFocus()
        if (next != value) onCommit(next)
    }

    if (shortcuts.isNotEmpty()) {
        SegmentedChoices(title, shortcuts, value, commit)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (slider != null) {
            val sliderState = remember(slider) {
                SliderState(trackRange = slider.first.toFloat()..slider.last.toFloat())
            }
            sliderState.value = (parsed ?: value).coerceIn(slider.first, slider.last).toFloat()
            Slider(
                state = sliderState,
                onValueChange = { raw ->
                    val step = ((raw - slider.first) / slider.step).roundToInt()
                    draft = (slider.first + step * slider.step).toString()
                },
                onValueChangeFinished = { draft.toIntOrNull()?.takeIf { it in slider }?.let(commit) },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = sliderLabel },
            )
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { raw -> draft = raw.filter(Char::isDigit).take(range.last.toString().length) },
            label = { Text(label, style = MaterialTheme.typography.bodySmall) },
            trailingIcon = {
                FilledTonalIconButton(onClick = { parsed?.let(commit) }, enabled = valid && parsed != value) {
                    Icon(Icons.Rounded.Check, stringResource(R.string.action_apply))
                }
            },
            isError = !valid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (valid) commit(parsed) }),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
        )
    }
}

@Composable
private fun ApiKeyRow(apiKey: String, onCopyText: (String) -> Unit, onRegenerateKey: () -> Unit) {
    var visible by remember(apiKey) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        FlowRow(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            val keyWidth = if (visible) Modifier.fillMaxWidth() else Modifier.weight(1f)
            Row(
                modifier = keyWidth.align(Alignment.CenterVertically).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = if (visible) apiKey else "sk-pocket-••••••••••",
                    style = PocketMonoStyle,
                    maxLines = if (visible) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            Row {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        stringResource(R.string.cd_toggle_key_visibility),
                    )
                }
                IconButton(onClick = { onCopyText(apiKey) }) {
                    Icon(Icons.Rounded.ContentCopy, stringResource(R.string.cd_copy_key))
                }
                IconButton(onClick = onRegenerateKey) {
                    Icon(Icons.Rounded.Refresh, stringResource(R.string.cd_regenerate_key))
                }
            }
        }
    }
}

@Composable
private fun StepperRow(
    title: String,
    valueText: String,
    canDecrement: Boolean,
    canIncrement: Boolean,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalIconButton(onClick = onDecrement, enabled = canDecrement) {
                Icon(Icons.Rounded.Remove, contentDescription = "− $title", modifier = Modifier.size(18.dp))
            }
            Text(valueText, style = PocketMonoStyle, fontWeight = FontWeight.Bold)
            FilledTonalIconButton(onClick = onIncrement, enabled = canIncrement) {
                Icon(Icons.Rounded.Add, contentDescription = "+ $title", modifier = Modifier.size(18.dp))
            }
        }
    }
}
