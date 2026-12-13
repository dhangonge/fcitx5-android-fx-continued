/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

import android.content.Context
import android.view.View
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import com.google.android.material.color.MaterialColors

/** Resolve Material roles without treating a ColorStateList resource as a literal color. */
@ColorInt
fun Context.settingsColor(@AttrRes attr: Int): Int {
    // Older editor shells use framework roles; keep their surface/content pairing explicit.
    val materialAttr = when (attr) {
        android.R.attr.colorPrimary, android.R.attr.colorBackground -> com.google.android.material.R.attr.colorSurface
        android.R.attr.colorButtonNormal -> com.google.android.material.R.attr.colorSurfaceContainerHigh
        android.R.attr.textColorPrimary -> com.google.android.material.R.attr.colorOnSurface
        android.R.attr.textColorSecondary, android.R.attr.colorControlNormal -> com.google.android.material.R.attr.colorOnSurfaceVariant
        android.R.attr.colorAccent -> androidx.appcompat.R.attr.colorPrimary
        android.R.attr.colorControlHighlight -> com.google.android.material.R.attr.colorSecondaryContainer
        android.R.attr.textColorPrimaryInverse -> com.google.android.material.R.attr.colorOnPrimary
        else -> attr
    }
    return MaterialColors.getColor(this, materialAttr, "Fcitx settings")
}

@ColorInt
fun View.settingsColor(@AttrRes attr: Int): Int = context.settingsColor(attr)
