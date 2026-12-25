/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

/** Single-use capture. A null terminal reason denotes an explicit stop. */
internal class CaptureLoop {
    @Volatile var stopped = false
        private set

    fun stop() {
        stopped = true
    }

    fun run(read: () -> Int, pause: (Long) -> Unit, deliver: (Int) -> Unit): String? {
        var emptyMs = 0L
        var waitMs = 5L
        while (!stopped) {
            val size = read()
            if (stopped) break
            when {
                size < 0 -> return "AudioRecord.read failed ($size)"
                size == 0 -> {
                    pause(waitMs)
                    emptyMs += waitMs
                    if (emptyMs >= 1500) return if (stopped) null else "AudioRecord.read timed out"
                    waitMs = (waitMs * 2).coerceAtMost(50L)
                }
                else -> {
                    emptyMs = 0L
                    waitMs = 5L
                    deliver(size)
                }
            }
        }
        return null
    }
}
