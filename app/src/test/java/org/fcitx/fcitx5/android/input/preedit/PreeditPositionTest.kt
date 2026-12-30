/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreeditPositionTest {
    @Test
    fun auxiliaryTextIsNotEditableAndSurrogatePairsStayIntact() {
        val line = "提示𠮷wo jin ta in qu bei jing"
        assertNull(PreeditPosition.codePoint(line, 2, 1))
        assertEquals(0, PreeditPosition.codePoint(line, 2, 2))
        assertEquals(0, PreeditPosition.codePoint(line, 2, 3))
        assertEquals(1, PreeditPosition.codePoint(line, 2, 4))
        assertEquals(3, PreeditPosition.codePoint(line, 2, 6))
        // Send display boundaries, including separators, for the engine to resolve.
        assertEquals(4, PreeditPosition.codePoint(line, 2, 7))
        assertEquals(line.length - 3, PreeditPosition.codePoint(line, 2, line.length))
        assertNull(PreeditPosition.codePoint(line, 2, line.length + 1))
    }

    @Test
    fun longLineFollowsCursorWithinViewportAndStopsAtEdges() {
        assertEquals(0, PreeditPosition.reveal(50, 0, 100, 140, 12))
        assertEquals(140, PreeditPosition.reveal(0, 240, 100, 140, 12))
        assertEquals(32, PreeditPosition.reveal(32, 90, 100, 140, 12))
        assertEquals(0, PreeditPosition.reveal(32, 10, 20, 0, 12))
        assertEquals(-6, PreeditPosition.edgeStep(-1f, 240, 20, 6))
        assertEquals(6, PreeditPosition.edgeStep(241f, 240, 20, 6))
        assertEquals(3, PreeditPosition.edgeStep(230f, 240, 20, 6))
        assertEquals(0, PreeditPosition.edgeStep(120f, 240, 20, 6))
    }
}
