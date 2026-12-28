/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.cursor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorArrowTest {
    @Test fun suppressesRepeatedNavigationBeyondBothEdges() {
        repeat(15) {
            assertFalse(shouldSendEditorArrow(CursorRange(0, 0), true, false, false) { error("at start") })
            assertFalse(shouldSendEditorArrow(CursorRange(3, 3), false, true, false) { "" })
            assertFalse(shouldSendEditorArrow(CursorRange(-1, -1), true, true, false) { "" })
        }
    }

    @Test fun editorOwnsGraphemesLineWrappingAndSelectionCollapse() {
        for (text in listOf("a", "𠀀", "👩‍💻", "é", "\n")) {
            for (back in listOf(true, false)) {
                assertTrue(shouldSendEditorArrow(CursorRange(1, 1), back, true, false) { text })
            }
        }
        assertTrue(shouldSendEditorArrow(CursorRange(0, 5), true, true, false) { error("selection") })
        assertTrue(shouldSendEditorArrow(CursorRange(5, 0), false, true, false) { error("selection") })
    }

    @Test fun horizontalNavigationCanStillEnterRtlTextAtLogicalEdges() {
        assertTrue(shouldSendEditorArrow(CursorRange(), true, true, false) { "אב" })
        assertTrue(shouldSendEditorArrow(CursorRange(3, 3), false, true, false) { before ->
            if (before) "ب" else ""
        })
        assertFalse(shouldSendEditorArrow(CursorRange(), true, true, false) { "字" })
        assertFalse(shouldSendEditorArrow(CursorRange(3, 3), false, false, false) { "" })
    }

    @Test fun sensitiveAndRawEditorsNeverReadSurroundingText() {
        assertTrue(shouldSendEditorArrow(CursorRange(), false, true, true) { error("private") })
        assertTrue(shouldSendEditorArrow(CursorRange(), true, true, true) { error("private") })
        assertTrue(shouldSendEditorArrow(CursorRange(-1, -1), false, true, false) { null })
    }
}
