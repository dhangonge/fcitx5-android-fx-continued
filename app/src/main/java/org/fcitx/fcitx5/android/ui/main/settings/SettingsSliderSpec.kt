/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import kotlin.math.roundToInt

/** Integer values never enter Slider's Float domain: it only sees small, exact indices. */
class SettingsSliderSpec(min: Int, max: Int, step: Int, private val current: Int) {
    val minimum = min
    val maximum = max.coerceAtLeast(min)
    private val stride = step.toLong().coerceAtLeast(1L)
    private val values: IntArray

    val valueFrom = 0f
    val valueTo: Float
        get() = (values.size - 1).coerceAtLeast(1).toFloat()
    val stepSize = 1f
    val enabled: Boolean
        get() = values.size > 1
    val initialValue: Float
        get() = progressForValue(current)

    init {
        val distance = maximum.toLong() - minimum.toLong()
        val count = distance / stride
        // Bound memory and Float precision even for corrupt or full-Int-range descriptors.
        // Ordinary preference ranges retain every step; huge ranges sample the original grid.
        val samples = count.coerceAtMost(10_000L)
        val points = (0L..samples).map { index ->
            val gridIndex = if (samples == 0L) 0L else index * count / samples
            (minimum.toLong() + gridIndex * stride).toInt()
        }
        // Keep max reachable for non-divisible steps and preserve an off-grid stored value
        // when the user opens the dialog and presses OK without touching the thumb.
        values = (points + maximum + clamp(current)).distinct().sorted().toIntArray()
    }

    fun clamp(value: Int): Int = value.coerceIn(minimum, maximum)

    fun valueForProgress(progress: Float): Int {
        val index = if (progress.isFinite()) progress.roundToInt() else 0
        return values[index.coerceIn(0, values.lastIndex)]
    }

    fun progressForValue(value: Int): Float {
        val target = clamp(value)
        val found = values.binarySearch(target)
        if (found >= 0) return found.toFloat()
        val upper = (-found - 1).coerceAtMost(values.lastIndex)
        val lower = (upper - 1).coerceAtLeast(0)
        return if (target.toLong() - values[lower] <= values[upper].toLong() - target) {
            lower.toFloat()
        } else {
            upper.toFloat()
        }
    }
}
