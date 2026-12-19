package com.pocketllm.api.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.pocketllm.api.ui.PlaygroundMessage
import com.pocketllm.api.ui.PocketLlmUiState
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlaygroundScreen(
    state: PocketLlmUiState,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onUpdateOptions: (systemPrompt: String?, thinkEnabled: Boolean?, jsonMode: Boolean?, thinkingBudget: Int?) -> Unit,
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var showSystemEditor by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(state.playgroundMessages.size) {
        if (state.playgroundMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.playgroundMessages.lastIndex)
        }
    }

    val isHttpLive = state.serverState is ServerState.Running
    val rawTargetModel = state.loadedModel?.descriptor?.id ?: state.settings.selectedModelId
    val targetModelLabel = if (rawTargetModel == "pocketllm-diagnostic:latest") {
        stringResource(R.string.playground_diagnostic_label)
    } else {
        rawTargetModel
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Compact Header & Mode Controls
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.playground_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = "${
                                stringResource(
                                    if (isHttpLive) {
                                        R.string.playground_mode_http
                                    } else {
                                        R.string.playground_mode_direct
                                    },
                                )
                            } · $targetModelLabel",
                            style = PocketMonoStyle,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onClear, enabled = state.playgroundMessages.isNotEmpty()) {
                        Icon(
                            Icons.Rounded.DeleteSweep,
                            contentDescription = stringResource(R.string.cd_clear_chat),
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = state.playgroundThinkEnabled,
                        onClick = { onUpdateOptions(null, !state.playgroundThinkEnabled, null, null) },
                        leadingIcon = { Icon(Icons.Rounded.Psychology, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(stringResource(R.string.playground_chip_thinking)) },
                    )
                    FilterChip(
                        selected = state.playgroundJsonMode,
                        onClick = { onUpdateOptions(null, null, !state.playgroundJsonMode, null) },
                        leadingIcon = { Icon(Icons.Rounded.DataObject, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(stringResource(R.string.playground_chip_json)) },
                    )
                    FilterChip(
                        selected = showSystemEditor,
                        onClick = { showSystemEditor = !showSystemEditor },
                        leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(stringResource(R.string.playground_chip_system)) },
                    )
                }

                AnimatedVisibility(visible = state.playgroundThinkEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val budgets = listOf(
                            256 to stringResource(R.string.thinking_effort_low),
                            1024 to stringResource(R.string.thinking_effort_medium),
                            4096 to stringResource(R.string.thinking_effort_high),
                            -1 to stringResource(R.string.thinking_effort_max),
                        )
                        budgets.forEach { (budget, label) ->
                            FilterChip(
                                selected = state.playgroundThinkingBudget == budget,
                                onClick = { onUpdateOptions(null, true, null, budget) },
                                label = { Text(label) },
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = showSystemEditor) {
                    OutlinedTextField(
                        value = state.playgroundSystemPrompt,
                        onValueChange = { onUpdateOptions(it, null, null, null) },
                        label = { Text(stringResource(R.string.playground_system_label)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(16.dp),
                    )
                }
            }
        }

        // 2. Message Stream or Quick-Start Empty State
        if (state.playgroundMessages.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(MaterialShapes.Clover4Leaf.toShape())
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Forum,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.playground_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.playground_empty_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val quickPrompts = listOf(
                        stringResource(R.string.playground_sample_1),
                        stringResource(R.string.playground_sample_2),
                        stringResource(R.string.playground_sample_3),
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        quickPrompts.forEach { sample ->
                            SuggestionChip(
                                onClick = { onSend(sample) },
                                label = { Text(sample, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                shape = CircleShape,
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.playgroundMessages, key = { it.id }) { msg ->
                    ChatMessageBubble(msg)
                }
            }
        }

        // 3. Bottom Composer Dock
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 2.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text(stringResource(R.string.playground_input_hint)) },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    shape = RoundedCornerShape(22.dp),
                )
                FilledIconButton(
                    onClick = {
                        if (state.playgroundGenerating) {
                            onStop()
                        } else if (inputText.isNotBlank()) {
                            val toSend = inputText.trim()
                            inputText = ""
                            onSend(toSend)
                        }
                    },
                    modifier = Modifier.size(50.dp),
                    shape = CircleShape,
                    colors = if (state.playgroundGenerating) {
                        IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    } else {
                        IconButtonDefaults.filledIconButtonColors()
                    },
                ) {
                    Icon(
                        imageVector = if (state.playgroundGenerating) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                        contentDescription = stringResource(
                            if (state.playgroundGenerating) R.string.action_stop else R.string.action_send,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(msg: PlaygroundMessage) {
    val isUser = msg.role == "user"
    var thinkingExpanded by remember(msg.id) { mutableStateOf(true) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = if (isUser) {
                RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp)
            } else {
                RoundedCornerShape(24.dp, 24.dp, 24.dp, 6.dp)
            },
            color = if (isUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            contentColor = if (isUser) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.fillMaxWidth(0.92f),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isUser && msg.thinking.isNotBlank()) {
                    Surface(
                        onClick = { thinkingExpanded = !thinkingExpanded },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.playground_thinking_header),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                                Icon(
                                    imageVector = if (thinkingExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            AnimatedVisibility(visible = thinkingExpanded) {
                                Text(
                                    text = msg.thinking,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                }

                SelectionContainer {
                    Text(
                        text = msg.content.ifEmpty { if (msg.isStreaming) "..." else "" },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                if (msg.isStreaming) {
                    LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else if (!isUser && (msg.tokensPerSecond > 0.0 || msg.latencyMs > 0L)) {
                    Text(
                        text = String.format(
                            Locale.US,
                            "%.1f tok/s · %d ms",
                            msg.tokensPerSecond,
                            msg.latencyMs,
                        ),
                        style = PocketMonoStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
