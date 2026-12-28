/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.bar.ui.idle.ButtonsBarUi
import org.fcitx.fcitx5.android.input.bar.ui.idle.ClipboardSuggestionUi
import org.fcitx.fcitx5.android.input.bar.ui.idle.InlineSuggestionsUi
import org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow
import org.fcitx.fcitx5.android.input.config.ButtonIconFile
import org.fcitx.fcitx5.android.input.config.ButtonsLayoutConfig
import org.fcitx.fcitx5.android.input.config.ConfigurableButton
import org.fcitx.fcitx5.android.data.theme.IconThemeManager
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.borderlessRippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.after
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import kotlin.math.roundToInt
import kotlin.math.sqrt

class IdleUi(
    override val ctx: Context,
    private val theme: Theme,
    private val popup: PopupComponent,
    private val commonKeyActionListener: CommonKeyActionListener,
    private val buttonsConfig: List<ConfigurableButton> = ButtonsLayoutConfig.default().kawaiiBarButtons,
    private var toolbarToggleConfig: ConfigurableButton = ConfigurableButton("toolbar_toggle"),
    private var hideKeyboardConfig: ConfigurableButton = ConfigurableButton("hide_keyboard")
) : Ui {

    enum class State {
        Empty, Toolbar, Clipboard, NumberRow, InlineSuggestion
    }

    var currentState = State.Empty
        private set

    private val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation

    private var inPrivate = false

    private val translateDirection by lazy {
        if (ctx.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_LTR) 1f else -1f
    }

    private val hasCustomMenuIcon get() = toolbarToggleConfig.icon != null || !toolbarToggleConfig.text.isNullOrEmpty()
    private var hideKeyboardInVoiceInputMode = false
    private val menuButtonRotation
        get() = when {
            inPrivate -> 0f
            currentState == State.Toolbar -> 90f * translateDirection
            else -> -90f * translateDirection
        }

    @DrawableRes
    private val defaultMenuIcon = R.drawable.ic_baseline_expand_more_24
    @DrawableRes
    private val defaultHideKeyboardIcon = R.drawable.ic_baseline_arrow_drop_down_24

    val menuButton = ToolButton(ctx, R.drawable.ic_baseline_expand_more_24, theme).apply {
        iconRotation = menuButtonRotation
        applySystemButtonConfig(this, toolbarToggleConfig, defaultMenuIcon)
    }

    val hideKeyboardButton = ToolButton(ctx, R.drawable.ic_baseline_arrow_drop_down_24, theme).apply {
        applySystemButtonConfig(this, hideKeyboardConfig, defaultHideKeyboardIcon)
    }

    val buttonsUi = ButtonsBarUi(ctx, theme, buttonsConfig)

    val clipboardUi = ClipboardSuggestionUi(ctx, theme)

    val numberRow = NumberRow(ctx, theme).apply {
        visibility = View.GONE
    }

    val inlineSuggestionsBar = InlineSuggestionsUi(ctx)

    private val voiceStatusText: TextView = textView {
        text = "Recording"
        textSize = 14f
        setTextColor(theme.keyTextColor)
        isSingleLine = true
    }

    private val voiceBars = List(12) {
        View(ctx).apply {
            setBackgroundColor(theme.keyTextColor)
            alpha = 0.35f
        }
    }

    private var voiceWavePhase = 0
    private var lastVoiceLevelAt = 0L

    /** Invoked when the user taps the cancel button shown while voice input runs. */
    var onVoiceCancel: (() -> Unit)? = null

    private val voiceCancelButton: TextView = textView {
        text = ctx.getString(R.string.voice_cancel)
        textSize = 13f
        isSingleLine = true
        gravity = gravityCenter
        setPadding(dp(10), 0, dp(10), 0)
        // No fill: the bar is a status line, and a key-coloured block next to the
        // waveform reads as a key that belongs to the keyboard rather than text.
        // The press shows as a ripple plus a dimmed label.
        background = borderlessRippleDrawable(theme.keyPressHighlightColor)
        setTextColor(
            ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
                intArrayOf(theme.keyTextColor.alpha(0.55f), theme.keyTextColor)
            )
        )
        setOnClickListener { view ->
            InputFeedbacks.hapticFeedback(view)
            // Hide right away: the provider still has to wind down, and a status
            // bar that sits there after a cancel reads as "it did not work".
            hideVoiceStatus()
            onVoiceCancel?.invoke()
        }
    }

    private val voiceStatusBar = horizontalLayout {
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        setPadding(dp(8), 0, dp(8), 0)
        add(voiceStatusText, lParams(0, wrapContent, weight = 1f))
        voiceBars.forEach { bar ->
            add(bar, LinearLayout.LayoutParams(dp(3), dp(8)).apply {
                marginStart = dp(3)
            })
        }
        add(voiceCancelButton, LinearLayout.LayoutParams(wrapContent, matchParent).apply {
            marginStart = dp(6)
        })
    }

    private val voiceWaveTicker = object : Runnable {
        override fun run() {
            if (voiceStatusBar.visibility != View.VISIBLE) return
            val hasRecentLevel = System.currentTimeMillis() - lastVoiceLevelAt < 500L
            if (!hasRecentLevel) {
                updateVoiceBars(-1f)
            }
            voiceStatusBar.postDelayed(this, 120L)
        }
    }

    private val motion = ToolbarMotion(buttonsUi.root, menuButton)

    private val content = object : FrameLayout(ctx) {
        // While closing, the strip is still drawing but must no longer accept taps.
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean =
            currentState == State.Empty || super.onInterceptTouchEvent(ev)
    }.apply {
        buttonsUi.root.visibility = View.INVISIBLE
        clipboardUi.root.visibility = View.GONE
        inlineSuggestionsBar.root.visibility = View.GONE
        add(buttonsUi.root, lParams(matchParent, matchParent))
        add(clipboardUi.root, lParams(matchParent, matchParent))
        add(inlineSuggestionsBar.root, lParams(matchParent, matchParent))
    }

    private val idleBody = constraintLayout {
        val size = dp(KawaiiBarComponent.HEIGHT)
        add(menuButton, lParams(size, size) {
            startOfParent()
            centerVertically()
        })
        add(hideKeyboardButton, lParams(size, size) {
            endOfParent()
            centerVertically()
        })
        add(content, lParams(matchConstraints, matchParent) {
            after(menuButton)
            before(hideKeyboardButton)
            centerVertically()
        })
        add(voiceStatusBar, lParams(matchConstraints, matchParent) {
            after(menuButton)
            before(hideKeyboardButton)
            centerVertically()
        })
    }

    override val root = frameLayout {
        add(idleBody, lParams(matchParent, matchParent))
        add(numberRow, lParams(matchParent, matchParent))
    }

    fun clearTransientPressState() {
        menuButton.clearTransientPressState()
        hideKeyboardButton.clearTransientPressState()
        buttonsUi.clearTransientPressState()
    }

    fun privateMode(activate: Boolean = true) {
        if (activate == inPrivate) return
        inPrivate = activate
        updateMenuButtonIcon()
        updateMenuButtonContentDescription()
        motion.setExpanded(currentState == State.Toolbar, menuButtonRotation, animate = false)
    }

    private fun systemSlotFromButtonId(buttonId: String): String? = when (buttonId) {
        "toolbar_toggle" -> "system.toolbar_toggle"
        "hide_keyboard" -> "system.hide_keyboard"
        "voice_input" -> "system.voice_input"
        else -> buttonId.takeIf { it.startsWith("system.") }
    }

    private fun applyIconThemeToSystemButton(button: ToolButton, slotOrButtonId: String): Boolean {
        val slot = systemSlotFromButtonId(slotOrButtonId) ?: return false
        val iconInfo = IconThemeManager.resolveIconDrawableInfo(slot)
        if (iconInfo != null) {
            button.setIconFromDrawable(iconInfo.drawable, tintWithTheme = iconInfo.tintWithTheme)
            return true
        }
        val textValue = IconThemeManager.resolveIcon(slot)
        if (textValue != null) {
            button.setText(textValue)
            return true
        }
        return false
    }

    private fun applyConfiguredSystemButton(button: ToolButton, config: ConfigurableButton): Boolean {
        if (!config.text.isNullOrEmpty()) {
            button.setText(config.text)
            return true
        }
        val icon = config.icon ?: return false
        if (icon.startsWith("file:")) {
            val drawable = ButtonIconFile.loadDrawable(icon) ?: return false
            button.setIconFromDrawable(drawable, tintWithTheme = ButtonIconFile.shouldTintIcon(icon))
            return true
        }
        val resId = ctx.resources.getIdentifier(icon, "drawable", ctx.packageName)
        if (resId != 0) {
            button.setIcon(resId)
            return true
        }
        return false
    }

    private fun applySystemButtonConfig(
        button: ToolButton,
        config: ConfigurableButton,
        @DrawableRes defaultIcon: Int,
        slotOverride: String? = null
    ) {
        val fromConfig = applyConfiguredSystemButton(button, config)
        val fromTheme = if (!fromConfig) applyIconThemeToSystemButton(button, slotOverride ?: config.id) else false
        if (!fromConfig && !fromTheme) {
            button.setIcon(defaultIcon)
        }
        if (!config.label.isNullOrEmpty()) {
            button.contentDescription = config.label
        }
    }

    fun reloadSystemButtonIcons() {
        val toolbarIcon = toolbarToggleConfig.icon
        if (toolbarIcon != null && toolbarIcon.startsWith("file:")) {
            applySystemButtonConfig(menuButton, toolbarToggleConfig, defaultMenuIcon)
        }
        val hideIcon = hideKeyboardConfig.icon
        if (hideIcon != null && hideIcon.startsWith("file:")) {
            refreshHideKeyboardButtonIcon()
        }
    }

    /** Refresh all toolbar and system button icons (called when icon theme changes). */
    fun refreshAllIcons() {
        // Re-apply icon theme to system buttons
        applySystemButtonConfig(menuButton, toolbarToggleConfig, defaultMenuIcon)
        refreshHideKeyboardButtonIcon()
        // Rebind toolbar buttons
        buttonsUi.refreshLayout()
    }

    fun updateSystemButtonConfigs(
        newToolbarToggleConfig: ConfigurableButton,
        newHideKeyboardConfig: ConfigurableButton
    ) {
        toolbarToggleConfig = newToolbarToggleConfig
        hideKeyboardConfig = newHideKeyboardConfig
        applySystemButtonConfig(menuButton, toolbarToggleConfig, defaultMenuIcon)
        refreshHideKeyboardButtonIcon()
        updateMenuButtonIcon()
        updateMenuButtonContentDescription()
    }

    private fun updateMenuButtonIcon() {
        if (inPrivate && !hasCustomMenuIcon) {
            menuButton.setIcon(R.drawable.ic_view_private)
            return
        }
        applySystemButtonConfig(menuButton, toolbarToggleConfig, defaultMenuIcon)
    }

    private fun updateMenuButtonContentDescription() {
        if (!toolbarToggleConfig.label.isNullOrEmpty()) return
        menuButton.contentDescription = when {
            inPrivate -> ctx.getString(R.string.private_mode)
            currentState == State.Toolbar -> ctx.getString(R.string.hide_toolbar)
            else -> ctx.getString(R.string.expand_toolbar)
        }
    }

    private fun refreshHideKeyboardButtonIcon() {
        if (hideKeyboardInVoiceInputMode) {
            val fromTheme = applyIconThemeToSystemButton(hideKeyboardButton, "system.voice_input")
            if (!fromTheme) {
                hideKeyboardButton.setIcon(R.drawable.ic_baseline_keyboard_voice_24)
            }
        } else {
            applySystemButtonConfig(hideKeyboardButton, hideKeyboardConfig, defaultHideKeyboardIcon)
        }
    }

    fun setHideKeyboardIsVoiceInput(isVoiceInput: Boolean, callback: View.OnClickListener) {
        hideKeyboardInVoiceInputMode = isVoiceInput
        if (isVoiceInput) {
            refreshHideKeyboardButtonIcon()
            hideKeyboardButton.contentDescription = ctx.getString(R.string.switch_to_voice_input)
        } else {
            refreshHideKeyboardButtonIcon()
            if (hideKeyboardConfig.label.isNullOrEmpty()) {
                hideKeyboardButton.contentDescription = ctx.getString(R.string.hide_keyboard)
            }
        }
        hideKeyboardButton.setOnClickListener(callback)
    }

    fun showVoiceStatus(label: String = "Recording") {
        voiceStatusText.text = label
        voiceStatusBar.visibility = View.VISIBLE
        content.visibility = View.GONE
        showNumberRow(false, animate = false)
        startVoiceWave()
    }

    fun updateVoiceLevel(rms: Int) {
        if (voiceStatusBar.visibility != View.VISIBLE) return
        lastVoiceLevelAt = System.currentTimeMillis()
        val normalized = sqrt((rms / 3500f).coerceIn(0f, 1f))
        updateVoiceBars(normalized)
    }

    private fun updateVoiceBars(normalized: Float) {
        val animated = normalized < 0f
        val active = if (animated) {
            voiceWavePhase = (voiceWavePhase + 1) % voiceBars.size
            voiceBars.size
        } else {
            (normalized * voiceBars.size).roundToInt().coerceIn(1, voiceBars.size)
        }
        voiceBars.forEachIndexed { index, bar ->
            val waveDistance = kotlin.math.abs(index - voiceWavePhase).let {
                minOf(it, voiceBars.size - it)
            }
            val animatedHeight = ctx.dp(5 + (4 - waveDistance.coerceAtMost(4)) * 4)
            val levelHeight = ctx.dp(5 + ((index % 4) + 1) * 4)
            val targetHeight = when {
                animated -> animatedHeight
                index < active -> levelHeight
                else -> ctx.dp(5)
            }
            bar.layoutParams = bar.layoutParams.apply { this.height = targetHeight }
            bar.alpha = when {
                animated -> if (waveDistance <= 3) 0.9f else 0.3f
                index < active -> 0.95f
                else -> 0.25f
            }
        }
    }

    fun hideVoiceStatus() {
        if (voiceStatusBar.visibility == View.GONE) return
        stopVoiceWave()
        voiceStatusBar.visibility = View.GONE
        content.visibility = View.VISIBLE
        showNumberRow(currentState == State.NumberRow, animate = false)
    }

    private fun startVoiceWave() {
        voiceStatusBar.removeCallbacks(voiceWaveTicker)
        voiceStatusBar.post(voiceWaveTicker)
    }

    private fun stopVoiceWave() {
        voiceStatusBar.removeCallbacks(voiceWaveTicker)
        lastVoiceLevelAt = 0L
    }

    private fun showNumberRow(show: Boolean, animate: Boolean) {
        if (show == (numberRow.visibility == View.VISIBLE)) return
        if (show) {
            numberRow.keyActionListener = commonKeyActionListener.listener
            numberRow.popupActionListener = popup.listener
        } else {
            numberRow.keyActionListener = null
            numberRow.popupActionListener = null
            popup.dismissAll()
        }
        val outgoing = if (show) idleBody else numberRow
        val incoming = if (show) numberRow else idleBody
        outgoing.animate().cancel()
        outgoing.visibility = View.GONE
        incoming.animate().cancel()
        incoming.visibility = View.VISIBLE
        // Keep the hit boxes stationary even on the first key press.
        incoming.alpha = if (animate) 0.35f else 1f
        if (animate) {
            incoming.animate().alpha(1f).setDuration(130L)
                .setInterpolator(PathInterpolator(0.2f, 0f, 0f, 1f))
        }
    }

    fun updateState(state: State, fromUser: Boolean = false) {
        val previous = currentState
        currentState = state
        val animate = fromUser && !disableAnimation && root.isShown && root.isLaidOut &&
            voiceStatusBar.visibility != View.VISIBLE
        val toggle = (previous == State.Toolbar && state == State.Empty) ||
            (previous == State.Empty && state == State.Toolbar)
        if (previous == State.Toolbar) buttonsUi.clearTransientPressState()
        clipboardUi.root.visibility = if (state == State.Clipboard) View.VISIBLE else View.GONE
        inlineSuggestionsBar.root.visibility = if (state == State.InlineSuggestion) View.VISIBLE else View.GONE
        motion.setExpanded(state == State.Toolbar, menuButtonRotation, animate && toggle)
        showNumberRow(state == State.NumberRow && voiceStatusBar.visibility != View.VISIBLE, animate)
        updateMenuButtonContentDescription()
    }
}
