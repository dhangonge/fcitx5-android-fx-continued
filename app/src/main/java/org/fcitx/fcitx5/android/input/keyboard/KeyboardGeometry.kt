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

    fun marginDp(margin: Int, scale: Float) =
        (margin * scale.coerceIn(0.5f, 1f)).roundToInt().coerceAtLeast(0)
}
