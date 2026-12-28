/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.font

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FontFallbackTest {
    @Test fun candidateAndCommentCanOverrideTheGlobalFontIndependently() {
        val fonts = mapOf("font" to "main", "cand_font" to "candidate", "comment_font" to "comment")
        assertEquals("comment", fonts.fontFor("comment_font"))
        assertEquals("candidate", fonts.fontFor("cand_font"))
        assertEquals("main", fonts.fontFor("key_main_font"))
    }

    @Test fun missingOrFailedCommentFontInheritsTheCandidateBeforeTheGlobalFont() {
        val fonts = mapOf("font" to "global", "cand_font" to "candidate", "comment_font" to null)
        assertEquals("candidate", fonts.fontFor("comment_font"))
        assertEquals("global", (fonts - "cand_font").fontFor("comment_font"))
        assertNull(emptyMap<String, String>().fontFor("comment_font"))
        assertNull(mapOf("comment_font" to "comment").fontFor("cand_font"))
    }
}
