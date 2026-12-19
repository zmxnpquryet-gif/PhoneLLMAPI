package com.pocketllm.api.ui.screens

import androidx.annotation.StringRes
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Eject
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketllm.api.R
import com.pocketllm.api.data.CatalogModel
import com.pocketllm.api.data.ModelCatalog
import com.pocketllm.api.data.ModelTier
import com.pocketllm.api.engine.ModelDescriptor
import com.pocketllm.api.engine.RamBudgetAdvisor
import com.pocketllm.api.ui.PocketLlmUiState
import com.pocketllm.api.ui.components.ExpressiveSectionHeader
import com.pocketllm.api.ui.components.ExpressiveStatusBadge
import com.pocketllm.api.ui.components.ExpressiveWavyDownloadBar
import com.pocketllm.api.ui.theme.PocketColors
import com.pocketllm.api.ui.theme.PocketMonoStyle
import java.util.Locale

@Composable
fun ModelsScreen(
    state: PocketLlmUiState,
    onLoadModel: (String) -> Unit,
    onUnloadModel: () -> Unit,
    onDownloadCatalog: (CatalogModel) -> Unit,
    onPauseDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onImportGguf: () -> Unit,
    onDeleteModel: (String) -> Unit,
) {
    var selectedTierName by rememberSaveable { mutableStateOf("ALL") }
    val realInstalledModels = state.installedModels.filterNot { it.isBuiltInDiagnostic }
    val diagnosticModel = state.installedModels.firstOrNull { it.isBuiltInDiagnostic }
    val installedIds = realInstalledModels.map { it.id.lowercase() }.toSet()
    val filteredCatalog = if (selectedTierName == "ALL") {
        ModelCatalog.models
    } else {
        ModelCatalog.models.filter { it.tier.name == selectedTierName }
    }
    val availRamBytes = state.deviceHealth.availableRamBytes.takeIf { it > 0L } ?: (4L * 1024 * 1024 * 1024)
    val availRamGb = availRamBytes / (1024.0 * 1024.0 * 1024.0)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Header + Local SAF Import Banner
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.models_hub_title),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Black,
                            )
                            Text(
                                text = stringResource(
                                    R.string.models_hub_subtitle,
                                    realInstalledModels.size,
                                    availRamGb,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                        )
                    }

                    Button(
                        onClick = onImportGguf,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.models_btn_import), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 2. Installed Models
        item {
            ExpressiveSectionHeader(
                title = stringResource(R.string.models_installed_title),
                subtitle = stringResource(R.string.models_installed_subtitle),
            )
        }

        if (realInstalledModels.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Text(
                        text = stringResource(R.string.models_installed_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(realInstalledModels, key = { it.id }) { model ->
                InstalledModelCard(
                    model = model,
                    isLoaded = state.loadedModel?.descriptor?.id == model.id,
                    isLoading = state.isModelLoading && state.settings.selectedModelId == model.id,
                    kvCacheType = state.settings.kvCacheType,
                    contextLength = state.settings.contextLength,
                    availableRamBytes = availRamBytes,
                    onLoad = { onLoadModel(model.id) },
                    onUnload = onUnloadModel,
                    onDelete = { onDeleteModel(model.id) },
                )
            }
        }

        // 3. 2026 Verified Hugging Face Catalog
        item {
            Spacer(Modifier.height(4.dp))
            ExpressiveSectionHeader(
                title = stringResource(R.string.models_catalog_title),
                subtitle = stringResource(R.string.models_catalog_subtitle),
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedTierName == "ALL",
                    onClick = { selectedTierName = "ALL" },
                    label = { Text(stringResource(R.string.models_filter_all, ModelCatalog.models.size)) },
                )
                ModelTier.entries.forEach { tier ->
                    FilterChip(
                        selected = selectedTierName == tier.name,
                        onClick = { selectedTierName = tier.name },
                        label = { Text(stringResource(tier.labelRes())) },
                    )
                }
            }
        }

        items(filteredCatalog, key = { it.ollamaTag }) { item ->
            val download = state.downloads[item.ollamaTag]
            val alreadyInstalled = installedIds.contains(item.ollamaTag.lowercase())
            CatalogModelCard(
                item = item,
                isInstalled = alreadyInstalled,
                downloadProgress = download,
                availableRamGb = availRamGb,
                onDownload = { onDownloadCatalog(item) },
                onPause = { onPauseDownload(item.ollamaTag) },
                onCancel = { onCancelDownload(item.ollamaTag) },
                onLoad = { onLoadModel(item.ollamaTag) },
            )
        }

        if (diagnosticModel != null) {
            item {
                Spacer(Modifier.height(4.dp))
                ExpressiveSectionHeader(
                    title = stringResource(R.string.models_dev_section_title),
                    subtitle = stringResource(R.string.models_dev_section_subtitle),
                )
            }
            item(key = diagnosticModel.id) {
                InstalledModelCard(
                    model = diagnosticModel,
                    isLoaded = state.loadedModel?.descriptor?.id == diagnosticModel.id,
                    isLoading = state.isModelLoading && state.settings.selectedModelId == diagnosticModel.id,
                    kvCacheType = state.settings.kvCacheType,
                    contextLength = state.settings.contextLength,
                    availableRamBytes = availRamBytes,
                    onLoad = { onLoadModel(diagnosticModel.id) },
                    onUnload = onUnloadModel,
                    onDelete = { onDeleteModel(diagnosticModel.id) },
                )
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun InstalledModelCard(
    model: ModelDescriptor,
    isLoaded: Boolean,
    isLoading: Boolean,
    kvCacheType: com.pocketllm.api.engine.KvCacheType,
    contextLength: Int,
    availableRamBytes: Long,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onDelete: () -> Unit,
) {
    val estimate = RamBudgetAdvisor.estimateBytes(
        modelSizeBytes = model.sizeBytes,
        contextLength = contextLength,
        kvCacheType = kvCacheType,
        availableRamBytes = availableRamBytes,
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = if (isLoaded) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = model.id,
                        style = PocketMonoStyle,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (isLoaded) {
                    ExpressiveStatusBadge(
                        label = stringResource(R.string.state_loaded),
                        isActive = true,
                        activeColor = PocketColors.Emerald,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TagChip(
                    if (model.isBuiltInDiagnostic) {
                        stringResource(R.string.models_tag_diagnostic)
                    } else {
                        formatBytes(model.sizeBytes)
                    },
                )
                TagChip(model.quantization)
                if (model.supportsThinking) TagChip("Thinking")
                if (model.isEmbedding) TagChip("Embedding")
            }

            if (!model.isBuiltInDiagnostic && !estimate.fitsComfortably) {
                Text(
                    text = stringResource(
                        R.string.models_installed_ram_warning,
                        (estimate.totalEstimatedBytes / (1024L * 1024L)).toInt(),
                        (availableRamBytes / (1024L * 1024L)).toInt(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (isLoading) {
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isLoaded) {
                    OutlinedButton(
                        onClick = onUnload,
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.Eject, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.models_btn_unload))
                    }
                } else {
                    FilledTonalButton(
                        onClick = onLoad,
                        enabled = !isLoading,
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.models_btn_load))
                    }
                }

                if (!model.isBuiltInDiagnostic) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_delete_model),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogModelCard(
    item: CatalogModel,
    isInstalled: Boolean,
    downloadProgress: com.pocketllm.api.data.DownloadProgress?,
    availableRamGb: Double,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onLoad: () -> Unit,
) {
    val ramTight = item.minRamGb > availableRamGb * 1.15
    val descriptionRes = catalogDescriptionRes(item.ollamaTag)
    val descriptionText = if (descriptionRes != null) stringResource(descriptionRes) else item.descriptionKo
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${item.ollamaTag} · ${item.repoId}",
                        style = PocketMonoStyle,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                TagChip(stringResource(item.tier.labelRes()))
            }

            Text(
                text = descriptionText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TagChip(formatBytes(item.approxBytes))
                TagChip("${item.paramSize} · ${item.quantization}")
                TagChip(stringResource(R.string.models_tag_rec_ram, item.minRamGb))
                if (item.supportsThinking) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.Psychology, contentDescription = null, modifier = Modifier.size(14.dp))
                            Text("Thinking", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (item.isDecisionModel) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            text = "System One",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            if (ramTight) {
                Text(
                    text = stringResource(R.string.models_ram_tight_warning),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            val dlStatus = downloadProgress?.status
            val isActiveDownload = downloadProgress != null &&
                (dlStatus == "downloading" || dlStatus == "verifying")
            val isPausedDownload = downloadProgress != null &&
                (dlStatus == "paused" || dlStatus == "cancelled")
            val isFailedDownload = downloadProgress != null &&
                (dlStatus == "failed" || downloadProgress.error != null)

            if (isInstalled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = PocketColors.Emerald,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            stringResource(R.string.models_status_installed),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    FilledTonalButton(onClick = onLoad, shape = CircleShape) {
                        Text(stringResource(R.string.models_btn_load_short))
                    }
                }
            } else if (isActiveDownload) {
                val speedMb = downloadProgress.bytesPerSec / (1024.0 * 1024.0)
                val barLabel = if (dlStatus == "verifying") {
                    stringResource(R.string.models_download_verifying)
                } else {
                    String.format(
                        Locale.US,
                        "%s / %s (%.1f MB/s)",
                        formatBytes(downloadProgress.downloadedBytes),
                        formatBytes(downloadProgress.totalBytes.takeIf { it > 0 } ?: item.approxBytes),
                        speedMb,
                    )
                }
                ExpressiveWavyDownloadBar(
                    progress = if (dlStatus == "verifying") null else if (downloadProgress.totalBytes > 0) downloadProgress.fraction else null,
                    label = barLabel,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onPause,
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.action_pause),
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.action_cancel),
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            } else if (isPausedDownload) {
                val total = downloadProgress.totalBytes.takeIf { it > 0 } ?: item.approxBytes
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.models_download_paused,
                                formatBytes(downloadProgress.downloadedBytes),
                                formatBytes(total),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${(downloadProgress.fraction * 100f).toInt()}%",
                            style = PocketMonoStyle,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { downloadProgress.fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onDownload,
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.action_resume),
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.action_cancel),
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            } else {
                if (isFailedDownload) {
                    val downloadError = downloadProgress.error
                        ?: stringResource(R.string.models_download_failed_default)
                    Text(
                        text = stringResource(R.string.models_download_failed, downloadError),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onDownload,
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.action_retry),
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.action_cancel),
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                } else {
                    Button(
                        onClick = onDownload,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.models_btn_download, formatBytes(item.approxBytes)),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TagChip(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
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
