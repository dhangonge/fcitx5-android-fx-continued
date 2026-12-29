/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxEvent.PagedCandidateEvent
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.BooleanKey.ExpandedCandidatesEmpty
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesUpdated
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.expanded.decoration.FlexboxVerticalDecoration
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateMode.AlwaysFillWidth
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateMode.AutoFillWidth
import org.fcitx.fcitx5.android.input.dependency.UniqueViewComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.inputView
import org.fcitx.fcitx5.android.input.dependency.theme
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import splitties.views.dsl.core.wrapContent
import kotlin.math.max

class HorizontalCandidateComponent :
    UniqueViewComponent<HorizontalCandidateComponent, RecyclerView>(), InputBroadcastReceiver {

    private val context by manager.context()
    private val fcitx by manager.fcitx()
    private val theme by manager.theme()
    private val inputView by manager.inputView()
    private val service by manager.inputMethodService()
    private val bar: KawaiiBarComponent by manager.must()

    private val fillStyle by AppPrefs.getInstance().keyboard.horizontalCandidateStyle
    private val highlightFirst by AppPrefs.getInstance().keyboard.highlightFirstCandidate
    private val swipePages by AppPrefs.getInstance().keyboard.swipeCandidatePages
    private val maxSpanCount get() = AppPrefs.getInstance().keyboard.run {
        if (context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
            expandedCandidateGridSpanCount.getValue()
        else
            expandedCandidateGridSpanCountLandscape.getValue()
    }.coerceAtLeast(1)

    private val selection = CandidateSelection()
    private var page: PagedCandidateEvent.Data? = null
    private var imeName: String? = null
    private var rows = emptyList<CandidatePaging.Row>()
    private var rowIndex = 0
    private var layoutWidth = 0
    private var laidOutRowWidths: IntArray? = null
    private var layoutMinWidth = 0
    private var layoutFlexGrow = 0f
    private var secondLayoutPassNeeded = false
    private var secondLayoutPassDone = false
    private var renderedAnchor = 0
    private var nextRequestId = 0
    private data class PageRequest(val id: Int, val forward: Boolean)
    @Volatile private var pendingPage: PageRequest? = null
    private var pageOrigin = 0
    private val repackOnResize = Runnable {
        page?.let { current ->
            if (swipePages && layoutWidth != usableWidth()) {
                val selected = selection.selected(highlightFirst)
                val anchor = if (rows.getOrNull(rowIndex)?.contains(selected) == true) selected else renderedAnchor
                rebuildRows(current, anchor)
                renderRow(current)
            }
        }
    }
    private val swipeListener = CandidateSwipeListener(
        enabled = { pendingPage == null && swipePages && rows.isNotEmpty() && layoutWidth == usableWidth() },
        canSwipe = ::canSwipe,
        onCommit = ::swipePage,
        onPageTimeout = { pendingPage = null },
        preview = ::previewRow
    )

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags, restarting: Boolean) {
        stopPaging()
        if (!restarting) clearPage()
    }

    override fun onImeUpdate(ime: InputMethodEntry) {
        val previous = imeName
        imeName = ime.uniqueName
        if (previous == null || previous == imeName) return
        stopPaging()
        clearPage()
    }

    private fun clearPage() {
        page = null
        selection.reset()
        rows = emptyList()
        rowIndex = 0
        renderedAnchor = 0
        pageOrigin = 0
    }

    private fun stopPaging() {
        swipeListener.cancel()
        pendingPage = null
    }

    private fun usableWidth() = view.width - view.paddingLeft - view.paddingRight

    private fun canSwipe(forward: Boolean): Boolean {
        val current = page ?: return false
        if (pendingPage != null || rows.isEmpty() || layoutWidth != usableWidth() ||
            view.hasPendingAdapterUpdates()
        ) return false
        return if (forward) rowIndex < rows.lastIndex || current.hasNext
        else rowIndex > 0 || current.hasPrev
    }

    private fun swipePage(forward: Boolean): Boolean {
        val current = page ?: return false
        if (!canSwipe(forward)) return false
        val neighbor = rowIndex + if (forward) 1 else -1
        if (neighbor in rows.indices) {
            rowIndex = neighbor
            renderRow(current)
            swipeListener.onPageChanged()
        } else {
            nextRequestId = if (nextRequestId == Int.MAX_VALUE) 1 else nextRequestId + 1
            val request = PageRequest(nextRequestId, forward)
            pendingPage = request
            service.postFcitxJob {
                if (pendingPage == request) offsetCandidatePage(if (forward) 1 else -1, request.id)
            }
        }
        return true
    }

    private fun rebuildRows(current: PagedCandidateEvent.Data, anchor: Int, lastRow: Boolean = false) {
        layoutWidth = usableWidth()
        val widths = if (layoutWidth > dividerDrawable.intrinsicWidth && current.candidates.isNotEmpty()) {
            adapter.measureWidths(view, current.candidates)
        } else {
            intArrayOf()
        }
        rows = CandidatePaging.rows(widths, layoutWidth, dividerDrawable.intrinsicWidth, context.dp(52))
        rowIndex = if (lastRow) rows.lastIndex.coerceAtLeast(0)
        else rows.indexOfFirst { it.contains(anchor) }.coerceAtLeast(0)
        renderedAnchor = anchor
    }

    private fun cellWidths(row: CandidatePaging.Row): IntArray {
        val widths = row.widths
        val grow = when (fillStyle) {
            AlwaysFillWidth -> true
            AutoFillWidth -> widths.size >= maxSpanCount || rows.size > 1
            HorizontalCandidateMode.NeverFillWidth -> false
        }
        if (!grow) return widths
        val extra = (layoutWidth - widths.sum() - dividerDrawable.intrinsicWidth * widths.size).coerceAtLeast(0)
        return IntArray(widths.size) { widths[it] + extra / widths.size + if (it < extra % widths.size) 1 else 0 }
    }

    private fun renderRow(current: PagedCandidateEvent.Data) {
        val row = rows.getOrNull(rowIndex)
        if (row == null) {
            renderDefault(current.candidates, -1, selection.selected(highlightFirst))
            return
        }
        renderedAnchor = row.start
        val widths = cellWidths(row)
        val geometryChanged = laidOutRowWidths?.contentEquals(widths) != true
        laidOutRowWidths = widths
        secondLayoutPassNeeded = false
        adapter.updateCandidates(
            current.candidates.copyOfRange(row.start, row.end), -1,
            CandidatePaging.activeIndex(selection.selected(highlightFirst), row.start, row.end), row.start,
            geometryChanged
        )
    }

    private fun previewRow(forward: Boolean): Bitmap? {
        val current = page ?: return null
        val row = rows.getOrNull(rowIndex + if (forward) 1 else -1) ?: return null
        if (view.width <= 0 || view.height <= 0) return null
        val ui = adapter.createItem(view)
        ui.refreshFonts()
        val widths = cellWidths(row)
        val preview = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(preview)
        val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        ui.root.layoutDirection = view.layoutDirection
        val height = view.height - view.paddingTop - view.paddingBottom
        val divider = dividerDrawable.intrinsicWidth
        val inset = context.dp(8)
        var edge = if (rtl) view.width - view.paddingRight else view.paddingLeft
        widths.forEachIndexed { index, width ->
            val slot = row.start + index
            ui.updateCandidate(current.candidates[slot])
            ui.setActive(slot == selection.selected(highlightFirst))
            ui.root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            ui.root.layout(0, 0, width, height)
            val x = if (rtl) edge - width else edge
            canvas.save()
            canvas.translate(x.toFloat(), view.paddingTop.toFloat())
            ui.root.draw(canvas)
            canvas.restore()
            val dividerLeft = if (rtl) x - divider else x + width
            dividerDrawable.setBounds(dividerLeft, view.paddingTop + inset, dividerLeft + divider, view.height - view.paddingBottom - inset)
            dividerDrawable.draw(canvas)
            edge += if (rtl) -(width + divider) else width + divider
        }
        return preview
    }

    // Replay the row end for the expanded window, which is created on demand.
    private val _expandedCandidateOffset = MutableSharedFlow<Int>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val expandedCandidateOffset = _expandedCandidateOffset.asSharedFlow()

    private fun refreshExpanded(visible: Int) {
        val expandedOffset = (pageOrigin + adapter.indexOffset + visible).coerceAtLeast(0)
        _expandedCandidateOffset.tryEmit(expandedOffset)
        bar.expandButtonStateMachine.push(
            ExpandedCandidatesUpdated,
            ExpandedCandidatesEmpty to (adapter.total >= 0 && adapter.total <= expandedOffset)
        )
    }

    private fun firstRowVisibleSlotCount(): Int {
        val right = view.width - view.paddingRight
        var visible = 0
        while (visible < adapter.itemCount) {
            val child = layoutManager.findViewByPosition(visible) ?: break
            if (child.top >= view.height - view.paddingBottom ||
                child.left < view.paddingLeft || child.right > right
            ) break
            visible++
        }
        return visible
    }

    private fun ensureActiveCandidateVisible(current: PagedCandidateEvent.Data, active: Int) {
        if (page !== current || swipePages || active !in current.candidates.indices) return
        val visible = firstRowVisibleSlotCount()
        if (visible == 0 || active < adapter.indexOffset + visible) return
        val offset = active - visible + 1
        adapter.updateCandidates(current.candidates.copyOfRange(offset, current.candidates.size), -1, active - offset, offset)
        view.post { ensureActiveCandidateVisible(current, active) }
    }

    val adapter: HorizontalCandidateViewAdapter by lazy {
        object : HorizontalCandidateViewAdapter(theme) {
            override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                val widths = laidOutRowWidths
                val params = holder.itemView.layoutParams as FlexboxLayoutManager.LayoutParams
                params.width = widths?.getOrNull(position) ?: holder.itemView.wrapContent
                params.minWidth = if (widths == null) layoutMinWidth else 0
                params.flexGrow = if (widths == null) layoutFlexGrow else 0f
                params.flexShrink = if (widths == null) 1f else 0f
                holder.itemView.layoutParams = params
                holder.itemView.setOnClickListener {
                    val idx = holder.idx
                    if (pendingPage != null || holder.bindingAdapterPosition == RecyclerView.NO_POSITION ||
                        idx < 0 || (adapter.total >= 0 && idx >= adapter.total)
                    ) return@setOnClickListener
                    fcitx.launchOnReady { it.select(idx) }
                }
                holder.itemView.setOnLongClickListener {
                    if (pendingPage == null && holder.bindingAdapterPosition != RecyclerView.NO_POSITION) {
                        swipeListener.cancel()
                        inputView.showCandidateActionMenu(holder.idx, holder.candidate.text, holder.ui.root)
                    }
                    true
                }
            }

            override fun onViewRecycled(holder: CandidateViewHolder) {
                holder.itemView.setOnClickListener(null)
                holder.itemView.setOnLongClickListener(null)
                super.onViewRecycled(holder)
            }
        }
    }

    private val layoutManager: FlexboxLayoutManager by lazy {
        object : FlexboxLayoutManager(context) {
            override fun canScrollVertically() = false
            override fun canScrollHorizontally() = false
            override fun onLayoutCompleted(state: RecyclerView.State) {
                super.onLayoutCompleted(state)
                val visible = firstRowVisibleSlotCount()
                if (secondLayoutPassNeeded && !secondLayoutPassDone && visible < adapter.itemCount) {
                    secondLayoutPassDone = true
                    for (position in 0 until visible) {
                        val child = findViewByPosition(position) ?: continue
                        val params = child.layoutParams as LayoutParams
                        params.flexGrow = 1f
                        child.layoutParams = params
                    }
                }
                refreshExpanded(visible)
            }
        }
    }

    private val dividerDrawable by lazy {
        ShapeDrawable(RectShape()).apply {
            val intrinsicSize = max(1, context.dp(1))
            intrinsicWidth = intrinsicSize
            intrinsicHeight = intrinsicSize
            paint.color = theme.dividerColor
        }
    }

    override val view: RecyclerView by lazy {
        object : RecyclerView(context) {
            override fun draw(canvas: Canvas) {
                swipeListener.draw(this, canvas) { super.draw(canvas) }
            }

            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                swipeListener.cancel()
                if (w != oldw) {
                    if (fillStyle == AutoFillWidth) {
                        layoutMinWidth = (usableWidth() / maxSpanCount - dividerDrawable.intrinsicWidth).coerceAtLeast(0)
                    }
                    removeCallbacks(repackOnResize)
                    post(repackOnResize)
                }
            }

            override fun onDetachedFromWindow() {
                stopPaging()
                removeCallbacks(repackOnResize)
                super.onDetachedFromWindow()
            }
        }.apply {
            id = R.id.candidate_view
            itemAnimator = null
            adapter = this@HorizontalCandidateComponent.adapter
            layoutManager = this@HorizontalCandidateComponent.layoutManager
            addItemDecoration(FlexboxVerticalDecoration(dividerDrawable))
            addOnItemTouchListener(swipeListener)
        }
    }

    override fun onCandidateUpdate(data: FcitxEvent.CandidateListEvent.Data) {
        stopPaging()
        clearPage()
        renderDefault(data.candidates, data.total, if (highlightFirst) 0 else -1)
    }

    override fun onPagedCandidateUpdate(data: PagedCandidateEvent.Data) {
        val previous = page
        val request = pendingPage?.takeIf { it.id == data.swipeRequestId }
        val fromSwipe = data.swipeRequestId != 0
        val samePage = previous != null && previous.hasPrev == data.hasPrev &&
            previous.hasNext == data.hasNext && previous.bulk == data.bulk &&
            previous.candidates.contentEquals(data.candidates)
        val fontsChanged = !adapter.fontsCurrent
        if (samePage && !fromSwipe && previous?.cursorIndex == data.cursorIndex && !fontsChanged) return
        val sameSnapshot = samePage && !fromSwipe
        val cursorChanged = previous?.cursorIndex != data.cursorIndex
        val cursor = data.cursorIndex.takeIf { it in data.candidates.indices } ?: -1
        if (request == null) stopPaging()
        else pendingPage = null
        pageOrigin = CandidatePaging.pageOrigin(
            pageOrigin, previous?.candidates?.size ?: 0, data.candidates.size,
            data.hasPrev, data.bulk, sameSnapshot, request?.forward
        )
        page = data
        selection.update(cursor, sameSnapshot, fromSwipe)
        val selected = selection.selected(highlightFirst)
        if (swipePages) {
            val anchor = when {
                sameSnapshot && cursorChanged && selected >= 0 -> selected
                sameSnapshot -> renderedAnchor
                !fromSwipe && selected > 0 -> selected
                else -> 0
            }
            if (sameSnapshot && !fontsChanged && layoutWidth == usableWidth() && rows.isNotEmpty()) {
                rowIndex = rows.indexOfFirst { it.contains(anchor) }.coerceAtLeast(0)
            } else {
                rebuildRows(data, anchor, lastRow = request?.forward == false)
            }
            renderRow(data)
        } else {
            renderDefault(data.candidates, -1, selected)
            if (selected > 0) view.post { ensureActiveCandidateVisible(data, selected) }
        }
        if (request != null) swipeListener.onPageChanged()
    }

    private fun renderDefault(candidates: Array<CandidateWord>, total: Int, activeIndex: Int) {
        val geometryChanged = laidOutRowWidths != null
        laidOutRowWidths = null
        layoutMinWidth = if (fillStyle == AutoFillWidth)
            (usableWidth() / maxSpanCount - dividerDrawable.intrinsicWidth).coerceAtLeast(0) else 0
        layoutFlexGrow = when (fillStyle) {
            AlwaysFillWidth -> 1f
            AutoFillWidth -> if (candidates.size >= maxSpanCount) 1f else 0f
            HorizontalCandidateMode.NeverFillWidth -> 0f
        }
        secondLayoutPassNeeded = fillStyle == AutoFillWidth && candidates.size < maxSpanCount
        secondLayoutPassDone = false
        adapter.updateCandidates(candidates, total, activeIndex.takeIf { it in candidates.indices } ?: -1, 0, geometryChanged)
        if (candidates.isEmpty()) refreshExpanded(0)
    }
}
