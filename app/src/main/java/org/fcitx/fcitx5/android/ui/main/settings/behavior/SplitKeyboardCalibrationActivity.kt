/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.MenuItem
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updateLayoutParams
import androidx.activity.enableEdgeToEdge
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.prefs.SplitCalibration
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.KeyboardBackgroundView
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.ui.main.settings.preview.PreviewInputMethodEntry
import org.fcitx.fcitx5.android.utils.DeviceInfoCollector
import org.fcitx.fcitx5.android.utils.DeviceType
import splitties.dimensions.dp
import org.fcitx.fcitx5.android.ui.main.settings.design.SettingsTheme
import org.fcitx.fcitx5.android.ui.main.settings.design.bindSettingsToolbar
import org.fcitx.fcitx5.android.ui.main.settings.design.settingsColor
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import splitties.views.backgroundColor

/**
 * Split keyboard calibration activity.
 *
 * Features:
 * 1. Real TextKeyboard preview for split effect
 * 2. Real-time threshold and gap adjustment
 * 3. Automatic recommended values
 * 4. Support for foldable devices with multiple DPI
 */
class SplitKeyboardCalibrationActivity : AppCompatActivity() {
    private val previewIme = PreviewInputMethodEntry.create()

    private lateinit var toolbar: MaterialToolbar
    private lateinit var previewKeyboardContainer: FrameLayout
    private var previewKeyboard: TextKeyboard? = null
    private val previewBackground by lazy { KeyboardBackgroundView(this) }

    private lateinit var thresholdSeekBar: SeekBar
    private lateinit var gapSeekBar: SeekBar
    private lateinit var thresholdValueText: TextView
    private lateinit var gapValueText: TextView
    private lateinit var deviceInfoText: TextView

    private val splitState by lazy { SplitKeyboardStateManager(this) }
    private val keyboardPrefs by lazy { AppPrefs.getInstance().keyboard }
    private var currentThreshold = DEFAULT_THRESHOLD
    private var currentGap = DEFAULT_GAP
    private var deviceInfo: DeviceInfoCollector.DeviceInfo? = null

    private val onKeyboardSizeChangeListener = ManagedPreferenceProvider.OnChangeListener { key ->
        when (key) {
            keyboardPrefs.keyboardHeightPercent.key,
            keyboardPrefs.keyboardHeightPercentLandscape.key,
            keyboardPrefs.keyboardSidePadding.key,
            keyboardPrefs.keyboardSidePaddingLandscape.key,
            keyboardPrefs.splitKeyboardUseLandscapeLayout.key,
            keyboardPrefs.splitKeyboardEnabled.key -> scheduleSplitRefresh()
        }
    }

