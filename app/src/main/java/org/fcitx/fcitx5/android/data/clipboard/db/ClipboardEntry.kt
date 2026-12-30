/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard.db

import android.content.ClipData
import android.content.ClipDescription
import android.os.Build
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContent
import org.fcitx.fcitx5.android.data.clipboard.ClipboardOrigin
import org.fcitx.fcitx5.android.utils.timestamp

@Entity(tableName = ClipboardEntry.TABLE_NAME)
data class ClipboardEntry(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val text: String,
    @ColumnInfo(defaultValue = "")
    val originalText: String = "",
    @ColumnInfo(defaultValue = "")
    val originalRootUri: String = "",
    val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "-1")
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = ClipDescription.MIMETYPE_TEXT_PLAIN)
    val type: String = ClipDescription.MIMETYPE_TEXT_PLAIN,
    @ColumnInfo(defaultValue = ClipboardMetadata.SOURCE_LOCAL)
    val source: String = ClipboardMetadata.SOURCE_LOCAL,
    @ColumnInfo(defaultValue = "0")
    val deleted: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val sensitive: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val attachment: Boolean = false
) {
    companion object {
        const val BULLET = "•"

        const val TABLE_NAME = "clipboard"
        const val SOURCE_LOCAL = ClipboardMetadata.SOURCE_LOCAL
        const val SOURCE_REMOTE = ClipboardMetadata.SOURCE_REMOTE

        fun fromClipData(
            clipData: ClipData,
            transformer: ((String) -> String)? = null
        ): ClipboardEntry? {
            if (clipData.itemCount == 0) return null
            val desc = clipData.description
            // TODO: handle multiple items (when does this happen?)
            val item = clipData.getItemAt(0) ?: return null
            val content = ClipboardContent.from(item) ?: return null
            val str = content.text
            val origin = ClipboardOrigin.from(desc)
            // The watcher imports each capture directly, including bursts Android coalesces.
            if (origin.fromScreenshotWatcher) return null
            val filtered = if (content.attachment) str else origin.transform(str, transformer)
            val source = if (origin.remote) SOURCE_REMOTE else SOURCE_LOCAL
            val originalRootUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && source == SOURCE_REMOTE) {
                desc.extras?.getString(ClipboardMetadata.EXTRA_REMOTE_ROOT_URI).orEmpty()
            } else {
                ""
            }
            return ClipboardEntry(
                text = filtered,
                originalText = if (origin.remote && filtered != str) str else "",
                originalRootUri = originalRootUri,
                timestamp = clipData.timestamp(),
                type = if (content.attachment) desc.getMimeType(0) else ClipDescription.MIMETYPE_TEXT_PLAIN,
                attachment = content.attachment,
                source = source,
                sensitive = origin.sensitive
            )
        }
    }

    fun isUriEntry() = attachment && ClipboardContent.isDocumentUri(text)

    fun isImage() = isUriEntry() && type.startsWith("image/", ignoreCase = true)

    fun isRemoteTextEntry(): Boolean {
        return source == SOURCE_REMOTE && !isUriEntry()
    }
}
