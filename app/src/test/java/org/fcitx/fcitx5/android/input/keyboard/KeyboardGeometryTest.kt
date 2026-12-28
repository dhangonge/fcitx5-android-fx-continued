/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.*
import org.junit.Test

class KeyboardGeometryTest {
    @Test fun measuredAndFallbackWidthsUseOneDensityConversion() {
        for (density in listOf(1f, 2f, 2.75f, 3f, 4f)) {
            val width = (480 * density).toInt()
            assertEquals(480, KeyboardGeometry.widthDp(width, density))
            assertEquals(479, KeyboardGeometry.widthDp(width - 1, density))
            assertEquals(480, KeyboardGeometry.widthDp(width + (24 * density).toInt(), density, 12))
        }
        assertEquals(0, KeyboardGeometry.widthDp(40, 3f, 16))
    }

    @Test fun rotationAndOneHandWidthCanChangeSplitDecision() {
        assertTrue(KeyboardGeometry.widthDp(2400, 3f, 10) >= 470)
        assertTrue(KeyboardGeometry.widthDp(1080, 3f) < 470)
        assertTrue(KeyboardGeometry.widthDp(1300, 3f) < 470)
        assertEquals(470, KeyboardGeometry.widthDp(1410, 3f))
    }

    @Test fun draggingWithinSameMarginBucketNeedsNoNewKeyViews() {
        assertEquals(2, KeyboardGeometry.marginDp(2, 1f))
        assertEquals(2, KeyboardGeometry.marginDp(2, 0.76f))
        assertEquals(1, KeyboardGeometry.marginDp(2, 0.74f))
        assertEquals(1, KeyboardGeometry.marginDp(2, 0.2f))
        assertEquals(0, KeyboardGeometry.marginDp(0, 0.8f))
    }

    @Test fun calibrationUsesTheFullDockedWidthAtTheThreshold() {
        val density = 2.75f
        assertEquals(392, KeyboardGeometry.widthDp(1080, density))
        assertTrue(KeyboardGeometry.fitsSplit(1080, density, 0, false, 375))
        assertTrue(KeyboardGeometry.fitsSplit(1080, density, 0, false, 392))
        assertFalse(KeyboardGeometry.fitsSplit(1080, density, 0, false, 393))
        assertEquals(98, KeyboardGeometry.maxSidePaddingDp(1080, density))
    }

    @Test fun widerLandscapeMarginsDoNotTriggerAnEndlessResize() {
        val width = 1080
        val density = 2.75f
        assertTrue(KeyboardGeometry.fitsSplit(width, density, 0, false, 375))
        assertFalse(KeyboardGeometry.fitsSplit(width, density, 10, false, 375))
        assertTrue(KeyboardGeometry.fitsSplit(width, density, 10, true, 375))
        assertFalse(KeyboardGeometry.fitsSplit(900, density, 0, false, 375))
    }
}
