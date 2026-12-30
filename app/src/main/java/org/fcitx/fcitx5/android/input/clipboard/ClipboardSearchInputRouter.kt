/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyRef
import org.fcitx.fcitx5.android.input.keyboard.MacroAction
import org.fcitx.fcitx5.android.input.keyboard.MacroStep

/** The query is a separate editor. Only a deliberate result click should write to the app. */
internal class ClipboardSearchInputRouter(
    private val state: ClipboardSearchInputState,
    private val selecting: () -> Boolean,
    private val onInputChanged: () -> Unit,
    private val onCursorMoved: () -> Unit,
    private val resetEngine: () -> Unit
) {
    companion object {
        fun isEditorEvent(event: FcitxEvent<*>): Boolean =
            event is FcitxEvent.CommitStringEvent || event is FcitxEvent.ClientPreeditEvent ||
                event is FcitxEvent.DeleteSurroundingEvent || event is FcitxEvent.KeyEvent
    }

    fun handleEvent(event: FcitxEvent<*>): Boolean {
        if (!isEditorEvent(event)) return false
        if (selecting()) return true
        when (event) {
            is FcitxEvent.CommitStringEvent -> state.commit(event.data.text, event.data.cursor)
            is FcitxEvent.ClientPreeditEvent -> {
                if (event.data.isEmpty() && state.preeditText.isEmpty()) return true
                state.setPreedit(event.data)
            }
            is FcitxEvent.DeleteSurroundingEvent ->
                state.deleteSurrounding(event.data.before, event.data.after)
            is FcitxEvent.KeyEvent -> {
                if (event.data.up) return true
                when (val sym = event.data.sym.sym) {
                    FcitxKeyMapping.FcitxKey_BackSpace -> state.backspace()
                    FcitxKeyMapping.FcitxKey_Delete -> state.delete()
                    FcitxKeyMapping.FcitxKey_Left, FcitxKeyMapping.FcitxKey_Right -> {
                        state.moveCursor(if (sym == FcitxKeyMapping.FcitxKey_Left) -1 else 1)
                        onCursorMoved()
                        return true
                    }
                    else -> {
                        val code = event.data.unicode
                        if (!Character.isValidCodePoint(code) || Character.isISOControl(code) ||
                            code in 0xd800..0xdfff
                        ) return true
                        state.commit(String(Character.toChars(code)))
                    }
                }
            }
            else -> return false
        }
        onInputChanged()
        return true
    }

    fun handleAction(action: KeyAction): Boolean = when (action) {
        is KeyAction.CommitAction -> {
            if (!selecting()) {
                if (state.preeditText.isNotEmpty()) resetEngine()
                state.commit(action.text)
                onInputChanged()
            }
            true
        }
        // Let the current input method compose letters and select candidates as usual.
        is KeyAction.SymAction, is KeyAction.FcitxKeyAction -> selecting()
        KeyAction.CancelSelectionAction, is KeyAction.MoveSelectionAction, is KeyAction.DeleteSelectionAction,
        KeyAction.QuickPhraseAction, KeyAction.UnicodeAction, KeyAction.SpaceLongPressAction,
        is KeyAction.PickerSwitchAction -> true
        is MacroAction -> action.steps.any { step ->
            when (step) {
                is MacroStep.LayerSwitch -> false
                is MacroStep.Text -> selecting()
                is MacroStep.Tap -> selecting() || step.keys.any { it !is KeyRef.Fcitx }
                else -> true
            }
        }
        else -> false
    }
}
