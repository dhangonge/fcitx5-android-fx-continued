/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.phrases

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.phrases.SavedPhrase
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.clipboard.clipboardPressEffect
import org.fcitx.fcitx5.android.input.clipboard.clipboardRadius
import org.fcitx.fcitx5.android.input.clipboard.clipboardSurface
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.setPaddingDp

internal class PhraseAdapter(
    private val theme: Theme,
    private val paste: (SavedPhrase) -> Unit,
    private val menu: ((View, SavedPhrase) -> Unit)? = null,
    private val reorder: ((List<String>) -> Unit)? = null
) : RecyclerView.Adapter<PhraseAdapter.Holder>() {
    private val items = mutableListOf<SavedPhrase>()
    private var moved = false
    private val drag = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
    ) {
        override fun isLongPressDragEnabled() = false
        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun onMove(
            recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder
        ): Boolean {
            val from = viewHolder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (!move(from, to)) return false
            moved = true
            return true
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            if (moved) {
                moved = false
                reorder?.invoke(items.map { it.id })
            }
        }
    })

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        if (reorder != null) drag.attachToRecyclerView(recyclerView)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        moved = false
        drag.attachToRecyclerView(null)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(next: List<SavedPhrase>) {
        if (items == next) return
        moved = false
        items.clear()
        items.addAll(next)
        notifyDataSetChanged()
    }

    private fun move(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices || items[from].pinned != items[to].pinned) return false
        items.add(to, items.removeAt(from))
        notifyItemMoved(from, to)
        return true
    }

    fun nudge(item: SavedPhrase, delta: Int) {
        val index = items.indexOf(item)
        if (move(index, index + delta)) reorder?.invoke(items.map { it.id })
    }

    override fun getItemCount() = items.size

    inner class Holder(val card: CustomGestureView) : RecyclerView.ViewHolder(card) {
        val label = card.context.textView {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.altKeyTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val body = card.context.textView {
            setTextColor(theme.keyTextColor)
            textSize = 16f
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }

        @SuppressLint("ClickableViewAccessibility")
        fun build() = with(card) {
            layoutParams = RecyclerView.LayoutParams(matchParent, wrapContent).apply {
                setMargins(dp(8), dp(3), dp(8), dp(3))
            }
            val radius = context.clipboardRadius()
            background = clipboardSurface(theme.keyBackgroundColor, radius)
            foreground = clipboardPressEffect(theme, radius)
            add(horizontalLayout {
                gravity = Gravity.CENTER_VERTICAL
                add(verticalLayout {
                    setPaddingDp(14, 10, 10, 10)
                    minimumHeight = dp(48)
                    gravity = Gravity.CENTER_VERTICAL
                    add(label, lParams(matchParent, wrapContent))
                    add(body, lParams(matchParent, wrapContent))
                }, lParams(0, wrapContent) { weight = 1f })
                if (reorder != null) add(ImageView(context).apply {
                    setImageResource(R.drawable.ic_baseline_drag_handle_24)
                    setColorFilter(theme.altKeyTextColor)
                    contentDescription = context.getString(R.string.library_drag)
                    setOnTouchListener { _, event ->
                        if (event.actionMasked == MotionEvent.ACTION_DOWN && bindingAdapterPosition >= 0) {
                            drag.startDrag(this@Holder)
                        }
                        true
                    }
                }, lParams(dp(44), dp(48)))
            }, lParams(matchParent, wrapContent))
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(CustomGestureView(parent.context)).apply { build() }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.card.cancelGestures()
        holder.label.text = item.title.take(160)
        holder.label.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (item.pinned) R.drawable.ic_baseline_push_pin_24 else 0, 0, 0, 0
        )
        holder.label.compoundDrawablesRelative[0]?.mutate()?.setTint(theme.altKeyTextColor)
        holder.label.visibility = if (item.title.isEmpty() && !item.pinned) View.GONE else View.VISIBLE
        holder.body.text = item.body.take(480)
        holder.card.setOnClickListener {
            if (items.getOrNull(holder.bindingAdapterPosition) == item) paste(item)
        }
        if (menu != null) holder.card.setOnLongClickListener {
            if (items.getOrNull(holder.bindingAdapterPosition) == item) menu.invoke(it, item)
            true
        }
    }
}
