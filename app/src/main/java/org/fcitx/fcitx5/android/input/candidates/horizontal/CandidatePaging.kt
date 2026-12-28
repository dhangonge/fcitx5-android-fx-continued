/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import kotlin.math.abs

internal class CandidatePaging {
    private val previousRows = ArrayDeque<Int>()

    fun reset() = previousRows.clear()

    // Engine indices are relative to the current page. Keep the exact row breaks
    // because candidate widths can vary considerably even within a single page.
    fun move(
        forward: Boolean,
        offset: Int,
        visible: Int,
        count: Int,
        hasPrev: Boolean,
        hasNext: Boolean
    ): Move? {
        if (offset !in 0 until count || visible <= 0) return null
        return when {
            forward && offset + visible < count -> {
                previousRows.addLast(offset)
                Move.Row(offset + visible)
            }
            !forward && offset > 0 -> Move.Row(previousRows.removeLastOrNull() ?: 0)
            forward && hasNext -> Move.Page(1)
            !forward && hasPrev -> Move.Page(-1)
            else -> null
        }
    }

    sealed interface Move {
        data class Row(val offset: Int) : Move
        data class Page(val delta: Int) : Move
    }

    companion object {
        fun activeIndex(
            cursor: Int,
            offset: Int,
            count: Int,
            moved: Boolean,
            highlightFirst: Boolean
        ): Int {
            val selected = when {
                cursor > 0 || (cursor == 0 && moved) -> cursor
                highlightFirst -> 0
                else -> return -1
            }
            return if (selected in offset until count) selected - offset else -1
        }

        fun horizontal(dx: Float, dy: Float, threshold: Int) =
            abs(dx) >= threshold && abs(dx) > abs(dy) * 1.5f
    }
}
