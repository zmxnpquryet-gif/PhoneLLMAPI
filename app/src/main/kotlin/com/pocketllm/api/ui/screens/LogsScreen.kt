package com.pocketllm.api.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.R
import com.pocketllm.api.server.ApiRequestLog
import com.pocketllm.api.ui.PocketLlmUiState
import com.pocketllm.api.ui.components.ExpressiveSectionHeader
import com.pocketllm.api.ui.theme.PocketColors
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LogsScreen(
    state: PocketLlmUiState,
    onClearLogs: () -> Unit,
) {
    var filterIndex by rememberSaveable { mutableIntStateOf(0) }
    val filters = listOf(
        stringResource(R.string.logs_filter_all),
        stringResource(R.string.logs_filter_ollama),
        stringResource(R.string.logs_filter_openai),
        stringResource(R.string.logs_filter_streaming),
        stringResource(R.string.logs_filter_errors),
    )

    val filtered = state.requestLogs.filter { entry ->
        when (filterIndex) {
            1 -> entry.path.startsWith("/api/")
            2 -> entry.path.startsWith("/v1/")
            3 -> entry.isStreaming
            4 -> entry.statusCode >= 400 || entry.errorMessage != null
            else -> true
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Live Server Metrics & Scheduler Summary Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExpressiveSectionHeader(
                        title = stringResource(R.string.logs_title),
                        subtitle = stringResource(
                            R.string.logs_subtitle,
                            state.schedulerSnapshot.activeCount,
                            state.schedulerSnapshot.queuedCount,
                            state.schedulerSnapshot.totalRejected,
                        ),
                        trailing = {
                            FilledTonalButton(
                                onClick = onClearLogs,
                                enabled = state.requestLogs.isNotEmpty(),
                                shape = CircleShape,
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" ${stringResource(R.string.action_clear)}")
                            }
                        },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatMiniBox(
                            label = stringResource(R.string.logs_stat_total),
                            value = "${state.serverMetrics.totalRequests}",
                            modifier = Modifier.weight(1f),
                        )
                        StatMiniBox(
                            label = stringResource(R.string.logs_stat_tokens),
                            value = "${state.serverMetrics.totalCompletionTokens}",
                            modifier = Modifier.weight(1f),
                        )
                        StatMiniBox(
                            label = stringResource(R.string.logs_stat_kv_reused),
                            value = "${state.serverMetrics.totalKvReusedTokens}",
                            modifier = Modifier.weight(1f),
                        )
                        StatMiniBox(
                            label = stringResource(R.string.logs_stat_peak),
                            value = String.format(Locale.US, "%.1f", state.serverMetrics.peakTokensPerSecond),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 2. Filter Chips
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                filters.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = filterIndex == idx,
                        onClick = { filterIndex = idx },
                        label = { Text(label) },
                    )
                }
            }
        }

        // 3. Log Stream or Empty State
        if (filtered.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(MaterialShapes.SoftBurst.toShape())
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.logs_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.logs_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(filtered, key = { "${it.id}_${it.timestampMs}" }) { entry ->
                RequestLogCard(entry)
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun StatMiniBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = PocketMonoStyle,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RequestLogCard(entry: ApiRequestLog) {
    val statusColor = when {
        entry.statusCode in 200..299 -> PocketColors.Emerald
        entry.statusCode in 400..499 -> Color(0xFFF59E0B)
        else -> MaterialTheme.colorScheme.error
    }
    val timeText = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(entry.timestampMs))

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = statusColor.copy(alpha = 0.2f),
                    ) {
                        Text(
                            text = "${entry.statusCode}",
                            style = PocketMonoStyle,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = "${entry.method} ${entry.path}",
                        style = PocketMonoStyle,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = timeText,
                    style = PocketMonoStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!entry.model.isNullOrBlank()) LogPill(entry.model!!)
                LogPill("${entry.latencyMs} ms")
                if (entry.promptTokens > 0 || entry.completionTokens > 0) {
                    LogPill("in:${entry.promptTokens} / out:${entry.completionTokens}")
                }
                if (entry.tokensPerSecond > 0.0) {
                    LogPill(String.format(Locale.US, "%.1f tok/s", entry.tokensPerSecond))
                }
                if (entry.kvReusedTokens > 0) {
                    LogPill(stringResource(R.string.logs_pill_kv_reused, entry.kvReusedTokens))
                }
                if (entry.isStreaming) {
                    LogPill("STREAM")
                }
                LogPill(entry.clientIp)
            }

            if (!entry.errorMessage.isNullOrBlank()) {
                Text(
                    text = entry.errorMessage!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun LogPill(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
