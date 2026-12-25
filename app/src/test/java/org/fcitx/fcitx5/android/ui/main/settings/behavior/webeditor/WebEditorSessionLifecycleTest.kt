/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webeditor

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WebEditorSessionLifecycleTest {
    private data class Session(val name: String = "editor")

    private val lifecycle = WebEditorSessionLifecycle<Session>(TimeUnit.HOURS.toMillis(3))
    private val clients = mutableListOf<Socket>()
    private lateinit var listener: ServerSocket

    private fun open(): Pair<Session, ServerSocket> {
        listener = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        return Session() to listener
    }

    private fun connect(): Socket = Socket(listener.inetAddress, listener.localPort).also {
        it.soTimeout = 5_000
        clients.add(it)
    }

    private fun scenario(block: suspend CoroutineScope.() -> Unit) = runBlocking<Unit> {
        try {
            withTimeout(10_000L, block)
        } finally {
            lifecycle.session?.let { lifecycle.stop(it)?.join() }
            clients.forEach { it.close() }
        }
    }

    @Test fun stopClosesListenerAndAllBlockedClientsAndCancelsJobs() = scenario {
        val accepted = Channel<Pair<Socket, Job>>(3)
        val session = lifecycle.start(::open) { socket ->
            accepted.send(socket to currentCoroutineContext().job)
            socket.getInputStream().read()
        }
        repeat(3) { connect() }
        val workers = List(3) { accepted.receive() }
        val cleanup = lifecycle.stop(session)!!
        assertNull(lifecycle.session)
        assertNull(lifecycle.stop(session))
        cleanup.join()
        assertTrue(listener.isClosed)
        workers.forEach { (socket, job) ->
            job.join()
            assertTrue(job.isCancelled)
            assertTrue(socket.isClosed)
        }
    }

    @Test fun completedClientIsClosedWithoutStoppingOtherClientsOrRebinding() = scenario {
        val session = lifecycle.start(::open) { socket -> socket.getOutputStream().write(42) }
        val repeated = lifecycle.start({ error("unexpected second bind") }) { error("unexpected replacement") }
        assertSame(session, repeated)
        repeat(2) {
            val stream = connect().getInputStream()
            assertEquals(42, stream.read())
            assertEquals(-1, stream.read())
        }
        assertSame(session, lifecycle.session)
        assertFalse(listener.isClosed)
    }

    @Test fun staleResultAndOldStopCannotAffectEqualLookingNewSession() = scenario {
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Throwable?>()
        val writes = mutableListOf<String>()
        val old = lifecycle.start(::open) {
            // Model a callback which was already queued and ignores task cancellation.
            withContext(NonCancellable) {
                started.complete(Unit)
                resume.await()
                result.complete(runCatching { commit { writes.add("old") } }.exceptionOrNull())
            }
        }
        connect()
        started.await()
        try {
            lifecycle.stop(old)!!
            val fresh = lifecycle.start(::open) { commit { writes.add("new") } }
            assertEquals(old, fresh)
            assertNotSame(old, fresh)
            assertNull(lifecycle.stop(old))
            resume.complete(Unit)
            assertTrue(result.await() is CancellationException)
            assertEquals(-1, connect().getInputStream().read())
            assertEquals(listOf("new"), writes)
            assertSame(fresh, lifecycle.session)
        } finally {
            resume.complete(Unit)
        }
    }

    @Test fun restartWaitsForInFlightCommitButStopDoesNot() = scenario {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val old = lifecycle.start(::open) {
            commit {
                withContext(NonCancellable) {
                    entered.complete(Unit)
                    release.await()
                    finished.complete(Unit)
                }
            }
        }
        connect()
        entered.await()
        try {
            lifecycle.stop(old)!!.join()
            assertNull(lifecycle.session)
            val restart = async(start = CoroutineStart.UNDISPATCHED) {
                lifecycle.start({
                    check(finished.isCompleted)
                    open()
                }) { awaitCancellation() }
            }
            assertFalse(restart.isCompleted)
            release.complete(Unit)
            assertSame(restart.await(), lifecycle.session)
        } finally {
            release.complete(Unit)
        }
    }

    @Test fun stopCancelsBlockingUpstreamCall() = scenario {
        val started = CompletableDeferred<Unit>()
        val cancelled = CountDownLatch(1)
        val interrupted = CompletableDeferred<Boolean>()
        val session = lifecycle.start(::open) {
            cancellableCall(cancelled::countDown) {
                started.complete(Unit)
                interrupted.complete(cancelled.await(5, TimeUnit.SECONDS))
            }
        }
        connect()
        started.await()
        lifecycle.stop(session)!!.join()
        assertTrue(interrupted.await())
    }
}
