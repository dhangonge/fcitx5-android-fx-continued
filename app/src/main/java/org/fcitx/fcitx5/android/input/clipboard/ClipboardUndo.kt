/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.R as MaterialR
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.clipboardsync.MainService
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.dimensions.dp
import splitties.views.dsl.core.withTheme
import timber.log.Timber

/** A dismissal from a replaced snackbar must never commit another snackbar's deletions. */
internal class ClipboardUndo(
    private val root: View,
    private val theme: Theme,
    private val scope: CoroutineScope,
    private val onRestored: () -> Unit = {}
) {
    private val context = root.context.withTheme(R.style.InputViewSnackbarTheme)
    private val pending = ClipboardPendingDeletion<Snackbar>()

    fun close() {
        val bar = pending.owner
        commitDetached(pending.take())
        bar?.dismiss()
    }

    fun commitDetached(ids: List<Int>) {
        if (ids.isEmpty()) return
        scope.launch {
            val suppressed = ClipboardManager.finishDelete(ids)
            if (suppressed.isNotEmpty()) {
                try {
                    MainService.suppressRemoteClipboardContents(context, suppressed)
                } catch (e: RuntimeException) {
                    Timber.w("Clipboard sync unavailable after deletion: %s", e.javaClass.simpleName)
                }
            }
        }
    }

    fun show(ids: Collection<Int>) {
        if (ids.isEmpty()) return
        val count = pending.append(ids)
        if (!root.isAttachedToWindow || !root.isShown) {
            close()
            return
        }
        val message = context.getString(R.string.num_items_deleted, count)
        val bar = Snackbar.make(context, root, message, Snackbar.LENGTH_LONG)
            .setBackgroundTint(theme.popupBackgroundColor)
            .setTextColor(theme.popupTextColor)
            .setActionTextColor(theme.genericActiveBackgroundColor)
        pending.attach(bar)
        bar.setAction(R.string.undo) { view ->
            val restore = pending.take(bar)
            if (restore.isEmpty()) return@setAction
            InputFeedbacks.hapticFeedback(view)
            InputFeedbacks.soundEffect(InputFeedbacks.SoundEffect.Standard)
            scope.launch {
                ClipboardManager.undoDelete(restore)
                if (root.isShown) onRestored()
            }
        }
        bar.addCallback(object : Snackbar.Callback() {
            override fun onDismissed(transientBottomBar: Snackbar, event: Int) {
                commitDetached(pending.take(transientBottomBar))
            }
        })
        bar.view.elevation = context.dp(12f)
        (bar.view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
            params.leftMargin = context.dp(16)
            params.rightMargin = context.dp(16)
            params.bottomMargin = context.dp(8)
            bar.view.layoutParams = params
        }
        bar.view.findViewById<TextView>(MaterialR.id.snackbar_text)?.letterSpacing = 0f
        bar.view.findViewById<TextView>(MaterialR.id.snackbar_action)?.apply {
            letterSpacing = 0f
            isSoundEffectsEnabled = false
        }
        bar.show()
    }
}
