/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.CapabilityFlags

/** No coordinates or key strings survive the click. Zero means an observed centre tap. */
class PinyinTouch internal constructor(internal val session: Long, internal val side: Int) {
    internal companion object {
        private val rows = arrayOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

        // Evaluate on layout changes only. An arbitrary letter macro or a split gap is
        // not evidence that the physical neighbour is the next QWERTY letter.
        fun isQwerty(layout: List<List<KeyDef>>): Boolean {
            var rowIndex = 0
            for (row in layout) {
                val first = row.indexOfFirst { it is AlphabetKey }
                if (first < 0) continue
                val expected = rows.getOrNull(rowIndex++) ?: return false
                if (row.indexOfLast { it is AlphabetKey } != first + expected.lastIndex) return false
                expected.forEachIndexed { i, letter ->
                    val key = row[first + i] as? AlphabetKey ?: return false
                    if (key.composeOverride != null || key.character.singleOrNull()?.lowercaseChar() != letter ||
                        key.displayText.singleOrNull()?.lowercaseChar() != letter) return false
                }
            }
            return rowIndex == rows.size
        }

        fun allowsEditor(type: Int, options: Int, privateOptions: String?, flags: CapabilityFlags): Boolean {
            if (type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT ||
                type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0 ||
                options and (EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_FORCE_ASCII) != 0 ||
                flags.flags and CapabilityFlag.PasswordOrSensitive.flag != 0UL ||
                !privateOptions.isNullOrBlank()) return false
            return when (type and InputType.TYPE_MASK_VARIATION) {
                InputType.TYPE_TEXT_VARIATION_NORMAL, InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
                InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE, InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT -> true
                else -> false
            }
        }

        fun side(x: Float, y: Float, width: Int, height: Int): Int {
            if (width <= 0 || height <= 0 || y !in height * 0.15f..height * 0.85f) return 0
            return when {
                x in 0f..width * 0.16f -> -1
                x in width * 0.84f..width.toFloat() -> 1
                else -> 0
            }
        }
    }
}
