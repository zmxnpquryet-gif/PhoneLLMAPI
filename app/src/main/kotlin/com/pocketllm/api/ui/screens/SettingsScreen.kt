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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.R
import com.pocketllm.api.data.AppSettings
import com.pocketllm.api.engine.KvCacheType
import com.pocketllm.api.engine.OptimizationProfile
import com.pocketllm.api.shizuku.ShizukuAvailability
import com.pocketllm.api.system.AppLocaleManager
import com.pocketllm.api.system.NetworkAddressKind
import com.pocketllm.api.ui.PocketLlmUiState
import com.pocketllm.api.ui.components.AmKillAllConfirmDialog
import com.pocketllm.api.ui.components.AmKillAllWarningBanner
import com.pocketllm.api.ui.components.ExpressiveSectionHeader
import com.pocketllm.api.ui.components.ExpressiveStatusBadge
import com.pocketllm.api.ui.theme.PocketColors
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: PocketLlmUiState,
    selectedLanguageTag: String,
    onSelectLanguage: (String) -> Unit,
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
    var showReclaimConfirm by remember { mutableStateOf(false) }
    var portDraft by remember(s.port) { mutableStateOf(s.port.toString()) }
    var ctxSliderValue by remember(s.contextLength) {
        mutableFloatStateOf(s.contextLength.coerceIn(512, 32_768).toFloat())
    }
    var ctxDraft by remember(s.contextLength) { mutableStateOf(s.contextLength.toString()) }
    var thinkBudgetDraft by remember(s.defaultThinkingBudget) {
        mutableStateOf(if (s.defaultThinkingBudget > 0) s.defaultThinkingBudget.toString() else "1024")
    }
    var thinkSliderValue by remember(s.defaultThinkingBudget) {
        mutableFloatStateOf(
            (if (s.defaultThinkingBudget > 0) s.defaultThinkingBudget else 1024)
                .coerceIn(64, 8192)
                .toFloat(),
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
        // 0. Language Selection
        item {
            SettingsCard(
                title = stringResource(R.string.settings_language_title),
                subtitle = stringResource(R.string.settings_language_subtitle),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppLocaleManager.supportedLanguages.forEach { option ->
                        FilterChip(
                            selected = selectedLanguageTag.equals(option.tag, ignoreCase = true),
                            onClick = { onSelectLanguage(option.tag) },
                            label = {
                                Text(
                                    if (option.tag.isEmpty()) {
                                        stringResource(R.string.lang_system)
                                    } else {
                                        option.nativeLabel
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }

        // 1. Extreme Optimization Presets & Hardware Info
        item {
            SettingsCard(
                title = stringResource(R.string.settings_presets_title),
                subtitle = stringResource(
                    R.string.settings_presets_subtitle,
                    state.cpuTopology.socName,
                    state.cpuTopology.primeCores.size,
                    state.cpuTopology.performanceCores.size,
                    state.cpuTopology.efficiencyCores.size,
                ),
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
                            label = {
                                Text(
                                    stringResource(
                                        when (profile) {
                                            OptimizationProfile.EXTREME_SPEED -> R.string.preset_speed
                                            OptimizationProfile.BALANCED -> R.string.preset_balanced
                                            OptimizationProfile.ULTRA_LOW_RAM -> R.string.preset_low_ram
                                            OptimizationProfile.QUALITY -> R.string.preset_quality
                                        },
                                    ),
                                )
                            },
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings_native_backend, state.nativeBackendInfo),
                    style = PocketMonoStyle,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        // 2. llama.cpp Engine & KV Cache Extreme Tuning
        item {
            SettingsCard(
                title = stringResource(R.string.settings_engine_title),
                subtitle = stringResource(R.string.settings_engine_subtitle),
            ) {
                Text(
                    text = stringResource(R.string.settings_kv_quant_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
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
                            label = {
                                Text(
                                    stringResource(
                                        when (kv) {
                                            KvCacheType.F16 -> R.string.kv_f16_label
                                            KvCacheType.Q8_0 -> R.string.kv_q8_label
                                            KvCacheType.Q4_0 -> R.string.kv_q4_label
                                        },
                                    ),
                                )
                            },
                        )
                    }
                }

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

                HorizontalDivider()

                ChipSelectionRow(
                    title = stringResource(R.string.settings_ctx_length),
                    options = listOf(
                        1024 to "1K",
                        2048 to "2K",
                        4096 to "4K",
                        8192 to "8K",
                        16384 to "16K",
                        32768 to "32K",
                    ),
                    selected = s.contextLength,
                    onSelect = { v ->
                        ctxDraft = v.toString()
                        ctxSliderValue = v.coerceIn(512, 32_768).toFloat()
                        onUpdateSettings { it.copy(contextLength = v) }
                    },
                )

                // Direct Context Length Slider + Numeric Input
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_ctx_custom_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "${s.contextLength} tok",
                            style = PocketMonoStyle,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = ctxSliderValue,
                        onValueChange = { raw ->
                            val snapped = ((raw / 256f).roundToInt() * 256).coerceIn(512, 32_768)
                            ctxSliderValue = snapped.toFloat()
                            ctxDraft = snapped.toString()
                        },
                        onValueChangeFinished = {
                            val committed = ((ctxSliderValue / 256f).roundToInt() * 256).coerceIn(512, 32_768)
                            ctxDraft = committed.toString()
                            onUpdateSettings { it.copy(contextLength = committed) }
                        },
                        valueRange = 512f..32_768f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val commitCtxDraft = {
                            val parsed = ctxDraft.toIntOrNull()?.coerceIn(256, 131_072)
                            if (parsed != null) {
                                ctxDraft = parsed.toString()
                                ctxSliderValue = parsed.coerceIn(512, 32_768).toFloat()
                                onUpdateSettings { it.copy(contextLength = parsed) }
                            } else {
                                ctxDraft = s.contextLength.toString()
                            }
                        }
                        OutlinedTextField(
                            value = ctxDraft,
                            onValueChange = { raw ->
                                val filtered = raw.filter { it.isDigit() }.take(6)
                                ctxDraft = filtered
                                filtered.toIntOrNull()?.takeIf { it in 256..131_072 }?.let { valid ->
                                    ctxSliderValue = valid.coerceIn(512, 32_768).toFloat()
                                    onUpdateSettings { it.copy(contextLength = valid) }
                                }
                            },
                            label = { Text(stringResource(R.string.settings_ctx_input_hint)) },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { commitCtxDraft() }),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp),
                        )
                        FilledTonalIconButton(onClick = commitCtxDraft) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = stringResource(R.string.action_apply),
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Thinking Parameter Default & Token Budget
                ToggleRow(
                    title = stringResource(R.string.settings_thinking_default_title),
                    subtitle = stringResource(R.string.settings_thinking_default_subtitle),
                    checked = s.defaultThinkingEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(defaultThinkingEnabled = enabled) }
                    },
                )
                ChipSelectionRow(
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
                        if (budget == 0) {
                            onUpdateSettings { it.copy(defaultThinkingEnabled = false) }
                        } else {
                            if (budget > 0) {
                                thinkBudgetDraft = budget.toString()
                                thinkSliderValue = budget.coerceIn(64, 8192).toFloat()
                            }
                            onUpdateSettings {
                                it.copy(defaultThinkingEnabled = true, defaultThinkingBudget = budget)
                            }
                        }
                    },
                )
                if (s.defaultThinkingEnabled && s.defaultThinkingBudget > 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Slider(
                            value = thinkSliderValue,
                            onValueChange = { raw ->
                                val snapped = ((raw / 64f).roundToInt() * 64).coerceIn(64, 8192)
                                thinkSliderValue = snapped.toFloat()
                                thinkBudgetDraft = snapped.toString()
                            },
                            onValueChangeFinished = {
                                val committed = ((thinkSliderValue / 64f).roundToInt() * 64).coerceIn(64, 8192)
                                thinkBudgetDraft = committed.toString()
                                onUpdateSettings { it.copy(defaultThinkingBudget = committed) }
                            },
                            valueRange = 64f..8192f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val commitBudget = {
                                val parsed = thinkBudgetDraft.toIntOrNull()?.coerceIn(16, 32_768)
                                if (parsed != null) {
                                    thinkBudgetDraft = parsed.toString()
                                    thinkSliderValue = parsed.coerceIn(64, 8192).toFloat()
                                    onUpdateSettings { it.copy(defaultThinkingBudget = parsed) }
                                } else {
                                    thinkBudgetDraft = s.defaultThinkingBudget.toString()
                                }
                            }
                            OutlinedTextField(
                                value = thinkBudgetDraft,
                                onValueChange = { raw ->
                                    val filtered = raw.filter { it.isDigit() }.take(5)
                                    thinkBudgetDraft = filtered
                                    filtered.toIntOrNull()?.takeIf { it in 16..32_768 }?.let { valid ->
                                        thinkSliderValue = valid.coerceIn(64, 8192).toFloat()
                                        onUpdateSettings { it.copy(defaultThinkingBudget = valid) }
                                    }
                                },
                                label = { Text(stringResource(R.string.settings_thinking_budget_input)) },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = { commitBudget() }),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                            )
                            FilledTonalIconButton(onClick = commitBudget) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = stringResource(R.string.action_apply),
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()
                ChipSelectionRow(
                    title = stringResource(R.string.settings_batch_size),
                    options = listOf(256 to "256", 512 to "512", 1024 to "1024"),
                    selected = s.batchSize,
                    onSelect = { v -> onUpdateSettings { it.copy(batchSize = v, ubatchSize = (v / 2).coerceAtLeast(128)) } },
                )
                ChipSelectionRow(
                    title = stringResource(
                        R.string.settings_decode_threads,
                        state.cpuTopology.recommendedDecodeThreads,
                    ),
                    options = listOf(0 to stringResource(R.string.settings_option_auto), 2 to "2", 3 to "3", 4 to "4", 6 to "6"),
                    selected = s.customDecodeThreads,
                    onSelect = { v -> onUpdateSettings { it.copy(customDecodeThreads = v) } },
                )
                ChipSelectionRow(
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

        // 3. Extreme WakeLock & Thermal/Battery Guard
        item {
            SettingsCard(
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
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_doze_row_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (state.wakeLockStatus.batteryOptimizationIgnored) {
                                    stringResource(R.string.settings_doze_row_applied)
                                } else {
                                    stringResource(R.string.settings_doze_row_not_applied)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!state.wakeLockStatus.batteryOptimizationIgnored) {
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

                HorizontalDivider()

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
                    valueText = String.format(Locale.US, "%.0f°C", s.maxBatteryTempC),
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
                title = stringResource(R.string.settings_shizuku_title),
                subtitle = stringResource(R.string.settings_shizuku_subtitle),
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

        // 5. Network, Ollama/OpenAI API & Security
        item {
            SettingsCard(
                title = stringResource(R.string.settings_network_title),
                subtitle = stringResource(R.string.settings_network_subtitle),
            ) {
                ChipSelectionRow(
                    title = stringResource(R.string.settings_bind_host),
                    options = listOf(
                        "0.0.0.0" to stringResource(R.string.settings_host_lan),
                        "127.0.0.1" to stringResource(R.string.settings_host_local),
                    ),
                    selected = s.host,
                    onSelect = { h -> onUpdateSettings { it.copy(host = h) } },
                )

                if (state.networkInfo.primaryLanIp != null || state.networkInfo.privateOverlayIps.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            state.networkInfo.primaryLanIp?.let { lanIp ->
                                Text(
                                    text = "${stringResource(R.string.dashboard_endpoint_lan)}: http://$lanIp:${s.port}",
                                    style = PocketMonoStyle,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            state.networkInfo.privateOverlayIps.forEach { entry ->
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
                                    color = PocketColors.Emerald,
                                )
                            }
                        }
                    }
                }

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
                        label = { Text(stringResource(R.string.settings_port_label)) },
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
                                contentDescription = stringResource(R.string.cd_toggle_key_visibility),
                            )
                        }
                        IconButton(onClick = { onCopyText(s.apiKey) }) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.cd_copy_key),
                            )
                        }
                        IconButton(onClick = onRegenerateKey) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.cd_regenerate_key),
                            )
                        }
                    }
                }

                ChipSelectionRow(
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
                ChipSelectionRow(
                    title = stringResource(R.string.settings_queue_title),
                    options = listOf(4 to "4", 8 to "8", 16 to "16"),
                    selected = s.maxQueueSize,
                    onSelect = { v -> onUpdateSettings { it.copy(maxQueueSize = v) } },
                )
            }
        }

        // 6. Material 3 Expressive Appearance
        item {
            SettingsCard(
                title = stringResource(R.string.settings_appearance_title),
                subtitle = stringResource(R.string.settings_appearance_subtitle),
            ) {
                ToggleRow(
                    title = stringResource(R.string.settings_dynamic_color_title),
                    subtitle = stringResource(R.string.settings_dynamic_color_subtitle),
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
                Icon(Icons.Rounded.Remove, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            Text(text = valueText, style = PocketMonoStyle, fontWeight = FontWeight.Bold)
            FilledTonalIconButton(onClick = onIncrement, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}
