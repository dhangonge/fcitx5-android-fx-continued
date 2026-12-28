/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.*
import org.junit.Test

class SplitRowGeometryTest {
    private val epsilon = 0.00001f

    @Test fun numberAndLetterRowsKeepAStableCenterWhileDragging() {
        for (count in listOf(9, 10, 11)) {
            val row = SplitRowGeometry(FloatArray(count) { 0.1f }, emptyList())
            val middle = checkNotNull(row.splitAfter)
            assertTrue(middle in (count / 2 - 1)..(count - 1) / 2)
            for (percent in 5..60) {
                val gap = percent / 100f
                val widths = row.keyWidths(gap)
                val side = (1f - gap) / 2
                assertEquals(side, widths.take(middle + 1).sum(), epsilon)
                assertEquals(side, widths.drop(middle + 1).sum(), epsilon)
                assertTrue(widths.all { it > 0f })
            }
        }
    }

    @Test fun innerSpaceBridgesBothHalvesWithoutMovingOtherKeysOffscreen() {
        val row = SplitRowGeometry(floatArrayOf(0.15f, 0.1f, 0.1f, 0f, 0.1f, 0.15f), listOf(3))
        assertNull(row.splitAfter)
        assertArrayEquals(floatArrayOf(0.12f, 0.08f, 0.08f, 0.52f, 0.08f, 0.12f), row.keyWidths(0.2f), epsilon)
        for (percent in 5..60) {
            val gap = percent / 100f
            val widths = row.keyWidths(gap)
            assertTrue(widths[3] >= gap + 0.12f - epsilon && widths[3] <= 0.75f + epsilon)
            assertEquals(1f, widths.sum(), epsilon)
        }
    }

    @Test fun customRowsAlwaysLeaveSpaceForFlexibleKeys() {
        for (row in listOf(
            SplitRowGeometry(floatArrayOf(0f, 0f, 0f, 0f), listOf(1, 2)),
            SplitRowGeometry(floatArrayOf(0.5f, 0f, 0f, 0.5f), listOf(1, 2)),
            SplitRowGeometry(floatArrayOf(0.6f, 0.1f, 0f, 0.6f), listOf(1)),
            SplitRowGeometry(floatArrayOf(0.1f, 0.4f, 0.1f), listOf(1))
        )) {
            for (percent in 5..60) {
                val gap = percent / 100f
                val widths = row.keyWidths(gap)
                assertTrue(widths.all { it > 0f })
                assertEquals(if (row.splitAfter == null) 1f else 1f - gap, widths.sum(), epsilon)
            }
        }
    }

    @Test fun singleKeyDoesNotShrinkToOneSide() {
        assertEquals(0, SplitRowGeometry(floatArrayOf(), emptyList()).keyWidths(0.2f).size)
        val row = SplitRowGeometry(floatArrayOf(0f), listOf(0))
        assertNull(row.splitAfter)
        assertEquals(1f, row.keyWidths(0.6f).single(), epsilon)
    }
}
