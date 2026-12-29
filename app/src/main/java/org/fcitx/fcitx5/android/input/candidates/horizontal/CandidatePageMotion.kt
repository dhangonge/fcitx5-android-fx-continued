/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

internal object CandidatePageMotion {
    enum class DragRange(val limit: Float, val grip: Float) {
        Neighbor(1f, 1f),
        Unknown(0.4f, 0.8f),
        Edge(0.18f, 0.4f)
    }

    fun forward(dx: Float, rtl: Boolean) = if (rtl) dx > 0f else dx < 0f

    fun isHorizontal(dx: Float, dy: Float) = abs(dx) > abs(dy) * 1.5f

    fun dragOffset(dx: Float, width: Int, range: DragRange): Float {
        if (range == DragRange.Neighbor) return dx.coerceIn(-width.toFloat(), width.toFloat())
        val limit = range.limit * width
        val travel = abs(dx) * range.grip
        return sign(dx) * limit * travel / (limit + travel)
    }

    // Derivative of dragOffset: release with the layer's velocity, not the finger's.
    fun dragVelocity(dx: Float, vx: Float, width: Int, range: DragRange): Float {
        if (range == DragRange.Neighbor) return if (abs(dx) < width) vx else 0f
        val limit = range.limit * width
        val fraction = limit / (limit + abs(dx) * range.grip)
        return vx * range.grip * fraction * fraction
    }

    fun shouldCommit(
        dx: Float,
        vx: Float,
        vy: Float,
        width: Int,
        density: Float,
        slop: Int,
        minFlingVelocity: Int
    ): Boolean {
        val fling = max(minFlingVelocity.toFloat(), 600f * density)
        val along = if (isHorizontal(vx, vy)) vx * sign(dx) else 0f
        if (along <= -fling) return false
        val distance = max(2f * slop, min(width * 0.26f, 72f * density))
        return abs(dx) >= distance || (along >= fling && abs(dx) >= max(slop.toFloat(), 10f * density))
    }

    // Exact solution of a critically damped spring, independent of refresh rate.
    class Spring(start: Float, val target: Float, initialVelocity: Float) {
        private val displacement = start - target
        private val velocityTerm = initialVelocity + FREQUENCY * displacement

        fun offset(seconds: Double): Float =
            target + ((displacement + velocityTerm * seconds) * exp(-FREQUENCY * seconds)).toFloat()

        fun velocity(seconds: Double): Float =
            ((velocityTerm - FREQUENCY * (displacement + velocityTerm * seconds)) *
                exp(-FREQUENCY * seconds)).toFloat()

        fun isAtRest(seconds: Double, offset: Float): Boolean =
            abs(offset - target) < 0.5f && abs(velocity(seconds)) < 5f

        private companion object {
            const val FREQUENCY = 26f
        }
    }
}
