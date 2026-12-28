/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.FrameLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.NavbarBackground
import org.fcitx.fcitx5.android.input.KeyboardBackgroundView
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.ui.main.settings.preview.PreviewInputMethodEntry
import org.fcitx.fcitx5.android.utils.navbarFrameHeight
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalMargin
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.view

internal fun themePreviewScale(
    keyboardWidth: Int,
    keyboardHeight: Int,
    availableWidth: Int,
    availableHeight: Int,
    fixedHeight: Int
): Float {
    if (availableWidth <= 0 || availableHeight <= 0 || keyboardWidth <= 0 || keyboardHeight <= 0) return 1f
    // Only the key rows scale. The bar, padding and navigation area keep their size on rotation.
    val heightScale = (availableHeight * 0.36f - fixedHeight) / keyboardHeight
    return minOf(availableWidth.toFloat() / keyboardWidth, heightScale.coerceIn(0.35f, 1f))
}

class KeyboardPreviewUi(override val ctx: Context, val theme: Theme) : Ui {

    var intrinsicWidth: Int = -1
        private set

    var intrinsicHeight: Int = -1
        private set

    private val keyboardPrefs = AppPrefs.getInstance().keyboard
    private val keyboardHeightPercent by keyboardPrefs.keyboardHeightPercent
    private val keyboardHeightPercentLandscape by keyboardPrefs.keyboardHeightPercentLandscape
    private val keyboardSidePadding by keyboardPrefs.keyboardSidePadding
    private val keyboardSidePaddingLandscape by keyboardPrefs.keyboardSidePaddingLandscape
    private val keyboardBottomPadding by keyboardPrefs.keyboardBottomPadding
    private val keyboardBottomPaddingLandscape by keyboardPrefs.keyboardBottomPaddingLandscape

    private val keyboardSidePaddingPx: Int
        get() {
            val value = when (ctx.resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardSidePaddingLandscape
                else -> keyboardSidePadding
            }
            return ctx.dp(value)
        }

    private val keyboardBottomPaddingPx: Int
        get() {
            val value = when (ctx.resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardBottomPaddingLandscape
                else -> keyboardBottomPadding
            }
            return ctx.dp(value)
        }

    private val navbarBackground = ThemeManager.prefs.navbarBackground
    private val keyBorder by ThemeManager.prefs.keyBorder