    companion object {
        private const val DEFAULT_THRESHOLD = 470
        private const val DEFAULT_GAP = 20
        private const val THRESHOLD_MIN = 300
        private const val THRESHOLD_MAX = 700
        private const val GAP_MIN = 5
        private const val GAP_MAX = 60
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsTheme.applyDynamicColors(this)
        enableEdgeToEdge()
        currentThreshold = splitState.thresholdDp.coerceIn(THRESHOLD_MIN, THRESHOLD_MAX)
        currentGap = splitState.gapPercent
        setContentView(createContent())
        supportActionBar?.setTitle(R.string.split_keyboard_calibration_title)
        deviceInfo = DeviceInfoCollector.collect(this)
        updatePreview()
        keyboardPrefs.registerOnChangeListener(onKeyboardSizeChangeListener)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            finish()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onPause() {
        saveCalibration()
        super.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        previewKeyboard?.onDetach()
        previewKeyboard = null
        previewBackground.bindKeyboard(null)
        keyboardPrefs.unregisterOnChangeListener(onKeyboardSizeChangeListener)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        deviceInfo = DeviceInfoCollector.collect(this)
        updatePreview()
    }

    private fun createContent(): View {
        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            backgroundColor = settingsColor(android.R.attr.colorBackground)
        }

        toolbar = MaterialToolbar(this).apply {
            setBackgroundColor(settingsColor(com.google.android.material.R.attr.colorSurface))
        }
        mainLayout.addView(toolbar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
        }
        val contentLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollView.addView(contentLayout, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        contentLayout.addView(deviceInfoPanel(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(dp(16), dp(8), dp(16), dp(8))
        })

        previewKeyboardContainer = FrameLayout(this).apply {
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) scheduleSplitRefresh()
            }
        }
        // This is the full docked keyboard. Card margins would reduce the measured
        // width by 32dp and change the split decision near the threshold.
        contentLayout.addView(previewKeyboardContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(0, dp(8), 0, dp(8))
        })

        contentLayout.addView(controlPanel(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(dp(16), dp(8), dp(16), dp(16))
        })

        mainLayout.addView(scrollView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0
        ).apply {
            weight = 1f
        })

        bindSettingsToolbar(toolbar, scrollView)
        return mainLayout
    }

    private fun deviceInfoPanel(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(20f)
                setColor(settingsColor(com.google.android.material.R.attr.colorSurfaceContainer))
            }
        }

        layout.addView(TextView(this).apply {
            text = getString(R.string.split_keyboard_device_info)
            textSize = 15f
            setTextColor(settingsColor(android.R.attr.textColorPrimary))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(dp(12), dp(10), dp(12), dp(4))
        })

        deviceInfoText = TextView(this).apply {
            textSize = 13f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
        }
        layout.addView(deviceInfoText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(dp(12), 0, dp(12), dp(10))
        })

        return layout
    }

    private fun controlPanel(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val thresholdRow = createSeekBarRow(
            title = getString(R.string.split_keyboard_threshold_label),
            minValue = THRESHOLD_MIN,
            maxValue = THRESHOLD_MAX,
            initialValue = currentThreshold,
            onValueChanged = { currentThreshold = it },
            valueTextProvider = { "$it dp" }
        )
        layout.addView(thresholdRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        thresholdSeekBar = thresholdRow.findViewById<SeekBar>(R.id.seekbar)
        thresholdValueText = thresholdRow.findViewById<TextView>(R.id.value_text)

        val gapRow = createSeekBarRow(
            title = getString(R.string.split_keyboard_gap_label),
            minValue = GAP_MIN,
            maxValue = GAP_MAX,
            initialValue = currentGap,
            onValueChanged = { currentGap = it },
            valueTextProvider = { "$it %" }
        )
        layout.addView(gapRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        gapSeekBar = gapRow.findViewById<SeekBar>(R.id.seekbar)
        gapValueText = gapRow.findViewById<TextView>(R.id.value_text)

        val buttonLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        buttonLayout.addView(MaterialButton(this).apply {
            text = getString(R.string.split_keyboard_auto_calibrate)
            isAllCaps = false
            setOnClickListener { autoCalibrate() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            weight = 1f
            setMargins(dp(16), dp(8), dp(8), dp(8))
        })

        buttonLayout.addView(MaterialButton(this).apply {
            text = getString(R.string.split_keyboard_reset)
            isAllCaps = false
            setOnClickListener { resetToDefaults() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            weight = 1f
            setMargins(dp(8), dp(8), dp(16), dp(8))
        })

        layout.addView(buttonLayout, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        return layout
    }

    private fun createSeekBarRow(
        title: String,
        minValue: Int,
        maxValue: Int,
        initialValue: Int,
        onValueChanged: (Int) -> Unit,
        valueTextProvider: (Int) -> String = { "$it" }
    ): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }

        val headerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        headerLayout.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(settingsColor(android.R.attr.textColorPrimary))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            weight = 1f
        })

        val valueTextView = TextView(this).apply {
            id = R.id.value_text
            text = valueTextProvider(initialValue)
            textSize = 14f
            setTextColor(settingsColor(android.R.attr.colorAccent))
            minWidth = dp(60)
            gravity = Gravity.END
        }
        headerLayout.addView(valueTextView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        layout.addView(headerLayout, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        layout.addView(SeekBar(this).apply {
            id = R.id.seekbar
            isSaveEnabled = false
            contentDescription = title
            max = maxValue - minValue
            progress = initialValue - minValue

            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                private var tracking = false

                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val value = progress + minValue
                        valueTextView.text = valueTextProvider(value)
                        onValueChanged(value)
                        scheduleSplitRefresh()
                        if (!tracking) saveCalibration()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    tracking = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    tracking = false
                    saveCalibration()
                }
            })
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(0, dp(4), 0, dp(4))
        })

        return layout
    }

    private fun updatePreview() {
        previewKeyboardContainer.removeAllViews()
        previewKeyboard?.onDetach()
        previewKeyboard = null
        previewBackground.bindKeyboard(null)
        try {
            val theme = ThemeManager.activeTheme
            previewKeyboardContainer.addView(previewBackground)
            val keyboard = TextKeyboard(this, theme, previewIme, isPreview = true)
            previewKeyboard = keyboard
            previewKeyboardContainer.addView(keyboard)
            keyboard.onAttach()
            keyboard.onInputMethodUpdate(previewIme)
            previewBackground.applyTheme(theme)
            previewBackground.bindKeyboard(keyboard)
            refreshPreview()
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.split_keyboard_preview_load_failed, e.message), Toast.LENGTH_SHORT).show()
        }
    }

    private var splitRefreshPending = false

    private fun scheduleSplitRefresh() {
        if (splitRefreshPending) return
        splitRefreshPending = true
        previewKeyboardContainer.postOnAnimation {
            splitRefreshPending = false
            refreshPreview()
        }
    }

    private fun refreshPreview() {
        val keyboard = previewKeyboard ?: return
        val calibration = SplitCalibration(currentThreshold, currentGap)
        splitState.preview = calibration
        val metrics = resources.displayMetrics
        val width = previewKeyboardContainer.width.takeIf { it > 0 } ?: metrics.widthPixels
        val landscape = splitState.useLandscapeLayout(width)
        val heightPercent = if (landscape) keyboardPrefs.keyboardHeightPercentLandscape else keyboardPrefs.keyboardHeightPercent
        val keyboardHeight = metrics.heightPixels * heightPercent.getValue() / 100
        val padding = dp(splitState.sidePaddingDp(width, landscape))
        if (previewKeyboardContainer.layoutParams.height != keyboardHeight) {
            previewKeyboardContainer.updateLayoutParams { height = keyboardHeight }
        }
        val params = keyboard.layoutParams as FrameLayout.LayoutParams
        if (params.leftMargin != padding || params.rightMargin != padding) {
            keyboard.updateLayoutParams<FrameLayout.LayoutParams> { setMargins(padding, 0, padding, 0) }
        }
        keyboard.refreshSplitLayoutIfNeeded(calibration)
        updateDeviceInfo(width - padding * 2)
    }

    private fun saveCalibration() {
        if (keyboardPrefs.splitKeyboardThreshold.getValue() != currentThreshold) {
            keyboardPrefs.splitKeyboardThreshold.setValue(currentThreshold)
        }
        if (keyboardPrefs.splitKeyboardGapPercent.getValue() != currentGap) {
            keyboardPrefs.splitKeyboardGapPercent.setValue(currentGap)
        }
    }

    private fun updateDeviceInfo(keyboardWidthPx: Int) {
        val info = deviceInfo ?: return
        val currentKeyboardWidth = splitState.keyboardWidthDp(keyboardWidthPx)
        val orientation = when (resources.configuration.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> getString(R.string.split_keyboard_orientation_landscape)
            else -> getString(R.string.split_keyboard_orientation_portrait)
        }
        val willSplit = splitState.shouldUseSplitKeyboard(keyboardWidthPx)
        val (recommendedThreshold, reason) = calculateRecommendedThreshold(info)

        val infoText = buildString {
            appendLine("${getString(R.string.split_keyboard_info_type)}: ${info.deviceType.getLocalizedName()}  ${getString(R.string.split_keyboard_info_orientation)}: $orientation  ${getString(R.string.split_keyboard_info_min_width)}: ${info.smallestWidthDp}dp")
            appendLine("${getString(R.string.split_keyboard_info_keyboard_width)}: ${currentKeyboardWidth}dp  ${getString(R.string.split_keyboard_info_split)}: ${if (willSplit) getString(R.string.split_keyboard_split_yes) else getString(R.string.split_keyboard_split_no)}")
            appendLine("${getString(R.string.split_keyboard_info_threshold)}: ${currentThreshold}dp  ${getString(R.string.split_keyboard_info_gap)}: ${currentGap}%")
            append("${getString(R.string.split_keyboard_info_recommended)}: ${recommendedThreshold}dp ($reason)")
            if (info.hasMultipleScreens) {
                append("  ${getString(R.string.split_keyboard_info_multi_screen)}: ${info.screenConfigs.size}")
            }
        }

        deviceInfoText.text = infoText
    }

    private fun calculateRecommendedThreshold(info: DeviceInfoCollector.DeviceInfo): Pair<Int, String> {
        return when (info.deviceType) {
            DeviceType.TABLET -> 420 to getString(R.string.split_keyboard_recommend_reason_tablet)
            DeviceType.FOLDABLE -> {
                if (info.hasMultipleScreens) {
                    val minSmallestWidth = info.screenConfigs.minOfOrNull { it.smallestWidthDp } ?: 440
                    440 to getString(R.string.split_keyboard_recommend_reason_foldable_multi, minSmallestWidth)
                } else {
                    440 to getString(R.string.split_keyboard_recommend_reason_foldable)
                }
            }
            DeviceType.LARGE_PHONE -> 520 to getString(R.string.split_keyboard_recommend_reason_large_phone)
            DeviceType.SMALL_PHONE -> 500 to getString(R.string.split_keyboard_recommend_reason_small_phone)
            DeviceType.PHONE -> 470 to getString(R.string.split_keyboard_recommend_reason_phone)
        }
    }

    private fun DeviceType.getLocalizedName(): String {
        return when (this) {
            DeviceType.TABLET -> getString(R.string.split_keyboard_device_type_tablet)
            DeviceType.FOLDABLE -> getString(R.string.split_keyboard_device_type_foldable)
            DeviceType.LARGE_PHONE -> getString(R.string.split_keyboard_device_type_large_phone)
            DeviceType.SMALL_PHONE -> getString(R.string.split_keyboard_device_type_small_phone)
            DeviceType.PHONE -> getString(R.string.split_keyboard_device_type_phone)
        }
    }

    private fun autoCalibrate() {
        val info = deviceInfo ?: return

        val (recommended, reason) = calculateRecommendedThreshold(info)

        val recommendedGap = when (info.deviceType) {
            DeviceType.TABLET -> 25
            DeviceType.FOLDABLE -> 20
            else -> 18
        }
        applyCalibration(recommended, recommendedGap)
        Toast.makeText(this, getString(R.string.split_keyboard_auto_calibrate_toast, recommended, recommendedGap, reason), Toast.LENGTH_SHORT).show()
    }

    private fun resetToDefaults() {
        applyCalibration(DEFAULT_THRESHOLD, DEFAULT_GAP)
        Toast.makeText(this, R.string.split_keyboard_reset_toast, Toast.LENGTH_SHORT).show()
    }

    private fun applyCalibration(threshold: Int, gap: Int) {
        currentThreshold = threshold
        currentGap = gap
        thresholdSeekBar.progress = threshold - THRESHOLD_MIN
        gapSeekBar.progress = gap - GAP_MIN
        thresholdValueText.text = "$threshold dp"
        gapValueText.text = "$gap %"
        saveCalibration()
        scheduleSplitRefresh()
    }
}
