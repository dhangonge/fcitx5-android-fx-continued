/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webeditor

import java.io.Closeable
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One generation owns the listener, client jobs, blocking resources and expiry timer. */
internal class WebEditorSessionLifecycle<S : Any>(private val timeoutMillis: Long) {
    private val active = AtomicReference<Generation?>()
    private val lifecycleIo = Dispatchers.IO.limitedParallelism(1)
    private val cleanup = CoroutineScope(lifecycleIo + SupervisorJob())
    private val changes = Mutex()

    val session: S? get() = active.get()?.session

    suspend fun start(
        open: () -> Pair<S, ServerSocket>,
        handle: suspend Generation.(Socket) -> Unit
    ): S = withContext(lifecycleIo) {
        active.get()?.let { return@withContext it.session }
        changes.withLock {
            active.get()?.let { return@withLock it.session }
            val (session, listener) = open()
            try {
                ensureActive()
                val generation = Generation(session)
                active.set(generation)
                generation.serve(listener, handle)
                session
            } catch (error: Throwable) {
                stop(session)
                runCatching { listener.close() }
                throw error
            }
        }
    }

    // Detach immediately. The UI must never join a worker or wait on a socket or commit.
    fun stop(expected: S): Job? {
        val owner = active.get() ?: return null
        if (owner.session !== expected || !active.compareAndSet(owner, null)) return null
        return cleanup.launch { owner.close() }
    }

    inner class Generation(val session: S) {
        private val tasks = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private val resources = mutableSetOf<Closeable>()

        fun ensureCurrent() {
            if (active.get() !== this) throw CancellationException("Web editor session ended")
        }

        // An already-started file operation may not be interruptible. The next generation
        // cannot be published until it finishes. Never hold this gate for socket traffic.
        suspend fun <T> commit(action: suspend () -> T): T = changes.withLock {
            ensureCurrent()
            action()
        }

        fun serve(listener: ServerSocket, handle: suspend Generation.(Socket) -> Unit) {
            tasks.launch {
                delay(timeoutMillis)
                stop(session)
            }
            launchWithResource(listener) {
                try {
                    while (active.get() === this) {
                        val client = listener.accept()
                        launchWithResource(client) { handle(client) }
                    }
                } finally {
                    stop(session)
                }
            }
        }

        private fun track(resource: Closeable): Boolean = synchronized(resources) {
            active.get() === this && resources.add(resource)
        }

        private fun launchWithResource(resource: Closeable, action: suspend () -> Unit) {
            // Register before dispatch, including clients accepted concurrently with stop.
            if (!track(resource)) {
                runCatching { resource.close() }
                return
            }
            val job = tasks.launch {
                try {
                    ensureCurrent()
                    action()
                } catch (_: IOException) {
                    // Closing the listener/client interrupts blocking accept/read/write.
                }
            }
            job.invokeOnCompletion {
                if (synchronized(resources) { resources.remove(resource) }) {
                    runCatching { resource.close() }
                }
            }
        }

        fun <T> cancellableCall(cancel: () -> Unit, execute: () -> T): T {
            val handle = Closeable { cancel() }
            if (!track(handle)) throw CancellationException("Web editor session ended")
            return try {
                execute()
            } finally {
                synchronized(resources) { resources.remove(handle) }
            }
        }

        fun close() {
            tasks.cancel()
            val pending = synchronized(resources) { resources.toList().also { resources.clear() } }
            pending.forEach { runCatching { it.close() } }
        }
    }
}
