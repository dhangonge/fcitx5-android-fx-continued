/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.design

import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewTreeObserver
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import java.util.WeakHashMap

class SettingsPreferenceDecoration(
    private val list: RecyclerView,
    private val sectionId: (String?) -> String? = { null }
) : RecyclerView.ItemDecoration(), AutoCloseable {
    private val density = list.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()
    private var adapter: RecyclerView.Adapter<*>? = null
    private var shapes = emptyList<PreferenceShapeResolver.Shape>()
    private class StyledRow(
        var position: Int,
        val height: Int,
        val shape: PreferenceShapeResolver.Shape,
        val card: Card?
    )

    private class Card(view: View, model: ShapeAppearanceModel) {
        val background = MaterialShapeDrawable(model)
        private val mask = MaterialShapeDrawable(model).apply {
            fillColor = ColorStateList.valueOf(android.graphics.Color.WHITE)
        }
        val ripple = RippleDrawable(
            ColorStateList.valueOf(MaterialColors.getColor(view, android.R.attr.colorControlHighlight)),
            null, mask
        )

        fun reshape(model: ShapeAppearanceModel) {
            background.shapeAppearanceModel = model
            mask.shapeAppearanceModel = model
        }
    }

    private val styled = WeakHashMap<View, StyledRow>()
    private var highlightedKey: String? = null
    private var dirty = true
    private val refresh = Runnable {
        if (!list.isComputingLayout) list.invalidateItemDecorations()
        list.invalidate()
    }
    private val observer = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() = changed()
        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = changed()
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = changed()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = changed()
        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = changed()
    }
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        bindAdapter()
        if (!list.isComputingLayout) {
            resolveShapes()
            for (i in 0 until list.childCount) {
                val child = list.getChildAt(i)
                val position = list.getChildAdapterPosition(child)
                if (position != RecyclerView.NO_POSITION) style(child, position)
            }
        }
        true
    }

    init {
        list.addItemDecoration(this)
        list.viewTreeObserver.addOnPreDrawListener(preDraw)
        bindAdapter()
    }

    private fun changed() {
        dirty = true
        invalidateStyles()
        list.removeCallbacks(refresh)
        list.postOnAnimation(refresh)
    }

    private fun bindAdapter() {
        if (adapter === list.adapter) return
        adapter?.unregisterAdapterDataObserver(observer)
        adapter = list.adapter
        adapter?.registerAdapterDataObserver(observer)
        changed()
    }

    private fun resolveShapes() {
        if (!dirty) return
        val preferences = adapter as? PreferenceGroupAdapter
        shapes = if (preferences == null) emptyList() else PreferenceShapeResolver.resolve(
            (0 until preferences.itemCount).map { position ->
                val pref = preferences.getItem(position)
                PreferenceShapeResolver.Row(pref?.key, pref is PreferenceCategory, sectionId(pref?.key))
            }
        )
        dirty = false
    }

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        // RecyclerView caches pre-layout offsets for unchanged rows when a switch rebinds
        // its dependents. Returning empty offsets here makes those cards jump to the edges.
        bindAdapter()
        resolveShapes()
        val position = parent.getChildAdapterPosition(view).let {
            if (it == RecyclerView.NO_POSITION && state.isPreLayout) parent.getChildLayoutPosition(view) else it
        }
        val shape = shapes.getOrNull(position) ?: return
        val heading = shape == PreferenceShapeResolver.Shape.NONE
        val newSection = shape == PreferenceShapeResolver.Shape.FIRST || shape == PreferenceShapeResolver.Shape.SINGLE
        val previousIsCard = position > 0 && shapes.getOrNull(position - 1) != PreferenceShapeResolver.Shape.NONE
        outRect.set(dp(16), if (position > 0 && (heading || newSection && previousIsCard)) dp(20) else 0, dp(16), if (heading) dp(8) else dp(2))
    }

    private fun invalidateStyles() {
        styled.values.forEach { it.position = RecyclerView.NO_POSITION }
    }

    private fun style(view: View, position: Int) {
        // A recycled holder may also reset its background without changing position.
        val previous = styled[view]
        if (previous?.position == position && previous.height == view.minimumHeight &&
            previous.card?.background === view.background && previous.card?.ripple === view.foreground
        ) return
        val shape = shapes.getOrNull(position) ?: return
        val pref = (adapter as? PreferenceGroupAdapter)?.getItem(position) ?: return
        val highlighted = highlightedKey != null && pref.key == highlightedKey
        val height = dp(when {
            shape == PreferenceShapeResolver.Shape.NONE -> 48
            pref.summary.isNullOrEmpty() -> 64
            else -> 76
        })
        // setMinimumHeight requests another layout even if the value is unchanged.
        if (view.minimumHeight != height) view.minimumHeight = height
        if (shape == PreferenceShapeResolver.Shape.NONE) {
            view.background = null
            view.foreground = null
            view.clipToOutline = false
            styled[view] = StyledRow(position, height, shape, null)
            return
        }
        val card = previous?.card ?: Card(view, cardShape(shape))
        if (previous?.card != null && previous.shape != shape) card.reshape(cardShape(shape))
        val color = MaterialColors.getColor(
            view,
            if (highlighted) com.google.android.material.R.attr.colorSecondaryContainer
            else com.google.android.material.R.attr.colorSurfaceContainerHigh
        )
        if (card.background.fillColor?.defaultColor != color) {
            card.background.fillColor = ColorStateList.valueOf(color)
        }
        if (view.background !== card.background) view.background = card.background
        // PreferenceViewHolder resets the background on rebind. Keep the ripple attached
        // through ACTION_UP so Android can stop its render-thread animation.
        if (view.foreground !== card.ripple) view.foreground = card.ripple
        view.clipToOutline = true
        styled[view] = StyledRow(position, height, shape, card)
    }

    private fun cardShape(shape: PreferenceShapeResolver.Shape): ShapeAppearanceModel {
        val outer = dp(20).toFloat()
        val inner = dp(4).toFloat()
        val top = if (shape == PreferenceShapeResolver.Shape.SINGLE || shape == PreferenceShapeResolver.Shape.FIRST) outer else inner
        val bottom = if (shape == PreferenceShapeResolver.Shape.SINGLE || shape == PreferenceShapeResolver.Shape.LAST) outer else inner
        return ShapeAppearanceModel.builder()
            .setTopLeftCornerSize(top).setTopRightCornerSize(top)
            .setBottomLeftCornerSize(bottom).setBottomRightCornerSize(bottom).build()
    }

    fun highlight(key: String?) {
        if (key == highlightedKey) return
        highlightedKey = key
        invalidateStyles()
        list.invalidate()
    }

    override fun close() {
        adapter?.unregisterAdapterDataObserver(observer)
        adapter = null
        list.removeCallbacks(refresh)
        if (list.viewTreeObserver.isAlive) list.viewTreeObserver.removeOnPreDrawListener(preDraw)
        list.removeItemDecoration(this)
        styled.clear()
    }
}
