/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.MetricAffectingSpan
import android.util.AttributeSet
import android.view.Gravity
import android.widget.TextView
import androidx.core.graphics.withSave
import org.fcitx.fcitx5.android.input.font.FontProviders
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@SuppressLint("AppCompatCustomView")
class AutoScaleTextView @JvmOverloads constructor(
    context: Context?,
    attributeSet: AttributeSet? = null
) : TextView(context, attributeSet) {

    enum class Mode {
        /**
         * do not scale or ellipse text, overflow when cannot fit width
         */
        None,

        /**
         * only scale in X axis, makes text looks "condensed" or "slim"
         */
        Horizontal,

        /**
         * scale both in X and Y axis, align center vertically
         */
        Proportional
    }

    var scaleMode = Mode.None

    /** Override span colors without replacing (and remeasuring) the styled text. */
    internal var foregroundColorOverride: Int? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    // Keep a cached copy of the source text so that drawTextWithSpans can read
    // CharacterStyle spans without re-allocating a String on every draw.
    private var text: CharSequence = ""
    private var plainText: String = ""

    private var needsMeasureText = true
    private val fontMetrics = Paint.FontMetrics()
    private val textBounds = Rect()
    private var needsMeasureInkBounds = true
    private var inkBounds: Rect? = null

    private var needsCalculateTransform = true
    private var baselineX = 0.0f
    private var baselineY = 0.0f
    private var textScaleX = 1.0f
    private var textScaleY = 1.0f

    companion object {
        fun clearFontCache() {
            FontProviders.clearCache()
        }

        val fontTypefaceMap: MutableMap<String, Typeface?>
            get() = FontProviders.fontTypefaceMap
    }

    fun setFontTypeFace(key: String) {
        fontTypeFaceKey = key
        setTypeface(FontProviders.resolveTypeface(key, typeface))
    }

    /**
     * Internal property for BaseKeyboard to set font key without immediately applying font.
     * Font will be applied in batch by BaseKeyboard.reloadLayout().
     */
    internal var fontKey: String
        get() = fontTypeFaceKey
        set(value) { fontTypeFaceKey = value }

    private var fontTypeFaceKey: String = "font"

    init {
        // Defer font setup to parent view (BaseKeyboard.reloadLayout()) for better performance
        // Font will be set in batch when keyboard layout is loaded/reloaded
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
    }

    override fun setTypeface(tf: Typeface?) {
        if (tf === typeface) return
        super.setTypeface(tf)
        needsMeasureText = true
        needsCalculateTransform = true
        requestLayout()
        invalidate()
    }

    override fun setTextSize(unit: Int, size: Float) {
        super.setTextSize(unit, size)
        needsMeasureText = true
        needsCalculateTransform = true
    }

    override fun setText(charSequence: CharSequence?, bufferType: BufferType) {
        // setText can be called from the super constructor; guard against the
        // shadowed `text` field not yet being initialized by comparing safely.
        if (charSequence == null || charSequence != text) {
            needsMeasureText = true
            needsCalculateTransform = true
            text = charSequence ?: ""
            plainText = text.toString()
            requestLayout()
            invalidate()
        }
    }

    override fun getText(): CharSequence {
        return text
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)
        val width = measureTextBounds().width() + paddingLeft + paddingRight
        val height = ceil(fontMetrics.bottom - fontMetrics.top + paddingTop + paddingBottom).toInt()
        val maxHeight = if (maxHeight >= 0) maxHeight else Int.MAX_VALUE
        val maxWidth = if (maxWidth >= 0) maxWidth else Int.MAX_VALUE
        setMeasuredDimension(
            measure(widthMode, widthSize, min(max(width, minimumWidth), maxWidth)),
            measure(heightMode, heightSize, min(max(height, minimumHeight), maxHeight))
        )
    }

    private fun measure(specMode: Int, specSize: Int, calculatedSize: Int): Int = when (specMode) {
        MeasureSpec.EXACTLY -> specSize
        MeasureSpec.AT_MOST -> min(calculatedSize, specSize)
        else -> calculatedSize
    }

    private fun measureTextBounds(): Rect {
        if (needsMeasureText) {
            val paint = paint
            paint.getFontMetrics(fontMetrics)
            val codePointCount = Character.codePointCount(plainText, 0, plainText.length)
            val styled = text as? Spanned
            if (styled != null && styled.getSpans(0, styled.length, MetricAffectingSpan::class.java).isNotEmpty()) {
                val width = measureStyledText(styled)
                textBounds.set(0, floor(fontMetrics.top).toInt(), ceil(width).toInt(), ceil(fontMetrics.bottom).toInt())
            } else if (codePointCount == 1) {
                // use actual text bounds when there is only one "character",
                // e.g. full-width punctuation
                paint.getTextBounds(plainText, 0, plainText.length, textBounds)
            } else {
                textBounds.set(
                    /* left = */ 0,
                    /* top = */ floor(fontMetrics.top).toInt(),
                    /* right = */ ceil(paint.measureText(plainText)).toInt(),
                    /* bottom = */ ceil(fontMetrics.bottom).toInt()
                )
            }
            needsMeasureText = false
            needsMeasureInkBounds = true
        }
        return textBounds
    }

    /** Bounds of the visible glyphs, in view coordinates, after autoscaling. */
    internal fun getRenderedTextBounds(out: RectF): Boolean {
        if (width <= 0 || height <= 0 || plainText.isEmpty()) return false
        if (needsCalculateTransform) {
            calculateTransform(width, height)
            needsCalculateTransform = false
        }
        val bounds = inkBounds ?: Rect().also { inkBounds = it }
        if (needsMeasureInkBounds) {
            measureInkBounds(bounds)
            needsMeasureInkBounds = false
        }
        if (bounds.isEmpty) return false
        out.set(
            baselineX + bounds.left * textScaleX,
            baselineY + bounds.top * textScaleY,
            baselineX + bounds.right * textScaleX,
            baselineY + bounds.bottom * textScaleY
        )
        return out.intersect(0f, 0f, width.toFloat(), height.toFloat())
    }

    private fun measureInkBounds(out: Rect) {
        val spanned = text as? Spanned
        if (spanned == null) {
            paint.getTextBounds(plainText, 0, plainText.length, out)
            return
        }
        out.setEmpty()
        val runBounds = Rect()
        val runPaint = TextPaint()
        var start = 0
        var x = 0f
        while (start < plainText.length) {
            val end = spanned.nextSpanTransition(start, plainText.length, CharacterStyle::class.java)
            runPaint.set(paint)
            spanned.getSpans(start, end, MetricAffectingSpan::class.java).forEach {
                it.updateMeasureState(runPaint)
            }
            runPaint.getTextBounds(plainText, start, end, runBounds)
            if (!runBounds.isEmpty) {
                out.union(
                    floor(x + runBounds.left).toInt(), runBounds.top,
                    ceil(x + runBounds.right).toInt(), runBounds.bottom
                )
            }
            x += runPaint.measureText(plainText, start, end)
            start = end
        }
    }

    private fun measureStyledText(styled: Spanned): Float {
        // Match the runs drawn by drawTextWithSpans so a smaller annotation frees
        // space for the next candidate and a taller one still fits the bar.
        val runPaint = TextPaint()
        val metrics = Paint.FontMetrics()
        var width = 0f
        var start = 0
        while (start < styled.length) {
            val end = styled.nextSpanTransition(start, styled.length, CharacterStyle::class.java)
            runPaint.set(paint)
            styled.getSpans(start, end, MetricAffectingSpan::class.java).forEach {
                it.updateMeasureState(runPaint)
            }
            width += runPaint.measureText(plainText, start, end)
            runPaint.getFontMetrics(metrics)
            fontMetrics.top = min(fontMetrics.top, metrics.top)
            fontMetrics.bottom = max(fontMetrics.bottom, metrics.bottom)
            start = end
        }
        return width
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (needsCalculateTransform || changed) {
            calculateTransform(right - left, bottom - top)
            needsCalculateTransform = false
        }
    }

    private fun calculateTransform(viewWidth: Int, viewHeight: Int) {
        val contentWidth: Int = viewWidth - paddingLeft - paddingRight
        val contentHeight: Int = viewHeight - paddingTop - paddingBottom
        measureTextBounds()
        val textLeft: Float = textBounds.left.toFloat()
        val textWidth: Float = textBounds.width().toFloat()
        val textTop: Float = fontMetrics.top
        val textHeight: Float = fontMetrics.bottom - fontMetrics.top

        val widthScaleLimit = if (textWidth > 0f && contentWidth > 0) {
            contentWidth / textWidth
        } else {
            1.0f
        }
        val heightScaleLimit = if (textHeight > 0f && contentHeight > 0) {
            contentHeight / textHeight
        } else {
            1.0f
        }
        val shouldScaleByWidth = textWidth > contentWidth
        val shouldScaleByHeight = textHeight > contentHeight

        if (shouldScaleByWidth || (scaleMode == Mode.Proportional && shouldScaleByHeight)) {
            when (scaleMode) {
                Mode.None -> {
                    textScaleX = 1.0f
                    textScaleY = 1.0f
                }
                Mode.Horizontal -> {
                    textScaleX = widthScaleLimit
                    textScaleY = 1.0f
                }
                Mode.Proportional -> {
                    val textScale = min(1.0f, min(widthScaleLimit, heightScaleLimit))
                    textScaleX = textScale
                    textScaleY = textScale
                }
            }
        } else {
            textScaleX = 1.0f
            textScaleY = 1.0f
        }
        baselineX = calculateBaselineX(paddingLeft, contentWidth, textLeft, textWidth, textScaleX)
        baselineY = calculateBaselineY(paddingTop, contentHeight, textTop, textHeight, textScaleY)
    }

    private fun calculateBaselineX(
        contentLeft: Int,
        contentWidth: Int,
        textLeft: Float,
        textWidth: Float,
        scaleX: Float
    ): Float {
        val scaledTextLeft = textLeft * scaleX
        val scaledTextWidth = textWidth * scaleX
        val horizontalGravity =
            Gravity.getAbsoluteGravity(gravity, layoutDirection) and Gravity.HORIZONTAL_GRAVITY_MASK
        val targetLeft: Float = @SuppressLint("RtlHardcoded") when (horizontalGravity) {
            Gravity.LEFT -> contentLeft.toFloat()
            Gravity.RIGHT -> contentLeft + contentWidth - scaledTextWidth
            else -> contentLeft + (contentWidth - scaledTextWidth) / 2.0f
        }
        return targetLeft - scaledTextLeft
    }

    private fun calculateBaselineY(
        contentTop: Int,
        contentHeight: Int,
        textTop: Float,
        textHeight: Float,
        scaleY: Float
    ): Float {
        val scaledTextTop = textTop * scaleY
        val scaledTextHeight = textHeight * scaleY
        val verticalGravity = gravity and Gravity.VERTICAL_GRAVITY_MASK
        val targetTop: Float = when (verticalGravity) {
            Gravity.TOP -> contentTop.toFloat()
            Gravity.BOTTOM -> contentTop + contentHeight - scaledTextHeight
            else -> contentTop + (contentHeight - scaledTextHeight) / 2.0f
        }
        return targetTop - scaledTextTop
    }

    override fun onDraw(canvas: Canvas) {
        if (needsCalculateTransform) {
            calculateTransform(width, height)
            needsCalculateTransform = false
        }
        val paint = paint
        paint.color = foregroundColorOverride ?: currentTextColor
        canvas.withSave {
            translate(scrollX.toFloat(), scrollY.toFloat())
            translate(baselineX, baselineY)
            scale(textScaleX, textScaleY)
            drawTextWithSpans(canvas, paint)
        }
    }

    private fun drawTextWithSpans(canvas: Canvas, paint: Paint) {
        val spanned = text as? Spanned
        if (spanned == null) {
            canvas.drawText(plainText, 0f, 0f, paint)
            return
        }
        val length = plainText.length
        var start = 0
        var x = 0f
        while (start < length) {
            val end = spanned.nextSpanTransition(start, length, CharacterStyle::class.java)
            val runPaint = TextPaint(paint)
            spanned.getSpans(start, end, CharacterStyle::class.java).forEach {
                it.updateDrawState(runPaint)
            }
            foregroundColorOverride?.let { runPaint.color = it }
            canvas.drawText(plainText, start, end, x, 0f, runPaint)
            x += runPaint.measureText(plainText, start, end)
            start = end
        }
    }

    override fun getBaseline(): Int {
        return paddingTop + baselineY.roundToInt()
    }
}
