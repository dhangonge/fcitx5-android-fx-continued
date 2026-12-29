/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyRef
import org.fcitx.fcitx5.android.input.keyboard.MacroAction
import org.fcitx.fcitx5.android.input.keyboard.MacroStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardSearchInputTest {
    private val state = ClipboardSearchInputState()
    private var selecting = false
    private var changed = 0
    private var moved = 0
    private var resets = 0
    private val router = ClipboardSearchInputRouter(
        state, { selecting }, { changed++ }, { moved++ }, { resets++ }
    )

    private fun preedit(text: String, cursor: Int = -1) = FcitxEvent.ClientPreeditEvent(
        FormattedText(arrayOf(text), intArrayOf(0), cursor)
    )

    private fun commit(text: String, cursor: Int = -1) =
        FcitxEvent.CommitStringEvent(FcitxEvent.CommitStringEvent.Data(text, cursor))

    private fun key(sym: Int, unicode: Int = 0, up: Boolean = false) =
        FcitxEvent.KeyEvent(FcitxEvent.KeyEvent.Data(KeySym(sym), KeyStates.Virtual, unicode, up, 0))

    @Test
    fun searchRebuildKeepsTheVisibleQueryWithoutReplayingPreedit() {
        state.commit("🐧甲乙", 2)
        router.handleEvent(preedit("ni", 1))
        val saved = ClipboardSearchInputState().apply { restoreFrom(state) }
        state.clear()
        assertEquals("🐧甲ni乙", saved.text)
        assertEquals("", saved.preeditText)
        assertEquals(4, saved.displayCursor)
        saved.commit("新")
        assertEquals("🐧甲n新i乙", saved.text)
    }

    @Test
    fun restoredSelectionSurvivesClosingTheOldOverlay() {
        state.commit("一 🐧𠮷 三")
        state.selectWordAt(2)
        val saved = ClipboardSearchInputState().apply { restoreFrom(state) }
        state.clear()
        assertTrue(saved.hasSelection)
        assertEquals(2, saved.selectionStart)
        assertEquals(6, saved.selectionEnd)
        saved.commit("二")
        assertEquals("一 二 三", saved.text)
    }

    @Test
    fun shortWideWindowsLeaveRoomForBothPanes() {
        assertEquals(0, clipboardSearchPaneWidth(1080, 2400, 2.75f))
        assertEquals(0, clipboardSearchPaneWidth(530, 350, 1f))
        assertEquals(0, clipboardSearchPaneWidth(1200, 800, 1f))
        assertEquals(240, clipboardSearchPaneWidth(560, 360, 1f))
        assertEquals(280, clipboardSearchPaneWidth(640, 360, 1f))
        assertEquals(360, clipboardSearchPaneWidth(720, 360, 1f))
        assertEquals(375, clipboardSearchPaneWidth(750, 360, 1f))
        assertEquals(1056, clipboardSearchPaneWidth(2304, 980, 2.75f))
        assertEquals(384, clipboardSearchPaneWidth(1550, 470, 1f))
    }

    @Test
    fun resizingLandscapeSearchKeepsBothSidesUsable() {
        for (density in listOf(1f, 1.5f, 2.625f, 2.75f, 3.5f)) {
            var lastWidth = 0
            for (widthDp in 560..1100) {
                val width = (widthDp * density).toInt()
                val panel = clipboardSearchPaneWidth(width, (360 * density).toInt(), density)
                assertTrue(panel >= lastWidth)
                assertTrue(panel in (240 * density).toInt()..minOf(width / 2, (384 * density).toInt()))
                val minKeyboard = minOf(360, widthDp - 240)
                assertTrue(width - panel >= (minKeyboard * density).toInt())
                lastWidth = panel
            }
        }
    }

    @Test
    fun compositionAndCommitAreBothConsumedBySearch() {
        assertTrue(router.handleEvent(preedit("ni")))
        assertEquals("ni", state.text)
        assertTrue(router.handleEvent(commit("你")))
        assertTrue(router.handleEvent(preedit("")))
        assertEquals("你", state.text)
        assertEquals(2, changed)
        assertFalse(router.handleEvent(FcitxEvent.ReadyEvent()))
        assertFalse(router.handleEvent(FcitxEvent.CandidateListEvent(FcitxEvent.CandidateListEvent.Data())))
    }

    @Test
    fun directCommitResetsCompositionAndDoesNotResurrectIt() {
        router.handleEvent(preedit("zi"))
        assertTrue(router.handleAction(KeyAction.CommitAction("🐧")))
        assertEquals(1, resets)
        assertEquals("🐧", state.text)
        assertEquals(2, state.displayCursor)
        assertTrue(router.handleEvent(preedit("")))
        assertEquals(2, changed)
    }

    @Test
    fun batchSelectionOnlyConsumesEditorEvents() {
        state.commit("已输入")
        selecting = true
        assertTrue(router.handleEvent(preedit("zi")))
        assertTrue(router.handleEvent(commit("字")))
        assertTrue(router.handleEvent(key(FcitxKeyMapping.FcitxKey_BackSpace)))
        assertTrue(router.handleEvent(FcitxEvent.DeleteSurroundingEvent(FcitxEvent.DeleteSurroundingEvent.Data(1, 0))))
        assertTrue(router.handleAction(KeyAction.CommitAction("123")))
        assertTrue(router.handleAction(KeyAction.SymAction(KeySym('2'.code))))
        assertFalse(router.handleEvent(FcitxEvent.ReadyEvent()))
        assertFalse(router.handleAction(KeyAction.LayoutSwitchAction()))
        assertEquals("已输入", state.text)
        assertEquals(0, changed)
    }

    @Test
    fun physicalKeyFallbackUsesWholeCodePointsOnceAndRejectsControlKeys() {
        val penguin = 0x1f427
        assertTrue(router.handleEvent(key(penguin, penguin)))
        assertTrue(router.handleEvent(key(penguin, penguin, up = true)))
        assertTrue(router.handleEvent(key(FcitxKeyMapping.FcitxKey_Return, 13)))
        assertTrue(router.handleEvent(key(0, 0xd800)))
        assertTrue(router.handleEvent(key(0, 0x110000)))
        assertEquals("🐧", state.text)
        assertEquals(1, changed)
        assertTrue(router.handleEvent(key(FcitxKeyMapping.FcitxKey_Left)))
        assertEquals(0, state.displayCursor)
        assertEquals(1, moved)
        assertTrue(router.handleEvent(key(FcitxKeyMapping.FcitxKey_Delete)))
        assertEquals("", state.text)
    }

    @Test
    fun searchAllowsCompositionAndBlocksHostSideEffectsBeforeMacroStarts() {
        assertFalse(router.handleAction(KeyAction.SymAction(KeySym('3'.code))))
        assertFalse(router.handleAction(KeyAction.FcitxKeyAction("n", code = 0)))
        assertTrue(router.handleAction(KeyAction.MoveSelectionAction(-1)))
        assertTrue(router.handleAction(KeyAction.DeleteSelectionAction(-1)))
        assertTrue(router.handleAction(KeyAction.PickerSwitchAction()))
        assertTrue(router.handleAction(KeyAction.SpaceLongPressAction))
        val text = MacroStep.Text("ok")
        val letter = MacroStep.Tap(listOf(KeyRef.Fcitx("k")))
        val androidKey = MacroStep.Tap(listOf(KeyRef.Android(29)))
        assertFalse(router.handleAction(MacroAction(listOf(letter, text))))
        assertTrue(router.handleAction(MacroAction(listOf(text, androidKey))))
        assertTrue(router.handleAction(MacroAction(listOf(MacroStep.Edit("paste")))))
        assertTrue(router.handleAction(MacroAction(listOf(MacroStep.AppAction("voice")))))
        selecting = true
        assertTrue(router.handleAction(MacroAction(listOf(letter))))
        assertTrue(router.handleAction(MacroAction(listOf(text))))
    }

    @Test
    fun commitCursorAndSurroundingDeletionUseCodePointsButPreeditUsesUtf16() {
        router.handleEvent(commit("🐧𠮷abc", cursor = 2))
        assertEquals(4, state.displayCursor)
        router.handleEvent(preedit("🐧a", cursor = 2))
        assertEquals(6, state.displayCursor)
        router.handleEvent(preedit(""))
        assertTrue(router.handleEvent(FcitxEvent.DeleteSurroundingEvent(FcitxEvent.DeleteSurroundingEvent.Data(1, 1))))
        assertEquals("🐧bc", state.text)
        assertEquals(2, state.displayCursor)
        state.deleteSurrounding(Int.MAX_VALUE, -1)
        assertEquals("bc", state.text)
        state.commit("🐧", Int.MAX_VALUE)
        assertEquals(2, state.displayCursor)
    }

    @Test
    fun crossingDragHandlesCannotSplitASurrogatePair() {
        state.commit("🐧𠮷")
        state.selectWordAt(2)
        state.moveSelectionEdge(0, isStart = false)
        assertEquals(2, state.selectionEnd)
        state.moveSelectionEdge(4, isStart = true)
        assertEquals(0, state.selectionStart)
        state.commit("甲")
        assertEquals("甲𠮷", state.text)
        state.selectWordAt(2)
        state.moveSelectionEdge(3, isStart = true)
        assertEquals(1, state.selectionStart)
        state.backspace()
        assertEquals("甲", state.text)
    }

    @Test
    fun selectingAfterPreeditUsesCommittedTextOffsets() {
        state.commit("甲 乙 丙")
        state.setCursor(0)
        router.handleEvent(preedit("pin"))
        assertTrue(state.selectWordAt(5))
        assertEquals("乙", state.text.substring(state.selectionStart, state.selectionEnd))
        assertEquals("", state.preeditText)
        state.clear()
        router.handleEvent(preedit("abc"))
        assertFalse(state.selectWordAt(2))
        assertEquals("", state.text)
    }
}
