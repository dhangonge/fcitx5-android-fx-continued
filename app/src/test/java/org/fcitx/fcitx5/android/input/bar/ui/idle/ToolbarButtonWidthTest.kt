/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.bar.ui.idle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarButtonWidthTest {
    @Test fun defaultButtonsFitBothDockedAndOneHandedOnRedmi() {
        for (available in listOf(1080 - 220, 864 - 220)) {
            val widths = List(6) { toolbarButtonWidth(available, 6, 105, it) }
            assertEquals(available, widths.sum())
            assertTrue(widths.minOrNull()!! >= 105)
            assertTrue(widths.maxOrNull()!! - widths.minOrNull()!! <= 1)
        }
    }

    @Test fun overflowKeepsButtonsTappableAndEdgesAligned() {
        val widths = List(11) { toolbarButtonWidth(399, 11, 100, it) }
        assertTrue(widths.all { it >= 100 })
        widths.windowed(3).forEach { assertEquals(399, it.sum()) }
        assertEquals(100, toolbarButtonWidth(0, 0, 100, -1))
        assertEquals(100, toolbarButtonWidth(40, 2, 100, 0))
    }
}
