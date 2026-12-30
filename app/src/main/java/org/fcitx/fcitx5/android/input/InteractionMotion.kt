/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.provider.Settings
import org.fcitx.fcitx5.android.data.prefs.AppPrefs

internal fun Context.inputMotionEnabled(): Boolean {
    if (AppPrefs.getInstance().advanced.disableAnimation.getValue()) return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}
