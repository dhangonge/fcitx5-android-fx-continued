/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.clipboard.searchClipboardEntries
import org.fcitx.fcitx5.android.data.clipboard.searchMediaEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardManagementTest {
    @Test
    fun storedCategoryUsesTheExistingNamesAndFallsBackToAll() {
        for (category in ClipboardCategory.entries) {
            assertEquals(category, ClipboardCategory.fromPreference(category.name))
        }
        assertEquals(ClipboardCategory.All, ClipboardCategory.fromPreference(""))
        assertEquals(ClipboardCategory.All, ClipboardCategory.fromPreference("unknown"))
    }

    @Test
    fun oldSnackbarCannotConsumeNewDeletions() {
        val pending = ClipboardPendingDeletion<Any>()
        val first = Any()
        val second = Any()
        assertEquals(1, pending.append(listOf(1)))
        pending.attach(first)
        assertEquals(3, pending.append(listOf(2, 3, 2)))
        pending.attach(second)
        assertTrue(pending.take(first).isEmpty())
        val restored = pending.take(second)
        pending.append(listOf(4))
        assertTrue(pending.take(second).isEmpty())
        assertEquals(listOf(1, 2, 3), restored)
        assertEquals(listOf(4), pending.take())
        assertTrue(pending.take().isEmpty())
    }

    @Test
    fun clipboardAndOverlayOwnSeparateUndoBatches() {
        val manager = ClipboardPendingDeletion<Any>()
        val search = ClipboardPendingDeletion<Any>()
        val undo = Any()
        manager.append(listOf(7, 8))
        manager.attach(Any())
        search.append(listOf(12))
        search.attach(undo)
        assertEquals(listOf(7, 8), manager.take())
        assertEquals(listOf(12), search.take(undo))
    }

    @Test
    fun mediaUsesTheSameCategoriesAsHistory() {
        val entries = listOf(
            ClipboardEntry(id = 1, text = "file:///test.jpg", timestamp = 1, pinned = true),
            ClipboardEntry(id = 2, text = "content://images/test.jpg", timestamp = 2,
                source = ClipboardEntry.SOURCE_REMOTE),
            ClipboardEntry(id = 3, text = "content://images/test.png", timestamp = 3,
                source = ClipboardEntry.SOURCE_REMOTE, pinned = true),
            ClipboardEntry(id = 4, text = "test.jpg", timestamp = 4)
        )
        fun matches(category: ClipboardCategory, query: String = "") =
            searchMediaEntries(entries, query, category) { it.text.substringAfterLast('/') }.map { it.id }

        assertEquals(listOf(3, 2, 1), matches(ClipboardCategory.All))
        assertEquals(listOf(3, 1), matches(ClipboardCategory.Favorites))
        assertEquals(listOf(3, 2), matches(ClipboardCategory.Remote))
        assertTrue(matches(ClipboardCategory.Local).isEmpty())
        assertEquals(listOf(2, 1), matches(ClipboardCategory.Media, " JPG "))
        assertEquals(listOf(3), matches(ClipboardCategory.Favorites, "png"))
    }

    @Test
    fun automaticFallbackOnlyAppliesToImplicitLocalSearch() = runBlocking {
        val calls = mutableListOf<ClipboardCategory>()
        suspend fun search(category: ClipboardCategory, fallback: Boolean) =
            searchClipboardEntries("  hello  ", category, fallback) { target, query ->
                assertEquals("hello", query)
                calls += target
                emptyList()
            }
        assertTrue(search(ClipboardCategory.Local, true).usedAutomaticFallback)
        assertEquals(listOf(ClipboardCategory.Local, ClipboardCategory.All), calls)
        calls.clear()
        assertFalse(search(ClipboardCategory.Local, false).usedAutomaticFallback)
        assertFalse(search(ClipboardCategory.Remote, true).usedAutomaticFallback)
        assertEquals(listOf(ClipboardCategory.Local, ClipboardCategory.Remote), calls)
    }

    @Test
    fun splitSelectionPreservesSourceOffsetsOnWindowsLineEndings() {
        val text = "first\r\nsecond third\r\n😀"
        val tokens = ClipboardTextTokenizer.tokenize(text)
        assertEquals(listOf("first", "second", "third", "😀"), tokens.map { it.text })
        tokens.forEach { assertEquals(it.text, text.substring(it.start, it.end)) }
        assertEquals("first\nsecond third\n😀", ClipboardTextTokenizer.joinSelection(text, tokens))
    }
}
