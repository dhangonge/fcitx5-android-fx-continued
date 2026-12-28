/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.KeySym
import kotlin.math.abs

internal object NumberRowKeys {
    private const val DIGITS = "1234567890"

    val toolbar by lazy { digits(toolbar = true) }
    val keyboard by lazy { digits(toolbar = false) }

    private fun digits(toolbar: Boolean) = DIGITS.map { digit ->
        val label = digit.toString()
        KeyDef(
            KeyDef.Appearance.Text(
                displayText = label,
                textSize = 21f,
                border = if (toolbar) KeyDef.Appearance.Border.Off else KeyDef.Appearance.Border.Default,
                margin = !toolbar
            ),
            setOf(KeyDef.Behavior.Press(KeyAction.SymAction(KeySym(digit.code)))),
            arrayOf(KeyDef.Popup.Preview(label))
        )
    }

    fun alreadyPresent(rows: List<List<KeyDef>>): Boolean = rows.any { row ->
        if (row.size < DIGITS.length) return@any false
        val labels = row.mapNotNull { (it.appearance as? KeyDef.Appearance.Text)?.displayText?.singleOrNull() }
        DIGITS.all { it in labels }
    }

    fun shouldCollapse(dx: Float, dy: Float, rtl: Boolean, threshold: Float): Boolean {
        val towardEnd = if (rtl) -dx else dx
        return towardEnd > threshold && towardEnd > abs(dy)
    }

    // Scale resolved heights together. Custom layouts may have assigned the entire 100%.
    fun withNumberRow(heights: List<Float>): List<Float> {
        val share = 100f / (heights.size + 1)
        return listOf(share) + heights.map { it * (100f - share) / 100f }
    }
}
