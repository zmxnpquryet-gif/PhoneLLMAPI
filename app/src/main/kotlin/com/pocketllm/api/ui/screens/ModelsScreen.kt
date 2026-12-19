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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Eject
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    onCancelDownload: (String) -> Unit,
    onImportGguf: () -> Unit,
    onDeleteModel: (String) -> Unit,
) {
    var selectedTierName by rememberSaveable { mutableStateOf("ALL") }
    val installedIds = state.installedModels.map { it.id.lowercase() }.toSet()
    val filteredCatalog = if (selectedTierName == "ALL") {
        ModelCatalog.models
    } else {
        ModelCatalog.models.filter { it.tier.name == selectedTierName }
    }
    val availRamBytes = state.deviceHealth.availableRamBytes.takeIf { it > 0L } ?: (4L * 1024 * 1024 * 1024)
    val availRamGb = availRamBytes / (1024.0 * 1024.0 * 1024.0)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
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
                                text = "GGUF 모델 허브",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Black,
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "설치됨 %d개 · 현재 가용 RAM %.1f GB",
                                    state.installedModels.size,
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
                        Text("기기 내 .gguf 파일 직접 가져오기", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 2. Installed Models
        item {
            ExpressiveSectionHeader(
                title = "설치된 모델",
                subtitle = "Ollama 태그 이름으로 /api/chat · /api/generate · /v1/chat/completions에서 호출됩니다",
            )
        }

        items(state.installedModels, key = { it.id }) { model ->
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

        // 3. 2026 Verified Hugging Face Catalog
        item {
            Spacer(Modifier.height(4.dp))
            ExpressiveSectionHeader(
                title = "2026 모바일 GGUF 카탈로그",
                subtitle = "2026-12 최신 1티어 · Qwen3.5 · Gemma 4 · LFM3 · EXAONE 4 · Ministral 3 · Granite 4.2",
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
                    label = { Text("전체 (${ModelCatalog.models.size})") },
                )
                ModelTier.entries.forEach { tier ->
                    FilterChip(
                        selected = selectedTierName == tier.name,
                        onClick = { selectedTierName = tier.name },
                        label = { Text(tier.labelKo) },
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
                onCancel = { onCancelDownload(item.ollamaTag) },
                onLoad = { onLoadModel(item.ollamaTag) },
            )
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
                    )
                }
                if (isLoaded) {
                    ExpressiveStatusBadge(
                        label = "로드됨",
                        isActive = true,
                        activeColor = PocketColors.Emerald,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TagChip(if (model.isBuiltInDiagnostic) "내장 진단 엔진" else formatBytes(model.sizeBytes))
                TagChip(model.quantization)
                if (model.supportsThinking) TagChip("Thinking")
                if (model.isEmbedding) TagChip("Embedding")
            }

            if (!model.isBuiltInDiagnostic && estimate.warning != null) {
                Text(
                    text = estimate.warning!!,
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
                        Text("메모리 언로드")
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
                        Text("모델 로드")
                    }
                }

                if (!model.isBuiltInDiagnostic) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "모델 삭제",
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
    onCancel: () -> Unit,
    onLoad: () -> Unit,
) {
    val ramTight = item.minRamGb > availableRamGb * 1.15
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
                    )
                    Text(
                        text = "${item.ollamaTag} · ${item.repoId}",
                        style = PocketMonoStyle,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TagChip(item.tier.labelKo)
            }

            Text(
                text = item.descriptionKo,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TagChip(formatBytes(item.approxBytes))
                TagChip("${item.paramSize} · ${item.quantization}")
                TagChip(String.format(Locale.US, "권장 RAM %.1fGB+", item.minRamGb))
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
            }

            if (ramTight) {
                Text(
                    text = "현재 가용 RAM보다 요구 메모리가 높습니다. Q4_0 KV 캐시 + Shizuku RAM 정리 사용을 권장합니다.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (downloadProgress != null && downloadProgress.error == null && downloadProgress.status != "success") {
                val speedMb = downloadProgress.bytesPerSec / (1024.0 * 1024.0)
                ExpressiveWavyDownloadBar(
                    progress = if (downloadProgress.totalBytes > 0) downloadProgress.fraction else null,
                    label = String.format(
                        Locale.US,
                        "%s / %s (%.1f MB/s)",
                        formatBytes(downloadProgress.downloadedBytes),
                        formatBytes(downloadProgress.totalBytes.takeIf { it > 0 } ?: item.approxBytes),
                        speedMb,
                    ),
                )
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("다운로드 취소")
                }
            } else if (isInstalled) {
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
                        Text("설치 완료", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(onClick = onLoad, shape = CircleShape) {
                        Text("로드하기")
                    }
                }
            } else {
                if (downloadProgress?.error != null) {
                    Text(
                        text = "이전 다운로드 오류: ${downloadProgress.error}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("다운로드 (${formatBytes(item.approxBytes)})", fontWeight = FontWeight.Bold)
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
