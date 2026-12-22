package com.pocketllm.api.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PlaygroundStreamTest {
    private val assistant = PlaygroundMessage("turn", "assistant", "", isStreaming = true)

    @Test
    fun fastStreamPublishesAtMostTwentyInterimSnapshotsPerSecond() = runTest {
        val updates = mutableListOf<PlaygroundMessage>()
        val stream = PlaygroundStream(assistant, this, { testScheduler.currentTime }) { updates += it }
        repeat(1_000) {
            stream.append("가", "")
            advanceTimeBy(1)
        }
        val final = assertNotNull(stream.finish())
        advanceUntilIdle()
        assertEquals(20, updates.size)
        assertEquals("가", updates.first().content)
        assertEquals("가".repeat(1_000), final.content)
        assertFalse(final.isStreaming)
    }

    @Test
    fun firstTokenIsImmediateAndPendingTextAppearsEvenWhenProducerPauses() = runTest {
        val updates = mutableListOf<PlaygroundMessage>()
        val stream = PlaygroundStream(assistant, this, { testScheduler.currentTime }) { updates += it }
        stream.append("", "")
        stream.append("", "A")
        assertEquals("A", updates.single().thinking)
        stream.append("", "B")
        stream.append("Hi", "")
        advanceTimeBy(50)
        assertEquals(1, updates.size)
        runCurrent()
        assertEquals("AB", updates.last().thinking)
        assertEquals("Hi", updates.last().content)
        advanceTimeBy(500)
        stream.append("!", "")
        assertEquals("Hi!", updates.last().content)
        assertSame(updates[1].thinking, updates.last().thinking)
    }

    @Test
    fun finishPreservesBothPendingChannelsAndMetricsAndRejectsLateTokens() = runTest {
        val updates = mutableListOf<PlaygroundMessage>()
        val stream = PlaygroundStream(assistant, this, { testScheduler.currentTime }) { updates += it }
        stream.append("", "A")
        stream.append("B", "C")
        stream.setMetrics(23.5, 100L)
        val final = assertNotNull(stream.finish())
        stream.append("late", "late")
        advanceUntilIdle()
        assertNull(stream.finish())
        assertEquals(1, updates.size)
        assertEquals("AC", final.thinking)
        assertEquals("B", final.content)
        assertEquals(23.5, final.tokensPerSecond)
        assertEquals(100L, final.latencyMs)
        assertFalse(final.isStreaming)
    }

    @Test
    fun terminalUpdateKeepsHistoryAndPreventsStaleWritesAfterStopClearOrNewTurn() {
        val user = PlaygroundMessage("user", "user", "Hello")
        val active = PocketLlmUiState(
            playgroundMessages = listOf(user, assistant),
            playgroundGenerating = true,
        )
        val final = assistant.copy(content = "Partial", isStreaming = false)
        val stopped = active.withAssistantReply(final, "error")
        assertEquals(listOf(user, final), stopped.playgroundMessages)
        assertEquals("error", stopped.statusBannerMessage)
        assertFalse(stopped.playgroundGenerating)
        assertSame(stopped, stopped.withAssistantReply(assistant))
        val cleared = PocketLlmUiState()
        assertSame(cleared, cleared.withAssistantReply(final, "stale"))
        val next = active.copy(playgroundMessages = listOf(assistant.copy(id = "new")))
        assertSame(next, next.withAssistantReply(final, "stale"))
    }
}
