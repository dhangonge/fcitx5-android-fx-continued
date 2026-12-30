/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.TextView
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.inputMotionEnabled
import splitties.dimensions.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

@SuppressLint("AppCompatCustomView")
internal class PreeditLine(
    context: Context,
    private val service: FcitxInputMethodService,
    private val accent: Int
) : TextView(context) {
    private val caret = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var revision = 0
    private var prefix = 0
    private var cursor = -1
    private var session = 0L
    private var boundSession = 0L
    private var pointer = MotionEvent.INVALID_POINTER_ID
    private var origin = 0f
    private var finger = 0f
    private var dragging = false
    private var pending = false
    private var lastSent = -1
    private var pulse: ValueAnimator? = null
    private var emphasis = 0f
    private val viewport get() = width - totalPaddingLeft - totalPaddingRight
    private val scrollLimit get() = (ceil(layout.getLineWidth(0)).toInt() - viewport + 1).coerceAtLeast(0)

    private val dragFrame = object : Runnable {
        override fun run() {
            pending = false
            if (!dragging || !validGesture() || layout == null) return
            val step = PreeditPosition.edgeStep(finger - totalPaddingLeft, viewport, dp(24), dp(7))
            val next = (scrollX + step).coerceIn(0, scrollLimit)
            if (next != scrollX) {
                scrollTo(next, 0)
                scheduleDrag()
            }
            moveToFinger()
        }
    }

    fun render(content: CharSequence, auxiliaryLength: Int, position: Int, editRevision: Int) {
        if (revision != editRevision || auxiliaryLength != prefix) cancelDrag()
        if ((revision != 0) != (editRevision != 0)) {
            setHorizontallyScrolling(editRevision != 0)
            maxLines = if (editRevision == 0) Int.MAX_VALUE else 1
            minimumHeight = if (editRevision == 0) 0 else dp(30)
            if (editRevision == 0) scrollTo(0, 0)
        }
        boundSession = service.interactionSession
        revision = editRevision
        prefix = auxiliaryLength
        cursor = position.takeIf { it in 0..content.length } ?: -1
        if (text != content) text = content
        if (!isLayoutRequested) revealCursor()
        invalidate()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        revealCursor()
    }

    override fun onPreDraw(): Boolean {
        // A non-editable TextView may align the start of a newly laid out line
        // after onLayout. Its own selection is unrelated to the engine caret.
        val previousScroll = scrollX
        val ready = super.onPreDraw()
        if (revision != 0 && layout != null) {
            if (dragging) scrollTo(previousScroll.coerceIn(0, scrollLimit), 0)
            else revealCursor()
        }
        return ready
    }

    private fun revealCursor() {
        val line = layout ?: return
        if (dragging || revision == 0 || cursor !in 0..line.text.length || viewport <= 0) return
        val x = line.getPrimaryHorizontal(cursor).roundToInt()
        val next = PreeditPosition.reveal(scrollX, x, viewport, scrollLimit, dp(16))
        if (next != scrollX) scrollTo(next, 0)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val line = layout ?: return
        if (cursor !in 0..line.text.length || (revision == 0 && cursor == text.length)) return
        val row = line.getLineForOffset(cursor)
        val x = totalPaddingLeft + line.getPrimaryHorizontal(cursor)
        val top = totalPaddingTop + line.getLineTop(row)
        val bottom = totalPaddingTop + line.getLineBottom(row)
        caret.color = if (revision == 0) currentTextColor else accent
        caret.strokeWidth = resources.displayMetrics.density * (if (revision == 0) 1f else 1.6f + emphasis)
        canvas.drawLine(x, top.toFloat(), x, bottom.toFloat(), caret)
    }

    private fun validGesture() = revision != 0 && pointer != MotionEvent.INVALID_POINTER_ID &&
        session == service.interactionSession && isShown

    private fun scheduleDrag() {
        if (pending) return
        pending = true
        postOnAnimation(dragFrame)
    }

    private fun hit(x: Float): Int? {
        val line = layout ?: return null
        val offset = line.getOffsetForHorizontal(0, x - totalPaddingLeft + scrollX)
        return PreeditPosition.codePoint(line.text, prefix, offset)
    }

    private fun moveToFinger() {
        val position = hit(finger) ?: return
        if (position == lastSent) return
        lastSent = position
        service.movePanelCursor(session, revision, position)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (revision == 0 || !service.isCurrentComposition(boundSession) || hit(event.x) == null) return false
                cancelDrag()
                pointer = event.getPointerId(0)
                session = service.interactionSession
                origin = event.x
                finger = origin
                pulse?.cancel()
                emphasis = 1f
                invalidate()
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val index = event.findPointerIndex(pointer)
                if (!validGesture() || index < 0 || event.getY(index) !in -slop.toFloat()..(height + slop).toFloat()) {
                    cancelDrag()
                    return true
                }
                finger = event.getX(index)
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    moveToFinger()
                    cancelDrag()
                    if (context.inputMotionEnabled()) {
                        pulse = ValueAnimator.ofFloat(1f, 0f).apply {
                            duration = 135
                            addUpdateListener {
                                emphasis = it.animatedValue as Float
                                invalidate()
                            }
                            start()
                        }
                    }
                } else if (dragging || abs(finger - origin) > slop) {
                    dragging = true
                    scheduleDrag()
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> cancelDrag()
        }
        return true
    }

    private fun cancelDrag() {
        if (pending) removeCallbacks(dragFrame)
        pending = false
        val wasDragging = dragging
        dragging = false
        if (wasDragging) revealCursor()
        pointer = MotionEvent.INVALID_POINTER_ID
        lastSent = -1
        pulse?.cancel()
        pulse = null
        emphasis = 0f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelDrag()
        super.onDetachedFromWindow()
    }
}
