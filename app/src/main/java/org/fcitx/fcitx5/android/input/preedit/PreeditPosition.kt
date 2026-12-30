/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import kotlin.math.min

internal object PreeditPosition {
    // Android Layout addresses UTF-16 units. The engine expects a position in Unicode scalars.
    fun codePoint(text: CharSequence, prefix: Int, offset: Int): Int? {
        if (prefix !in 0 until text.length || offset !in prefix..text.length) return null
        val boundary = if (offset in (prefix + 1) until text.length && text[offset].isLowSurrogate() &&
            text[offset - 1].isHighSurrogate()
        ) offset - 1 else offset
        return Character.codePointCount(text, prefix, boundary)
    }

    fun reveal(scroll: Int, x: Int, width: Int, maxScroll: Int, inset: Int): Int {
        if (maxScroll <= 0 || width <= 0) return 0
        val margin = min(inset, width / 3)
        return scroll.coerceIn(x - width + margin, x - margin).coerceIn(0, maxScroll)
    }

    fun edgeStep(x: Float, width: Int, edge: Int, speed: Int): Int {
        val band = min(edge, width / 3)
        if (band <= 0) return 0
        val distance = when {
            x < band -> x - band
            x > width - band -> x - width + band
            else -> 0f
        }
        return ((distance / band).coerceIn(-1f, 1f) * speed).toInt()
    }
}
