/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSessionGateTest {
    private val gate = VoiceSessionGate()

    @Test fun replacementRejectsLateCallbacks() = runBlocking {
        val first = gate.begin(this, 0) { error("obsolete timeout") }
        val second = gate.begin(this, 10000) { error("ready timeout") }
        yield()
        assertTrue(second > first)
        assertFalse(gate.current(first))
        assertFalse(gate.markReady(first))
        assertTrue(gate.markReady(second))
        assertFalse(gate.markReady(second))
    }

    @Test fun timeoutRejectsLateReady() = runBlocking {
        var expired = false
        val token = gate.begin(this, 0) { expired = true }
        yield()
        assertTrue(expired)
        assertFalse(gate.markReady(token))
        assertFalse(gate.current(token))
    }

    @Test fun stopCancelsPendingTimeout() = runBlocking {
        val token = gate.begin(this, 0) { error("stopped timeout") }
        gate.end()
        yield()
        assertFalse(gate.current(token))
    }
}
