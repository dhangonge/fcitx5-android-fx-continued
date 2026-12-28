/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.recyclerview.widget.RecyclerView
import splitties.dimensions.dp
import kotlin.math.abs

internal class CandidateSwipeListener(
    private val enabled: () -> Boolean,
    private val onSwipe: (forward: Boolean) -> Unit
) : RecyclerView.SimpleOnItemTouchListener() {
    private var tracking = false
    private var startX = 0f
    private var startY = 0f

    fun cancel() {
        tracking = false
    }

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = enabled()
                startX = e.x
                startY = e.y
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                val slop = ViewConfiguration.get(rv.context).scaledTouchSlop
                val dx = e.x - startX
                val dy = e.y - startY
                if (CandidatePaging.horizontal(dx, dy, slop)) return true
                if (abs(dy) >= slop) cancel()
            }
            else -> cancel()
        }
        return false
    }

    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
        if (!tracking) return
        when (e.actionMasked) {
            MotionEvent.ACTION_UP -> {
                cancel()
                val dx = e.x - startX
                if (CandidatePaging.horizontal(dx, e.y - startY, rv.context.dp(32))) {
                    onSwipe(dx < 0)
                }
            }
            MotionEvent.ACTION_MOVE -> Unit
            else -> cancel()
        }
    }
}
