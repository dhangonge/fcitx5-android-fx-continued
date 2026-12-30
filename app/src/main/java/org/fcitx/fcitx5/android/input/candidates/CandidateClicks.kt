/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.input.BaseInputView
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView

/** Shared by docked, expanded and floating cells. Keep the down target through rebinds. */
internal class CandidateClicks(private val holder: RecyclerView.ViewHolder) {
    private val press = CandidatePress()
    private val view get() = holder.itemView as CustomGestureView
    private var bound: CandidateTarget? = null
    private var host: BaseInputView? = null
    private var enabled: () -> Boolean = { true }
    private var beforeMenu: () -> Unit = {}

    private fun target(): CandidateTarget? {
        val current = bound ?: return null
        if (holder.bindingAdapterPosition == RecyclerView.NO_POSITION || !enabled()) return null
        val service = host?.service ?: return null
        if (!service.isCurrentComposition(current.session)) return null
        return if (current.session == service.interactionSession) current
        else current.copy(session = service.interactionSession)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bind(
        owner: BaseInputView, index: Int, word: CandidateWord,
        enabled: () -> Boolean = { true }, beforeMenu: () -> Unit = {}
    ) {
        val next = CandidateTarget(owner.service.interactionSession, index, word)
        if (next != bound) press.invalidate()
        bound = next
        this.enabled = enabled
        this.beforeMenu = beforeMenu
        if (host === owner) return
        host = owner
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> press.begin(target())
                MotionEvent.ACTION_POINTER_DOWN -> press.invalidate()
                MotionEvent.ACTION_CANCEL -> press.finish()
            }
            false
        }
        view.onTouchFinished = press::finish
        view.setOnClickListener {
            val tap = press.take(target()) ?: return@setOnClickListener
            owner.service.postFcitxJob {
                selectVisible(tap.index, tap.word.token, tap.session) {
                    owner.service.interactionSession == tap.session
                }
            }
        }
        view.setOnLongClickListener { anchor ->
            press.take(target())?.let { tap ->
                this.beforeMenu()
                owner.showCandidateActionMenu(tap, anchor)
            }
            true
        }
    }

    fun clear() {
        press.finish()
        bound = null
        host = null
        view.cancelGestures()
        view.onTouchFinished = null
        view.setOnTouchListener(null)
        view.setOnClickListener(null)
        view.setOnLongClickListener(null)
        enabled = { true }
        beforeMenu = {}
    }
}
