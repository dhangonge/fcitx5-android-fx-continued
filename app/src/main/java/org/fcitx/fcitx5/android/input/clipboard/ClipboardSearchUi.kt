/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 * Ported from the swan (天鹅) fork: https://github.com/boomker/fcitx5-android
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.core.text.buildSpannedString
import androidx.core.view.isVisible
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.clipboard.ClipboardCategory
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.coordinatorlayout.coordinatorLayout
import splitties.views.dsl.coordinatorlayout.defaultLParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.gravityCenter
import splitties.views.imageDrawable
import splitties.views.setPaddingDp

class ClipboardSearchUi(override val ctx: Context, private val theme: Theme) : Ui {

    private var renderedCursor = 0
    private var lastState: ClipboardSearchInputState? = null
    private var cursorVisible = true
    private var selecting = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var handleGrabOffset = 0f
    private var onCursorPositioned: ((Int) -> Unit)? = null
    private var onSelectionStarted: ((Int) -> Unit)? = null
    private var onSelectionEdge: ((Int, Boolean) -> Unit)? = null

    private val touchSlopSquared =
        ViewConfiguration.get(ctx).scaledTouchSlop.let { it * it }

    private val selectWord = Runnable {
        if (lastState?.text.isNullOrEmpty()) return@Runnable
        selecting = true
        InputFeedbacks.hapticFeedback(queryText, longPress = true)
        onSelectionStarted?.invoke(offsetForTouch(lastTouchX, lastTouchY))
    }

    private val cursorBlink = object : Runnable {
        override fun run() {
            cursorVisible = !cursorVisible
            updateCaretAndHandles()
            queryText.postDelayed(this, CURSOR_BLINK_INTERVAL)
        }
    }

    val backButton = ToolButton(ctx, R.drawable.ic_baseline_arrow_back_24, theme).apply {
        contentDescription = ctx.getString(R.string.back_to_keyboard)
    }

    val clearButton = ToolButton(ctx, R.drawable.ic_baseline_close_24, theme).apply {
        contentDescription = ctx.getString(R.string.clear)
        visibility = View.INVISIBLE
    }

    val pinButton = ToolButton(ctx, R.drawable.ic_outline_push_pin_24, theme)

    val selectButton = ToolButton(ctx, R.drawable.ic_baseline_list_alt_24, theme).apply {
        contentDescription = ctx.getString(R.string.clipboard_search_select)
    }

    val dragHandle = textView {
        text = ctx.getString(R.string.clipboard_search_title)
        typeface = Typeface.defaultFromStyle(Typeface.BOLD)
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        textSize = 16f
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(theme.altKeyTextColor)
    }

    internal val categories = ClipboardCategoryBar(ctx, theme)

    val recyclerView = recyclerView {
        addItemDecoration(SpacesItemDecoration(dp(4)))
        clipToPadding = false
        setPaddingDp(4, 0, 4, 4)
        visibility = View.GONE
    }

    private val resultStatus = textView {
        textSize = 13f
        setPaddingDp(8, 4, 8, 4)
        setTextColor(theme.altKeyTextColor)
        visibility = View.GONE
    }

    private val messageView = textView {
        gravity = gravityCenter
        textSize = 14f
        isClickable = false
        setPaddingDp(16, 8, 16, 8)
        setTextColor(theme.altKeyTextColor)
    }

    private val queryText = textView {
        textSize = 15f
        gravity = Gravity.CENTER_VERTICAL
        isSingleLine = true
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        setHorizontallyScrolling(true)
        isSoundEffectsEnabled = false
        // Leaves room for the start handle to sit under the first character.
        setPaddingDp(HANDLE_HALF_WIDTH_DP, 0, 0, 0)
        setTextColor(theme.keyTextColor)
    }

    /** Caret drawn as its own view so text offsets stay 1:1 with the input state. */
    private val caretView = View(ctx).apply {
        setBackgroundColor(theme.keyTextColor)
        visibility = View.INVISIBLE
    }

