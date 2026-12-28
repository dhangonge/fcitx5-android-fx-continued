/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputDeviceManagerTest {
    @Test
    fun virtualSearchKeysDoNotHideTheKeyboardForTheNextEditor() {
        assertFalse(isHardwareTypingKey(KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 'a'.code))
        assertFalse(isHardwareTypingKey(3, KeyEvent.FLAG_SOFT_KEYBOARD, 'a'.code))
        assertFalse(isHardwareTypingKey(3, KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_EDITOR_ACTION, 10))
    }

    @Test
    fun onlyHardwareTypingChangesDeviceMode() {
        assertFalse(isHardwareTypingKey(3, 0, 0))
        assertTrue(isHardwareTypingKey(3, 0, 'a'.code))
        assertTrue(isHardwareTypingKey(3, KeyEvent.FLAG_FROM_SYSTEM, '1'.code))
    }
}
