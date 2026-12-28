/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PunctuationPosition

enum class SwipeSymbolDirection(override val stringRes: Int) : ManagedPreferenceEnum {
    Up(R.string.swipe_up),
    Down(R.string.swipe_down),
    Disabled(R.string.disabled);

    fun checkY(totalY: Int): Boolean =
        (this != Disabled) && (totalY != 0) && ((totalY > 0) == (this == Down))
}

internal fun PunctuationPosition.fitToKey(
    contentHeight: Int,
    mainHeight: Float,
    symbolHeight: Float,
    gap: Int
): PunctuationPosition = when {
    this == PunctuationPosition.None -> this
    this != PunctuationPosition.TopRight && contentHeight >= mainHeight + symbolHeight + gap -> this
    contentHeight >= maxOf(mainHeight, symbolHeight + gap) -> PunctuationPosition.TopRight
    else -> PunctuationPosition.None
}

// Match the label actually rendered, which can move or disappear on short keys.
internal fun PunctuationPosition.acceptsSwipe(totalY: Int, hidden: SwipeSymbolDirection) = when (this) {
    PunctuationPosition.TopRight, PunctuationPosition.TopCenter -> totalY < 0
    PunctuationPosition.Bottom -> totalY > 0
    PunctuationPosition.None -> hidden.checkY(totalY)
}
