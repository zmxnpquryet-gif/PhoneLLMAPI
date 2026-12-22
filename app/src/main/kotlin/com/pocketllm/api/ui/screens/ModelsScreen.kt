@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.pocketllm.api.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Eject
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.R
import com.pocketllm.api.data.CatalogModel
import com.pocketllm.api.data.DownloadProgress
import com.pocketllm.api.data.ModelCatalog
import com.pocketllm.api.data.ModelTier
import com.pocketllm.api.engine.KvCacheType
import com.pocketllm.api.engine.ModelDescriptor
import com.pocketllm.api.engine.RamBudgetAdvisor
import com.pocketllm.api.ui.ModelsUiState
import com.pocketllm.api.ui.components.ExpressiveSectionHeader
import com.pocketllm.api.ui.components.ExpressiveStatusBadge
import com.pocketllm.api.ui.components.ExpressiveWavyDownloadBar
import com.pocketllm.api.ui.components.PocketPageHeader
import com.pocketllm.api.ui.components.PocketTabs
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.util.Locale

@Composable
fun ModelsScreen(
    state: ModelsUiState,
    onLoadModel: (String) -> Unit,
    onUnloadModel: () -> Unit,
    onDownloadCatalog: (CatalogModel) -> Unit,
    onPauseDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onImportGguf: () -> Unit,
    onDeleteModel: (String) -> Unit,
) {
    var selectedTier by rememberSaveable { mutableStateOf<ModelTier?>(null) }
    val (installed, diagnostics) = remember(state.installedModels) {
        state.installedModels.partition { !it.isBuiltInDiagnostic }
    }
    val installedIds = remember(installed) { installed.associate { it.id.lowercase() to it.id } }
    val catalog = remember(selectedTier) {
        selectedTier?.let { tier -> ModelCatalog.models.filter { it.tier == tier } } ?: ModelCatalog.models
    }
    val availableRam = state.deviceHealth.availableRamBytes.takeIf { it > 0L } ?: (4L * 1024 * 1024 * 1024)
    val ramGb = availableRam / (1024.0 * 1024.0 * 1024.0)
    val loadedId = state.loadedModel?.descriptor?.id
    val loadingId = state.settings.selectedModelId.takeIf { state.isModelLoading }
    val contextLength = state.settings.contextLength
    val kvCacheType = state.settings.kvCacheType
    val downloads = rememberUpdatedState(state.downloads)

    LazyVerticalGrid(
        columns = GridCells.Adaptive(324.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "hub", span = { GridItemSpan(maxLineSpan) }) {
            PocketPageHeader(
                title = stringResource(R.string.models_hub_title),
                subtitle = stringResource(R.string.models_hub_subtitle, installed.size, ramGb),
                trailing = if (installed.isEmpty()) null else {
                    {
                        FilledIconButton(onClick = onImportGguf) {
                            Icon(Icons.Rounded.FileUpload, stringResource(R.string.models_btn_import))
                        }
                    }
                },
            )
        }

        if (installed.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                EmptyLibrary(onImportGguf)
            }
        } else {
            item(key = "library", span = { GridItemSpan(maxLineSpan) }) {
                ExpressiveSectionHeader(
                    title = stringResource(R.string.models_installed_title),
                    subtitle = stringResource(R.string.models_installed_subtitle),
                )
            }
            // A downloaded model also appears in the catalog with the same Ollama tag.
            items(installed, key = { "installed:${it.id}" }, contentType = { "installed" }) { model ->
                InstalledModelCard(
                    model = model,
                    isLoaded = loadedId == model.id,
                    isLoading = loadingId == model.id,
                    kvCacheType = kvCacheType,
                    contextLength = contextLength,
                    availableRamBytes = availableRam,
                    onLoad = { onLoadModel(model.id) },
                    onUnload = onUnloadModel,
                    onDelete = { onDeleteModel(model.id) },
                )
            }
        }

        item(key = "catalog", span = { GridItemSpan(maxLineSpan) }) {
            ExpressiveSectionHeader(
                title = stringResource(R.string.models_catalog_title),
                subtitle = stringResource(R.string.models_catalog_subtitle),
            )
        }
        item(key = "tiers", span = { GridItemSpan(maxLineSpan) }) {
            CatalogFilters(selectedTier, onSelect = { selectedTier = it })
        }

        items(catalog, key = { "catalog:${it.ollamaTag}" }, contentType = { "catalog" }) { item ->
            val tag = item.ollamaTag
            val installedId = installedIds[tag.lowercase()]
            CatalogModelCard(
                item = item,
                ramTight = item.minRamGb > ramGb * 1.15,
            ) {
                if (installedId != null) {
                    InstalledCatalogActions(
                        isLoaded = loadedId == installedId,
                        isLoading = loadingId == installedId,
                        onLoad = { onLoadModel(installedId) },
                        onUnload = onUnloadModel,
                    )
                } else {
                    // Read the current map here so a download only invalidates its own controls.
                    val progress by remember(tag) { derivedStateOf { downloads.value[tag] } }
                    CatalogDownload(
                        progress = progress,
                        approxBytes = item.approxBytes,
                        onDownload = { onDownloadCatalog(item) },
                        onPause = { onPauseDownload(tag) },
                        onCancel = { onCancelDownload(tag) },
                    )
                }
            }
        }

        diagnostics.firstOrNull()?.let { model ->
            item(key = "diagnostics", span = { GridItemSpan(maxLineSpan) }) {
                ExpressiveSectionHeader(
                    title = stringResource(R.string.models_dev_section_title),
                    subtitle = stringResource(R.string.models_dev_section_subtitle),
                )
            }
            item(key = "diagnostic:${model.id}", contentType = "installed") {
                InstalledModelCard(
                    model = model,
                    isLoaded = loadedId == model.id,
                    isLoading = loadingId == model.id,
                    kvCacheType = kvCacheType,
                    contextLength = contextLength,
                    availableRamBytes = availableRam,
                    onLoad = { onLoadModel(model.id) },
                    onUnload = onUnloadModel,
                )
            }
        }
    }
}

