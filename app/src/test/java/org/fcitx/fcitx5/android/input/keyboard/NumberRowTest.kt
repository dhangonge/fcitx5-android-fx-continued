/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberRowTest {
    @Test
    fun bothRowsLabelPreviewAndSendTheSameTenDigits() {
        for (row in listOf(NumberRowKeys.toolbar, NumberRowKeys.keyboard)) {
            assertEquals(10, row.size)
            assertEquals(1f, row.sumOf { it.appearance.percentWidth.toDouble() }.toFloat(), 0.0001f)
            "1234567890".forEachIndexed { index, digit ->
                val key = row[index]
                val appearance = key.appearance as KeyDef.Appearance.Text
                assertEquals(digit.toString(), appearance.displayText)
                assertTrue(appearance.textSize > 0f)
                assertEquals(digit.toString(), (key.popup!!.single() as KeyDef.Popup.Preview).content)
                val press = key.behaviors.single() as KeyDef.Behavior.Press
                assertEquals(digit.code, (press.action as KeyAction.SymAction).sym.sym)
            }
        }
    }

    @Test
    fun existingRowIsDetectedEvenWithExtraKeysOrDifferentOrder() {
        val digits = NumberRowKeys.keyboard
        val letter = KeyDef(KeyDef.Appearance.AltText("Q", "1", "Q", 23f), emptySet())
        assertTrue(NumberRowKeys.alreadyPresent(listOf(listOf(letter), digits.reversed() + letter)))
        assertFalse(NumberRowKeys.alreadyPresent(listOf(digits.drop(1) + letter)))
        assertFalse(NumberRowKeys.alreadyPresent(listOf(List(10) { letter })))
    }

    @Test
    fun fullyAllocatedLayoutsKeepTheirProportionsAndTotalHeight() {
        val custom = listOf(20f, 30f, 30f, 20f)
        assertEquals(listOf(20f, 16f, 24f, 24f, 16f), NumberRowKeys.withNumberRow(custom))
        assertEquals(List(5) { 20f }, NumberRowKeys.withNumberRow(List(4) { 25f }))
        val threeRows = NumberRowKeys.withNumberRow(listOf(30f, 30f, 40f))
        assertEquals(100f, threeRows.sum(), 0.0001f)
        assertTrue(threeRows.all { it > 0f })
    }

    @Test
    fun onlyADeliberateSwipeTowardTheEndCollapsesThePasswordRow() {
        assertTrue(NumberRowKeys.shouldCollapse(52f, 2f, false, 40f))
        assertTrue(NumberRowKeys.shouldCollapse(-52f, 2f, true, 40f))
        assertFalse(NumberRowKeys.shouldCollapse(-52f, 2f, false, 40f))
        assertFalse(NumberRowKeys.shouldCollapse(52f, 2f, true, 40f))
        assertFalse(NumberRowKeys.shouldCollapse(52f, -80f, false, 40f))
        assertFalse(NumberRowKeys.shouldCollapse(20f, 2f, false, 40f))
    }

    @Test
    fun aCustomNumberPadIsDistinguishedFromTemporaryTextLayers() {
        val layout = NumericLayoutOverrideController()
        layout.beginSession("pin")
        assertTrue(layout.showingNumericLayout)
        layout.force("letters")
        assertFalse(layout.showingNumericLayout)
        layout.force(null)
        assertTrue(layout.showingNumericLayout)
        layout.dismiss()
        assertFalse(layout.showingNumericLayout)

        layout.activateManual("pin")
        assertTrue(layout.showingNumericLayout)
        layout.force("symbols")
        assertFalse(layout.showingNumericLayout)
        layout.releaseManual()
        assertFalse(layout.showingNumericLayout)
        layout.beginSession(null)
        layout.force("pin")
        assertFalse(layout.showingNumericLayout)
    }
}
