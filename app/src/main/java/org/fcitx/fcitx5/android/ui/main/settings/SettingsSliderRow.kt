/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout

/** One labelled slider row, shared by single and twin preference dialogs. */
internal class SettingsSliderRow(
    context: Context,
    private val spec: SettingsSliderSpec,
    label: CharSequence? = null,
    format: (Int) -> String
) {
    val slider = Slider(context).apply {
        valueFrom = spec.valueFrom
        valueTo = spec.valueTo
        stepSize = spec.stepSize
        value = spec.initialValue
        isEnabled = spec.enabled
        labelBehavior = LabelFormatter.LABEL_GONE
        contentDescription = label
        setLabelFormatter { format(spec.valueForProgress(it)) }
    }
    val value: Int
        get() = spec.valueForProgress(slider.value)

    val root = context.verticalLayout {
        setPadding(dp(24), dp(12), dp(24), dp(8))
        label?.takeIf { it.isNotBlank() }?.let { title ->
            add(textView {
                text = title
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            }, lParams(matchParent))
        }
        val badge = textView {
            text = format(value)
            gravity = Gravity.CENTER
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSecondaryContainer, 0))
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f)
                color = ColorStateList.valueOf(MaterialColors.getColor(context, com.google.android.material.R.attr.colorSecondaryContainer, 0))
            }
        }
        add(badge, lParams { gravity = Gravity.END; topMargin = dp(8) })
        add(slider, lParams(matchParent) { topMargin = dp(8) })
        slider.addOnChangeListener { _, progress, _ ->
            badge.text = format(spec.valueForProgress(progress))
        }
    }
}

internal fun Context.sliderDialogContent(message: CharSequence?): LinearLayout = verticalLayout {
    message?.let {
        add(textView {
            text = it
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }, lParams(matchParent))
    }
}
