/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.prefs

import android.content.Context
import android.content.res.Configuration
import org.fcitx.fcitx5.android.input.keyboard.KeyboardGeometry

internal data class SplitCalibration(val thresholdDp: Int, val gapPercent: Int)

/** Use the window's density and keep uncommitted slider changes local to its preview. */
internal class SplitKeyboardStateManager(private val context: Context) {
    private val prefs = AppPrefs.getInstance().keyboard
    private val metrics get() = context.resources.displayMetrics

    var preview: SplitCalibration? = null
    val thresholdDp get() = preview?.thresholdDp ?: prefs.splitKeyboardThreshold.getValue()
    val gapPercent get() = (preview?.gapPercent ?: prefs.splitKeyboardGapPercent.getValue()).coerceIn(5, 60)

    fun keyboardWidthDp(measuredWidthPx: Int): Int {
        if (measuredWidthPx > 0) return KeyboardGeometry.widthDp(measuredWidthPx, metrics.density)
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return KeyboardGeometry.widthDp(metrics.widthPixels, metrics.density, sidePaddingDp(metrics.widthPixels, landscape))
    }

    fun shouldUseSplitKeyboard(measuredWidthPx: Int) =
        prefs.splitKeyboardEnabled.getValue() && keyboardWidthDp(measuredWidthPx) >= thresholdDp

    fun sidePaddingDp(widthPx: Int, landscape: Boolean): Int {
        val padding = if (landscape) prefs.keyboardSidePaddingLandscape else prefs.keyboardSidePadding
        return padding.getValue().coerceIn(0, KeyboardGeometry.maxSidePaddingDp(widthPx, metrics.density))
    }

    fun useLandscapeLayout(containerWidthPx: Int, floating: Boolean = false, oneHand: Boolean = false): Boolean {
        if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) return true
        if (!prefs.splitKeyboardUseLandscapeLayout.getValue() || !prefs.splitKeyboardEnabled.getValue()) return false
        val width = containerWidthPx.takeIf { it > 0 } ?: metrics.widthPixels
        // One-handed mode already reserves the entire unused edge outside the keyboard.
        val padding = if (oneHand) 0 else maxOf(sidePaddingDp(width, false), sidePaddingDp(width, true))
        return KeyboardGeometry.fitsSplit(width, metrics.density, padding, floating, thresholdDp)
    }
}
