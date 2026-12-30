/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LetterTapOrderTest {
    private val result = StringBuilder()
    private val order = LetterTapOrder<Char> { result.append(it) }

    @Test
    fun reversedAndRepeatedReleasesRetainPressOrder() {
        order.begin(1)
        repeat(2) {
            order.begin(2)
            order.click(2, 'b')
            order.cancel(2)
        }
        assertTrue(order.hasDeferred)
        assertEquals("", result.toString())
        order.click(1, 'a')
        assertEquals("abb", result.toString())
        assertFalse(order.hasDeferred)
    }

    @Test
    fun cancellingAPopupOrSwipeNeverTypesTheHeldLetter() {
        order.begin(1)
        order.begin(2)
        order.begin(3)
        order.click(3, 'c')
        order.cancel(1)
        assertEquals("", result.toString())
        order.cancel(2)
        order.cancel(2)
        assertEquals("c", result.toString())
    }

    @Test
    fun editorChangeDropsTheEntireQueue() {
        order.begin(1)
        order.begin(2)
        order.click(2, 'b')
        order.clear()
        order.cancel(1)
        order.flushReleased()
        order.click(3, 'c')
        assertEquals("c", result.toString())
    }

    @Test
    fun sustainedHoldOnlyReleasesConfirmedClicks() {
        order.begin(1)
        order.begin(2)
        order.click(2, 'b')
        order.flushReleased()
        assertEquals("b", result.toString())
        order.cancel(1)
        order.begin(1)
        order.click(1, 'a')
        assertEquals("ba", result.toString())
    }
}
