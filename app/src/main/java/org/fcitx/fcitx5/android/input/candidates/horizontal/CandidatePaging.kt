/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import kotlin.math.abs

internal class CandidatePaging {
    private data class PageRows(val signature: Int, val offset: Int, val rows: List<Int>)

    private val previousRows = ArrayDeque<Int>()
    private val previousPages = ArrayDeque<PageRows>()
    private var pendingPage = 0

    fun reset() {
        previousRows.clear()
        previousPages.clear()
        pendingPage = 0
    }

    // Save just the row breaks, never the candidate text. Stepping back across an
    // engine page should undo one swipe, including on pages wider than the bar.
    fun requestPage(delta: Int, signature: Int, offset: Int) {
        if (pendingPage != 0) reset()
        if (delta > 0) {
            if (previousPages.size == 32) previousPages.removeFirst()
            previousPages.addLast(PageRows(signature, offset, previousRows.toList()))
        }
        pendingPage = delta
    }

    fun acceptPage(signature: Int, count: Int, hasPrev: Boolean): Int {
        val direction = pendingPage
        pendingPage = 0
        previousRows.clear()
        if (direction > 0 && count > 0 && hasPrev) return 0
        if (direction < 0) {
            val saved = previousPages.removeLastOrNull()
            if (saved != null && saved.signature == signature && saved.offset in 0 until count) {
                previousRows.addAll(saved.rows)
                return saved.offset
            }
        }
        previousPages.clear()
        return 0
    }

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
