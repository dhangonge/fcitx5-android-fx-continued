/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureLoopTest {
    @Test fun negativeReadsAreTerminal() {
        for (code in listOf(-6, -3, -2, -1, -99)) {
            val error = CaptureLoop().run({ code }, { error("pause") }, { error("deliver") })
            assertTrue(error.orEmpty().contains(code.toString()))
        }
    }

    @Test fun zeroReadsBackOffAndExpire() {
        var elapsed = 0L
        val result = CaptureLoop().run({ 0 }, {
            assertTrue(it in 5L..50L)
            elapsed += it
            check(elapsed < 1600)
        }, { error("deliver") })
        assertTrue(elapsed >= 1500 && result != null)
    }

    @Test fun successfulReadResetsBackoff() {
        val reads = listOf(0, 0, 8, 0, -6).iterator()
        val waits = mutableListOf<Long>()
        CaptureLoop().run({ reads.next() }, { waits.add(it) }, { assertEquals(8, it) })
        assertEquals(listOf(5L, 10L, 5L), waits)
    }

    @Test fun stopDuringReadDiscardsLastFrameAndError() {
        for (size in listOf(4, -6)) {
            val loop = CaptureLoop()
            assertNull(loop.run({ loop.stop(); size }, {}, { error("late frame") }))
        }
    }
}
