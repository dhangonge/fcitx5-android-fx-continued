/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class VoiceSessionTranscriptTest {
    @Test
    fun combinesSegmentsCorrectsAndSubmitsOnlyOnce() = runBlocking {
        val transcript = VoiceSessionTranscript()
        transcript.append("第一段")
        transcript.append("第二段")
        val committed = mutableListOf<String>()
        var calls = 0
        suspend fun end() {
            transcript.finish(correct = { original ->
                calls++
                assertEquals("第一段第二段", original)
                "纠正后的整句"
            })?.let { committed.add(it.text) }
        }
        end()
        end()
        assertEquals(1, calls)
        assertEquals(listOf("纠正后的整句"), committed)
    }

    @Test
    fun timeoutFallsBackToOriginalOnlyOnce() = runBlocking {
        val transcript = VoiceSessionTranscript().apply { append("原文") }
        val result = transcript.finish(timeoutMs = 1, correct = { delay(100); "晚到结果" })!!
        assertEquals("原文", result.text)
        assertTrue(result.fallback)
        assertNull(transcript.finish(correct = { "重复结果" }))
    }

    @Test
    fun errorAndEmptyResponsePreserveOriginal() = runBlocking {
        for (operation in listOf<suspend (String) -> String>({ throw IllegalStateException() }, { "" })) {
            val result = VoiceSessionTranscript().apply { append("原文") }.finish(correct = operation)!!
            assertEquals("原文", result.text)
            assertTrue(result.fallback)
        }
    }

    @Test
    fun cancellationNeverFallsBackOrCommits() = runBlocking {
        val transcript = VoiceSessionTranscript().apply { append("原文") }
        val entered = CompletableDeferred<Unit>()
        val committed = mutableListOf<String>()
        val request = launch {
            transcript.finish(correct = { entered.complete(Unit); awaitCancellation() })?.let { committed.add(it.text) }
        }
        entered.await()
        request.cancelAndJoin()
        assertTrue(committed.isEmpty())
        assertNull(transcript.finish(correct = null))
    }

    @Test
    fun disabledCorrectionKeepsOriginalWithoutFallback() = runBlocking {
        val transcript = VoiceSessionTranscript().apply { append("原文") }
        val result = transcript.finish(correct = null)!!
        assertEquals("原文", result.text)
        assertFalse(result.fallback)
    }
}
