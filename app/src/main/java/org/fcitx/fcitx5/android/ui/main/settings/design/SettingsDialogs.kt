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
import org.fcitx.fcitx5.android.ui.main.settings.behavior.TextKeyboardLayoutEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.KeyEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.MacroEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.PopupEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.ButtonsCustomizerActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.SplitKeyboardCalibrationActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.FontsetEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.LayoutFileProfileInputActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.LayoutNameInputActivity
import org.fcitx.fcitx5.android.ui.main.settings.icon.IconThemeEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.theme.CustomThemeActivity
import org.fcitx.fcitx5.android.ui.main.settings.theme.MonetThemeEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeColorEditorActivity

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

/** Opt in migrated editors without changing dialogs in the IME or older editor hosts. */
private fun Context.isMaterialSettingsEditorHost(): Boolean {
    var current = this
    while (current is ContextWrapper) {
        if (current is CustomThemeActivity || current is ThemeColorEditorActivity ||
            current is MonetThemeEditorActivity || current is IconThemeEditorActivity ||
            current is FontsetEditorActivity || current is LayoutFileProfileInputActivity ||
            current is LayoutNameInputActivity || current is PopupEditorActivity ||
            current is ButtonsCustomizerActivity || current is SplitKeyboardCalibrationActivity ||
            current is TextKeyboardLayoutEditorActivity || current is KeyEditorActivity ||
            current is MacroEditorActivity
        ) return true
        val base = current.baseContext
        if (base === current) break
        current = base
    }
    return false
}

private class SettingsMaterialDialogBuilder(context: Context) : MaterialAlertDialogBuilder(context) {
    override fun create(): AlertDialog = super.create().apply { bindSettingsDialogIme() }
}

fun Context.settingsDialogBuilder(): AlertDialog.Builder = when {
    isMainSettingsHost() -> MaterialAlertDialogBuilder(this)
    isMaterialSettingsEditorHost() -> SettingsMaterialDialogBuilder(this)
    else -> AlertDialog.Builder(this)
}
