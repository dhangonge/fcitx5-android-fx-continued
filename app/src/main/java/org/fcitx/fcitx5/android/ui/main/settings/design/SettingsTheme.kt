/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

import android.app.Activity
import com.google.android.material.color.DynamicColors
import org.fcitx.fcitx5.android.R

object SettingsTheme {
    fun applyDynamicColors(activity: Activity) = applyToActivity(activity)

    fun applyToActivity(activity: Activity) {
        DynamicColors.applyToActivityIfAvailable(activity)
        // Shared settings views still read framework colors instead of Material roles.
        activity.theme.applyStyle(R.style.ThemeOverlay_FcitxSettings_LegacyColors, true)
    }
}
