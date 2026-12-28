/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PunctuationPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeSymbolDirectionTest {
    @Test
    fun visibleSymbolFollowsTheActualPositionRegardlessOfHiddenSetting() {
        for (direction in SwipeSymbolDirection.entries) {
            for (position in PunctuationPosition.entries) {
                assertFalse(position.acceptsSwipe(0, direction))
                if (position == PunctuationPosition.None) continue
                assertEquals(position == PunctuationPosition.Bottom, position.acceptsSwipe(1, direction))
                assertEquals(position != PunctuationPosition.Bottom, position.acceptsSwipe(-1, direction))
            }
        }
    }

    @Test
    fun shortKeyChangesFromBottomToTopRightThenUsesHiddenSetting() {
        val bottom = PunctuationPosition.Bottom
        assertEquals(bottom, bottom.fitToKey(35, 24f, 10f, 1))
        val compact = bottom.fitToKey(34, 24f, 10f, 1)
        assertEquals(PunctuationPosition.TopRight, compact)
        assertTrue(compact.acceptsSwipe(-1, SwipeSymbolDirection.Down))
        assertFalse(compact.acceptsSwipe(1, SwipeSymbolDirection.Down))
        val hidden = bottom.fitToKey(23, 24f, 10f, 1)
        assertEquals(PunctuationPosition.None, hidden)
        for (direction in SwipeSymbolDirection.entries) {
            assertEquals(direction == SwipeSymbolDirection.Down, hidden.acceptsSwipe(1, direction))
            assertEquals(direction == SwipeSymbolDirection.Up, hidden.acceptsSwipe(-1, direction))
        }
    }

    @Test
    fun largeSymbolsNeedEnoughCornerSpaceAndHiddenSymbolsStayHidden() {
        assertEquals(PunctuationPosition.None, PunctuationPosition.TopRight.fitToKey(24, 12f, 24f, 1))
        assertEquals(PunctuationPosition.TopRight, PunctuationPosition.TopCenter.fitToKey(25, 12f, 24f, 1))
        assertEquals(PunctuationPosition.TopCenter, PunctuationPosition.TopCenter.fitToKey(37, 12f, 24f, 1))
        assertEquals(PunctuationPosition.None, PunctuationPosition.None.fitToKey(70, 12f, 24f, 1))
    }
}
