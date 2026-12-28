/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.bar.ui.idle

/** Share left-over pixels among the first slots. Narrow strips scroll by whole button widths. */
internal fun toolbarButtonWidth(width: Int, count: Int, minimum: Int, position: Int): Int {
    if (count <= 0 || width < minimum) return minimum
    val slots = minOf(count, width / minimum)
    return width / slots + if (position % slots in 0 until width % slots) 1 else 0
}
