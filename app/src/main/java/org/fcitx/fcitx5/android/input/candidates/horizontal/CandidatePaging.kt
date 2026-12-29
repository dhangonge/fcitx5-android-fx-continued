/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

internal object CandidatePaging {
    /**
     * Pack each engine page independently: selection/action indices are page-relative.
     * Cap wide labels to make room for three readable cells when the viewport allows it.
     */
    fun rows(naturalWidths: IntArray, viewport: Int, divider: Int, minCellWidth: Int): List<Row> {
        if (viewport <= divider || naturalWidths.isEmpty()) return emptyList()
        val slots = (viewport / (minCellWidth + divider)).coerceIn(1, minOf(3, naturalWidths.size))
        val cellLimit = viewport / slots - divider
        val widths = naturalWidths.map { it.coerceIn(1, cellLimit) + divider }
        val ends = mutableListOf<Int>()
        var remaining = viewport
        widths.forEachIndexed { index, width ->
            if (width > remaining) {
                ends += index
                remaining = viewport
            }
            remaining -= width
        }
        // Avoid a sparse last row (e.g. 4 + 1) when the previous row can share a cell.
        if (ends.isNotEmpty()) {
            val split = ends.last()
            val previousStart = ends.getOrElse(ends.lastIndex - 1) { 0 }
            var boundary = split
            while (boundary - previousStart > widths.size - boundary + 1 && widths[boundary - 1] <= remaining) {
                remaining -= widths[--boundary]
            }
            ends[ends.lastIndex] = boundary
        }
        ends += widths.size
        return ends.mapIndexed { index, end ->
            val start = ends.getOrElse(index - 1) { 0 }
            val cells = IntArray(end - start) { widths[start + it] - divider }
            // The cap only sets row breaks. Give spare space back to compressed words
            // before distributing it as blank padding, including in NeverFillWidth.
            var extra = viewport - cells.sum() - divider * cells.size
            while (extra > 0) {
                val clipped = cells.indices.count { cells[it] < naturalWidths[start + it] }
                if (clipped == 0) break
                val share = (extra / clipped).coerceAtLeast(1)
                for (slot in cells.indices) {
                    val needed = naturalWidths[start + slot] - cells[slot]
                    if (needed <= 0) continue
                    val restored = minOf(needed, share, extra)
                    cells[slot] += restored
                    extra -= restored
                }
            }
            Row(start, cells)
        }
    }

    class Row(val start: Int, val widths: IntArray) {
        val end get() = start + widths.size
        fun contains(index: Int) = index in start until end
    }

    // Bulk lookups used by the expanded window are global; taps in the strip are not.
    fun pageOrigin(
        previousOrigin: Int, previousCount: Int, count: Int, hasPrev: Boolean,
        bulk: Boolean, samePage: Boolean, forward: Boolean?
    ): Int = when {
        !bulk || !hasPrev -> 0
        forward == true -> previousOrigin + previousCount
        forward == false -> (previousOrigin - count).coerceAtLeast(0)
        samePage -> previousOrigin
        else -> 0
    }

    fun activeIndex(selected: Int, offset: Int, count: Int) =
        if (selected in offset until count) selected - offset else -1
}

/** A page's initial cursor is not evidence of an explicit selection. */
internal class CandidateSelection {
    private var cursor = -1
    private var moved = false
    private var browsed = false

    fun update(cursor: Int, samePage: Boolean, fromSwipe: Boolean) {
        if (!samePage || fromSwipe) {
            moved = false
            browsed = fromSwipe
        } else if (cursor >= 0 && this.cursor >= 0 && cursor != this.cursor) {
            moved = true
        }
        this.cursor = cursor
    }

    fun selected(highlightFirst: Boolean): Int = when {
        moved -> cursor
        !browsed && cursor > 0 -> cursor
        highlightFirst -> 0
        else -> -1
    }

    fun reset() = update(-1, samePage = false, fromSwipe = false)
}
