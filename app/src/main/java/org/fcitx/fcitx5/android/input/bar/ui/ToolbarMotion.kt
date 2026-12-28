/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui

import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.view.animation.PathInterpolator
import splitties.dimensions.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Keep the chevron and the strip on one timeline, including when a tap reverses it. */
internal class ToolbarMotion(private val strip: View, private val menu: ToolButton) {
    private val clip = Rect()
    private val distance = strip.dp(14).toFloat()
    private var progress = 0f
    private var animation: ValueAnimator? = null

    fun setExpanded(expanded: Boolean, rotation: Float, animate: Boolean) {
        animation?.cancel()
        animation = null
        val target = if (expanded) 1f else 0f
        val initial = progress
        val fromRotation = menu.iconRotation
        if (!animate || initial == target) {
            applyProgress(target)
            menu.iconRotation = rotation
            return
        }
        animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ((if (expanded) 205 else 165) * abs(target - initial)).roundToInt()
                .coerceAtLeast(75).toLong()
            interpolator = if (expanded) openCurve else closeCurve
            addUpdateListener {
                val t = it.animatedFraction
                applyProgress(initial + (target - initial) * t)
                menu.iconRotation = fromRotation + (rotation - fromRotation) * t
            }
            start()
        }
    }

    private fun applyProgress(value: Float) {
        progress = value
        strip.visibility = if (value == 0f) View.INVISIBLE else View.VISIBLE
        strip.alpha = value
        val rtl = strip.layoutDirection == View.LAYOUT_DIRECTION_RTL
        strip.translationX = distance * (1f - value) * if (rtl) 1f else -1f
        if (value == 0f || value == 1f) {
            strip.clipBounds = null
        } else {
            val inset = (strip.width * (1f - value) * 0.72f).roundToInt()
            clip.set(if (rtl) inset else 0, 0, if (rtl) strip.width else strip.width - inset, strip.height)
            strip.clipBounds = clip
        }
    }

    private companion object {
        val openCurve = PathInterpolator(0.18f, 0.8f, 0.24f, 1f)
        val closeCurve = PathInterpolator(0.36f, 0f, 0.32f, 1f)
    }
}
