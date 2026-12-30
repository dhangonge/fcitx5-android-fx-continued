/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinTouchTest {
    @Test
    fun onlyCompletePhysicalRowsQualify() {
        fun row(keys: String) = keys.map { AlphabetKey(it.toString(), "/") }
        val rows = listOf(row("QWERTYUIOP"), row("asdfghjkl"), row("zxcvbnm"))
        assertTrue(PinyinTouch.isQwerty(rows))
        assertFalse(PinyinTouch.isQwerty(rows.reversed()))
        assertFalse(PinyinTouch.isQwerty(rows.dropLast(1)))
        assertFalse(PinyinTouch.isQwerty(listOf(row("qwertzuiop")) + rows.drop(1)))
        assertFalse(PinyinTouch.isQwerty(listOf(row("qwer") + SymbolKey("/") + row("tyuiop")) + rows.drop(1)))
        rows[1][0].composeOverride = AlphabetKey("o", "@")
        assertFalse(PinyinTouch.isQwerty(rows))
    }

    @Test
    fun privateUnknownOrNonTextFieldsAreIneligible() {
        fun allowed(type: Int = InputType.TYPE_CLASS_TEXT, options: Int = 0, privateOptions: String? = null,
                    flags: CapabilityFlags = CapabilityFlags.DefaultFlags) =
            PinyinTouch.allowsEditor(type, options, privateOptions, flags)
        assertTrue(allowed())
        assertTrue(allowed(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        assertFalse(allowed(InputType.TYPE_NULL))
        assertFalse(allowed(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertFalse(allowed(InputType.TYPE_CLASS_PHONE))
        listOf(
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        ).forEach { assertFalse(allowed(InputType.TYPE_CLASS_TEXT or it)) }
        assertFalse(allowed(options = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        assertFalse(allowed(options = EditorInfo.IME_FLAG_FORCE_ASCII))
        assertFalse(allowed(privateOptions = "incognito"))
        assertFalse(allowed(flags = CapabilityFlags(CapabilityFlag.Password)))
        assertFalse(allowed(flags = CapabilityFlags(CapabilityFlag.Sensitive)))
    }

    @Test
    fun edgesAreRelativeToTheActualKeyAndIgnoreCorners() {
        assertEquals(-1, PinyinTouch.side(2f, 28f, 41, 56))
        assertEquals(1, PinyinTouch.side(185f, 79f, 200, 160))
        assertEquals(0, PinyinTouch.side(99f, 80f, 200, 160))
        assertEquals(0, PinyinTouch.side(199f, 10f, 200, 160))
        assertEquals(0, PinyinTouch.side(-1f, 29f, 41, 56))
        assertEquals(0, PinyinTouch.side(0f, 0f, 0, 0))
    }
}
