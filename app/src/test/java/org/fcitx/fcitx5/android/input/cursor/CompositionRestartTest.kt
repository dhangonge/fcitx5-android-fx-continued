/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.cursor

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositionRestartTest {
    private val web = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or
        InputType.TYPE_TEXT_FLAG_AUTO_CORRECT

    @Test
    fun actionAndWrappingChangesCanRetainTheWord() {
        val multiline = web or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        assertTrue(compatibleTextEditor(web, multiline, EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_NONE))
        assertTrue(compatibleTextEditor(multiline, web, EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_NEXT))
    }

    @Test
    fun changedHintsPrivateAndNonTextEditorsAreExcluded() {
        for (type in listOf(
            InputType.TYPE_NULL, InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        )) {
            assertFalse(compatibleTextEditor(type, type, 0, 0))
            assertFalse(compatibleTextEditor(web, type, 0, 0))
        }
        val privateMode = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        assertFalse(compatibleTextEditor(web, web, privateMode, privateMode))
        assertFalse(compatibleTextEditor(web, web, privateMode, 0))
        assertFalse(compatibleTextEditor(web, web or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 0, 0))
    }

    @Test
    fun eachRestartChecksOnlyTheComposingSpan() {
        val word = "morning"
        for (length in 1..word.length) {
            val text = word.take(length)
            val end = 32 + length
            assertTrue(matchesRestartedComposition(
                CursorRange(32, end), text, CursorRange(end, end), end, end,
                before = { check(it == length); text }, after = { error("no suffix") }
            ))
        }
    }

    @Test
    fun bothSidesOfAnInternalCursorMustMatchExactly() {
        fun match(left: String?, right: String?) = matchesRestartedComposition(
            CursorRange(2, 6), "a😃b", CursorRange(5, 5), 5, 5,
            before = { check(it == 3); left }, after = { check(it == 1); right }
        )
        assertTrue(match("a😃", "b"))
        assertFalse(match("a😃", "x"))
        assertFalse(match("😃", "b"))
        assertFalse(match(null, "b"))
        assertFalse(match("a😃", null))
    }

    @Test
    fun hostClearingOrReplacingPreeditDoesNotResurrectThePreviousWord() {
        fun matches(rest: String) = matchesRestartedComposition(
            CursorRange(0, 7), "morning", CursorRange(0, 0), 0, 0,
            before = { error("nothing before field start") },
            after = { check(it == 7); rest }
        )
        assertFalse(matches(""))
        assertFalse(matches("evening"))
        assertTrue(matches("morning"))
    }

    @Test
    fun changedSelectionAndInvalidRangesDoNotReadTheEditor() {
        fun match(range: CursorRange, start: Int, end: Int, text: String = "data") =
            matchesRestartedComposition(
                range, text, CursorRange(5, 5), start, end,
                before = { error("unexpected read") }, after = { error("unexpected read") }
            )
        assertFalse(match(CursorRange(1, 5), 4, 4))
        assertFalse(match(CursorRange(1, 5), 5, 3))
        assertFalse(match(CursorRange(1, 4), 5, 5))
        assertFalse(match(CursorRange(-1, 3), 5, 5))
        assertFalse(match(CursorRange(1, 258), 5, 5, "a".repeat(257)))
    }
}
