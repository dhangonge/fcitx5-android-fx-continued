/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import androidx.annotation.CallSuper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.font.FontProviders
import splitties.dimensions.dp
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent
import splitties.views.setPaddingDp

open class HorizontalCandidateViewAdapter(val theme: Theme) :
    RecyclerView.Adapter<CandidateViewHolder>() {

    private var fontGeneration = FontProviders.fontGeneration
    internal val fontsCurrent get() = fontGeneration == FontProviders.fontGeneration

    var candidates: Array<CandidateWord> = arrayOf()
        private set

    var total = -1
        private set

    var activeIndex = -1
        private set

    var indexOffset = 0
        private set

    private var measuringItem: CandidateItemUi? = null

    internal fun measureWidths(parent: ViewGroup, data: Array<CandidateWord>): IntArray {
        val ui = measuringItem ?: createItem(parent).also { measuringItem = it }
        ui.refreshFonts()
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        return IntArray(data.size) { position ->
            ui.updateCandidate(data[position])
            ui.root.measure(unspecified, unspecified)
            ui.root.measuredWidth
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateCandidates(
        data: Array<CandidateWord>,
        total: Int,
        activeIndex: Int = this.activeIndex,
        indexOffset: Int = this.indexOffset,
        geometryChanged: Boolean = false,
    ) {
        if (
            !geometryChanged && fontsCurrent &&
            this.total == total &&
            this.indexOffset == indexOffset &&
            this.candidates.contentEquals(data)
        ) {
            updateActiveIndex(activeIndex)
            return
        }
        fontGeneration = FontProviders.fontGeneration
        this.candidates = data
        this.total = total
        this.activeIndex = activeIndex
        this.indexOffset = indexOffset
        notifyDataSetChanged()
    }

    fun updateActiveIndex(index: Int) {
        if (index == activeIndex) return
        val previous = activeIndex
        activeIndex = index
        if (previous in candidates.indices) {
            notifyItemChanged(previous)
        }
        if (activeIndex in candidates.indices) {
            notifyItemChanged(activeIndex)
        }
    }

    override fun getItemCount() = candidates.size

    internal fun createItem(parent: ViewGroup): CandidateItemUi {
        val ui = CandidateItemUi(parent.context, theme)
        ui.root.apply {
            minimumWidth = dp(40)
            setPaddingDp(10, 0, 10, 0)
            layoutParams = FlexboxLayoutManager.LayoutParams(wrapContent, matchParent)
        }
        return ui
    }

    @CallSuper
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        CandidateViewHolder(createItem(parent))

    @CallSuper
    override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
        holder.ui.refreshFonts()
        val sameItem = holder.idx == position + indexOffset && holder.candidate == candidates[position]
        holder.update(position + indexOffset, candidates[position])
        holder.ui.setActive(position == activeIndex, animate = sameItem)
    }

    @CallSuper
    override fun onViewRecycled(holder: CandidateViewHolder) {
        holder.ui.setActive(false)
        holder.clear()
    }

}
