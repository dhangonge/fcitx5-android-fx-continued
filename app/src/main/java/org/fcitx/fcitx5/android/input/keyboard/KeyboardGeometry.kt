/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.roundToInt

internal object KeyboardGeometry {
    fun widthDp(widthPx: Int, density: Float, sidePaddingDp: Int = 0): Int {
        val padding = (sidePaddingDp * density).roundToInt()
        return ((widthPx - 2 * padding).coerceAtLeast(0) / density).toInt()
    }

    fun maxSidePaddingDp(widthPx: Int, density: Float) =
        (((widthPx - widthPx / 2) / 2).coerceAtLeast(0) / density).toInt()

    // Check the larger of the portrait and landscape paddings before switching.
    // Otherwise a wider landscape margin can undo the split and cause a resize loop.
    fun fitsSplit(widthPx: Int, density: Float, paddingDp: Int, floating: Boolean, thresholdDp: Int): Boolean {
        val padding = (paddingDp * density).roundToInt()
        val effective = if (floating) (padding * 0.8).toInt() else padding
        return widthDp(widthPx - 2 * effective, density) >= thresholdDp
    }

    fun marginDp(margin: Int, scale: Float) =
        (margin * scale.coerceIn(0.5f, 1f)).roundToInt().coerceAtLeast(0)
}
