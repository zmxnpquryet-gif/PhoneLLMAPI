package com.pocketllm.api.data

import com.pocketllm.api.system.ClientSnippetGenerator
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkAndStorageTest {
    @Test
    fun defaultsRequireAKeyOnLoopbackAndDoNotAdvertise() {
        val settings = AppSettings(apiKey = "sample-key")
        val config = settings.toServerConfig()
        assertEquals("127.0.0.1", config.host)
        assertTrue(config.requireAuth)
        assertEquals(setOf("sample-key"), config.apiKeys)
        assertTrue(config.corsAllowedOrigins.isEmpty())
        assertFalse(settings.enableMdns)
        assertEquals(listOf("*"), settings.copy(allowCorsAll = true).toServerConfig().corsAllowedOrigins)
    }

    @Test
    fun onlyRuntimeKeyReferencesAppearInExamples() {
        val url = "http://127.0.0.1:11434"
        val snippets = listOf(
            ClientSnippetGenerator.curlOllamaChat(url, "test"),
            ClientSnippetGenerator.curlOpenAiChat(url, "test"),
            ClientSnippetGenerator.curlSystemOne(url, "test"),
            ClientSnippetGenerator.pythonOllama(url, "test"),
            ClientSnippetGenerator.pythonOpenAi(url, "test"),
        )
        for (snippet in snippets) {
            assertTrue("PHONE_LLM_API_KEY" in snippet)
            assertFalse("sk-pocket-" in snippet)
        }
        assertFailsWith<IllegalArgumentException> {
            ClientSnippetGenerator.curlOllamaChat("http://example.org:11434", "test")
        }
    }

    @Test
    fun validateInitialAndRedirectUrlsWithoutConnecting() {
        ModelCatalog.models.forEach { RegistryPolicy.validate(it.directDownloadUrl.toHttpUrl(), false) }
        val cdn = "https://cas-bridge.xethub.hf.co/download".toHttpUrl()
        RegistryPolicy.validate(cdn, true)
        assertFailsWith<IllegalArgumentException> { RegistryPolicy.validate(cdn, false) }
        for (url in listOf(
            "http://huggingface.co/a/b/resolve/main/test.gguf",
            "https://example.org/test.gguf",
            "https://huggingface.co:8080/a/b/resolve/main/test.gguf",
            "https://user@huggingface.co/a/b/resolve/main/test.gguf",
            "https://127.0.0.1/test.gguf",
        )) {
            for (redirect in listOf(false, true)) {
                assertFailsWith<IllegalArgumentException> { RegistryPolicy.validate(url.toHttpUrl(), redirect) }
            }
        }
    }

    @Test
    fun dnsRejectsMixedPublicAndNonPublicResults() {
        val public = InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1))
        fun resolver(vararg addresses: InetAddress) = RegistryPolicy.dns(object : Dns {
            override fun lookup(hostname: String) = addresses.toList()
        })
        assertEquals(listOf(public), resolver(public).lookup("huggingface.co"))
        for (literal in listOf("127.0.0.1", "192.168.1.1", "100.64.0.1", "169.254.1.1", "::1", "fd00::1", "fe80::1")) {
            val address = InetAddress.getByName(literal)
            assertFailsWith<UnknownHostException> { resolver(public, address).lookup("huggingface.co") }
        }
    }

    @Test
    fun checkEveryWriteIncludingResumedBytesAndFreeSpace() {
        val limits = ModelStorageLimits(perModelBytes = 80, totalBytes = 100, reserveBytes = 10)
        val dir = Files.createTempDirectory("model-storage").toFile()
        try {
            val part = File(dir, "test.part").apply { writeBytes(ByteArray(50)) }
            assertEquals(80L, limits.fileLimit(dir, part))
            File(dir, "other.gguf").writeBytes(ByteArray(40))
            val allowed = limits.fileLimit(dir, part)
            assertEquals(60L, allowed)
            limits.checkWrite(allowed, 50, 10, 20)
            assertFailsWith<IOException> { limits.checkWrite(allowed, 50, 11, 100) }
            assertFailsWith<IOException> { limits.checkWrite(allowed, 50, 10, 19) }
            assertFailsWith<IOException> { limits.checkWrite(allowed, 50, Long.MAX_VALUE, Long.MAX_VALUE) }
        } finally {
            dir.deleteRecursively()
        }
    }
}
