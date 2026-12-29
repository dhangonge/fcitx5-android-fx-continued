/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

/** Accessed under the upload drain mutex so lifecycle restarts cannot bypass backoff. */
internal class UploadRetry {
    private var target: SyncTarget? = null
    private var failures = 0
    private var retryAt = 0L

    fun canAttempt(endpoint: SyncTarget, now: Long) =
        target?.matches(endpoint) != true || now >= retryAt

    fun failed(endpoint: SyncTarget, now: Long) {
        failures = if (target?.matches(endpoint) == true) (failures + 1).coerceAtMost(DELAYS.size) else 1
        target = endpoint
        retryAt = now + DELAYS[failures - 1]
    }

    fun succeeded(endpoint: SyncTarget) {
        if (target?.matches(endpoint) != true) return
        target = null
        failures = 0
        retryAt = 0L
    }

    private companion object {
        val DELAYS = longArrayOf(3_000L, 10_000L, 30_000L)
    }
}
