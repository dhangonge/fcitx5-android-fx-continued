/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException

class ClipboardPasteTest {
    @Test
    fun onlyConcreteContentTypesCanMatchAnEditor() {
        assertTrue(acceptsClipboardMedia(arrayOf("text/*", "image/png"), "image/png"))
        assertTrue(acceptsClipboardMedia(arrayOf("image/*"), "image/jpeg"))
        assertTrue(acceptsClipboardMedia(arrayOf("*/*"), "application/pdf"))
        assertFalse(acceptsClipboardMedia(arrayOf("image/png"), "image/jpeg"))
        assertFalse(acceptsClipboardMedia(arrayOf("image/*"), "image2/png"))
        assertFalse(acceptsClipboardMedia(arrayOf("*/*"), "image/*"))
        assertFalse(acceptsClipboardMedia(arrayOf("*/*"), "unknown"))
        assertFalse(acceptsClipboardMedia(arrayOf("*/*"), "image/"))
    }

    @Test
    fun textOnlyEditorDoesNotOpenMedia() = runBlocking {
        val result = pasteClipboardMedia(emptyArray(), { true }) {
            throw AssertionError("Media was opened")
        }
        assertEquals(ClipboardPasteResult.Unsupported, result)
    }

    @Test
    fun actualFileTypeIsCheckedBeforeAnyGrantOrCommit() = runBlocking {
        var commits = 0
        suspend fun paste(type: String) = pasteClipboardMedia(arrayOf("image/*"), { true }) {
            PreparedClipboardMedia(type) { commits++; true }
        }
        assertEquals(ClipboardPasteResult.Unsupported, paste("application/pdf"))
        assertEquals(0, commits)
        assertEquals(ClipboardPasteResult.Committed, paste("image/png"))
        assertEquals(1, commits)
    }

    @Test
    fun focusChangeWhileReadingDoesNotCommitToEitherEditor() = runBlocking {
        var current = true
        val result = pasteClipboardMedia(arrayOf("image/*"), { current }) {
            current = false
            PreparedClipboardMedia("image/png") { throw AssertionError("Unexpected commit") }
        }
        assertEquals(ClipboardPasteResult.Stale, result)
    }

    @Test
    fun missingCacheAndRejectedAccessAreNotSuccessfulPastes() = runBlocking {
        suspend fun paste(prepare: suspend () -> PreparedClipboardMedia?) =
            pasteClipboardMedia(arrayOf("image/*"), { true }, prepare = prepare)

        assertEquals(ClipboardPasteResult.Failed, paste { null })
        assertEquals(ClipboardPasteResult.Failed, paste { throw FileNotFoundException() })
        assertEquals(ClipboardPasteResult.Rejected, paste { PreparedClipboardMedia("image/png") { false } })
        assertEquals(ClipboardPasteResult.Rejected, paste {
            PreparedClipboardMedia("image/png") { throw SecurityException() }
        })
    }

    @Test
    fun undeclaredImagesUseExactlyOneAttemptAndFilesStayGated() = runBlocking {
        var commits = 0
        suspend fun paste(type: String, accept: Boolean, types: Array<String> = emptyArray()) =
            pasteClipboardMedia(types, { true }, tryUndeclaredImage = true) {
                PreparedClipboardMedia(type) { commits++; accept }
            }

        assertEquals(ClipboardPasteResult.Committed, paste("image/png", true))
        assertEquals(ClipboardPasteResult.Rejected, paste("image/png", false))
        assertEquals(ClipboardPasteResult.Rejected, paste("image/jpeg", false, arrayOf("image/png")))
        assertEquals(3, commits)
        assertEquals(ClipboardPasteResult.Unsupported, paste("application/pdf", true))
        assertEquals(ClipboardPasteResult.Unsupported, paste("image/*", true))
        assertEquals(3, commits)
    }

    @Test
    fun noFallbackForStaleEditorOrMissingFile() = runBlocking {
        var current = true
        assertEquals(ClipboardPasteResult.Failed, pasteClipboardMedia(emptyArray(), { true }, true) { null })
        assertEquals(ClipboardPasteResult.Stale, pasteClipboardMedia(emptyArray(), { current }, true) {
            current = false
            PreparedClipboardMedia("image/jpeg") { error("stale connection") }
        })
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotReportedAsAFileError() {
        runBlocking {
            pasteClipboardMedia(arrayOf("image/*"), { true }) { throw CancellationException() }
        }
    }

    @Test
    fun repeatedTapsDoNotQueueCopiesAndClosingCancelsAnInFlightPaste() = runBlocking {
        val job = ClipboardPasteJob(this)
        val opened = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<Unit>()
        val pasted = mutableListOf<Int>()
        job.start {
            opened.complete(Unit)
            ready.await()
            pasted += 1
        }
        opened.await()
        job.start { pasted += 2 }
        yield()
        job.cancel()
        ready.complete(Unit)
        job.start { pasted += 3 }
        yield()
        assertEquals(listOf(3), pasted)
    }
}