    private fun createHandleView() = View(ctx).apply {
        background = InsetDrawable(
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(theme.accentKeyBackgroundColor)
                setStroke(ctx.dp(1), theme.accentKeyTextColor)
            },
            ctx.dp(HANDLE_INSET_HORIZONTAL_DP),
            // Top inset puts the dot's top edge against the text baseline area, so the
            // handle hugs the bottom of the text instead of floating far below it.
            ctx.dp(HANDLE_INSET_TOP_DP),
            ctx.dp(HANDLE_INSET_HORIZONTAL_DP),
            ctx.dp(HANDLE_INSET_BOTTOM_DP)
        )
        visibility = View.INVISIBLE
    }

    private val startHandle = createHandleView()
    private val endHandle = createHandleView()

    private val queryContainer = frameLayout {
        add(queryText, FrameLayout.LayoutParams(matchParent, matchParent))
        add(
            caretView,
            FrameLayout.LayoutParams(dp(2), dp(CARET_HEIGHT_DP), Gravity.TOP).apply {
                topMargin = dp(CARET_TOP_MARGIN_DP)
            }
        )
        add(
            startHandle,
            FrameLayout.LayoutParams(dp(HANDLE_SIZE_DP), dp(HANDLE_SIZE_DP), Gravity.BOTTOM)
        )
        add(
            endHandle,
            FrameLayout.LayoutParams(dp(HANDLE_SIZE_DP), dp(HANDLE_SIZE_DP), Gravity.BOTTOM)
        )
    }

    private val selectionSpan by lazy {
        BackgroundColorSpan(
            (theme.accentKeyBackgroundColor and 0x00FFFFFF) or SELECTION_ALPHA
        )
    }

    private val searchIcon = imageView {
        imageDrawable = drawable(R.drawable.ic_baseline_search_24)?.apply {
            setTint(theme.altKeyTextColor)
        }
        contentDescription = ctx.getString(R.string.search)
        setPaddingDp(10, 10, 10, 10)
    }

    private val inputBar = horizontalLayout {
        gravity = Gravity.CENTER_VERTICAL
        setPaddingDp(4, 0, 4, 0)
        background = clipboardSurface(theme.keyBackgroundColor, ctx.clipboardRadius())
        add(searchIcon, lParams(dp(40), dp(40)))
        add(queryContainer, lParams(0, dp(QUERY_CONTAINER_HEIGHT_DP)) { weight = 1f })
        add(clearButton, lParams(dp(40), dp(40)))
    }

    internal val selectAllButton = ClipboardButton(ctx, theme, R.string.clipboard_search_select_all)
    internal val invertSelectionButton = ClipboardButton(ctx, theme, R.string.clipboard_search_invert_selection)
    internal val fileButton = ClipboardButton(ctx, theme, R.string.clipboard_file_items)
    internal val batchPinButton = ClipboardButton(ctx, theme, R.string.clipboard_search_batch_pin)
    internal val batchUnpinButton = ClipboardButton(ctx, theme, R.string.clipboard_search_batch_unpin)
    internal val batchDeleteButton = ClipboardButton(ctx, theme, R.string.clipboard_search_batch_delete).apply {
        soundEffect = InputFeedbacks.SoundEffect.Delete
    }

    private val selectionBar = clipboardButtonRow(
        ctx,
        listOf(selectAllButton, invertSelectionButton, fileButton, batchPinButton, batchUnpinButton, batchDeleteButton)
    ).apply {
        visibility = View.GONE
    }

    val panel = verticalLayout {
        background = clipboardSurface(theme.barColor, ctx.clipboardRadius() + dp(8))
        clipToOutline = true
        elevation = dp(8).toFloat()
        add(horizontalLayout {
            gravity = Gravity.CENTER_VERTICAL
            add(backButton, lParams(dp(40), dp(40)))
            add(dragHandle, lParams(0, dp(40)) { weight = 1f })
            add(selectButton, lParams(dp(40), dp(40)))
            add(pinButton, lParams(dp(40), dp(40)))
        }, lParams(matchParent, dp(40)))
        add(categories.root, lParams(matchParent, wrapContent))
        add(resultStatus, lParams(matchParent, wrapContent))
        add(frameLayout {
            add(recyclerView, FrameLayout.LayoutParams(matchParent, matchParent))
            add(messageView, FrameLayout.LayoutParams(matchParent, matchParent))
        }, lParams(matchParent, 0) { weight = 1f })
        add(inputBar, lParams(matchParent, wrapContent) {
            setMargins(dp(8), 0, dp(8), dp(8))
        })
        add(selectionBar, lParams(matchParent, wrapContent) {
            bottomMargin = dp(8)
        })
    }

    override val root = coordinatorLayout {
        add(panel, defaultLParams(matchParent, matchParent).apply {
            setMargins(dp(8), dp(8), dp(8), dp(30))
        })
    }

    init {
        setupSelectionGestures()
        queryText.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateCaretAndHandles()
        }
    }

    fun setPhraseMode(phrases: Boolean) {
        selectButton.isVisible = !phrases
        categories.root.isVisible = !phrases
        dragHandle.setText(if (phrases) R.string.phrase_search else R.string.clipboard_search_title)
    }

    fun setSelectionMode(enabled: Boolean) {
        selectButton.setActive(enabled)
        selectButton.contentDescription = ctx.getString(
            if (enabled) R.string.clipboard_search_select_exit else R.string.clipboard_search_select
        )
        selectionBar.visibility = if (enabled) View.VISIBLE else View.GONE
        inputBar.visibility = if (enabled) View.GONE else View.VISIBLE
        if (enabled) {
            stopCursorBlink()
            selectionBar.scrollTo(0, 0)
        } else {
            dragHandle.setText(R.string.clipboard_search_title)
        }
    }

    fun setSelectionCount(count: Int) {
        if (selectionBar.isVisible) {
            dragHandle.text = ctx.getString(R.string.clipboard_search_selected_count, count)
        }
        val enabled = count > 0
        listOf(fileButton, batchPinButton, batchUnpinButton, batchDeleteButton).forEach { button ->
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else 0.4f
        }
    }

    fun setOnCategorySelectedListener(listener: (ClipboardCategory) -> Unit) {
        categories.onSelected = listener
    }

    fun setSelectedCategory(category: ClipboardCategory) = categories.select(category)

    fun setPinned(pinned: Boolean) {
        pinButton.setIcon(
            if (pinned) R.drawable.ic_baseline_push_pin_24 else R.drawable.ic_outline_push_pin_24
        )
        pinButton.setActive(pinned)
        pinButton.contentDescription = ctx.getString(
            if (pinned) R.string.clipboard_search_unpin else R.string.clipboard_search_pin
        )
    }

    fun setOnCursorPositionedListener(listener: (Int) -> Unit) {
        onCursorPositioned = listener
    }

    /**
     * Wires the query text gestures: tap to place the caret, long press to select a word,
     * then keep dragging the same gesture to extend the selection.
     */
    private fun setupSelectionGestures() {
        queryText.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    queryText.requestFocus()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastTouchX = event.x
                    lastTouchY = event.y
                    selecting = false
                    view.postDelayed(selectWord, ViewConfiguration.getLongPressTimeout().toLong())
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    if (selecting) {
                        onSelectionEdge?.invoke(offsetForTouch(event.x, event.y), false)
                    } else {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (dx * dx + dy * dy > touchSlopSquared) view.removeCallbacks(selectWord)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(selectWord)
                    if (!selecting) {
                        onCursorPositioned?.invoke(offsetForTouch(event.x, event.y))
                    }
                    selecting = false
                    view.performClick()
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(selectWord)
                    selecting = false
                    true
                }

                else -> false
            }
        }
        setupHandle(startHandle, isStart = true)
        setupHandle(endHandle, isStart = false)
    }

    private fun setupHandle(handle: View, isStart: Boolean) {
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Keep the grab point under the finger so the handle does not jump.
                    handleGrabOffset = event.rawX - (handle.x + ctx.dp(HANDLE_SIZE_DP) / 2f)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    // The handle is positioned from the (clamped) selection state, so it
                    // stops at the text edges instead of following the finger out of range.
                    onSelectionEdge?.invoke(offsetForX(event.rawX - handleGrabOffset), isStart)
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true

                else -> false
            }
        }
    }

    /** Enables long press selection on the query text. */
    fun setOnSelectionListener(onStart: (Int) -> Unit, onEdge: (Int, Boolean) -> Unit) {
        onSelectionStarted = onStart
        onSelectionEdge = onEdge
    }

    private fun offsetForTouch(x: Float, y: Float): Int {
        val layout = queryText.layout ?: return renderedCursor
        val line = layout.getLineForVertical(
            (y - queryText.totalPaddingTop + queryText.scrollY).toInt()
        )
        return offsetForX(x, line)
    }

    private fun offsetForX(x: Float, line: Int = 0): Int {
        val layout = queryText.layout ?: return renderedCursor
        if (layout.lineCount == 0) return 0
        val tx = x - queryText.compoundPaddingLeft + queryText.scrollX
        val safeLine = line.coerceIn(0, layout.lineCount - 1)
        return layout.getOffsetForHorizontal(safeLine, tx)
            .coerceIn(0, layout.text.length)
    }

    /** x of [offset] in queryContainer coordinates. */
    private fun xForOffset(offset: Int): Float {
        val layout = queryText.layout ?: return 0f
        val o = offset.coerceIn(0, layout.text.length)
        return queryText.compoundPaddingLeft - queryText.scrollX + layout.getPrimaryHorizontal(o)
    }

    fun showMessage(text: String) {
        messageView.text = text
        messageView.isVisible = true
        recyclerView.isVisible = false
        resultStatus.isVisible = false
    }

    fun showResults(status: String) {
        messageView.isVisible = false
        resultStatus.text = status
        resultStatus.isVisible = true
        recyclerView.isVisible = true
    }

    fun renderInput(state: ClipboardSearchInputState) {
        lastState = state
        if (selectionBar.isVisible) return
        cursorVisible = true
        drawInput()
        queryText.requestFocus()
        queryText.removeCallbacks(cursorBlink)
        queryText.postDelayed(cursorBlink, CURSOR_BLINK_INTERVAL)
    }

    fun stopCursorBlink() {
        queryText.removeCallbacks(cursorBlink)
        queryText.removeCallbacks(selectWord)
        selecting = false
        queryText.clearFocus()
    }

    fun clearInput() {
        stopCursorBlink()
        lastState = null
        queryText.text = ""
        queryText.scrollX = 0
    }

    /** Kept for callers that only need to reposition the caret and handles. */
    fun refreshCaret() = updateCaretAndHandles()

    private fun drawInput() {
        val state = lastState ?: return
        clearButton.visibility = if (state.text.isEmpty()) View.INVISIBLE else View.VISIBLE
        val text = state.text
        val selectionStart = state.selectionStart
        val selectionEnd = state.selectionEnd
        renderedCursor = state.displayCursor.coerceIn(0, text.length)
        val scrollX = queryText.scrollX
        queryText.text = buildSpannedString {
            if (state.hasSelection) {
                append(text, 0, selectionStart)
                val from = length
                append(text, selectionStart, selectionEnd)
                setSpan(selectionSpan, from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(text, selectionEnd, text.length)
            } else {
                append(text)
            }
            if (text.isEmpty()) {
                val hintStart = length
                append(ctx.getString(R.string.clipboard_search_hint))
                setSpan(
                    ForegroundColorSpan(theme.altKeyTextColor),
                    hintStart,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        queryText.scrollX = scrollX
        updateCaretAndHandles()
    }

    private fun updateCaretAndHandles() {
        val state = lastState ?: return
        val layout = queryText.layout
        if (layout == null || layout.text.toString() != queryText.text.toString()) {
            // The layout still describes the previous text; it will trigger a layout pass.
            return
        }
        if (!state.hasSelection && queryText.width > 0) {
            val x = xForOffset(renderedCursor)
            val margin = ctx.dp(HANDLE_HALF_WIDTH_DP)
            val offset = when {
                state.text.isEmpty() -> -queryText.scrollX
                x < margin -> x.toInt() - margin
                x > queryText.width - margin -> x.toInt() - queryText.width + margin
                else -> 0
            }
            if (offset != 0) queryText.scrollBy(offset, 0)
        }
        caretView.x = xForOffset(renderedCursor)
        caretView.visibility =
            if (!state.hasSelection && cursorVisible) View.VISIBLE else View.INVISIBLE

        val hasSelection = state.hasSelection
        startHandle.visibility = if (hasSelection) View.VISIBLE else View.INVISIBLE
        endHandle.visibility = if (hasSelection) View.VISIBLE else View.INVISIBLE
        if (!hasSelection) return
        val half = ctx.dp(HANDLE_SIZE_DP) / 2f
        // Clamp so a handle at the text edge stays fully visible and grabbable.
        val width = (if (queryContainer.width > 0) queryContainer.width else queryText.width)
        val maxX = (width - ctx.dp(HANDLE_SIZE_DP)).coerceAtLeast(0).toFloat()
        startHandle.x = (xForOffset(state.selectionStart) - half).coerceIn(0f, maxX)
        endHandle.x = (xForOffset(state.selectionEnd) - half).coerceIn(0f, maxX)
    }

    private companion object {
        const val CURSOR_BLINK_INTERVAL = 500L
        const val SELECTION_ALPHA = 0x55000000

        const val QUERY_CONTAINER_HEIGHT_DP = 44
        const val CARET_TOP_MARGIN_DP = 13
        const val CARET_HEIGHT_DP = 18

        /** The handle view is wider than the dot it draws so it stays easy to grab. */
        const val HANDLE_SIZE_DP = 28
        const val HANDLE_INSET_HORIZONTAL_DP = 8
        const val HANDLE_INSET_TOP_DP = 15
        const val HANDLE_INSET_BOTTOM_DP = 1
        const val HANDLE_HALF_WIDTH_DP = HANDLE_SIZE_DP / 2
    }
}
