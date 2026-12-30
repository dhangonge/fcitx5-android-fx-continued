/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.preview

import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsDialogIme
import org.fcitx.fcitx5.android.ui.main.settings.design.settingsDialogBuilder
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.setPaddingDp

/** The field belongs to an ordinary editor connection, separate from the unsaved preview. */
internal fun ComponentActivity.showSavedKeyboardTrial(): AlertDialog {
    val field = EditText(this).apply {
        setHint(R.string.layout_try_here)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        minLines = 2
        maxLines = 5
        isSaveEnabled = false
        isSaveFromParentEnabled = false
        if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        if (Build.VERSION.SDK_INT >= 29) importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO
    }
    val dialog = settingsDialogBuilder()
        .setTitle(R.string.layout_try_saved)
        .setMessage(R.string.layout_try_saved_detail)
        .setView(verticalLayout {
            setPaddingDp(24, 8, 24, 4)
            add(field, lParams(matchParent, wrapContent))
        })
        .setPositiveButton(android.R.string.ok, null)
        .setNeutralButton(R.string.clear, null)
        .create()
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.bindSettingsDialogIme()
    val inputMethodChange = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = dialog.dismiss()
    }
    val observer = object : DefaultLifecycleObserver {
        override fun onPause(owner: LifecycleOwner) {
            dialog.dismiss()
        }
    }
    dialog.setOnDismissListener {
        field.clearFocus()
        field.text.clear()
        lifecycle.removeObserver(observer)
        contentResolver.unregisterContentObserver(inputMethodChange)
    }
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { field.text.clear() }
    lifecycle.addObserver(observer)
    contentResolver.registerContentObserver(
        Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, inputMethodChange
    )
    field.requestFocus()
    field.post {
        if (dialog.isShowing) dialog.window?.let { window ->
            WindowInsetsControllerCompat(window, field).show(WindowInsetsCompat.Type.ime())
        }
    }
    return dialog
}
