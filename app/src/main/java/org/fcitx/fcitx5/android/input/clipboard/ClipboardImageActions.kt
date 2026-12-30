/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.utils.ClipboardSharedContent
import org.fcitx.fcitx5.android.utils.clipboardManager

internal fun imagePasteFallback(context: Context, export: (share: Boolean) -> Unit): AlertDialog =
    AlertDialog.Builder(context)
        .setTitle(R.string.clipboard_image_rejected)
        .setItems(arrayOf(context.getString(R.string.clipboard_copy_image), context.getString(R.string.share))) { _, item ->
            export(item == 1)
        }
        .setNegativeButton(android.R.string.cancel, null)
        .create()

internal fun ClipboardSharedContent.export(context: Context, entry: ClipboardEntry, share: Boolean) {
    val clip = ClipData("clipboard", arrayOf(mimeType), ClipData.Item(uri))
    if (share) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            clipData = clip
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } else {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", entry.sensitive)
                putString(ClipboardMetadata.EXTRA_SOURCE, entry.source)
                putString(ClipboardMetadata.EXTRA_REMOTE_ROOT_URI, entry.originalRootUri)
            }
        }
        context.clipboardManager.setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.clipboard_image_copied, Toast.LENGTH_SHORT).show()
        }
    }
}
