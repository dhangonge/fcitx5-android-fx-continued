/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.prefs.AppPrefs

open class CustomGestureView(ctx: Context) : FrameLayout(ctx) {

    enum class SwipeAxis { X, Y }

    enum class GestureType { Down, Move, Up, Cancel }

    data class Event(
        val type: GestureType,
        val consumed: Boolean,
        val x: Float,
        val y: Float,
        val countX: Int,
        val countY: Int,
        val totalX: Int,
        val totalY: Int
    )

    fun interface OnGestureListener {
        fun onGesture(view: View, event: Event): Boolean

        companion object {
            val Empty = OnGestureListener { _, _ -> false }
        }
    }

    private val lifecycleScope by lazy {
        findViewTreeLifecycleOwner()?.lifecycleScope!!
    }

    @Volatile
    private var touchMovedOutside = false
    private var activePointer = MotionEvent.INVALID_POINTER_ID
    private var crossedEdge = false
    internal var allowEdgeReturn = false
    internal var popupActive = false
    internal val trackingTouch get() = activePointer != MotionEvent.INVALID_POINTER_ID

    @Volatile
    private var longPressTriggered = false
    var longPressEnabled = false
    private var longPressJob: Job? = null

    @Volatile
    var longPressFeedbackEnabled = true

    @Volatile
    private var repeatStarted = false
    var repeatEnabled = false
    private var repeatJob: Job? = null

    var swipeEnabled = false
    var swipeRepeatEnabled = false
    var swipeThresholdX = 24f
    var swipeThresholdY = 24f

    private var swipeRepeatTriggered = false
    private var swipeLastX = -1f
    private var swipeLastY = -1f
    private var swipeXUnconsumed = 0f
    private var swipeYUnconsumed = 0f
    private var swipeTotalX = 0
    private var swipeTotalY = 0
    private var gestureConsumed = false

    var doubleTapEnabled = false
    private var lastClickTime = 0L
    private var maybeDoubleTap = false

    internal var onTouchStarted: (() -> Unit)? = null
    internal var onTapConfirmed: ((Float, Float) -> Unit)? = null
    internal var onTapInterrupted: (() -> Unit)? = null
    internal var onTouchFinished: (() -> Unit)? = null

    var onDoubleTapListener: ((View) -> Unit)? = null
    var onRepeatListener: ((View) -> Unit)? = null
    var onGestureListener: OnGestureListener? = null

    var soundEffect: InputFeedbacks.SoundEffect = InputFeedbacks.SoundEffect.Standard

    private val touchSlop: Float = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()

    init {
        // disable system sound effect and haptic feedback
        isSoundEffectsEnabled = false
        isHapticFeedbackEnabled = false
        enforceNonFocusable()
    }

