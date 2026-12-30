/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.clipboard.ClipboardTabs
import org.fcitx.fcitx5.android.ui.main.ClipboardCategoryActivity
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.setPaddingDp

internal fun Context.clipboardRadius() =
    dp(ThemeManager.prefs.clipboardEntryRadius.getValue().toFloat())

internal fun clipboardSurface(color: Int, radius: Float) = GradientDrawable().apply {
    cornerRadius = radius
    setColor(color)
}

internal fun clipboardPressEffect(theme: Theme, radius: Float): Drawable {
    val highlight = theme.keyPressHighlightColor
    return if (ThemeManager.prefs.keyRippleEffect.getValue() &&
        !AppPrefs.getInstance().advanced.disableAnimation.getValue()
    ) {
        rippleDrawable(highlight, clipboardSurface(Color.WHITE, radius))
    } else {
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), clipboardSurface(highlight, radius))
        }
    }
}

internal class ClipboardButton(
    ctx: Context,
    private val theme: Theme,
    @StringRes title: Int
) : CustomGestureView(ctx) {
    private val label = textView {
        gravity = Gravity.CENTER
        textSize = 13f
        isSingleLine = true
        setPaddingDp(8, 4, 8, 4)
    }

    private val surface = clipboardSurface(theme.keyBackgroundColor, ctx.clipboardRadius())

    init {
        minimumWidth = dp(44)
        minimumHeight = dp(36)
        background = surface
        foreground = clipboardPressEffect(theme, ctx.clipboardRadius())
        setTitle(title)
        setActive(false)
        add(label, lParams(wrapContent, wrapContent, Gravity.CENTER))
    }

    fun setTitle(@StringRes title: Int) {
        label.setText(title)
        contentDescription = label.text
    }

    fun setTitle(title: String) {
        label.text = title
        contentDescription = title
    }

    fun setActive(active: Boolean) {
        isSelected = active
        surface.setColor(if (active) theme.accentKeyBackgroundColor else theme.keyBackgroundColor)
        label.setTextColor(if (active) theme.accentKeyTextColor else theme.keyTextColor)
    }
}

/** Distribute spare space without squeezing long translations into fixed-width buttons. */
internal fun clipboardButtonRow(ctx: Context, buttons: Collection<ClipboardButton>) =
    HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        if (AppPrefs.getInstance().advanced.disableAnimation.getValue()) {
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
        }
        isFillViewport = true
        val row = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingDp(8, 4, 8, 4)
            buttons.forEachIndexed { index, button ->
                addView(button, LinearLayout.LayoutParams(wrapContent, wrapContent, 1f).apply {
                    if (index > 0) marginStart = ctx.dp(8)
                })
            }
        }
        addView(row, wrapContent, wrapContent)
    }

internal class ClipboardCategoryBar(private val ctx: Context, private val theme: Theme) {
    private val buttons = linkedMapOf<ClipboardCategory, ClipboardButton>()
    val root = FrameLayout(ctx)
    var onSelected: ((ClipboardCategory) -> Unit)? = null
    private lateinit var scroll: HorizontalScrollView

    init {
        bind(ClipboardTabs())
    }

    fun bind(tabs: ClipboardTabs) {
        buttons.clear()
        val names = tabs.groups.associate { it.id to it.name }
        tabs.visible.forEach { category ->
            buttons[category] = ClipboardButton(ctx, theme, category.titleRes).apply {
                if (category is ClipboardCategory.Custom) setTitle(names.getValue(category.id))
                setOnClickListener { onSelected?.invoke(category) }
                setOnLongClickListener {
                    ClipboardCategoryActivity.open(ctx)
                    true
                }
            }
        }
        val manage = ClipboardButton(ctx, theme, R.string.clipboard_manage_groups).apply {
            setOnClickListener { ClipboardCategoryActivity.open(ctx) }
        }
        scroll = clipboardButtonRow(ctx, buttons.values + manage)
        root.removeAllViews()
        root.addView(scroll, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
    }

    fun select(category: ClipboardCategory) {
        buttons.forEach { (item, button) -> button.setActive(item == category) }
        val active = buttons[category] ?: return
        val row = scroll
        row.post {
            if (active.isSelected && row === scroll && row.width > 0) {
                val inset = ctx.dp(8)
                val start = active.left - inset
                val end = active.right + inset - row.width
                if (start < row.scrollX) row.scrollTo(start, 0)
                else if (end > row.scrollX) row.scrollTo(end, 0)
            }
        }
    }
}
