/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipDescription
import android.os.Build
import org.fcitx.fcitx5.android.common.ClipboardMetadata

internal data class ClipboardOrigin(
    val remote: Boolean,
    val sensitive: Boolean,
    val fromScreenshotWatcher: Boolean = false
) {
    val allowAutomaticExport get() = !sensitive && !remote && !fromScreenshotWatcher

    fun transform(text: String, transformer: ((String) -> String)?): String {
        if (sensitive) return text
        val filtered = HostClipboardFilter.transform(text)
        return if (allowAutomaticExport && transformer != null) transformer(filtered) else filtered
    }

    companion object {
        fun from(description: ClipDescription): ClipboardOrigin {
            val extras = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) description.extras else null
            val source = extras?.getString(ClipboardMetadata.EXTRA_SOURCE)
            return ClipboardOrigin(
                remote = source == ClipboardMetadata.SOURCE_REMOTE,
                sensitive = extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true,
                fromScreenshotWatcher = source == ClipboardMetadata.SOURCE_SCREENSHOT
            )
        }
    }
}
