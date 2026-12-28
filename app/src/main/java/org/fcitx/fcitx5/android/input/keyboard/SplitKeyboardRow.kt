/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.Guideline
import androidx.core.view.updateLayoutParams
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.rightToLeftOf
import splitties.views.dsl.core.add

@SuppressLint("ViewConstructor")
internal class SplitKeyboardRow(
    context: Context,
    row: List<KeyDef>,
    keys: List<KeyView>,
    gap: Float
) : ConstraintLayout(context) {
    private val geometry = SplitRowGeometry(
        FloatArray(row.size) { row[it].appearance.percentWidth },
        row.indices.filter { row[it] is SpaceKey || row[it] is MiniSpaceKey }
    )

    private fun guide(position: Float) = Guideline(context).also {
        it.id = View.generateViewId()
        addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            orientation = LayoutParams.VERTICAL
            guidePercent = position
        })
    }

    private val leftGuide = geometry.splitAfter?.let { guide((1f - gap) / 2f) }
    private val rightGuide = geometry.splitAfter?.let { guide((1f + gap) / 2f) }
    private var currentGap = gap

    init {
        clipChildren = false
        clipToPadding = false
        val widths = geometry.keyWidths(gap)
        val boundary = geometry.splitAfter
        val leftId = leftGuide?.id ?: View.NO_ID
        val rightId = rightGuide?.id ?: View.NO_ID
        keys.forEachIndexed { index, key ->
            add(key, lParams {
                centerVertically()
                matchConstraintPercentWidth = widths[index]
                when {
                    index == 0 -> leftOfParent()
                    index - 1 == boundary -> leftToRight = rightId
                    else -> leftToRightOf(keys[index - 1])
                }
                when {
                    index == keys.lastIndex -> rightOfParent()
                    index == boundary -> rightToLeft = leftId
                    else -> rightToLeftOf(keys[index + 1])
                }
            })
        }
    }

    fun updateGap(gap: Float) {
        if (currentGap == gap) return
        currentGap = gap
        leftGuide?.setGuidelinePercent((1f - gap) / 2f)
        rightGuide?.setGuidelinePercent((1f + gap) / 2f)
        val widths = geometry.keyWidths(gap)
        // Compose-aware keys can have been replaced in their original slots.
        var index = 0
        for (i in 0 until childCount) {
            val key = getChildAt(i) as? KeyView ?: continue
            val width = widths[index++]
            if ((key.layoutParams as LayoutParams).matchConstraintPercentWidth != width) {
                key.updateLayoutParams<LayoutParams> { matchConstraintPercentWidth = width }
            }
        }
    }
}
