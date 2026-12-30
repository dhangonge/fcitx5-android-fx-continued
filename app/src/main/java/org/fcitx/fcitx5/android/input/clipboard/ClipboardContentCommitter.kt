/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.utils.ClipboardSharedContent
import org.fcitx.fcitx5.android.utils.ClipboardUriStore

internal class ClipboardContentCommitter(private val context: Context) {
    private val legacyGrants = mutableSetOf<Uri>()

    fun accepts(editor: EditorInfo?, type: String): Boolean = editor != null &&
        acceptsClipboardMedia(EditorInfoCompat.getContentMimeTypes(editor), type)

    suspend fun prepare(entry: ClipboardEntry): ClipboardSharedContent? = withContext(Dispatchers.IO) {
        val staged = ClipboardUriStore.stageForCommit(context, entry.text) ?: return@withContext null
        // Check the file itself. A recycled thumbnail can outlive the cache entry.
        context.contentResolver.openFileDescriptor(staged.uri, "r")?.use { fd ->
            if (!entry.isImage()) return@use staged
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
            val type = bounds.outMimeType ?: return@use null
            staged.copy(mimeType = type)
        }
    }

    suspend fun paste(
        entry: ClipboardEntry,
        editor: EditorInfo,
        connection: InputConnection,
        isCurrent: () -> Boolean
    ): ClipboardPasteResult = pasteClipboardMedia(
        EditorInfoCompat.getContentMimeTypes(editor), isCurrent,
        tryUndeclaredImage = entry.isImage() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1
    ) {
        val item = prepare(entry) ?: return@pasteClipboardMedia null
        PreparedClipboardMedia(item.mimeType) {
            val description = ClipDescription("clipboard", arrayOf(item.mimeType))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                // Some editors accept images without advertising them. Ask the connection once.
                connection.commitContent(
                    InputContentInfo(item.uri, description, null),
                    InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null
                )
            } else {
                commitLegacy(connection, editor, InputContentInfoCompat(item.uri, description, null))
            }
        }
    }

    // Before API 25 the compat protocol cannot grant access on behalf of the IME.
    private fun commitLegacy(
        connection: InputConnection,
        editor: EditorInfo,
        content: InputContentInfoCompat
    ): Boolean {
        val target = editor.packageName?.takeIf { it.isNotBlank() } ?: return false
        val uri = content.contentUri
        val granted = uri !in legacyGrants
        if (granted) context.grantUriPermission(target, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        var committed = false
        try {
            committed = InputConnectionCompat.commitContent(connection, editor, content, 0, null)
            if (committed) legacyGrants.add(uri)
            return committed
        } finally {
            if (granted && !committed) revoke(uri)
        }
    }

    fun finishInput() {
        legacyGrants.forEach(::revoke)
        legacyGrants.clear()
    }

    private fun revoke(uri: Uri) {
        runCatching { context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
