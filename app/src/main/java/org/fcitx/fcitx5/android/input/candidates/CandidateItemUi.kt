/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.provider.Settings
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.graphics.withSave
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import org.fcitx.fcitx5.android.input.font.FontProviders
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import kotlin.math.roundToInt

class CandidateItemUi(
    override val ctx: Context,
    val theme: Theme
) : Ui {

    private val text = view(::AutoScaleTextView) {
        scaleMode = AutoScaleTextView.Mode.Proportional
        isSingleLine = true
        gravity = gravityCenter
        setTextColor(theme.candidateTextColor)
    }

    private val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation
    private var fontGeneration = Long.MIN_VALUE
    private var active = false
    private var candidate = CandidateWord.Empty

    private val cell = CandidateCell()
    override val root: CustomGestureView get() = cell

    fun refreshFonts() {
        val generation = FontProviders.fontGeneration
        if (generation == fontGeneration) return
        fontGeneration = generation
        text.typeface = FontProviders.resolveTypeface("cand_font")
        text.textSize = FontProviders.getFontSize("cand_font", 20f)
        if (candidate.comment.isNotBlank()) renderCandidate()
    }

    fun setActive(active: Boolean) = setActive(active, animate = false)

    /** Animate only explicit selection changes on a holder already bound to this candidate. */
    fun setActive(active: Boolean, animate: Boolean) {
        if (!animate) cell.resetMotion()
        if (this.active == active) return
        this.active = active
        text.foregroundColorOverride = if (active) theme.genericActiveForegroundColor else null
        cell.updateSelection(animate)
    }

    fun updateCandidate(candidate: CandidateWord) {
        cell.resetMotion()
        this.candidate = candidate
        renderCandidate()
    }

    private fun renderCandidate() {
        text.text = buildSpannedString {
            color(theme.candidateTextColor) { append(candidate.text) }
            appendCandidateComment(candidate, ctx, theme.candidateCommentColor)
        }
    }

    private inner class CandidateCell : CustomGestureView(ctx) {
        private val density = resources.displayMetrics.density
        private val horizontalInset = 5f * density
        private val verticalInset = 3f * density
        private val cornerRadius = 6f * density
        private val highlight = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bounds = RectF()
        private val easing = DecelerateInterpolator()
        private var pressAnimation: ValueAnimator? = null
        private var selectionAnimation: ValueAnimator? = null
        private var pressProgress = 0f
        private var pressScale = 1f
        private var selectionInset = 0f

        init {
            // Feedback for long press is handled by BaseInputView.showCandidateActionMenu.
            longPressFeedbackEnabled = false
            add(text, lParams(wrapContent, matchParent) { gravity = gravityCenter })
        }

        private fun motionEnabled(): Boolean = isAttachedToWindow && isShown && isLaidOut &&
            !disableAnimation && if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ValueAnimator.areAnimatorsEnabled()
            } else {
                Settings.Global.getFloat(
                    ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
                ) > 0f
            }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val handled = super.onTouchEvent(event)
            // A swipe cancels the child's press before capturing the outgoing page.
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) resetMotion()
            return handled
        }

        override fun setPressed(pressed: Boolean) {
            val changed = pressed != isPressed
            super.setPressed(pressed)
            if (!changed || !isAttachedToWindow) return

            pressAnimation?.cancel()
            val target = if (pressed) 1f else 0f
            if (!motionEnabled()) {
                pressProgress = target
                pressScale = 1f
                invalidate()
                return
            }
            val from = pressProgress
            if (from == target) return
            pressAnimation = ValueAnimator.ofFloat(from, target).apply {
                duration = if (pressed) 65L else 110L
                interpolator = easing
                addUpdateListener {
                    pressProgress = it.animatedValue as Float
                    pressScale = 1f - 0.03f * pressProgress
                    invalidate()
                }
                doOnEnd { pressAnimation = null }
            }
            pressAnimation?.start()
        }

        fun updateSelection(animate: Boolean) {
            selectionAnimation?.cancel()
            selectionInset = 0f
            // Apply the selected colors immediately for contrast; only ease the pill's edges.
            if (active && animate && motionEnabled()) {
                selectionAnimation = ValueAnimator.ofFloat(2f * density, 0f).apply {
                    duration = 125L
                    interpolator = easing
                    addUpdateListener {
                        selectionInset = it.animatedValue as Float
                        invalidate()
                    }
                    doOnEnd { selectionAnimation = null }
                }
                selectionAnimation?.start()
            }
            invalidate()
        }

        fun resetMotion() {
            if (!isPressed && pressAnimation == null && selectionAnimation == null &&
                pressProgress == 0f && selectionInset == 0f
            ) return
            // Clear the visual pressed state without changing gesture handling or the cell target.
            super.setPressed(false)
            pressAnimation?.cancel()
            selectionAnimation?.cancel()
            pressProgress = 0f
            pressScale = 1f
            selectionInset = 0f
            invalidate()
        }

        override fun onDetachedFromWindow() {
            resetMotion()
            super.onDetachedFromWindow()
        }

        override fun dispatchDraw(canvas: Canvas) {
            if ((!active && pressProgress == 0f) || !text.getRenderedTextBounds(bounds)) {
                super.dispatchDraw(canvas)
                return
            }
            bounds.offset(text.left.toFloat(), text.top.toFloat())
            val centerX = bounds.centerX()
            val centerY = bounds.centerY()
            val xPadding = horizontalInset - selectionInset
            val yPadding = verticalInset - selectionInset / 2f
            bounds.inset(-xPadding, -yPadding)
            bounds.intersect(0f, 0f, width.toFloat(), height.toFloat())
            highlight.color = if (active) theme.genericActiveBackgroundColor else theme.keyPressHighlightColor
            if (!active) highlight.alpha = (Color.alpha(highlight.color) * pressProgress).roundToInt()
            canvas.withSave {
                // Transform drawing only; the cell's layout, touch and accessibility bounds stay put.
                scale(pressScale, pressScale, centerX, centerY)
                drawRoundRect(bounds, cornerRadius, cornerRadius, highlight)
                super.dispatchDraw(canvas)
            }
        }
    }
}
