/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

import android.view.View
import android.view.ViewTreeObserver
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.ui.main.settings.search.SettingsFocusRequest

class SettingsPreferenceHighlighter(
    private val list: RecyclerView,
    private val decoration: SettingsPreferenceDecoration
) : AutoCloseable {
    private var request: SettingsFocusRequest? = null
    private var scrolled = false
    private var lastRequestId: String? = null
    private val unavailable = Runnable { request = null }
    private val clear = Runnable { decoration.highlight(null) }
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val pending = request
        val adapter = list.adapter as? PreferenceGroupAdapter
        if (pending != null && adapter != null && !list.isComputingLayout) {
            val position = adapter.getPreferenceAdapterPosition(pending.key)
            if (position != RecyclerView.NO_POSITION) {
                if (!scrolled) {
                    list.scrollToPosition(position)
                    scrolled = true
                }
                if (list.findViewHolderForAdapterPosition(position)?.itemView?.visibility == View.VISIBLE) {
                    decoration.highlight(pending.key)
                    list.removeCallbacks(clear)
                    list.postDelayed(clear, 1200)
                    list.removeCallbacks(unavailable)
                    request = null
                }
            }
        }
        true
    }

    init { list.viewTreeObserver.addOnPreDrawListener(preDraw) }

    fun focus(request: SettingsFocusRequest) {
        if (request.requestId == lastRequestId) return
        lastRequestId = request.requestId
        this.request = request
        scrolled = false
        list.removeCallbacks(unavailable)
        // Dynamic configuration may legitimately omit a requested row.
        list.postDelayed(unavailable, 5000)
        list.invalidate()
    }

    override fun close() {
        request = null
        list.removeCallbacks(clear)
        list.removeCallbacks(unavailable)
        if (list.viewTreeObserver.isAlive) list.viewTreeObserver.removeOnPreDrawListener(preDraw)
        decoration.highlight(null)
    }
}
