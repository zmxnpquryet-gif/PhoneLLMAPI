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
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelRepositoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val item = ModelCatalog.models.first()

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun repository(client: OkHttpClient) = ModelRepository(
        modelsDir = temporary.root,
        onModelsRegistered = {},
        downloadClient = client,
        limits = ModelStorageLimits(1024, 2048, 1),
        openDocument = { error("not used for downloads") },
    )

    private fun registryDownload(linkedETag: String?, contents: String) = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            if (request.url.host == "huggingface.co") {
                response.code(302).message("Found").body("".toResponseBody())
                    .header("Location", "https://cas-bridge.xethub.hf.co/download")
                if (linkedETag != null) response.header("X-Linked-ETag", linkedETag)
            } else {
                response.header("ETag", sha256("CDN storage key"))
                val range = request.header("Range")
                if (range == null) {
                    response.code(200).message("OK").body(contents.toResponseBody())
                } else {
                    assertEquals("bytes=7-", range)
                    response.code(206).message("Partial Content")
                        .header("Content-Range", "bytes 7-${contents.lastIndex}/${contents.length}")
                        .body(contents.drop(7).toResponseBody())
                }
            }
            response.build()
        }.build()

    @Test
    fun catalogResolvesStoredFilenameAndStem() {
        ModelCatalog.models.forEach { model ->
            assertEquals(model, ModelCatalog.findByTagOrName(model.fileName.uppercase()))
            assertEquals(model, ModelCatalog.findByTagOrName(model.fileName.removeSuffix(".gguf")))
        }
    }

    @Test
    fun deletingACatalogIdKeepsAnImportWithTheSameFilenameStem() = runBlocking {
        val entry = requireNotNull(ModelCatalog.findByTagOrName("embeddinggemma2"))
        val catalog = File(temporary.root, entry.fileName).apply { writeText("GGUFcatalog") }
        val imported = File(temporary.root, "${entry.ollamaTag}.gguf").apply { writeText("GGUFimport") }
        val partial = File(temporary.root, imported.name + ".part").apply { writeText("resumable") }
        val repository = repository(OkHttpClient())
        val models = repository.scanLocalModels()
        assertEquals(models.size, models.map { it.id }.distinct().size)
        assertEquals(catalog.absolutePath, models.single { it.id == entry.ollamaTag }.filePath)
        assertEquals(catalog.absolutePath, repository.findLocalModel(entry.ollamaTag + ":latest")?.filePath)

        assertTrue(repository.deleteModel(entry.ollamaTag))
        assertFalse(catalog.exists())
        assertEquals("GGUFimport", imported.readText())
        assertEquals("resumable", partial.readText())
        assertEquals(imported.absolutePath, repository.localModels.value.single().filePath)
    }

    @Test
    fun deletingAnImportedFilenameKeepsTheCatalogModelItResembles() = runBlocking {
        val entry = requireNotNull(ModelCatalog.findByTagOrName("embeddinggemma2"))
        val catalog = File(temporary.root, entry.fileName).apply { writeText("GGUFcatalog") }
        val imported = File(temporary.root, "${entry.ollamaTag}.gguf").apply { writeText("GGUFimport") }
        val repository = repository(OkHttpClient())
        repository.scanLocalModels()

        assertEquals(imported.absolutePath, repository.findLocalModel(imported.name)?.filePath)
        assertEquals(null, repository.findLocalModel(entry.ollamaTag.uppercase()))
        assertFalse(repository.deleteModel(entry.ollamaTag.uppercase()))
        assertTrue(repository.deleteModel(imported.name))
        assertFalse(imported.exists())
        assertEquals("GGUFcatalog", catalog.readText())
        assertEquals(catalog.absolutePath, repository.localModels.value.single().filePath)
    }

    @Test
    fun caseDistinctImportsResolveExactlyBeforeMatchingAliases() = runBlocking {
        val first = File(temporary.root, "Notes.gguf").apply { writeText("GGUFfirst") }
        val second = File(temporary.root, "notes.gguf")
        org.junit.Assume.assumeTrue("Requires case-sensitive storage", second.createNewFile())
        second.writeText("GGUFsecond")
        val repository = repository(OkHttpClient())
        val models = repository.scanLocalModels()
        assertEquals(2, models.size)
        for (model in models) {
            val name = File(requireNotNull(model.filePath)).name
            assertEquals(model, repository.findLocalModel(model.id))
            assertEquals(model, repository.findLocalModel(name))
        }
        assertFalse(repository.deleteModel("NOTES"))
        assertTrue(repository.deleteModel(second.name))
        assertEquals("GGUFfirst", first.readText())
        assertFalse(second.exists())
        assertEquals(first.absolutePath, repository.localModels.value.single().filePath)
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
    fun mismatchedResumedPrefixOrFullBodyIsDiscardedBeforeSuccess() = runBlocking {
        val contents = "GGUFnew-data"
        val linkedETag = "\"${sha256(contents)}\""
        val part = File(temporary.root, item.fileName + ".part")
        for (resume in listOf(true, false)) {
            if (resume) part.writeText("GGUFold")
            val remote = if (resume) contents else "GGUFbad-data"
            val repository = repository(registryDownload(linkedETag, remote))
            repository.scanLocalModels()
            val statuses = mutableListOf<String>()
            val failure = assertFailsWith<IOException> {
                repository.downloadCatalogModel(item).collect { statuses.add(it.status) }
            }
            assertTrue(failure.message.orEmpty().contains("SHA-256"))
            assertFalse("success" in statuses)
            assertFalse(part.exists())
            assertFalse(File(temporary.root, item.fileName).exists())
            assertTrue(repository.localModels.value.isEmpty())
            assertEquals("failed", repository.downloads.value[item.ollamaTag]?.status)
        }
    }

    @Test
    fun resumedPrefixMatchingRegistryDigestIsInstalled() = runBlocking {
        val contents = "GGUFnew-data"
        val part = File(temporary.root, item.fileName + ".part").apply { writeText("GGUFnew") }
        val repository = repository(registryDownload(sha256(contents), contents))
        repository.scanLocalModels()
        repository.downloadCatalogModel(item).collect {}
        assertEquals(contents, File(temporary.root, item.fileName).readText())
        assertFalse(part.exists())
        assertEquals("completed", repository.downloads.value[item.ollamaTag]?.status)
    }

    @Test
    fun cdnObjectIdentifierIsNotARegistryDigest() = runBlocking {
        val contents = "GGUFnew-data"
        val repository = repository(registryDownload(null, contents))
        repository.downloadCatalogModel(item).collect {}
        assertEquals(contents, File(temporary.root, item.fileName).readText())
        assertEquals("completed", repository.downloads.value[item.ollamaTag]?.status)
    }

    @Test
    fun completePartialAfterRestartUsesRegistryDigestAndSkipsRedownload() = runBlocking {
        val contents = "GGUFdata"
        val part = File(temporary.root, item.fileName + ".part").apply { writeText(contents) }
        val ranges = mutableListOf<String?>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            ranges += request.header("Range")
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            when {
                request.header("Range") == null -> response.code(200).message("OK").body(contents.toResponseBody())
                request.url.host == "huggingface.co" -> response.code(302).message("Found")
                    .header("Location", "https://cas-bridge.xethub.hf.co/download")
                    .header("X-Linked-ETag", "\"" + sha256(contents) + "\"").body("".toResponseBody())
                else -> response.code(416).message("Range Not Satisfiable")
                    .header("Content-Range", "bytes */8").body("".toResponseBody())
            }.build()
        }.build()
        val repository = repository(client)
        repository.scanLocalModels()
        repository.downloadCatalogModel(item).collect {}
        assertEquals(listOf<String?>("bytes=8-", "bytes=8-"), ranges)
        assertEquals(contents, File(temporary.root, item.fileName).readText())
        assertFalse(part.exists())
        assertEquals("completed", repository.downloads.value[item.ollamaTag]?.status)
        assertEquals(item.ollamaTag, repository.localModels.value.single().id)
    }

    @Test
    fun unverifiedOrStalePartialRestartsWithoutRange() = runBlocking {
        val contents = "GGUFdata"
        val tag = "\"" + sha256(contents) + "\""
        val cases = listOf(
            Triple(contents, "bytes */9", tag),
            Triple(contents, "bytes */8", null),
            Triple(contents, "bytes */8", "W/$tag"),
            Triple("GGUFold!", "bytes */8", tag),
            Triple("bad-data", "bytes */8", sha256("bad-data")),
            Triple(contents, "bytes 0-7/8", tag),
        )
        for ((local, range, etag) in cases) {
            val part = File(temporary.root, item.fileName + ".part").apply { writeText(local) }
            val ranges = mutableListOf<String?>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                ranges += request.header("Range")
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                if (request.header("Range") != null) {
                    response.code(416).message("Range Not Satisfiable").header("Content-Range", range)
                        .body("".toResponseBody())
                    if (etag != null) response.header("ETag", etag)
                } else {
                    response.code(200).message("OK").body(contents.toResponseBody())
                }
                response.build()
            }.build()
            val repository = repository(client)
            repository.downloadCatalogModel(item).collect {}
            assertEquals(listOf("bytes=8-", null), ranges)
            val model = File(temporary.root, item.fileName)
            assertEquals(contents, model.readText())
            assertFalse(part.exists())
            assertTrue(model.delete())
        }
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
