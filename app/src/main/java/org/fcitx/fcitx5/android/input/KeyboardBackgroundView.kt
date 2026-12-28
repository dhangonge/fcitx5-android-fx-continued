/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.transition.Transition
import androidx.transition.TransitionListenerAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.KeyView
import org.fcitx.fcitx5.android.utils.BitmapBlurUtil

@SuppressLint("AppCompatCustomView")
internal class KeyboardBackgroundView(context: Context) : ImageView(context) {
    enum class Mask { Keys, KeysOrPanel, Full }

    private val keyBorder by ThemeManager.prefs.keyBorder
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var backgroundImage: Theme.Custom.CustomBackground? = null
    private var loadJob: Job? = null
    private var blurJob: Job? = null
    private var blurRadius = 0f
    private var softwareBlur: Bitmap? = null
    private var hardwareBlur: HardwareBlur? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val clip = Path()
    private var keyboard: View? = null
    private var bar: View? = null
    private var mask = Mask.Keys
    private var moving: Transition? = null
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { refreshMask() }

    init {
        scaleType = ScaleType.CENTER_CROP
    }

    val transitionListener = object : TransitionListenerAdapter() {
        override fun onTransitionStart(transition: Transition) {
            moving = transition
            refreshMask()
        }

        override fun onTransitionEnd(transition: Transition) {
            if (moving === transition) moving = null
            refreshMask()
        }

        override fun onTransitionCancel(transition: Transition) {
            onTransitionEnd(transition)
        }
    }

    fun bindKeyboard(keyboard: View?, bar: View? = null, mask: Mask = Mask.Keys) {
        this.keyboard = keyboard
        this.bar = bar
        this.mask = mask
        refreshMask()
    }

    fun refreshMask() {
        if (blurRadius > 0f) invalidate()
    }

    fun applyTheme(theme: Theme) {
        val bg = (theme as? Theme.Custom)?.backgroundImage
        if (bg != null && bg === backgroundImage && drawable is BitmapDrawable) {
            refreshMask()
            return
        }
        loadJob?.cancel()
        backgroundImage = bg
        if (bg == null) {
            show(theme.backgroundDrawable(keyBorder), 0f)
            return
        }
        show(ColorDrawable(if (keyBorder) theme.backgroundColor else theme.keyboardColor), 0f)
        loadImage(bg)
    }

    private fun loadImage(bg: Theme.Custom.CustomBackground) {
        loadJob = scope.launch {
            val image = withContext(Dispatchers.IO) { bg.toDrawable() } ?: return@launch
            show(image, bg.blurRadius)
        }
    }

    fun setPreviewImage(image: BitmapDrawable, radius: Float) {
        loadJob?.cancel()
        backgroundImage = null
        show(image, radius)
    }

    private fun show(image: Drawable, radius: Float) {
        blurJob?.cancel()
        hardwareBlur = null
        softwareBlur = null
        blurRadius = if (radius > 0f) radius.coerceAtMost(25f) else 0f
        setImageDrawable(image)
        invalidate()
        if (isAttachedToWindow) prepareBlur()
    }

    private fun prepareBlur() {
        viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        if (blurRadius == 0f) return
        if (keyBorder) viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        if (softwareBlur != null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isHardwareAccelerated) return
        blurJob = scope.launch { blurBitmap() }
    }

    // QR exports draw into a software Canvas even on devices that support RenderEffect.
    suspend fun prepareForCapture() {
        loadJob?.join()
        blurJob?.join()
        blurBitmap()
    }

    private suspend fun blurBitmap() {
        val source = (drawable as? BitmapDrawable)?.bitmap ?: return
        val radius = blurRadius
        if (radius == 0f || softwareBlur != null) return
        val blurred = withContext(Dispatchers.Default) { BitmapBlurUtil.blur(source, radius) }
        if ((drawable as? BitmapDrawable)?.bitmap === source && blurRadius == radius) {
            softwareBlur = blurred
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (loadJob?.isCancelled == true && drawable !is BitmapDrawable) {
            backgroundImage?.let { loadImage(it) }
        }
        prepareBlur()
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        loadJob?.cancel()
        blurJob?.cancel()
        hardwareBlur = null
        moving = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (blurRadius == 0f || width == 0 || height == 0) {
            super.onDraw(canvas)
            return
        }
        val gpu = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canvas.isHardwareAccelerated
        val software = softwareBlur
        val image = drawable
        if (image == null || (!gpu && software == null)) {
            super.onDraw(canvas)
            return
        }
        val save = canvas.save()
        if (keyBorder && mask != Mask.Full) {
            super.onDraw(canvas)
            // Sample the actual panel transform through the last frame, regardless of animation scale.
            if (moving != null) postInvalidateOnAnimation()
            clip.rewind()
            keyboard?.let {
                collectTargets(it)
                if (clip.isEmpty && mask == Mask.KeysOrPanel) addTarget(it)
            }
            bar?.let { addTarget(it) }
            canvas.clipPath(clip)
        }
        // Blur once before clipping so rounded keys have sharp edges and share one texture.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && gpu) {
            val blur = hardwareBlur ?: HardwareBlur(blurRadius).also { hardwareBlur = it }
            blur.draw(canvas, width, height) { super.onDraw(it) }
        } else if (software != null) {
            canvas.concat(imageMatrix)
            paint.colorFilter = image.colorFilter
            canvas.drawBitmap(software, null, image.bounds, paint)
        }
        canvas.restoreToCount(save)
    }

    private fun collectTargets(view: View) {
        if (view.visibility != VISIBLE) return
        if (view is KeyView || view.getTag(R.id.blur_mask_clip_radius) is Number) {
            addTarget(view)
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) collectTargets(view.getChildAt(i))
        }
    }

    private fun addTarget(view: View) {
        if (view.visibility != VISIBLE) return
        val key = view as? KeyView
        val x = key?.hMargin ?: 0
        val y = key?.vMargin ?: 0
        val w = view.width - 2 * x
        val h = view.height - 2 * y
        if (w <= 0 || h <= 0) return
        val radius = key?.blurClipRadius(w, h)
            ?: (view.getTag(R.id.blur_mask_clip_radius) as? Number)?.toFloat() ?: 0f
        bounds.set(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
        // Stop at the shared parent. The entire settings preview can itself be scaled.
        var child = view
        while (true) {
            val group = child.parent as? ViewGroup ?: return
            if (!child.matrix.isIdentity) child.matrix.mapRect(bounds)
            bounds.offset(child.left.toFloat(), child.top.toFloat())
            if (group === parent) break
            bounds.offset(-group.scrollX.toFloat(), -group.scrollY.toFloat())
            child = group
        }
        bounds.offset(-left.toFloat(), -top.toFloat())
        val r = (radius * bounds.width() / w).coerceIn(0f, minOf(bounds.width(), bounds.height()) / 2f)
        clip.addRoundRect(bounds, r, r, Path.Direction.CW)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class HardwareBlur(radius: Float) {
        private val node = RenderNode("keyboardBlur").apply {
            setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        }

        inline fun draw(canvas: Canvas, w: Int, h: Int, record: (Canvas) -> Unit) {
            if (node.setPosition(0, 0, w, h) || !node.hasDisplayList()) {
                val recording = node.beginRecording(w, h)
                try {
                    record(recording)
                } finally {
                    node.endRecording()
                }
            }
            canvas.drawRenderNode(node)
        }
    }
}
