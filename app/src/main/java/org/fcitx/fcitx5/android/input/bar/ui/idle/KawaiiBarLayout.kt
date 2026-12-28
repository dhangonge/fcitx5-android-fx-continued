/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui.idle

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import splitties.dimensions.dp

/** Use the measured strip width, even on the first layout after docking or resizing. */
private class KawaiiBarLayout(context: Context) :
    LinearLayoutManager(context, RecyclerView.HORIZONTAL, false) {

    private val minButtonWidth = context.dp(38)

    override fun measureChildWithMargins(child: View, widthUsed: Int, heightUsed: Int) {
        val available = width - paddingLeft - paddingRight
        child.layoutParams.width = toolbarButtonWidth(
            available, itemCount, minButtonWidth, getPosition(child)
        )
        super.measureChildWithMargins(child, widthUsed, heightUsed)
    }
}

class KawaiiBarRecyclerView(context: Context) : RecyclerView(context) {
    init {
        layoutManager = KawaiiBarLayout(context)
        isNestedScrollingEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isHorizontalScrollBarEnabled = true
        itemAnimator = null
    }
}
