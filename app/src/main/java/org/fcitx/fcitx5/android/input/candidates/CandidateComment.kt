/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.util.TypedValue
import androidx.core.text.color
import androidx.core.text.inSpans
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.input.font.FontProviders

private class CommentSpan(
    private val font: Typeface,
    private val sizePx: Float
) : MetricAffectingSpan() {
    override fun updateMeasureState(textPaint: TextPaint) {
        textPaint.typeface = font
        textPaint.textSize = sizePx
    }

    override fun updateDrawState(textPaint: TextPaint) = updateMeasureState(textPaint)
}

internal fun SpannableStringBuilder.appendCandidateComment(
    candidate: CandidateWord,
    context: Context,
    commentColor: Int
) {
    if (candidate.comment.isBlank()) return
    if (candidate.spaceBetweenComment) append(' ')
    val key = FontProviders.KEY_COMMENT_FONT
    val size = FontProviders.getFontSize(key, FontProviders.DEFAULT_COMMENT_FONT_SIZE)
    val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, context.resources.displayMetrics)
    inSpans(CommentSpan(FontProviders.resolveTypeface(key), px)) {
        color(commentColor) { append(candidate.comment) }
    }
}
