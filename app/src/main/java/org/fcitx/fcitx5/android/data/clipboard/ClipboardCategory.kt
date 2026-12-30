/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardGroup

sealed class ClipboardCategory(val name: String, @StringRes val titleRes: Int) {
    data object All : ClipboardCategory("All", R.string.clipboard_category_all)
    data object Favorites : ClipboardCategory("Favorites", R.string.clipboard_category_favorites)
    data object Local : ClipboardCategory("Local", R.string.clipboard_category_local)
    data object Media : ClipboardCategory("Media", R.string.clipboard_category_media)
    data object Remote : ClipboardCategory("Remote", R.string.clipboard_category_remote)
    data class Custom(val id: Long) : ClipboardCategory("group:$id", R.string.clipboard_group)

    companion object {
        val entries get() = listOf(All, Favorites, Local, Media, Remote)

        fun fromPreference(name: String): ClipboardCategory {
            if (name.startsWith("group:")) {
                name.substringAfter(':').toLongOrNull()?.takeIf { it > 0 }?.let { return Custom(it) }
            }
            return entries.firstOrNull { it.name == name } ?: All
        }
    }
}

internal data class ClipboardTabs(
    val groups: List<ClipboardGroup> = emptyList(),
    val hidden: List<String> = emptyList()
) {
    val visible = ClipboardCategory.entries.filterNot { it.name in hidden }
        .ifEmpty { listOf(ClipboardCategory.All) } + groups.map { ClipboardCategory.Custom(it.id) }

    fun fallback(category: ClipboardCategory) = if (category in visible) category else visible.first()
}
