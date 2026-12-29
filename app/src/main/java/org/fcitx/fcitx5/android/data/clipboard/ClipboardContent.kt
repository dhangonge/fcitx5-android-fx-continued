/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipData

/** A pasted path is text. Only the URI slot of an Android clip identifies a document. */
internal data class ClipboardContent(val text: String, val attachment: Boolean = false) {
    override fun toString(): String = "ClipboardContent(length=${text.length}, attachment=$attachment)"

    companion object {
        fun from(item: ClipData.Item) = from(item.text?.toString(), item.uri?.toString())

        fun from(text: String?, uri: String?): ClipboardContent? = when {
            uri != null && isDocumentUri(uri) -> ClipboardContent(uri, attachment = true)
            !text.isNullOrEmpty() -> ClipboardContent(text)
            !uri.isNullOrEmpty() -> ClipboardContent(uri)
            else -> null
        }

        fun isDocumentUri(value: String) = value.startsWith("content://") || value.startsWith("file://")
    }
}
