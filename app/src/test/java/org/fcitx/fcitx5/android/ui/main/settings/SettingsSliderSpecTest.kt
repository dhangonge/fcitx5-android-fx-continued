/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSliderSpecTest {
    private data class Case(val min: Int, val max: Int, val step: Int, val values: List<Int>)

    // All AppPrefs/ThemePrefs slider ranges and both defaults of each twin preference.
    // Side padding depends on screen size: test phone/tablet sizes and a zero-sized display.
    private val realCases = listOf(
        Case(0, 100, 1, listOf(0)), // vibration duration, volume, bottom padding
        Case(0, 255, 1, listOf(0)), // vibration amplitude
        Case(100, 700, 10, listOf(300)),
        Case(10, 90, 1, listOf(30, 49)),
        Case(0, 0, 1, listOf(0)),
        Case(0, 200, 1, listOf(0)),
        Case(0, 640, 1, listOf(0)),
        Case(4, 12, 1, listOf(6, 8)),
        Case(0, 640, 10, listOf(0)),
        Case(0, 32, 1, listOf(4)),
        Case(4, 64, 1, listOf(20)),
        Case(0, 48, 1, listOf(0, 2, 4, 8)),
        Case(0, 64, 1, listOf(2, 4)),
        Case(0, 1000, 10, listOf(100)),
        Case(0, 600, 5, listOf(30)),
        Case(0, 24, 1, listOf(3, 7, 4))
    )

    private fun assertSafe(spec: SettingsSliderSpec, current: Int) {
        assertTrue(spec.valueFrom < spec.valueTo)
        assertEquals(0f, (spec.valueTo - spec.valueFrom) % spec.stepSize, 0f)
        assertTrue(spec.initialValue in spec.valueFrom..spec.valueTo)
        assertEquals(spec.clamp(current), spec.valueForProgress(spec.initialValue))
        assertEquals(spec.minimum, spec.valueForProgress(spec.valueFrom))
        assertEquals(spec.maximum, spec.valueForProgress(spec.valueTo))
        var previous = spec.minimum
        for (index in 0..spec.valueTo.toInt()) {
            val value = spec.valueForProgress(index.toFloat())
            assertTrue(value >= previous)
            if (spec.enabled) assertEquals(index.toFloat(), spec.progressForValue(value), 0f)
            previous = value
        }
    }

    @Test fun allRealPreferencesAndTwinDefaultsRoundTrip() {
        realCases.forEach { case ->
            val grid = (case.min..case.max step case.step).toList()
            (case.values + grid + listOf(Int.MIN_VALUE, Int.MAX_VALUE)).forEach { current ->
                assertSafe(SettingsSliderSpec(case.min, case.max, case.step, current), current)
            }
        }
    }

    @Test fun nonDivisibleStepsRetainMaximumAndOffGridStoredValues() {
        listOf(0, 3, 6, 9, 10, 7, -50, 50).forEach { current ->
            val spec = SettingsSliderSpec(0, 10, 3, current)
            assertSafe(spec, current)
            listOf(0, 3, 6, 9, 10).forEach { value ->
                assertEquals(value, spec.valueForProgress(spec.progressForValue(value)))
            }
        }
    }

    @Test fun invalidStepsAndRangesRemainSafe() {
        listOf(0, -1, Int.MIN_VALUE, Int.MAX_VALUE).forEach { step ->
            listOf(10 to 10, 10 to -10, -100 to 100).forEach { (min, max) ->
                assertSafe(SettingsSliderSpec(min, max, step, 42), 42)
            }
        }
        assertFalse(SettingsSliderSpec(10, -10, 0, 42).enabled)
    }

    @Test fun extremeIntegersNeverOverflowOrEnterFloatDomain() {
        listOf(Int.MIN_VALUE, -16_777_217, 0, 16_777_217, Int.MAX_VALUE).forEach { current ->
            listOf(1, 3, Int.MAX_VALUE).forEach { step ->
                assertSafe(SettingsSliderSpec(Int.MIN_VALUE, Int.MAX_VALUE, step, current), current)
            }
        }
        assertSafe(SettingsSliderSpec(Int.MAX_VALUE - 3, Int.MAX_VALUE, 2, Int.MAX_VALUE - 1), Int.MAX_VALUE - 1)
    }

    @Test fun invalidProgressCannotEscapeBounds() {
        val spec = SettingsSliderSpec(-10, 10, 3, 0)
        listOf(Float.NaN, Float.NEGATIVE_INFINITY, -100f).forEach {
            assertEquals(-10, spec.valueForProgress(it))
        }
        assertEquals(10, spec.valueForProgress(Float.MAX_VALUE))
    }
}
