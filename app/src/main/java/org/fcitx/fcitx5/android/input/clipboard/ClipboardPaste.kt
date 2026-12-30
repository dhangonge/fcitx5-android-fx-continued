/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class ClipboardPasteJob(private val scope: CoroutineScope) {
    private var pending: Job? = null

    fun start(paste: suspend () -> Unit) {
        if (pending?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) { paste() }
        pending = job
        job.start()
    }

    fun cancel() {
        pending?.cancel()
        pending = null
    }
}

internal enum class ClipboardPasteResult { Committed, Unsupported, Rejected, Failed, Stale }

internal class PreparedClipboardMedia(val mimeType: String, val commit: () -> Boolean)

internal fun acceptsClipboardMedia(accepted: Array<String>, mimeType: String): Boolean {
    val type = mimeType.substringBefore(';').trim().lowercase()
    val major = type.substringBefore('/')
    val minor = type.substringAfter('/', "")
    if (major.isBlank() || minor.isBlank() || '*' in type || '/' in minor) return false
    return accepted.any {
        when (it.trim().lowercase()) {
            "*/*", "$major/*", type -> true
            else -> false
        }
    }
}

internal suspend fun pasteClipboardMedia(
    accepted: Array<String>,
    isCurrent: () -> Boolean,
    tryUndeclaredImage: Boolean = false,
    prepare: suspend () -> PreparedClipboardMedia?
): ClipboardPasteResult {
    if (!tryUndeclaredImage && accepted.isEmpty()) return ClipboardPasteResult.Unsupported
    val media = try {
        prepare()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    // Preparation can outlive the input connection that requested the paste.
    if (!isCurrent()) return ClipboardPasteResult.Stale
    if (media == null) return ClipboardPasteResult.Failed
    val image = tryUndeclaredImage && media.mimeType.startsWith("image/", ignoreCase = true) &&
        acceptsClipboardMedia(arrayOf("image/*"), media.mimeType)
    if (!image && !acceptsClipboardMedia(accepted, media.mimeType)) return ClipboardPasteResult.Unsupported
    val committed = try {
        media.commit()
    } catch (e: CancellationException) {
        throw e
    } catch (_: RuntimeException) {
        false
    }
    return when {
        !isCurrent() -> ClipboardPasteResult.Stale
        committed -> ClipboardPasteResult.Committed
        else -> ClipboardPasteResult.Rejected
    }
}
