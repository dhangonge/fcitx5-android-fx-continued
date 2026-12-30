/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.CandidateWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CandidatePressTest {
    private val target = CandidateTarget(4, 1, CandidateWord("", "例", "甲", token = 12))
    private val press = CandidatePress()

    @Test
    fun replacingTheWordOrListWhilePressedCannotSelectByTextOrIndex() {
        for (replacement in listOf(
            target.copy(word = target.word.copy(text = "新")),
            target.copy(word = target.word.copy(comment = "乙")),
            target.copy(word = target.word.copy(token = 13)),
            target.copy(word = target.word.copy(token = -12)),
            target.copy(index = 0), target.copy(session = 5), null
        )) {
            press.begin(target)
            assertNull(press.take(replacement))
            assertNull(press.take(target))
        }
        press.begin(target)
        press.invalidate()
        assertNull(press.take(target))
    }

    @Test
    fun redrawKeepsIdentityAndLongPressConsumesTheTap() {
        press.begin(target)
        assertEquals(target, press.take(target.copy()))
        assertNull(press.take(target))
        press.finish()
        // Accessibility click without a preceding down.
        assertEquals(target, press.take(target))
        assertNull(press.take(target.copy(word = CandidateWord.Empty)))
        press.begin(null)
        assertNull(press.take(target))
    }
}
