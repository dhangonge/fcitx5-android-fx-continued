/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import kotlinx.coroutines.Job

/**
 * start/stop and scheduled actions run on the service's main looper. Binder callbacks and
 * failed IO operations only enqueue events there. Each successful acquisition returns its
 * own cleanup action; null means the acquisition failed.
 */
internal class ClipboardIpcController<R : Any>(
    private val post: (() -> Unit) -> Unit,
    private val schedule: (Long, () -> Unit) -> Job,
    private val bind: ((R) -> Unit, () -> Unit) -> (() -> Unit)?,
    private val register: (remote: R, isCurrent: () -> Boolean) -> (() -> Unit)?,
    private val onReady: () -> Unit
) {
    // The only state read outside the looper. IO must report the exact snapshot it used,
    // even if Android hands us the same remote binder again after reconnecting.
    class Snapshot<R : Any>(val remote: R?, val generation: Any = Any())

    @Volatile
    var snapshot: Snapshot<R>? = null
        private set

    val running: Boolean get() = snapshot != null
    private var unbind: (() -> Unit)? = null
    private var unregister: (() -> Unit)? = null
    private var timer: Job? = null

    fun start() {
        if (!running) connect()
    }

    fun stop() {
        release(null)
    }

    fun requestReconnect(failed: Snapshot<R>) {
        post {
            // A pending bind already has a timeout; backoff already has a retry.
            if (snapshot === failed && failed.remote != null) retry()
        }
    }

    private fun connect() {
        val pending = Snapshot<R>(null)
        snapshot = pending
        unbind = bind(
            { remote -> post { if (snapshot === pending) connected(pending, remote) } },
            { post { if (snapshot?.generation === pending.generation) retry() } }
        )
        if (unbind == null) {
            retry()
        } else {
            // bindService may return without ever delivering a connection callback.
            timer = schedule(15_000L) { if (snapshot === pending) retry() }
        }
    }

    private fun connected(pending: Snapshot<R>, remote: R) {
        val ready = Snapshot(remote, pending.generation)
        unregister = register(remote) { snapshot === ready }
        if (unregister == null) {
            retry()
            return
        }
        timer?.cancel()
        timer = null
        snapshot = ready
        onReady()
    }

    private fun retry() {
        val waiting = Snapshot<R>(null)
        release(waiting)
        timer = schedule(1_000L) {
            if (snapshot === waiting) {
                timer = null
                connect()
            }
        }
    }

    private fun release(next: Snapshot<R>?) {
        snapshot = next
        timer?.cancel()
        timer = null
        unregister?.invoke()
        unregister = null
        unbind?.invoke()
        unbind = null
    }
}
