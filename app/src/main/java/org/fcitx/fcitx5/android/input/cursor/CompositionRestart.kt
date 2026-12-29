/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.cursor

import android.text.InputType
import android.view.inputmethod.EditorInfo

// Web editors may alternate between "search" and "text" after each edit. The action
// button and line wrapping can change without changing the field or its contents.
internal fun compatibleTextEditor(oldType: Int, newType: Int, oldOptions: Int, newOptions: Int): Boolean {
    val lineFlags = InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE
    val actionFlags = EditorInfo.IME_MASK_ACTION or EditorInfo.IME_FLAG_NO_ENTER_ACTION
    return (oldType xor newType) and lineFlags.inv() == 0 &&
        (oldOptions xor newOptions) and actionFlags.inv() == 0 &&
        canRetainEditorState(newType, newOptions)
}

internal fun canRetainEditorState(inputType: Int, options: Int): Boolean {
    if (inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT ||
        options and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
    ) return false
    return when (inputType and InputType.TYPE_MASK_VARIATION) {
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD -> false
        else -> true
    }
}

internal inline fun matchesRestartedComposition(
    composing: CursorRange,
    text: String,
    selection: CursorRange,
    initialStart: Int,
    initialEnd: Int,
    before: (Int) -> CharSequence?,
    after: (Int) -> CharSequence?
): Boolean {
    if (text.length !in 1..256 || composing.start < 0 || composing.end - composing.start != text.length ||
        initialStart != initialEnd || !selection.rangeEquals(initialStart) || !composing.contains(initialStart)
    ) return false
    val left = initialStart - composing.start
    val right = composing.end - initialStart
    if (left > 0 && before(left)?.toString() != text.substring(0, left)) return false
    return right == 0 || after(right)?.toString() == text.substring(left)
}
