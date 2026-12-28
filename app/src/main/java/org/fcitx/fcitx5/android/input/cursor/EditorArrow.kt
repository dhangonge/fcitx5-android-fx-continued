/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.cursor

/**
 * Keep native cursor movement for grapheme clusters, wrapped lines and selections.
 * A null query means the host cannot report a boundary. Do not treat that as empty.
 */
internal inline fun shouldSendEditorArrow(
    selection: CursorRange,
    backward: Boolean,
    horizontal: Boolean,
    rawKeys: Boolean,
    adjacentText: (before: Boolean) -> CharSequence?
): Boolean {
    if (rawKeys || selection.isNotEmpty()) return true
    val atStart = backward && selection.start == 0
    if (!atStart && adjacentText(backward)?.isEmpty() != true) return true
    if (!horizontal) return false

    // At a logical edge of an RTL run the opposite visual direction can still be valid.
    val other = adjacentText(!backward) ?: return false
    if (other.isEmpty()) return false
    val codePoint = if (backward) Character.codePointAt(other, 0)
        else Character.codePointBefore(other, other.length)
    return when (Character.getDirectionality(codePoint)) {
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
        else -> false
    }
}
