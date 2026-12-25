/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Main-thread transitions with read-only generation checks from audio workers. */
internal class VoiceSessionGate {
    @Volatile var sessionToken = 0L
        private set
    @Volatile private var active = false
    private var readyTimeoutJob: Job? = null
    var ready = false
        private set

    fun begin(scope: CoroutineScope, timeoutMs: Long, onTimeout: () -> Unit): Long {
        end()
        val token = ++sessionToken
        active = true
        readyTimeoutJob = scope.launch {
            delay(timeoutMs)
            if (current(token) && !ready) {
                end()
                onTimeout()
            }
        }
        return token
    }

    fun current(token: Long) = active && sessionToken == token

    fun markReady(token: Long): Boolean {
        if (!current(token) || ready) return false
        ready = true
        readyTimeoutJob?.cancel()
        readyTimeoutJob = null
        return true
    }

    fun end() {
        active = false
        ready = false
        readyTimeoutJob?.cancel()
        readyTimeoutJob = null
    }
}
