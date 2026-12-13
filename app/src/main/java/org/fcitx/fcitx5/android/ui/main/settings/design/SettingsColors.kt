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
fun Context.settingsColor(@AttrRes attr: Int): Int =
    MaterialColors.getColor(this, attr, "Fcitx settings")

@ColorInt
fun View.settingsColor(@AttrRes attr: Int): Int = context.settingsColor(attr)
