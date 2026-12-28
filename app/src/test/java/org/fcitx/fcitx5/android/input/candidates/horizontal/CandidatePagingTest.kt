/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.horizontal.CandidatePaging.Move
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidatePagingTest {
    private val paging = CandidatePaging()

    @Test fun showEveryLocalRowBeforeChangingEnginePage() {
        assertEquals(Move.Row(2), paging.move(true, 0, 2, 6, false, true))
        assertEquals(Move.Row(5), paging.move(true, 2, 3, 6, false, true))
        assertEquals(Move.Page(1), paging.move(true, 5, 1, 6, false, true))
        assertEquals(Move.Row(2), paging.move(false, 5, 1, 6, false, true))
        assertEquals(Move.Row(0), paging.move(false, 2, 3, 6, false, true))
        assertNull(paging.move(false, 0, 2, 6, false, true))
    }

    @Test fun reverseAcrossEnginePagesRestoresEachLastVisibleRow() {
        paging.move(true, 0, 2, 7, false, true)
        paging.move(true, 2, 3, 7, false, true)
        paging.requestPage(1, 11, 5)
        assertEquals(0, paging.acceptPage(22, 4, true))
        paging.move(true, 0, 3, 4, true, true)
        paging.requestPage(1, 22, 3)
        assertEquals(0, paging.acceptPage(33, 2, true))
        paging.requestPage(-1, 33, 0)
        assertEquals(3, paging.acceptPage(22, 4, true))
        assertEquals(Move.Row(0), paging.move(false, 3, 1, 4, true, true))
        paging.requestPage(-1, 22, 0)
        assertEquals(5, paging.acceptPage(11, 7, false))
        assertEquals(Move.Row(2), paging.move(false, 5, 2, 7, false, true))
        assertEquals(Move.Row(0), paging.move(false, 2, 3, 7, false, true))
    }

    @Test fun unexpectedResultsNewInputAndWidthChangesDiscardSavedOffsets() {
        fun leavePage() {
            paging.requestPage(1, 11, 5)
            paging.acceptPage(22, 6, true)
        }
        leavePage()
        paging.requestPage(-1, 22, 0)
        assertEquals(0, paging.acceptPage(99, 7, false))
        leavePage()
        paging.requestPage(-1, 22, 0)
        assertEquals(0, paging.acceptPage(11, 4, false))
        leavePage()
        paging.acceptPage(33, 7, false)
        paging.requestPage(-1, 33, 0)
        assertEquals(0, paging.acceptPage(11, 7, false))
        leavePage()
        paging.reset()
        paging.requestPage(-1, 22, 0)
        assertEquals(0, paging.acceptPage(11, 7, false))
    }

    @Test fun startEndAndUnmeasuredRowsDoNotWrapOrSkip() {
        assertNull(paging.move(true, 0, 0, 5, false, true))
        assertNull(paging.move(false, 0, 0, 0, true, false))
        assertNull(paging.move(true, 0, 3, 3, true, false))
        assertEquals(Move.Page(-1), paging.move(false, 0, 3, 3, true, false))
    }

    @Test fun newCompositionAndCursorShiftDoNotUseOldRowBreaks() {
        paging.move(true, 0, 2, 5, true, true)
        paging.move(true, 2, 2, 5, true, true)
        paging.reset()
        assertEquals(Move.Row(0), paging.move(false, 1, 3, 4, true, false))
    }

    @Test fun highlightingDoesNotChangeSelectionOrFollowTheFirstVisibleRow() {
        fun active(cursor: Int, offset: Int = 0, moved: Boolean = false, enabled: Boolean = true) =
            CandidatePaging.activeIndex(cursor, offset, 7, moved, enabled)
        assertEquals(-1, active(0, enabled = false))
        assertEquals(0, active(0, moved = true, enabled = false))
        assertEquals(0, active(-1))
        assertEquals(0, active(0))
        assertEquals(-1, active(0, offset = 3))
        assertEquals(1, active(4, offset = 3))
        assertEquals(2, active(2, enabled = false))
        assertEquals(-1, CandidatePaging.activeIndex(0, 0, 0, false, true))
    }

    @Test fun diagonalDragsAndSmallMovementsAreNotPageSwipes() {
        assertFalse(CandidatePaging.horizontal(20f, 2f, 32))
        assertFalse(CandidatePaging.horizontal(33f, 26f, 32))
        assertFalse(CandidatePaging.horizontal(-35f, -64f, 32))
        assertTrue(CandidatePaging.horizontal(32f, 1f, 32))
        assertTrue(CandidatePaging.horizontal(-40f, 5f, 32))
    }
}
