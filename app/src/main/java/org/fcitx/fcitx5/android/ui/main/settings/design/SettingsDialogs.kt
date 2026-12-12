/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

import android.content.Context
import android.content.ContextWrapper
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ContextThemeWrapper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.MainActivity

/** Keep shared helpers from changing dialogs hosted by the IME or standalone editors. */
fun Context.isMainSettingsHost(): Boolean {
    var current = this
    while (current is ContextWrapper) {
        if (current is MainActivity) return true
        val base = current.baseContext
        if (base === current) break
        current = base
    }
    return current is MainActivity
}

fun Context.hasMaterial3Theme(): Boolean = obtainStyledAttributes(
    intArrayOf(com.google.android.material.R.attr.isMaterial3Theme)
).let { attributes ->
    try {
        attributes.getBoolean(0, false)
    } finally {
        attributes.recycle()
    }
}

/** Public preference controls can also be opened in older, non-Material activity themes. */
fun Context.materialPreferenceContext(): Context =
    if (hasMaterial3Theme()) this else ContextThemeWrapper(this, R.style.Theme_FcitxSettings)

fun Context.settingsDialogBuilder(): AlertDialog.Builder =
    if (isMainSettingsHost()) MaterialAlertDialogBuilder(this) else AlertDialog.Builder(this)
