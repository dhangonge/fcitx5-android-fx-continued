/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.util.AttributeSet
import androidx.core.content.edit
import androidx.preference.DialogPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.design.materialPreferenceContext
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

class TwinSeekBarPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : DialogPreference(context, attrs) {

    var min: Int = 0
    var max: Int = 100
    var step: Int = 1
    var unit: String = ""

    var label: String = ""
    var secondaryKey: String = ""
    var secondaryLabel: String = ""

    var default: Int = 0
    var secondaryDefault: Int = 0
    var defaultLabel: String? = null

    var value = 0
        private set
    var secondaryValue = 0
        private set

    override fun onSetInitialValue(defaultValue: Any?) {
        preferenceDataStore?.apply {
            value = getInt(key, default)
            secondaryValue = getInt(secondaryKey, secondaryDefault)
        } ?: sharedPreferences?.apply {
            value = getInt(key, default)
            secondaryValue = getInt(secondaryKey, secondaryDefault)
        }
    }

    /**
     * @param defaultValue should be `Pair<Int, Int>`
     */
    override fun setDefaultValue(defaultValue: Any?) {
        super.setDefaultValue(defaultValue)
        val (first, second) = defaultValue as? Pair<*, *> ?: return
        default = first as? Int ?: 0
        secondaryDefault = second as? Int ?: 0
    }

    private fun persistValues(primary: Int, secondary: Int) {
        if (!shouldPersist()) return
        value = primary
        secondaryValue = secondary
        preferenceDataStore?.apply {
            putInt(key, primary)
            putInt(secondaryKey, secondary)
        } ?: sharedPreferences?.edit {
            putInt(key, primary)
            putInt(secondaryKey, secondary)
        }
    }

    override fun onClick() {
        showDialog()
    }

    private fun showDialog() {
        val dialogContext = context.materialPreferenceContext()
        val primarySpec = SettingsSliderSpec(min, max, step, value)
        val secondarySpec = SettingsSliderSpec(min, max, step, secondaryValue)
        val primaryRow = SettingsSliderRow(dialogContext, primarySpec, label) {
            textForValue(it, default)
        }
        val secondaryRow = SettingsSliderRow(dialogContext, secondarySpec, secondaryLabel) {
            textForValue(it, secondaryDefault)
        }
        val dialogContent = dialogContext.sliderDialogContent(dialogMessage).apply {
            add(primaryRow.root, lParams(matchParent))
            add(secondaryRow.root, lParams(matchParent))
        }
        MaterialAlertDialogBuilder(dialogContext)
            .setTitle(dialogTitle)
            .setView(dialogContent)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                setValue(primaryRow.value, secondaryRow.value)
            }
            .setNeutralButton(R.string.default_) { _, _ ->
                setValue(primarySpec.clamp(default), secondarySpec.clamp(secondaryDefault))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setValue(primary: Int, secondary: Int) {
        if (callChangeListener(primary to secondary)) {
            persistValues(primary, secondary)
            notifyChanged()
        }
    }

    private fun textForValue(value: Int, default: Int? = null): String =
        if (value == default && defaultLabel != null) defaultLabel!! else "$value $unit"

    object SimpleSummaryProvider : SummaryProvider<TwinSeekBarPreference> {
        override fun provideSummary(preference: TwinSeekBarPreference): CharSequence {
            return preference.run {
                val primary = textForValue(value, default)
                val secondary = textForValue(secondaryValue, secondaryDefault)
                "$primary / $secondary"
            }
        }
    }

}
