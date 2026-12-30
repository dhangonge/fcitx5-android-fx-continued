/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 * Ported from the swan (天鹅) fork: https://github.com/boomker/fcitx5-android
 */
package org.fcitx.fcitx5.android.data.clipboard

import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry

enum class ClipboardSearchDismissReason {
    ResultClick,
    Explicit
}

fun shouldDismissClipboardSearch(
    pinned: Boolean,
    reason: ClipboardSearchDismissReason
): Boolean = !pinned || reason == ClipboardSearchDismissReason.Explicit

fun clipboardSearchCommitText(entry: ClipboardEntry, pinned: Boolean): String =
    if (pinned && !entry.isUriEntry()) "${entry.text}\n" else entry.text

fun searchMediaEntries(
    entries: List<ClipboardEntry>,
    query: String,
    category: ClipboardCategory,
    resolveFileName: (ClipboardEntry) -> String?
): List<ClipboardEntry> {
    val normalizedQuery = query.trim()
    return entries.asSequence()
        .filter(ClipboardEntry::isUriEntry)
        .filter {
            when (category) {
                ClipboardCategory.Local -> false
                ClipboardCategory.Favorites -> it.pinned
                ClipboardCategory.Remote -> it.source == ClipboardEntry.SOURCE_REMOTE
                ClipboardCategory.All, ClipboardCategory.Media, is ClipboardCategory.Custom -> true
            }
        }
        .filter {
            normalizedQuery.isEmpty() ||
                resolveFileName(it)?.contains(normalizedQuery, ignoreCase = true) == true
        }
        .sortedByDescending(ClipboardEntry::timestamp)
        .toList()
}

fun mergeClipboardSearchEntries(
    textEntries: List<ClipboardEntry>,
    mediaEntries: List<ClipboardEntry>
): List<ClipboardEntry> = (textEntries + mediaEntries)
    .sortedByDescending(ClipboardEntry::timestamp)

data class ClipboardSearchResult(
    val category: ClipboardCategory,
    val usedAutomaticFallback: Boolean,
    val entries: List<ClipboardEntry>
)

suspend fun searchClipboardEntries(
    query: String,
    category: ClipboardCategory,
    fallbackFromLocalToAll: Boolean,
    searchCategory: suspend (ClipboardCategory, String) -> List<ClipboardEntry>
): ClipboardSearchResult {
    val normalizedQuery = query.trim()
    val entries = searchCategory(category, normalizedQuery)
    if (category != ClipboardCategory.Local || !fallbackFromLocalToAll || entries.isNotEmpty()) {
        return ClipboardSearchResult(category, usedAutomaticFallback = false, entries)
    }
    return ClipboardSearchResult(
        category = ClipboardCategory.All,
        usedAutomaticFallback = true,
        entries = searchCategory(ClipboardCategory.All, normalizedQuery)
    )
}