    private val navbarBkgChangeListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        recalculateSize()
    }

    private val keyboardBackground = KeyboardBackgroundView(ctx)

    private val barHeight = ctx.dp(40)
    private val fakeKawaiiBar = view(::View)

    private var keyboardWidth = -1
    private var keyboardHeight = -1
    private var sizeScale = 1f
    private var editorHeight = 0
    private var editorWidth = 0
    private lateinit var fakeKeyboardWindow: TextKeyboard
    private var currentTheme: Theme? = null
    private var isUpdatingTheme = false

    private val fakeInputView = constraintLayout {
        add(keyboardBackground, lParams(matchConstraints, matchConstraints) {
            topOfParent()
            bottomOfParent()
            startOfParent()
            endOfParent()
        })
        add(fakeKawaiiBar, lParams(matchConstraints, dp(40)) {
            topOfParent()
            centerHorizontally()
        })
    }

    override val root = object : FrameLayout(ctx) {
        init {
            add(fakeInputView, lParams())
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            recalculateSize()
            onSizeMeasured?.invoke(intrinsicWidth, intrinsicHeight)
            navbarBackground.registerOnChangeListener(navbarBkgChangeListener)
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            recalculateSize()
        }

        override fun onDetachedFromWindow() {
            navbarBackground.unregisterOnChangeListener(navbarBkgChangeListener)
            super.onDetachedFromWindow()
        }
    }

    var onSizeMeasured: ((Int, Int) -> Unit)? = null

    private fun keyboardWindowAspectRatio(): Pair<Int, Int> {
        val resources = ctx.resources
        val displayMetrics = resources.displayMetrics
        val w = displayMetrics.widthPixels
        val h = displayMetrics.heightPixels
        val hPercent = when (resources.configuration.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> keyboardHeightPercentLandscape
            else -> keyboardHeightPercent
        }
        return w to (h * hPercent / 100)
    }

    init {
        val (w, h) = keyboardWindowAspectRatio()
        keyboardWidth = w
        keyboardHeight = h
        setTheme(theme)
        // Apply initial size scale
        recalculateSize()
    }

    internal fun bindEditorSize(container: View, toolbar: View, supplement: View? = null) {
        fun update() {
            val width = container.width
            val height = container.height - toolbar.height - (supplement?.height ?: 0)
            if (height <= 0 || width <= 0 || (editorHeight == height && editorWidth == width)) return
            editorHeight = height
            editorWidth = width
            recalculateSize()
        }
        val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update() }
        container.addOnLayoutChangeListener(listener)
        toolbar.addOnLayoutChangeListener(listener)
        supplement?.addOnLayoutChangeListener(listener)
        update()
    }

    private fun recalculateSize() {
        val (baseW, baseH) = keyboardWindowAspectRatio()
        val fixedHeight = barHeight + keyboardBottomPaddingPx + previewNavigationHeight()
        val scale = themePreviewScale(baseW, baseH, editorWidth, editorHeight, fixedHeight)
        keyboardWidth = (baseW * scale).toInt().coerceAtLeast(1)
        keyboardHeight = (baseH * scale).toInt().coerceAtLeast(1)
        fakeKeyboardWindow.updateLayoutParams<ConstraintLayout.LayoutParams> {
            height = keyboardHeight
            horizontalMargin = keyboardSidePaddingPx
        }
        intrinsicWidth = keyboardWidth
        intrinsicHeight = fixedHeight + keyboardHeight
        fakeInputView.updateLayoutParams<FrameLayout.LayoutParams> {
            width = intrinsicWidth
            height = intrinsicHeight
        }
        if (sizeScale != scale) {
            sizeScale = scale
            fakeKeyboardWindow.setTextScale(scale)
        }
        keyboardBackground.refreshMask()
    }

    private fun previewNavigationHeight(): Int {
        if (navbarBackground.getValue() != NavbarBackground.Full) return 0
        val insets = ViewCompat.getRootWindowInsets(root) ?: return 0
        val bars = WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.mandatorySystemGestures()
        // Use the IME navigation height even when the activity only gets a gesture inset.
        return if (insets.getInsets(bars).bottom > 0) ctx.navbarFrameHeight() else 0
    }

    fun setBackgroundWithBlur(drawable: BitmapDrawable, blurRadius: Float) {
        keyboardBackground.setPreviewImage(drawable, blurRadius)
    }

    fun setTheme(theme: Theme, background: BitmapDrawable? = null, blurRadius: Float = 0f) {
        if (background != null) keyboardBackground.setPreviewImage(background, blurRadius)
        if (isUpdatingTheme) return
        val sameTheme = currentTheme == theme
        if (background == null) keyboardBackground.applyTheme(theme)

        // First-time setup: create new keyboard view
        if (!this::fakeKeyboardWindow.isInitialized) {
            isUpdatingTheme = true
            // The preview keyboard owns its layout state, so its preview IME never reaches the
            // real keyboard. Pass it at construction time to build the right layout at once.
            val previewIme = PreviewInputMethodEntry.create()
            fakeKeyboardWindow = TextKeyboard(ctx, theme, previewIme, isPreview = true)
            keyboardBackground.bindKeyboard(fakeKeyboardWindow, fakeKawaiiBar)
            currentTheme = theme

            // Match KawaiiBar behavior: use barColor for Builtin themes without border
            fakeKawaiiBar.backgroundColor = if (keyBorder) Color.TRANSPARENT else theme.barColor

            fakeInputView.apply {
                add(fakeKeyboardWindow, lParams(matchConstraints, keyboardHeight) {
                    below(fakeKawaiiBar)
                    centerHorizontally(keyboardSidePaddingPx)
                })
            }

            fakeKeyboardWindow.post {
                fakeKeyboardWindow.onAttach()
                fakeKeyboardWindow.onInputMethodUpdate(previewIme)
                fakeKeyboardWindow.setTextScale(sizeScale)
                fakeKeyboardWindow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    keyboardBackground.refreshMask()
                }
                fakeKeyboardWindow.requestLayout()
                fakeKeyboardWindow.invalidate()
                keyboardBackground.refreshMask()
                isUpdatingTheme = false
            }
        } else {
            // Update KawaiiBar background color
            fakeKawaiiBar.backgroundColor = if (keyBorder) Color.TRANSPARENT else theme.barColor

            fakeKeyboardWindow.post {
                try {
                    isUpdatingTheme = true
                    if (sameTheme) {
                        // Config changed: rebuild layout
                        // refreshStyle() reads latest config from ThemeManager.prefs.
                        // The keyboard still holds its own preview IME, so the rebuilt layout
                        // stays the previewed one without touching global state.
                        fakeKeyboardWindow.refreshStyle()
                    } else {
                        // Theme changed: update colors without rebuilding
                        currentTheme = theme
                        fakeKeyboardWindow.updateTheme(theme)
                    }
                    keyboardBackground.refreshMask()
                } finally {
                    isUpdatingTheme = false
                }
            }
        }
    }
}
