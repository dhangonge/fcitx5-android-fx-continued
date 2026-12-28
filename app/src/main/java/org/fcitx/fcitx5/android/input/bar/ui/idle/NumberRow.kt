/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui.idle

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.keyboard.BaseKeyboard
import org.fcitx.fcitx5.android.input.keyboard.NumberRowKeys
import splitties.dimensions.dp

@SuppressLint("ViewConstructor")
class NumberRow(ctx: Context, theme: Theme) : BaseKeyboard(ctx, theme, ::Layout) {

    override fun currentLayoutSignature(): String = "NumberRow"

    private var startX = 0f
    private var startY = 0f
    private var tracking = false
    private var collapsing = false

    var onCollapseListener: (() -> Unit)? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                tracking = true
                collapsing = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> tracking = false
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (tracking && NumberRowKeys.shouldCollapse(
                        event.x - startX, event.y - startY,
                        layoutDirection == LAYOUT_DIRECTION_RTL, dp(KawaiiBarComponent.HEIGHT).toFloat()
                    )
                ) {
                    tracking = false
                    collapsing = true
                    // Cancel both normal child dispatch and BaseKeyboard's custom touch targets.
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                }
            }
        }
        if (!collapsing) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                collapsing = false
                onCollapseListener?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> collapsing = false
        }
        return true
    }

    companion object {
        val Layout = listOf(NumberRowKeys.toolbar)
    }
}
