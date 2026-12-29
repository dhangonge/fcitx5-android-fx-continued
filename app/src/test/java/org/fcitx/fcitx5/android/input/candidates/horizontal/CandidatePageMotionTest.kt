/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.horizontal.CandidatePageMotion.DragRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CandidatePageMotionTest {
    @Test fun physicalDragDirectionRespectsLayoutDirection() {
        assertTrue(CandidatePageMotion.forward(-80f, rtl = false))
        assertFalse(CandidatePageMotion.forward(80f, rtl = false))
        assertTrue(CandidatePageMotion.forward(80f, rtl = true))
        assertFalse(CandidatePageMotion.forward(-80f, rtl = true))
    }

    @Test fun trackHorizontallyWithoutAcceptingDiagonals() {
        assertTrue(CandidatePageMotion.isHorizontal(-28f, 6f))
        assertFalse(CandidatePageMotion.isHorizontal(28f, 20f))
        assertFalse(CandidatePageMotion.isHorizontal(0f, 0f))
    }

    @Test fun knownNeighborTracksFingerAndUnavailableDirectionsResistProgressively() {
        fun offset(dx: Float, range: DragRange) = CandidatePageMotion.dragOffset(dx, 300, range)
        assertEquals(80f, offset(80f, DragRange.Neighbor), 0f)
        assertEquals(-300f, offset(-400f, DragRange.Neighbor), 0f)
        val unknown = offset(80f, DragRange.Unknown)
        val edge = offset(80f, DragRange.Edge)
        assertTrue(unknown in edge..80f && unknown > edge && edge > 0f)
        assertEquals(-edge, offset(-80f, DragRange.Edge), 0f)
        assertTrue(offset(800f, DragRange.Edge) < 300 * DragRange.Edge.limit)
        assertTrue(offset(160f, DragRange.Edge) - edge < edge)
    }

    @Test fun resistanceAlsoDampsReleaseVelocity() {
        for (range in DragRange.entries) {
            val x = -52f
            val vx = 1000f
            val dt = 0.0001f
            val position = CandidatePageMotion.dragOffset(x, 300, range)
            val next = CandidatePageMotion.dragOffset(x + vx * dt, 300, range)
            assertEquals((next - position) / dt, CandidatePageMotion.dragVelocity(x, vx, 300, range), 0.6f)
        }
    }

    @Test fun distanceOrAlignedFlingCommitsButTapAndReversalDoNot() {
        fun commit(dx: Float, vx: Float = 0f, vy: Float = 0f) =
            CandidatePageMotion.shouldCommit(dx, vx, vy, 300, 1f, 8, 50)
        assertFalse(commit(5f, 1800f))
        assertFalse(commit(24f))
        assertTrue(commit(72f))
        assertTrue(commit(-24f, -900f))
        assertFalse(commit(-24f, -900f, 800f))
        assertFalse(commit(92f, -900f))
    }

    @Test fun springCarriesReleaseVelocityAndSettlesAtEitherTarget() {
        val back = CandidatePageMotion.Spring(42f, 0f, 150f)
        assertEquals(42f, back.offset(0.0), 0f)
        assertEquals(150f, back.velocity(0.0), 0f)
        assertTrue(back.offset(0.008) > 42f)
        assertFalse(back.isAtRest(0.008, back.offset(0.008)))
        assertTrue(back.isAtRest(0.6, back.offset(0.6)))

        val arrive = CandidatePageMotion.Spring(-80f, -300f, -700f)
        assertTrue(arrive.offset(1.0 / 120) in -300f..-80f)
        assertTrue(arrive.offset(1.0 / 60) < arrive.offset(1.0 / 120))
        assertTrue(abs(arrive.offset(0.25) + 300f) < 3f)
        assertTrue(abs(arrive.offset(0.6) + 300f) < 0.04f)
        assertTrue(arrive.isAtRest(0.6, arrive.offset(0.6)))
    }
}
