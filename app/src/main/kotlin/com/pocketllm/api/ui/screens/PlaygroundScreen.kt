package com.pocketllm.api.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.R
import com.pocketllm.api.ui.PlaygroundMessage
import com.pocketllm.api.ui.PlaygroundUiState
import com.pocketllm.api.ui.components.PocketPageHeader
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.util.Locale

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PlaygroundScreen(
    state: PlaygroundUiState,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onUpdateOptions: (systemPrompt: String?, thinkEnabled: Boolean?, jsonMode: Boolean?, thinkingBudget: Int?) -> Unit,
) {
    var showSystemEditor by rememberSaveable { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    val compact = LocalConfiguration.current.screenHeightDp < 480 || imeVisible

    if (showSystemEditor) {
        ModalBottomSheet(onDismissRequest = { showSystemEditor = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = state.systemPrompt,
                    onValueChange = { onUpdateOptions(it, null, null, null) },
                    label = { Text(stringResource(R.string.playground_system_label)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 8,
                    shape = MaterialTheme.shapes.medium,
                )
                Button(onClick = { showSystemEditor = false }, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, top = if (compact) 4.dp else 20.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!imeVisible) {
            ChatHeader(
                httpLive = state.httpLive,
                model = state.targetModelId,
                canClear = state.messages.isNotEmpty(),
                compact = compact,
                onClear = onClear,
            )
            GenerationControls(
                thinkEnabled = state.thinkEnabled,
                thinkingBudget = state.thinkingBudget,
                jsonMode = state.jsonMode,
                hasPrompt = state.systemPrompt.isNotBlank(),
                onEditSystem = { showSystemEditor = true },
                onUpdate = onUpdateOptions,
            )
        }

        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (state.messages.isEmpty()) {
                PromptSuggestions(onSend)
            } else {
                Conversation(state.messages)
            }
        }
        Composer(state.generating, onSend, onStop)
    }
}

@Composable
private fun ChatHeader(httpLive: Boolean, model: String, canClear: Boolean, compact: Boolean, onClear: () -> Unit) {
    val modelName = if (model == "pocketllm-diagnostic:latest") {
        stringResource(R.string.playground_diagnostic_label)
    } else {
        model
    }
    val mode = stringResource(if (httpLive) R.string.playground_mode_http else R.string.playground_mode_direct)
    val clear: @Composable () -> Unit = {
        FilledTonalIconButton(onClick = onClear, enabled = canClear) {
            Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.cd_clear_chat))
        }
    }
    if (compact) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$mode · $modelName",
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            clear()
        }
    } else {
        PocketPageHeader(
            title = stringResource(R.string.playground_title),
            subtitle = "$mode · $modelName",
            trailing = clear,
        )
    }
}

@Composable
private fun GenerationControls(
    thinkEnabled: Boolean,
    thinkingBudget: Int,
    jsonMode: Boolean,
    hasPrompt: Boolean,
    onEditSystem: () -> Unit,
    onUpdate: (String?, Boolean?, Boolean?, Int?) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ModeChip(Icons.Rounded.Psychology, stringResource(R.string.playground_chip_thinking), thinkEnabled) {
            onUpdate(null, !thinkEnabled, null, null)
        }
        ModeChip(Icons.Rounded.DataObject, stringResource(R.string.playground_chip_json), jsonMode) {
            onUpdate(null, null, !jsonMode, null)
        }
        ModeChip(Icons.Rounded.Tune, stringResource(R.string.playground_chip_system), hasPrompt, onEditSystem)
    }
    AnimatedVisibility(visible = thinkEnabled) {
        val budgets = listOf(
            256 to stringResource(R.string.thinking_effort_low),
            1024 to stringResource(R.string.thinking_effort_medium),
            4096 to stringResource(R.string.thinking_effort_high),
            -1 to stringResource(R.string.thinking_effort_max),
        )
        // A custom budget from Settings need not match one of the four shortcuts.
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            budgets.forEach { (budget, label) ->
                FilterChip(
                    selected = thinkingBudget == budget,
                    onClick = { onUpdate(null, true, null, budget) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    shape = CircleShape,
                )
            }
        }
    }
}

@Composable
private fun ModeChip(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        border = null,
        shape = if (selected) CircleShape else MaterialTheme.shapes.small,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surfaceContainerLowest,
            selectedContainerColor = colors.primary,
            selectedLabelColor = colors.onPrimary,
            selectedLeadingIconColor = colors.onPrimary,
        ),
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PromptSuggestions(onSend: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(68.dp).background(colors.primaryContainer, MaterialShapes.Clover4Leaf.toShape()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Forum, null, Modifier.size(30.dp), tint = colors.onPrimaryContainer)
        }
        Text(
            stringResource(R.string.playground_empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.playground_empty_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Column(
            modifier = Modifier.padding(top = 8.dp).clip(MaterialTheme.shapes.large),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(R.string.playground_sample_1, R.string.playground_sample_2, R.string.playground_sample_3).forEach {
                val prompt = stringResource(it)
                Surface(
                    onClick = { onSend(prompt) },
                    color = colors.surfaceContainerLowest,
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(prompt, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Icon(Icons.Rounded.NorthEast, null, Modifier.size(18.dp), tint = colors.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun Conversation(messages: List<PlaygroundMessage>) {
    // Anchoring index zero at the bottom follows a growing reply without a scroll
    // animation per token, while a reader who scrolls up keeps their position.
    val listState = rememberLazyListState()
    val latest = messages.last().id
    var previous by rememberSaveable { mutableStateOf(latest) }
    LaunchedEffect(latest) {
        if (previous != latest) {
            previous = latest
            listState.scrollToItem(0)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 4.dp),
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
    ) {
        items(messages.asReversed(), key = { it.id }, contentType = { it.role }) { msg ->
            ChatMessageBubble(msg)
        }
    }
}

@Composable
private fun Composer(generating: Boolean, onSend: (String) -> Unit, onStop: () -> Unit) {
    val draft = rememberTextFieldState()
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLowest,
    ) {
        Row(
            modifier = Modifier.padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicTextField(
                state = draft,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                decorator = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (draft.text.isEmpty()) {
                            Text(
                                stringResource(R.string.playground_input_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        field()
                    }
                },
            )
            FilledIconButton(
                onClick = {
                    if (generating) {
                        onStop()
                    } else {
                        onSend(draft.text.toString().trim())
                        draft.clearText()
                    }
                },
                enabled = generating || draft.text.isNotBlank(),
                modifier = Modifier.size(48.dp),
                shape = if (generating) MaterialTheme.shapes.small else CircleShape,
                colors = if (generating) {
                    IconButtonDefaults.filledIconButtonColors(containerColor = colors.error, contentColor = colors.onError)
                } else {
                    IconButtonDefaults.filledIconButtonColors()
                },
            ) {
                Icon(
                    imageVector = if (generating) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                    contentDescription = stringResource(if (generating) R.string.action_stop else R.string.action_send),
                )
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(msg: PlaygroundMessage) {
    val isUser = msg.role == "user"
    var thinkingExpanded by rememberSaveable(msg.id) { mutableStateOf(true) }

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
                MaterialTheme.colorScheme.surfaceContainerLowest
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
