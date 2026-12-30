/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.ViewAnimator
import androidx.transition.Fade
import androidx.transition.TransitionManager
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.coordinatorlayout.coordinatorLayout
import splitties.views.dsl.coordinatorlayout.defaultLParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.setPaddingDp
import timber.log.Timber

class ClipboardUi(override val ctx: Context, private val theme: Theme) : Ui {

    val recyclerView = recyclerView {
        addItemDecoration(SpacesItemDecoration(dp(4)))
        setPaddingDp(4, 0, 4, 4)
        clipToPadding = false
    }

    val enableUi = ClipboardInstructionUi.Enable(ctx, theme)

    val emptyUi = ClipboardInstructionUi.Empty(ctx, theme)

    val viewAnimator = view(::ViewAnimator) {
        add(recyclerView, lParams(matchParent, matchParent))
        add(emptyUi.root, lParams(matchParent, matchParent))
        add(enableUi.root, lParams(matchParent, matchParent))
    }

    internal val categories = ClipboardCategoryBar(ctx, theme)

    private val keyBorder by ThemeManager.prefs.keyBorder
    private val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation

    override val root = coordinatorLayout {
        if (!keyBorder) {
            backgroundColor = theme.barColor
        }
        add(verticalLayout {
            add(categories.root, lParams(matchParent, wrapContent))
            add(
                viewAnimator,
                LinearLayout.LayoutParams(matchParent, 0).apply { weight = 1f }
            )
        }, defaultLParams(matchParent, matchParent))
    }

    val deleteAllButton = ToolButton(ctx, R.drawable.ic_baseline_delete_sweep_24, theme).apply {
        contentDescription = ctx.getString(R.string.delete_all)
    }

    val searchButton = ToolButton(ctx, R.drawable.ic_baseline_search_24, theme).apply {
        contentDescription = ctx.getString(R.string.clipboard_search_title)
    }

    val settingsButton = ToolButton(ctx, R.drawable.ic_baseline_settings_24, theme).apply {
        contentDescription = ctx.getString(R.string.clipboard_settings)
    }

    val extension = horizontalLayout {
        add(searchButton, lParams(dp(40), dp(40)))
        add(settingsButton, lParams(dp(40), dp(40)))
        add(deleteAllButton, lParams(dp(40), dp(40)))
    }

    fun setOnCategorySelectedListener(listener: (ClipboardCategory) -> Unit) {
        categories.onSelected = listener
    }

    private var custom = false

    fun setSelectedCategory(category: ClipboardCategory) {
        categories.select(category)
        custom = category is ClipboardCategory.Custom
        deleteAllButton.visibility = if (custom || viewAnimator.displayedChild != 0) View.INVISIBLE else View.VISIBLE
    }

    fun switchUiByState(state: ClipboardStateMachine.State) {
        Timber.d("Switch clipboard to $state")
        if (!disableAnimation)
            TransitionManager.beginDelayedTransition(root, Fade().apply { duration = 100L })
        val listening = state != ClipboardStateMachine.State.EnableListening
        categories.root.visibility = if (listening) View.VISIBLE else View.GONE
        searchButton.visibility = if (listening) View.VISIBLE else View.INVISIBLE
        deleteAllButton.visibility = if (!custom && state == ClipboardStateMachine.State.Normal) {
            View.VISIBLE
        } else View.INVISIBLE
        viewAnimator.displayedChild = when (state) {
            ClipboardStateMachine.State.Normal -> 0
            ClipboardStateMachine.State.AddMore -> 1
            ClipboardStateMachine.State.EnableListening -> 2
        }
    }
}
