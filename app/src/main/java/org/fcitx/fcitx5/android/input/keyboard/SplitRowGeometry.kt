/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.abs

/**
 * Widths are fractions of the full row. A non-positive width fills unused space.
 * Only the gap changes during calibration, so decide the key groups once.
 */
internal class SplitRowGeometry(
    private val widths: FloatArray,
    spaceIndices: List<Int>
) {
    private val fixedTotal = widths.sumOf { it.coerceAtLeast(0f).toDouble() }.toFloat()
    private val flexCount = widths.count { it <= 0f }
    private val bridge = spaceIndices.firstOrNull()?.takeIf { it in 1 until widths.lastIndex && flexCount <= 1 }

    private val base = FloatArray(widths.size) { i ->
        if (widths[i] > 0f) widths[i] else (1f - fixedTotal).coerceAtLeast(0f) / flexCount
    }

    // A single inner space bar spans the gap. Otherwise prefer a break next to a
    // space key if that keeps the two groups close to their natural widths.
    val splitAfter: Int? = if (bridge != null || widths.size < 2) null else chooseBoundary(spaceIndices)

    private fun chooseBoundary(spaces: List<Int>): Int {
        val total = base.sum()
        val ends = FloatArray(base.lastIndex)
        var end = 0f
        for (i in ends.indices) {
            end += base[i] / total
            ends[i] = abs(end - 0.5f)
        }
        val middle = ends.indices.minBy { ends[it] }
        val nearSpace = spaces.asSequence()
            .filter { it in 1 until widths.lastIndex }
            .flatMap { sequenceOf(it - 1, it) }
            .minByOrNull { ends[it] }
        return nearSpace?.takeIf { ends[it] <= ends[middle] + 0.06f } ?: middle
    }

    fun keyWidths(gap: Float): FloatArray {
        val result = FloatArray(widths.size)
        if (widths.size <= 1) {
            result.fill(1f)
        } else if (bridge != null) {
            fillBridgedRow(result, gap, bridge)
        } else {
            val boundary = checkNotNull(splitAfter)
            fillSide(result, gap, 0..boundary)
            fillSide(result, gap, boundary + 1..widths.lastIndex)
        }
        return result
    }

    private fun fillBridgedRow(result: FloatArray, gap: Float, space: Int) {
        val normalCount = widths.size - 1
        val fixed = fixedTotal - widths[space].coerceAtLeast(0f)
        val flexible = widths.indices.firstOrNull { it != space && widths[it] <= 0f }
        val fallback = if (flexible == null) 0f else fixed / (normalCount - 1)
        val scale = 1f - gap
        val target = ((fixed + fallback) * scale).coerceIn(0.25f, 1f - gap - 0.12f)
        // Shrink the flexible key first, keeping a share even for overfull custom rows.
        val flexWidth = if (flexible == null) 0f else {
            (target - fixed * scale).coerceAtLeast(target * 0.5f / normalCount)
        }
        for (i in widths.indices) {
            result[i] = when (i) {
                space -> 1f - target
                flexible -> flexWidth
                else -> widths[i] / fixed * (target - flexWidth)
            }
        }
    }

    private fun fillSide(result: FloatArray, gap: Float, indices: IntRange) {
        val capacity = (1f - gap) / 2f
        var fixed = 0f
        var flexible = 0
        for (i in indices) {
            if (widths[i] > 0f) fixed += base[i] else flexible++
        }
        val minFlexShare = (0.30f + (gap - 0.20f) * 0.80f).coerceIn(0.30f, 0.55f)
        val flexWidth = if (flexible == 0) 0f else maxOf(capacity * minFlexShare, capacity - fixed)
        for (i in indices) {
            result[i] = if (widths[i] > 0f) base[i] / fixed * (capacity - flexWidth) else flexWidth / flexible
        }
    }
}
