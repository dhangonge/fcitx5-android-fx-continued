/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.utils.clipboardManager
import splitties.views.dsl.core.matchParent

/** The normal toolbar, macros and autofill all target the host editor. */
internal class ClipboardSearchBar(
    context: Context,
    theme: Theme,
    onAction: (KeyAction) -> Unit,
    onClose: () -> Unit
) : LinearLayout(context) {
    init {
        fun button(@DrawableRes icon: Int, @StringRes title: Int, action: () -> Unit) {
            val button = ToolButton(context, icon, theme).apply {
                contentDescription = context.getString(title)
                setOnClickListener { action() }
            }
            addView(button, LayoutParams(0, matchParent, 1f))
        }

        button(R.drawable.ic_baseline_keyboard_arrow_left_24, R.string.move_cursor_left) {
            onAction(KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_Left)))
        }
        button(R.drawable.ic_baseline_content_paste_24, android.R.string.paste) {
            val clip = context.clipboardManager.primaryClip ?: return@button
            if (clip.itemCount == 0) return@button
            val text = clip.getItemAt(0).text
            if (!text.isNullOrEmpty()) onAction(KeyAction.CommitAction(text.toString()))
        }
        button(R.drawable.ic_baseline_keyboard_arrow_right_24, R.string.move_cursor_right) {
            onAction(KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_Right)))
        }
        button(R.drawable.ic_baseline_keyboard_24, R.string.back_to_keyboard, onClose)
    }
}
