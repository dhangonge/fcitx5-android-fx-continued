/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.phrases

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.io.ByteArrayOutputStream

class PhraseBookTest {
    @get:Rule val tmp = TemporaryFolder()
    private val group = PhraseGroup("g", "Home")
    private val first = SavedPhrase("1", "Address", "  中\n文\n", "g", false)
    private val second = SavedPhrase("2", "Title", "Call", null, true)
    private val third = SavedPhrase("3", "", "Phone", "g", false)
    private val book = PhraseBook(1, listOf(group), listOf(first, second, third))

    @Test
    fun bodyIsExactAndSearchMatchesTitlesAndContents() {
        val read = PhraseBook.read(book.bytes().inputStream())
        assertEquals(book, read)
        assertEquals(listOf(second, first, third), read.filter(null))
        assertEquals(listOf(first), read.filter(null, "addREss"))
        assertEquals(listOf(first), read.filter("g", "文"))
        assertTrue(read.filter("g", "call").isEmpty())
        assertEquals(listOf(third, first), read.reorder("g", listOf("3", "1")).filter("g"))
        assertThrows(IllegalArgumentException::class.java) { read.reorder(null, listOf("1", "2", "3")) }
        assertEquals(3, read.removeGroup("g").phrases.count { it.groupId == null })
    }

    @Test
    fun repeatedMergeDoesNotOverwriteOrDuplicateEitherEdit() {
        val imported = book.copy(groups = listOf(group.copy(name = "Office")),
            phrases = listOf(first.copy(body = "Other"), second))
        val merged = book.merge(imported)
        assertEquals(merged, merged.merge(imported))
        assertEquals(2, merged.groups.size)
        assertEquals(4, merged.phrases.size)
        assertEquals(first, merged.phrases.first())
        assertEquals("Other", merged.phrases.last().body)
        assertEquals(merged.groups.last().id, merged.phrases.last().groupId)
    }

    @Test
    fun invalidOrCancelledRestoreDoesNotTouchLiveBook() = runBlocking {
        val dir = tmp.newFolder()
        val store = PhraseStore(dir)
        store.update { book }
        val backup = ByteArrayOutputStream()
        ZipOutputStream(backup).use { store.backup(it) }
        val staged = tmp.newFolder()
        val target = ZipInputStream(backup.toByteArray().inputStream()).use { input ->
            staged.resolve(input.nextEntry.name).apply {
                parentFile!!.mkdirs()
                writeBytes(input.readBytes())
            }
        }
        store.update { it.save(first.copy(body = "new"), first) }
        val before = store.read()
        assertThrows(IllegalStateException::class.java) {
            store.restore(staged) { error("cancel") }
        }
        assertEquals(before, PhraseStore(dir).read())
        assertEquals(4, target.inputStream().use(PhraseBook::read).phrases.size)
        target.writeText("{")
        assertThrows(IllegalArgumentException::class.java) { store.restore(staged) { error("unexpected") } }
        assertEquals(before, PhraseStore(dir).read())
    }

    @Test
    fun invalidIdsAndFailedEditLeaveOriginalIntact() = runBlocking {
        val dir = tmp.newFolder()
        val store = PhraseStore(dir)
        store.update { book }
        assertTrue(runCatching { store.update { it.copy(phrases = listOf(first, first)) } }.isFailure)
        assertTrue(runCatching { store.update { it.copy(groups = emptyList()) } }.isFailure)
        assertTrue(runCatching { store.update { it.save(first, first.copy(title = "stale")) } }.isFailure)
        assertEquals(book, PhraseStore(dir).read())
    }
}
