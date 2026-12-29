/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidatePagingTest {
    private fun rows(vararg widths: Int, viewport: Int = 300) =
        CandidatePaging.rows(widths, viewport, 1, 52)

    @Test fun packsLongCandidatesAndRebalancesASingleTail() {
        assertEquals(listOf(3, 2), rows(70, 70, 70, 70, 70).map { it.widths.size })
        assertEquals(listOf(3, 2), rows(300, 300, 300, 300, 300).map { it.widths.size })
        assertEquals(listOf(5), rows(40, 40, 40, 40, 40).map { it.widths.size })
    }

    @Test fun longLabelsCanReclaimSpaceNotUsedByShortNeighbors() {
        val mixed = rows(400, 40, 40).single()
        assertEquals(listOf(217, 40, 40), mixed.widths.toList())
        assertEquals(listOf(140, 40, 40), rows(140, 40, 40).single().widths.toList())
        assertEquals(listOf(149, 149), rows(300, 300, 300, 300, 300).last().widths.toList())
    }

    @Test fun preservesEveryEngineIndexAndFitsEveryRow() {
        for (viewport in 37..401) {
            val widths = intArrayOf(400, 43, 81, 73, 280, 20, 400, 110, 65)
            val result = CandidatePaging.rows(widths, viewport, 1, 52)
            assertEquals(widths.indices.toList(), result.flatMap { (it.start until it.end).toList() })
            assertTrue(result.all { it.widths.sum() + it.widths.size <= viewport })
        }
    }

    @Test fun genuinelyShortEnginePagesAreNotPaddedWithDuplicates() {
        assertTrue(rows().isEmpty())
        assertTrue(rows(40, viewport = 0).isEmpty())
        assertEquals(1, rows(800).single().widths.size)
        assertEquals(2, rows(800, 800).single().widths.size)
    }

    @Test fun swipeDoesNotArmHighlightEvenIfTheEngineMovesItsCursor() {
        val selection = CandidateSelection()
        selection.update(0, samePage = false, fromSwipe = false)
        assertEquals(-1, selection.selected(false))
        selection.update(2, samePage = false, fromSwipe = true)
        assertEquals(-1, selection.selected(false))
        selection.update(2, samePage = true, fromSwipe = false)
        assertEquals(-1, selection.selected(false))
        selection.update(0, samePage = false, fromSwipe = true)
        assertEquals(-1, selection.selected(false))
        assertEquals(0, selection.selected(true))
        selection.update(1, samePage = true, fromSwipe = false)
        assertEquals(1, selection.selected(false))
        selection.update(0, samePage = true, fromSwipe = false)
        assertEquals(0, selection.selected(false))
    }

    @Test fun highlightingFollowsTheSelectionNotTheViewport() {
        assertEquals(-1, CandidatePaging.activeIndex(0, 2, 5))
        assertEquals(1, CandidatePaging.activeIndex(3, 2, 5))
        assertEquals(-1, CandidatePaging.activeIndex(5, 2, 5))
    }

    @Test fun expandedBulkOffsetTracksSwipesIncludingAShortLastPage() {
        assertEquals(5, CandidatePaging.pageOrigin(0, 5, 5, true, true, false, true))
        assertEquals(10, CandidatePaging.pageOrigin(5, 5, 2, true, true, false, true))
        assertEquals(5, CandidatePaging.pageOrigin(10, 2, 5, true, true, false, false))
        assertEquals(5, CandidatePaging.pageOrigin(5, 5, 5, true, true, true, null))
        assertEquals(0, CandidatePaging.pageOrigin(5, 5, 5, false, true, false, false))
        assertEquals(0, CandidatePaging.pageOrigin(0, 5, 5, true, false, false, true))
    }

    @Test fun delayedDefaultCursorDoesNotCountAsUserMovement() {
        val selection = CandidateSelection()
        selection.update(-1, samePage = false, fromSwipe = true)
        selection.update(0, samePage = true, fromSwipe = false)
        assertEquals(-1, selection.selected(false))
    }
}
