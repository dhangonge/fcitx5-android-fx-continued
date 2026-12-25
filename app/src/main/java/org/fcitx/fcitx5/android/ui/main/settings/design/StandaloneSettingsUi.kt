/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.R

/** Insets belong to the toolbar and scrolling content, never to the whole window. */
fun AppCompatActivity.bindSettingsToolbar(toolbar: MaterialToolbar, content: View) {
    setSupportActionBar(toolbar)
    supportActionBar?.setDisplayHomeAsUpEnabled(true)
    toolbar.setBackgroundColor(MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorSurface))
    toolbar.navigationIcon?.setTint(MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface))
    toolbar.setTitleTextColor(MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface))
    toolbar.elevation = 0f
    val toolbarHeight = resources.getDimensionPixelSize(R.dimen.settings_toolbar_height)
    val top = toolbar.paddingTop
    ViewCompat.setOnApplyWindowInsetsListener(toolbar) { view, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        view.updatePadding(left = bars.left, top = top + bars.top, right = bars.right)
        view.updateLayoutParams<ViewGroup.LayoutParams> { height = toolbarHeight + bars.top }
        insets
    }
    val left = content.paddingLeft
    val right = content.paddingRight
    val bottom = content.paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        view.updatePadding(left = left + bars.left, right = right + bars.right, bottom = bottom + maxOf(bars.bottom, ime.bottom))
        insets
    }
    ViewCompat.requestApplyInsets(toolbar)
    ViewCompat.requestApplyInsets(content)
}

/** Floating dialogs already consume IME insets; resize instead of adding keyboard padding twice. */
fun AlertDialog.bindSettingsDialogIme() {
    window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
}
