/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

object PreferenceShapeResolver {
    enum class Shape { NONE, SINGLE, FIRST, MIDDLE, LAST }

    data class Row(val key: String? = null, val isHeading: Boolean = false, val sectionId: String? = null)

    fun resolve(rows: List<Row>): List<Shape> = rows.mapIndexed { index, row ->
        if (row.isHeading) return@mapIndexed Shape.NONE
        fun joins(other: Row?) = other != null && !other.isHeading && other.sectionId == row.sectionId
        val before = joins(rows.getOrNull(index - 1))
        val after = joins(rows.getOrNull(index + 1))
        when {
            before && after -> Shape.MIDDLE
            before -> Shape.LAST
            after -> Shape.FIRST
            else -> Shape.SINGLE
        }
    }
}
