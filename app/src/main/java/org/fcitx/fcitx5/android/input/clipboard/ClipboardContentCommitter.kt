/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.utils.ClipboardUriStore

internal class ClipboardContentCommitter(private val context: Context) {
    private val legacyGrants = mutableSetOf<Uri>()

    fun accepts(editor: EditorInfo?, type: String): Boolean = editor != null &&
        acceptsClipboardMedia(EditorInfoCompat.getContentMimeTypes(editor), type)

    suspend fun paste(
        text: String,
        editor: EditorInfo,
        connection: InputConnection,
        isCurrent: () -> Boolean
    ): ClipboardPasteResult = pasteClipboardMedia(
        EditorInfoCompat.getContentMimeTypes(editor), isCurrent
    ) {
        val item = withContext(Dispatchers.IO) {
            val staged = ClipboardUriStore.stageForCommit(context, text) ?: return@withContext null
            // A history row can outlive its cache file.
            context.contentResolver.openFileDescriptor(staged.uri, "r")?.use { staged }
        } ?: return@pasteClipboardMedia null
        PreparedClipboardMedia(item.mimeType) {
            val description = ClipDescription("clipboard", arrayOf(item.mimeType))
            val content = InputContentInfoCompat(item.uri, description, null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                InputConnectionCompat.commitContent(
                    connection, editor, content,
                    InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null
                )
            } else {
                commitLegacy(connection, editor, content)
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