@Composable
private fun EmptyLibrary(onImportGguf: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                text = stringResource(R.string.models_installed_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onImportGguf, shapes = ButtonDefaults.shapes()) {
                ActionLabel(Icons.Rounded.FileUpload, stringResource(R.string.models_btn_import))
            }
        }
    }
}

@Composable
private fun CatalogFilters(selected: ModelTier?, onSelect: (ModelTier?) -> Unit) {
    val all = stringResource(R.string.models_filter_all, ModelCatalog.models.size)
    val tiers = ModelTier.entries
    PocketTabs(
        tabs = listOf(all) + tiers.map { stringResource(it.labelRes()) },
        selectedIndex = selected?.let { it.ordinal + 1 } ?: 0,
        onSelect = { index -> onSelect(tiers.getOrNull(index - 1)) },
        minTabWidth = 128.dp,
    )
}

@Composable
private fun InstalledModelCard(
    model: ModelDescriptor,
    isLoaded: Boolean,
    isLoading: Boolean,
    kvCacheType: KvCacheType,
    contextLength: Int,
    availableRamBytes: Long,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isLoaded) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ModelHeading(model.displayName, model.id) {
                if (isLoaded) {
                    ExpressiveStatusBadge(
                        label = stringResource(R.string.state_loaded),
                        isActive = true,
                        activeColor = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (model.isBuiltInDiagnostic) {
                    ModelTag(stringResource(R.string.models_tag_diagnostic))
                } else {
                    ModelTag(remember(model.sizeBytes) { formatBytes(model.sizeBytes) })
                }
                ModelTag(model.quantization)
                if (model.supportsThinking) ModelTag(stringResource(R.string.playground_chip_thinking))
                if (model.isEmbedding) ModelTag(stringResource(R.string.models_tier_embedding))
                if (model.isDecisionModel) ModelTag(stringResource(R.string.models_tier_system_one))
            }

            if (!model.isBuiltInDiagnostic) {
                val estimate = remember(model.sizeBytes, contextLength, kvCacheType, availableRamBytes) {
                    RamBudgetAdvisor.estimateBytes(
                        modelSizeBytes = model.sizeBytes,
                        contextLength = contextLength,
                        kvCacheType = kvCacheType,
                        availableRamBytes = availableRamBytes,
                    )
                }
                if (!estimate.fitsComfortably) {
                    ModelWarning(
                        stringResource(
                            R.string.models_installed_ram_warning,
                            (estimate.totalEstimatedBytes / (1024L * 1024L)).toInt(),
                            (availableRamBytes / (1024L * 1024L)).toInt(),
                        ),
                    )
                }
            }

            if (isLoading) {
                ExpressiveWavyDownloadBar(progress = null, label = stringResource(R.string.dashboard_model_loading))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = if (isLoaded) onUnload else onLoad,
                    enabled = !isLoading,
                    modifier = Modifier.weight(1f),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    if (isLoaded) {
                        ActionLabel(Icons.Rounded.Eject, stringResource(R.string.models_btn_unload))
                    } else {
                        ActionLabel(Icons.Rounded.PlayArrow, stringResource(R.string.models_btn_load))
                    }
                }
                if (onDelete != null) {
                    IconButton(onClick = onDelete, enabled = !isLoading) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "${stringResource(R.string.cd_delete_model)} · ${model.displayName}",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogModelCard(item: CatalogModel, ramTight: Boolean, actions: @Composable () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ModelHeading(item.displayName, "${item.ollamaTag} · ${item.repoId}") {
                ModelTag(stringResource(item.tier.labelRes()), highlighted = true)
            }
            Text(
                text = catalogDescriptionRes(item.ollamaTag)?.let { stringResource(it) } ?: item.descriptionKo,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ModelTag("${item.paramSize} · ${item.quantization}")
                ModelTag(stringResource(R.string.models_tag_rec_ram, item.minRamGb))
                if (item.supportsThinking) ModelTag(stringResource(R.string.playground_chip_thinking))
            }
            if (ramTight) ModelWarning(stringResource(R.string.models_ram_tight_warning))
            actions()
        }
    }
}

@Composable
private fun ModelHeading(title: String, id: String, badge: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 8.dp).semantics { heading() },
            )
            badge()
        }
        Text(
            text = id,
            style = PocketMonoStyle,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ModelTag(text: String, highlighted: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = if (highlighted) colors.secondaryContainer else colors.surfaceContainer,
        contentColor = if (highlighted) colors.onSecondaryContainer else colors.onSurfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ModelWarning(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun InstalledCatalogActions(
    isLoaded: Boolean,
    isLoading: Boolean,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
) {
    if (isLoading) {
        ExpressiveWavyDownloadBar(progress = null, label = stringResource(R.string.dashboard_model_loading))
        return
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(end = 8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(if (isLoaded) R.string.state_loaded else R.string.models_status_installed),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        FilledTonalButton(onClick = if (isLoaded) onUnload else onLoad, shapes = ButtonDefaults.shapes()) {
            Text(stringResource(if (isLoaded) R.string.models_btn_unload else R.string.models_btn_load_short))
        }
    }
}

@Composable
private fun CatalogDownload(
    progress: DownloadProgress?,
    approxBytes: Long,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
) {
    val total = progress?.totalBytes?.takeIf { it > 0L } ?: approxBytes
    val size = remember(total) { formatBytes(total) }
    when {
        progress == null || progress.status == "completed" -> {
            FilledTonalButton(
                onClick = onDownload,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                ActionLabel(Icons.Rounded.Download, stringResource(R.string.models_btn_download, size))
            }
        }

        progress.status == "downloading" || progress.status == "verifying" -> {
            val verifying = progress.status == "verifying"
            val label = if (verifying) {
                stringResource(R.string.models_download_verifying)
            } else {
                remember(progress.downloadedBytes, progress.bytesPerSec, size) {
                    String.format(
                        Locale.US,
                        "%s / %s (%.1f MB/s)",
                        formatBytes(progress.downloadedBytes),
                        size,
                        progress.bytesPerSec / (1024.0 * 1024.0),
                    )
                }
            }
            ExpressiveWavyDownloadBar(
                progress = progress.fraction.takeIf { !verifying && progress.totalBytes > 0L },
                label = label,
            )
            DownloadControls(Icons.Rounded.Pause, R.string.action_pause, onPause, onCancel)
        }

        progress.status == "paused" || progress.status == "cancelled" -> {
            val paused = stringResource(R.string.models_download_paused, formatBytes(progress.downloadedBytes), size)
            Text(
                text = if (progress.totalBytes > 0) "$paused · ${(progress.fraction * 100f).toInt()}%" else paused,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
            DownloadControls(Icons.Rounded.PlayArrow, R.string.action_resume, onDownload, onCancel)
        }

        else -> {
            val error = progress.error ?: stringResource(R.string.models_download_failed_default)
            ModelWarning(stringResource(R.string.models_download_failed, error))
            DownloadControls(Icons.Rounded.Download, R.string.action_retry, onDownload, onCancel)
        }
    }
}

@Composable
private fun DownloadControls(
    icon: ImageVector,
    @StringRes label: Int,
    onAction: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onAction,
            modifier = Modifier.weight(1f),
            shapes = ButtonDefaults.shapes(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            ActionLabel(icon, stringResource(label))
        }
        TextButton(
            onClick = onCancel,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
            Text(stringResource(R.string.action_cancel))
        }
    }
}

@Composable
private fun ActionLabel(icon: ImageVector, label: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text(label, textAlign = TextAlign.Center)
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1.0) {
        String.format(Locale.US, "%.2f GB", gb)
    } else {
        val mb = bytes / (1024.0 * 1024.0)
        String.format(Locale.US, "%.0f MB", mb)
    }
}

@StringRes
private fun ModelTier.labelRes(): Int = when (this) {
    ModelTier.ULTRA_LIGHT -> R.string.models_tier_ultra_light
    ModelTier.SWEET_SPOT -> R.string.models_tier_sweet_spot
    ModelTier.FLAGSHIP -> R.string.models_tier_flagship
    ModelTier.SYSTEM_ONE -> R.string.models_tier_system_one
    ModelTier.EMBEDDING -> R.string.models_tier_embedding
}

@StringRes
private fun catalogDescriptionRes(ollamaTag: String): Int? = when (ollamaTag) {
    "qwen3.5:4b" -> R.string.catalog_desc_qwen35_4b
    "gemma4:e2b" -> R.string.catalog_desc_gemma4_e2b
    "gemma4:e4b" -> R.string.catalog_desc_gemma4_e4b
    "qwen3.5:9b" -> R.string.catalog_desc_qwen35_9b
    "qwen3.5:2b" -> R.string.catalog_desc_qwen35_2b
    "lfm3:1.7b" -> R.string.catalog_desc_lfm3_17b
    "ministral-3:3b" -> R.string.catalog_desc_ministral3_3b
    "granite4.2:3b" -> R.string.catalog_desc_granite42_3b
    "exaone4:1.2b" -> R.string.catalog_desc_exaone4_12b
    "qwen3.5:0.8b" -> R.string.catalog_desc_qwen35_08b
    "d1:3b" -> R.string.catalog_desc_d1_3b
    "julia-1" -> R.string.catalog_desc_julia_1
    "vllm-d3-lite" -> R.string.catalog_desc_vllm_d3_lite
    "laya" -> R.string.catalog_desc_laya
    "lev:4b" -> R.string.catalog_desc_lev_4b
    "embeddinggemma2" -> R.string.catalog_desc_embeddinggemma2
    "qwen3-embedding:0.6b" -> R.string.catalog_desc_qwen3_embedding_06b
    else -> null
}
