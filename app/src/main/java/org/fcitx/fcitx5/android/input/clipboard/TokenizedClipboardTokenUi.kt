/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.core.textView
import splitties.views.gravityCenter
import splitties.views.setPaddingDp

class TokenizedClipboardTokenUi(
    override val ctx: Context,
    private val theme: Theme
) : Ui {
    private val tokenBackground = clipboardSurface(theme.keyBackgroundColor, ctx.clipboardRadius())

    val textView = textView {
        gravity = gravityCenter
        minLines = 1
        maxLines = 1
        textSize = 15f
        setPaddingDp(12, 8, 12, 8)
    }

    override val root = CustomGestureView(ctx).apply {
        isClickable = true
        minimumHeight = ctx.dp(38)
        background = tokenBackground
        foreground = clipboardPressEffect(theme, ctx.clipboardRadius())
        add(textView, lParams(wrapContent, wrapContent, gravityCenter))
    }

    fun setText(text: String) {
        textView.text = text
    }

    fun setSelected(selected: Boolean) {
        root.isSelected = selected
        textView.setTextColor(if (selected) theme.accentKeyTextColor else theme.keyTextColor)
        tokenBackground.setColor(if (selected) theme.accentKeyBackgroundColor else theme.keyBackgroundColor)
    }
}
