/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.ui.main.settings.design.PreferenceShapeResolver
import org.fcitx.fcitx5.android.ui.main.settings.design.PreferenceShapeResolver.Row
import org.fcitx.fcitx5.android.ui.main.settings.design.PreferenceShapeResolver.Shape.*
import org.junit.Assert.assertEquals
import org.junit.Test

class PreferenceShapeResolverTest {
    @Test fun emptyAndSingle() {
        assertEquals(emptyList<Any>(), PreferenceShapeResolver.resolve(emptyList()))
        assertEquals(listOf(SINGLE), PreferenceShapeResolver.resolve(listOf(Row("one"))))
    }

    @Test fun headingsBreakGroupsAndNeverGetCards() {
        val rows = listOf(Row(isHeading = true), Row("a"), Row("b"), Row("c"), Row(isHeading = true), Row("d"), Row(isHeading = true))
        assertEquals(listOf(NONE, FIRST, MIDDLE, LAST, NONE, SINGLE, NONE), PreferenceShapeResolver.resolve(rows))
    }

    @Test fun sectionsBreakWithoutHeadings() {
        val rows = listOf(Row("a", sectionId = "x"), Row("b", sectionId = "x"), Row("c", sectionId = "y"), Row("d"))
        assertEquals(listOf(FIRST, LAST, SINGLE, SINGLE), PreferenceShapeResolver.resolve(rows))
    }

    @Test fun nestedCustomHeadingsFromDynamicConfigBreakCards() {
        // PreferenceScreenFactory.custom flattens nested headings into the visible screen.
        val rows = listOf(
            Row("top"), Row("outer", isHeading = true), Row("outerValue"),
            Row("nested", isHeading = true), Row("nestedA"), Row("nestedB"),
            Row("emptyCustom", isHeading = true), Row("nextCustom", isHeading = true),
            Row("nextValue"), Row("trailingCustom", isHeading = true)
        )
        assertEquals(
            listOf(SINGLE, NONE, SINGLE, NONE, FIRST, LAST, NONE, NONE, SINGLE, NONE),
            PreferenceShapeResolver.resolve(rows)
        )
    }

    @Test fun dynamicConfigHiddenChildrenLeaveConsecutiveHeadingsSafe() {
        val rows = listOf(Row("outer", true), Row("hiddenKeyGroup", true), Row("visible"))
        assertEquals(listOf(NONE, NONE, SINGLE), PreferenceShapeResolver.resolve(rows))
        assertEquals(listOf(NONE, NONE), PreferenceShapeResolver.resolve(rows.dropLast(1)))
    }

    @Test fun removalAndAppendedToolsRecalculateBoundaries() {
        val rows = listOf(Row("a"), Row("b"), Row("tool"))
        assertEquals(listOf(FIRST, MIDDLE, LAST), PreferenceShapeResolver.resolve(rows))
        assertEquals(listOf(FIRST, LAST), PreferenceShapeResolver.resolve(rows.filter { it.key != "b" }))
        assertEquals(listOf(SINGLE), PreferenceShapeResolver.resolve(rows.takeLast(1)))
    }
}
