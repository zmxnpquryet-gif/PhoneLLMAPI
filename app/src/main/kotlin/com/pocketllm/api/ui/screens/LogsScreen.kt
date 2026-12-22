package com.pocketllm.api.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pocketllm.api.R
import com.pocketllm.api.server.ApiRequestLog
import com.pocketllm.api.server.ServerLiveMetrics
import com.pocketllm.api.ui.LogsUiState
import com.pocketllm.api.ui.components.PocketPageHeader
import com.pocketllm.api.ui.components.PocketTabs
import com.pocketllm.api.ui.theme.PocketMetricStyle
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun LogsScreen(
    state: LogsUiState,
    onClearLogs: () -> Unit,
) {
    var filterIndex by rememberSaveable { mutableIntStateOf(0) }
    val logs = state.requestLogs
    val filtered = remember(logs, filterIndex) {
        when (filterIndex) {
            1 -> logs.filter { it.path.startsWith("/api/") }
            2 -> logs.filter { it.path.startsWith("/v1/") }
            3 -> logs.filter { it.isStreaming }
            4 -> logs.filter { it.statusCode >= 400 || it.errorMessage != null }
            else -> logs
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        item(key = "summary") {
            Column(
                modifier = Modifier.padding(bottom = 9.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val scheduler = state.schedulerSnapshot
                PocketPageHeader(
                    title = stringResource(R.string.logs_title),
                    subtitle = stringResource(
                        R.string.logs_subtitle,
                        scheduler.activeCount,
                        scheduler.queuedCount,
                        scheduler.totalRejected,
                    ),
                ) {
                    FilledTonalIconButton(onClick = onClearLogs, enabled = logs.isNotEmpty()) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = stringResource(R.string.action_clear))
                    }
                }
                RequestStats(state.serverMetrics)
                RequestFilters(filterIndex, onSelect = { filterIndex = it })
            }
        }
        if (filtered.isEmpty()) {
            item(key = "empty") {
                EmptyLogs(hasOtherLogs = logs.isNotEmpty(), onShowAll = { filterIndex = 0 })
            }
        } else {
            itemsIndexed(filtered, key = { _, entry -> entry.id }, contentType = { _, _ -> "log" }) { index, entry ->
                RequestLogRow(entry, first = index == 0, last = index == filtered.lastIndex)
            }
        }
    }
}

@Composable
private fun RequestFilters(selected: Int, onSelect: (Int) -> Unit) {
    PocketTabs(
        tabs = listOf(
            stringResource(R.string.logs_filter_all),
            stringResource(R.string.logs_filter_ollama),
            stringResource(R.string.logs_filter_openai),
            stringResource(R.string.logs_filter_streaming),
            stringResource(R.string.logs_filter_errors),
        ),
        selectedIndex = selected,
        onSelect = onSelect,
        minTabWidth = 120.dp,
    )
}

@Composable
private fun RequestStats(metrics: ServerLiveMetrics) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
            val scale = LocalDensity.current.fontScale
            val columns = when {
                maxWidth >= 460.dp * scale -> 4
                maxWidth >= 216.dp * scale -> 2
                else -> 1
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = columns,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Stat(stringResource(R.string.logs_stat_total), metrics.totalRequests.toString(), Modifier.weight(1f))
                Stat(stringResource(R.string.logs_stat_tokens), metrics.totalCompletionTokens.toString(), Modifier.weight(1f))
                Stat(stringResource(R.string.logs_stat_kv_reused), metrics.totalKvReusedTokens.toString(), Modifier.weight(1f))
                val peak = remember(metrics.peakTokensPerSecond) {
                    String.format(Locale.US, "%.1f", metrics.peakTokensPerSecond)
                }
                Stat(stringResource(R.string.logs_stat_peak), peak, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = PocketMetricStyle, color = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmptyLogs(hasOtherLogs: Boolean, onShowAll: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val shape = MaterialShapes.SoftBurst.toShape()
            Box(
                modifier = Modifier.size(64.dp).background(MaterialTheme.colorScheme.secondaryContainer, shape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Terminal,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(30.dp),
                )
            }
            Text(
                text = stringResource(R.string.logs_empty_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            if (hasOtherLogs) {
                FilledTonalButton(onClick = onShowAll) {
                    Text(stringResource(R.string.logs_filter_all))
                }
            } else {
                Text(
                    text = stringResource(R.string.logs_empty_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun RequestLogRow(entry: ApiRequestLog, first: Boolean, last: Boolean) {
    val colors = MaterialTheme.colorScheme
    val statusColor = logStatusColor(entry.statusCode)
    val shape = remember(first, last) {
        val top = if (first) 24.dp else 6.dp
        val bottom = if (last) 24.dp else 6.dp
        RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerLowest, shape)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = entry.statusCode.toString(),
                    style = PocketMonoStyle,
                    fontWeight = FontWeight.Bold,
                    color = statusColor,
                    modifier = Modifier.background(statusColor.copy(alpha = 0.10f), MaterialTheme.shapes.extraSmall)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Text(
                    text = "${entry.method} ${entry.path}",
                    style = PocketMonoStyle,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = logTimestamp(entry.timestampMs),
                style = PocketMonoStyle,
                color = colors.onSurfaceVariant,
            )
        }

        val kv = if (entry.kvReusedTokens > 0) stringResource(R.string.logs_pill_kv_reused, entry.kvReusedTokens) else null
        val stream = if (entry.isStreaming) stringResource(R.string.logs_filter_streaming) else null
        val details = remember(entry, kv, stream) {
            buildList<String> {
                entry.model?.takeIf { it.isNotBlank() }?.let { add(it) }
                add("${entry.latencyMs} ms")
                if (entry.promptTokens > 0 || entry.completionTokens > 0) {
                    add("in ${entry.promptTokens} / out ${entry.completionTokens}")
                }
                if (entry.tokensPerSecond > 0.0) {
                    add(String.format(Locale.US, "%.1f tok/s", entry.tokensPerSecond))
                }
                if (kv != null) add(kv)
                if (stream != null) add(stream)
                add(entry.clientIp)
            }.joinToString(" · ")
        }
        Text(details, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        entry.errorMessage?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
    }
}

private val LogTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

@Composable
internal fun logTimestamp(timestampMs: Long): String {
    val zone = ZoneId.systemDefault()
    return remember(timestampMs, zone) {
        LogTimeFormatter.format(Instant.ofEpochMilli(timestampMs).atZone(zone))
    }
}

@Composable
internal fun logStatusColor(statusCode: Int): Color {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surfaceContainerLowest.luminance() < 0.5f
    return when (statusCode) {
        in 200..299 -> if (dark) Color(0xFF7DE6BB) else Color(0xFF00583B)
        in 400..499 -> if (dark) Color(0xFFFFD38A) else Color(0xFF794000)
        in 500..599 -> colors.error
        else -> colors.primary
    }
}
