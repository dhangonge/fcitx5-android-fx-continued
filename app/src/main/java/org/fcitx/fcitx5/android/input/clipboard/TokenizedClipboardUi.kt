/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.isVisible
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.gravityCenter
import splitties.views.setPaddingDp

class TokenizedClipboardUi(
    override val ctx: Context,
    private val theme: Theme
) : Ui {

    private val keyBorder by ThemeManager.prefs.keyBorder

    val backButton = ToolButton(ctx, R.drawable.ic_baseline_arrow_back_24, theme).apply {
        contentDescription = ctx.getString(R.string.clipboard)
    }

    internal val copyButton = ClipboardButton(ctx, theme, R.string.copy)
    internal val selectAllButton = ClipboardButton(ctx, theme, R.string.tokenized_clipboard_select_all)
    internal val invertSelectionButton = ClipboardButton(ctx, theme, R.string.tokenized_clipboard_invert_selection)
    internal val clearSelectionButton = ClipboardButton(ctx, theme, R.string.tokenized_clipboard_clear_selection)
    internal val sendButton = ClipboardButton(ctx, theme, R.string.tokenized_clipboard_send)

    val recyclerView = recyclerView {
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        setPaddingDp(4, 0, 4, 4)
    }

    val emptyView = textView {
        gravity = gravityCenter
        textSize = 15f
        setTextColor(theme.altKeyTextColor)
        isVisible = false
    }

    private val actionBar = clipboardButtonRow(
        ctx, listOf(copyButton, selectAllButton, invertSelectionButton, clearSelectionButton, sendButton)
    )

    private val topBar = horizontalLayout {
        gravity = gravityCenter
        add(backButton, lParams(dp(40), dp(40)))
        add(actionBar, lParams(0, wrapContent) { weight = 1f })
    }

    override val root = verticalLayout {
        if (!keyBorder) {
            backgroundColor = theme.barColor
        }
        add(topBar, lParams(matchParent, wrapContent))
        add(frameLayout {
            add(recyclerView, FrameLayout.LayoutParams(matchParent, matchParent))
            add(emptyView, FrameLayout.LayoutParams(matchParent, matchParent))
        }, lParams(matchParent, 0) {
            weight = 1f
        })
    }

    fun updateSelectionState(selectedCount: Int, totalCount: Int) {
        val hasSelection = selectedCount > 0
        copyButton.isEnabled = hasSelection
        sendButton.isEnabled = hasSelection
        clearSelectionButton.isEnabled = hasSelection
        copyButton.alpha = if (hasSelection) 1f else 0.5f
        sendButton.alpha = if (hasSelection) 1f else 0.5f
        clearSelectionButton.alpha = if (hasSelection) 1f else 0.5f
        selectAllButton.isEnabled = totalCount > 0
        invertSelectionButton.isEnabled = totalCount > 0
        selectAllButton.alpha = if (totalCount > 0) 1f else 0.5f
        invertSelectionButton.alpha = if (totalCount > 0) 1f else 0.5f
        selectAllButton.setTitle(
            if (totalCount > 0 && selectedCount == totalCount) {
                R.string.tokenized_clipboard_unselect_all
            } else {
                R.string.tokenized_clipboard_select_all
            }
        )
    }

    fun setEmptyState(show: Boolean, isLoading: Boolean = false) {
        if (show) {
            emptyView.text = if (isLoading) {
                ctx.getString(R.string.tokenized_clipboard_loading)
            } else {
                ctx.getString(R.string.tokenized_clipboard_empty_state)
            }
        }
        emptyView.isVisible = show
        recyclerView.isVisible = !show
    }
}