    private fun enforceNonFocusable() {
        // Clickable views on API 26+ may be promoted to FOCUSABLE_AUTO by framework.
        // Keep gesture-only buttons out of focus navigation so hardware/macro keys
        // won't leave any focused/selected visual state on Kawaii bar.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusable = View.NOT_FOCUSABLE
        }
        isFocusable = false
        isFocusableInTouchMode = false
        if (hasFocus()) clearFocus()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (!enabled) cancelGestures()
    }

    override fun onDetachedFromWindow() {
        cancelGestures()
        super.onDetachedFromWindow()
    }

    private fun pointInView(x: Float, y: Float, margin: Float = touchSlop): Boolean =
        x >= -margin && y >= -margin && x < width + margin && y < height + margin

    private fun stopTimers() {
        longPressJob?.cancel()
        longPressJob = null
        repeatJob?.cancel()
        repeatJob = null
    }

    private fun resetState() {
        stopTimers()
        touchMovedOutside = false
        crossedEdge = false
        popupActive = false
        longPressTriggered = false
        repeatStarted = false
        swipeRepeatTriggered = false
        swipeXUnconsumed = 0f
        swipeYUnconsumed = 0f
        swipeTotalX = 0
        swipeTotalY = 0
        gestureConsumed = false
    }

    fun cancelGestures() {
        val active = trackingTouch
        activePointer = MotionEvent.INVALID_POINTER_ID
        isPressed = false
        if (active) dispatchGestureEvent(GestureType.Cancel, swipeLastX, swipeLastY)
        resetState()
        maybeDoubleTap = false
        lastClickTime = 0
        if (active) onTouchFinished?.invoke()
    }

    private fun beginTouch(event: MotionEvent) {
        if (trackingTouch) cancelGestures()
        activePointer = event.getPointerId(0)
        val x = event.x
        val y = event.y
        swipeLastX = x
        swipeLastY = y
        val delayMillis = longPressDelay.toLong()
        drawableHotspotChanged(x, y)
        isPressed = true
        InputFeedbacks.hapticFeedback(this)
        InputFeedbacks.soundEffect(soundEffect)
        onTouchStarted?.invoke()
        dispatchGestureEvent(GestureType.Down, x, y)
        if (longPressEnabled && trackingTouch) {
            longPressJob = lifecycleScope.launch {
                delay(delayMillis)
                if (!trackingTouch || !longPressEnabled || !isEnabled) return@launch
                onTapInterrupted?.invoke()
                if (!trackingTouch) return@launch
                if (longPressFeedbackEnabled) InputFeedbacks.hapticFeedback(this@CustomGestureView, true)
                val handled = performLongClick()
                if (trackingTouch) longPressTriggered = handled
            }
        }
        if (repeatEnabled && trackingTouch) {
            repeatJob = lifecycleScope.launch {
                delay(delayMillis)
                while (isActive && isEnabled && trackingTouch && repeatEnabled && !longPressTriggered) {
                    repeatStarted = true
                    val last = SystemClock.uptimeMillis()
                    onRepeatListener?.invoke(this@CustomGestureView)
                    val remaining = last + RepeatInterval - SystemClock.uptimeMillis()
                    if (remaining > 0) delay(remaining)
                }
            }
        }
    }

    private fun moveTouch(x: Float, y: Float) {
        drawableHotspotChanged(x, y)
        if (!pointInView(x, y)) {
            touchMovedOutside = true
            if (!pointInView(x, y, touchSlop * 2) && !crossedEdge) {
                crossedEdge = true
                onTapInterrupted?.invoke()
            }
            stopTimers()
            if (repeatStarted || !swipeEnabled) isPressed = false
        }
        if (!swipeEnabled || repeatStarted || (longPressTriggered && !popupActive)) return
        val countX = if (popupActive) 0 else consumeSwipe(x, SwipeAxis.X)
        val countY = if (popupActive) 0 else consumeSwipe(y, SwipeAxis.Y)
        if (countX != 0 || countY != 0) onTapInterrupted?.invoke()
        if (!trackingTouch) return
        dispatchGestureEvent(GestureType.Move, x, y, countX, countY)
        swipeLastX = x
        swipeLastY = y
    }

    private fun endTouch(x: Float, y: Float) {
        activePointer = MotionEvent.INVALID_POINTER_ID
        isPressed = false
        stopTimers()
        if (!longPressTriggered && !repeatStarted) InputFeedbacks.hapticFeedback(this, keyUp = true)
        val returned = allowEdgeReturn && !crossedEdge && swipeTotalX == 0 && swipeTotalY == 0
        val canClick = pointInView(x, y) && (!touchMovedOutside || returned) &&
            !longPressTriggered && !repeatStarted && !swipeRepeatTriggered && !gestureConsumed
        dispatchGestureEvent(GestureType.Up, x, y)
        val click = canClick && isEnabled && !gestureConsumed
        resetState()
        try {
            if (!click) {
                maybeDoubleTap = false
            } else if (doubleTapEnabled) {
                val now = SystemClock.uptimeMillis()
                if (maybeDoubleTap && now - lastClickTime <= longPressDelay) {
                    maybeDoubleTap = false
                    onDoubleTapListener?.invoke(this)
                } else {
                    maybeDoubleTap = true
                    performClick()
                }
                lastClickTime = now
            } else {
                onTapConfirmed?.invoke(x, y)
                performClick()
            }
        } finally {
            onTouchFinished?.invoke()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isEnabled) return false
                beginTouch(event)
            }
            MotionEvent.ACTION_MOVE -> if (trackingTouch) {
                val index = event.findPointerIndex(activePointer)
                if (index < 0) cancelGestures() else moveTouch(event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                if (event.getPointerId(index) == activePointer) {
                    if (Build.VERSION.SDK_INT >= 33 && event.flags and MotionEvent.FLAG_CANCELED != 0) {
                        cancelGestures()
                    } else {
                        endTouch(event.getX(index), event.getY(index))
                    }
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    cancelGestures()
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelGestures()
        }
        return true
    }

    private fun dispatchGestureEvent(
        type: GestureType,
        x: Float,
        y: Float,
        countX: Int = 0,
        countY: Int = 0
    ) {
        val event = Event(type, gestureConsumed || longPressTriggered || repeatStarted,
            x, y, countX, countY, swipeTotalX, swipeTotalY)
        val consumed = onGestureListener?.onGesture(this, event) ?: return
        if (consumed && !gestureConsumed) {
            gestureConsumed = true
        }
    }

    private fun consumeSwipe(current: Float, axis: SwipeAxis): Int {
        val unconsumed: Float
        val threshold: Float
        when (axis) {
            SwipeAxis.X -> {
                unconsumed = current - swipeLastX + swipeXUnconsumed
                threshold = swipeThresholdX
            }
            SwipeAxis.Y -> {
                unconsumed = current - swipeLastY + swipeYUnconsumed
                threshold = swipeThresholdY
            }
        }
        val remains: Float = unconsumed % threshold
        val count: Int = (unconsumed / threshold).toInt()
        if (count != 0) {
            if (swipeRepeatEnabled && !swipeRepeatTriggered) {
                swipeRepeatTriggered = true
            }
            if (longPressEnabled && !longPressTriggered) {
                longPressJob?.cancel()
                longPressJob = null
            }
            if (repeatEnabled && !repeatStarted) {
                repeatJob?.cancel()
                repeatJob = null
            }
        }
        when (axis) {
            SwipeAxis.X -> {
                swipeXUnconsumed = remains
                swipeTotalX += count
            }
            SwipeAxis.Y -> {
                swipeYUnconsumed = remains
                swipeTotalY += count
            }
        }
        return count
    }

    override fun setOnLongClickListener(l: OnLongClickListener?) {
        longPressEnabled = l != null
        super.setOnLongClickListener(l)
        enforceNonFocusable()
    }

    override fun setOnClickListener(l: OnClickListener?) {
        super.setOnClickListener(l)
        enforceNonFocusable()
    }

    companion object {
        val longPressDelay by AppPrefs.getInstance().keyboard.longPressDelay
        const val RepeatInterval = 50L
    }
}
