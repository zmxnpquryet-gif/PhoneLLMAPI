package com.pocketllm.api.jni

import com.pocketllm.api.engine.ModelLoadConfig
import com.pocketllm.api.engine.NativeGenParams
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Opt-in JNI smoke test. Supply a host JNI build on java.library.path and a small decoder GGUF. */
class NativeContextTest {
    private val bridge = NativeLlamaBridge()
    private val prompt = "Once upon a time there was a little dog"

    private fun load(): Long {
        val path = System.getenv("POCKETLLM_TEST_GGUF")
        assumeNotNull(path)
        assertTrue(bridge.initBackend(null))
        val config = ModelLoadConfig(
            contextLength = 512, batchSize = 64, ubatchSize = 32,
            decodeThreads = 2, prefillThreads = 2,
        )
        val handle = bridge.loadModel(requireNotNull(path), config)
        assertTrue(handle != 0L)
        return handle
    }

    @Test
    fun releaseAndRebuildContext() {
        val handle = load()
        try {
            val metadata = bridge.getModelMetadata(handle)
            assertTrue(metadata.effectiveContextLength > 0)
            assertTrue(metadata.effectiveKvCacheType != null)
            fun generate(prompt: String): Int {
                val stats = bridge.generateStream(
                    handle, prompt.toByteArray(), NativeGenParams(maxTokens = 2, temperature = 0f),
                ) {
                    // Reentrant maintenance from a callback cannot free a running decoder.
                    assertFalse(bridge.releaseInferenceContext(handle))
                    true
                }
                assertFalse(stats.cancelled)
                assertTrue(stats.promptTokens > 1)
                return stats.kvReusedTokens
            }
            assertEquals(0, generate(prompt))
            assertTrue(generate(prompt) > 0)
            assertTrue(generate("Once upon a time there was a little cat") > 0)
            repeat(3) {
                assertTrue(bridge.releaseInferenceContext(handle))
                assertTrue(bridge.releaseInferenceContext(handle))
                assertFalse(bridge.isContextReady(handle))
                assertEquals(0, bridge.getKvCacheTokenCount(handle))
                assertEquals(metadata, bridge.getModelMetadata(handle))
                bridge.updateThreads(handle, 2, 3, 0)
                assertTrue(bridge.ensureInferenceContext(handle))
                assertTrue(bridge.isContextReady(handle))
                assertEquals(0, generate(prompt))
                assertTrue(bridge.ensureInferenceContext(handle))
                assertTrue(generate(prompt) > 0)
            }
            assertTrue(bridge.embed(handle, prompt.toByteArray()).isNotEmpty())
            assertEquals(0, generate(prompt))
            assertEquals(3, bridge.scoreNextTokenLogits(handle, prompt.toByteArray(), arrayOf("a", "b")).size)
            assertEquals(0, generate(prompt))
            bridge.clearKvCache(handle)
            assertEquals(0, generate(prompt))
            assertTrue(bridge.releaseInferenceContext(handle))
        } finally {
            bridge.unloadModel(handle)
        }
        assertFalse(bridge.isContextReady(handle))
        assertFalse(bridge.ensureInferenceContext(handle))
        bridge.cancel(handle)
        bridge.unloadModel(handle)
    }

    @Test
    fun unloadInvalidatesHandleWhileAnOutstandingCallbackPinsTheSession() {
        val handle = load()
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val stream = FutureTask {
            bridge.generateStream(handle, prompt.toByteArray(), NativeGenParams(maxTokens = 2, temperature = 0f)) {
                entered.countDown()
                resume.await(10, TimeUnit.SECONDS)
                false
            }
        }
        Thread(stream).start()
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            bridge.cancel(handle)
            assertFalse(bridge.releaseInferenceContext(handle))
            assertTrue(bridge.isContextReady(handle))
            bridge.unloadModel(handle)
            assertFalse(bridge.isContextReady(handle))
            assertFalse(bridge.ensureInferenceContext(handle))
        } finally {
            resume.countDown()
            stream.get(10, TimeUnit.SECONDS)
            bridge.unloadModel(handle)
        }
    }
}
