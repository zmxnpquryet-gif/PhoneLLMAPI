package com.pocketllm.api.data

import android.content.Context
import android.net.Uri
import com.pocketllm.api.engine.ModelDescriptor
import com.pocketllm.api.protocol.ollama.OllamaPullProgress
import com.pocketllm.api.server.ModelCatalogBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.Proxy
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext as kCoroutineContext

/**
 * Live state of one model download. Keyed by [modelTag] (the Ollama-style catalog tag).
 *
 * [status] is one of `downloading`, `verifying`, `paused`, `completed`, `cancelled` or `failed`.
 * [fraction] is safe to use for a progress bar even before the total size is known.
 */
data class DownloadProgress(
    val modelTag: String,
    val fileName: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSec: Long = 0L,
    val status: String = "downloading",
    val error: String? = null,
) {
    /** Download completion in `0f..1f`; zero while the total size is unknown. */
    val fraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

/**
 * Owns every model file the app has locally: curated catalog downloads from Hugging Face,
 * user-imported `.gguf` files via the Storage Access Framework, and deletion. It implements
 * [ModelCatalogBridge] so the embedded Ollama-compatible server can drive pull/delete requests
 * through the same code path as the UI.
 *
 * Files live in `filesDir/models`. Downloads stream to a `.part` file and are atomically renamed
 * to `*.gguf` only after their 4-byte `GGUF` magic header has been verified, so the scan and the
 * engine never see a partially written model. Every successful scan/import/delete re-publishes
 * [localModels] and invokes [onModelsRegistered] so the model lifecycle manager can refresh its
 * installed set.
 *
 * @param modelsDir directory holding the model, partial download, and metadata files.
 * @param onModelsRegistered callback fired with the full, freshly scanned list after every scan.
 * @param downloadClient HTTP client used for model downloads (injected for tests).
 */
class ModelRepository internal constructor(
    val modelsDir: File,
    private val onModelsRegistered: (List<ModelDescriptor>) -> Unit,
    downloadClient: OkHttpClient,
    private val limits: ModelStorageLimits,
    private val openDocument: (Uri) -> InputStream?,
) : ModelCatalogBridge {

    constructor(
        context: Context,
        onModelsRegistered: (List<ModelDescriptor>) -> Unit = {},
        downloadClient: OkHttpClient = defaultDownloadClient(),
        limits: ModelStorageLimits = ModelStorageLimits(),
    ) : this(
        File(context.applicationContext.filesDir, "models"),
        onModelsRegistered,
        downloadClient,
        limits,
        context.applicationContext.contentResolver::openInputStream,
    )

    private val downloadClient = downloadClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .proxy(Proxy.NO_PROXY)
        .dns(RegistryPolicy.dns(downloadClient.dns))
        .build()

    private val _localModels = MutableStateFlow<List<ModelDescriptor>>(emptyList())

    /** Locally present models, sorted by file name; refreshed by [scanLocalModels]. */
    val localModels: StateFlow<List<ModelDescriptor>> = _localModels.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())

    /** Per-tag download progress for catalog pulls and direct-URL pulls. */
    val downloads: StateFlow<Map<String, DownloadProgress>> = _downloads.asStateFlow()

    // A late progress callback must never determine whether the user wanted to keep the file.
    private class Transfer(val job: Job) {
        @Volatile var pauseRequested = false
    }

    private val activeDownloads = ConcurrentHashMap<String, Transfer>()

    private val scanLock = Any()

    /**
     * Scans [modelsDir] for `*.gguf` files, validates the `GGUF` magic header, computes a fast
     * digest (SHA-256 of the first 64 KiB plus the file size) and builds a [ModelDescriptor] for
     * every valid file. Catalog file names map to their curated metadata; other files get a
     * sidecar tag if present, or infer their family/quantization/parameter size from the file name.
     *
     * Files without a valid `GGUF` header are skipped (never deleted). Duplicate ids are made
     * unique with a numeric suffix. The result is published to [localModels] and passed to
     * [onModelsRegistered].
     */
    fun scanLocalModels(): List<ModelDescriptor> {
        ensureModelsDir()
        val models: List<ModelDescriptor> = synchronized(scanLock) {
            val files = modelsDir.listFiles { file ->
                file.isFile && file.name.endsWith(".gguf", ignoreCase = true)
            }?.sortedBy { it.name.lowercase() }.orEmpty()

            val usedIds = HashSet<String>()
            val descriptors = ArrayList<ModelDescriptor>(files.size)
            for (file in files) {
                val descriptor = buildDescriptor(file, usedIds) ?: continue
                descriptors.add(descriptor)
            }
            _localModels.value = descriptors
            descriptors
        }
        syncPausedPartFiles(models)
        onModelsRegistered(models)
        return models
    }

    /**
     * Surfaces leftover `.part` files from previously paused downloads so the user can either
     * resume (`이어받기`) or cancel and delete (`취소`) even after restarting the app.
     */
    private fun syncPausedPartFiles(installed: List<ModelDescriptor>) {
        val installedIds = installed.map { it.id.lowercase() }.toSet()
        val pausedEntries = LinkedHashMap<String, DownloadProgress>()
        for (item in ModelCatalog.models) {
            val tag = item.ollamaTag
            if (installedIds.contains(tag.lowercase())) continue
            if (activeDownloads.containsKey(tag)) continue
            val target = safeModelFile(item.fileName) ?: continue
            val part = File(target.parentFile, target.name + ".part")
            if (part.isFile && part.length() > 0L) {
                val downloaded = part.length()
                val total = maxOf(item.approxBytes, downloaded)
                pausedEntries[tag] = DownloadProgress(
                    modelTag = tag,
                    fileName = item.fileName,
                    downloadedBytes = downloaded,
                    totalBytes = total,
                    bytesPerSec = 0L,
                    status = "paused",
                    error = null,
                )
            }
        }
        _downloads.update { current ->
            val next = LinkedHashMap(current)
            // Drop completed/paused progress for models that are now installed.
            for (key in next.keys.toList()) {
                if (installedIds.contains(key.lowercase()) && !activeDownloads.containsKey(key)) {
                    next.remove(key)
                }
            }
            for ((tag, progress) in pausedEntries) {
                if (!next.containsKey(tag)) {
                    next[tag] = progress
                }
            }
            next
        }
    }

    /**
     * Returns the local descriptor matching [modelName] by id/tag, display name or file name.
     * `:latest` is accepted as an alias of a tag without a variant. Ambiguous loose matches
     * return null so lookup and deletion never select different files.
     */
    fun findLocalModel(modelName: String): ModelDescriptor? {
        val query = modelName.trim()
        if (query.isEmpty()) return null
        val normalized = query.removeSuffix(":latest")
        val installed = _localModels.value
        return exactLocalModel(installed, query, normalized)
            ?: installed.singleOrNull { descriptorMatches(it, query, normalized) }
    }

    // ---------------------------------------------------------------------------------------
    // Downloads
    // ---------------------------------------------------------------------------------------

    /**
     * Downloads a catalog model to [modelsDir] and streams Ollama-style progress.
     *
     * HTTP `Range` resume is supported: bytes already present in `<fileName>.part` are reused
     * and a `Range: bytes=<size>-` request is sent. If the server ignores the range (HTTP 200)
     * the partial file is restarted from zero. A SHA-256 supplied by Hugging Face is checked
     * against the entire file, including any resumed prefix. On HTTP 416 a matching size and
     * full registry SHA-256 permit finalization, otherwise one clean restart is attempted. Progress
     * is emitted every ~256 KiB. The terminal event is `OllamaPullProgress(status = "success")`.
     *
     * A deliberate UI pause preserves resumable progress. Failures and caller cancellations
     * delete the partial file. The same storage slot covers imports and API/UI downloads.
     */
    fun downloadCatalogModel(item: CatalogModel): Flow<OllamaPullProgress> = channelFlow {
        RegistryPolicy.validate(item.directDownloadUrl.toHttpUrl(), redirect = false)
        val tag = item.ollamaTag
        val transfer = Transfer(kCoroutineContext.job)
        if (!modelWrite.tryLock()) throw IOException("Another model transfer is in progress")
        try {
            synchronized(activeDownloads) { activeDownloads[tag] = transfer }
            _downloads.update { current ->
                val priorBytes = current[tag]?.downloadedBytes?.coerceAtLeast(0L) ?: 0L
                current + (tag to DownloadProgress(
                    modelTag = tag,
                    fileName = item.fileName,
                    downloadedBytes = priorBytes,
                    totalBytes = maxOf(item.approxBytes.coerceAtLeast(0L), priorBytes),
                    bytesPerSec = 0L,
                    status = "downloading",
                    error = null,
                ))
            }
            send(
                OllamaPullProgress(
                    status = "pulling",
                    total = item.approxBytes.takeIf { it > 0L },
                    completed = 0L,
                ),
            )
            runCatalogDownload(item) { progress -> send(progress) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // OkHttp call.cancel() triggered by pause/cancel can throw IOException("Canceled")
            // before coroutine ensureActive() runs. Do not misreport an intentional stop as failure.
            if (!kCoroutineContext.isActive) {
                throw CancellationException("Download stopped for $tag", t)
            }
            _downloads.update { current ->
                val progress = current[tag] ?: DownloadProgress(tag, item.fileName, 0L, 0L)
                current + (tag to progress.copy(
                    status = "failed",
                    error = t.message?.takeIf { it.isNotBlank() } ?: "Download failed",
                    bytesPerSec = 0L,
                ))
            }
            throw t
        } finally {
            try {
                val status = _downloads.value[tag]?.status
                if (status != "completed") {
                    val part = partialFile(item.fileName)
                    if (transfer.pauseRequested) {
                        // Publish the actual offset after closing the stream. Progress events
                        // can be up to one reporting interval behind the bytes on disk.
                        _downloads.update { current ->
                            val prior = current.getValue(tag)
                            current + (tag to prior.copy(
                                status = "paused",
                                downloadedBytes = part?.length() ?: 0L,
                                bytesPerSec = 0L,
                                error = null,
                            ))
                        }
                    } else {
                        part?.delete()
                        if (status != "failed" || item.repoId == "direct-url") _downloads.update { it - tag }
                    }
                }
            } finally {
                activeDownloads.remove(tag, transfer)
                modelWrite.unlock()
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun partialFile(fileName: String): File? =
        safeModelFile(fileName)?.let { File(it.parentFile, it.name + ".part") }

    /** Pausing retains the partial file, including bytes not yet shown in progress. */
    fun pauseDownload(ollamaTag: String) {
        val transfer = activeDownloads[ollamaTag.trim()] ?: return
        transfer.pauseRequested = true
        transfer.job.cancel(CancellationException("Download paused by user"))
    }

    /** Cancellation discards partial data. Only an explicit UI pause keeps it. */
    fun cancelDownload(ollamaTag: String) {
        val transfer = activeDownloads[ollamaTag.trim()] ?: return
        transfer.pauseRequested = false
        transfer.job.cancel()
    }

    /** Wait for the writer to close before discarding a paused or failed download. */
    suspend fun cancelAndDeleteDownload(ollamaTag: String) = withContext(Dispatchers.IO) {
        val tag = ollamaTag.trim()
        if (tag.isEmpty()) return@withContext
        activeDownloads[tag]?.let { transfer ->
            transfer.pauseRequested = false
            transfer.job.cancel(CancellationException("Download cancelled and deleted by user"))
            transfer.job.join()
        }
        // A resume may start while join() is suspended. Never delete its open file.
        synchronized(activeDownloads) {
            if (activeDownloads.containsKey(tag)) return@synchronized
            val fileName = _downloads.value[tag]?.fileName ?: ModelCatalog.findByTagOrName(tag)?.fileName
            if (fileName != null) partialFile(fileName)?.delete()
            _downloads.update { it - tag }
        }
    }

    /**
     * Ollama-compatible pull entry point. [modelName] can be a catalog tag/display name/file name,
     * or a direct HTTPS Hugging Face `resolve` URL.
     * The returned flow ends with an `OllamaPullProgress(status = "success")` event.
     */
    override fun pullModel(modelName: String): Flow<OllamaPullProgress> {
        val query = modelName.trim()
        if (query.isEmpty()) {
            return flow<OllamaPullProgress> {
                throw IllegalArgumentException("Model name must not be empty")
            }
        }

        ModelCatalog.findByTagOrName(query)?.let { catalogModel ->
            return downloadCatalogModel(catalogModel)
        }

        if (isDirectGgufUrl(query)) {
            RegistryPolicy.validate(query.toHttpUrl(), redirect = false)
            val fileName = fileNameFromUrl(query)
                ?: return flow<OllamaPullProgress> {
                    throw IllegalArgumentException("Cannot determine a GGUF file name from URL: $query")
                }
            // A URL that points at a catalog file keeps the curated metadata (and its tag).
            ModelCatalog.findByFileName(fileName)?.let { catalogModel ->
                return downloadCatalogModel(catalogModel)
            }
            val baseName = stripGgufSuffix(fileName)
            val synthetic = CatalogModel(
                ollamaTag = baseName,
                displayName = baseName,
                repoId = "direct-url",
                fileName = fileName,
                directDownloadUrl = query,
                approxBytes = 0L,
                paramSize = inferParamSize(fileName),
                quantization = inferQuantization(fileName),
                family = inferFamily(fileName),
                contextLength = 4096,
                minRamGb = 0.0,
                supportsThinking = inferThinking(fileName),
                isEmbeddingModel = inferEmbedding(fileName),
                tier = if (inferEmbedding(fileName)) ModelTier.EMBEDDING else ModelTier.SWEET_SPOT,
                descriptionKo = "GGUF model downloaded directly from URL",
            )
            return downloadCatalogModel(synthetic)
        }

        return flow<OllamaPullProgress> {
            throw IllegalArgumentException(
                "Unknown model '$modelName'. Use a catalog tag such as 'qwen3:1.7b' or a direct .gguf URL.",
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // Import / delete
    // ---------------------------------------------------------------------------------------

    /**
     * Copies a user-picked document into [modelsDir]. The copy goes through a temporary file and
     * is rejected cleanly (as a failed [Result]) when it does not start with the `GGUF` magic
     * header, so non-model files never appear in the local list or get handed to the engine.
     *
     * [suggestedName] may be a human name (`my-model`), a file name (`my-model.gguf`) or an
     * Ollama-style tag (`my-model:latest`). The final file name is sanitized and made unique; a
     * `<file>.meta.json` sidecar records the tag/display name for non-catalog files.
     */
    suspend fun importFromUri(uri: Uri, suggestedName: String? = null): Result<ModelDescriptor> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(modelWrite.withLock { doImport(uri, suggestedName) })
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    /**
     * Deletes the local `.gguf` file matching [modelName] (tag, display name or file name) along
     * with its `.part` and sidecar metadata, then rescans. Returns whether a `.gguf` file was
     * actually removed.
     */
    override suspend fun deleteModel(modelName: String): Boolean = withContext(Dispatchers.IO) {
        val query = modelName.trim()
        if (query.isEmpty()) return@withContext false
        val normalized = query.removeSuffix(":latest")
        val installed = _localModels.value
        val files = LinkedHashSet<File>()

        for (descriptor in installed) {
            if (!descriptorMatches(descriptor, query, normalized)) continue
            val file = descriptor.filePath?.let(::File) ?: continue
            if (isDirectChildOfModelsDir(file) && file.name.endsWith(".gguf", ignoreCase = true)) {
                files.add(file)
            }
        }

        // Catalog entries whose model was never scanned (for example after a manual copy).
        ModelCatalog.findByTagOrName(query)?.let { catalogModel ->
            safeModelFile(catalogModel.fileName)?.takeIf { it.exists() }?.let(files::add)
        }
        // Raw file name queries.
        if (query.endsWith(".gguf", ignoreCase = true)) {
            safeModelFile(query)?.takeIf { it.exists() }?.let(files::add)
        } else {
            safeModelFile("$query.gguf")?.takeIf { it.exists() }?.let(files::add)
        }

        // An imported filename stem can also be another model's catalog tag.
        // Prefer the exact selection and refuse to guess between loose aliases.
        val selected = exactLocalModel(installed, query, normalized)?.filePath?.let(::File)
            ?: files.singleOrNull { it.name == query }
            ?: files.singleOrNull()
            ?: return@withContext false
        if (selected !in files || !isDirectChildOfModelsDir(selected) || !selected.isFile || !selected.delete()) {
            return@withContext false
        }
        metaFile(selected).delete()
        File(selected.parentFile, selected.name + ".part").delete()
        scanLocalModels()
        true
    }

    // ---------------------------------------------------------------------------------------
    // Internals: download
    // ---------------------------------------------------------------------------------------

    /**
     * Executes one download including resume handling, GGUF verification, atomic finalisation
     * and the follow-up scan. Emits progress through [emit]; the terminal event is success.
     */
    private suspend fun runCatalogDownload(
        item: CatalogModel,
        emit: suspend (OllamaPullProgress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val tag = item.ollamaTag
        ensureModelsDir()
        val target = safeModelFile(item.fileName)
            ?: throw IOException("Invalid model file name: ${item.fileName}")

        if (target.exists() && hasGgufMagic(target)) {
            val size = target.length()
            scanLocalModels()
            _downloads.update { current ->
                current + (tag to DownloadProgress(tag, item.fileName, size, size, 0L, "completed", null))
            }
            emit(OllamaPullProgress(status = "success", total = size, completed = size))
            return@withContext
        }
        if (target.exists()) {
            // A leftover file without the GGUF header can never be loaded; replace it.
            target.delete()
        }

        val part = File(target.parentFile, target.name + ".part")
        var existing = if (part.exists()) part.length() else 0L
        limits.checkWrite(limits.fileLimit(modelsDir, part), existing, 0L, modelsDir.usableSpace)

        _downloads.update { current ->
            val progress = current[tag] ?: DownloadProgress(tag, item.fileName, 0L, 0L)
            current + (tag to progress.copy(
                downloadedBytes = existing,
                totalBytes = if (item.approxBytes > existing) item.approxBytes else existing,
                status = "downloading",
                bytesPerSec = 0L,
                error = null,
            ))
        }

        var lastTotal = if (item.approxBytes > existing) item.approxBytes else existing
        val onChunk: suspend (downloaded: Long, total: Long, bytesPerSec: Long) -> Unit =
            { downloaded, total, bytesPerSec ->
                if (total > 0L) lastTotal = total
                _downloads.update { current ->
                    val progress = current[tag] ?: DownloadProgress(tag, item.fileName, 0L, 0L)
                    current + (tag to progress.copy(
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        bytesPerSec = bytesPerSec,
                        status = "downloading",
                    ))
                }
                emit(
                    OllamaPullProgress(
                        status = "pulling",
                        digest = null,
                        total = total.takeIf { it > 0L },
                        completed = downloaded,
                    ),
                )
            }

        var allowRestart = true
        var finished = false
        var expectedSha256: String? = null
        while (!finished) {
            val requestBuilder = Request.Builder()
                .url(item.directDownloadUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/octet-stream")
            if (existing > 0L) requestBuilder.header("Range", "bytes=$existing-")
            val request = requestBuilder.build()

            var restart = false
            withRegistryResponse(request) { response, linkedETag ->
                if (response.isSuccessful) expectedSha256 = parseSha256(linkedETag)
                when {
                    response.code == 416 && existing > 0L && allowRestart -> {
                        if (verifiedCompletePart(part, existing, response, linkedETag)) {
                            lastTotal = existing
                            finished = true
                        } else {
                            part.delete()
                            existing = 0L
                            lastTotal = item.approxBytes.coerceAtLeast(0L)
                            allowRestart = false
                            restart = true
                        }
                    }

                    response.code == 416 -> throw IOException(
                        "Download rejected (HTTP 416) for ${item.fileName}",
                    )

                    response.code == 206 -> {
                        val startOffset = parseContentRangeStart(response.header("Content-Range"))
                            ?: throw IOException("Invalid download range")
                        if (startOffset != existing) {
                            // The server picked a different resume offset than requested.
                            if (startOffset > existing) {
                                throw IOException(
                                    "Server resumed at $startOffset but only $existing bytes are local",
                                )
                            }
                            RandomAccessFile(part, "rw").use { it.setLength(startOffset) }
                        }
                        existing = transferBody(
                            item = item,
                            response = response,
                            part = part,
                            append = startOffset > 0L,
                            startOffset = startOffset,
                            onProgress = onChunk,
                        )
                        finished = true
                    }

                    response.code == 200 -> {
                        // Full body. If a range was requested the server ignored it; rewrite the
                        // partial file from zero so the bytes stay contiguous.
                        existing = transferBody(
                            item = item,
                            response = response,
                            part = part,
                            append = false,
                            startOffset = 0L,
                            onProgress = onChunk,
                        )
                        finished = true
                    }

                    else -> throw IOException(
                        "Download failed for ${item.fileName}: HTTP ${response.code} ${response.message}",
                    )
                }
            }
            if (restart) continue
        }

        val totalAfter = if (lastTotal > existing) lastTotal else existing
        _downloads.update { current ->
            val progress = current[tag] ?: DownloadProgress(tag, item.fileName, 0L, 0L)
            current + (tag to progress.copy(
                downloadedBytes = existing,
                totalBytes = totalAfter,
                bytesPerSec = 0L,
                status = "verifying",
            ))
        }
        emit(OllamaPullProgress(status = "verifying sha256 digest", total = totalAfter, completed = existing))

        currentCoroutineContext().ensureActive()
        if (!hasGgufMagic(part)) {
            part.delete()
            throw IOException(
                "Downloaded file is not a valid GGUF model (missing 'GGUF' magic header): ${item.fileName}",
            )
        }
        expectedSha256?.let { expected ->
            if (!matchesSha256(part, existing, expected)) {
                part.delete()
                throw IOException("SHA-256 mismatch for ${item.fileName}")
            }
        }
        currentCoroutineContext().ensureActive()
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            throw IOException("Failed to finalise model file ${target.name}")
        }

        val size = target.length()
        scanLocalModels()
        _downloads.update { current ->
            current + (tag to DownloadProgress(tag, item.fileName, size, size, 0L, "completed", null))
        }
        emit(OllamaPullProgress(status = "success", total = size, completed = size))
    }

    // A process stop between the final write and rename can leave a complete .part.
    // Size and GGUF magic alone cannot distinguish an older revision of the same size.
    private suspend fun verifiedCompletePart(
        part: File,
        existing: Long,
        response: Response,
        linkedETag: String?,
    ): Boolean {
        val range = response.header("Content-Range") ?: return false
        val total = UNSATISFIED_RANGE.matchEntire(range)?.groupValues?.get(1)?.toLongOrNull()
        if (total != existing || part.length() != existing || !hasGgufMagic(part)) return false
        val expected = parseSha256(linkedETag ?: response.header("ETag")) ?: return false
        return matchesSha256(part, existing, expected)
    }

    private fun parseSha256(etag: String?): String? =
        etag?.removeSurrounding("\"")?.takeIf { SHA256_HEX.matches(it) }

    private suspend fun matchesSha256(part: File, existing: Long, expected: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var bytes = 0L
        part.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                if (bytes > existing) return false
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return bytes == existing && actual.equals(expected, ignoreCase = true)
    }

    private suspend fun withRegistryResponse(request: Request, consume: suspend (Response, String?) -> Unit) {
        var next = request
        var linkedETag: String? = null
        for (hop in 0..5) {
            currentCoroutineContext().ensureActive()
            RegistryPolicy.validate(next.url, redirect = hop > 0)
            val call = downloadClient.newCall(next)
            // A completion handler on the producer itself runs too late to interrupt
            // execute()/read(). This child completes as soon as its parent is cancelled.
            val callLifetime = Job(currentCoroutineContext().job)
            callLifetime.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }
            try {
                call.execute().use { response ->
                    // Hugging Face exposes the LFS SHA-256 on the original resolve response.
                    // The CDN's ETag may instead identify its internal storage object.
                    if (hop == 0) linkedETag = response.header("X-Linked-ETag")
                    if (!response.isRedirect) {
                        consume(response, linkedETag)
                        return
                    }
                    val redirect = response.header("Location")?.let { next.url.resolve(it) }
                        ?: throw IOException("Invalid model registry redirect")
                    next = next.newBuilder().url(redirect).build()
                }
            } finally {
                callLifetime.complete()
            }
        }
        throw IOException("Too many model registry redirects")
    }

    /**
     * Streams [response]'s body into [part] in 64 KiB chunks, calling [onProgress] at the start
     * of the transfer, every ~256 KiB and at the end. Returns the total number of bytes now on
     * disk for this model (resume offset + bytes written).
     */
    private suspend fun transferBody(
        item: CatalogModel,
        response: Response,
        part: File,
        append: Boolean,
        startOffset: Long,
        onProgress: suspend (downloaded: Long, total: Long, bytesPerSec: Long) -> Unit,
    ): Long {
        val body = response.body
        val contentLength = body.contentLength()
        val rangeTotal = parseContentRangeTotal(response.header("Content-Range"))
        val limit = limits.fileLimit(modelsDir, part)
        limits.checkWrite(limit, startOffset, contentLength.coerceAtLeast(0L), modelsDir.usableSpace)
        if (rangeTotal != null) {
            limits.checkWrite(limit, startOffset, rangeTotal - startOffset, modelsDir.usableSpace)
        }
        val total = when {
            rangeTotal != null && rangeTotal > 0L -> rangeTotal
            contentLength > 0L -> startOffset + contentLength
            item.approxBytes > 0L -> item.approxBytes
            else -> 0L
        }

        val startedNanos = System.nanoTime()
        var downloaded = startOffset
        var bytesSinceEmit = 0L
        val buffer = ByteArray(BUFFER_BYTES)

        onProgress(downloaded, total, 0L)

        body.byteStream().use { input ->
            FileOutputStream(part, append).use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    currentCoroutineContext().ensureActive()
                    if (read < 0) break
                    if (read == 0) continue
                    limits.checkWrite(limit, downloaded, read.toLong(), modelsDir.usableSpace)
                    output.write(buffer, 0, read)
                    downloaded += read
                    bytesSinceEmit += read
                    if (bytesSinceEmit >= EMIT_EVERY_BYTES) {
                        bytesSinceEmit = 0L
                        onProgress(downloaded, total, bytesPerSecond(downloaded - startOffset, startedNanos))
                    }
                }
                output.flush()
            }
        }
        if ((contentLength >= 0 && downloaded - startOffset != contentLength) ||
            (rangeTotal != null && rangeTotal != downloaded)
        ) throw IOException("Incomplete model download")
        onProgress(downloaded, total, bytesPerSecond(downloaded - startOffset, startedNanos))
        return downloaded
    }

    private fun bytesPerSecond(bytesTransferredThisSession: Long, startedNanos: Long): Long {
        val elapsedNanos = System.nanoTime() - startedNanos
        return if (elapsedNanos > 0L && bytesTransferredThisSession > 0L) {
            (bytesTransferredThisSession * 1_000_000_000L) / elapsedNanos
        } else {
            0L
        }
    }

    private fun parseContentRangeStart(header: String?): Long? {
        if (header == null) return null
        return CONTENT_RANGE_REGEX.find(header)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header == null) return null
        return CONTENT_RANGE_REGEX.find(header)?.groupValues?.getOrNull(3)?.toLongOrNull()
    }

    private fun isDirectGgufUrl(value: String): Boolean {
        val lower = value.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
        val path = value.substringBefore('?').substringBefore('#')
        return path.endsWith(".gguf", ignoreCase = true)
    }

    private fun fileNameFromUrl(url: String): String? {
        val path = url.substringBefore('?').substringBefore('#')
        val raw = path.substringAfterLast('/').trim()
        if (raw.isEmpty()) return null
        val base = sanitizeBase(stripGgufSuffix(raw))
        return "$base.gguf"
    }

    // ---------------------------------------------------------------------------------------
    // Internals: scan / descriptor construction
    // ---------------------------------------------------------------------------------------

    private fun buildDescriptor(file: File, usedIds: MutableSet<String>): ModelDescriptor? {
        if (!hasGgufMagic(file)) return null

        val catalogModel = ModelCatalog.findByFileName(file.name)
        val meta = readMeta(file)

        val baseId = catalogModel?.ollamaTag
            ?: meta?.tag?.takeIf { it.isNotBlank() }
            ?: file.nameWithoutExtension
        var id = baseId
        var suffix = 2
        while (!usedIds.add(id)) {
            id = "$baseId-${suffix++}"
        }

        val family = catalogModel?.family
            ?: inferFamily(file.name).takeIf { it != UNKNOWN_FAMILY }
            ?: DEFAULT_FAMILY

        return ModelDescriptor(
            id = id,
            displayName = catalogModel?.displayName
                ?: meta?.displayName?.takeIf { it.isNotBlank() }
                ?: file.nameWithoutExtension,
            filePath = file.absolutePath,
            sizeBytes = file.length(),
            digest = fastDigest(file),
            modifiedAtIso = Instant.ofEpochMilli(file.lastModified()).toString(),
            family = family,
            parameterSize = catalogModel?.paramSize ?: inferParamSize(file.name),
            quantization = catalogModel?.quantization ?: inferQuantization(file.name),
            contextLength = catalogModel?.contextLength ?: DEFAULT_CONTEXT_LENGTH,
            supportsThinking = catalogModel?.supportsThinking ?: inferThinking(file.name),
            isEmbedding = catalogModel?.isEmbeddingModel ?: inferEmbedding(file.name),
            isDecisionModel = catalogModel?.isDecisionModel ?: inferDecisionModel(file.name),
            isBuiltInDiagnostic = false,
        )
    }

    /**
     * Fast, stable content digest: SHA-256 over the first 64 KiB followed by the decimal file
     * size. It catches truncation and most corruption without reading multi-gigabyte models.
     */
    private fun fastDigest(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var remaining = 64 * 1024L
            while (remaining > 0L) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read <= 0) break
                digest.update(buffer, 0, read)
                remaining -= read
            }
        }
        digest.update(file.length().toString().toByteArray(Charsets.UTF_8))
        return "sha256:" + digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun hasGgufMagic(file: File): Boolean {
        if (!file.isFile || file.length() < GGUF_MAGIC.size) return false
        return try {
            file.inputStream().use { input ->
                val header = ByteArray(GGUF_MAGIC.size)
                var offset = 0
                while (offset < header.size) {
                    val read = input.read(header, offset, header.size - offset)
                    if (read <= 0) return false
                    offset += read
                }
                header.contentEquals(GGUF_MAGIC)
            }
        } catch (_: IOException) {
            false
        }
    }

    // ---------------------------------------------------------------------------------------
    // Internals: import helpers
    // ---------------------------------------------------------------------------------------

    private suspend fun doImport(uri: Uri, suggestedName: String?): ModelDescriptor {
        ensureModelsDir()
        val temp = File(modelsDir, ".import-${UUID.randomUUID()}.part")
        try {
            val input = openDocument(uri)
                ?: throw IOException("Unable to open the selected file")
            input.use { source ->
                FileOutputStream(temp).use { sink ->
                    val limit = limits.fileLimit(modelsDir, temp)
                    var written = 0L
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = source.read(buffer)
                        currentCoroutineContext().ensureActive()
                        if (count < 0) break
                        limits.checkWrite(limit, written, count.toLong(), modelsDir.usableSpace)
                        sink.write(buffer, 0, count)
                        written += count
                    }
                }
            }

            if (!hasGgufMagic(temp)) {
                throw IOException("Selected file is not a GGUF model (missing 'GGUF' magic header)")
            }

            val rawName = suggestedName?.trim()?.takeUnless { it.isEmpty() }
                ?: uri.lastPathSegment?.replace('\\', '/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "imported-${System.currentTimeMillis()}"
            val rawBase = rawName.replace('\\', '/').substringAfterLast('/').trim()
            val rawTag: String? = if (rawBase.endsWith(".gguf", ignoreCase = true)) {
                stripGgufSuffix(rawBase)
            } else {
                rawBase
            }
            val base = sanitizeBase(rawBase)
            val targetName = uniqueGgufFileName(base)
            val target = safeModelFile(targetName)
                ?: throw IOException("Invalid import file name: $targetName")
            val tag = uniqueImportTag(rawTag, targetName)

            currentCoroutineContext().ensureActive()
            if (!temp.renameTo(target)) {
                throw IOException("Failed to store imported model as ${target.name}")
            }
            writeMeta(target, tag, tag ?: base)

            val models = scanLocalModels()
            return models.firstOrNull { it.filePath == target.absolutePath }
                ?: throw IOException("Imported model '${target.name}' could not be verified")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun uniqueGgufFileName(base: String): String {
        var candidate = "$base.gguf"
        var suffix = 2
        while (File(modelsDir, candidate).exists()) {
            candidate = "$base-$suffix.gguf"
            suffix++
        }
        return candidate
    }

    /**
     * Makes an imported tag unique. A tag that names a different catalog entry is suffixed with
     * `-custom` so a user-imported file can never shadow a curated model; duplicate ids get a
     * numeric suffix.
     */
    private fun uniqueImportTag(rawTag: String?, fileName: String): String? {
        var tag = rawTag?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val takenIds = _localModels.value.map { it.id.lowercase() }.toMutableSet()

        fun conflicts(candidate: String): Boolean {
            if (candidate.lowercase() in takenIds) return true
            val catalogModel = ModelCatalog.findByTagOrName(candidate) ?: return false
            return !catalogModel.fileName.equals(fileName, ignoreCase = true)
        }

        if (!conflicts(tag)) return tag
        val base = "$tag-custom"
        tag = base
        var suffix = 2
        while (conflicts(tag)) {
            tag = "$base-$suffix"
            suffix++
        }
        return tag
    }

    private fun sanitizeBase(raw: String): String {
        val name = raw.trim().replace('\\', '/').substringAfterLast('/')
        val stripped = stripGgufSuffix(name)
        val cleaned = buildString(stripped.length) {
            for (ch in stripped) {
                val safe = ch.code < 128 && (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-')
                append(if (safe) ch else '_')
            }
        }
        return cleaned.trim('.', '_').take(100).ifEmpty { "model-${System.currentTimeMillis()}" }
    }

    private fun stripGgufSuffix(name: String): String =
        if (name.endsWith(".gguf", ignoreCase = true)) name.dropLast(".gguf".length) else name

    // ---------------------------------------------------------------------------------------
    // Internals: sidecar metadata
    // ---------------------------------------------------------------------------------------

    private data class SidecarMeta(val tag: String?, val displayName: String?)

    private fun metaFile(ggufFile: File): File = File(ggufFile.parentFile, ggufFile.name + ".meta.json")

    private fun readMeta(ggufFile: File): SidecarMeta? {
        val file = metaFile(ggufFile)
        if (!file.isFile) return null
        return try {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            SidecarMeta(
                tag = json.optString("tag", "").takeIf { it.isNotBlank() },
                displayName = json.optString("displayName", "").takeIf { it.isNotBlank() },
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun writeMeta(ggufFile: File, tag: String?, displayName: String?) {
        if (tag.isNullOrBlank() && displayName.isNullOrBlank()) return
        val json = JSONObject()
        if (!tag.isNullOrBlank()) json.put("tag", tag)
        if (!displayName.isNullOrBlank()) json.put("displayName", displayName)
        try {
            metaFile(ggufFile).writeText(json.toString(), Charsets.UTF_8)
        } catch (_: IOException) {
            // The model itself is still valid; the sidecar only adds a nicer id/name.
        }
    }

    // ---------------------------------------------------------------------------------------
    // Internals: file safety and filename inference
    // ---------------------------------------------------------------------------------------

    private fun ensureModelsDir() {
        if (!modelsDir.exists() && !modelsDir.mkdirs() && !modelsDir.isDirectory) {
            throw IOException("Cannot create models directory: ${modelsDir.absolutePath}")
        }
    }

    /** Returns a file directly inside [modelsDir] or null for traversal attempts. */
    private fun safeModelFile(name: String): File? {
        if (name.isBlank() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) {
            return null
        }
        return try {
            val dir = modelsDir.canonicalFile
            val candidate = File(dir, name).canonicalFile
            if (candidate.parentFile == dir) candidate else null
        } catch (_: IOException) {
            null
        }
    }

    private fun isDirectChildOfModelsDir(file: File): Boolean = try {
        val dir = modelsDir.canonicalFile
        file.canonicalFile.parentFile == dir
    } catch (_: IOException) {
        false
    }

    private fun exactLocalModel(
        installed: List<ModelDescriptor>,
        query: String,
        normalized: String,
    ): ModelDescriptor? = installed.firstOrNull { it.id == query }
        ?: installed.firstOrNull { it.id == normalized }
        ?: installed.firstOrNull { it.filePath?.let(::File)?.name == query }

    private fun descriptorMatches(descriptor: ModelDescriptor, query: String, normalized: String): Boolean {
        if (descriptor.id.equals(query, ignoreCase = true)) return true
        if (descriptor.id.equals(normalized, ignoreCase = true)) return true
        if (descriptor.displayName.equals(query, ignoreCase = true)) return true
        if (descriptor.displayName.equals(normalized, ignoreCase = true)) return true
        val path = descriptor.filePath?.let(::File) ?: return false
        return path.name.equals(query, ignoreCase = true) ||
            path.name.equals("$query.gguf", ignoreCase = true) ||
            path.nameWithoutExtension.equals(query, ignoreCase = true) ||
            path.nameWithoutExtension.equals(normalized, ignoreCase = true) ||
            path.nameWithoutExtension.equals(query.removeSuffix(".gguf"), ignoreCase = true)
    }

    /** Best-effort family detection from a GGUF file name. */
    private fun inferFamily(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            "embeddinggemma-2" in lower || "embeddinggemma2" in lower -> "EmbeddingGemma 2"
            "qwen3-embedding" in lower -> "Qwen3-Embedding"
            "qwen3.5" in lower -> "Qwen3.5"
            "qwen3" in lower -> "Qwen3"
            "qwen2.5" in lower -> "Qwen2.5"
            "qwen2" in lower -> "Qwen2"
            "qwen" in lower -> "Qwen"
            "gemma-4" in lower || "gemma4" in lower || "gemma_4" in lower -> "Gemma 4"
            "gemma-3" in lower || "gemma3" in lower || "gemma_3" in lower -> "Gemma 3"
            "gemma-2" in lower || "gemma2" in lower -> "Gemma 2"
            "gemma" in lower -> "Gemma"
            "lfm3" in lower -> "LFM3"
            "exaone-4" in lower || "exaone4" in lower -> "EXAONE 4.0"
            "exaone" in lower -> "EXAONE"
            "granite-4" in lower || "granite4" in lower -> "Granite 4.2"
            "granite" in lower -> "Granite"
            "ministral-3" in lower || "ministral3" in lower -> "Ministral 3"
            "ministral" in lower -> "Ministral"
            "deepseek-r1" in lower || "deepseek_r1" in lower -> "DeepSeek-R1"
            "deepseek" in lower -> "DeepSeek"
            "llama-3.2" in lower || "llama3.2" in lower -> "Llama 3.2"
            "llama-3.1" in lower || "llama3.1" in lower -> "Llama 3.1"
            "llama-3" in lower || "llama3" in lower -> "Llama 3"
            "llama" in lower -> "Llama"
            "smollm2" in lower || "smol_lm2" in lower -> "SmolLM2"
            "smollm" in lower -> "SmolLM"
            "nomic" in lower -> "Nomic Embed"
            "phi-4" in lower || "phi4" in lower -> "Phi 4"
            "phi-3" in lower || "phi3" in lower -> "Phi 3"
            "mistral" in lower -> "Mistral"
            else -> UNKNOWN_FAMILY
        }
    }

    private fun inferQuantization(fileName: String): String {
        val stem = stripGgufSuffix(fileName)
        return QUANT_REGEX.find(stem)?.value?.uppercase() ?: "unknown"
    }

    private fun inferParamSize(fileName: String): String {
        val stem = stripGgufSuffix(fileName)
        return PARAM_REGEX.find(stem)?.groupValues?.getOrNull(1)?.uppercase() ?: ""
    }

    private fun inferThinking(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return ("qwen3" in lower && "embed" !in lower) || "deepseek-r1" in lower || "deepseek_r1" in lower ||
            "gemma-4" in lower || "gemma4" in lower || "gemma_4" in lower ||
            "lfm3" in lower || "exaone-4" in lower || "exaone4" in lower || "thinking" in lower
    }

    private fun inferEmbedding(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return "embed" in lower || "bge-" in lower || "gte-" in lower || "e5-" in lower ||
            "mxbai" in lower || "all-minilm" in lower
    }

    private fun inferDecisionModel(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return "systemone" in lower || "system-one" in lower || "decision" in lower ||
            "julia-1" in lower || lower.startsWith("laya") || lower.startsWith("d1-") ||
            "vllm-d3" in lower || lower.startsWith("lev-") || "nimble" in lower ||
            "openjev" in lower || "standardone" in lower
    }

    companion object {
        private val modelWrite = Mutex()
        private const val USER_AGENT = "PocketLLM/1.0 (Android; GGUF downloader)"
        private const val BUFFER_BYTES = 64 * 1024
        private const val EMIT_EVERY_BYTES = 256L * 1024L
        private const val DEFAULT_CONTEXT_LENGTH = 4096
        private const val DEFAULT_FAMILY = "llama"
        private const val UNKNOWN_FAMILY = "GGUF"
        private val GGUF_MAGIC = byteArrayOf(0x47, 0x47, 0x55, 0x46) // "GGUF"
        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""")
        private val UNSATISFIED_RANGE = Regex("""bytes \*/(\d+)""", RegexOption.IGNORE_CASE)
        private val SHA256_HEX = Regex("[0-9a-fA-F]{64}")
        private val QUANT_REGEX = Regex(
            """(?i)(IQ\d+[_A-Z0-9]*|Q\d+_K(?:_[A-Z0-9]+)?|Q\d+_\d+|Q\d+_K|Q8_0|F16|BF16|F32)""",
        )
        private val PARAM_REGEX = Regex(
            """(?i)(?:^|[-_])(E\d+B|\d+(?:\.\d+)?B|\d+(?:\.\d+)?M)(?=[-_]|\.gguf|$)""",
        )
    }
}

/**
 * Default download client: no overall call timeout (models are multi-gigabyte) but reasonable
 * connect/read timeouts so a stalled connection fails instead of hanging forever.
 */
private fun defaultDownloadClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .build()
