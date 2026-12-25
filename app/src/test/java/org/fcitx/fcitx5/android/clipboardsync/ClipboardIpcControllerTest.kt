/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardIpcControllerTest {
    private class Binding(val connected: (String) -> Unit, val disconnected: () -> Unit)
    private class Timer(val action: () -> Unit) {
        val job = Job()
        fun fire() {
            check(job.complete())
            action()
        }
    }

    private val events = ConcurrentLinkedQueue<() -> Unit>()
    private val bindings = mutableListOf<Binding>()
    private val registrations = mutableListOf<() -> Boolean>()
    private val timers = mutableListOf<Timer>()
    private val pending get() = timers.filter { it.job.isActive }
    private var unbound = 0
    private var unregistered = 0
    private var ready = 0
    private var registerSucceeds = true
    private val controller = ClipboardIpcController<String>(
        post = { events.add(it) },
        schedule = { _, action -> Timer(action).also { timers.add(it) }.job },
        bind = { connected, disconnected ->
            bindings += Binding(connected, disconnected)
            fun() { unbound++ }
        },
        register = { _, isCurrent ->
            if (registerSucceeds) {
                registrations += isCurrent
                fun() { unregistered++ }
            } else null
        },
        onReady = { ready++ }
    )

    private fun drain() {
        while (true) (events.poll() ?: return).invoke()
    }

    private fun connect() {
        controller.start()
        bindings.last().connected("binder")
        drain()
    }

    @Test fun concurrentIoAndDisconnectsScheduleOnlyOneRebind() {
        connect()
        val snapshot = controller.snapshot!!
        val first = bindings.single()
        List(8) {
            thread {
                controller.requestReconnect(snapshot)
                first.disconnected()
            }
        }.forEach { it.join() }
        assertSame(snapshot, controller.snapshot)
        drain()
        controller.start()
        assertEquals(1, unregistered)
        assertEquals(1, unbound)
        assertFalse(registrations.single()())
        assertEquals(1, bindings.size)
        pending.single().fire()
        connect()
        assertEquals(2, bindings.size)
        assertEquals(2, ready)
        assertTrue(pending.isEmpty())
    }

    @Test fun stopCancelsRetryEvenIfAlreadyDequeued() {
        connect()
        bindings.single().disconnected()
        drain()
        val delayed = pending.single()
        controller.stop()
        controller.stop()
        assertTrue(delayed.job.isCancelled)
        delayed.action()
        bindings.single().connected("late")
        bindings.single().disconnected()
        drain()
        assertFalse(controller.running)
        assertNull(controller.snapshot)
        assertEquals(1, bindings.size)
        assertEquals(1, unbound)
        assertEquals(1, unregistered)
        assertTrue(pending.isEmpty())
    }

    @Test fun callbacksAndIoFromPreviousGenerationCannotRetireSameBinderAfterRestart() {
        connect()
        val old = controller.snapshot!!
        val first = bindings.single()
        first.disconnected()
        controller.stop()
        connect()
        val current = controller.snapshot!!
        first.connected("stale")
        first.disconnected()
        controller.requestReconnect(old)
        bindings.last().connected("duplicate")
        drain()
        assertSame(current, controller.snapshot)
        assertEquals("binder", current.remote)
        assertEquals(2, ready)
        assertEquals(1, unbound)
        assertTrue(registrations.last()())
        assertTrue(pending.isEmpty())
    }

    @Test fun bindTimeoutAndLateConnectionCannotOverrideSuccessfulRetry() {
        controller.start()
        controller.start()
        val first = bindings.single()
        pending.single().fire()
        first.connected("late")
        drain()
        assertEquals(0, ready)
        pending.single().fire()
        val timeout = pending.single()
        connect()
        assertTrue(timeout.job.isCancelled)
        timeout.action()
        assertEquals(1, ready)
        assertEquals(1, unbound)
        assertTrue(pending.isEmpty())
    }

    @Test fun failedRegistrationReleasesBindingAndRetriesWithoutUnregistering() {
        registerSucceeds = false
        connect()
        assertEquals(0, ready)
        assertEquals(1, unbound)
        assertEquals(0, unregistered)
        registerSucceeds = true
        pending.single().fire()
        connect()
        controller.stop()
        assertEquals(2, unbound)
        assertEquals(1, unregistered)
        assertTrue(pending.isEmpty())
    }
}
