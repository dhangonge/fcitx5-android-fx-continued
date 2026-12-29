/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.clipboardsync.ui.SyncTestRun
import org.fcitx.fcitx5.android.clipboardsync.ui.SyncTestRun.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SyncTestRunTest {
    @Test
    fun repeatClicksAndNewCollectorsDoNotResendARequest() = runBlocking {
        val calls = AtomicInteger()
        val request = SyncTestRun(this)
        assertSame(State.Ready, request.state.value)
        request.start { calls.incrementAndGet() }
        request.start { calls.incrementAndGet() }
        assertSame(State.Running, request.state.first())
        withTimeout(5000) { request.state.first { it == State.Success } }
        request.start { calls.incrementAndGet() }
        assertSame(State.Success, request.state.first())
        assertEquals(1, calls.get())
    }

    @Test
    fun failureRemainsVisibleUntilAnExplicitRetry() = runBlocking {
        val request = SyncTestRun(this)
        request.start { throw IOException("HTTP 503") }
        val failure = withTimeout(5000) { request.state.first { it is State.Failed } }
        assertEquals("HTTP 503", (failure as State.Failed).reason)
        assertSame(failure, request.state.first())
        request.start { }
        assertSame(State.Running, request.state.value)
        withTimeout(5000) { request.state.first { it != State.Running } }
        assertSame(State.Success, request.state.value)
    }
}
