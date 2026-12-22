package com.pocketllm.api.data

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelRepositoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val item = ModelCatalog.models.first()

    private fun repository(client: OkHttpClient) = ModelRepository(
        modelsDir = temporary.root,
        onModelsRegistered = {},
        downloadClient = client,
        limits = ModelStorageLimits(1024, 2048, 1),
        openDocument = { error("not used for downloads") },
    )

    @Test
    fun catalogResolvesStoredFilenameAndStem() {
        ModelCatalog.models.forEach { model ->
            assertEquals(model, ModelCatalog.findByTagOrName(model.fileName.uppercase()))
            assertEquals(model, ModelCatalog.findByTagOrName(model.fileName.removeSuffix(".gguf")))
        }
    }

    @Test
    fun pauseWhileWaitingForHeadersKeepsResumableBytes() = runBlocking {
        val part = File(temporary.root, item.fileName + ".part")
        part.writeText("GGUF")
        lateinit var repository: ModelRepository
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("bytes=4-", chain.request().header("Range"))
            if (++calls == 1) {
                // The last response arrives just as the user pauses. It must not
                // change paused progress back to downloading or discard the part.
                repository.pauseDownload(item.ollamaTag)
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(206).message("Partial Content").header("Content-Range", "bytes 4-7/8")
                .body("data".toResponseBody()).build()
        }.build()
        repository = repository(client)
        launch { repository.downloadCatalogModel(item).collect {} }.join()
        val paused = repository.downloads.value[item.ollamaTag]
        assertEquals("paused", paused?.status)
        assertEquals(4L, paused?.downloadedBytes)
        assertTrue(part.exists())
        repository.downloadCatalogModel(item).collect {}
        assertEquals(2, calls)
        assertEquals("GGUFdata", File(temporary.root, item.fileName).readText())
        assertFalse(part.exists())
    }

    @Test
    fun cancelAfterRestartDiscardsPausedFileAndProgress() = runBlocking {
        val part = File(temporary.root, item.fileName + ".part")
        part.writeText("GGUF")
        val repository = repository(OkHttpClient.Builder().addInterceptor { error("No network expected") }.build())
        repository.scanLocalModels()
        assertEquals("paused", repository.downloads.value[item.ollamaTag]?.status)
        repository.cancelAndDeleteDownload(item.ollamaTag)
        assertFalse(part.exists())
        assertFalse(item.ollamaTag in repository.downloads.value)
    }

    @Test
    fun cancellingBlockedTransferCancelsHttpCallAndRemovesPartialFile() = runBlocking {
        val part = File(temporary.root, item.fileName + ".part")
        part.writeText("GGUF")
        lateinit var repository: ModelRepository
        var cancelled = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            repository.cancelDownload(item.ollamaTag)
            cancelled = chain.call().isCanceled()
            throw IOException("Stopped")
        }.build()
        repository = repository(client)
        launch { repository.downloadCatalogModel(item).collect {} }.join()
        assertTrue(cancelled)
        assertFalse(part.exists())
        assertFalse(item.ollamaTag in repository.downloads.value)
    }
}
