/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KeySoundStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun importsAreStagedAndNameCollisionsDoNotOverwriteFiles() = runBlocking {
        val store = KeySoundStore(folder.newFolder())
        val name = store.import("path/to/轻点.wav", "first".byteInputStream()) {
            assertTrue(store.names().isEmpty())
            it.readText() == "first"
        }
        assertEquals("轻点.wav", name)
        val second = store.import("轻点.wav", "second".byteInputStream()) { true }
        assertEquals("轻点 (2).wav", second)
        assertEquals("first", store.file(name)?.readText())
        assertEquals("second", store.file(second)?.readText())
        assertEquals(setOf(name, second), store.names().toSet())
    }

    @Test fun failedOrCancelledDecodeLeavesNoTemporaryFiles() = runBlocking {
        val directory = folder.newFolder()
        val store = KeySoundStore(directory)
        store.import("tick.ogg", "test".byteInputStream()) { true }
        assertTrue(runCatching { store.import("tick.ogg", "bad".byteInputStream()) { false } }.isFailure)
        val cancelled = runCatching {
            store.import("tick.ogg", "new".byteInputStream()) { throw CancellationException() }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertEquals(listOf("tick.ogg"), directory.list()?.toList())
        assertEquals("test", store.file("tick.ogg")?.readText())
    }

    @Test fun rejectsEmptyAndOversizeStreamsBeforeDecode() = runBlocking {
        val store = KeySoundStore(folder.newFolder())
        var decoded = false
        for (size in listOf(0, KeySoundStore.MAX_BYTES + 1)) {
            assertTrue(runCatching {
                store.import("audio", ByteArray(size).inputStream()) { decoded = true; true }
            }.isFailure)
        }
        assertFalse(decoded)
        assertTrue(store.names().isEmpty())
        store.import("audio", ByteArray(KeySoundStore.MAX_BYTES).inputStream()) { true }
        assertEquals(KeySoundStore.MAX_BYTES.toLong(), store.file("audio")?.length())
    }

    @Test fun importedPreferencesCannotPointOutsideTheSoundDirectory() = runBlocking {
        val directory = folder.newFolder()
        val store = KeySoundStore(directory)
        val outside = folder.newFile("outside.wav")
        File(directory, ".hidden").writeText("hidden")
        for (name in listOf(outside.path, "../outside.wav", "..\\outside.wav", ".hidden", "")) {
            assertNull(store.file(name))
        }
        val imported = store.import("../outside.wav", "new".byteInputStream()) { true }
        assertEquals("outside.wav", imported)
        assertEquals(0L, outside.length())
        assertEquals(listOf("outside.wav"), store.names())
    }
}
