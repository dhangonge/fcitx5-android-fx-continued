/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.candidates.horizontal.CandidatePageMotion.DragRange
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign

/**
 * [onCommit] returns whether the move was accepted. Call [onPageChanged] after its adapter update
 * (synchronously or later); use [cancel] instead for unrelated changes. [preview] may return an
 * already rendered local row covering the RecyclerView bounds (including padding); return null
 * if it is not known yet. Treat that bitmap as read-only; the listener never recycles it.
 */
internal class CandidateSwipeListener(
    private val enabled: () -> Boolean,
    private val canSwipe: (forward: Boolean) -> Boolean,
    private val onCommit: (forward: Boolean) -> Boolean,
    private val onPageTimeout: () -> Unit,
    private val preview: (forward: Boolean) -> Bitmap? = { null }
) : RecyclerView.SimpleOnItemTouchListener() {
    private enum class Phase { Idle, Tracking, Dragging, AwaitingPage, Returning, Arriving }
    private data class Neighbor(val range: DragRange, val bitmap: Bitmap? = null)

    private var phase = Phase.Idle
    private var host: RecyclerView? = null
    private var parentInterceptBlocked = false
    private var velocityTracker: VelocityTracker? = null
    private lateinit var configuration: ViewConfiguration
    private var pointer = MotionEvent.INVALID_POINTER_ID
    private var startX = 0f
    private var startY = 0f
    private var rtl = false

    private var forwardNeighbor: Neighbor? = null
    private var backwardNeighbor: Neighbor? = null
    private var neighbor: Neighbor? = null
    private var incomingSide = 0f
    private var offset = 0f
    private val bounds = Rect()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var capturing = false
    private var outgoing: Bitmap? = null

    private var durationScale = 0f
    private var spring: CandidatePageMotion.Spring? = null
    private var springStart = 0L
    private var releaseTime = 0L
    private var releaseVelocity = 0f
    private var pageObserver: ViewTreeObserver? = null

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = cancel()
    }
    private val layoutListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        if (v.width != bounds.width() || v.height != bounds.height() ||
            (v.layoutDirection == View.LAYOUT_DIRECTION_RTL) != rtl
        ) cancel()
    }
    private val pageTimeout = Runnable {
        onPageTimeout()
        val rv = host
        if (rv == null || pageObserver != null || rv.hasPendingAdapterUpdates()) {
            cancel()
        } else {
            outgoing = null
            startSpring(rv, Phase.Returning, 0f, 0f)
        }
    }
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val rv = host
        if (phase == Phase.AwaitingPage && rv != null && !rv.hasPendingAdapterUpdates() &&
            !rv.isLayoutRequested
        ) {
            stopWaitingForPage(rv)
            neighbor = null
            if (outgoing == null) {
                cancel()
            } else {
                // A remote response may be late; don't replay a stale fling when it arrives.
                val vx = if (SystemClock.uptimeMillis() - releaseTime < 80) releaseVelocity else 0f
                startSpring(rv, Phase.Arriving, -incomingSide * bounds.width(), vx)
            }
        }
        true
    }
    private val frame = Choreographer.FrameCallback(::stepSpring)

    fun cancel() {
        val rv = host ?: return
        if (phase == Phase.AwaitingPage) onPageTimeout()
        val wasMoving = phase != Phase.Tracking
        phase = Phase.Idle
        stopTracking(rv)
        stopWaitingForPage(rv)
        if (spring != null) Choreographer.getInstance().removeFrameCallback(frame)
        spring = null
        offset = 0f
        outgoing = null
        neighbor = null
        rv.removeOnAttachStateChangeListener(attachListener)
        rv.removeOnLayoutChangeListener(layoutListener)
        host = null
        if (wasMoving) rv.invalidate()
    }

    fun onPageChanged() {
        val rv = host ?: return
        if (phase != Phase.AwaitingPage) {
            cancel()
            return
        }
        if (pageObserver != null) return
        rv.viewTreeObserver.let {
            pageObserver = it
            it.addOnPreDrawListener(preDraw)
        }
        rv.postInvalidateOnAnimation()
    }

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            if (phase == Phase.AwaitingPage) return true
            // Once the residual motion fits inside touch slop, let a new tap or swipe
            // take over instead of locking input for the entire spring tail.
            if (phase == Phase.Arriving && abs(offset + incomingSide * bounds.width()) >
                configuration.scaledTouchSlop
            ) return true
            cancel()
            if (canTrack(rv)) beginTracking(rv, e)
            return false
        }
        if (phase != Phase.Tracking || host !== rv) return false
        if (e.actionMasked != MotionEvent.ACTION_MOVE || !canTrack(rv) || e.pointerCount != 1) {
            cancel()
            return false
        }
        val index = e.findPointerIndex(pointer)
        if (index < 0) {
            cancel()
            return false
        }
        velocityTracker?.addMovement(e)
        val dx = e.getX(index) - startX
        val dy = e.getY(index) - startY
        val slop = configuration.scaledTouchSlop
        if (abs(dx) >= slop && CandidatePageMotion.isHorizontal(dx, dy)) {
            phase = Phase.Dragging
            durationScale = animatorScale(rv)
            rv.parent?.requestDisallowInterceptTouchEvent(true)
            parentInterceptBlocked = true
            updateDrag(rv, dx)
            return true
        }
        if (abs(dy) >= slop) cancel()
        return false
    }

    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
        if (phase != Phase.Dragging || host !== rv) return
        if (!canTrack(rv)) {
            cancel()
            return
        }
        val index = e.findPointerIndex(pointer)
        if (e.pointerCount != 1 || index < 0 ||
            (e.actionMasked != MotionEvent.ACTION_MOVE && e.actionMasked != MotionEvent.ACTION_UP)
        ) {
            stopTracking(rv)
            startSpring(rv, Phase.Returning, 0f, 0f)
            return
        }
        val dx = e.getX(index) - startX
        updateDrag(rv, dx)
        val tracker = velocityTracker ?: return
        tracker.addMovement(e)
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            tracker.computeCurrentVelocity(1000, configuration.scaledMaximumFlingVelocity.toFloat())
            val vx = tracker.getXVelocity(pointer)
            val vy = tracker.getYVelocity(pointer)
            stopTracking(rv)
            finishDrag(rv, dx, vx, vy)
        }
    }

    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept && phase == Phase.Tracking) cancel()
    }

    private fun canTrack(rv: RecyclerView) = enabled() && rv.isAttachedToWindow &&
        rv.width > 0 && rv.height > 0 && !rv.hasPendingAdapterUpdates()

    private fun beginTracking(rv: RecyclerView, event: MotionEvent) {
        host = rv
        phase = Phase.Tracking
        startX = event.x
        startY = event.y
        pointer = event.getPointerId(0)
        configuration = ViewConfiguration.get(rv.context)
        rtl = rv.layoutDirection == View.LAYOUT_DIRECTION_RTL
        bounds.set(0, 0, rv.width, rv.height)
        velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
        rv.addOnAttachStateChangeListener(attachListener)
        rv.addOnLayoutChangeListener(layoutListener)
    }

    private fun stopTracking(rv: RecyclerView) {
        velocityTracker?.recycle()
        velocityTracker = null
        pointer = MotionEvent.INVALID_POINTER_ID
        forwardNeighbor = null
        backwardNeighbor = null
        if (parentInterceptBlocked) {
            parentInterceptBlocked = false
            rv.parent?.requestDisallowInterceptTouchEvent(false)
        }
    }

    private fun stopWaitingForPage(rv: RecyclerView) {
        rv.removeCallbacks(pageTimeout)
        pageObserver?.let { if (it.isAlive) it.removeOnPreDrawListener(preDraw) }
        pageObserver = null
    }

    private fun resolveNeighbor(forward: Boolean): Neighbor {
        val cached = if (forward) forwardNeighbor else backwardNeighbor
        if (cached != null) return cached
        val next = if (!canSwipe(forward)) {
            Neighbor(DragRange.Edge)
        } else {
            val bitmap = if (durationScale > 0f) preview(forward)?.takeUnless { it.isRecycled } else null
            Neighbor(if (bitmap == null) DragRange.Unknown else DragRange.Neighbor, bitmap)
        }
        if (forward) forwardNeighbor = next else backwardNeighbor = next
        return next
    }

    private fun pastSlop(dx: Float) = sign(dx) * max(0f, abs(dx) - configuration.scaledTouchSlop)

    private fun updateDrag(rv: RecyclerView, dx: Float) {
        if (durationScale <= 0f) return
        val travel = pastSlop(dx)
        if (travel == 0f) {
            offset = 0f
            neighbor = null
        } else {
            val next = resolveNeighbor(CandidatePageMotion.forward(travel, rtl))
            neighbor = next
            incomingSide = -sign(travel)
            offset = CandidatePageMotion.dragOffset(travel, bounds.width(), next.range)
        }
        rv.postInvalidateOnAnimation()
    }

    private fun finishDrag(rv: RecyclerView, dx: Float, vx: Float, vy: Float) {
        val width = bounds.width()
        val travel = pastSlop(dx)
        val visualVelocity = neighbor?.let { CandidatePageMotion.dragVelocity(travel, vx, width, it.range) } ?: 0f
        val forward = CandidatePageMotion.forward(dx, rtl)
        if (!CandidatePageMotion.shouldCommit(
                dx, vx, vy, width, rv.resources.displayMetrics.density, configuration.scaledTouchSlop,
                configuration.scaledMinimumFlingVelocity
            ) || !canSwipe(forward)
        ) {
            startSpring(rv, Phase.Returning, 0f, visualVelocity)
            return
        }

        // Capture before onCommit can rebind or recycle the outgoing holders.
        if (durationScale > 0f) outgoing = capture(rv)
        incomingSide = -sign(dx)
        releaseVelocity = visualVelocity
        releaseTime = SystemClock.uptimeMillis()
        phase = Phase.AwaitingPage
        rv.postDelayed(pageTimeout, 750)
        if (!onCommit(forward) && phase == Phase.AwaitingPage) {
            outgoing = null
            stopWaitingForPage(rv)
            startSpring(rv, Phase.Returning, 0f, visualVelocity)
        }
    }

    private fun capture(rv: RecyclerView): Bitmap? {
        capturing = true
        return try {
            Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888).apply {
                rv.draw(Canvas(this))
            }
        } catch (_: IllegalArgumentException) {
            // E.g. a child backed by a hardware bitmap cannot draw into a software canvas.
            null
        } finally {
            capturing = false
        }
    }

    private fun startSpring(rv: RecyclerView, next: Phase, target: Float, vx: Float) {
        durationScale = animatorScale(rv)
        if (durationScale <= 0f || offset == target) {
            cancel()
            return
        }
        phase = next
        val maximum = bounds.width() * 8f
        spring = CandidatePageMotion.Spring(offset, target, (vx * durationScale).coerceIn(-maximum, maximum))
        springStart = System.nanoTime()
        Choreographer.getInstance().postFrameCallback(frame)
        rv.postInvalidateOnAnimation()
    }

    private fun stepSpring(frameTimeNanos: Long) {
        val rv = host ?: return
        val motion = spring ?: return
        val seconds = (frameTimeNanos - springStart).coerceAtLeast(0L) / (durationScale * 1e9)
        val x = motion.offset(seconds)
        if (motion.isAtRest(seconds, x) || seconds >= 0.65) {
            cancel()
            return
        }
        val width = bounds.width().toFloat()
        // A fast reversal must never pull a preview through the opposite edge.
        offset = if (incomingSide < 0f) x.coerceIn(0f, width) else x.coerceIn(-width, 0f)
        rv.invalidate()
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun animatorScale(rv: RecyclerView): Float {
        if (AppPrefs.getInstance().advanced.disableAnimation.getValue()) return 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) return 0f
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ValueAnimator.getDurationScale()
        } else {
            Settings.Global.getFloat(rv.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }

    /** Draw the planes in the RV's own viewport without moving the view or modifying its holders. */
    fun draw(rv: RecyclerView, canvas: Canvas, drawCurrent: () -> Unit) {
        if (host !== rv || capturing || (offset == 0f && phase != Phase.Arriving) ||
            (phase == Phase.AwaitingPage && outgoing == null)
        ) {
            drawCurrent()
            return
        }
        val outer = canvas.save()
        try {
            canvas.clipRect(bounds)
            val incomingX = offset + incomingSide * bounds.width()
            val old = outgoing
            if (old != null) drawBitmap(canvas, old, offset)
            if (phase == Phase.Arriving || old == null) {
                val liveX = if (phase == Phase.Arriving) incomingX else offset
                val live = canvas.save()
                try {
                    canvas.translate(liveX, 0f)
                    canvas.clipRect(bounds)
                    drawCurrent()
                } finally {
                    canvas.restoreToCount(live)
                }
            }
            neighbor?.bitmap?.let { drawBitmap(canvas, it, incomingX) }
        } finally {
            canvas.restoreToCount(outer)
        }
    }

    private fun drawBitmap(canvas: Canvas, bitmap: Bitmap, x: Float) {
        if (bitmap.isRecycled) return
        val checkpoint = canvas.save()
        canvas.translate(x, 0f)
        canvas.drawBitmap(bitmap, null, bounds, bitmapPaint)
        canvas.restoreToCount(checkpoint)
    }
}
